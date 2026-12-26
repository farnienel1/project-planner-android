package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookableJobs

/**
 * Whether a new booking may be made on this one [job] (`bookableJobs`, RULEBOOK §21: not inactive and writable; its dates
 * are never checked), for the job's own Scheduling page, Quick Add and Schedule booking. Asked as web's
 * `ProjectScheduleWeekOverview` and `ScheduleOperativeForm` ask it: the job alone, and no bookings. What is booked already
 * is not asked about: it still shows and can be changed. Null without an answer.
 */
suspend fun RulebookEngine.jobIsBookable(job: JsonObject, viewer: JsonObject, managers: List<JsonObject>, operatives: List<JsonObject>): Boolean? {
    val none = JsonArray(emptyList())
    val context = JsonObject(mapOf(
        "managers" to JsonArray(managers),
        "operatives" to JsonArray(operatives),
        "bookings" to none,
        "managerSiteBookings" to none,
        "tasks" to none,
        "deadlineJobIds" to none,
        "bookingCollection" to JsonPrimitive(BookingCollection.LABOUR),
    ))
    return bookableJobs(listOf(job), viewer, context)?.isNotEmpty()
}
