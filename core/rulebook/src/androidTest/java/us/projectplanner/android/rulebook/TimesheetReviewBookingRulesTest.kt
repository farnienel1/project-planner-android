package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ✕ on a labour line under review (TimesheetReviewBookingRules.kt), answered by the real packed rulebook. The contract has no
 * entry for these functions: the cases are web's own tests of them (`canonical.test.ts` 1.72.0, 1.74.0, 1.90.0, 1.96.0) and
 * RULEBOOK §8.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetReviewBookingRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val organization = json(
        """{"countryCode":"GB","payrollTimePolicy":{"standardDayStart":"07:00","standardDayEnd":"16:00","unpaidBreakMinutes":30,"breakWindowStart":"12:00",
            "breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"weekendMultiplier":2}}""",
    )
    private val b1 = ReviewedBooking("bookings", "B1")

    /** 23 Nov 2026, 00:00 in London, as a stored booking reads. */
    private fun stored(start: String, end: String) =
        json("""{"operativeId":"u1","projectId":"p1","date":{"seconds":1795392000,"nanoseconds":5000000},"timeSlot":"CUSTOM_HOURS","workStartTime":"$start","workEndTime":"$end","otMultiplierOverride":2,"status":"Confirmed"}""")

    private suspend fun strike(start: String, end: String) = engine.timesheetReviewOvertimeStrike(b1, stored(start, end), "2026-11-23", organization, zone, "Mon 23 Nov · J-1042")

    @Test fun aLineNamesItsStoredBooking() = runTest {
        assertEquals(Answered(b1), engine.timesheetLineBooking(json("""{"id":"op-B1-normal","bookingId":"op-B1","bookingCollection":"bookings"}""")))
        assertEquals(Answered(ReviewedBooking("managerSiteBookings", "M1")), engine.timesheetLineBooking(json("""{"id":"mgr-M1-ot","bookingId":"M1","bookingCollection":"managerSiteBookings"}""")))
        assertEquals(Answered(null), engine.timesheetLineBooking(json("""{"id":"leave"}""")))
    }

    @Test fun removingOvertimeKeepsTheStandardHours() = runTest {
        val trim = strike("07:00", "19:00") as OvertimeStrike.Trim
        assertEquals(JsonPrimitive("16:00"), trim.set["workEndTime"])
        assertTrue("times and slot only", (trim.set.keys + trim.remove).all { it in setOf("timeSlot", "workStartTime", "workEndTime") })
        assertEquals(listOf("Remove the overtime from this booking?", "Mon 23 Nov · J-1042 · New times 07:00–16:00"), listOf(trim.warning.title, trim.warning.summary))
        assertTrue(trim.warning.message.isNotBlank() && trim.warning.confirmLabel.isNotBlank() && trim.warning.cancelLabel.isNotBlank())
        assertEquals("nothing inside the working day", OvertimeStrike.Delete, strike("17:00", "20:00"))
        assertTrue(engine.timesheetReviewOvertimeStrike(b1.copy(collection = "subcontractorBookings"), stored("07:00", "19:00"), "2026-11-23", organization, zone, "") is OvertimeStrike.Refused)
    }

    @Test fun theDeleteWarningSaysWhatElseGoesAndWhoCanBookItAgain() = runTest {
        val plain = engine.timesheetReviewDeleteBookingWarning("Mon 23 Nov · J-1042", overtimeLine = false, viewerCanRebook = true)!!
        assertEquals(listOf("Remove this booking?", "Mon 23 Nov · J-1042", "Remove booking", "Go back"), listOf(plain.title, plain.summary, plain.confirmLabel, plain.cancelLabel))
        assertEquals(1, plain.notes.size)
        assertEquals("not known: no note on a guess", plain, engine.timesheetReviewDeleteBookingWarning("Mon 23 Nov · J-1042", overtimeLine = false, viewerCanRebook = null))
        val all = engine.timesheetReviewDeleteBookingWarning("", overtimeLine = true, viewerCanRebook = false)!!
        assertEquals(listOf(engine.textConstant("TIMESHEET_REVIEW_DELETE_OVERTIME_NOTE"), plain.notes.single(), engine.textConstant("TIMESHEET_REVIEW_DELETE_NOT_JOB_MANAGER_NOTE")), all.notes)
    }

    @Test fun theDeleteLeavesATombstone() = runTest {
        assertEquals(json("""{"bookingId":"B1","collection":"bookings","deletedBy":"m1","deletedFrom":"android"}"""), engine.timesheetReviewBookingTombstone(b1, "m1")!!.value)
        assertNull("never a subcontractor booking", engine.timesheetReviewBookingTombstone(ReviewedBooking("subcontractorBookings", "B1"), "m1")!!.value)
    }

    @Test fun aChangeIsRecordedOnTheSheetThePersonSigned() = runTest {
        val sheet = json("""{"userId":"u1","operativeSignedAt":{"seconds":1796115600,"nanoseconds":0}}""")
        val booking = stored("07:00", "19:00")
        val deleted = engine.reviewerBookingEditRecord(sheet, b1, booking, null, emptyList(), "m1", zone)!!.value!!
        assertEquals("bookings__b1", deleted.key)
        assertEquals(listOf(JsonPrimitive(true), JsonPrimitive("m1"), JsonPrimitive(1796115600000L)), listOf("deleted", "editedBy", "forSignedAtMs").map(deleted.value::get))
        val before = deleted.value.getValue("before").jsonObject
        assertEquals("the whole booking is kept, its day as stored", listOf(booking["date"], booking["projectId"], booking["workEndTime"]), listOf("date", "projectId", "workEndTime").map(before::get))

        val trimmed = engine.reviewerBookingEditRecord(sheet, b1, booking, json("""{"workEndTime":"16:00"}"""), emptyList(), "m1", zone)!!.value!!
        assertEquals(JsonPrimitive(false), trimmed.value["deleted"])
        assertFalse("only the edit fields", "projectId" in trimmed.value.getValue("before").jsonObject)
        // The sheet then stays with the reviewer: the booking is as they left it.
        val after = JsonObject(sheet + (REVIEWER_BOOKING_EDITS to JsonObject(mapOf(trimmed.key to trimmed.value))))
        assertEquals(true, engine.timesheetSheetChangedByReviewer(after))
        // A second change in the same review keeps the first one's values.
        val again = engine.reviewerBookingEditRecord(after, b1, JsonObject(booking + ("workEndTime" to JsonPrimitive("16:00"))), null, emptyList(), "m1", zone)!!.value!!
        assertEquals(JsonPrimitive("19:00"), again.value.getValue("before").jsonObject["workEndTime"])
        assertEquals("the same field the script names", REVIEWER_BOOKING_EDITS, engine.textConstant("TIMESHEET_REVIEWER_BOOKING_EDITS_FIELD"))
        assertNull("nobody signed: nothing to record on", engine.reviewerBookingEditRecord(json("""{"userId":"u1"}"""), b1, booking, null, emptyList(), "m1", zone)!!.value)
    }
}
