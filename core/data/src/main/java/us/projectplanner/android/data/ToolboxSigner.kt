package us.projectplanner.android.data

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreValues
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.healthSafetyDocumentWriteFields
import us.projectplanner.android.rulebook.healthSafetyIssueStatuses
import us.projectplanner.android.rulebook.healthSafetySignatureRemovalWrites
import us.projectplanner.android.rulebook.healthSafetySignatureWriteFields
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.healthSafetySignedOfflineLabel
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.serverErrorReason
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxTakeBackCopy

/** One signature to save: what the sign page holds (iOS `HSSignTalkView`'s submit, `signTalk`'s arguments). */
data class ToolboxSignRequest(
    val jobId: String,
    val isSmallWorks: Boolean,
    val issueId: String,
    /**
     * The person's own signature row on the issue (the pending row written when the talk was issued to them): its id and
     * stored user id. iOS `signTalk` signs that row (`signatures[idx]`), so the entry lands under the same
     * `signatureRecords` key the issue already names.
     */
    val signatureId: String,
    val userId: String,
    /** The signature drawn on the pad, as base64 PNG (`healthSafetySignatureImageSpec`). */
    val signatureImageBase64: String,
    /** The person's other rows on the issue: sent to them under an old and a new login. All are signed at once, or the talk never finishes. */
    val others: List<OwnSignatureRow> = emptyList(),
)

/** One of a person's own signature rows on an issue: its id and its stored user id. */
data class OwnSignatureRow(val signatureId: String, val userId: String)

/** What removing an issued talk or RAMS came to (iOS `removeIssue`'s saved / not saved). */
sealed interface IssueRemoveOutcome {
    /** The issue and its signatures are gone from the job's H&S document. */
    data object Saved : IssueRemoveOutcome

    /** The stored document no longer has the issue (removed elsewhere): nothing written. */
    data object NothingToRemove : IssueRemoveOutcome

    /**
     * Nothing written, said with the rulebook's [message] alone: somebody has signed the talk, or it has gone out
     * (`toolboxTalkTakeBackRefusal`), or there is no connection (`TOOLBOX_TAKE_BACK_COPY`).
     */
    data class Refused(val message: String) : IssueRemoveOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : IssueRemoveOutcome

    /** The server refused it, or it could not run; [message] is the reason. */
    data class Failed(val message: String) : IssueRemoveOutcome
}

/** A signature sent from this phone: the issue and the signed row's id ([ToolboxSignRequest.signatureId]). */
data class PendingSignature(val issueId: String, val signatureId: String)

/** What one signature came to. The screen words each one; none of them is a guess. */
sealed interface ToolboxSignOutcome {
    /** The server confirmed it. */
    data object Saved : ToolboxSignOutcome

    /**
     * Kept on this phone and sent when the connection returns (`health_safety.sign_toolbox_talk` is allowed offline,
     * RULEBOOK §2), or the server has not confirmed it yet; [label] is `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL`.
     */
    data class PendingSync(val label: String) : ToolboxSignOutcome

    /** Offline and the rulebook keeps signing online only: nothing written; [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. */
    data class Offline(val message: String) : ToolboxSignOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : ToolboxSignOutcome

    /** Nothing to sign with (no drawing, no row), or the rulebook's `syncWriteAllowed` refused the write: nothing written. */
    data object Invalid : ToolboxSignOutcome

    /** The server refused it, or it could not be sent; [message] is the reason. */
    data class Failed(val message: String) : ToolboxSignOutcome

    /** The job's Health & Safety page is full, now or when a signature kept to sync was sent: [message] is the rulebook's, said alone. */
    data class PageFull(val message: String) : ToolboxSignOutcome

    /**
     * A signature kept to sync ([PendingSync]) that the server refused later (iOS `queueOfflineSignature`'s "Your
     * signature made offline was not saved. … Please sign again."); [message] is why in plain words, null when it gave none.
     * [lost]: kept before the app was closed, and the server's copy does not have it (iOS `applyPendingSignatures`' "A
     * signature you made while offline did not reach the server.").
     */
    data class LateFailed(val message: String?, val lost: Boolean = false) : ToolboxSignOutcome

    /** This row's signature is already being saved (a second tap on Submit): nothing written, and nothing to say. */
    data object AlreadySigning : ToolboxSignOutcome
}

