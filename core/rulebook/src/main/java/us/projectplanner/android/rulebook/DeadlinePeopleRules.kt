package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One person a job's deadline can be given to, as `deadlinePeopleForJob` answers them. */
data class DeadlinePersonRow(
    /** The `users` id. */
    val id: String,
    val name: String,
    /** The line under the name: "On this job", "On this job · Electrician"; for the others the trade, else "Operative" or "Staff". */
    val subtitle: String,
    /** Booked on the job, or on one of its tasks. */
    val isLive: Boolean,
)

/**
 * `deadlinePeopleForJob({ jobId, users, claimedEmails, operatives, managers, bookings, managerSiteBookings, tasks })` (1.181.0,
 * P631, P632; RULEBOOK §23): every active person, those who have not joined yet and people with no app login included, never a
 * deleted profile; those on the job first, each part by name. [claimedEmails] null: that read failed (as `listedRosterUsers`).
 * Every row is a reader's own (`parseUserDocument`, `parseOperatives`, `parseManagers`, `parseBookings`,
 * `parseManagerSiteBookings`, `parseTaskDocument`). iOS: `WorkAccess.peopleForJob` (its own Swift until it calls this). Null
 * without an answer.
 */
suspend fun RulebookEngine.deadlinePeopleForJob(
    jobId: String, users: List<JsonObject>, claimedEmails: List<String>?, operatives: List<JsonObject>, managers: List<JsonObject>,
    bookings: List<JsonObject>, managerSiteBookings: List<JsonObject>, tasks: List<JsonObject>,
): List<DeadlinePersonRow>? {
    val input = JsonObject(mapOf(
        "jobId" to JsonPrimitive(jobId),
        "users" to JsonArray(users),
        "claimedEmails" to (claimedEmails?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull),
        "operatives" to JsonArray(operatives),
        "managers" to JsonArray(managers),
        "bookings" to JsonArray(bookings),
        "managerSiteBookings" to JsonArray(managerSiteBookings),
        "tasks" to JsonArray(tasks),
    ))
    val answer = call("deadlinePeopleForJob", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return answer.map { row ->
        val person = row as? JsonObject ?: return null
        DeadlinePersonRow(
            id = person.text("id") ?: return null,
            name = person.text("name") ?: return null,
            subtitle = person.text("subtitle") ?: return null,
            isLive = (person["isLive"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
        )
    }
}
