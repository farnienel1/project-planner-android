package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * Daily Overview's words that are not in `dailyOverviewDay`'s answer.
 *
 * - [halfDayUnbookedTitle]: `LEAVE_COVER_WARNING_TITLE` ("Half-day unbooked"), the card's title. iOS:
 *   `CanonicalBusinessEngine.leaveCoverWarningTitle`.
 * - [legend]: `JOB_SCHEDULE_LEGEND`, the Type chip's words. iOS: `DailyOverviewTypeChip.label(forTone:)`.
 * - [initials]: `nameInitials(name)` for each name asked. iOS: `PlannerUIInitials.from` (Swift).
 */
data class OverviewDayWords(
    val halfDayUnbookedTitle: String,
    val legend: List<String>,
    val initials: Map<String, String>,
)

/** [OverviewDayWords] for [names], in one engine trip. Null when any answer is missing. */
suspend fun RulebookEngine.overviewDayWords(names: Collection<String>): OverviewDayWords? {
    val asked = names.distinct()
    val none = JsonArray(emptyList())
    val answers = batch(
        listOf(RuleCall("LEAVE_COVER_WARNING_TITLE", none, constant = true), RuleCall("JOB_SCHEDULE_LEGEND", none, constant = true)) +
            asked.map { RuleCall("nameInitials", JsonArray(listOf(JsonPrimitive(it)))) },
    )
    if (answers.size != asked.size + 2) return null
    val title = answers[0].valueOrNull().str() ?: return null
    val legend = (answers[1].valueOrNull() as? JsonArray)?.map { it.str() ?: return null } ?: return null
    val initials = asked.withIndex().associate { (n, name) -> name to (answers[n + 2].valueOrNull().str() ?: return null) }
    return OverviewDayWords(title, legend, initials)
}
