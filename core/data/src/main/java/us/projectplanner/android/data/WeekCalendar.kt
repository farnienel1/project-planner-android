package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.scheduleCalendarCopy
import us.projectplanner.android.rulebook.scheduleCalendarEvents
import us.projectplanner.android.rulebook.scheduleCalendarFileName
import us.projectplanner.android.rulebook.scheduleCalendarIcs
import us.projectplanner.android.rulebook.scheduleCalendarName
import us.projectplanner.android.rulebook.text

/** What one press of My Schedule's "Add this week to Calendar" gives. */
sealed interface WeekCalendar {
    /**
     * The `.ics` file to share; [leftOutMessage] names the bookings the rule left out (empty: none). [mayBeMissing]: some
     * of the week's bookings may not be in it ([WeekBookings.MayBeMissing]), which has to be said before it is shared.
     */
    data class File(val name: String, val text: String, val leftOutMessage: String, val mayBeMissing: Boolean = false) : WeekCalendar

    /** No file: "No bookings this week to add.", with the bookings left out when there were any. */
    data class Empty(val message: String) : WeekCalendar

    /** No file, and "No bookings this week" can't be said: some may be missing ([WeekBookings.MayBeMissing]). */
    data class NoneYet(val leftOutMessage: String) : WeekCalendar
}

/**
 * `scheduleCalendarEvents`' input for the week shown: the rows My Schedule lists ([MyScheduleState.Ready.days]: labour
 * bookings that occupy their day and manager schedule bookings, each with its organisation `dayKey`), the jobs loaded and
 * the working-hours state. Only the fields the rule reads are passed, so a booking's notes never go near a calendar.
 */
internal fun weekCalendarInput(week: MyScheduleState.Ready, timeZone: String): JsonObject {
    fun pick(row: JsonObject, vararg keys: String) = JsonObject(keys.associateWith { row[it] ?: JsonNull })
    return JsonObject(mapOf(
        "labour" to JsonArray(week.days.flatMap { it.onSite }.map { pick(it.booking, *BOOKING_FIELDS, "status", "projectId") }),
        "managerSchedule" to JsonArray(week.days.flatMap { it.attendance }.map { pick(it.booking, *BOOKING_FIELDS, "locationType", "locationId", "customLocationName") }),
        "places" to JsonArray(week.jobs.map { pick(it, "id", "jobNumber", "siteName") }),
        "policyState" to week.policyState,
        "timeZone" to JsonPrimitive(timeZone),
        "weekDayKey" to JsonPrimitive(week.weekStartKey),
    ))
}

private val BOOKING_FIELDS = arrayOf("id", "dayKey", "timeSlot", "workStartTime", "workEndTime", "isBreakRemoved")

/**
 * My Schedule's week as a calendar file (rulebook 1.153.0, P430; the owner chose sharing an `.ics`, P431): the events,
 * their words, the file's text and name are the rulebook's (`scheduleCalendarEvents`, `scheduleCalendarName`,
 * `scheduleCalendarIcs`, `scheduleCalendarFileName`, `SCHEDULE_CALENDAR_COPY`). [timeZone] is the organisation's; [nowMs]
 * is the moment the file is made (its `DTSTAMP`). Null: no answer, or the bookings are still on their
 * way ([MyScheduleState.Ready.bookings]; the page waits for them first), so nothing is shared. iOS:
 * `MyScheduleView.weekExportEvents` with `ScheduleCalendarExport` (Swift).
 */
suspend fun weekCalendar(
    engine: RulebookEngine,
    week: MyScheduleState.Ready,
    organizationName: String?,
    timeZone: String,
    nowMs: Long,
): WeekCalendar? {
    val mayBeMissing = when (week.bookings) {
        // Never a file, nor "No bookings", from a week whose bookings are still on their way.
        WeekBookings.Loading, WeekBookings.RulesUnavailable -> return null
        WeekBookings.MayBeMissing -> true
        WeekBookings.Arrived -> false
    }
    val answer = engine.scheduleCalendarEvents(weekCalendarInput(week, timeZone)) ?: return null
    val name = engine.scheduleCalendarName(week.organization?.text("name") ?: organizationName) ?: return null
    // Empty when there is nothing to export: then no file is made.
    val text = engine.scheduleCalendarIcs(answer.events, name, DailyOverviewInput.iso(nowMs)) ?: return null
    if (text.isEmpty()) {
        if (mayBeMissing) return WeekCalendar.NoneYet(answer.leftOutMessage)
        val none = engine.scheduleCalendarCopy()?.noBookings ?: return null
        return WeekCalendar.Empty(listOf(none, answer.leftOutMessage).filter { it.isNotBlank() }.joinToString(" "))
    }
    return WeekCalendar.File(engine.scheduleCalendarFileName(week.weekStartKey) ?: return null, text, answer.leftOutMessage, mayBeMissing)
}
