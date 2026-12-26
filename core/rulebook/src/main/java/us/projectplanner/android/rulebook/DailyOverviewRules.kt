package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Daily Overview (RULEBOOK §6, 1.118.0, P16). iOS: `CanonicalBusinessEngine.dailyOverviewDay` /
// `dailyOverviewSettings` (web `docs/ios-handoff/p16-daily-overview.md`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `dailyOverviewSettings({ organizationId, liveOrganizationId, data, dayKey, timeZone, now })`: the day's working hours
 * and warning settings from the organisation document as stored. Null when the engine had no answer, or (the rulebook's
 * own answer) while the open organisation's document is not loaded.
 */
suspend fun RulebookEngine.dailyOverviewSettings(input: JsonObject): JsonObject? =
    call("dailyOverviewSettings", args(input)).valueOrNull() as? JsonObject

/** `dailyOverviewDay(input)`: the whole day, every figure and text made. Null when the engine had no answer. */
suspend fun RulebookEngine.dailyOverviewDay(input: JsonObject): JsonObject? =
    call("dailyOverviewDay", args(input)).valueOrNull() as? JsonObject

/**
 * `dailyOverviewMayPublish({ bookingsLoading, bookingCount, managerLoading, managerBookingCount })` (RULEBOOK §6,
 * 1.185.0): true once people may be named unbooked, and counted so, from the labour and manager bookings here. While it
 * is false the bookings that have come still show. Null when the engine had no answer. iOS twin: none yet.
 */
suspend fun RulebookEngine.dailyOverviewMayPublish(bookingsLoading: Boolean, bookingCount: Int, managerLoading: Boolean, managerBookingCount: Int): Boolean? =
    (call("dailyOverviewMayPublish", args(JsonObject(mapOf(
        "bookingsLoading" to JsonPrimitive(bookingsLoading),
        "bookingCount" to JsonPrimitive(bookingCount),
        "managerLoading" to JsonPrimitive(managerLoading),
        "managerBookingCount" to JsonPrimitive(managerBookingCount),
    )))).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `addCalendarDayKeys(dayKey, days)`: the day key [days] calendar days away (Daily Overview's previous / next day; memoised). */
suspend fun RulebookEngine.addCalendarDayKeys(dayKey: String, days: Int): String? =
    (call("addCalendarDayKeys", args(JsonPrimitive(dayKey), JsonPrimitive(days)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content

/** `dateOverviewPickerRange(todayKey)`'s answer: the first and last day Date Overview's calendar offers, both included. */
data class DateOverviewRange(val first: String, val last: String)

/**
 * `dateOverviewPickerRange(todayKey)` (1.196.0, Android P175): one calendar year either side of the organisation's today
 * [todayKey]. Null: no day was given, or no answer. iOS: `HistoricDailyOverviewView`'s `minDate` and `maxDate`, in Swift.
 */
suspend fun RulebookEngine.dateOverviewPickerRange(todayKey: String): DateOverviewRange? {
    val answer = call("dateOverviewPickerRange", args(JsonPrimitive(todayKey))).valueOrNull() as? JsonObject ?: return null
    fun day(name: String) = (answer[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return DateOverviewRange(day("first") ?: return null, day("last") ?: return null)
}

/**
 * [addCalendarDayKeys] for many `(dayKey, days)` steps in one engine trip, in the order given (the same JSON per step as
 * the single call). Null when any answer is missing or not text, or the engine gives back a different number of answers:
 * never a partial list. No steps, no trip. iOS has no twin: it steps the day with its organisation calendar.
 */
suspend fun RulebookEngine.addCalendarDayKeysEach(steps: List<Pair<String, Int>>): List<String>? {
    if (steps.isEmpty()) return emptyList()
    val answers = batch(steps.map { (dayKey, days) -> RuleCall("addCalendarDayKeys", args(JsonPrimitive(dayKey), JsonPrimitive(days))) })
    if (answers.size != steps.size) return null
    return answers.map { answer -> (answer.valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
}

/**
 * The organisation day a page was opened on (its `dayKey` argument: Not synced's "Open day", a notification's day), read
 * by the rulebook: `addCalendarDayKeys(raw, 0)`, which reads `YYYY-MM-DD` and writes the calendar day it names (a day past
 * the month's end rolls on, as iOS `CanonicalBusinessEngine.date(fromDayKey:)` does for the same jump in `HomeView`'s
 * `.dailyOverview`). Kept only when the answer reads back as itself, so text that is not a day gives null. Null also when
 * the engine had no answer: the page then opens on today, as iOS does when `date(fromDayKey:)` gives nil. No date maths
 * and no zone here: a day key is a calendar day.
 */
suspend fun RulebookEngine.pageDayKey(raw: String?): String? {
    if (raw.isNullOrEmpty()) return null
    val day = addCalendarDayKeys(raw, 0) ?: return null
    return day.takeIf { addCalendarDayKeys(it, 0) == it }
}

/**
 * `calendarDaysBetween(fromKey, toKey)`: whole calendar days from one day key to another (negative when [toKey] is
 * earlier). Null when the engine had no answer or a key was not a day key (the rulebook's NaN arrives as no number).
 */
suspend fun RulebookEngine.calendarDaysBetween(fromKey: String, toKey: String): Int? =
    (call("calendarDaysBetween", args(JsonPrimitive(fromKey), JsonPrimitive(toKey))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }?.toInt()

/**
 * `dailyOverviewStandardHoursLabel({ policyOrState, dayKey, timeZone, loaded })`: the "Standard hrs" label and its hint
 * under the working hours in effect on the day. iOS: `CanonicalBusinessEngine.dailyOverviewStandardHoursLabel`.
 */
suspend fun RulebookEngine.dailyOverviewStandardHoursLabel(input: JsonObject): JsonObject? =
    call("dailyOverviewStandardHoursLabel", args(input)).valueOrNull() as? JsonObject

/** `leaveHalfDayLabel(timeSlot, policy)`: "Full day", or "AM 07:30–11:45" under the policy's hours. */
suspend fun RulebookEngine.leaveHalfDayLabel(timeSlot: String, policy: JsonElement): String? =
    (call("leaveHalfDayLabel", args(JsonPrimitive(timeSlot), policy)).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content

/**
 * `siteMapLeaveSummary({ records, dayKey, timeZone, nonWorkingDayKeys, roster, operatives }).people`: who is on leave on
 * the day, each with the name the rulebook found and the leave record ids. iOS: `siteMapLeaveSummary`.
 */
suspend fun RulebookEngine.siteMapLeavePeople(input: JsonObject): List<JsonObject>? =
    ((call("siteMapLeaveSummary", args(input)).valueOrNull() as? JsonObject)?.get("people") as? JsonArray)
        ?.mapNotNull { it as? JsonObject }