/**
 * Signs a toolbox talk or RAMS (parity A54), as iOS `ProjectHealthSafetyViewModel.signTalk` →
 * `FirebaseBackend.saveHealthSafetySignature` / `queueHealthSafetySignature`:
 *
 * 1. `offlineAvailability('health_safety.sign_toolbox_talk')` (RULEBOOK §2, 1.96.0: allowed offline);
 * 2. `healthSafetySignatureWriteFields({ issueId, userId, signatureId, status: 'signed', readConfirmed: true,
 *    signatureImageBase64, signedAt })` → one partial update of the job's shared H&S document
 *    (`healthSafetyDocumentIds(jobId, isSmallWorks)`, first id): each of the person's rows on the issue as its entry at its
 *    field path, the picture in it, plus one `arrayUnion` of their rows onto `signatures`, which the rulebook gives without
 *    the picture (1.198.0), with the write metadata; `signedAt` written as a Timestamp, as iOS
 *    `healthSafetySignatureUpdate`. A job whose H&S document is missing is refused with the rulebook's
 *    `EDIT_OF_MISSING_DOCUMENT_MESSAGE` (`editOfMissingDocumentIsRefused`, the writer's rule for every edit); iOS
 *    creates the document there instead (known issue #260);
 * 3. once the server has it, the issue statuses (`healthSafetyIssueStatus` of the stored issues with the stored
 *    signatures) are saved in one transaction through `healthSafetyDocumentWriteFields`, which writes each in its stored
 *    word, as iOS `persist(fields: ["issues"])` after `recalculateIssueStatuses`. Only the `status` of an issue whose
 *    answer changed is changed; every other stored field is written back exactly as read ([StoredRows]).
 *
 * The write runs on Firestore's own queue: offline it is held on this phone and the live page shows the signature at
 * once, marked with `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL` while the document still holds the unconfirmed write.
 */
