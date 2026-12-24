package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canWritePayeClaim
import us.projectplanner.android.rulebook.claimEvidenceRemoved
import us.projectplanner.android.rulebook.expenseUpdateWriteFields
import us.projectplanner.android.rulebook.expenseValidationError
import us.projectplanner.android.rulebook.expenseWriteFields
import us.projectplanner.android.rulebook.parseOrganizationName
import us.projectplanner.android.rulebook.parsePayeClaimReports
import us.projectplanner.android.rulebook.parsePayeClaims
import us.projectplanner.android.rulebook.payeClaimEvidencePath
import us.projectplanner.android.rulebook.payeClaimEvidenceToDelete
import us.projectplanner.android.rulebook.payeClaimEvidenceWriteFields
import us.projectplanner.android.rulebook.payeClaimReportSnapshot
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.personalSiteAuditEvidence
import us.projectplanner.android.rulebook.priceWorkUpdateWriteFields
import us.projectplanner.android.rulebook.priceWorkValidationError
import us.projectplanner.android.rulebook.priceWorkWriteFields
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.util.UUID

/** The claim kinds as the rulebook names them (`PayeClaimKind`). */
object PayeClaimKinds {
    const val PRICE_WORK = "priceWork"
    const val EXPENSE = "expense"
}

/** The stable offline action ids of claims (wave 5 plan A69). The rulebook does not list them yet: it answers online only (P91). */
object PayeClaimActions {
    const val SAVE = "paye_claims.save"
    const val REVIEW = "paye_claims.review"
    const val REPORT = "paye_claims.report"
}

/** The Storage upload kind of claim evidence (`STORED_FILE_KINDS`). */
const val PAYE_CLAIM_EVIDENCE_KIND = "paye_claim_evidence"

/**
 * A piece of evidence picked but not uploaded yet (iOS `PendingPayeClaimEvidence`): [source] is uploaded on Add / Save
 * into the person's claim folder. [label] is the name stored ("Photo 1", the file's name); [kind] is `photo`, `file` or
 * `personalSiteAudit` (then [audit] is the parsed audit the frozen copy was made from).
 */
data class PendingClaimEvidence(val source: UploadSource, val label: String, val kind: String, val audit: JsonObject? = null)

/** What a claim action came to. The screen words each one. */
sealed interface ClaimOutcome {
    data object Saved : ClaimOutcome

    /** Saved; [message] is the rulebook's (Approve: "Approved 1 of 2."). */
    data class SavedWithMessage(val message: String) : ClaimOutcome

    /** Offline and online only: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : ClaimOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : ClaimOutcome

    /** The rulebook refused it ([message] is its words: a validation error, an upload refusal). Nothing written. */
    data class Refused(val message: String) : ClaimOutcome

    /** The server refused it or it could not be sent; [message] is the platform's, if any. */
    data class Failed(val message: String?) : ClaimOutcome

    /**
     * The server did not answer within `FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS` (known issue #128): saved on this
     * phone, waiting for the server. [confirmation] gives the final answer when it comes (never another WaitingForServer).
     */
    data class WaitingForServer(val confirmation: ServerConfirmation<ClaimOutcome>) : ClaimOutcome
}

/** What Generate report came to: the saved report as read back ([report], parsed), or why not. */
sealed interface ClaimReportOutcome {
    data class Saved(val report: JsonObject) : ClaimReportOutcome

    /** Saved, but it could not be read back: the list shows it, to be drawn again from there. */
    data object SavedNotReadBack : ClaimReportOutcome

    data class NotSaved(val outcome: ClaimOutcome) : ClaimReportOutcome

    /** The report's save is waiting for the server (known issue #128); [confirmation] reads it back once it lands. */
    data class WaitingForServer(val confirmation: ServerConfirmation<ClaimReportOutcome>) : ClaimReportOutcome
}

