package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The inputs of Warnings' unverified-account and material cut-off rows, field for field as iOS passes them
 * (`WarningsComputation.unverifiedRows`, `WarningsComputation.materialCutOffRows`) and web
 * (`computeUnverifiedOperativeWarnings`, `computeMissedMaterialOrderWarnings`). Shape only: every field is a rulebook
 * reader's answer passed as it is (`parseOperativeDocument`, `parseUserDocument`, `parseJobDocument`,
 * `parseMaterialLineDocument`, `parseMaterialSendRecordDocument`), the cut-off clock is `resolveMaterialCutOffClock`'s,
 * the scope is `warningScopeFor`'s. Which rows exist is decided by `unverifiedOperativeRows` and
 * `materialCutOffWarningRows`; nothing here filters, compares or counts. Moments are ISO-8601 UTC, days `YYYY-MM-DD`,
 * the zone is the organisation's (never the phone's).
 */
object WarningNoticeInputs {
    /** One labour booking as `materialCutOffWarningRows` reads it: the job's stored id, the raw status, the organisation day. */
    data class MaterialBooking(val jobId: String, val status: JsonElement, val dayKey: String)

    /**
     * `unverifiedOperativeRows`' input. [operatives] are `parseOperativeDocument` rows (`id`, `email`, `name`,
     * `isActive`); [users] are `parseUserDocument` rows (`email`, `isActive`, `passwordSet`, `createdAtMs`,
     * `permissions.operativeMode`, `ghost`). A missing creation time is `""`, as web passes it; the rule then lists nobody
     * for that account.
     */
    fun unverified(operatives: List<JsonObject>, users: List<JsonObject>, nowMs: Long, timeZone: String, scope: JsonElement?): JsonObject =
        JsonObject(mapOf(
            "referenceIso" to JsonPrimitive(DailyOverviewInput.iso(nowMs)),
            "timeZone" to JsonPrimitive(timeZone),
            "operatives" to JsonArray(operatives.map { row ->
                JsonObject(mapOf(
                    "id" to (row["id"] ?: JsonNull),
                    "email" to (row["email"] ?: JsonNull),
                    "name" to (row["name"] ?: JsonNull),
                    "isActive" to (row["isActive"] ?: JsonNull),
                ))
            }),
            "people" to JsonArray(users.map { user ->
                val created = (user["createdAtMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()
                JsonObject(mapOf(
                    "email" to (user["email"] ?: JsonNull),
                    "isActive" to (user["isActive"] ?: JsonNull),
                    "passwordSet" to (user["passwordSet"] ?: JsonNull),
                    "createdAtIso" to JsonPrimitive(created?.let { DailyOverviewInput.iso(it.toLong()) } ?: ""),
                    "isOperativeMode" to ((user["permissions"] as? JsonObject)?.get("operativeMode") ?: JsonNull),
                    "ghost" to (user["ghost"] ?: JsonNull),
                ))
            }),
            "scope" to (scope ?: JsonNull),
        ))

    /**
     * `materialCutOffWarningRows`' input, without `now` (added by [withNow] each time the clock moves). [cutOff] is
     * `resolveMaterialCutOffClock` over the organisation's `settings`; [jobs] are `parseJobDocument` rows (`id`,
     * `jobNumber`, `siteName`); [bookings] are the labour bookings of the jobs whose lines were read; [lines] are
     * `parseMaterialLineDocument` rows keyed by the job they were read for (iOS `JobKeys.storedJobId`); [records] are
     * `parseMaterialSendRecordDocument` rows (`requestType`, `lines[].materialId`).
     */
    fun materialCutOff(
        timeZone: String,
        cutOff: JsonElement?,
        jobs: List<JsonObject>,
        bookings: List<MaterialBooking>,
        lines: List<Pair<String, JsonObject>>,
        records: List<JsonObject>,
        scope: JsonElement?,
    ): JsonObject = JsonObject(mapOf(
        "timeZone" to JsonPrimitive(timeZone),
        "cutOff" to (cutOff ?: JsonNull),
        "projects" to JsonArray(jobs.map { job ->
            JsonObject(mapOf(
                "id" to (job["id"] ?: JsonNull),
                "jobNumber" to (job["jobNumber"] ?: JsonNull),
                "siteName" to (job["siteName"] ?: JsonNull),
            ))
        }),
        "bookings" to JsonArray(bookings.map { b ->
            JsonObject(mapOf("projectId" to JsonPrimitive(b.jobId), "status" to b.status, "dayKey" to JsonPrimitive(b.dayKey)))
        }),
        "materials" to JsonArray(lines.map { (jobId, line) ->
            JsonObject(mapOf(
                "id" to (line["id"] ?: JsonNull),
                "projectId" to JsonPrimitive(jobId),
                "status" to (line["status"] ?: JsonNull),
                "dayKey" to (line["dayKey"] ?: JsonNull),
            ))
        }),
        "sendRecords" to JsonArray(records.map { record ->
            JsonObject(mapOf(
                "requestType" to (record["requestType"] ?: JsonNull),
                "lines" to JsonArray(((record["lines"] as? JsonArray) ?: JsonArray(emptyList())).map { line ->
                    JsonObject(mapOf("materialId" to ((line as? JsonObject)?.get("materialId") ?: JsonNull)))
                }),
            ))
        }),
        "scope" to (scope ?: JsonNull),
    ))

    /** [input] with `now`, the instant the rule reads the cut-off clock and tomorrow from (ISO-8601 UTC). */
    fun withNow(input: JsonObject, nowMs: Long): JsonObject = JsonObject(input + ("now" to JsonPrimitive(DailyOverviewInput.iso(nowMs))))
}
