package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The words of the Health & Safety lists (RULEBOOK §39, 1.190.0; web `healthSafetyUploads.ts`, `toolboxTalkLibrary.ts`).

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `healthSafetyCategoryText(category)` for each, in order: "site_wide" reads "Site Wide". Null when any had no answer. */
suspend fun RulebookEngine.healthSafetyCategoryTexts(categories: List<String>): List<String>? =
    batchInTrips(categories.map { RuleCall("healthSafetyCategoryText", JsonArray(listOf(JsonPrimitive(it)))) }).map { it.valueOrNull().asText() ?: return null }

/** `HEALTH_SAFETY_ISSUABLE_TEXT`: the switch on another H&S document, and the label on one it is set for. */
suspend fun RulebookEngine.healthSafetyIssuableText(): String? = constant("HEALTH_SAFETY_ISSUABLE_TEXT").valueOrNull().asText()

/** What a talk's row in the library says besides its title and reference. [approved]: the colour of [statusText]. */
data class ToolboxTalkRowFacts(val purpose: String, val tradeText: String, val statusText: String, val approved: Boolean, val uploaded: Boolean)

/** One talk's row in the library: [talk] as the issue form picks it, and its [facts]. */
data class ToolboxTalkRow(val talk: ToolboxPickerTalk, val facts: ToolboxTalkRowFacts)

/** One row of [toolboxTalkPicker] as the rulebook writes it; null when it is not. (`toolboxTalkPickerRow` itself is not packed.) */
internal fun toolboxTalkRowOf(row: JsonObject): ToolboxTalkRow? = ToolboxTalkRow(
    ToolboxPickerTalk(
        id = row["id"].asText() ?: return null,
        reference = row["reference"].asText().orEmpty(),
        title = row["title"].asText() ?: return null,
        detailText = row["detailText"].asText().orEmpty(),
    ),
    ToolboxTalkRowFacts(
        purpose = row["purpose"].asText() ?: return null,
        tradeText = row["tradeText"].asText() ?: return null,
        statusText = row["statusText"].asText() ?: return null,
        approved = row["approved"].asBool() ?: return null,
        uploaded = row["uploaded"].asBool() ?: return null,
    ),
)
