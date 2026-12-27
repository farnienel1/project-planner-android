package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreValues
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.ToolboxReminder
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxLibraryTalks
import us.projectplanner.android.rulebook.toolboxReminderTalkTitle
import us.projectplanner.android.rulebook.toolboxTalkReminder
import java.util.Locale
import java.util.UUID

/** One press of "Remind pending" on an issued talk or RAMS. */
data class ToolboxRemindRequest(
    val jobId: String,
    val isSmallWorks: Boolean,
    val issueId: String,
    /** Every users document of the organisation. */
    val roster: List<JsonObject>,
)

/** What a reminder came to. The screen words each one; none is a guess. */
sealed interface ToolboxRemindOutcome {
    /** [people] are asked again; [notTold] of them could not be sent their notification. */
    data class Sent(val people: Int, val notTold: Int = 0) : ToolboxRemindOutcome

    /** Nobody but the sender is still to sign it, or the talk waits for its time: nobody was reminded. */
    data object NobodyPending : ToolboxRemindOutcome

    /** The stored records no longer have the talk (removed elsewhere): nothing written. */
    data object Gone : ToolboxRemindOutcome

    /** Offline: a reminder is online only; [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was sent. */
    data class Offline(val message: String) : ToolboxRemindOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was sent. */
    data object RulesUnavailable : ToolboxRemindOutcome

    /** The job's Health & Safety page is full, so nobody was notified: [message] is the rulebook's, said alone. */
    data class PageFull(val message: String) : ToolboxRemindOutcome

    /** The save was not confirmed, so nobody was notified; [message] is the reason ("" when there is none). */
    data class Failed(val message: String) : ToolboxRemindOutcome
}

/**
 * "Remind pending" (parity A54; RULEBOOK §39, P472): iOS `ProjectHealthSafetyViewModel.sendReminder`. Who is asked again,
 * the stamp on each of their signature entries and their notices are `toolboxTalkReminder`'s, the talk's name
 * `toolboxReminderTalkTitle`'s.
 *
 * - **Online only**: `offlineAvailability` does not name the action, so the rulebook answers online only.
 * - **One transaction** reads the job's H&S documents (`healthSafetyDocumentIds`, joined as the page joins them), so
 *   somebody who signed a moment ago is not reminded, and updates the copy that holds the talk: only the field paths the
 *   rulebook names plus the `arrayUnion` of its rows, with the write metadata. The moment is fixed once per press, so a
 *   transaction Firestore runs twice stamps the same values and unions the same rows.
 * - **Only the rows it changes**: no list of the document is written whole, so `healthSafetyDocumentWriteFields` is not
 *   needed and a colleague's rows cannot be lost.
 * - **Notices** go out once the server has the stamps, one per person. The rulebook gives them no `id`, so each gets its
 *   own here (iOS and web do the same): a later press is a new reminder.
 *
 * Runs in [scope], so leaving the page never cuts a reminder half way.
 */
