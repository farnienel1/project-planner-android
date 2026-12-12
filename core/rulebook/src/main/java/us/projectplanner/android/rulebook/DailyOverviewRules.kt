package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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

/** `rosterPeople(users).userIdAliases`: the roster's same-email ids (duplicate id → kept id). */
suspend fun RulebookEngine.rosterUserIdAliases(users: List<JsonObject>): JsonObject? =
    ((call("rosterPeople", args(JsonArray(users))).valueOrNull() as? JsonObject)?.get("userIdAliases")) as? JsonObject

/** `addCalendarDayKeys(dayKey, days)`: the day key [days] calendar days away (Daily Overview's previous / next day). */
suspend fun RulebookEngine.addCalendarDayKeys(dayKey: String, days: Int): String? =
    (call("addCalendarDayKeys", args(JsonPrimitive(dayKey), JsonPrimitive(days))).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content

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
 * [leaveHalfDayLabel] for many leave slots under the same [policy], in one engine trip and in the order given (the same
 * JSON per slot as the single call). Null when any answer is missing or not text, or the engine gives back a different
 * number of answers: never a partial list. No slots, no trip. iOS has no batch form: it calls
 * `CanonicalBusinessEngine.leaveHalfDayLabel` once per leave row.
 */
suspend fun RulebookEngine.leaveHalfDayLabelEach(timeSlots: List<String>, policy: JsonElement): List<String>? {
    if (timeSlots.isEmpty()) return emptyList()
    val answers = batch(timeSlots.map { RuleCall("leaveHalfDayLabel", args(JsonPrimitive(it), policy)) })
    if (answers.size != timeSlots.size) return null
    return answers.map { answer -> (answer.valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
}

/**
 * `siteMapLeaveSummary({ records, dayKey, timeZone, nonWorkingDayKeys, roster, operatives }).people`: who is on leave on
 * the day, each with the name the rulebook found and the leave record ids. iOS: `siteMapLeaveSummary`.
 */
suspend fun RulebookEngine.siteMapLeavePeople(input: JsonObject): List<JsonObject>? =
    ((call("siteMapLeaveSummary", args(input)).valueOrNull() as? JsonObject)?.get("people") as? JsonArray)
        ?.mapNotNull { it as? JsonObject }
