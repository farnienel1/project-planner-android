package us.projectplanner.android.ui.schedule

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.JobScheduleState
import us.projectplanner.android.data.jobIsBookable
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canWriteBooking

/**
 * Which NEW bookings this person may make from a job's Scheduling page, each the rulebook's answer (null: none, which
 * allows nobody, admins included: RULEBOOK §37, 1.125.0 P198). What is booked already is not gated here ([GridEditRouting]).
 *
 * @property people "Book people", a leave day's tile and Quick Add for operatives: `canWriteBooking` for a labour booking, on
 *   a job that may be booked at all (`bookableJobs`, RULEBOOK §21: not an inactive one).
 * @property managers the same for a manager schedule booking (Quick Add).
 * @property sub "Book a sub": `canWriteBooking` alone, as on web, whose subcontractor form does not ask `bookableJobs`.
 * @property notBookable this person may write bookings here, but the job may not be booked: the page says so.
 */
internal data class NewBookings(val people: Boolean?, val managers: Boolean?, val sub: Boolean?, val notBookable: Boolean) {
    /** By collection, for Quick Add's tiles ([QuickAddTiles.people]). */
    val quickAdd: Map<String, Boolean>
        get() = mapOf(BookingCollection.LABOUR to GridEditRouting.mayBookPeople(people), BookingCollection.MANAGER_SCHEDULE to GridEditRouting.mayBookPeople(managers))

    companion object {
        suspend fun of(engine: RulebookEngine, state: JobScheduleState.Ready, jobId: String, smallWorks: Boolean): NewBookings {
            val viewer = state.viewer ?: return NewBookings(null, null, null, notBookable = false)
            suspend fun mayWrite(collection: String, place: Map<String, JsonPrimitive>): Boolean? =
                engine.canWriteBooking(viewer, JsonObject(mapOf("collection" to JsonPrimitive(collection)) + place), state.job, state.managers)
            val project = mapOf("projectId" to JsonPrimitive(jobId))
            val people = mayWrite(BookingCollection.LABOUR, project)
            // A manager booking names its job by `locationType` and `locationId` (`bookingJobId`).
            val managers = mayWrite(
                BookingCollection.MANAGER_SCHEDULE,
                mapOf("locationType" to JsonPrimitive(if (smallWorks) "small_work" else "project"), "locationId" to JsonPrimitive(jobId)),
            )
            val sub = mayWrite(BookingCollection.SUBCONTRACTOR, project)
            if (people != true && managers != true) return NewBookings(people, managers, sub, notBookable = false)
            val bookable = engine.jobIsBookable(state.job, viewer, state.managers, state.operatives)
            fun gated(mayWrite: Boolean?) = if (mayWrite == true) bookable else mayWrite
            return NewBookings(gated(people), gated(managers), sub, notBookable = bookable == false)
        }
    }
}
