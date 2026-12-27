package us.projectplanner.android.data

import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.TIMESHEET_REVISION_DRAFT_REFUSED
import us.projectplanner.android.rulebook.TIMESHEET_SIGN_CHANGED
import us.projectplanner.android.rulebook.TimesheetSnapshotActions
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.signedTimesheetActions
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetBookingDocuments
import us.projectplanner.android.rulebook.timesheetDocumentSubjectId
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetOwnerSignNext
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetPersonMaySign
import us.projectplanner.android.rulebook.timesheetPersonSigned
import us.projectplanner.android.rulebook.timesheetSavePlan
import us.projectplanner.android.rulebook.timesheetSelfSignedAll
import us.projectplanner.android.rulebook.timesheetSignedLiveLines
import us.projectplanner.android.rulebook.timesheetSignedSnapshot
import us.projectplanner.android.rulebook.timesheetSnapshotReady
import us.projectplanner.android.rulebook.timesheetSnapshotStep

/** The sheet a signature is asked for, and the inputs its figures come from, as the page has them when Sign is pressed. */
data class OwnSignRequest(
    val documentId: String,
    /** The person whose sheet it is: the signed-in person (`users/{uid}`). */
    val personId: String,
    /** Every id the person goes by (`personIdSet`). */
    val ownerUserIds: List<String>,
    /** The pay run, organisation days (`resolveTimesheetPeriod`). */
    val startDayKey: String,
    val endDayKey: String,
    /** The bookings, pay and people the page's figures came from. */
    val inputs: OwnLabourInputs,
)

/**
 * What was on the page when the person opened it to sign (RULEBOOK §8 1.167.0, P601: they sign the figures they saw).
 * Kept while the page is open, whatever arrives meanwhile: the signature goes on this, and the save compares it.
 */
data class SignShown(
    /** The sheet on the page (`timesheetLoadedSheet`; the empty sheet when nothing was stored). */
    val sheet: JsonObject,
    /** `signedTimesheetBookingRecord` of the live lines and bookings. */
    val bookings: JsonArray,
)

/** What pressing the sign button came to. The screen words each one. */
sealed interface SignOutcome {
    data object Signed : SignOutcome

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (`approvals.timesheet_signing` is online only). Nothing written. */
    data class Offline(val message: String) : SignOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : SignOutcome

    /** The bookings, pay or people behind the figures are not in yet: `timesheetSnapshotReady`'s words. Nothing written. */
    data class NotLoaded(val message: String) : SignOutcome

    /** The rulebook refused it, in its own words (a draft revision, `timesheetSavePlan`'s `refusal`). Nothing written. */
    data class Refused(val message: String) : SignOutcome

    /**
     * The sheet or its bookings are not what they were when the person opened it to sign: [message] is
     * `TIMESHEET_SIGN_CHANGED_MESSAGE`. Nothing written, and this signature is never sent again: the person signs the new figures.
     */
    data class Changed(val message: String) : SignOutcome

    /** Already signed, or not this person's sheet to sign. Nothing written. */
    data object NotNow : SignOutcome

    /** A signature is already being saved: this press did nothing. */
    data object AlreadySigning : SignOutcome

    /** The server refused it or it could not be sent; [message] is why in plain words. Nothing written. */
    data class Failed(val message: String) : SignOutcome

    /** The signature was sent and no answer came back: it may or may not be saved. */
    data object Unconfirmed : SignOutcome
}