class ToolboxReminderSender(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val notices: NoticeRowWriter,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase(Locale.ROOT) },
) {
    private val gate = OfflineGate(engine)

    suspend fun remind(session: Session, request: ToolboxRemindRequest): ToolboxRemindOutcome = scope.async { send(session, request) }.await()

    private suspend fun send(session: Session, request: ToolboxRemindRequest): ToolboxRemindOutcome {
        when (val answer = gate.gate(ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return ToolboxRemindOutcome.Offline(answer.message)
            ActionGate.RulesUnavailable -> return ToolboxRemindOutcome.RulesUnavailable
        }
        return try {
            val ids = engine.healthSafetyDocumentIds(request.jobId, request.isSmallWorks)?.ifEmpty { null } ?: return ToolboxRemindOutcome.RulesUnavailable
            if (session.organizationId.isBlank() || ids.any { it.isBlank() || '/' in it }) return ToolboxRemindOutcome.Failed("")
            val paths = ids.map { siteDocumentPath(session.organizationId, "settings", it) }
            val at = nowMs()
            val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
                val copies = paths.mapNotNull { path -> read(path)?.let { path to it } }
                val merged = mergedHealthSafetyDocuments(engine, copies.map { it.second }) ?: noAnswer()
                val parsed = engine.parseHealthSafetyDocument(merged, request.jobId, session.timeZone) ?: noAnswer()
                val issues = parsed.siteRows("issues")
                val issue = issues.getOrNull(indexOf(request.issueId, issues) ?: noAnswer()) ?: return@transaction null
                val path = copies.firstOrNull { (_, stored) -> (indexOf(request.issueId, stored.siteRows("issues")) ?: noAnswer()) >= 0 }?.first
                    ?: return@transaction null
                // A built-in talk the job holds no copy of is named from the library; the job's own copy comes first.
                val library = engine.toolboxLibraryTalks(listOfNotNull(issue.text("talkId"))) ?: noAnswer()
                val talks = parsed.siteRows("talks") + library.mapNotNull { it.value }
                val title = engine.toolboxReminderTalkTitle(issue, talks, parsed.siteRows("ramsDocuments")) ?: noAnswer()
                val reminder = engine.toolboxTalkReminder(
                    issue, parsed.siteRows("signatures"), title, session.user, request.roster,
                    request.jobId, if (request.isSmallWorks) "smallWorks" else "projects", at,
                ) ?: noAnswer()
                // The rows this press changes, from what this transaction read (never from the page): no list is written whole.
                val changed = stamps(reminder)
                if (!changed.write.isEmpty) update(path, changed.write, withMetadata = true, tokens = changed.tokens)
                reminder
            }
            when (result) {
                is TransactionResult.Committed -> result.value?.let { tell(session, it) } ?: ToolboxRemindOutcome.Gone
                TransactionResult.RulesUnavailable -> ToolboxRemindOutcome.RulesUnavailable
                // `syncWriteAllowed` refused the trigger: it has no words of its own, so the page says it was not sent.
                TransactionResult.NotAllowed -> ToolboxRemindOutcome.Failed("")
                is TransactionResult.Failed ->
                    if (result.code == UNAVAILABLE) engine.offlineOnlineOnlyMessage()?.let(ToolboxRemindOutcome::Offline) ?: ToolboxRemindOutcome.RulesUnavailable
                    else healthSafetyPageFull(engine, result.code, result.serverWords)?.let(ToolboxRemindOutcome::PageFull) ?: ToolboxRemindOutcome.Failed(result.message)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolboxRemindOutcome.Failed("")
        }
    }

    /** Where the issue is among [rows], ids compared as `normalizeDocumentId` gives them; -1 when it is not there, null without an answer. */
    private suspend fun indexOf(issueId: String, rows: List<JsonObject>): Int? {
        val keys = engine.normalizeDocumentIds(rows.map { it.text("id").orEmpty() } + issueId) ?: return null
        return if (keys.last().isEmpty()) -1 else keys.dropLast(1).indexOf(keys.last())
    }

    /** The reminder's field paths and its array rows as one update, its moments as Timestamps. Plumbing: the fields are the rulebook's. */
    private fun stamps(reminder: ToolboxReminder): ChangedRows {
        val tokens = HashMap<String, Any?>()
        fun moment(field: String, value: JsonElement): JsonElement {
            val ms = (value as? JsonPrimitive)?.takeIf { field in reminder.timestampFields && !it.isString }?.longOrNull ?: return value
            val token = "$INSTANT_TOKEN$ms"
            tokens[token] = writer.timestamp(ms)
            return JsonPrimitive(token)
        }
        val set = LinkedHashMap<String, JsonElement>()
        reminder.fieldWrites.forEach { set[it.fieldPath.joinToString(".")] = moment(it.fieldPath.last(), it.value) }
        val rows = reminder.arrayRows.map { row -> FirestoreValues.convert(JsonObject(row.mapValues { (key, value) -> moment(key, value) }), tokens) }
        if (rows.isNotEmpty()) {
            tokens[ARRAY_UNION_TOKEN] = writer.arrayUnion(rows)
            set["signatures"] = JsonPrimitive(ARRAY_UNION_TOKEN)
        }
        return ChangedRows(RulebookWrite(JsonObject(set)), tokens)
    }

    /** Only the signature rows one press changes, and the Firestore values [write] names by token. */
    private class ChangedRows(val write: RulebookWrite, val tokens: Map<String, Any?>)

    /** Writes the reminder's notices now the server has the stamps, and counts the ones that could not be written. */
    private suspend fun tell(session: Session, reminder: ToolboxReminder): ToolboxRemindOutcome {
        if (reminder.notices.isEmpty()) return ToolboxRemindOutcome.NobodyPending
        val notTold = coroutineScope {
            reminder.notices.map { notice ->
                val row = JsonObject(notice + mapOf(
                    "id" to JsonPrimitive(newId()),
                    "organizationId" to JsonPrimitive(session.organizationId),
                    "actorUserId" to JsonPrimitive(session.uid),
                ))
                async {
                    try {
                        val report = notices.rows(session.organizationId, session.uid, listOf(row), SyncWriteTrigger.USER_ACTION)
                        report.rulesUnavailable || report.notWritten > 0
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        true
                    }
                }
            }.awaitAll().count { it }
        }
        return ToolboxRemindOutcome.Sent(reminder.notices.size, notTold)
    }

    companion object {
        /** Not one of `OFFLINE_ACTIONS`, so the rulebook answers online only (RULEBOOK §2). */
        const val ACTION = "health_safety.remind_toolbox_talk"

        private const val UNAVAILABLE = "unavailable"
        private const val INSTANT_TOKEN = "\u0000reminder-instant-"
        private const val ARRAY_UNION_TOKEN = "\u0000reminder-array-union"
    }
}
