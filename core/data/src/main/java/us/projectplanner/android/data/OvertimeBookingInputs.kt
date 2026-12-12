package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.text

/**
 * Bookings as the overtime rules read them (`OvertimeBookingInput`): the booking readers' fields (`parseBookingDocument`
 * for [labour], `parseManagerSiteBookingDocument` for [site]), the booking's organisation day (`dayKeyInOrganizationZone`
 * of its `dateMs`, in [timeZone], never the phone's zone) and the job's number and site name from [jobs] (by stored id,
 * any case). A mapping, not a rule. iOS: `OvertimeBookingInputs.labour` / `.managerSite` / `.withJobs`
 * (`Rulebook+PayeOvertime.swift`). Null when the engine had no answer.
 */
internal suspend fun overtimeBookingInputs(
    engine: RulebookEngine,
    labour: List<JsonObject>,
    site: List<JsonObject>,
    jobs: List<JsonObject>,
    timeZone: String,
): List<JsonObject>? {
    val all = labour.map { it to "bookings" } + site.map { it to "managerSiteBookings" }
    val dayKeys = engine.dayKeysInOrganizationZone(all.map { (row, _) -> DailyOverviewInput.iso(((row["dateMs"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toLong()) }, timeZone)
        ?: return null
    val jobsById = jobs.associateBy { it.text("id")?.lowercase() }
    fun field(row: JsonObject, name: String): JsonElement = row[name] ?: JsonNull
    return all.mapIndexed { i, (row, collection) ->
        val labourRow = collection == "bookings"
        val jobId = row.text(if (labourRow) "projectId" else "locationId")
        val job = jobId?.lowercase()?.let(jobsById::get)
        JsonObject(mapOf(
            "id" to field(row, "id"),
            "collection" to JsonPrimitive(collection),
            "personId" to field(row, if (labourRow) "operativeId" else "userId"),
            "dayKey" to JsonPrimitive(dayKeys[i]),
            "timeSlot" to field(row, "timeSlot"),
            "workStartTime" to field(row, "workStartTime"),
            "workEndTime" to field(row, "workEndTime"),
            "isBreakRemoved" to JsonPrimitive(row.flag("isBreakRemoved") == true),
            "otMultiplierOverride" to field(row, "otMultiplierOverride"),
            "status" to if (labourRow) field(row, "status") else JsonNull,
            "jobId" to (jobId?.let(::JsonPrimitive) ?: JsonNull),
            "jobNumber" to JsonPrimitive(job?.text("jobNumber").orEmpty()),
            "jobName" to JsonPrimitive(job?.text("siteName").orEmpty()),
        ))
    }
}

/** The `jobs` rows `payeOvertimeLines` names deleted lines from (`{ id, jobNumber, jobName }`, iOS `jobRows`). */
internal fun overtimeJobRows(jobs: List<JsonObject>): List<JsonObject> = jobs.map { j ->
    JsonObject(mapOf("id" to (j["id"] ?: JsonNull), "jobNumber" to (j["jobNumber"] ?: JsonNull), "jobName" to (j["siteName"] ?: JsonNull)))
}
