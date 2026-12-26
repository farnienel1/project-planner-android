package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Moving a booking to another job (web's Daily Overview booking sheet): the job's collection a booking stores
 * (`bookingJobCollectionFields`, RULEBOOK §16, §17) and the person's bookings the moved one would overlap
 * (`bookingRequestClashIds`, §5). Web lib/canonical/bookings.ts and scheduleSources.ts. The iPhone has no job picker in Edit
 * booking; its `CanonicalBusinessEngine` asks the same two functions where it makes a booking.
 */

/**
 * `bookingJobCollectionFields({ collection, jobCollection, locationType })`: what a booking in [collection] stores for the
 * collection its job is in, `{ jobCollection }`, or `{}` when it stores none. [locationType] is a manager schedule
 * booking's kind of place. Null when the engine had no answer.
 */
suspend fun RulebookEngine.bookingJobCollectionFields(collection: String, jobCollection: String, locationType: String?): JsonObject? =
    call(
        "bookingJobCollectionFields",
        JsonArray(listOf(JsonObject(mapOf(
            "collection" to JsonPrimitive(collection),
            "jobCollection" to JsonPrimitive(jobCollection),
            "locationType" to (locationType?.let(::JsonPrimitive) ?: JsonNull),
        )))),
    ).valueOrNull() as? JsonObject

/**
 * `bookingRequestClashIds({ request, existing, day })`: the ids of the person's [existing] bookings (`{ id, dayKey, timeSlot,
 * workStartTime, workEndTime, status }`) that a booking for [request] (`{ dayKey, timeSlot, workStartTime, workEndTime }`)
 * would overlap, in their order. [day] is the working hours (`payrollPolicyState`, or the day's policy). Null when the engine
 * had no answer.
 */
suspend fun RulebookEngine.bookingRequestClashIds(request: JsonObject, existing: List<JsonObject>, day: JsonElement): List<String>? {
    val answer = call(
        "bookingRequestClashIds",
        JsonArray(listOf(JsonObject(mapOf("request" to request, "existing" to JsonArray(existing), "day" to day)))),
    ).valueOrNull() as? JsonArray ?: return null
    return answer.map { id -> (id as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
}
