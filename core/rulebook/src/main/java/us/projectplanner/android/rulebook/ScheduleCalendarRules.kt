package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// My Schedule's "Add this week to Calendar" (rulebook 1.153.0, P430, RULEBOOK §10; web lib/canonical/scheduleCalendar.ts;
// parity A27). Which bookings are events, their hours, days, titles, the file's text and its name are all the rulebook's.
// iOS main (cd9b924) still builds its events in Swift (`MyScheduleView.weekExportEvents`, `ScheduleCalendarExport`); the
// 1.153.0 notes move it to these exports. Kotlin only passes inputs and shares the answer; a null return means the engine
// had no answer ("Couldn't load the rules — try again").

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `scheduleCalendarEvents`' answer.
 *
 * @property events the events as the rule gave them (`{ id, collection, dayKey, title, startIso, endIso, startLocal,
 *   endLocal, timeZone }`), earliest first, passed on to [scheduleCalendarIcs] unread.
 * @property leftOutMessage names the bookings whose day or times cannot be used; empty when none were left out.
 */
data class ScheduleCalendarWeek(val events: List<JsonObject>, val leftOutMessage: String)

/**
 * `scheduleCalendarEvents({ labour, managerSchedule, places, policyState, timeZone, weekDayKey })`: the person's own
 * bookings of the Monday–Sunday organisation week holding `weekDayKey`, as wall-clock times in the organisation's zone.
 * [input] is passed as built (`weekCalendarInput` in core/data). Null: no answer. iOS: none yet (Swift).
 */
suspend fun RulebookEngine.scheduleCalendarEvents(input: JsonObject): ScheduleCalendarWeek? {
    val answer = call("scheduleCalendarEvents", args(input)).valueOrNull() as? JsonObject ?: return null
    val events = (answer["events"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
    return ScheduleCalendarWeek(events, answer["leftOutMessage"].asText() ?: return null)
}

/**
 * `scheduleCalendarIcs({ events, calendarName, stampIso })`: the `.ics` file's text, UTC times and CRLF lines. Empty when
 * there is nothing to export: no file is made then. [stampIso] is when the file is made. Null: no answer. iOS: none (it
 * writes to the phone's calendar).
 */
suspend fun RulebookEngine.scheduleCalendarIcs(events: List<JsonObject>, calendarName: String, stampIso: String): String? =
    call("scheduleCalendarIcs", args(JsonObject(mapOf(
        "events" to JsonArray(events),
        "calendarName" to JsonPrimitive(calendarName),
        "stampIso" to JsonPrimitive(stampIso),
    )))).valueOrNull().asText()

/** `scheduleCalendarName(organizationName)`: "Acme Ltd – My Schedule", or "My Schedule" with no name. Null: no answer. */
suspend fun RulebookEngine.scheduleCalendarName(organizationName: String?): String? =
    call("scheduleCalendarName", args(organizationName?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().asText()

/** `scheduleCalendarFileName(weekDayKey)`: "my-schedule-2026-12-21.ics", the Monday of the week. Null: no answer. */
suspend fun RulebookEngine.scheduleCalendarFileName(weekDayKey: String): String? =
    call("scheduleCalendarFileName", args(JsonPrimitive(weekDayKey))).valueOrNull().asText()

/**
 * The words Android shows from `SCHEDULE_CALENDAR_COPY`: [button] "Add this week to Calendar" and [noBookings] "No bookings
 * this week to add.". Its destinations name the iPhone or web's download, so Android uses none of them.
 */
data class ScheduleCalendarCopy(val button: String, val noBookings: String)

/** `SCHEDULE_CALENDAR_COPY`. Null without both words. */
suspend fun RulebookEngine.scheduleCalendarCopy(): ScheduleCalendarCopy? {
    val copy = constant("SCHEDULE_CALENDAR_COPY").valueOrNull() as? JsonObject ?: return null
    return ScheduleCalendarCopy(copy["button"].asText() ?: return null, copy["noBookings"].asText() ?: return null)
}
