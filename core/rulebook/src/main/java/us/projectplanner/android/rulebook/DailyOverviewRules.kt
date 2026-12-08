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
