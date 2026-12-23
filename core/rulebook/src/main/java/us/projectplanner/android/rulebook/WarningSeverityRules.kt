package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// Warnings' priorities (RULEBOOK §5 "Priorities", 1.137.0, Android P380; web `lib/canonical/warningSeverity.ts`). Every
// warning row the rulebook gives carries `severity` ("high", "medium" or "low"); the hero's High / Medium / Low figures
// and the words that explain them are the rulebook's. iOS: `WarningsService.totals` (`highCount` / `mediumCount` /
// `lowCount`, over `uniqueActive`), `WarningsHeroCard` and `WarningsDetailView.emptyState`. Kotlin only passes rows and
// shows the answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.count(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    ?.takeIf { it >= 0 && it == Math.floor(it) }?.toInt()

/** `warningSeverityCounts(rows)` → `{ high, medium, low, total }`. */
data class WarningSeverityCounts(val high: Int, val medium: Int, val low: Int, val total: Int)

/**
 * `warningSeverityCounts(rows)`: the High / Medium / Low figures over the rows the screen shows as active (the caller
 * drops approved and dismissed rows first). Each row is `{ severity, resolutionKey?, id? }`; a row repeating an earlier
 * row's key (its `resolutionKey`, else its `id`, compared exactly) counts once, as iOS `uniqueActive`; a row with no
 * known severity is not counted. Null when the engine had no answer. iOS: `WarningsService.totals(for:)`.
 */
suspend fun RulebookEngine.warningSeverityCounts(rows: List<JsonObject>): WarningSeverityCounts? {
    val answer = call("warningSeverityCounts", args(JsonArray(rows))).valueOrNull() as? JsonObject ?: return null
    return WarningSeverityCounts(
        high = answer["high"].count() ?: return null,
        medium = answer["medium"].count() ?: return null,
        low = answer["low"].count() ?: return null,
        total = answer["total"].count() ?: return null,
    )
}

/**
 * `WARNINGS_PRIORITY_LEGEND_TEXT`: the line under the hero's High / Medium / Low figures ("High: operative booking
 * clashes, unbooked labour, … · Medium: … · Low: materials and qualifications"). iOS: `WarningsHeroCard`'s caption.
 */
suspend fun RulebookEngine.warningsPriorityLegendText(): String? =
    constant("WARNINGS_PRIORITY_LEGEND_TEXT").valueOrNull().asText()

/** `WARNINGS_EMPTY_TITLE` ("No active warnings"). iOS: `WarningsDetailView.emptyState`. */
suspend fun RulebookEngine.warningsEmptyTitle(): String? =
    constant("WARNINGS_EMPTY_TITLE").valueOrNull().asText()

/** `WARNINGS_EMPTY_PRIORITY_TEXT`: the line under "No active warnings". iOS: `WarningsDetailView.emptyState`. */
suspend fun RulebookEngine.warningsEmptyPriorityText(): String? =
    constant("WARNINGS_EMPTY_PRIORITY_TEXT").valueOrNull().asText()
