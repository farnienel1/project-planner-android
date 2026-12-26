package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.HealthSafetySignatureRemoval
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.healthSafetyIssueStatuses
import us.projectplanner.android.rulebook.healthSafetySignatureRemovalWrites
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.toolboxTakeBackCopy

/**
 * Takes one person off a talk that is still waiting for its time (parity A54, known issue #580). iOS:
 * `ProjectHealthSafetyViewModel.removeRecipient` (`HSScheduledTalkDetailView`'s red cross) → `saveHealthSafetyData`.
 *
 * One transaction on every copy of the job's H&S document that holds the talk ([takeBack]). `toolboxTalkTakeBackRefusal` is
 * asked of the talk as it is stored: a person comes off a scheduled talk only, while it has not gone out and nobody has
 * signed it. It writes only that issue ([HsRowChange]: `recipientUserIds` without the person, and the status
 * `healthSafetyIssueStatus` gives the issue with the signatures left) through `healthSafetyDocumentWriteFields`, and
 * removes the person's signature for it with its picture (`healthSafetySignatureRemovalWrites` with their id), with
 * `writeMetadataFields(uid, 'android')`. Ids are matched with `normalizeDocumentId`, as those rules do. No notice is sent,
 * as iOS. Runs to the end once started.
 */
class ToolboxRecipientRemover(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun remove(session: Session, jobId: String, isSmallWorks: Boolean, issueId: String, userId: String): IssueRemoveOutcome = withContext(NonCancellable) {
        if (issueId.isBlank() || userId.isBlank() || session.organizationId.isBlank()) return@withContext IssueRemoveOutcome.NothingToRemove
        val paths = healthSafetyPaths(engine, session.organizationId, jobId, isSmallWorks) ?: return@withContext IssueRemoveOutcome.RulesUnavailable
        val copy = engine.toolboxTakeBackCopy() ?: return@withContext IssueRemoveOutcome.RulesUnavailable
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            takeBack(engine, session, jobId, hsStoredCopies(paths), issueId, userId, nowMs(), copy) { withoutPerson(session, jobId, it, issueId, userId) }
        }
        takeBackOutcome(engine, copy, result)
    }

    /** What [stored] loses with the person; null when it holds nothing of them on that talk (another phone took them off, say). */
    private suspend fun TransactionWriter.withoutPerson(session: Session, jobId: String, stored: JsonObject, issueId: String, userId: String): HsTakenOut? {
        val rows = storedHsRows(stored, ISSUES)
        val issue = rows.getOrNull(hsRowIndex(engine, rows, issueId))
        val people = (issue?.get(RECIPIENTS) as? JsonArray).orEmpty()
        val keys = engine.normalizeDocumentIds(people.map { (it as? JsonPrimitive)?.content.orEmpty() } + userId) ?: noAnswer()
        val kept = people.filterIndexed { index, _ -> keys[index] != keys.last() }
        val removal = engine.healthSafetySignatureRemovalWrites(stored, listOf(issueId to userId)) ?: noAnswer()
        val signatures = removal.signatures?.let { mapOf<String, JsonElement>(SIGNATURES to it) }.orEmpty()
        if (issue == null || kept.size == people.size) {
            if (removal.isEmpty) return null
            // This copy holds their signature alone.
            val (set, tokens) = StoredRows.tokenized(JsonObject(signatures)) { seconds, nanos -> timestamp(seconds, nanos) }
            return HsTakenOut(RulebookWrite(set as JsonObject, removal.fields), tokens, removal.deletePaths)
        }
        val without = JsonObject(issue + (RECIPIENTS to JsonArray(kept)))
        val after = withoutSignatures(stored, removal)
        val parsed = engine.parseHealthSafetyDocument(JsonObject(after + (ISSUES to JsonArray(listOf(without)))), jobId, session.timeZone) ?: noAnswer()
        val status = engine.healthSafetyIssueStatuses(parsed.siteRows(ISSUES), parsed.siteRows(SIGNATURES))?.singleOrNull() ?: noAnswer()
        val change = HsRowChange(ISSUES, listOf(JsonObject(mapOf(
            "id" to issue.getValue("id"),
            RECIPIENTS to JsonArray(kept),
            "status" to JsonPrimitive(status),
        ))))
        val ready = hsDocumentWrite(engine, stored, change, more = signatures, remove = removal.fields)
        return HsTakenOut(ready.write, ready.tokens, removal.deletePaths)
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
