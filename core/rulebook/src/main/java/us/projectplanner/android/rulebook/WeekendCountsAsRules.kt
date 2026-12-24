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
