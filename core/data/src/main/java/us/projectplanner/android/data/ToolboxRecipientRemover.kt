package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.data.write.SyncWriteTrigger
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.HealthSafetySignatureRemoval
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.healthSafetyIssueStatuses
import us.projectplanner.android.rulebook.healthSafetySignatureRemovalWrites
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxScheduledTalks

/**
 * Takes one person off a talk that is still waiting for its time (parity A54, known issue #580). iOS:
 * `ProjectHealthSafetyViewModel.removeRecipient` (`HSScheduledTalkDetailView`'s red cross) → `saveHealthSafetyData`.
 *
 * One transaction on the job's shared H&S document (`healthSafetyDocumentIds`, first id) that reads it and writes only
 * that issue ([HsRowChange]: `recipientUserIds` without the person, and the status `healthSafetyIssueStatus` gives the
 * issue with the signatures left) through `healthSafetyDocumentWriteFields`, and removes the person's signature for it
 * (`healthSafetySignatureRemovalWrites` with their id, RULEBOOK 1.9.0), with `writeMetadataFields(uid, 'android')`. Ids
 * are matched with `normalizeDocumentId`, as those rules do. No notice is sent, as iOS. Runs to the end once started.
 *
 * A talk that has gone out since the page was drawn (`toolboxScheduledTalks` on what is stored) is left as it is, as iOS
 * offers this on a scheduled talk only; so is a person who has signed it (`healthSafetyIssueStatus` of the talk with
 * them alone on it is `complete`), whose signature would go with them.
 */
class ToolboxRecipientRemover(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun remove(session: Session, jobId: String, isSmallWorks: Boolean, issueId: String, userId: String): IssueRemoveOutcome = withContext(NonCancellable) {
        if (issueId.isBlank() || userId.isBlank() || session.organizationId.isBlank()) return@withContext IssueRemoveOutcome.NothingToRemove
        val documentId = engine.healthSafetyDocumentIds(jobId, isSmallWorks)?.firstOrNull() ?: return@withContext IssueRemoveOutcome.RulesUnavailable
        if ('/' in documentId) return@withContext IssueRemoveOutcome.NothingToRemove
        val path = siteDocumentPath(session.organizationId, "settings", documentId)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction IssueRemoveOutcome.NothingToRemove
            val rows = storedHsRows(stored, ISSUES)
            val issue = rows.getOrNull(hsRowIndex(engine, rows, issueId)) ?: return@transaction IssueRemoveOutcome.NothingToRemove
            val people = (issue[RECIPIENTS] as? JsonArray).orEmpty()
            val keys = engine.normalizeDocumentIds(people.map { (it as? JsonPrimitive)?.content.orEmpty() } + userId) ?: noAnswer()
            val kept = people.filterIndexed { index, _ -> keys[index] != keys.last() }
            // Already taken off (another phone, or this save's first run): nothing to write.
            if (kept.size == people.size) return@transaction IssueRemoveOutcome.NothingToRemove
            val now = engine.parseHealthSafetyDocument(JsonObject(stored + (ISSUES to JsonArray(listOf(issue)))), jobId, session.timeZone) ?: noAnswer()
            val scheduled = engine.toolboxScheduledTalks(now.siteRows(ISSUES), emptyList(), emptyList(), nowMs(), session.timeZone) ?: noAnswer()
            if (scheduled.rows.isEmpty() || hasSigned(now.siteRows(ISSUES), now.siteRows(SIGNATURES), userId)) return@transaction IssueRemoveOutcome.TooLate
            val removal = engine.healthSafetySignatureRemovalWrites(stored, listOf(issueId to userId)) ?: noAnswer()
            val without = JsonObject(issue + (RECIPIENTS to JsonArray(kept)))
            val after = withoutSignatures(stored, removal)
            val parsed = engine.parseHealthSafetyDocument(JsonObject(after + (ISSUES to JsonArray(listOf(without)))), jobId, session.timeZone) ?: noAnswer()
            val status = engine.healthSafetyIssueStatuses(parsed.siteRows(ISSUES), parsed.siteRows(SIGNATURES))?.singleOrNull() ?: noAnswer()
            val change = HsRowChange(ISSUES, listOf(JsonObject(mapOf(
                "id" to issue.getValue("id"),
                RECIPIENTS to JsonArray(kept),
                "status" to JsonPrimitive(status),
            ))))
            val ready = hsDocumentWrite(
                engine, stored, change,
                more = removal.signatures?.let { mapOf<String, JsonElement>(SIGNATURES to it) }.orEmpty(),
                remove = removal.removeFieldPaths.map { it.joinToString(".") },
            )
            update(path, ready.write, withMetadata = true, tokens = ready.tokens)
            IssueRemoveOutcome.Saved
        }
        when (result) {
            is TransactionResult.Committed -> result.value
            TransactionResult.RulesUnavailable -> IssueRemoveOutcome.RulesUnavailable
            // `syncWriteAllowed` refused the trigger: it has no words of its own, so the page says it was not saved.
            TransactionResult.NotAllowed -> IssueRemoveOutcome.Failed("")
            is TransactionResult.Failed -> IssueRemoveOutcome.Failed(result.message)
        }
    }

    /** `healthSafetyIssueStatus` of the one issue as if only [userId] were on it: complete when they have signed. */
    private suspend fun TransactionWriter.hasSigned(issue: List<JsonObject>, signatures: List<JsonObject>, userId: String): Boolean {
        val keys = engine.normalizeDocumentIds(signatures.map { it.text("userId").orEmpty() } + userId) ?: noAnswer()
        val theirs = signatures.filterIndexed { index, _ -> keys[index] == keys.last() }
        val alone = issue.map { JsonObject(it + (RECIPIENTS to JsonArray(listOf(JsonPrimitive(userId))))) }
        return (engine.healthSafetyIssueStatuses(alone, theirs) ?: noAnswer()).singleOrNull() == "complete"
    }

    /** [stored] as it will read once [removal] is written. */
    private fun withoutSignatures(stored: JsonObject, removal: HealthSafetySignatureRemoval): JsonObject {
        val out = stored.toMutableMap()
        removal.signatures?.let { out[SIGNATURES] = it }
        for (path in removal.removeFieldPaths) {
            val (field, key) = path.takeIf { it.size == 2 } ?: continue
            (out[field] as? JsonObject)?.let { out[field] = JsonObject(it - key) }
        }
        return JsonObject(out)
    }

    private companion object {
        const val ISSUES = "issues"
        const val SIGNATURES = "signatures"
        const val RECIPIENTS = "recipientUserIds"
    }
}
