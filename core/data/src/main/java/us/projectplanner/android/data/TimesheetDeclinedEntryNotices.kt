package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetDeclinedEntryNotices

/** A person's saved change to the price work or expenses of their own timesheet. */
data class ChangedTimesheetEntries(
    val personId: String,
    /** The pay run's first day, organisation day. */
    val startDayKey: String,
    /** The organisation's currency (`resolveOrganizationCurrency`); null while it was not known. */
    val currency: String?,
    /** The sheet as they had it, and as it was saved (`timesheetLoadedSheet`'s fields). */
    val before: JsonObject,
    val after: JsonObject,
)

/** Whoever signs hears that an entry like a declined one is there again. Returns at once and never holds up or fails the save. */
fun interface DeclinedEntryNotices {
    fun changed(session: Session, change: ChangedTimesheetEntries)

    companion object {
        val None = DeclinedEntryNotices { _, _ -> }
    }
}

/**
 * [DeclinedEntryNotices] through the rulebook (1.190.0, points 14 and 15; web `notifyDeclinedEntries`): `timesheetDeclinedEntryNotices`
 * decides whether anybody is told, who, and the words and the row's id, the same on every app. Kotlin gives it the
 * organisation's people ([NoticeRosterSource]) and writes each row as every other notice ([NoticeRowWriter],
 * `notificationCreateDocument`). Best effort: no answer or no roster writes nothing.
 */
class DeclinedEntryNotifier(
    private val engine: RulebookEngine,
    private val rosters: NoticeRosterSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
) : DeclinedEntryNotices {

    override fun changed(session: Session, change: ChangedTimesheetEntries) {
        scope.launch {
            try {
                send(session, change)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort, as web: the change is saved; its notice is not retried.
            }
        }
    }

    /** The rows for one saved change, written; what was written. */
    suspend fun send(session: Session, change: ChangedTimesheetEntries): NoticeReport {
        val org = session.organizationId
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val person = roster.firstOrNull { it.text("id") == change.personId } ?: return NoticeReport(notWritten = 1)
        val name = engine.personSignatureName(person) ?: return NoticeReport(rulesUnavailable = true)
        val notices = engine.timesheetDeclinedEntryNotices(
            subject = JsonObject(person + ("displayName" to JsonPrimitive(name))), before = change.before, after = change.after,
            periodStartDayKey = change.startDayKey, timeZone = session.timeZone, revision = (change.after["revision"] as? JsonPrimitive)?.intOrNull,
            currency = change.currency, roster = roster,
        ) ?: return NoticeReport(rulesUnavailable = true)
        if (notices.isEmpty()) return NoticeReport()
        // Where and by whom the rows are written: the security rules refuse one that does not name the signed-in account.
        val inputs = notices.map { JsonObject(it + mapOf("organizationId" to JsonPrimitive(org), "actorUserId" to JsonPrimitive(session.uid))) }
        return rows.rows(org, session.uid, inputs, SyncWriteTrigger.USER_ACTION)
    }
}
