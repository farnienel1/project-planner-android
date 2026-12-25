package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.timesheetSignedNotices

/** A timesheet its line manager has just signed off, saved on the server. */
data class SignedTimesheet(
    /** The person whose sheet it is (`parseUserDocument`). */
    val person: JsonObject,
    /** The pay run's first and last day, organisation days. */
    val startDayKey: String,
    val endDayKey: String,
    /** REV N (0 for the original). */
    val revision: Int,
    /** The counter-signature's moment, so signing again is its own notice. */
    val signedAtMs: Long,
    /** The signer's `personSignatureName`. */
    val signedByName: String,
    /** The line manager changed it before signing (`timesheetSheetChangedByReviewer`, or a signed entry they changed). */
    val changedByReviewer: Boolean,
    /** Signed again because its pay changed. */
    val payChanged: Boolean,
)

/** Tells the person, and their other line managers, that a timesheet was signed off, once it is saved. Returns at once and never holds up or fails the save. */
fun interface TimesheetSignedNotices {
    fun signed(session: Session, sheet: SignedTimesheet)

    companion object {
        val None = TimesheetSignedNotices { _, _ -> }
    }
}

/**
 * [TimesheetSignedNotices] through the rulebook (RULEBOOK §13; web and iOS `notifyTimesheetSignedByManager`): who, the words,
 * each row's id and that it opens the sheet are all `timesheetSignedNotices`' (1.178.0, 1.181.0, P671): the person first, then
 * each of their other line managers ("Line manager update"). Every row is written, as every other notice
 * ([NoticeRowWriter], `notificationCreateDocument`). Best effort: no answer or no roster writes nothing.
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
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val notices = engine.timesheetSignedNotices(
            subject = sheet.person, signer = session.user, signedByName = sheet.signedByName,
            periodStartDayKey = sheet.startDayKey, periodEndDayKey = sheet.endDayKey, timeZone = session.timeZone,
            revision = sheet.revision, signedAtMs = sheet.signedAtMs,
            changedByReviewer = sheet.changedByReviewer, payChanged = sheet.payChanged, roster = roster,
        ) ?: return NoticeReport(rulesUnavailable = true)
        // Where and by whom a row is written: the security rules refuse one that does not name the signed-in account.
        val told = notices.map { JsonObject(it + mapOf("organizationId" to JsonPrimitive(org), "actorUserId" to JsonPrimitive(session.uid))) }
        return if (told.isEmpty()) NoticeReport() else rows.rows(org, session.uid, told, SyncWriteTrigger.USER_ACTION)
    }
}
