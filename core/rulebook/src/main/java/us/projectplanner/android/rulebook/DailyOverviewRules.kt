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
