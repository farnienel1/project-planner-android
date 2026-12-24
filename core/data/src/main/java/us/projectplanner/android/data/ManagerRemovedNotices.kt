package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.companyActivityRecipients
import us.projectplanner.android.rulebook.jobManagerRemovedNoticeText
import us.projectplanner.android.rulebook.jobManagerRemovedNoticeType
import us.projectplanner.android.rulebook.personSignatureName
import java.util.UUID

/** Tells the admins that [person] (their stored document) came off [jobCount] jobs. */
fun interface ManagerRemovedTelling {
    suspend fun tell(session: Session, person: JsonObject, jobCount: Int)
}

/**
 * "Manager removed from jobs" (`job_manager_removed`, RULEBOOK §11 and §13, 1.31.0): once a person made an operative,
 * deactivated or deleted is off their jobs, every admin but the one who did it is told. The twin of iOS
 * `NotificationService.notifyJobManagerRemoved` and of the end of web `userStore.removeFromManagedJobs`. The words are
 * `jobManagerRemovedNoticeText`, the name `personSignatureName` (as web), who gets it `companyActivityRecipients` over
 * the roster as it is now ([rosters]), so the person themselves, no longer an active admin, is not among them.
 *
 * One new row each, with an id of its own, as web and iOS: jobs are taken off once, so there is nothing to tell twice.
 * Best effort: without the roster or an answer nothing is written, and nothing here undoes the change.
 */
class ManagerRemovedNotices(
    private val engine: RulebookEngine,
    private val rosters: NoticeRosterSource,
    private val notices: CompanyActivityNotices,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) : ManagerRemovedTelling {
    override suspend fun tell(session: Session, person: JsonObject, jobCount: Int) {
        try {
            val roster = rosters.roster(session.organizationId) ?: return
            val recipients = engine.companyActivityRecipients(JsonObject(mapOf("id" to JsonPrimitive(session.uid))), roster) ?: return
            if (recipients.isEmpty()) return
            val type = engine.jobManagerRemovedNoticeType() ?: return
            val words = engine.jobManagerRemovedNoticeText(engine.personSignatureName(person) ?: return, jobCount) ?: return
            val rows = recipients.map { recipient ->
                JsonObject(mapOf(
                    "id" to JsonPrimitive(newId()),
                    "organizationId" to JsonPrimitive(session.organizationId),
                    "type" to JsonPrimitive(type),
                    "title" to JsonPrimitive(words.title),
                    "message" to JsonPrimitive(words.message),
                    "relatedId" to (person["id"] ?: return),
                    "userId" to JsonPrimitive(recipient),
                ))
            }
            notices.companyActivity(rows, session.uid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The person is off their jobs; the notice is not retried, as every other notice.
        }
    }
}
