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
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.ramsSignatureRequest
import us.projectplanner.android.rulebook.ramsSignatureWrite
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxScheduledTalks
import us.projectplanner.android.rulebook.toolboxTalkAddRecipientsWrite
import us.projectplanner.android.rulebook.toolboxTalkIssueWrite
import java.util.concurrent.ConcurrentHashMap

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

/** One press of "Send for signatures" on a RAMS. */
data class RamsSignatureRequest(
    val job: ToolboxJob,
    /** Made once when the sheet opened: the id of the RAMS's request when it has none yet. */
    val issueId: String,
    val ramsId: String,
    val recipientUserIds: List<String>,
    val roster: List<JsonObject>,
)

/** What sending a talk or a RAMS came to. The screen words each one; none is a guess. */
sealed interface ToolboxIssueOutcome {
    /**
     * The server has everything this press asked for. [notTold]: people whose notification could not be written (the talk
     * itself is on their list). [scheduled]: the talk still waits for its time, so nobody is asked to sign it yet.
     */
    data class Saved(val issueId: String, val notTold: Int = 0, val scheduled: Boolean = false) : ToolboxIssueOutcome

    /**
     * An earlier press of the same form had reached the server with something else on it, so nothing was issued again.
     * The screen shows the stored talk's own people, never the form's.
     */
    data class AlreadySent(
        val issueId: String,
        /** The people picked since that press are on the stored talk now. */
        val addedNow: Boolean,
        /** False: that press had sent another talk, so the talk picked now was **not** sent to anybody. */
        val sameTalk: Boolean = true,
        /** The stored talk still waits for its time. */
        val scheduled: Boolean = false,
        val notTold: Int = 0,
    ) : ToolboxIssueOutcome

    /** Everybody picked already had the talk: nothing written. */
    data object NobodyNew : ToolboxIssueOutcome

    /** The rulebook refused it, or the job's Health & Safety page is full, in the rulebook's own [message]. */
    data class Refused(val message: String) : ToolboxIssueOutcome

    /** Offline: issuing is online only; [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. This press handed nothing over. */
    data class Offline(val message: String) : ToolboxIssueOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : ToolboxIssueOutcome

    /** The server refused it, or it never left the phone: nothing was sent. [message] is the reason ("" when there is none). */
    data class Failed(val message: String) : ToolboxIssueOutcome

    /**
     * The save was handed to the server and no answer came back, so it may be stored. The same press again settles it:
     * nothing is issued twice, and the people it added are told then.
     */
    data object Unconfirmed : ToolboxIssueOutcome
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
 * - **The same `issueId` again** answers `none`: nothing is written and only the stored talk's people are told. The answer
 *   says how this press differs from what is stored: people picked since (`notOnIssueUserIds`) are sent the stored talk
 *   through `toolboxTalkAddRecipientsWrite` in the same transaction when it is the talk that was picked (`sameTalk`);
 *   another talk is never sent to them under this name.
 * - **A lost answer.** Firestore can apply a save and lose the reply; it then runs the transaction again, or the person
 *   presses again. So each write is kept ([Carried]) from the moment it is handed over until its answer is known: found
 *   stored later, it counts as saved and its people are told. Who a lost add put on the talk is given back to the rulebook
 *   (`earlierTry`), which tells them under the ids of the first try.
 * - **More people** (`toolboxTalkAddRecipientsWrite`) are added on the copy of the document that holds the talk: the
 *   shared one, else the older one (`missingIssue` on a copy: the next is asked).
 * - **A RAMS** ([askToSign], P710; iOS `issueRams`) goes out through `ramsSignatureWrite` in the same way. It has one request:
 *   the first press makes it, a later one adds people. Whoever is newly asked gets its notice, never the sender (1.188.0,
 *   point 69); a press tried again after a lost answer gives the notices of its first try (`earlierTry`).
 * - **Notices** are the rulebook's rows, one per person, written only once the server has the save. Their ids are fixed,
 *   and neither [BookingLeaveNotices] nor the security rules let a stored row be written over.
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

    /**
     * What a transaction came to: the outcome before the notices, the [notices] nobody has sent yet, and [late] ones: of
     * a save found stored already, which may have been sent before.
     */
    private data class Step(val outcome: ToolboxIssueOutcome, val notices: List<JsonObject> = emptyList(), val late: List<JsonObject> = emptyList())

