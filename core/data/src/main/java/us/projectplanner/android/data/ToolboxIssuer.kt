package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.ToolboxTalkWrite
import us.projectplanner.android.rulebook.ToolboxWriteAction
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxTalkAddRecipientsWrite
import us.projectplanner.android.rulebook.toolboxTalkIssueWrite

/** The job a talk is issued on. [siteName] is named in the notice. */
data class ToolboxJob(val jobId: String, val isSmallWorks: Boolean, val siteName: String)

/** One press of "Issue now" / "Schedule talk". */
data class ToolboxIssueRequest(
    val job: ToolboxJob,
    /** Made once when the form opened and kept for every press of it: a retry never issues the talk twice. */
    val issueId: String,
    /** The whole talk (`toolboxTalkById`); the rulebook copies it onto the job, and refuses a press with none. */
    val talk: JsonObject?,
    val recipientUserIds: List<String>,
    /** "Sign as issuer": the sender gets a signature row too. */
    val includeIssuer: Boolean,
    val scheduled: Boolean,
    /** When a scheduled talk goes live (`toolboxScheduleTime`); null: not chosen. */
    val publishAtMs: Long?,
    /** Every users document of the organisation. */
    val roster: List<JsonObject>,
)

/** One press of "Add recipients" on a talk already sent. */
data class ToolboxAddPeopleRequest(
    val job: ToolboxJob,
    val issueId: String,
    val talkTitle: String,
    val userIds: List<String>,
    val roster: List<JsonObject>,
)

/** What sending a talk came to. The screen words each one; none is a guess. */
sealed interface ToolboxIssueOutcome {
    /** The server has it. [notTold]: people whose notification could not be written (the talk itself is on their list). */
    data class Saved(val issueId: String, val notTold: Int = 0) : ToolboxIssueOutcome

    /**
     * An earlier press of the same form had already reached the server (`action: "none"`), so the talk was not issued
     * again. [addedNow]: the people picked since then were added to it in this save. The screen shows the stored
     * talk's own people, never the form's.
     */
    data class AlreadySent(val issueId: String, val addedNow: Boolean, val notTold: Int = 0) : ToolboxIssueOutcome

    /** Everybody picked already had the talk: nothing written. */
    data object NobodyNew : ToolboxIssueOutcome

    /** The rulebook refused it, in its own [message]. */
    data class Refused(val message: String) : ToolboxIssueOutcome

    /** Offline: issuing is online only; [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : ToolboxIssueOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : ToolboxIssueOutcome

    /** The server refused it, or never answered; [message] is the reason ("" when there is none). */
    data class Failed(val message: String) : ToolboxIssueOutcome
}

/**
 * Issues or schedules a toolbox talk, and sends one to more people (parity A54; RULEBOOK §39, P470). iOS
 * `ProjectHealthSafetyViewModel.issueTalk` / `addRecipients`, then `NotificationService.notifyToolboxTalkIssued`.
 *
 * - **Online only**: `offlineAvailability` does not name the action, so the rulebook answers online only.
 * - **One transaction** reads the job's shared H&S document (`healthSafetyDocumentIds`, first id) and gives it to
 *   `toolboxTalkIssueWrite` as `stored`, with the sender's own names as `issuer`; its answer is written as it says
 *   ([SavePlanWrite]: stored instants stay Timestamps, server times, the write metadata). `create` is a merge, for a job
 *   whose document does not exist yet.
 * - **The same `issueId` again** answers `none`: nothing is written and only the stored talk's people are told. People
 *   picked since the first press are then sent the stored talk through `toolboxTalkAddRecipientsWrite` in the same
 *   transaction, when it is the talk that was picked; another talk is never sent to them under this name.
 * - **More people** (`toolboxTalkAddRecipientsWrite`) are added on the copy of the document that holds the talk: the
 *   shared one, else the older one (`missingIssue` on a copy: the next is asked).
 * - **Notices** are the rulebook's rows, written only once the server has the save, and never twice (their ids are fixed).
 *
 * Runs in [scope], so leaving the page never cuts a save or its notices.
 */
