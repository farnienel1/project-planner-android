package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** A button under "Hours each" of a variation's labour line: what it says and the hours it sets. */
data class VariationHourShortcut(val label: String, val hours: Double)

/**
 * RULEBOOK 1.181.0 §22 (P592) `variationHourShortcuts({ policy, dayKey })`: "Half day", "Full day" and "Day + 2" from the
 * paid day of [policy], the working hours in effect on [dayKey] (today in the organisation's zone). Empty when no paid day
 * is known, [policy] null included: the hours are typed. Null when the script did not answer. iOS works them out in Swift
 * (`VariationEditorSheet.hourPresets`).
 */
suspend fun RulebookEngine.variationHourShortcuts(policy: JsonObject?, dayKey: String): List<VariationHourShortcut>? {
    val input = JsonObject(mapOf("policy" to (policy ?: JsonNull), "dayKey" to JsonPrimitive(dayKey)))
    val rows = call("variationHourShortcuts", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return rows.map { row ->
        val fields = row as? JsonObject ?: return null
        VariationHourShortcut(
            label = (fields["label"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank) ?: return null,
            hours = (fields["hours"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null,
        )
    }
}
