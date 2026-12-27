package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.HealthSafetySignatureRemoval
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ToolboxTakeBackCopy
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxTalkTakeBackRefusals

// Taking a talk back, or one person off a scheduled one (RULEBOOK §39, 1.198.0): what [ToolboxSigner.removeIssue] and
// [ToolboxRecipientRemover] share. One transaction reads every copy of the job's document, asks `toolboxTalkTakeBackRefusal`
// of the talk as it is stored, and takes it out of each copy that holds it, or the next reader would bring it back.

/** One stored copy of the job's document. */
internal class HsStoredCopy(val path: String, val stored: JsonObject)

/** What one copy loses, and the pictures that go with it (`deletePaths`). */
internal class HsTakenOut(val write: RulebookWrite, val tokens: Map<String, Any?>, val deletePaths: List<String>)

/** The paths of the job's document, shared copy first; null without an answer, empty when they cannot be documents. */
internal suspend fun healthSafetyPaths(engine: RulebookEngine, organizationId: String, jobId: String, isSmallWorks: Boolean): List<String>? {
    val ids = engine.healthSafetyDocumentIds(jobId, isSmallWorks)?.ifEmpty { null } ?: return null
    return if (ids.any { it.isBlank() || '/' in it }) emptyList() else ids.map { siteDocumentPath(organizationId, "settings", it) }
}

internal fun TransactionWriter.hsStoredCopies(paths: List<String>): List<HsStoredCopy> = paths.mapNotNull { path -> read(path)?.let { HsStoredCopy(path, it) } }

/**
 * [body] on each of [copies] that holds something of [issueId], as one transaction; with [userId], that person alone. A
 * toolbox talk is asked of the rulebook first. A RAMS sent for signatures is not: it has no rule for one.
 */
internal suspend fun TransactionWriter.takeBack(
    engine: RulebookEngine, session: Session, jobId: String, copies: List<HsStoredCopy>, issueId: String, userId: String?, nowMs: Long,
    copy: ToolboxTakeBackCopy, body: suspend (stored: JsonObject) -> HsTakenOut?,
): IssueRemoveOutcome {
    val merged = mergedHealthSafetyDocuments(engine, copies.map { it.stored }) ?: noAnswer()
    val parsed = engine.parseHealthSafetyDocument(merged, jobId, session.timeZone) ?: noAnswer()
    val issues = parsed.siteRows("issues")
    // Removed by somebody else meanwhile: nothing to refuse, and nothing to write.
    val issue = issues.getOrNull(hsRowIndex(engine, issues, issueId)) ?: return IssueRemoveOutcome.NothingToRemove
    if (issue.text("ramsDocumentId") == null) {
        val refusal = (engine.toolboxTalkTakeBackRefusals(listOf(issue), parsed.siteRows("signatures"), nowMs, userId) ?: noAnswer()).single()
        if (refusal != null) return IssueRemoveOutcome.Refused(copy.refusals[refusal] ?: noAnswer())
    }
    val taken = copies.mapNotNull { one -> body(one.stored)?.let { one.path to it } }
    if (taken.isEmpty()) return IssueRemoveOutcome.NothingToRemove
    for ((path, out) in taken) update(path, out.write, withMetadata = true, tokens = out.tokens)
    for (picture in taken.flatMap { it.second.deletePaths }.distinct()) delete(siteDocumentPath(session.organizationId, picture))
    return IssueRemoveOutcome.Saved
}

/** What the transaction came to, worded by the rulebook where it has words. */
internal suspend fun takeBackOutcome(engine: RulebookEngine, copy: ToolboxTakeBackCopy, result: TransactionResult<IssueRemoveOutcome>): IssueRemoveOutcome = when (result) {
    is TransactionResult.Committed -> result.value
    TransactionResult.RulesUnavailable -> IssueRemoveOutcome.RulesUnavailable
    // `syncWriteAllowed` refused the trigger: it has no words of its own, so the page says it was not saved.
    TransactionResult.NotAllowed -> IssueRemoveOutcome.Failed("")
    is TransactionResult.Failed ->
        // A transaction is never held: without a connection nothing was removed.
        if (result.code == "unavailable") IssueRemoveOutcome.Refused(copy.notSaved)
        else healthSafetyPageFull(engine, result.code, result.serverWords)?.let(IssueRemoveOutcome::Refused) ?: IssueRemoveOutcome.Failed(result.message)
}

/** Whether nothing of the stored copy matched. */
internal val HealthSafetySignatureRemoval.isEmpty: Boolean get() = removeFieldPaths.isEmpty() && signatures == null && deletePaths.isEmpty()

internal val HealthSafetySignatureRemoval.fields: List<String> get() = removeFieldPaths.map { it.joinToString(".") }
