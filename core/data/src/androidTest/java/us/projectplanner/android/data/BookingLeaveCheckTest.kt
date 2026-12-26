package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseHolidays
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parseOperatives
import us.projectplanner.android.rulebook.parseUsers

/**
 * Edit booking's leave clash check (known issue #56) end to end on the real rulebook: stored documents through their
 * readers, the booked person through `resolveBookingPerson` / `bookingIdsForPerson`, then `bookingLeaveConflicts`,
 * `BOOKING_CONFLICTS_HEADING` and `timesheetChangeDayLabel`. Expected values checked with node against
 * canonical-business.js 1.122.2 (the same documents as the app's `booking-leave-canned.json`).
 */
@RunWith(AndroidJUnit4::class)
class BookingLeaveCheckTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val day = "2026-12-09"

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        else -> error("unsupported $v")
    }

    /** A 07:30–16:00 day with a 12:00–12:30 break: leave halves 07:30–11:45 / 11:45–16:00. */
    private val policy = obj(
        "standardDayStart" to "07:30", "standardDayEnd" to "16:00", "unpaidBreakMinutes" to 30, "standardPaidHours" to 8,
        "breakWindowStart" to "12:00", "breakWindowEnd" to "12:30", "weekdayOutsideStandardMultiplier" to 1.5,
    )

    private suspend fun people(): LeavePeople {
        val users = engine.parseUsers(listOf(
            StoredDocument("u-1", obj("firstName" to "Ollie", "surname" to "Op", "email" to "ollie@x.test", "organizationId" to "org1")),
            StoredDocument("u-2", obj("firstName" to "Mia", "surname" to "Manager", "email" to "mia@x.test", "organizationId" to "org1")),
        ), null, zone)!!
        val operatives = engine.parseOperatives(listOf(StoredDocument("op-1", obj("name" to "Ollie Op", "email" to "ollie@x.test"))), zone)!!
        val leave = engine.parseHolidays(listOf(
            // Ollie's leave is filed under his account; his booking under his Operatives row (same email).
            StoredDocument("L1", obj("userId" to "u-1", "startDate" to day, "endDate" to day, "timeSlot" to "AM", "status" to "approved")),
            StoredDocument("L2", obj("userId" to "u-2", "startDate" to day, "endDate" to day, "timeSlot" to "FULL DAY", "status" to "pending")),
            StoredDocument("L3", obj("userId" to "u-1", "startDate" to day, "endDate" to day, "timeSlot" to "PM", "status" to "rejected")),
        ), zone)!!
        return LeavePeople(leave, users, operatives)
    }

    private val labour = EditableBooking(
        BookingCollection.LABOUR, "b-1",
        obj("operativeId" to "op-1", "projectId" to "p1", "date" to day, "timeSlot" to "FULL DAY", "status" to "confirmed"),
    )
    private val manager = EditableBooking(
        BookingCollection.MANAGER_SCHEDULE, "m-1",
        obj("userId" to "u-2", "date" to day, "timeSlot" to "FULL_DAY", "locationType" to "office"),
    )

    private suspend fun check(booking: EditableBooking, name: String, start: String, end: String) =
        BookingLeaveCheck(engine).check(booking, name, day, "CUSTOM_HOURS", start, end, policy, people(), zone)

    @Test fun leaveUnderTheAccountClashesWithABookingUnderTheOperativesRow() = runTest {
        assertEquals(
            LeaveCheck.Ask(
                "Some selected days clash. Tick to confirm, or ✕ to drop that day.",
                listOf(LeaveClashRow("op-1|$day|annual_leave", "Ollie Op", "Wed 9 Dec", "Annual leave booked", "AM", pending = false)),
                "Already booked",
            ),
            check(labour, "Ollie Op", "08:00", "11:00"),
        )
    }

    /** 11:45 is the end of the AM leave; every booking below is Wednesday's unless it says otherwise. */
    private suspend fun booked() = BookedAlready(
        labour = engine.parseBookings(listOf(
            StoredDocument("b-1", labour.stored),
            StoredDocument("b-2", obj("operativeId" to "op-9", "projectId" to "p2", "date" to day, "timeSlot" to "FULL DAY", "status" to "confirmed")),
            StoredDocument("b-3", obj("operativeId" to "op-1", "projectId" to "p2", "date" to "2026-12-10", "timeSlot" to "FULL DAY", "status" to "confirmed")),
        ), zone)!!,
        schedule = engine.parseManagerSiteBookings(listOf(
            StoredDocument("m-9", obj(
                "userId" to "u-1", "date" to day, "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "11:00", "workEndTime" to "14:00",
                "locationType" to "project", "locationId" to "p2", "jobCollection" to "projects",
            )),
        ), zone)!!,
        jobs = engine.parseJobs(listOf(StoredDocument("p2", obj("jobNumber" to "J200", "siteName" to "Low Rd"))), "projects", zone)!!,
        twinSmallWorks = emptyList(),
        workingHours = policy,
    )

    /** A booking moved to another job: the person's other booking, filed under their account, is asked about over the leave. */
    @Test fun aMoveAsksAboutThePersonsOtherBookingsFirst() = runTest {
        suspend fun move(start: String, end: String) =
            BookingLeaveCheck(engine).check(labour, "Ollie Op", day, "CUSTOM_HOURS", start, end, policy, people(), zone, booked())
        val ask = move("08:00", "12:00") as LeaveCheck.Ask
        assertEquals(
            listOf(
                LeaveClashRow("op-1|$day|double_booking", "Ollie Op", "Wed 9 Dec", "Already booked · 11:00–14:00 · J200 Low Rd", "", pending = false, booked = true),
                LeaveClashRow("op-1|$day|annual_leave", "Ollie Op", "Wed 9 Dec", "Annual leave booked", "AM", pending = false),
            ),
            ask.rows,
        )
        // Touching is no clash, and neither is the booking itself, somebody else's, or the next day's.
        assertEquals(LeaveCheck.Clear, move("14:00", "16:00"))
    }

    @Test fun timesOutsideTheLeaveHalfAreClear() = runTest {
        // The rejected PM leave never counts.
        assertEquals(LeaveCheck.Clear, check(labour, "Ollie Op", "12:00", "15:00"))
    }

    @Test fun aManagersPendingLeaveIsAsked() = runTest {
        val ask = check(manager, "Mia Manager", "09:00", "12:00") as LeaveCheck.Ask
        assertEquals(
            listOf(LeaveClashRow("u-2|$day|annual_leave", "Mia Manager", "Wed 9 Dec", "Annual leave requested", "FULL DAY", pending = true)),
            ask.rows,
        )
    }

    @Test fun aFirmsBookingIsNotChecked() = runTest {
        val firm = EditableBooking(BookingCollection.SUBCONTRACTOR, "s-1", obj("subcontractorId" to "f1", "date" to day))
        assertEquals(LeaveCheck.Clear, check(firm, "Acme", "08:00", "11:00"))
    }
}
