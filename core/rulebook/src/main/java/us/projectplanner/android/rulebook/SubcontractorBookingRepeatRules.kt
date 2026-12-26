package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The same sub contractor booking is made once (RULEBOOK §37, 1.192.0; web lib/canonical/subcontractorBookingRepeat.ts).
 * iOS: none yet; its hand-off v1.192.0 names the same call for `ScheduleSubcontractorView.save`.
 *
 * A null return means the engine had no answer.
 */

/**
 * What one press writes (`SubcontractorBookingSavePlan`), by the ids the app made.
 *
 * @property create the days to write.
 * @property alreadySaved this press's own bookings that are stored: an earlier try was saved, and they are not written again.
 * @property skipSame days that repeat another booking exactly: left out.
 * @property message `SUBCONTRACTOR_BOOKING_REPEAT_MESSAGE` when every day is a repeat, else null.
 */
data class SubcontractorBookingSavePlan(
    val create: List<String>, val alreadySaved: List<String>, val skipSame: List<String>, val message: String?,
)

/**
 * `subcontractorBookingSavePlan({ requests, existing })`. [requests]: one per picked day (`id`, `subcontractorId`,
 * `projectId`, `dayKey`, `timeSlot`, the times of custom hours and the people). [existing]: the bookings of those days as
 * `parseSubcontractorBookingDocument` gives them, read from the server.
 */
suspend fun RulebookEngine.subcontractorBookingSavePlan(requests: List<JsonObject>, existing: List<JsonObject>): SubcontractorBookingSavePlan? {
    val input = JsonObject(mapOf("requests" to JsonArray(requests), "existing" to JsonArray(existing)))
    val plan = call("subcontractorBookingSavePlan", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    fun ids(field: String): List<String>? =
        (plan[field] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return null }
    val message = when (val said = plan["message"]) {
        JsonNull -> null
        else -> (said as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    }
    return SubcontractorBookingSavePlan(ids("create") ?: return null, ids("alreadySaved") ?: return null, ids("skipSame") ?: return null, message)
}

/** `SUBCONTRACTOR_BOOKING_UNKNOWN_MESSAGE`: the server has not said whether it was saved. Never worded as a failure. */
suspend fun RulebookEngine.subcontractorBookingUnknownMessage(): String? = textConstant("SUBCONTRACTOR_BOOKING_UNKNOWN_MESSAGE")?.ifBlank { null }