class ToolboxSigner(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    /** Outlives the page, so the status save after a late confirmation is never cut. */
    private val scope: CoroutineScope,
    private val kept: KeptSignatures = KeptSignatures.None,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val gate = OfflineGate(engine)

    /** The rows being signed now: each save adds one row to `signatures`, so a second tap would add another. */
    private val signing = ConcurrentHashMap.newKeySet<ToolboxSignRequest>()

    /** A late refusal of a signature on [jobId]'s talk or RAMS that [uid] has not been told of yet. */
    private class Untold(val uid: String, val jobId: String, val failure: ToolboxSignOutcome, val kept: KeptSignature? = null)

    private val untold = MutableStateFlow<List<Untold>>(emptyList())

    /**
     * [uid]'s signatures on [jobId] kept to sync that the server refused later ([ToolboxSignOutcome.LateFailed]), each told
     * once: on that job's Health & Safety page if it is open, else when it is next opened (iOS
     * `PendingToolboxSignatureStore.entries(organizationId:jobId:)`), or [ToolboxSignOutcome.PageFull]. One refused with the app
     * closed: [checkKept].
     */
    fun lateFailures(uid: String, jobId: String): Flow<ToolboxSignOutcome> = untold.transform { waiting ->
        for (one in waiting) if (one.uid == uid && one.jobId == jobId && one in untold.getAndUpdate { it - one }) {
            one.kept?.let { kept.remove(setOf(it)) }
            emit(one.failure)
        }
    }

    /** What an earlier run of the app left unanswered: no answer to it can reach this one. */
    private val fromBefore = kept.all()

    private val _unconfirmed = MutableStateFlow(fromBefore.map { PendingSignature(it.issueId, it.signatureId) }.toSet())

    /**
     * The signatures this phone has sent and the server has not confirmed yet (iOS `pendingSyncSignatureKeys`), by
     * issue id and the signed row's id, so only those show `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL`. Kept after the app
     * closes too ([KeptSignatures]); Firestore keeps the write itself.
     */
    val unconfirmed: StateFlow<Set<PendingSignature>> = _unconfirmed.asStateFlow()

    /**
     * The person's signatures on [jobId]'s page as the server has them ([signed]: whether each row is signed), read with
     * nothing of this phone's still waiting. What an earlier run of the app kept is answered by that (iOS
     * `PendingToolboxSignatureRules.overlay`): signed there, it is no longer marked; not signed there, it never arrived and
     * is told ([lateFailures]); a talk that is gone is told to nobody. This run's own have their answer coming.
     */
    fun checkKept(session: Session, jobId: String, signed: Map<PendingSignature, Boolean>) {
        val answered = fromBefore.filter { it.organizationId == session.organizationId && it.uid == session.uid && it.jobId == jobId }
            .toSet().intersect(kept.all())
        if (answered.isEmpty()) return
        kept.remove(answered)
        val marks = answered.map { PendingSignature(it.issueId, it.signatureId) }.toSet()
        _unconfirmed.update { it - marks }
        val lost = marks.filter { signed[it] == false }
        if (lost.isNotEmpty()) untold.update { it + Untold(session.uid, jobId, ToolboxSignOutcome.LateFailed(null, lost = true)) }
    }

    suspend fun sign(session: Session, request: ToolboxSignRequest): ToolboxSignOutcome {
        val row = request.copy(signatureImageBase64 = "", others = emptyList())
        if (!signing.add(row)) return ToolboxSignOutcome.AlreadySigning
        return try {
            signOnce(session, request)
        } finally {
            signing.remove(row)
        }
    }

    private suspend fun signOnce(session: Session, request: ToolboxSignRequest): ToolboxSignOutcome {
        when (val answer = gate.gate(SIGN_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return ToolboxSignOutcome.Offline(answer.message)
            ActionGate.RulesUnavailable -> return ToolboxSignOutcome.RulesUnavailable
        }
        if (request.signatureImageBase64.isBlank() || request.issueId.isBlank() || request.userId.isBlank()) {
            return ToolboxSignOutcome.Invalid
        }
        val label = engine.healthSafetySignedOfflineLabel() ?: return ToolboxSignOutcome.RulesUnavailable
        val documentId = engine.healthSafetyDocumentIds(request.jobId, request.isSmallWorks)?.firstOrNull()
            ?: return ToolboxSignOutcome.RulesUnavailable
        if ('/' in documentId || session.organizationId.isBlank()) return ToolboxSignOutcome.Invalid
        val path = siteDocumentPath(session.organizationId, "settings", documentId)

        val signedAt = nowMs()
        val own = (listOf(OwnSignatureRow(request.signatureId, request.userId)) + request.others.filter { it.userId.isNotBlank() }).distinct()
        val writes = own.map { mine ->
            engine.healthSafetySignatureWriteFields(JsonObject(buildMap {
                put("issueId", JsonPrimitive(request.issueId))
                put("userId", JsonPrimitive(mine.userId))
                if (mine.signatureId.isNotBlank()) put("signatureId", JsonPrimitive(mine.signatureId))
                put("status", JsonPrimitive("signed"))
                put("readConfirmed", JsonPrimitive(true))
                put("signatureImageBase64", JsonPrimitive(request.signatureImageBase64))
                put("signedAt", JsonPrimitive(signedAt))
            })) ?: return ToolboxSignOutcome.RulesUnavailable
        }

        // The instants the builder passed through as epoch ms are written as Timestamps (iOS `native(_:)`), and the
        // array rows are unioned onto `signatures` (iOS `FieldValue.arrayUnion`). Plumbing: the fields are the rulebook's.
        val tokens = LinkedHashMap<String, Any?>()
        val fields = LinkedHashMap<String, JsonElement>()
        for (write in writes) fields[write.fieldPath.joinToString(".")] = instantsTokenized(write.value, tokens)
        val union = writer.arrayUnion(writes.map { FirestoreValues.convert(instantsTokenized(it.arrayRow, tokens), tokens) })
        tokens[ARRAY_UNION_TOKEN] = union
        fields[SIGNATURES_FIELD] = JsonPrimitive(ARRAY_UNION_TOKEN)

        // One save, so one mark: the row the page shows stands for all of them.
        val sent = PendingSignature(request.issueId, request.signatureId)
        val keep = KeptSignature(session.organizationId, session.uid, request.jobId, request.issueId, request.signatureId)
        val afterConfirmed: (Throwable?) -> Unit = { error ->
            _unconfirmed.update { it - sent }
            // A refusal stays kept until it is told, so closing the app first does not lose it.
            if (error == null) kept.remove(setOf(keep))
            if (error == null) scope.launch { saveIssueStatuses(session, path, request.jobId) }
            else scope.launch {
                // Read as the writer reads any refusal (`editOfMissingDocumentIsRefused`), so a deleted document is
                // worded by the rulebook; otherwise the rulebook's reason, or none (the page then says its own sentence).
                val refusal = writer.outcomeOf(error)
                val words = (refusal as? WriteResult.Refused)?.message ?: engine.serverErrorReason((refusal as? WriteResult.Failed)?.code)?.value
                val full = (refusal as? WriteResult.Failed)?.let { healthSafetyPageFull(engine, it.code, it.serverWords) }
                val failure = full?.let(ToolboxSignOutcome::PageFull) ?: ToolboxSignOutcome.LateFailed(words?.trim()?.ifEmpty { null })
                untold.update { it + Untold(session.uid, request.jobId, failure, keep) }
            }
        }
        val update = RulebookWrite(JsonObject(fields))
        // Marked before the write is handed over, so a late answer that comes at once still clears it.
        _unconfirmed.update { it + sent }
        kept.add(keep)
        val result = writer.update(
            path = path,
            write = update,
            uid = session.uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = true,
            tokens = tokens,
            // Without a signal nobody can answer: it is kept at once, as iOS (which waits only online).
            wait = if (online.value) writer.waitMillis else 0,
            onSettledAfterTimeout = afterConfirmed,
        )
        if (result != WriteResult.PendingSync) {
            _unconfirmed.update { it - sent }
            kept.remove(setOf(keep))
        }
        return when (result) {
            WriteResult.Saved, WriteResult.NothingToWrite -> {
                scope.launch { saveIssueStatuses(session, path, request.jobId) }
                ToolboxSignOutcome.Saved
            }
            WriteResult.PendingSync -> ToolboxSignOutcome.PendingSync(label)
            WriteResult.RulesUnavailable -> ToolboxSignOutcome.RulesUnavailable
            // `syncWriteAllowed` refused the trigger: it has no words of its own, so the page says it was not saved.
            WriteResult.NotAllowed -> ToolboxSignOutcome.Invalid
            is WriteResult.Refused -> ToolboxSignOutcome.Failed(result.message)
            is WriteResult.Failed -> healthSafetyPageFull(engine, result.code, result.serverWords)?.let(ToolboxSignOutcome::PageFull) ?: ToolboxSignOutcome.Failed(result.message)
        }
    }

    /**
     * iOS `recalculateIssueStatuses` then `persist(fields: ["issues"])`, after the signature is on the server: reads the
     * stored document, asks `healthSafetyIssueStatus` for each issue with the stored signatures, and when an answer
     * differs from the stored status writes the issues through `healthSafetyDocumentWriteFields`. Nothing when nothing
     * changed. A failure is not shown (the signature itself is saved; the page reads each issue's status from the
     * rulebook anyway). Returns whether a write was committed (tests).
     */
    internal suspend fun saveIssueStatuses(session: Session, path: String, jobId: String): Boolean = try {
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction false
            val parsed = engine.parseHealthSafetyDocument(stored, jobId, session.timeZone) ?: noAnswer()
            val issues = parsed.siteRows("issues")
            val statuses = engine.healthSafetyIssueStatuses(issues, parsed.siteRows("signatures")) ?: noAnswer()
            val changed = HashMap<String, String>()
            issues.forEachIndexed { index, issue ->
                val id = issue.text("id") ?: return@forEachIndexed
                if (issue.text("status") != statuses[index]) changed[id] = statuses[index]
            }
            if (changed.isEmpty()) return@transaction false
            val rows = (stored["issues"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: return@transaction false
            val next = JsonArray(rows.map { row ->
                val status = row.text("id")?.trim()?.let { changed[it] } ?: return@map row
                JsonObject(row + (STATUS_FIELD to JsonPrimitive(status)))
            })
            val (tokenized, tokens) = StoredRows.tokenized(next) { seconds, nanos -> timestamp(seconds, nanos) }
            val answer = engine.healthSafetyDocumentWriteFields(stored, JsonObject(mapOf(ISSUES_FIELD to tokenized))) ?: noAnswer()
            val write = RulebookWrite.fromAnswer(answer) ?: noAnswer()
            if (write.isEmpty) return@transaction false
            update(path, write, withMetadata = true, tokens = tokens)
            true
        }
        (result as? TransactionResult.Committed)?.value == true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /**
     * iOS `ProjectHealthSafetyViewModel.removeIssue` (the tracking page's "Remove", and a scheduled talk's Cancel) →
     * `persist(removedIds: ["issues": [issueId]], signatureRemovals: [(issueId, nil)])` → `saveHealthSafetyData`: one
     * transaction that reads every copy of the job's H&S document (`healthSafetyDocumentIds`) and, when
     * `toolboxTalkTakeBackRefusal` lets the talk go ([takeBack]; the iPhone does not ask it), writes each copy's `issues`
     * without the issue through `healthSafetyDocumentWriteFields` with `removedIds` (so removing the last issue writes the
     * empty list, RULEBOOK 1.9.0), deletes its `signatureRecords` entries, writes the `signatures` array without its rows and
     * deletes each picture kept as a document of its own (`healthSafetySignatureRemovalWrites`), with
     * `writeMetadataFields(uid, 'android')`. Every other row and every other signature is written back exactly as read
     * ([StoredRows]). Which stored row is the issue is `normalizeDocumentId` on both ids. iOS also writes the other issues'
     * recalculated statuses in the same save; Android leaves them as stored (the page reads each status from the rulebook,
     * and signing saves them). Runs to the end once started ([NonCancellable]): leaving the page never cuts it half way.
     */
    suspend fun removeIssue(session: Session, jobId: String, isSmallWorks: Boolean, issueId: String): IssueRemoveOutcome = withContext(NonCancellable) {
        if (issueId.isBlank() || session.organizationId.isBlank()) return@withContext IssueRemoveOutcome.NothingToRemove
        val paths = healthSafetyPaths(engine, session.organizationId, jobId, isSmallWorks) ?: return@withContext IssueRemoveOutcome.RulesUnavailable
        val copy = engine.toolboxTakeBackCopy() ?: return@withContext IssueRemoveOutcome.RulesUnavailable
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            takeBack(engine, session, jobId, hsStoredCopies(paths), issueId, userId = null, nowMs(), copy) { withoutIssue(it, issueId) }
        }
        takeBackOutcome(engine, copy, result)
    }

    /** What [stored] loses with the issue; null when it holds nothing of it. */
    private suspend fun TransactionWriter.withoutIssue(stored: JsonObject, issueId: String): HsTakenOut? {
        val rows = storedHsRows(stored, ISSUES_FIELD)
        val keys = engine.normalizeDocumentIds(rows.map { it.text("id").orEmpty() } + issueId) ?: noAnswer()
        val kept = rows.filterIndexed { index, _ -> keys[index] != keys.last() }
        val removal = engine.healthSafetySignatureRemovalWrites(stored, listOf(issueId to null)) ?: noAnswer()
        val held = kept.size < rows.size
        if (!held && removal.isEmpty) return null
        // One tokenizing pass over both lists, so their stored Timestamps never share a token.
        val (tokenized, tokens) = StoredRows.tokenized(
            JsonObject(mapOf(ISSUES_FIELD to JsonArray(kept), SIGNATURES_FIELD to (removal.signatures ?: JsonArray(emptyList())))),
        ) { seconds, nanos -> timestamp(seconds, nanos) }
        tokenized as JsonObject
        val issuesWrite = if (!held) RulebookWrite(JsonObject(emptyMap())) else {
            val removedIds = JsonObject(mapOf(ISSUES_FIELD to JsonArray(listOf(JsonPrimitive(issueId)))))
            val answer = engine.healthSafetyDocumentWriteFields(stored, JsonObject(mapOf(ISSUES_FIELD to tokenized.getValue(ISSUES_FIELD))), removedIds) ?: noAnswer()
            RulebookWrite.fromAnswer(answer) ?: noAnswer()
        }
        val set = issuesWrite.set.toMutableMap()
        // iOS: the array without the removed rows, unless the builder already wrote `signatures`.
        if (removal.signatures != null && SIGNATURES_FIELD !in set) set[SIGNATURES_FIELD] = tokenized.getValue(SIGNATURES_FIELD)
        return HsTakenOut(RulebookWrite(JsonObject(set), issuesWrite.remove + removal.fields), tokens, removal.deletePaths)
    }

    /** [row] with each instant field the builder passed through as epoch ms swapped for a token of its Timestamp. */
    private fun instantsTokenized(row: JsonObject, tokens: MutableMap<String, Any?>): JsonObject = JsonObject(row.mapValues { (key, value) ->
        val ms = (value as? JsonPrimitive)?.takeIf { key in INSTANT_FIELDS && !it.isString }?.content?.toDoubleOrNull()?.toLong()
            ?: return@mapValues value
        val token = "$INSTANT_TOKEN${tokens.size}"
        tokens[token] = writer.timestamp(ms)
        JsonPrimitive(token)
    })

    companion object {
        /** The rulebook's offline action id for signing a toolbox talk or RAMS (`OFFLINE_ACTIONS`). */
        const val SIGN_ACTION = "health_safety.sign_toolbox_talk"

        /** The array older builds read (`HEALTH_SAFETY_ARRAY_FIELDS`), where iOS unions the row. */
        private const val SIGNATURES_FIELD = "signatures"
        private const val ISSUES_FIELD = "issues"
        private const val STATUS_FIELD = "status"

        /** The instants `healthSafetySignatureWriteFields` passes through (iOS `healthSafetySignatureUpdate`'s keys). */
        private val INSTANT_FIELDS = setOf("signedAt", "reminderSentAt")

        private const val INSTANT_TOKEN = "\u0000pp-hs-instant:"
        private const val ARRAY_UNION_TOKEN = "\u0000pp-hs-signatures-union"
    }
}
