package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * `weekendCountsAsHours(weekend, policy)` (RULEBOOK 1.49.0 §4.3): the hours a weekend day's window counts as: the
 * weekday paid day of [policy] with "Same as Monday–Friday", else the stored number, else the rulebook's default. iOS:
 * `CanonicalBusinessEngine.weekendCountsAsHours(_:policy:)`. Null: no answer.
 */
suspend fun RulebookEngine.weekendCountsAsHours(weekend: JsonObject, policy: JsonObject): Double? =
    (call("weekendCountsAsHours", JsonArray(listOf(weekend, policy))).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/**
 * `weekendBreakFor(policy, weekend)` (RULEBOOK 1.19.0 §4.3): `{ paid, minutes, start, end }`, that weekend day's lunch
 * break with the weekday one for whatever it does not store. iOS: `CanonicalBusinessEngine.weekendBreakFor`.
 */
suspend fun RulebookEngine.weekendBreakFor(policy: JsonObject, weekend: JsonObject): JsonObject? =
    call("weekendBreakFor", JsonArray(listOf(policy, weekend))).valueOrNull() as? JsonObject

/**
 * `weekendDayRateNote(policy, "saturday" | "sunday")` (RULEBOOK 1.49.0): what a day rate pays for the window; null when the
 * day has no window. iOS: `CanonicalBusinessEngine.weekendDayRateNote`.
 */
suspend fun RulebookEngine.weekendDayRateNote(policy: JsonObject, weekday: String): String? =
    (call("weekendDayRateNote", JsonArray(listOf(policy, JsonPrimitive(weekday)))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
