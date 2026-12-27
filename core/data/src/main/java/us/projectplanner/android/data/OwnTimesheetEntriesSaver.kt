package us.projectplanner.android.data

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.TIMESHEET_REVISION_DRAFT_REFUSED
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.rulebook.TimesheetEntryDraft
import us.projectplanner.android.rulebook.canEditTimesheetEntry
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.moneyFieldValue
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentSubjectId
import us.projectplanner.android.rulebook.timesheetEntryDraft
import us.projectplanner.android.rulebook.timesheetEntryEvidenceToDelete
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetOwnerCanAddExtras
import us.projectplanner.android.rulebook.timesheetOwnerCanAddLateExtras
import us.projectplanner.android.rulebook.timesheetOwnerEntriesNext
import us.projectplanner.android.rulebook.timesheetPersonMaySign
import us.projectplanner.android.rulebook.timesheetSignaturesFrozen

/** The person's own sheet whose price work and expenses change. The stored sheet is read fresh by the saver. */
data class OwnEntriesRequest(
    val documentId: String,
    /** The person whose sheet it is: the signed-in person (`users/{uid}`). */
    val personId: String,
    /** Every id the person goes by (`personIdSet`). */
    val ownerUserIds: List<String>,
    /** The pay run, organisation days (`resolveTimesheetPeriod`). */
    val startDayKey: String,
    val endDayKey: String,
    /** `timesheetSelfSigned`: no line manager signs after them. */
    val selfSigned: Boolean,
    /**
     * The sheet as the page showed it when the form opened (`timesheetLoadedSheet`); null: nothing was stored then, never "not
     * known". The change is made on this one, and `timesheetSavePlan` keeps what another device stored since (1.171.0). A
     * save of the note is not: [OwnTimesheetEntriesSaver.saveNote].
     */
    val shown: JsonObject?,
    /** The page said the change takes a signature off (`timesheetEntryChangeWarning`), so the save need not say it again. */
    val warned: Boolean = false,
    /** The organisation's currency (`resolveOrganizationCurrency`), for the words of [DeclinedEntryNotices]. */
    val currency: String? = null,
)

/** One entry: its [kind] ([TimesheetEntryKinds]) and id, and whether it was added after sign-off ([late]). */
data class OwnEntryRef(val kind: String, val id: String, val late: Boolean = false) {
    /** The list it is stored in. */
    internal val list: String
        get() = when {
            late -> TimesheetAmountEditLists.LATE_EXTRAS
            kind == TimesheetEntryKinds.PRICE_WORK -> TimesheetAmountEditLists.PRICE_WORK
            else -> TimesheetAmountEditLists.EXPENSES
        }
}

/** The Add / Edit form as typed. Days are `YYYY-MM-DD`; [endDateKey] null: "Add end date" is off. */
data class OwnEntryInput(
    val title: String,
    val details: String,
    val jobNumber: String,
    val amount: String,
    val dateKey: String,
    val endDateKey: String? = null,
    val agreedManagerName: String = "",
    /** An older expense's stored receipt name, kept when it is edited. */
    val receiptName: String? = null,
    /** Edit: the amount as stored. While [amount] still shows it, it is kept as it is, however many decimals it has (`moneyFieldValue`). */
    val storedAmount: Double? = null,
)

/** `timesheetEntryDraft` for the form [input] of [entry]: the entry to store, or the words under each field. */
suspend fun RulebookEngine.ownEntryDraft(entry: OwnEntryRef, input: OwnEntryInput, evidence: List<JsonObject>, timeZone: String): TimesheetEntryDraft? =
    timesheetEntryDraft(JsonObject(mapOf(
        "kind" to JsonPrimitive(entry.kind),
        "id" to JsonPrimitive(entry.id),
        "title" to JsonPrimitive(input.title),
        "details" to JsonPrimitive(input.details),
        "jobNumber" to JsonPrimitive(input.jobNumber),
        "amount" to (input.storedAmount.let { if (it == null) JsonPrimitive(input.amount) else moneyFieldValue(input.amount, JsonPrimitive(it)) } ?: return null),
        "dateKey" to JsonPrimitive(input.dateKey),
        "includeEndDate" to JsonPrimitive(input.endDateKey != null),
        "endDateKey" to (input.endDateKey?.let(::JsonPrimitive) ?: JsonNull),
        "agreedManagerName" to JsonPrimitive(input.agreedManagerName),
        "evidence" to JsonArray(evidence),
        "receiptName" to (input.receiptName?.let(::JsonPrimitive) ?: JsonNull),
        "lateExtra" to JsonPrimitive(entry.late),
        "timeZone" to JsonPrimitive(timeZone),
    )))

