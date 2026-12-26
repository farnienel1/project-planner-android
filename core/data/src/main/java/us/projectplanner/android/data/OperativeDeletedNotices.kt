package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.operativeDeletedNotice
import java.util.UUID

/** Tells the admins an operative was deleted, once the account is gone. Returns at once and never holds up or fails the delete. */
fun interface OperativeDeletedNotices {
    /** [person] as they were before the delete: `{ id, firstName, surname, email, role }`. */
    fun deleted(session: Session, person: JsonObject)

    companion object {
        val None = OperativeDeletedNotices { _, _ -> }
    }
}

/**
 * [OperativeDeletedNotices] through the rulebook (RULEBOOK §11, §13 `operative_deleted`; iOS
 * `NotificationService.notifyOperativeDeleted`, web `notifyOperativeDeleted`): when it is due, its words and who gets it are
 * `operativeDeletedNotice`'s (1.178.0, P481). Each row has a new id (1.188.0, point 81), so everyone deleted is told of, also
 * somebody deleted before and added again. Best effort: without the roster or an answer nothing is written, and
 * nothing here undoes the delete.
 */
class OperativeDeletedNotifier(
    private val engine: RulebookEngine,
    private val rosters: NoticeRosterSource,
    private val notices: CompanyActivityNotices,
    private val scope: CoroutineScope,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) : OperativeDeletedNotices {

    override fun deleted(session: Session, person: JsonObject) {
        scope.launch {
            try {
                send(session, person)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The person is deleted; the notice is not retried, as every other notice.
            }
        }
    }

    /** The rows for one deleted person, written; what was written. */
    suspend fun send(session: Session, person: JsonObject): NoticeReport {
        val roster = rosters.roster(session.organizationId) ?: return NoticeReport(notWritten = 1)
        val actor = JsonObject(session.user + ("id" to JsonPrimitive(session.uid)))
        val answer = engine.operativeDeletedNotice(person, actor, roster) ?: return NoticeReport(rulesUnavailable = true)
        val notice = answer.value?.takeIf { it.userIds.isNotEmpty() } ?: return NoticeReport()
        return notices.companyActivity(
            notice.userIds.map { userId ->
                JsonObject(mapOf(
                    "id" to JsonPrimitive(newId()),
                    "organizationId" to JsonPrimitive(session.organizationId),
                    "type" to JsonPrimitive(notice.type),
                    "title" to JsonPrimitive(notice.title),
                    "message" to JsonPrimitive(notice.message),
                    "relatedId" to (notice.relatedId?.let(::JsonPrimitive) ?: JsonNull),
                    "userId" to JsonPrimitive(userId),
                ))
            },
            session.uid,
        )
    }
}
