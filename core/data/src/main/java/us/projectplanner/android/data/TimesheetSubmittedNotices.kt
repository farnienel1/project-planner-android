package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.timesheetSubmittedNotice
import us.projectplanner.android.rulebook.timesheetSubmittedRecipients

/** A timesheet its person has just signed, saved on the server. */
data class SubmittedTimesheet(
    /** The person's users row (`parseUserDocument`). */
    val person: JsonObject,
    /** The pay run's first day, organisation day. */
    val startDayKey: String,
    /** REV N (0 for the original). */
    val revision: Int,
    /** The signature's moment (`operativeSignedAt`), so signing again is its own notice. */
    val signedAtMs: Long,
)

/** Who hears that a timesheet needs their signature, told once it is saved. Returns at once and never holds up or fails the save. */
fun interface TimesheetSubmittedNotices {
    fun submitted(session: Session, sheet: SubmittedTimesheet)

    companion object {
        val None = TimesheetSubmittedNotices { _, _ -> }
    }
}

/**
 * [TimesheetSubmittedNotices] through the rulebook (RULEBOOK §13; web `notifyTimesheetPendingManagerSignoff`, iOS
 * `NotificationService.notifyTimesheetSubmitted`). `timesheetSubmittedRecipients` decides who is told (nobody for a
 * self-signed person) and `timesheetSubmittedNotice` the words and the row's id, the same on every app. Kotlin gives them
 * the organisation's people ([NoticeRosterSource]) and writes each row as every other notice ([NoticeRowWriter],
 * `notificationCreateDocument`). Best effort: no answer or no roster writes nothing.
 */
class TimesheetSubmittedNotifier(
    private val engine: RulebookEngine,
    private val rosters: NoticeRosterSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
) : TimesheetSubmittedNotices {

    override fun submitted(session: Session, sheet: SubmittedTimesheet) {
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
    suspend fun send(session: Session, sheet: SubmittedTimesheet): NoticeReport {
        val org = session.organizationId
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val recipients = engine.timesheetSubmittedRecipients(sheet.person, roster) ?: return NoticeReport(rulesUnavailable = true)
        var report = NoticeReport()
        for (recipient in recipients) {
            val notice = engine.timesheetSubmittedNotice(sheet.person, recipient, sheet.startDayKey, session.timeZone, sheet.revision, sheet.signedAtMs)
            report += if (notice == null) {
                NoticeReport(rulesUnavailable = true)
            } else {
                val row = notice.value ?: continue
                // Where and by whom the row is written: the security rules refuse one that does not name the signed-in account.
                val input = JsonObject(row + mapOf("organizationId" to JsonPrimitive(org), "actorUserId" to JsonPrimitive(session.uid)))
                rows.rows(org, session.uid, listOf(input), SyncWriteTrigger.USER_ACTION)
            }
        }
        return report
    }
}
