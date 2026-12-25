package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// What a double booking's drawing of the day needs (rulebook 1.149.0, P64; web lib/canonical/clashTimeline.ts; iOS
// `WarningTimelineMath`, Swift). "Bars, ticks and colours stay in each app" (clashTimeline.ts); the times are the rulebook's.

/** One booking on the drawing: its minutes from the start of the clash's day, and "All day" (`clashEntryIsAllDay`). */
data class ClashLane(val startMinutes: Int, val endMinutes: Int, val allDay: Boolean)

/** A stretch where two or more of the bookings run at once (`clashOverlapAnalysis(...).regions`). */
data class ClashRegion(val startMinutes: Int, val endMinutes: Int)

data class ClashTimeline(val lanes: List<ClashLane>, val regions: List<ClashRegion>)

private fun JsonObject.minutes(name: String): Int? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

/**
 * Each clash's [ClashTimeline], from its card's own `entries` (`operativeClashCards` / `managerClashCards`), in trips.
 * Null when any answer is missing: no drawing, the card's words stay.
 */
suspend fun RulebookEngine.clashTimelines(clashes: List<List<JsonObject>>): List<ClashTimeline>? {
    if (clashes.isEmpty()) return emptyList()
    val calls = clashes.flatMap { entries ->
        listOf(RuleCall("clashOverlapAnalysis", JsonArray(listOf(JsonArray(entries))))) +
            entries.map { RuleCall("clashEntryIsAllDay", JsonArray(listOf(it))) }
    }
    val answers = batchInTrips(calls).iterator()
    return clashes.map { entries ->
        val analysis = answers.next().valueOrNull() as? JsonObject ?: return null
        val regions = (analysis["regions"] as? JsonArray)?.map { region ->
            region as? JsonObject ?: return null
            ClashRegion(region.minutes("startMinutes") ?: return null, region.minutes("endMinutes") ?: return null)
        } ?: return null
        val lanes = entries.map { entry ->
            val allDay = (answers.next().valueOrNull() as? JsonPrimitive)?.booleanOrNull ?: return null
            ClashLane(entry.minutes("startMinutes") ?: return null, entry.minutes("endMinutes") ?: return null, allDay)
        }
        ClashTimeline(lanes, regions)
    }
}

/** `formatClockMinutes` of every whole hour of the day, "00:00" to "24:00", in one trip. Null when any is missing. */
suspend fun RulebookEngine.wholeHourLabels(): Map<Int, String>? {
    val hours = (0..24).map { it * 60 }
    return hours.zip(batchInTrips(hours.map { RuleCall("formatClockMinutes", JsonArray(listOf(JsonPrimitive(it)))) }))
        .associate { (minutes, answer) -> minutes to (answer.valueOrNull().words() ?: return null) }
}

/** `WARNING_CARD_ACTION_LABELS`: the words on a Warnings card's buttons. iOS: the same words in Swift. */
data class WarningActionLabels(
    val annualLeave: String, val openOperative: String, val showTimeline: String, val hideTimeline: String,
    val approveClash: String, val openDailyOverview: String,
)

suspend fun RulebookEngine.warningCardActionLabels(): WarningActionLabels? {
    val labels = constant("WARNING_CARD_ACTION_LABELS").valueOrNull() as? JsonObject ?: return null
    return WarningActionLabels(
        annualLeave = labels["annualLeave"].words() ?: return null,
        openOperative = labels["openOperative"].words() ?: return null,
        showTimeline = labels["showTimeline"].words() ?: return null,
        hideTimeline = labels["hideTimeline"].words() ?: return null,
        approveClash = labels["approveClash"].words() ?: return null,
        openDailyOverview = labels["openDailyOverview"].words() ?: return null,
    )
}

private fun JsonElement?.words(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
