package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The question before a Replace that touches a signed timesheet, its two buttons, and what Cancel says. */
data class ReplaceSignedQuestion(val message: String, val confirmLabel: String, val cancelLabel: String, val nothingSavedMessage: String)

/**
 * `bookingReplaceSignedTimesheetQuestion({ dayKeys, sheets })` (1.190.0 §2, §8, point 4): asked before anything is written,
 * when one of [dayKeys] is inside a signed or exported timesheet of the booked person; [Answered.value] null when there is
 * nothing to ask. [sheets] as [bookingDeleteSignedTimesheetWarning] takes them. Web: `bookingReplaceWrite.ts`; iOS: not called yet.
 */
suspend fun RulebookEngine.bookingReplaceSignedTimesheetQuestion(dayKeys: List<String>, sheets: List<JsonObject>): Answered<ReplaceSignedQuestion>? {
    val input = JsonObject(mapOf("dayKeys" to JsonArray(dayKeys.map(::JsonPrimitive)), "sheets" to JsonArray(sheets)))
    return when (val answer = call("bookingReplaceSignedTimesheetQuestion", JsonArray(listOf(input))).valueOrNull()) {
        JsonNull -> Answered(null)
        is JsonObject -> Answered(ReplaceSignedQuestion(
            message = answer["message"].words() ?: return null,
            confirmLabel = answer["confirmLabel"].words() ?: return null,
            cancelLabel = answer["cancelLabel"].words() ?: return null,
            nothingSavedMessage = answer["nothingSavedMessage"].words() ?: return null,
        ))
        else -> null
    }
}

private fun JsonElement?.words(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
