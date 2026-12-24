package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/*
 * A job's Active users: everyone booked on it with their days and hours, and who may open the page (RULEBOOK §21,
 * 1.144.0, P32, and 1.160.0; web lib/canonical/jobActiveUsers.ts). iOS twins: none yet. The iPhone still works both out in Swift
 * (`ProjectActiveOperativesView`, `ProjectDetailView.canViewActiveOperatives`).
 */

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asInt(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }

/** One booking of a person on the job: its day, hours ("8", to the nearest half hour) and times or slot word, as the rulebook words them. */
data class JobActiveUserDay(val bookingId: String, val dayKey: String, val hoursText: String, val timeText: String)

/** One `jobActiveUsers` row: a person (or a firm) booked on the job. */
data class JobActiveUser(
    /** `op-…`, `staff-…` or `sub-…`: stable for a link to the person's own page. */
    val id: String,
    /** `operative`, `staff` or `subcontractor`. */
    val kind: String,
    val name: String,
    val subtitle: String,
    val initials: String,
    val bookingCount: Int,
    /** Different days booked: two bookings on one day are one day. */
    val days: Int,
    val hoursText: String,
    val firstDayKey: String,
    val lastDayKey: String,
    /** Newest first. */
    val dayRows: List<JobActiveUserDay>,
)

/** [people] by name, one row each (1.160.0); a booking whose person id names nobody in the company is in it too, under the week grid's words. */
data class JobActiveUsers(val people: List<JobActiveUser>)

private fun JsonElement.activeUser(): JobActiveUser? {
    val row = this as? JsonObject ?: return null
    return JobActiveUser(
        id = row["id"].asText() ?: return null,
        kind = row["kind"].asText() ?: return null,
        name = row["name"].asText() ?: return null,
        subtitle = row["subtitle"].asText() ?: return null,
        initials = row["initials"].asText() ?: return null,
        bookingCount = row["bookingCount"].asInt() ?: return null,
        days = row["days"].asInt() ?: return null,
        hoursText = row["hoursText"].asText() ?: return null,
        firstDayKey = row["firstDayKey"].asText() ?: return null,
        lastDayKey = row["lastDayKey"].asText() ?: return null,
        dayRows = (row["dayRows"] as? JsonArray ?: return null).map {
            val day = it as? JsonObject ?: return null
            JobActiveUserDay(
                bookingId = day["bookingId"].asText() ?: return null,
                dayKey = day["dayKey"].asText() ?: return null,
                hoursText = day["hoursText"].asText() ?: return null,
                timeText = day["timeText"].asText() ?: return null,
            )
        },
    )
}

private fun JsonElement?.activeUsers(): List<JobActiveUser>? = (this as? JsonArray)?.map { it.activeUser() ?: return null }

/**
 * `jobActiveUsers({ job, bookings, managerSiteBookings, subcontractorBookings, roster, policyState, timeZone })`: who is
 * booked on the job. The booking lists are the readers' rows, the whole download (the rule picks the job's own, leaves
 * cancelled ones and firms without an open booking out, and puts one person's ids together); [users] are
 * `parseUserDocument` rows with their same-email ids (`rosterPeople`); [policyState] the organisation's working-hours
 * state, read on each booking's own day; [formerPeople] the names kept of deleted people (`{ id, name }`, RULEBOOK §11
 * "Former people"), null when they are not read (Android reads them nowhere yet, known issue #572). Null: no answer.
 */
suspend fun RulebookEngine.jobActiveUsers(
    jobId: String,
    bookings: List<JsonObject>,
    managerSiteBookings: List<JsonObject>,
    subcontractorBookings: List<JsonObject>,
    users: List<JsonObject>,
    operatives: List<JsonObject>,
    managers: List<JsonObject>,
    subcontractors: List<JsonObject>,
    policyState: JsonElement,
    timeZone: String,
    formerPeople: List<JsonObject>? = null,
): JobActiveUsers? {
    val answer = call("jobActiveUsers", JsonArray(listOf(JsonObject(mapOf(
        "job" to JsonObject(mapOf("id" to JsonPrimitive(jobId))),
        "bookings" to JsonArray(bookings),
        "managerSiteBookings" to JsonArray(managerSiteBookings),
        "subcontractorBookings" to JsonArray(subcontractorBookings),
        "roster" to JsonObject(mapOf(
            "users" to JsonArray(users),
            "operatives" to JsonArray(operatives),
            "managers" to JsonArray(managers),
            "subcontractors" to JsonArray(subcontractors),
        ) + formerPeople?.let { mapOf("formerPeople" to JsonArray(it)) }.orEmpty()),
        "policyState" to policyState,
        "timeZone" to JsonPrimitive(timeZone),
    ))))).valueOrNull() as? JsonObject ?: return null
    return JobActiveUsers(answer["people"].activeUsers() ?: return null)
}

/**
 * `canViewJobActiveUsers(viewer, job, managers, roster)`: who may open a job's Active users: admins, and any manager who
 * manages the job by any id they go by (1.160.0). [viewer] is the signed-in person's users document with its `id` (null:
 * nobody yet), [managers] the `managers` rows (`id`, `email`), [users] the organisation's users rows (they carry the
 * person's other ids). Null: no answer. iOS decides it in Swift (`ProjectDetailView.canViewActiveOperatives`).
 */
suspend fun RulebookEngine.canViewJobActiveUsers(viewer: JsonObject?, job: JsonObject, managers: List<JsonObject>, users: List<JsonObject>): Boolean? =
    (call("canViewJobActiveUsers", JsonArray(listOf(viewer ?: JsonNull, job, JsonArray(managers), JsonArray(users)))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull
