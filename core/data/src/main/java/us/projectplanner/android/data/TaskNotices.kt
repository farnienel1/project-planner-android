package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.taskCompletedNotices
import us.projectplanner.android.rulebook.taskCreatedNotices

/** Who hears about a new or completed task, told once it is saved. Each returns at once and never holds up or fails the save. */
interface TaskNotices {
    /** "New Task Assigned": [task] as saved, with its `id`. */
    fun created(session: Session, task: JsonObject)

    /** "Task Completed": [task] as saved, with its `id`. */
    fun completed(session: Session, task: JsonObject)

    object None : TaskNotices {
        override fun created(session: Session, task: JsonObject) = Unit
        override fun completed(session: Session, task: JsonObject) = Unit
    }
}

/**
 * [TaskNotices] through the rulebook (P239; iOS `NotificationService.notifyTaskCreated` and `notifyTaskCompleted`, web
 * `lib/notifications/taskNotices.ts`): `taskCreatedNotices` and `taskCompletedNotices` decide who is told and the words.
 * Each row is written by the notice writer every other notice uses ([NoticeRowWriter]) under the id the rulebook gave it, so
 * one sent again is the same notice. Best effort, as web and iOS: with no roster, no Operatives or managers list (a task
 * names those rows, not accounts), no answer or a refused row nobody is told, the save stands, and [log] says so (counts
 * and the reason, no names).
 */
class TaskNotifier(
    private val engine: RulebookEngine,
    private val context: ReplaySessionContext,
    private val rosters: NoticeRosterSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) : TaskNotices {
    override fun created(session: Session, task: JsonObject) = send(CREATED) { sendCreated(session, task) }

    override fun completed(session: Session, task: JsonObject) = send(COMPLETED) { sendCompleted(session, task) }

    private fun send(type: String, work: suspend () -> NoticeReport) {
        scope.launch {
            try {
                val sent = work()
                if (sent.rulesUnavailable) log("$type: no rulebook answer; not sent")
                if (sent.notWritten > 0) log("$type: ${sent.notWritten} not written")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("$type: not sent (${e.javaClass.simpleName})")
            }
        }
    }

    suspend fun sendCreated(session: Session, task: JsonObject): NoticeReport {
        val roster = rosters.roster(session.organizationId) ?: return NoticeReport(notWritten = 1)
        val open = context.current(session.organizationId, session.uid)
        val operatives = open?.operatives() ?: return NoticeReport(notWritten = 1)
        val managers = open.bookingAccess()?.managers ?: return NoticeReport(notWritten = 1)
        val notices = engine.taskCreatedNotices(task, signedInPerson(session), roster, operatives, managers) ?: return NoticeReport(rulesUnavailable = true)
        return write(session, CREATED, notices)
    }

    suspend fun sendCompleted(session: Session, task: JsonObject): NoticeReport {
        val roster = rosters.roster(session.organizationId) ?: return NoticeReport(notWritten = 1)
        val notices = engine.taskCompletedNotices(task, signedInPerson(session), roster) ?: return NoticeReport(rulesUnavailable = true)
        return write(session, COMPLETED, notices)
    }

    private suspend fun write(session: Session, type: String, notices: List<JsonObject>): NoticeReport {
        if (notices.isEmpty()) return NoticeReport()
        val none = NoticeReport(rulesUnavailable = true)
        val inputs = notices.map { notice ->
            JsonObject(mapOf(
                "id" to (notice["id"] ?: return none),
                "organizationId" to JsonPrimitive(session.organizationId),
                "type" to JsonPrimitive(type),
                "title" to (notice["title"] ?: return none),
                "message" to (notice["message"] ?: return none),
                "userId" to (notice["recipientUserId"] ?: return none),
                "actorUserId" to JsonPrimitive(session.uid),
                "relatedId" to (notice["relatedId"] ?: JsonNull),
            ))
        }
        return rows.rows(session.organizationId, session.uid, inputs, SyncWriteTrigger.USER_ACTION)
    }

    private companion object {
        /** The types the rulebook's task notices are stored as (§13). iOS `AppNotificationType.taskCreated`, `.taskCompleted`. */
        const val CREATED = "task_created"
        const val COMPLETED = "task_completed"
    }
}
