package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.deadlineAssignedNotices
import us.projectplanner.android.rulebook.personSignatureName

/** Who hears that a deadline is theirs, told once it is saved. Returns at once and never holds up or fails the save. */
fun interface DeadlineNotices {
    /** [deadline] as saved, and the people it had when the form was opened. */
    fun assigned(session: Session, job: DeadlineJob, deadline: JsonObject, previousAssigneeIds: List<String>)

    companion object {
        val None = DeadlineNotices { _, _, _, _ -> }
    }
}

/**
 * [DeadlineNotices] through the rulebook (P242; iOS `NotificationService.notifyDeadlineAssigned`, web `lib/deadlines/notify.ts`):
 * `deadlineAssignedNotices` decides who is told and the words; each row is written by the notice writer every other
 * notice uses ([NoticeRowWriter]) under the id the rulebook gave it, so one sent again is the same notice. Best effort:
 * with no roster, no answer or a refused row nobody is told, the save stands, and [log] says so (counts and the reason, no
 * names).
 */
class DeadlineNotifier(
    private val engine: RulebookEngine,
    private val rosters: NoticeRosterSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) : DeadlineNotices {
    override fun assigned(session: Session, job: DeadlineJob, deadline: JsonObject, previousAssigneeIds: List<String>) {
        scope.launch {
            try {
                val sent = sendAssigned(session, job, deadline, previousAssigneeIds)
                if (sent.rulesUnavailable) log("deadline_assigned: no rulebook answer; not sent")
                if (sent.notWritten > 0) log("deadline_assigned: ${sent.notWritten} not written")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort, as web and iOS: the deadline is saved; its notice is not retried.
                log("deadline_assigned: not sent (${e.javaClass.simpleName})")
            }
        }
    }

    suspend fun sendAssigned(session: Session, job: DeadlineJob, deadline: JsonObject, previousAssigneeIds: List<String>): NoticeReport {
        val roster = rosters.roster(session.organizationId) ?: return NoticeReport(notWritten = 1)
        val actor = signedInPerson(session)
        val none = NoticeReport(rulesUnavailable = true)
        val by = engine.personSignatureName(actor) ?: return none
        val notices = engine.deadlineAssignedNotices(deadline, previousAssigneeIds, job.name, by, actor, roster) ?: return none
        if (notices.isEmpty()) return NoticeReport()
        val inputs = notices.map { notice ->
            JsonObject(mapOf(
                "id" to (notice["id"] ?: return none),
                "organizationId" to JsonPrimitive(session.organizationId),
                "type" to JsonPrimitive(TYPE),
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
        /** The type `deadlineAssignedNotices`' rows are stored as (§13). iOS `AppNotificationType.deadlineAssigned`. */
        const val TYPE = "deadline_assigned"
    }
}