    /** One write handed to the server: the [people] it adds to the talk (`normalizeDocumentId`). */
    private sealed class Carried(val people: Set<String>)

    /** A whole press of Issue, and whom to tell of it. */
    private class Issued(people: Set<String>, val request: ToolboxIssueRequest, val notices: List<JsonObject>) : Carried(people)

    /** People added to a talk stored already: `addedUserIds` of the answer, and when the first try of the press was made. */
    private class Added(people: Set<String>, val userIds: List<String>, val firstTryMs: Long) : Carried(people)

    /** One press while it is being sent. */
    private class Press(earlier: List<Carried>) {
        /** The writes, of this press and the ones before it on the same talk, whose answer is not known. */
        @Volatile var open: List<Carried> = earlier

        /** [open] as the running transaction found it: what is left when the server refuses that run's own write. */
        @Volatile var before: List<Carried> = earlier

        /** The open writes that are stored after all: everybody they added is on the talk now. */
        fun landed(onTheTalk: Set<String>): List<Carried> = before.filter { onTheTalk.containsAll(it.people) }

        /** The tries of adding people whose answer never came, the first one first. */
        val earlierAdds: List<Added> get() = before.filterIsInstance<Added>()
    }

    /** The open writes by talk ([key]), from one press to the next. Kept while the app runs, as the form is. */
    private val unanswered = ConcurrentHashMap<String, List<Carried>>()

    suspend fun issue(session: Session, request: ToolboxIssueRequest): ToolboxIssueOutcome = run(session, request.job, request.issueId) { paths, press ->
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
            ToolboxWriteAction.NONE -> already(paths.first(), stored ?: noAnswer(), session, request, plan, at, press)
            else -> {
                val issued = issueRow(plan.plan["update"] as? JsonObject, request.issueId)
                press.open = press.before + Issued(people(issued), request, plan.notices)
                write(paths.first(), plan)
                Step(ToolboxIssueOutcome.Saved(request.issueId, scheduled = issued?.text("status") == SCHEDULED), plan.notices)
            }
        }
    }

    suspend fun addPeople(session: Session, request: ToolboxAddPeopleRequest): ToolboxIssueOutcome = run(session, request.job, request.issueId) { paths, press ->
        val at = nowMs()
        // Every read comes before the write (Firestore's rule for a transaction).
        val copies = paths.map { it to read(it) }
        var refused: ToolboxTalkWrite? = null
        for ((path, stored) in copies) {
            val plan = addPlan(stored, session, request.job, request.issueId, request.talkTitle, request.userIds, request.roster, at, press) ?: noAnswer()
            when (plan.action) {
                ToolboxWriteAction.REFUSED -> {
                    if (refused == null) refused = plan
                    if (plan.refusal != MISSING_ISSUE) break
                }
                ToolboxWriteAction.NONE -> {
                    val landed = press.landed(people(issueRow(stored, request.issueId)))
                    if (landed.isEmpty()) return@run Step(ToolboxIssueOutcome.NobodyNew, plan.notices)
                    val scheduled = isScheduled(stored, session, request.job, request.issueId, at)
                    return@run Step(ToolboxIssueOutcome.Saved(request.issueId, scheduled = scheduled), plan.notices, landed.issueNotices())
                }
                else -> {
                    val scheduled = isScheduled(stored, session, request.job, request.issueId, at)
                    val landed = press.landed(people(issueRow(stored, request.issueId)))
                    add(path, plan, at, press)
                    return@run Step(ToolboxIssueOutcome.Saved(request.issueId, scheduled = scheduled), plan.notices, landed.issueNotices())
                }
            }
        }
        Step(ToolboxIssueOutcome.Refused(refused?.message ?: noAnswer()))
    }

    /**
     * iOS "Send for signatures" → `issueRams`: [request]'s people are asked to sign the RAMS. The copy of the document that
     * holds its request is asked first, else the one that holds the RAMS (`missingIssue` on a copy: the next is asked).
     */
    suspend fun askToSign(session: Session, request: RamsSignatureRequest): ToolboxIssueOutcome = run(session, request.job, "rams:${request.ramsId}") { paths, press ->
        val at = nowMs()
        val copies = paths.map { it to read(it) }
        val (asked, others) = copies.partition { (_, stored) -> ramsRequest(stored, request.ramsId) != null }
        var refused: ToolboxTalkWrite? = null
        for ((path, stored) in asked + others) {
            val plan = engine.ramsSignatureWrite(JsonObject(jobInput(request.job, request.roster, at) + mapOf(
                "stored" to (stored ?: JsonNull),
                "issueId" to JsonPrimitive(request.issueId),
                "ramsDocument" to JsonObject(mapOf("id" to JsonPrimitive(request.ramsId))),
                "recipientUserIds" to texts(request.recipientUserIds),
                "sender" to session.user,
                "earlierTry" to earlierTry(press.earlierAdds),
            ))) ?: noAnswer()
            when (plan.action) {
                ToolboxWriteAction.REFUSED -> {
                    if (refused == null) refused = plan
                    if (plan.refusal != MISSING_ISSUE) break
                }
                ToolboxWriteAction.NONE -> {
                    // Everybody picked is on it: by this very press when its answer was lost, else by somebody's before.
                    val row = ramsRequest(stored, request.ramsId)
                    val landed = press.landed(people(row))
                    // Its notices are those of a press that landed before, so they may have been sent already.
                    return@run Step(if (landed.isEmpty()) ToolboxIssueOutcome.NobodyNew else ToolboxIssueOutcome.Saved(row?.text("id") ?: request.issueId), late = plan.notices)
                }
                else -> {
                    val row = ramsRequest(plan.plan["update"] as? JsonObject, request.ramsId) ?: noAnswer()
                    val added = plan.addedUserIds ?: recipientIds(row)
                    press.open = press.before + Added(ids(added), added, press.earlierAdds.firstOrNull()?.firstTryMs ?: at)
                    write(path, plan)
                    // Whoever this very write does not add was asked by a press that landed before.
                    val (fresh, late) = plan.notices.partition { it.text("userId") in added }
                    return@run Step(ToolboxIssueOutcome.Saved(row.text("id") ?: request.issueId), fresh, late)
                }
            }
        }
        Step(ToolboxIssueOutcome.Refused(refused?.message ?: noAnswer()))
    }

    /** The RAMS's request in a stored document, or in the `update` of a plan (`ramsSignatureRequest`). */
    private suspend fun TransactionWriter.ramsRequest(data: JsonObject?, ramsId: String): JsonObject? =
        (engine.ramsSignatureRequest(storedHsRows(data ?: return null, "issues"), ramsId) ?: noAnswer()).value

    /** A press of Issue found stored: whom that press was to tell. An add's people are in the rulebook's own answer. */
    private fun List<Carried>.issueNotices(): List<JsonObject> = filterIsInstance<Issued>().flatMap { it.notices }

    /** The talk is stored under this form's id already: the people picked since are added when it is the same talk. */
    private suspend fun TransactionWriter.already(
        path: String,
        stored: JsonObject,
        session: Session,
        request: ToolboxIssueRequest,
        plan: ToolboxTalkWrite,
        at: Long,
        press: Press,
    ): Step {
        val sameTalk = plan.sameTalk ?: noAnswer()
        val missing = plan.notOnIssueUserIds ?: noAnswer()
        val landed = press.landed(people(issueRow(stored, request.issueId)))
        val scheduled = isScheduled(stored, session, request.job, request.issueId, at)
        // This very press, saved in a run whose answer was lost: all it asked for is stored.
        if (sameTalk && missing.isEmpty() && landed.any { it is Issued && it.request.asks(request) }) {
            return Step(ToolboxIssueOutcome.Saved(request.issueId, scheduled = scheduled), late = plan.notices)
        }
        val sent = ToolboxIssueOutcome.AlreadySent(request.issueId, addedNow = false, sameTalk = sameTalk, scheduled = scheduled)
        // The answer tells everybody on the stored talk, so also whoever a run or press whose answer was lost added to it:
        // they were picked since the talk went out all the same.
        if (!sameTalk || missing.isEmpty()) return Step(sent.copy(addedNow = sameTalk && landed.any { it is Added }), late = plan.notices)
        val add = addPlan(stored, session, request.job, request.issueId, request.talk?.text("title").orEmpty(), missing, request.roster, at, press) ?: noAnswer()
        return when (add.action) {
            ToolboxWriteAction.REFUSED -> Step(ToolboxIssueOutcome.Refused(add.message ?: noAnswer()), late = plan.notices)
            ToolboxWriteAction.NONE -> Step(sent, add.notices, plan.notices)
            else -> {
                add(path, add, at, press)
                Step(sent.copy(addedNow = true), add.notices, plan.notices)
            }
        }
    }

    /** Hands over a write that adds people to a stored talk. */
    private suspend fun TransactionWriter.add(path: String, plan: ToolboxTalkWrite, at: Long, press: Press) {
        val userIds = plan.addedUserIds ?: noAnswer()
        press.open = press.before + Added(ids(userIds), userIds, press.earlierAdds.firstOrNull()?.firstTryMs ?: at)
        write(path, plan)
    }

    /** The talk's own row in a stored document, or in the `update` of a plan. */
    private suspend fun TransactionWriter.issueRow(data: JsonObject?, issueId: String): JsonObject? {
        val issues = (data?.get("issues") as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        val keys = engine.normalizeDocumentIds(issues.map { it.text("id").orEmpty() } + issueId) ?: noAnswer()
        return issues.getOrNull(keys.indexOf(keys.last()))
    }

    /** The people an issue's row names, their ids as `normalizeDocumentId` gives them. */
    private suspend fun TransactionWriter.people(issue: JsonObject?): Set<String> = ids(recipientIds(issue))

    private fun recipientIds(issue: JsonObject?): List<String> =
        (issue?.get("recipientUserIds") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()

    private suspend fun TransactionWriter.ids(userIds: List<String>): Set<String> =
        if (userIds.isEmpty()) emptySet() else engine.normalizeDocumentIds(userIds)?.toSet() ?: noAnswer()

    /** Whether the stored talk still waits for its time (`toolboxScheduledTalks` over the reader's rows). */
    private suspend fun TransactionWriter.isScheduled(stored: JsonObject?, session: Session, job: ToolboxJob, issueId: String, at: Long): Boolean {
        val parsed = engine.parseHealthSafetyDocument(stored ?: return false, job.jobId, session.timeZone) ?: noAnswer()
        val waiting = engine.toolboxScheduledTalks(parsed.siteRows("issues"), parsed.siteRows("talks"), parsed.siteRows("ramsDocuments"), at, session.timeZone) ?: noAnswer()
        val keys = engine.normalizeDocumentIds(waiting.rows.map { it.issueId } + issueId) ?: noAnswer()
        return keys.last() in keys.dropLast(1)
    }

    /** The same press again: the same talk, people and time (the organisation's people may have been read again since). */
    private fun ToolboxIssueRequest.asks(other: ToolboxIssueRequest) = copy(roster = emptyList()) == other.copy(roster = emptyList())

    private suspend fun addPlan(
        stored: JsonObject?,
        session: Session,
        job: ToolboxJob,
        issueId: String,
        talkTitle: String,
        userIds: List<String>,
        roster: List<JsonObject>,
        at: Long,
        press: Press,
    ): ToolboxTalkWrite? = engine.toolboxTalkAddRecipientsWrite(JsonObject(jobInput(job, roster, at) + mapOf(
        "stored" to (stored ?: JsonNull),
        "issueId" to JsonPrimitive(issueId),
        "addedUserIds" to texts(userIds),
        "sender" to session.user,
        "talkTitle" to JsonPrimitive(talkTitle),
        "timeZone" to JsonPrimitive(session.timeZone),
        "earlierTry" to earlierTry(press.earlierAdds),
    )))

    /** The rulebook's `earlierTry`; null unless a try of adding people to this talk got no answer. */
    private fun earlierTry(tries: List<Added>): JsonElement = if (tries.isEmpty()) JsonNull else JsonObject(mapOf(
        "nowMs" to JsonPrimitive(tries.first().firstTryMs),
        "addedUserIds" to texts(tries.flatMap { it.userIds }.distinct()),
    ))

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
    private suspend fun run(session: Session, job: ToolboxJob, issueId: String, body: suspend TransactionWriter.(paths: List<String>, press: Press) -> Step): ToolboxIssueOutcome =
        scope.async { send(session, job, issueId, body) }.await()

    private suspend fun send(session: Session, job: ToolboxJob, issueId: String, body: suspend TransactionWriter.(paths: List<String>, press: Press) -> Step): ToolboxIssueOutcome {
        when (val answer = gate.gate(ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return ToolboxIssueOutcome.Offline(answer.message)
            ActionGate.RulesUnavailable -> return ToolboxIssueOutcome.RulesUnavailable
        }
        return try {
            val ids = engine.healthSafetyDocumentIds(job.jobId, job.isSmallWorks)?.ifEmpty { null } ?: return ToolboxIssueOutcome.RulesUnavailable
            if (session.organizationId.isBlank() || ids.any { it.isBlank() || '/' in it }) return ToolboxIssueOutcome.Failed("")
            val paths = ids.map { siteDocumentPath(session.organizationId, "settings", it) }
            val talk = "${paths.first()}#$issueId"
            val press = Press(unanswered[talk].orEmpty())
            val result = try {
                writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
                    press.before = press.open
                    body(paths, press)
                }
            } finally {
                // Kept until the answer below settles it, whatever cuts this short.
                keep(talk, press.open)
            }
            when (result) {
                is TransactionResult.Committed -> {
                    // A refusal read nothing about the earlier presses; anything else has settled them.
                    keep(talk, if (result.value.outcome is ToolboxIssueOutcome.Refused) press.before else emptyList())
                    withNotices(session, result.value)
                }
                TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> {
                    keep(talk, press.before)
                    // `syncWriteAllowed` refused the trigger: it has no words of its own, so the page says it was not sent.
                    if (result == TransactionResult.NotAllowed) notSent(press.before, "") else ToolboxIssueOutcome.RulesUnavailable
                }
                is TransactionResult.Failed -> {
                    val open = if (result.code in REFUSED_BY_SERVER) press.before else press.open
                    keep(talk, open)
                    val full = healthSafetyPageFull(engine, result.code, result.serverWords)
                    if (open.isEmpty() && full != null) ToolboxIssueOutcome.Refused(full)
                    else if (open.isEmpty() && result.code == UNAVAILABLE) engine.offlineOnlineOnlyMessage()?.let(ToolboxIssueOutcome::Offline) ?: ToolboxIssueOutcome.RulesUnavailable
                    else notSent(open, result.message)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolboxIssueOutcome.Failed("")
        }
    }

    /** "Not sent" is only said when no write is left that the server may have stored. */
    private fun notSent(open: List<Carried>, message: String): ToolboxIssueOutcome =
        if (open.isEmpty()) ToolboxIssueOutcome.Failed(message) else ToolboxIssueOutcome.Unconfirmed

    private fun keep(talk: String, open: List<Carried>) {
        if (open.isEmpty()) unanswered.remove(talk) else unanswered[talk] = open
    }

    /** Writes the rulebook's notice rows now the server has the save, and counts the ones that could not be written. */
    private suspend fun withNotices(session: Session, step: Step): ToolboxIssueOutcome {
        // One notice each: somebody added since has one id from `toolboxTalkAddRecipientsWrite` (its time is in it) and
        // another from `toolboxTalkIssueWrite`, which names everybody on the stored talk.
        val fresh = step.notices.distinctBy { it.text("userId") }
        val late = step.late.distinctBy { it.text("userId") }.filter { row -> fresh.none { it.text("userId") == row.text("userId") } }
        val notTold = coroutineScope {
            (late.map { it to true } + fresh.map { it to false }).map { (notice, sentBefore) ->
                async {
                    val report = try {
                        notices.rows(session.organizationId, session.uid, listOf(noticeRow(session, notice)), SyncWriteTrigger.USER_ACTION)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        NoticeReport(notWritten = 1)
                    }
                    // A manager may not read somebody else's row, nor write over it: a late notice refused both ways may
                    // be stored already, so it is not called "not notified".
                    report.rulesUnavailable || report.notWritten > (if (sentBefore) report.unreadable else 0)
                }
            }.awaitAll().count { it }
        }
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

        /** The status `toolboxTalkIssueWrite` gives a talk that waits for its time. */
        private const val SCHEDULED = "scheduled"

        private const val UNAVAILABLE = "unavailable"

        /** Firestore's codes for a save it looked at and did not store. With any other, or none, it may be stored. */
        private val REFUSED_BY_SERVER = setOf(
            "permission-denied", "unauthenticated", "invalid-argument", "not-found", "already-exists", "failed-precondition", "out-of-range", "unimplemented",
        )
    }
}