class ToolboxIssuer(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val notices: NoticeRowWriter,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val gate = OfflineGate(engine)

    /** What a transaction came to: the outcome before the notices, and the notices to write. */
    private data class Step(val outcome: ToolboxIssueOutcome, val notices: List<JsonObject> = emptyList())

    suspend fun issue(session: Session, request: ToolboxIssueRequest): ToolboxIssueOutcome = run(session, request.job) { paths ->
        val at = nowMs()
        val stored = read(paths.first())
        val plan = engine.toolboxTalkIssueWrite(JsonObject(jobInput(request.job, request.roster, at) + mapOf(
            "stored" to (stored ?: JsonNull),
            "issueId" to JsonPrimitive(request.issueId),
            "talk" to (request.talk ?: JsonNull),
            "recipientUserIds" to texts(request.recipientUserIds),
            "includeIssuer" to JsonPrimitive(request.includeIssuer),
            "issuer" to session.user,
            "scheduled" to JsonPrimitive(request.scheduled),
            "publishAt" to (request.publishAtMs?.let(::JsonPrimitive) ?: JsonNull),
            "timeZone" to JsonPrimitive(session.timeZone),
        ))) ?: noAnswer()
        when (plan.action) {
            ToolboxWriteAction.REFUSED -> Step(ToolboxIssueOutcome.Refused(plan.message ?: noAnswer()))
            ToolboxWriteAction.NONE -> already(paths.first(), stored ?: noAnswer(), session, request, plan, at)
            else -> {
                write(paths.first(), plan)
                Step(ToolboxIssueOutcome.Saved(request.issueId), plan.notices)
            }
        }
    }

    suspend fun addPeople(session: Session, request: ToolboxAddPeopleRequest): ToolboxIssueOutcome = run(session, request.job) { paths ->
        val at = nowMs()
        // Every read comes before the write (Firestore's rule for a transaction).
        val copies = paths.map { it to read(it) }
        var refused: ToolboxTalkWrite? = null
        for ((path, stored) in copies) {
            val plan = addPlan(stored, session, request.job, request.issueId, request.talkTitle, request.userIds, request.roster, at) ?: noAnswer()
            when (plan.action) {
                ToolboxWriteAction.REFUSED -> {
                    if (refused == null) refused = plan
                    if (plan.refusal != MISSING_ISSUE) break
                }
                ToolboxWriteAction.NONE -> return@run Step(ToolboxIssueOutcome.NobodyNew, plan.notices)
                else -> {
                    write(path, plan)
                    return@run Step(ToolboxIssueOutcome.Saved(request.issueId), plan.notices)
                }
            }
        }
        Step(ToolboxIssueOutcome.Refused(refused?.message ?: noAnswer()))
    }

    /** The talk is stored under this form's id already: the people picked since are added when it is the same talk. */
    private suspend fun TransactionWriter.already(
        path: String,
        stored: JsonObject,
        session: Session,
        request: ToolboxIssueRequest,
        plan: ToolboxTalkWrite,
        at: Long,
    ): Step {
        val people = request.recipientUserIds + if (request.includeIssuer) listOf(session.user.text("id") ?: session.uid) else emptyList()
        val issues = (stored["issues"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        val keys = engine.normalizeDocumentIds(issues.map { it.text("id").orEmpty() } + request.issueId) ?: noAnswer()
        val issue = issues.getOrNull(keys.indexOf(keys.last()))
        val names = engine.normalizeDocumentIds(listOf(issue?.text("talkId"), request.talk?.text("id"), request.talk?.text("referenceCode")).map { it.orEmpty() }) ?: noAnswer()
        val sameTalk = names.first().isNotEmpty() && names.first() in names.drop(1)
        if (issue == null || !sameTalk || people.isEmpty()) return Step(ToolboxIssueOutcome.AlreadySent(request.issueId, addedNow = false), plan.notices)
        val add = addPlan(stored, session, request.job, request.issueId, request.talk?.text("title").orEmpty(), people, request.roster, at) ?: noAnswer()
        val added = add.action == ToolboxWriteAction.UPDATE || add.action == ToolboxWriteAction.CREATE
        if (add.action == ToolboxWriteAction.REFUSED) return Step(ToolboxIssueOutcome.Refused(add.message ?: noAnswer()), plan.notices)
        if (added) write(path, add)
        return Step(ToolboxIssueOutcome.AlreadySent(request.issueId, addedNow = added), plan.notices + add.notices)
    }

    private suspend fun addPlan(
        stored: JsonObject?,
        session: Session,
        job: ToolboxJob,
        issueId: String,
        talkTitle: String,
        userIds: List<String>,
        roster: List<JsonObject>,
        at: Long,
    ): ToolboxTalkWrite? = engine.toolboxTalkAddRecipientsWrite(JsonObject(jobInput(job, roster, at) + mapOf(
        "stored" to (stored ?: JsonNull),
        "issueId" to JsonPrimitive(issueId),
        "addedUserIds" to texts(userIds),
        "sender" to session.user,
        "talkTitle" to JsonPrimitive(talkTitle),
        "timeZone" to JsonPrimitive(session.timeZone),
    )))

    private fun jobInput(job: ToolboxJob, roster: List<JsonObject>, at: Long): Map<String, JsonElement> = mapOf(
        "jobId" to JsonPrimitive(job.jobId),
        "jobCollection" to JsonPrimitive(if (job.isSmallWorks) "smallWorks" else "projects"),
        "siteName" to JsonPrimitive(job.siteName),
        "roster" to JsonArray(roster),
        "nowMs" to JsonPrimitive(at),
    )

    private fun texts(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

    private fun TransactionWriter.write(path: String, plan: ToolboxTalkWrite) {
        val write = SavePlanWrite.from(plan.plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
        if (plan.action == ToolboxWriteAction.CREATE) {
            setMerge(path, write.write.set, withMetadata = plan.withWriteMetadata, serverTimeFields = write.serverTimeFields, tokens = write.tokens)
        } else {
            update(path, write.write, withMetadata = plan.withWriteMetadata, tokens = write.tokens, serverTimeFields = write.serverTimeFields)
        }
    }

    /** The gate, the document paths, the transaction, then the notices. */
    private suspend fun run(session: Session, job: ToolboxJob, body: suspend TransactionWriter.(paths: List<String>) -> Step): ToolboxIssueOutcome =
        scope.async { send(session, job, body) }.await()

    private suspend fun send(session: Session, job: ToolboxJob, body: suspend TransactionWriter.(paths: List<String>) -> Step): ToolboxIssueOutcome {
        when (val answer = gate.gate(ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return ToolboxIssueOutcome.Offline(answer.message)
            ActionGate.RulesUnavailable -> return ToolboxIssueOutcome.RulesUnavailable
        }
        return try {
            val ids = engine.healthSafetyDocumentIds(job.jobId, job.isSmallWorks)?.ifEmpty { null } ?: return ToolboxIssueOutcome.RulesUnavailable
            if (session.organizationId.isBlank() || ids.any { it.isBlank() || '/' in it }) return ToolboxIssueOutcome.Failed("")
            val paths = ids.map { siteDocumentPath(session.organizationId, "settings", it) }
            when (val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { body(paths) }) {
                is TransactionResult.Committed -> withNotices(session, result.value)
                TransactionResult.RulesUnavailable -> ToolboxIssueOutcome.RulesUnavailable
                // `syncWriteAllowed` refused the trigger: it has no words of its own, so the page says it was not sent.
                TransactionResult.NotAllowed -> ToolboxIssueOutcome.Failed("")
                is TransactionResult.Failed ->
                    if (result.code == "unavailable") engine.offlineOnlineOnlyMessage()?.let(ToolboxIssueOutcome::Offline) ?: ToolboxIssueOutcome.RulesUnavailable
                    else ToolboxIssueOutcome.Failed(result.message)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolboxIssueOutcome.Failed("")
        }
    }

    /** Writes the rulebook's notice rows now the server has the save, and counts the ones that could not be written. */
    private suspend fun withNotices(session: Session, step: Step): ToolboxIssueOutcome {
        if (step.notices.isEmpty()) return step.outcome
        val reports = coroutineScope {
            step.notices.map { notice ->
                async {
                    try {
                        notices.rows(session.organizationId, session.uid, listOf(noticeRow(session, notice)), SyncWriteTrigger.USER_ACTION)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        NoticeReport(notWritten = 1)
                    }
                }
            }.awaitAll()
        }
        val notTold = reports.count { it.notWritten > 0 || it.rulesUnavailable }
        return when (val outcome = step.outcome) {
            is ToolboxIssueOutcome.Saved -> outcome.copy(notTold = notTold)
            is ToolboxIssueOutcome.AlreadySent -> outcome.copy(notTold = notTold)
            else -> outcome
        }
    }

    private fun noticeRow(session: Session, notice: JsonObject) = JsonObject(notice + mapOf(
        "organizationId" to JsonPrimitive(session.organizationId),
        "actorUserId" to JsonPrimitive(session.uid),
    ))

    companion object {
        /** Not one of `OFFLINE_ACTIONS`, so the rulebook answers online only (RULEBOOK §2). */
        const val ACTION = "health_safety.issue_toolbox_talk"

        /** `TOOLBOX_ISSUE_REFUSALS`' key for a talk this copy of the document does not hold. */
        private const val MISSING_ISSUE = "missingIssue"
    }
}