/**
 * Adds, edits, deletes and reviews PAYE price work and expenses, uploads their evidence and saves the claim report
 * (RULEBOOK §26, §24; parity A69). Every decision is the rulebook's; this class passes inputs and writes the answers.
 * iOS: `FirebaseBackend+PayeClaims.swift` (`addPriceWork`, `addExpense`, `updatePayeClaim`, `removePayeClaim`,
 * `discardPayeClaimEvidence`, `savePayeClaimReviews`, `savePayeClaimReport`, `uploadPayeClaimEvidence`).
 *
 * - Every action is gated with `offlineAvailability` (`paye_claims.save` / `.review` / `.report`) and
 *   `OFFLINE_ONLINE_ONLY_MESSAGE`, and waits for the server as iOS awaits (never "Pending sync").
 * - `createdAt`, `reviewedAt` and `generatedAt` are written as server time (owner Q28) beside
 *   `writeMetadataFields(uid, 'android')`.
 * - Evidence is uploaded with [StorageUploader] to `payeClaimEvidencePath`; a failed or refused save deletes what it
 *   uploaded, and an edit deletes the files it removed, both best effort through `payeClaimEvidenceToDelete`.
 * - No notices are sent (iOS sends none for claims).
 */
class PayeClaimEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val uploader: StorageUploader,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /**
     * App-wide: follows a held claim's late answer (known issue #128) even when the form is closed, or its view model
     * cleared, before the server answers, so a late refusal still deletes the uploads.
     */
    private val afterwards: CoroutineScope = afterwardsScope(),
    /**
     * Who is signed in now (Firebase Auth's uid), read before a late answer's file clean-up: it runs only for the person
     * who saved (known issue #128). Null: not checked (JVM tests).
     */
    private val signedInUid: (() -> String?)? = null,
) {
    /** Whether [action] (a [PayeClaimActions] id) may be pressed now. */
    suspend fun gate(action: String): ActionGate = gate.gate(action, online.value)

    /** The pick-time check of one evidence file (`uploadAllowed` for `paye_claim_evidence`, `photoPrepareRefusal`). */
    suspend fun checkEvidence(source: UploadSource): UploadCheckResult = uploader.check(PAYE_CLAIM_EVIDENCE_KIND, source)

    /**
     * Before a picked file is copied, when the picker told its size: `uploadAllowed` without bytes, so a file over the
     * 10 MB cap is refused before it is copied. Null: go on and copy it.
     */
    suspend fun checkEvidenceBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        uploader.checkBeforeCopy(PAYE_CLAIM_EVIDENCE_KIND, fileName, declaredType, sizeBytes)

    /**
     * The rulebook's shape check before upload, as iOS `AddPayeClaimSheet.draftError`: price work without evidence;
     * an expense with one placeholder per piece of evidence ([evidenceCount]), so "add evidence" is judged before upload.
     */
    suspend fun draftError(kind: String, draft: JsonObject, evidenceCount: Int, person: JsonObject, roster: List<JsonObject>, organizationId: String): Answered<String>? {
        if (kind == PayeClaimKinds.PRICE_WORK) return engine.priceWorkValidationError(draft, person, roster, organizationId)
        val placeholder = JsonObject(mapOf("path" to JsonPrimitive(""), "name" to JsonPrimitive(""), "kind" to JsonPrimitive("file")))
        val withEvidence = JsonObject(draft + ("evidence" to JsonArray(List(evidenceCount) { placeholder })))
        return engine.expenseValidationError(withEvidence, null, null)
    }

    /**
     * Add (when [editing] is null) or Save changes. [draft] is the form without evidence; [kept] the saved evidence the
     * person kept; [pending] is uploaded first, in order ([onUpload] hears "n of total"). [person] / [roster] are the
     * approver rows (`organizationId` set, iOS `PayeClaimPeople.approverRow`). [afterUploads], when given, is asked once the
     * uploads are done for the form's draft and kept evidence as they are then, as iOS `AddPayeClaimSheet.submit` builds
     * its draft after `ClaimEvidenceUpload.upload` (`PayeClaimsViews.swift:1137–1150`): a change made during the upload is
     * saved. [pending] stays what it was when Save was pressed, as iOS's `evidence` value copy (:1131).
     */
    suspend fun save(
        session: Session,
        kind: String,
        editing: JsonObject?,
        draft: JsonObject,
        kept: List<JsonObject>,
        pending: List<PendingClaimEvidence>,
        person: JsonObject,
        roster: List<JsonObject>,
        currency: String,
        afterUploads: (() -> Pair<JsonObject, List<JsonObject>>)? = null,
        onUpload: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ClaimOutcome {
        gateOutcome(PayeClaimActions.SAVE)?.let { return it }
        val org = session.organizationId
        val uid = session.uid
        val collection = collection(kind) ?: return ClaimOutcome.RulesUnavailable
        // Every object this save may have put in Storage, recorded before its upload starts (an upload that finishes
        // as Cancel lands can lose its success answer, so recording on success could leave a file behind).
        val stored = mutableListOf<String>()
        // Once the document write is sent (`onSending`) it may land even if this coroutine is cancelled: then the files
        // are kept until the server answers.
        var sent = false
        var keep = false
        // The writer answered (in time, or "waiting for the server"); a sent write without an answer was cancelled.
        var answered = false
        val late = LateServerAnswer()
        var after: List<JsonObject> = kept
        try {
            val uploaded = mutableListOf<JsonObject>()
            for ((i, piece) in pending.withIndex()) {
                onUpload(i, pending.size)
                when (val step = upload(org, uid, piece, stored)) {
                    is Step.Done -> uploaded += step.entry
                    is Step.Stop -> return step.outcome
                }
            }
            val (latestDraft, latestKept) = afterUploads?.invoke() ?: (draft to kept)
            after = latestKept + uploaded
            val full = JsonObject(latestDraft + ("evidence" to JsonArray(after)))
            val result = write(session, kind, collection, editing, full, person, roster, currency, late) { sent = true }
            answered = true
            if (result is ClaimOutcome.WaitingForServer) {
                // Firestore holds the document that names the uploads (known issue #128): they stay until it answers.
                keep = true
                val uploads = stored.toList()
                val written = after
                return ClaimOutcome.WaitingForServer(
                    ServerConfirmation.following(afterwards) {
                        // The answer reaches the page first; the files (a re-read may take seconds) are dealt with after.
                        result.confirmation.outcome().also {
                            afterwards.launch { lateClaimFiles(session, kind, collection, editing, written, uploads, saved = it == ClaimOutcome.Saved) }
                        }
                    },
                )
            }
            if (result !is ClaimOutcome.Saved) {
                sent = false
                return result
            }
            keep = true
            afterSaved(session, editing, after)
            return ClaimOutcome.Saved
        } finally {
            // A refused, failed or cancelled save deletes what it uploaded (best effort, `payeClaimEvidenceToDelete`),
            // also when the person pressed Cancel mid-upload.
            if (!keep && !sent && stored.isNotEmpty()) {
                withContext(NonCancellable) {
                    discard(session, stored.map { JsonObject(mapOf("path" to JsonPrimitive(it))) })
                }
            }
            // Cancelled (form closed) after the claim was sent: Firestore still holds it, so its late answer is followed
            // app-wide (known issue #128).
            if (sent && !answered) {
                val uploads = stored.toList()
                val written = after
                afterwards.launch { lateClaimFiles(session, kind, collection, editing, written, uploads, saved = late.await() == null) }
            }
        }
    }

    /**
     * The files after a held claim's late answer (known issue #128): a saved edit deletes the evidence it removed; a
     * refusal deletes what this save uploaded, as a refusal in time does. Skipped when someone else is signed in now.
     * A refused EDIT first reads the claim again ([stillUnreferenced]): a later edit made from this phone's copy, which
     * showed these uploads, may name them.
     */
    private suspend fun lateClaimFiles(
        session: Session,
        kind: String,
        collection: String,
        editing: JsonObject?,
        after: List<JsonObject>,
        uploads: List<String>,
        saved: Boolean,
    ) {
        if (!stillSignedIn(session)) return
        if (saved) return afterSaved(session, editing, after)
        if (uploads.isEmpty()) return
        val entries = uploads.map { JsonObject(mapOf("path" to JsonPrimitive(it))) }
        val gone = if (editing == null) entries else stillUnreferenced(session, kind, collection, editing, entries) ?: return
        discard(session, gone)
    }

    /**
     * Of [uploads], those the claim as read now does not name (`parsePriceWorkDocument` / `parseExpenseDocument`, then
     * `claimEvidenceRemoved(uploads, currentEvidence)`): every upload when the claim is gone; null (keep them all) when
     * it cannot be read or the rules did not answer.
     */
    private suspend fun stillUnreferenced(
        session: Session,
        kind: String,
        collection: String,
        editing: JsonObject,
        uploads: List<JsonObject>,
    ): List<JsonObject>? {
        val id = editing.text("id") ?: return null
        val org = session.organizationId
        return when (val read = reader.serverThenCache("organizations/$org/$collection/$id")) {
            DocumentRead.Missing -> uploads
            is DocumentRead.Failed -> null
            is DocumentRead.Found -> {
                val claim = engine.parsePayeClaims(kind, listOf(StoredDocument(id, FirestoreJson.document(read.data))), session.timeZone, org)
                    ?.firstOrNull() ?: return null
                val current = (claim["evidence"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
                engine.claimEvidenceRemoved(uploads, current)
            }
        }
    }

    /** The person who saved is still the one signed in (or the check is off). */
    private fun stillSignedIn(session: Session): Boolean = signedInUid?.let { it() == session.uid } ?: true

    /** After a saved edit: the evidence the edit removed goes (best effort, `claimEvidenceRemoved`). */
    private suspend fun afterSaved(session: Session, editing: JsonObject?, after: List<JsonObject>) {
        if (editing == null) return
        val before = (editing["evidence"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        engine.claimEvidenceRemoved(before, after)?.let { discard(session, it) }
    }

    /** Delete: the person's own item (`canWritePayeClaim`); its evidence goes too while Storage allows it (best effort). */
    suspend fun delete(session: Session, kind: String, item: JsonObject): ClaimOutcome {
        gateOutcome(PayeClaimActions.SAVE)?.let { return it }
        val itemUserId = item.text("userId").orEmpty()
        val allowed = engine.canWritePayeClaim(session.uid, itemUserId) ?: return ClaimOutcome.RulesUnavailable
        if (!allowed) return ClaimOutcome.Failed(null)
        val collection = collection(kind) ?: return ClaimOutcome.RulesUnavailable
        val id = item.text("id") ?: return ClaimOutcome.Failed(null)
        val path = "organizations/${session.organizationId}/$collection/$id"
        when (val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { delete(path) }) {
            is TransactionResult.Committed -> Unit
            TransactionResult.RulesUnavailable -> return ClaimOutcome.RulesUnavailable
            TransactionResult.NotAllowed -> return ClaimOutcome.Failed(null)
            is TransactionResult.Failed -> return ClaimOutcome.Failed(result.message)
        }
        discard(session, (item["evidence"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty())
        return ClaimOutcome.Saved
    }

    /**
     * Approve: the review plan's writes (`payeClaimReviewWrites` → `writes: [{ docId, fields }]`) in one batch, each
     * with `reviewedAt` as server time, then the plan's `message`. iOS: `savePayeClaimReviews`.
     */
    suspend fun approve(session: Session, plan: JsonObject): ClaimOutcome {
        gateOutcome(PayeClaimActions.REVIEW)?.let { return it }
        val collection = engine.textConstant("PAYE_CLAIM_REVIEWS_COLLECTION") ?: return ClaimOutcome.RulesUnavailable
        val writes = (plan["writes"] as? JsonArray)?.map { it as? JsonObject ?: return ClaimOutcome.RulesUnavailable } ?: return ClaimOutcome.RulesUnavailable
        val message = plan.text("message") ?: return ClaimOutcome.RulesUnavailable
        val ops = writes.map { write ->
            val docId = write.text("docId") ?: return ClaimOutcome.RulesUnavailable
            val fields = write["fields"] as? JsonObject ?: return ClaimOutcome.RulesUnavailable
            BatchWrite.SetDocument(
                "organizations/${session.organizationId}/$collection/$docId", fields,
                withMetadata = true, serverTimeFields = listOf("reviewedAt"),
            )
        }
        if (ops.isEmpty()) return ClaimOutcome.SavedWithMessage(message)
        val late = LateServerAnswer()
        val written = writer.batch(ops, session.uid, SyncWriteTrigger.USER_ACTION, wait = null, onSettledAfterTimeout = late.onSettled)
        fun withMessage(outcome: ClaimOutcome) = if (outcome == ClaimOutcome.Saved) ClaimOutcome.SavedWithMessage(message) else outcome
        return when (val outcome = outcomeOf(written, late, isCreate = true)) {
            is ClaimOutcome.WaitingForServer -> ClaimOutcome.WaitingForServer(ServerConfirmation { withMessage(outcome.confirmation.outcome()) })
            else -> withMessage(outcome)
        }
    }

    /**
     * Generate report: saves the frozen copy (`payeClaimReportSnapshot`, written once, `generatedAt` server time) and
     * reads it back from the server, so the PDF is drawn from the saved copy. The name is the person's
     * `personSignatureName` (first name and surname, else their email). iOS: `savePayeClaimReport`.
     */
    suspend fun saveReport(
        session: Session,
        kind: String,
        subject: JsonObject,
        currency: String,
        rangeStart: String,
        rangeEnd: String,
        items: List<JsonObject>,
    ): ClaimReportOutcome {
        gateOutcome(PayeClaimActions.REPORT)?.let { return ClaimReportOutcome.NotSaved(it) }
        val unavailable = ClaimReportOutcome.NotSaved(ClaimOutcome.RulesUnavailable)
        val collection = engine.textConstant("PAYE_CLAIM_REPORTS_COLLECTION") ?: return unavailable
        val userName = personName(subject) ?: return unavailable
        // The company's name as its record holds it now, else the one this session opened with (web `orgDoc?.name ??
        // organization.name`): the saved report is a frozen copy, so an old name would stay on it.
        val companyName = (reader.serverThenCache("organizations/${session.organizationId}") as? DocumentRead.Found)
            ?.let { engine.parseOrganizationName(FirestoreJson.document(it.data)) }?.takeIf(String::isNotBlank) ?: session.organizationName
        val input = JsonObject(
            mapOf(
                "kind" to JsonPrimitive(kind),
                "userId" to JsonPrimitive(subject.text("id").orEmpty()),
                "userName" to JsonPrimitive(userName),
                "companyName" to JsonPrimitive(companyName),
                "currency" to JsonPrimitive(currency),
                "rangeStart" to JsonPrimitive(rangeStart),
                "rangeEnd" to JsonPrimitive(rangeEnd),
                "items" to JsonArray(items),
                "generatedBy" to JsonPrimitive(session.uid),
            ),
        )
        val snapshot = engine.payeClaimReportSnapshot(input) ?: return unavailable
        val id = newId()
        val path = "organizations/${session.organizationId}/$collection/$id"
        val late = LateServerAnswer()
        val written = writer.create(
            path, snapshot, session.uid, SyncWriteTrigger.USER_ACTION,
            withMetadata = true, serverTimeFields = listOf("generatedAt"), wait = null, onSettledAfterTimeout = late.onSettled,
        )
        return when (val outcome = outcomeOf(written, late, isCreate = true)) {
            ClaimOutcome.Saved -> readBack(path, id)
            // Known issue #128: read back once the server has it.
            is ClaimOutcome.WaitingForServer -> ClaimReportOutcome.WaitingForServer(
                ServerConfirmation {
                    when (val final = outcome.confirmation.outcome()) {
                        ClaimOutcome.Saved -> readBack(path, id)
                        else -> ClaimReportOutcome.NotSaved(final)
                    }
                },
            )
            else -> ClaimReportOutcome.NotSaved(outcome)
        }
    }

    /** The saved report as the server has it, so the PDF is drawn from the saved copy. */
    private suspend fun readBack(path: String, id: String): ClaimReportOutcome {
        val read = reader.serverOnly(path) as? DocumentRead.Found ?: return ClaimReportOutcome.SavedNotReadBack
        val parsed = engine.parsePayeClaimReports(listOf(StoredDocument(id, FirestoreJson.document(read.data))))?.firstOrNull()
            ?: return ClaimReportOutcome.SavedNotReadBack
        return ClaimReportOutcome.Saved(parsed)
    }

    /** The person's name on a claim and its report: `personSignatureName` (P79 (a)). Null when the engine had no answer. */
    suspend fun personName(person: JsonObject): String? = engine.personSignatureName(person)

    // MARK: - Plumbing

    private sealed interface Step {
        data class Done(val entry: JsonObject) : Step
        data class Stop(val outcome: ClaimOutcome) : Step
    }

    /**
     * Uploads one piece; its path is added to [stored] just before the upload starts (for the clean-up of a failed or
     * cancelled save, which then also tries a path whose upload never landed: that delete fails and is ignored).
     */
    private suspend fun upload(org: String, uid: String, piece: PendingClaimEvidence, stored: MutableList<String>): Step {
        val unavailable = Step.Stop(ClaimOutcome.RulesUnavailable)
        val outcome = uploader.upload(PAYE_CLAIM_EVIDENCE_KIND, piece.source, onStarting = { stored += it }) { extension ->
            engine.payeClaimEvidencePath(org, uid, nowMs(), extension)?.value
        }
        val (path, type) = when (outcome) {
            is UploadOutcome.Uploaded -> outcome.path to outcome.contentType
            is UploadOutcome.Refused -> return Step.Stop(ClaimOutcome.Refused(outcome.message))
            UploadOutcome.RulesUnavailable -> return unavailable
            is UploadOutcome.Failed -> return Step.Stop(ClaimOutcome.Failed(outcome.message))
        }
        val entry = if (piece.audit != null) {
            engine.personalSiteAuditEvidence(piece.audit, path)?.value
        } else {
            engine.payeClaimEvidenceWriteFields(
                JsonObject(
                    mapOf(
                        "path" to JsonPrimitive(path), "name" to JsonPrimitive(piece.label),
                        "kind" to JsonPrimitive(piece.kind), "contentType" to JsonPrimitive(type),
                    ),
                ),
            )
        }
        if (entry == null) return unavailable
        return Step.Done(entry)
    }

    private suspend fun write(
        session: Session,
        kind: String,
        collection: String,
        editing: JsonObject?,
        draft: JsonObject,
        person: JsonObject,
        roster: List<JsonObject>,
        currency: String,
        late: LateServerAnswer,
        onSending: () -> Unit,
    ): ClaimOutcome {
        val org = session.organizationId
        val uid = session.uid
        val priceWork = kind == PayeClaimKinds.PRICE_WORK
        val refusal = if (priceWork) engine.priceWorkValidationError(draft, person, roster, org) else engine.expenseValidationError(draft, org, uid)
        refusal ?: return ClaimOutcome.RulesUnavailable
        refusal.value?.let { return ClaimOutcome.Refused(it) }
        if (editing == null) {
            val fields = (
                if (priceWork) engine.priceWorkWriteFields(uid, draft, person, roster, currency, org)
                else engine.expenseWriteFields(uid, draft, currency, org)
                ) ?: return ClaimOutcome.RulesUnavailable
            val doc = fields.value ?: return ClaimOutcome.Failed(null)
            // iOS awaits `setData`: the answer is the server's (online only anyway), here for at most 15 s (#128).
            return outcomeOf(
                writer.create(
                    "organizations/$org/$collection/${newId()}", doc, uid, SyncWriteTrigger.USER_ACTION,
                    withMetadata = true, serverTimeFields = listOf("createdAt"), wait = null, onSettledAfterTimeout = late.onSettled,
                    onSending = onSending,
                ),
                late, isCreate = true,
            )
        }
        val answer = (
            if (priceWork) engine.priceWorkUpdateWriteFields(editing, uid, draft, person, roster, org)
            else engine.expenseUpdateWriteFields(editing, uid, draft, org)
            ) ?: return ClaimOutcome.RulesUnavailable
        val change = answer.value ?: return ClaimOutcome.Failed(null)
        val write = RulebookWrite.fromAnswer(change) ?: return ClaimOutcome.RulesUnavailable
        val id = editing.text("id") ?: return ClaimOutcome.Failed(null)
        return outcomeOf(
            writer.update(
                "organizations/$org/$collection/$id", write, uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null,
                onSettledAfterTimeout = late.onSettled, onSending = onSending,
            ),
            late, isCreate = false,
        )
    }

    /**
     * A write that asked for the server's answer: [WriteResult.PendingSync] means the 15 s ran out (known issue #128),
     * so the outcome waits for the server's late answer, read as an answer in time is ([FirestoreWriter.outcomeOf]).
     */
    private fun outcomeOf(result: WriteResult, late: LateServerAnswer, isCreate: Boolean): ClaimOutcome =
        if (result != WriteResult.PendingSync) outcomeOf(result)
        else ClaimOutcome.WaitingForServer(ServerConfirmation { late.await()?.let { outcomeOf(writer.outcomeOf(it, isCreate)) } ?: ClaimOutcome.Saved })

    /** Best effort, as iOS `discardPayeClaimEvidence`: only the paths `payeClaimEvidenceToDelete` gives. */
    private suspend fun discard(session: Session, evidence: List<JsonObject>) {
        if (evidence.isEmpty()) return
        val paths = engine.payeClaimEvidenceToDelete(evidence, session.organizationId, session.uid, nowMs()) ?: return
        // Checked again just before each delete: a late clean-up may have read the claim for seconds, and someone else
        // may sign in between two files (known issue #128).
        uploader.deleteEach(paths) { stillSignedIn(session) }
    }

    private suspend fun collection(kind: String): String? =
        engine.textConstant(if (kind == PayeClaimKinds.EXPENSE) "EXPENSE_ITEMS_COLLECTION" else "PRICE_WORK_ITEMS_COLLECTION")

    private suspend fun gateOutcome(action: String): ClaimOutcome? = when (val g = gate(action)) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> ClaimOutcome.Offline(g.message)
        ActionGate.RulesUnavailable -> ClaimOutcome.RulesUnavailable
    }

    private fun outcomeOf(result: WriteResult): ClaimOutcome = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite, WriteResult.PendingSync -> ClaimOutcome.Saved
        is WriteResult.Refused -> ClaimOutcome.Refused(result.message)
        WriteResult.RulesUnavailable -> ClaimOutcome.RulesUnavailable
        WriteResult.NotAllowed -> ClaimOutcome.Failed(null)
        is WriteResult.Failed -> ClaimOutcome.Failed(result.message)
    }
}
