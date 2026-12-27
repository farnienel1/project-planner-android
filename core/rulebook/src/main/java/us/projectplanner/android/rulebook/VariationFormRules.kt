package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/*
 * RULEBOOK 1.190.0 §22 (points 25 to 27): what the variation form opens with, writes and offers. Web asks the same
 * functions in `VariationFormDialog`; iOS works them out in Swift (`VariationEditorSheet`) until it takes them.
 */

/** `variationNewLabourHours(shortcuts)`: the hours a new labour line opens with, the "Full day" button's; 0 without one (an empty box). */
suspend fun RulebookEngine.variationNewLabourHours(shortcuts: List<VariationHourShortcut>): Double? {
    val rows = JsonArray(shortcuts.map { JsonObject(mapOf("label" to JsonPrimitive(it.label), "hours" to JsonPrimitive(it.hours))) })
    return (call("variationNewLabourHours", JsonArray(listOf(rows))).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
}

/** `variationHoursText(hours)`: hours on a variation, no unit ("8", "7.25"). */
suspend fun RulebookEngine.variationHoursText(hours: Double): String? = variationHoursTextEach(listOf(hours))?.single()

/** [variationHoursText] for many figures, in the order given, in trips ([batchInTrips]). Null when any answer is missing. */
suspend fun RulebookEngine.variationHoursTextEach(hours: List<Double>): List<String>? {
    if (hours.isEmpty()) return emptyList()
    val answers = batchInTrips(hours.map { RuleCall("variationHoursText", JsonArray(listOf(JsonPrimitive(it)))) })
    if (answers.size != hours.size) return null
    return answers.map { it.valueOrNull().textOrNull() ?: return null }
}

/** One catalogue material the form offers while its name is typed, with the variation unit it is picked in. */
data class VariationMaterialSuggestion(val name: String, val unit: String)

/**
 * `variationMaterialSuggestions({ typed, catalogue })`: the materials of [catalogue] (`parseMaterialCatalogueDocument`) that
 * match [typed], best first, each name once; empty when nothing is typed or nothing matches. Null: no answer.
 */
suspend fun RulebookEngine.variationMaterialSuggestions(typed: String, catalogue: List<JsonObject>): List<VariationMaterialSuggestion>? {
    val input = JsonObject(mapOf("typed" to JsonPrimitive(typed), "catalogue" to JsonArray(catalogue)))
    val rows = call("variationMaterialSuggestions", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return rows.map { row ->
        val fields = row as? JsonObject ?: return null
        VariationMaterialSuggestion(fields["name"].textOrNull() ?: return null, fields["unit"].textOrNull() ?: return null)
    }
}

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
