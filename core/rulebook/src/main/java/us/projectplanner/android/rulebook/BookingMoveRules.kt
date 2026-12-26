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
 * `jobCollectionForJobId(jobId, { projects, smallWorks })`: which collection the job with this id is in, given the ids of the
 * [projects] and the [smallWorks]: `projects`, `smallWorks`, or nothing ([Maybe.value] null) for an id in neither, or in both,
 * which says nothing about which of the two a booking is on. iOS: `CanonicalBusinessEngine.jobCollectionForJobId`
 * (`BookingJobCollectionContext`). Null when the engine had no answer.
 */
suspend fun RulebookEngine.jobCollectionForJobId(jobId: String, projects: List<String>, smallWorks: List<String>): Maybe<String>? {
    val ids = JsonObject(mapOf("projects" to JsonArray(projects.map(::JsonPrimitive)), "smallWorks" to JsonArray(smallWorks.map(::JsonPrimitive))))
    val value = call("jobCollectionForJobId", JsonArray(listOf(JsonPrimitive(jobId), ids))).valueOrNull() ?: return null
    return if (value is JsonNull) Maybe(null) else Maybe((value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null)
}

/**
 * `bookingJobCollectionFields({ collection, jobCollection, locationType })`: what a booking in [collection] stores for the
 * collection its job is in, `{ jobCollection }`, or `{}` when it stores none. [jobCollection] is null when that is not known.
 * [locationType] is a manager schedule booking's kind of place. Null when the engine had no answer.
 */
suspend fun RulebookEngine.bookingJobCollectionFields(collection: String, jobCollection: String?, locationType: String?): JsonObject? =
    call(
        "bookingJobCollectionFields",
        JsonArray(listOf(JsonObject(mapOf(
            "collection" to JsonPrimitive(collection),
            "jobCollection" to (jobCollection?.let(::JsonPrimitive) ?: JsonNull),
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