/**
 * The person signs their own timesheet (parity A65, RULEBOOK §8 1.139.0 P490 / P491; web `handleOperativeSign` then
 * `saveTimesheetDraft`, iOS `MyTimesheetView.markTimesheetSigned` then `saveToCloud`). Online only, one press at a time.
 *
 * Before the write, every input must have loaded (`timesheetSnapshotReady`, and the people): otherwise nothing is
 * signed. Then one Firestore transaction on `settings/{documentId}`, in the iPhone's order:
 *
 * 1. the sheet is read fresh (`timesheetLoadedSheet`; nothing stored reads as the empty sheet);
 * 2. a line manager's draft revision is refused (`timesheetRevisionDraftState`), and a sheet already signed that does not
 *    wait for them is left alone (`signedTimesheetChangeForPeriod`, `signedTimesheetActions`);
 * 3. `timesheetOwnerSignNext` puts the signature on the sheet as it was on the page when they opened it to sign
 *    ([SignShown]), with the bookings as they are now, from `timesheetPayrollLines`. For somebody who was a manager and is
 *    not any more `ownTimesheetManagerBookings` says which of their days from then are on this sheet (1.183.0,
 *    [OwnTimesheetLabour.ownSheetInput]), asked of the sheet as it is stored now; step 2 looked at every booking;
 * 4. `timesheetSnapshotStep` and `timesheetSignedSnapshot` build, keep or clear the signed copy;
 * 5. `timesheetSavePlan` compares the stored sheet and the bookings with what the page showed (1.167.0, P601) and says what
 *    is written, and it is written as it says ([SavePlanWrite]) with `writeMetadataFields(uid, 'android')`. When something
 *    they sign for changed meanwhile it refuses, nothing is written and the signature is dropped ([SignOutcome.Changed]).
 *
 * Once the server has it, [notices] tells the line manager. Any rule without an answer ends it with nothing written.
 *
 * Firestore runs the transaction again when a commit's answer is lost, also when that commit was saved. The next run then
 * finds this press's own signature (its moment and its drawing) on the sheet: it is signed, not "already signed". When no
 * run gets an answer the outcome is [SignOutcome.Unconfirmed]. The save and its notice run in [scope] (the app's), so
 * leaving the page between the save and its answer loses neither.
 */
class OwnTimesheetSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val notices: TimesheetSubmittedNotices = TimesheetSubmittedNotices.None,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val signing = AtomicBoolean(false)

    /** Its own guard: a signature is never refused because the copy is being built again; the two transactions follow each other. */
    private val rebuilding = AtomicBoolean(false)

    private sealed interface Step {
        data class Written(val revision: Int) : Step
        data object NotNow : Step
        data class Refused(val message: String) : Step
        data class Changed(val message: String) : Step
    }

    /** What the runs of one press's transaction came to so far. */
    private class Runs {
        /** How many runs handed the signature to the server. */
        @Volatile var sent = 0

        /** A run found this press's own signature stored. */
        @Volatile var found: Step.Written? = null
    }

    /** The labour a signature and its copy are made from. */
    private class Labour(val lines: JsonArray, val liveLines: JsonArray, val liveBookings: JsonArray)

    private sealed interface Worked {
        class Out(val labour: Labour) : Worked

        /** The rules could not work the lines out: `TIMESHEET_LINES_FAILED_MESSAGE`. */
        class Failed(val message: String) : Worked
    }

    /** Everything worked out before the sheet is read: nothing here depends on it. */
    private class Prepared(
        /** The person as the rules take them, the organisation's creator as its Super Admin. */
        val person: JsonObject,
        /** Of every booking: what changed since the signature is always asked of this. */
        val linesInput: JsonObject,
        val policyState: JsonObject,
        /** Of every booking; what is signed is [onSheet]'s. */
        val labour: Labour,
        /** Not null: which of their days from when they were a manager are on the sheet depends on the sheet ([onSheet]). */
        val ownManagerDays: OwnManagerDays?,
        val selfSigned: Boolean,
        val name: String,
        /** The id the document is filed under (web `timesheetSaveTarget`); the person's own when it names none. */
        val subjectId: String,
        val draftRefused: String,
        val changed: String,
    )

    /** [shown] is what was on the page when it was opened to sign, [request] what the page has now. */
    suspend fun sign(session: Session, request: OwnSignRequest, shown: SignShown, signaturePngBase64: String): SignOutcome {
        if (!signing.compareAndSet(false, true)) return SignOutcome.AlreadySigning
        return scope.async {
            try {
                signOnce(session, request, shown, signaturePngBase64)
            } finally {
                signing.set(false)
            }
        }.await()
    }

    /**
     * Their signed copy was frozen with no labour lines ([SheetSigning.rebuild]): built again from the live bookings and saved, the
     * signature as it is (web `TimesheetPeriodPage`, iOS `MyTimesheetView`, once per visit). Only for somebody who signs their
     * own sheet, and only while the stored copy still needs it (`timesheetSnapshotNeedsRebuild`). Nobody is told. Null: saved, or
     * nothing to do. Null too when no answer came back: the page shows the live figures either way, and the next visit looks again.
     */
    suspend fun rebuildSignedCopy(session: Session, request: OwnSignRequest): SignOutcome? {
        if (!rebuilding.compareAndSet(false, true)) return null
        return scope.async {
            try {
                rebuildOnce(session, request)
            } finally {
                rebuilding.set(false)
            }
        }.await()
    }

    private suspend fun rebuildOnce(session: Session, request: OwnSignRequest): SignOutcome? {
        val prepared = when (val loaded = loadInputs(session, request)) {
            is Inputs.Not -> return loaded.outcome.takeUnless { it == SignOutcome.NotNow }
            is Inputs.Ready -> loaded.prepared
        }
        if (!prepared.selfSigned) return null
        val at = nowMs()
        val runs = Runs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { rebuildSheet(session, request, prepared, at, runs) }
        if (result is TransactionResult.Committed) return when (val step = result.value) {
            is Step.Written, Step.NotNow -> null
            is Step.Refused -> SignOutcome.Refused(step.message)
            is Step.Changed -> SignOutcome.Changed(step.message)
        }
        return notSaved(result, runs).takeUnless { it == SignOutcome.Unconfirmed }
    }

    private suspend fun signOnce(session: Session, request: OwnSignRequest, shown: SignShown, signature: String): SignOutcome {
        if (signature.isBlank()) return SignOutcome.NotNow
        val prepared = when (val loaded = loadInputs(session, request)) {
            is Inputs.Not -> return loaded.outcome
            is Inputs.Ready -> loaded.prepared
        }
        val at = nowMs()
        val runs = Runs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { signSheet(session, request, shown, prepared, signature, at, runs) }
        fun signed(step: Step.Written): SignOutcome {
            notices.submitted(session, SubmittedTimesheet(prepared.person, request.startDayKey, step.revision, at))
            return SignOutcome.Signed
        }
        if (result is TransactionResult.Committed) return when (val step = result.value) {
            is Step.Written -> signed(step)
            Step.NotNow -> SignOutcome.NotNow
            is Step.Refused -> SignOutcome.Refused(step.message)
            is Step.Changed -> SignOutcome.Changed(step.message)
        }
        runs.found?.let { return signed(it) }
        return notSaved(result, runs)
    }

    /** What a save whose transaction did not commit came to. */
    private suspend fun notSaved(result: TransactionResult<Step>, runs: Runs): SignOutcome {
        val refused = (result as? TransactionResult.Failed)?.takeIf { it.code in REFUSED }
        return when {
            // Sent once and refused, or never sent: nothing was written.
            runs.sent > 1 || runs.sent == 1 && refused == null -> SignOutcome.Unconfirmed
            result !is TransactionResult.Failed -> SignOutcome.RulesUnavailable
            result.code == "unavailable" -> engine.offlineOnlineOnlyMessage()?.let(SignOutcome::Offline) ?: SignOutcome.RulesUnavailable
            else -> SignOutcome.Failed(engine.failureWords(NotSaved.OWN_TIMESHEET, result))
        }
    }

    private sealed interface Inputs {
        class Ready(val prepared: Prepared) : Inputs

        /** Why nothing may be saved now. */
        class Not(val outcome: SignOutcome) : Inputs
    }

    /** What a save needs before the sheet is read: online, their own sheet, every input loaded and its lines worked out. */
    private suspend fun loadInputs(session: Session, request: OwnSignRequest): Inputs {
        val unavailable = Inputs.Not(SignOutcome.RulesUnavailable)
        when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
            is ActionGate.Disabled -> return Inputs.Not(SignOutcome.Offline(g.message))
            ActionGate.RulesUnavailable -> return unavailable
            ActionGate.Enabled -> Unit
        }
        val inputs = request.inputs
        if (request.personId != session.uid || inputs.person.text("id") != session.uid) return Inputs.Not(SignOutcome.NotNow)
        val ready = engine.timesheetSnapshotReady(
            bookingsLoaded = inputs.bookingsLoaded && inputs.bookingsFromServer && inputs.ownManagerDays?.answered != false,
            bookingsFailed = inputs.bookingsFailed,
            payProfileLoaded = inputs.payProfileLoaded,
            rateHistoryLoaded = inputs.rateHistoryLoaded,
        ) ?: return unavailable
        if (ready.flag("ready") != true) return Inputs.Not(SignOutcome.NotLoaded(engine.payWaitMessage(ready.text("message"), inputs.payFailed) ?: return unavailable))
        if (inputs.roster.isEmpty()) {
            return Inputs.Not(SignOutcome.NotLoaded(engine.textConstant("TIMESHEET_PAY_INPUTS_LOADING_MESSAGE") ?: return unavailable))
        }
        val policyState = engine.parsePayrollTimePolicyState(inputs.organization, session.timeZone) ?: return unavailable
        val linesInput = OwnTimesheetLabour(engine, session.timeZone).linesInput(inputs, policyState, request.startDayKey, request.endDayKey)
        return when (val every = worked(session, linesInput) ?: return unavailable) {
            is Worked.Failed -> Inputs.Not(SignOutcome.Refused(every.message))
            is Worked.Out -> Inputs.Ready(prepare(session, request, linesInput, policyState, every.labour) ?: return unavailable)
        }
    }

    /** `timesheetPayrollLines` of [linesInput], with what a signature stores of them and of their bookings. Null: no answer. */
    private suspend fun worked(session: Session, linesInput: JsonObject): Worked? {
        val answer = engine.timesheetPayrollLines(linesInput) ?: return null
        if (answer.flag("calculationFailed") != false) return Worked.Failed(engine.textConstant("TIMESHEET_LINES_FAILED_MESSAGE") ?: return null)
        val lines = answer["lines"] as? JsonArray ?: return null
        return Worked.Out(Labour(
            lines = lines,
            liveLines = engine.timesheetSignedLiveLines(lines) ?: return null,
            liveBookings = engine.timesheetBookingDocuments(
                linesInput["bookings"] as? JsonArray ?: return null,
                linesInput["managerSiteBookings"] as? JsonArray ?: return null,
                session.timeZone,
            ) ?: return null,
        ))
    }

    /**
     * The labour that is on [sheet] as it is stored now (null: nothing is stored), [change] being what `signedTimesheetChangeForPeriod`
     * says of it: every booking's, but for the days of somebody who was a manager ([OwnTimesheetLabour.ownSheetInput]).
     */
    private suspend fun onSheet(session: Session, prepared: Prepared, sheet: JsonObject?, change: JsonObject?): Worked? {
        val days = prepared.ownManagerDays ?: return Worked.Out(prepared.labour)
        return worked(session, OwnTimesheetLabour(engine, session.timeZone).ownSheetInput(prepared.linesInput, days, sheet, change) ?: return null)
    }

    /** `signedTimesheetChangeForPeriod` of [sheet], from every booking. */
    private suspend fun changeOf(prepared: Prepared, sheet: JsonObject, exportedAtStored: JsonPrimitive): JsonElement? =
        engine.signedTimesheetChangeForPeriod(JsonObject(prepared.linesInput + mapOf(
            "sheet" to sheet,
            "liveLoaded" to JsonPrimitive(true),
            "payLoaded" to JsonPrimitive(true),
            "selfSigned" to JsonPrimitive(prepared.selfSigned),
            "exportedAtStored" to exportedAtStored,
        )))

    private suspend fun prepare(
        session: Session, request: OwnSignRequest, linesInput: JsonObject, policyState: JsonObject, labour: Labour,
    ): Prepared? {
        val person = engine.withOrganizationSuperAdmins(
            listOf(request.inputs.person), session.organizationId, request.inputs.organization.text("creatorUserId"),
        )?.single() ?: return null
        val subject = engine.timesheetDocumentSubjectId(request.documentId) ?: return null
        return Prepared(
            person = person,
            linesInput = linesInput,
            policyState = policyState,
            labour = labour,
            ownManagerDays = request.inputs.ownManagerDays,
            selfSigned = engine.timesheetSelfSignedAll(listOf(person))?.single() ?: return null,
            name = engine.personSignatureName(person) ?: return null,
            subjectId = subject.ifBlank { request.personId },
            draftRefused = engine.textConstant(TIMESHEET_REVISION_DRAFT_REFUSED) ?: return null,
            changed = engine.textConstant(TIMESHEET_SIGN_CHANGED) ?: return null,
        )
    }

    private suspend fun TransactionWriter.signSheet(
        session: Session, request: OwnSignRequest, shown: SignShown, prepared: Prepared, signature: String, at: Long, runs: Runs,
    ): Step {
        val stored = read(pathOf(session, request))
        val sheet = engine.timesheetLoadedSheet(stored ?: JsonObject(emptyMap()), request.documentId, session.timeZone, request.ownerUserIds, at)
            ?: noAnswer()
        val written = Step.Written((sheet["revision"] as? JsonPrimitive)?.intOrNull ?: 0)
        // This press's own signature, saved by an earlier run whose answer was lost. `timesheetOwnerSignNext` writes the
        // moment twice: this one was always read exactly, `operativeSignedAt` to the whole second before 1.166.0.
        val storedAt = sheet.text("operativeSignedBookingsSignedAt")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        if (storedAt == at && sheet.text("operativeSignatureImageBase64") == signature) return written.also { runs.found = it }
        if (!(engine.timesheetPersonMaySign(sheet) ?: noAnswer())) return Step.Refused(prepared.draftRefused)
        val exportedAtStored = sheet["exportedAtStored"] as? JsonPrimitive ?: noAnswer()
        val change = changeOf(prepared, sheet, exportedAtStored) ?: noAnswer()
        val actions = engine.signedTimesheetActions(change) ?: noAnswer()
        if ((engine.timesheetPersonSigned(sheet) ?: noAnswer()) && !actions.personMaySignAgain) return Step.NotNow
        val labour = when (val own = onSheet(session, prepared, sheet.takeIf { stored != null }, change as? JsonObject) ?: noAnswer()) {
            is Worked.Failed -> return Step.Refused(own.message)
            is Worked.Out -> own.labour
        }

        val signed = engine.timesheetOwnerSignNext(
            shown.sheet, at, prepared.name, signature, labour.liveLines, labour.liveBookings, prepared.selfSigned,
        ) ?: noAnswer()
        val next = withSignedCopy(session, request, prepared, labour.lines, signed, TimesheetSnapshotActions.OWNER_SIGN, actions.rebuildSnapshot, exportedAtStored, at)
        // The page's sheet, the empty one too: the plan then writes only what signing changes, so a note stored since stays.
        savePlanned(session, request, prepared, stored, shown.sheet, next, shown.bookings, at)?.let { return it }
        runs.sent++
        return written
    }

    private suspend fun TransactionWriter.rebuildSheet(session: Session, request: OwnSignRequest, prepared: Prepared, at: Long, runs: Runs): Step {
        val stored = read(pathOf(session, request)) ?: return Step.NotNow
        // Built since the page was drawn, by another device or by an earlier run whose answer was lost; or exported.
        val frozen = stored["weeklyReportOverride"] as? JsonObject ?: return Step.NotNow
        val sheet = engine.timesheetLoadedSheet(stored, request.documentId, session.timeZone, request.ownerUserIds, at) ?: noAnswer()
        val exportedAtStored = sheet["exportedAtStored"] as? JsonPrimitive ?: noAnswer()
        val change = if (prepared.ownManagerDays == null) null else changeOf(prepared, sheet, exportedAtStored) ?: noAnswer()
        val labour = when (val own = onSheet(session, prepared, sheet, change as? JsonObject) ?: noAnswer()) {
            is Worked.Failed -> return Step.Refused(own.message)
            is Worked.Out -> own.labour
        }
        val asSigned = engine.linesAsSigned(request.inputs, labour.lines, sheet) ?: noAnswer()
        if (!(engine.signedCopyNeedsRebuild(stored, frozen, asSigned) ?: noAnswer())) return Step.NotNow
        // Nobody signs or decides anything here, so the copy is made on the sheet as it is stored now, not as the page had it: late
        // extras, and an entry declined at signing and approved since, count as they stand now.
        val next = withSignedCopy(session, request, prepared, labour.lines, sheet, TimesheetSnapshotActions.SAVE, reopened = false, exportedAtStored, at)
        savePlanned(session, request, prepared, stored, sheet, next, bookingsShown = null, at)?.let { return it }
        runs.sent++
        return Step.Written((sheet["revision"] as? JsonPrimitive)?.intOrNull ?: 0)
    }

    private fun pathOf(session: Session, request: OwnSignRequest) = "organizations/${session.organizationId}/settings/${request.documentId}"

    /**
     * Writes what `timesheetSavePlan` says of [next], made on the sheet [loaded]. [bookingsShown]: the bookings on the
     * page when it was opened to sign; null when this save signs nothing. Null once handed to the server, else why it was not.
     */
    private suspend fun TransactionWriter.savePlanned(
        session: Session, request: OwnSignRequest, prepared: Prepared, stored: JsonObject?, loaded: JsonObject, next: JsonObject, bookingsShown: JsonArray?, at: Long,
    ): Step? {
        val plan = engine.timesheetSavePlan(JsonObject(buildMap {
            put("stored", stored ?: JsonNull)
            put("loaded", loaded)
            put("next", next)
            if (bookingsShown != null) put("bookingsShown", bookingsShown)
            put("writerUserId", JsonPrimitive(session.uid))
            put("writerIsReviewer", JsonPrimitive(false))
            put("subjectHasLineManager", JsonPrimitive(!prepared.selfSigned))
            put("organizationId", JsonPrimitive(session.organizationId))
            put("userId", JsonPrimitive(prepared.subjectId))
            put("documentId", JsonPrimitive(request.documentId))
            put("ownerUserIds", JsonArray(request.ownerUserIds.map(::JsonPrimitive)))
            put("timeZone", JsonPrimitive(session.timeZone))
            put("period", JsonObject(mapOf("startDayKey" to JsonPrimitive(request.startDayKey), "endDayKey" to JsonPrimitive(request.endDayKey))))
            put("nowMs", JsonPrimitive(at))
            put("makingChanges", JsonPrimitive(false))
        })) ?: noAnswer()
        val write = when (plan.text("action")) {
            "create", "update" -> SavePlanWrite.from(plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
            "refused" -> return (plan.text("refusal") ?: noAnswer()).let { if (it == prepared.changed) Step.Changed(it) else Step.Refused(it) }
            // A new signature always changes the sheet, and so does a copy that had no labour: `none` is no answer to either.
            else -> noAnswer()
        }
        val metadata = (plan["withWriteMetadata"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
        val path = pathOf(session, request)
        if (plan.text("action") == "create") {
            // Nothing is stored, so there is nothing to delete.
            if (write.write.remove.isNotEmpty()) noAnswer()
            create(path, write.write.set, withMetadata = metadata, serverTimeFields = write.serverTimeFields, tokens = write.tokens)
        } else {
            update(path, write.write, withMetadata = metadata, tokens = write.tokens, serverTimeFields = write.serverTimeFields)
        }
        return null
    }

    /** [signed] with the signed copy this save leaves (web `applyWeeklyReportOverride`): built, kept or cleared, as the rules say. */
    private suspend fun TransactionWriter.withSignedCopy(
        session: Session, request: OwnSignRequest, prepared: Prepared, lines: JsonArray, signed: JsonObject, action: String, reopened: Boolean,
        exportedAtStored: JsonPrimitive, at: Long,
    ): JsonObject {
        val step = engine.timesheetSnapshotStep(signed, action, reopened, prepared.selfSigned) ?: noAnswer()
        val name = JsonPrimitive(prepared.name.ifBlank { session.uid })
        val snapshot = engine.timesheetSignedSnapshot(JsonObject(mapOf(
            "sheet" to signed,
            "lines" to if (step.collectLines) engine.linesAsSigned(request.inputs, lines, signed) ?: noAnswer() else JsonArray(emptyList()),
            "approver" to JsonObject(mapOf("userId" to JsonPrimitive(session.uid), "name" to name)),
            "person" to JsonObject(mapOf("id" to JsonPrimitive(request.personId), "name" to name)),
            "approvedAtMs" to JsonPrimitive(at),
            "selfSigned" to JsonPrimitive(prepared.selfSigned),
            "policyState" to prepared.policyState,
            "timeZone" to JsonPrimitive(session.timeZone),
            "exportedAtStored" to exportedAtStored,
            "rebuildSnapshot" to JsonPrimitive(step.rebuildSnapshot),
            "refreshSignedMoney" to JsonPrimitive(step.refreshSignedMoney),
        ))) ?: noAnswer()
        val answer = snapshot as? JsonObject
        return when {
            answer == null -> if (signed["weeklyReportOverride"] is JsonObject) JsonObject(signed + ("weeklyReportOverride" to JsonNull)) else signed
            answer.flag("unchanged") == true -> signed
            else -> JsonObject(signed + ("weeklyReportOverride" to (answer["signedCopy"] as? JsonObject ?: noAnswer())))
        }
    }

    private companion object {
        /** Firestore's answers that say the commit was turned down. Any other failure leaves open whether it was saved. */
        val REFUSED = setOf(
            "invalid-argument", "not-found", "already-exists", "permission-denied", "failed-precondition", "aborted", "out-of-range", "unimplemented",
        )
    }
}