/** What saving or deleting an entry came to. The screen words each one. */
sealed interface OwnEntryOutcome {
    /** [message]: a signature made on another device went with the change (`TIMESHEET_SIGNATURE_REMOVED_MESSAGE`). */
    data class Saved(val message: String? = null) : OwnEntryOutcome

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (`timesheets.save` is online only). Nothing written. */
    data class Offline(val message: String) : OwnEntryOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : OwnEntryOutcome

    /** The rulebook refused it, in its own words when it has any. Nothing written. */
    data class Refused(val message: String?) : OwnEntryOutcome

    /** Another change to the sheet is still being saved: this press did nothing. */
    data object AlreadySaving : OwnEntryOutcome

    /** The server refused it or it could not be sent; [message] is why in the rulebook's words, if it has any. Nothing written. */
    data class Failed(val message: String?) : OwnEntryOutcome

    /** The change was sent and no answer came back: it may or may not be saved. */
    data object Unconfirmed : OwnEntryOutcome
}

/** What saving the note to the line manager came to. */
sealed interface OwnNoteOutcome {
    data object Saved : OwnNoteOutcome

    /** Another device changed the note since it was read here: [note] is what is stored now. Nothing written. */
    data class ChangedElsewhere(val note: String) : OwnNoteOutcome

    /** Not saved, or not known to be: why, as an entry's save says it. */
    data class NotSaved(val outcome: OwnEntryOutcome) : OwnNoteOutcome
}

/**
 * The person adds, changes or deletes price work, an expense or a late extra on their own timesheet (parity A65, RULEBOOK §8
 * P492 / P493; web `saveEntryChange` and `saveLateChange`, iOS `MyTimesheetView.applyEntryChangeSaving`). Online only, one
 * change at a time.
 *
 * New evidence is uploaded first, into the signed-in person's own claim folder ([ClaimEvidenceFiles]), and
 * `timesheetEntryDraft` makes the entry of the form. Then one Firestore transaction on `settings/{documentId}`:
 *
 * 1. the sheet is read fresh (`timesheetLoadedSheet`; nothing stored reads as the empty sheet) and the change must still be
 *    allowed on it (`timesheetOwnerCanAddExtras`, `canEditTimesheetEntry`, `timesheetOwnerCanAddLateExtras`);
 * 2. the entry is added, replaced or taken out by its id, on the sheet as the form opened with it ([OwnEntriesRequest.shown]);
 * 3. `timesheetOwnerEntriesNext` says what the sheet is after the change: its answer is saved as it is, signature, signed
 *    copy and a declined entry's new state included;
 * 4. `timesheetSavePlan`, given the stored sheet, the form's and the changed one, says what is written: what another device
 *    added, changed or deleted since the form opened stays, entry by entry, and an entry changed on both keeps both changes
 *    (1.171.0). It is written as it says ([SavePlanWrite]) with `writeMetadataFields(uid, 'android')`.
 *
 * Any rule without an answer ends it with nothing written. A change that was not saved deletes what it uploaded; a saved one
 * deletes the evidence it removed, as far as `timesheetEntryEvidenceToDelete` allows. Firestore runs the transaction again when
 * a commit's answer is lost, also when that commit was saved: an entry is written by its id, so the second run changes
 * nothing more. A sheet that was there when the form opened and has gone since is not made again (RULEBOOK §1
 * `EDIT_OF_MISSING_DOCUMENT_MESSAGE`). The transaction runs in [scope] (the app's), so leaving the page does not stop it half way.
 *
 * [saveNote] saves their "Note to manager" (`managerNote`) the same way, but over the sheet as it is stored now: the note has
 * its own check of what another device wrote, and it is saved as it is typed, often before the page shows the save before.
 * `timesheetOwnerEntriesNext` leaves the signatures as they are, and `timesheetSavePlan` writes the note alone.
 */
class OwnTimesheetEntriesSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    uploader: StorageUploader,
    private val gate: OfflineGate,
    override val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Who is signed in now (Firebase Auth's uid), read before a file is deleted. Null: not checked (JVM tests). */
    signedInUid: (() -> String?)? = null,
    /** What a save could not keep, for the page to show until it is closed. */
    private val notSaved: TimesheetNotSaved = TimesheetNotSaved(engine),
    private val declined: DeclinedEntryNotices = DeclinedEntryNotices.None,
) : NoteSaver {
    private val files = ClaimEvidenceFiles(engine, uploader, nowMs, signedInUid)
    private val saving = AtomicBoolean(false)

    /** The note's own guard: a save of the note never refuses an entry's; the two transactions follow each other on the server. */
    private val savingNote = AtomicBoolean(false)

    private sealed interface Step {
        data object Written : Step
        data class Refused(val message: String?) : Step
    }

    /** The sheet as this run of the transaction reads it: [stored] (null: nothing), and [sheet] as the rules read it. */
    private class Fresh(val stored: JsonObject?, val sheet: JsonObject, val at: Long)

    /** What a change makes of a sheet, or why there is none. */
    private sealed interface Edit {
        /** [before]: the sheet it was made on; [loaded]: the same for `timesheetSavePlan`, null when nothing was stored then. */
        data class To(val loaded: JsonObject?, val before: JsonObject, val sheet: JsonObject) : Edit
        data class Stop(val step: Step) : Edit
    }

    private class Runs {
        /** How many runs handed the change to the server. */
        @Volatile var sent = 0

        /** A run's plan took off a signature. */
        @Volatile var signatureRemoved = false

        /**
         * The stored sheet before the change, as each run that sent one found it, and after the last: the evidence that goes with
         * it is what any of them had. A run after a lost answer finds the sheet as the run before it left it.
         */
        @Volatile var before: List<JsonObject> = emptyList()

        @Volatile var after: JsonObject? = null

        /** The last run's plan that was written, or had nothing to write. */
        @Volatile var planned: PlannedSave? = null

        /** The page's sheet, and the same with the change on it, once a run handed it to the server ([DeclinedEntryNotices]). */
        @Volatile var change: Pair<JsonObject, JsonObject>? = null
    }

    /** Whether an entry may be saved now (`offlineAvailability("timesheets.save")`). */
    suspend fun gate(): ActionGate = gate.gate(ACTION, online.value)

    /** The pick-time check of one evidence file, before its photo is redrawn. */
    suspend fun checkPick(source: UploadSource): UploadCheckResult = files.checkPick(source)

    /** The check of one evidence file as it will be uploaded. */
    suspend fun checkEvidence(source: UploadSource): UploadCheckResult = files.check(source)

    suspend fun checkEvidenceBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        files.checkBeforeCopy(fileName, declaredType, sizeBytes)

    /**
     * Add ([isNew]) or Save changes. [kept] is the stored evidence the person kept; [pending] is uploaded first, in order
     * ([onUpload] hears "n of total"). [afterUploads], when given, is asked once the uploads are done for the form as it is
     * then, as the PAYE claims form does ([PayeClaimEditor.save]).
     */
    suspend fun save(
        session: Session,
        request: OwnEntriesRequest,
        entry: OwnEntryRef,
        isNew: Boolean,
        input: OwnEntryInput,
        kept: List<JsonObject>,
        pending: List<PendingClaimEvidence>,
        afterUploads: (() -> Pair<OwnEntryInput, List<JsonObject>>)? = null,
        onUpload: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): OwnEntryOutcome = once { handOver ->
        held(session, request)?.let { return@once it }
        // Every object this save may have put in Storage, recorded before its upload starts ([ClaimEvidenceFiles.upload]).
        val uploads = mutableListOf<String>()
        // A photo stood still: with no signal the deletes are left to the app, not waited for.
        var stalled = false
        var inTransaction = false
        try {
            val uploaded = pending.mapIndexed { i, piece ->
                onUpload(i, pending.size)
                when (val step = files.upload(session, piece, uploads)) {
                    is ClaimEvidenceFiles.Step.Done -> step.entry
                    is ClaimEvidenceFiles.Step.Stop -> {
                        stalled = step.stalled
                        return@once step.outcome.asEntryOutcome()
                    }
                }
            }
            val (latest, latestKept) = afterUploads?.invoke() ?: (input to kept)
            val draft = engine.ownEntryDraft(entry, latest, latestKept + uploaded, session.timeZone) ?: return@once OwnEntryOutcome.RulesUnavailable
            val row = draft.entry ?: return@once OwnEntryOutcome.Refused(draft.error)
            inTransaction = true
            handOver { commit(session, request, entry, isNew, uploads, NotSaved.CLAIM) { rows -> rows.replaced(entry.id, row) } }
        } finally {
            // Refused, failed or cancelled (Cancel mid-upload) before anything was sent: what was uploaded goes.
            if (!inTransaction && uploads.isNotEmpty()) {
                val left = uploads.toList()
                if (stalled) scope.launch { files.discardUploads(session, left) } else withContext(NonCancellable) { files.discardUploads(session, left) }
            }
        }
    }

    /** Delete: the entry goes, and its evidence while Storage still allows it (`timesheetEntryEvidenceToDelete`). */
    suspend fun delete(session: Session, request: OwnEntriesRequest, entry: OwnEntryRef): OwnEntryOutcome = once { handOver ->
        held(session, request)?.let { return@once it }
        handOver { commit(session, request, entry, isNew = false, uploads = emptyList(), NotSaved.CLAIM_DELETE) { rows -> rows.filter { it.text("id") != entry.id } } }
    }

    /**
     * The note to the line manager is [text] now. [known] is every text this phone read or sent for it: any other stored note
     * was written on another device meanwhile, and it is told back, never written over.
     */
    override suspend fun saveNote(session: Session, request: OwnEntriesRequest, text: String, known: Set<String>): OwnNoteOutcome {
        var other: String? = null
        val outcome = once(savingNote) { handOver ->
            held(session, request)?.let { return@once it }
            val exported = engine.textConstant("TIMESHEET_EXPORTED_EXTRAS_MESSAGE") ?: return@once OwnEntryOutcome.RulesUnavailable
            val draft = engine.textConstant(TIMESHEET_REVISION_DRAFT_REFUSED) ?: return@once OwnEntryOutcome.RulesUnavailable
            handOver {
                transact(session, request, Runs(), NotSaved.CLAIM) { fresh ->
                    val sheet = fresh.sheet
                    other = null
                    val note = sheet.text("managerNote").orEmpty()
                    when {
                        note == text -> Edit.Stop(Step.Written)
                        // The security rules take nothing more on an exported sheet, nor from the person on a draft revision.
                        engine.timesheetSignaturesFrozen(sheet) ?: noAnswer() -> Edit.Stop(Step.Refused(exported))
                        !(engine.timesheetPersonMaySign(sheet) ?: noAnswer()) -> Edit.Stop(Step.Refused(draft))
                        note !in known -> Edit.Stop(Step.Refused(null)).also { other = note }
                        else -> Edit.To(loaded = sheet.takeIf { fresh.stored != null }, before = sheet, JsonObject(sheet + ("managerNote" to JsonPrimitive(text))))
                    }
                }
            }
        }
        val theirs = other
        return when {
            outcome is OwnEntryOutcome.Saved -> OwnNoteOutcome.Saved
            outcome is OwnEntryOutcome.Refused && theirs != null -> OwnNoteOutcome.ChangedElsewhere(theirs)
            else -> OwnNoteOutcome.NotSaved(outcome)
        }
    }

    /** One change at a time ([busy]). What [work] hands over runs in the app's scope to its end, also when the caller goes. */
    private suspend fun once(
        busy: AtomicBoolean = saving, work: suspend (handOver: suspend (suspend () -> OwnEntryOutcome) -> OwnEntryOutcome) -> OwnEntryOutcome,
    ): OwnEntryOutcome {
        if (!busy.compareAndSet(false, true)) return OwnEntryOutcome.AlreadySaving
        var handedOver = false
        try {
            return work { rest ->
                handedOver = true
                scope.async {
                    try {
                        rest()
                    } finally {
                        busy.set(false)
                    }
                }.await()
            }
        } finally {
            if (!handedOver) busy.set(false)
        }
    }

    /** Why nothing can be saved now; null when it can. */
    private suspend fun held(session: Session, request: OwnEntriesRequest): OwnEntryOutcome? {
        if (request.personId != session.uid) return OwnEntryOutcome.Refused(null)
        return when (val g = gate()) {
            is ActionGate.Disabled -> OwnEntryOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> OwnEntryOutcome.RulesUnavailable
            ActionGate.Enabled -> null
        }
    }

    private suspend fun commit(
        session: Session, request: OwnEntriesRequest, entry: OwnEntryRef, isNew: Boolean, uploads: List<String>, sentence: String,
        change: (List<JsonObject>) -> List<JsonObject>,
    ): OwnEntryOutcome {
        val runs = Runs()
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return OwnEntryOutcome.RulesUnavailable.also { files.discardUploads(session, uploads) }
        val outcome = transact(session, request, runs, sentence) { fresh -> entryChange(session, request, entry, isNew, gone, runs, fresh, change) }
        when (outcome) {
            is OwnEntryOutcome.Saved -> {
                runs.change?.let { (before, after) -> declined.changed(session, ChangedTimesheetEntries(request.personId, request.startDayKey, request.currency, before, after)) }
                scope.launch { deleteRemoved(session, runs) }
            }
            // It may be saved and name them: they stay.
            OwnEntryOutcome.Unconfirmed -> Unit
            else -> files.discardUploads(session, uploads)
        }
        return outcome
    }

    /** [sentence]: what the page says before the server's reason ([NotSaved]). */
    private suspend fun transact(
        session: Session, request: OwnEntriesRequest, runs: Runs, sentence: String, edit: suspend TransactionWriter.(Fresh) -> Edit,
    ): OwnEntryOutcome {
        val subjectId = (engine.timesheetDocumentSubjectId(request.documentId) ?: return OwnEntryOutcome.RulesUnavailable).ifBlank { request.personId }
        val at = nowMs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            changeSheet(session, request, subjectId, at, runs, edit)
        }
        val step = (result as? TransactionResult.Committed)?.value
        if (step == Step.Written) {
            notSaved.saved(session, request.documentId, runs.planned)
            val message = if (runs.signatureRemoved && !request.warned) engine.textConstant("TIMESHEET_SIGNATURE_REMOVED_MESSAGE") else null
            return OwnEntryOutcome.Saved(message)
        }
        val refused = (result as? TransactionResult.Failed)?.takeIf { it.code in REFUSED }
        return when {
            // Sent once and refused, or never sent: nothing was written.
            runs.sent > 1 || runs.sent == 1 && refused == null -> OwnEntryOutcome.Unconfirmed
            step is Step.Refused -> OwnEntryOutcome.Refused(step.message)
            result !is TransactionResult.Failed -> OwnEntryOutcome.RulesUnavailable
            result.code == "unavailable" -> engine.offlineOnlineOnlyMessage()?.let(OwnEntryOutcome::Offline) ?: OwnEntryOutcome.RulesUnavailable
            else -> OwnEntryOutcome.Failed(engine.failureWords(sentence, result))
        }
    }

    private suspend fun TransactionWriter.changeSheet(
        session: Session, request: OwnEntriesRequest, subjectId: String, at: Long, runs: Runs, edit: suspend TransactionWriter.(Fresh) -> Edit,
    ): Step {
        val path = "organizations/${session.organizationId}/settings/${request.documentId}"
        val stored = read(path)
        val sheet = engine.timesheetLoadedSheet(stored ?: JsonObject(emptyMap()), request.documentId, session.timeZone, request.ownerUserIds, at)
            ?: noAnswer()
        val change = when (val edited = edit(Fresh(stored, sheet, at))) {
            is Edit.Stop -> return edited.step
            is Edit.To -> edited
        }
        val next = engine.timesheetOwnerEntriesNext(before = change.before, sheet = change.sheet, selfSigned = request.selfSigned) ?: noAnswer()
        val planned = notSaved.plan(session, request.documentId, mapOf(
            "stored" to (stored ?: JsonNull),
            "loaded" to (change.loaded ?: JsonNull),
            "next" to next.sheet,
            "writerUserId" to JsonPrimitive(session.uid),
            "writerIsReviewer" to JsonPrimitive(false),
            "subjectHasLineManager" to JsonPrimitive(!request.selfSigned),
            "organizationId" to JsonPrimitive(session.organizationId),
            "userId" to JsonPrimitive(subjectId),
            "documentId" to JsonPrimitive(request.documentId),
            "ownerUserIds" to JsonArray(request.ownerUserIds.map(::JsonPrimitive)),
            "timeZone" to JsonPrimitive(session.timeZone),
            "period" to JsonObject(mapOf("startDayKey" to JsonPrimitive(request.startDayKey), "endDayKey" to JsonPrimitive(request.endDayKey))),
            "nowMs" to JsonPrimitive(at),
            "makingChanges" to JsonPrimitive(false),
        )) ?: noAnswer()
        val plan = planned.plan
        val action = plan.text("action")
        when (action) {
            "create", "update" -> Unit
            // Saved with nothing changed, or an earlier run already wrote it.
            "none" -> return Step.Written.also { runs.planned = planned }
            "refused" -> return Step.Refused(plan.text("refusal") ?: noAnswer())
            else -> noAnswer()
        }
        val write = SavePlanWrite.from(plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
        val metadata = (plan["withWriteMetadata"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
        val signatureRemoved = plan.flag("signatureRemoved") ?: noAnswer()
        if (action == "create") {
            // Nothing is stored, so there is nothing to delete.
            if (write.write.remove.isNotEmpty()) noAnswer()
            create(path, write.write.set, withMetadata = metadata, serverTimeFields = write.serverTimeFields, tokens = write.tokens)
        } else {
            update(path, write.write, withMetadata = metadata, tokens = write.tokens, serverTimeFields = write.serverTimeFields)
        }
        runs.planned = planned
        runs.change = change.before to next.sheet
        runs.before += sheet
        runs.after = JsonObject(sheet + write.write.set.filterKeys { it in ENTRY_LISTS } - write.write.remove.toSet())
        runs.signatureRemoved = runs.signatureRemoved || signatureRemoved
        runs.sent++
        return Step.Written
    }

    /** What may be done is asked of the [fresh] sheet; the change is made on the sheet the form opened with. */
    private suspend fun TransactionWriter.entryChange(
        session: Session, request: OwnEntriesRequest, entry: OwnEntryRef, isNew: Boolean, gone: String, runs: Runs, fresh: Fresh,
        change: (List<JsonObject>) -> List<JsonObject>,
    ): Edit {
        val sheet = fresh.sheet
        val shown = request.shown ?: if (fresh.stored == null) sheet else {
            engine.timesheetLoadedSheet(JsonObject(emptyMap()), request.documentId, session.timeZone, request.ownerUserIds, fresh.at) ?: noAnswer()
        }
        val rows = (shown[entry.list] as? JsonArray)?.map { it as? JsonObject ?: noAnswer() }.orEmpty()
        val after = change(rows)
        val there = sheet.entryRow(entry.list, entry.id) != null
        val deletes = after.none { it.text("id") == entry.id }
        // Already as asked: deleted on another device, or saved by an earlier run whose answer was lost.
        if (!there && deletes || runs.sent > 0 && there && isNew) return Edit.Stop(Step.Written)
        // The whole sheet has gone since the form opened. One entry that went is saved again: the person changed it (1.171.0).
        if (fresh.stored == null && (request.shown != null || !isNew)) return Edit.Stop(Step.Refused(gone))
        // Only an entry on the page can be deleted from it.
        if (deletes && after.size == rows.size) return Edit.Stop(Step.Refused(null))
        val may = when {
            entry.late -> engine.timesheetOwnerCanAddLateExtras(sheet, request.selfSigned)
            isNew -> engine.timesheetOwnerCanAddExtras(sheet, request.selfSigned)
            else -> engine.canEditTimesheetEntry(sheet, viewerIsOwner = true, selfSigned = request.selfSigned)
        } ?: noAnswer()
        if (!may.allowed) return Edit.Stop(Step.Refused(may.message))
        // The stored late extras no reader shows are left to the plan, which finds them on the stored sheet itself: a hidden
        // copy of a late extra deleted here goes with it (`lateExtrasUnreadAfter`).
        return Edit.To(loaded = request.shown, before = shown, JsonObject(shown - (if (entry.late) HIDDEN_LATE_EXTRAS else emptySet()) + (entry.list to JsonArray(after))))
    }

    /** After a saved change: the evidence it removed (`timesheetEntryEvidenceToDelete`), best effort; the rest is kept. */
    private suspend fun deleteRemoved(session: Session, runs: Runs) {
        // Every entry of the sheet, so a file another entry still names stays. The rule reads two lists, whatever is in them:
        // the late extras go with the expenses.
        fun entries(sheets: List<JsonObject>): JsonObject {
            fun rows(list: String) = sheets.flatMap { (it[list] as? JsonArray).orEmpty() }
            return JsonObject(mapOf(
                TimesheetAmountEditLists.PRICE_WORK to JsonArray(rows(TimesheetAmountEditLists.PRICE_WORK)),
                TimesheetAmountEditLists.EXPENSES to JsonArray(rows(TimesheetAmountEditLists.EXPENSES) + rows(TimesheetAmountEditLists.LATE_EXTRAS)),
            ))
        }
        val before = entries(runs.before)
        val after = entries(listOf(runs.after ?: return))
        val paths = engine.timesheetEntryEvidenceToDelete(before, after, session.organizationId, session.uid, nowMs()) ?: return
        files.delete(session, paths)
    }

    /** [row] in place of the first entry with its [id] (iOS `firstIndex(where:)`), else at the end. */
    private fun List<JsonObject>.replaced(id: String, row: JsonObject): List<JsonObject> {
        val at = indexOfFirst { it.text("id") == id }
        return if (at < 0) this + row else toMutableList().also { it[at] = row }
    }

    private fun ClaimOutcome.asEntryOutcome(): OwnEntryOutcome = when (this) {
        is ClaimOutcome.Refused -> OwnEntryOutcome.Refused(message)
        is ClaimOutcome.Failed -> OwnEntryOutcome.Failed(message)
        is ClaimOutcome.Offline -> OwnEntryOutcome.Offline(message)
        else -> OwnEntryOutcome.RulesUnavailable
    }

    companion object {
        /** The rulebook's action id (`offlineAvailability`). */
        const val ACTION = "timesheets.save"
        private val HIDDEN_LATE_EXTRAS = setOf("lateExtrasUnread", "lateExtrasLayout")
        private val ENTRY_LISTS = setOf(TimesheetAmountEditLists.PRICE_WORK, TimesheetAmountEditLists.EXPENSES, TimesheetAmountEditLists.LATE_EXTRAS)

        /** Firestore's answers that say the commit was turned down. Any other failure leaves open whether it was saved. */
        private val REFUSED = setOf(
            "invalid-argument", "not-found", "already-exists", "permission-denied", "failed-precondition", "aborted", "out-of-range", "unimplemented",
        )
    }
}
