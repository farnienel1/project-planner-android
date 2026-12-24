package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.TIMESHEET_SIGNED_NOTICE_TYPE
import us.projectplanner.android.rulebook.notificationDocumentId
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetSignedNoticeKey
import us.projectplanner.android.rulebook.timesheetSignedNoticeText
import us.projectplanner.android.rulebook.timesheetSignedRecipients

/** A timesheet its line manager has just signed off, saved on the server. */
data class SignedTimesheet(
    /** The person whose sheet it is (`parseUserDocument`). */
    val person: JsonObject,
    /** The pay run's first day, organisation day. */
    val startDayKey: String,
    /** REV N (0 for the original). */
    val revision: Int,
    /** The counter-signature's moment, so signing again is its own notice. */
    val signedAtMs: Long,
    val signedByName: String,
    /** The line manager changed it before signing (`timesheetSheetChangedByReviewer`, or a signed entry they changed). */
    val changedByReviewer: Boolean,
    /** Signed again because its pay changed. */
    val payChanged: Boolean,
)

/** Tells the person their timesheet was signed off, once it is saved. Returns at once and never holds up or fails the save. */
fun interface TimesheetSignedNotices {
    fun signed(session: Session, sheet: SignedTimesheet)

    companion object {
        val None = TimesheetSignedNotices { _, _ -> }
    }
}

/**
 * [TimesheetSignedNotices] through the rulebook (RULEBOOK §13; web and iOS `notifyTimesheetSignedByManager`): who
 * (`timesheetSignedRecipients`), the words (`timesheetSignedNoticeText`) and the row's id
 * (`timesheetNotificationDedupeKey` then `notificationDocumentId`), the same on every app. Written as every other notice
 * ([NoticeRowWriter], `notificationCreateDocument`). Best effort: no answer or no roster writes nothing.
 *
 * Not sent: the other line managers' notice (`line_manager_peer_update`). The rulebook says who gets it and its id, but
 * its title and message are each app's own text (proposal P671).
 */
class TimesheetSignedNotifier(
    private val engine: RulebookEngine,
    private val rosters: NoticeRosterSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
) : TimesheetSignedNotices {

    override fun signed(session: Session, sheet: SignedTimesheet) {
        scope.launch {
            try {
                send(session, sheet)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort, as web and iOS: the signature is saved; its notice is not retried.
            }
        }
    }

    /** The rows for one signature, written; what was written. */
    suspend fun send(session: Session, sheet: SignedTimesheet): NoticeReport {
        val org = session.organizationId
        val unavailable = NoticeReport(rulesUnavailable = true)
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val subjectId = sheet.person.text("id").orEmpty()
        val recipients = engine.timesheetSignedRecipients(sheet.person, session.user, roster) ?: return unavailable
        if (recipients.isEmpty()) return NoticeReport()
        val type = engine.textConstant(TIMESHEET_SIGNED_NOTICE_TYPE) ?: return unavailable
        val words = engine.timesheetSignedNoticeText(sheet.signedByName, sheet.changedByReviewer, sheet.payChanged) ?: return unavailable
        val key = engine.timesheetSignedNoticeKey(type, subjectId, sheet.startDayKey, session.timeZone, sheet.revision, sheet.signedAtMs) ?: return unavailable
        val id = engine.notificationDocumentId(key.value ?: return NoticeReport()) ?: return unavailable
        val weekStart = engine.organizationDayStartMs(sheet.startDayKey, session.timeZone) ?: return unavailable
        var report = NoticeReport()
        for (recipient in recipients) {
            report += rows.rows(org, session.uid, listOf(JsonObject(mapOf(
                "id" to JsonPrimitive(id),
                "type" to JsonPrimitive(type),
                "title" to JsonPrimitive(words.title),
                "message" to JsonPrimitive(words.message),
                "userId" to JsonPrimitive(recipient),
                "deepLinkUserId" to JsonPrimitive(subjectId),
                "deepLinkWeekStartMs" to JsonPrimitive(weekStart),
                // Where and by whom the row is written: the security rules refuse one that does not name the signed-in account.
                "organizationId" to JsonPrimitive(org),
                "actorUserId" to JsonPrimitive(session.uid),
            ))), SyncWriteTrigger.USER_ACTION)
        }
        return report
    }
}
