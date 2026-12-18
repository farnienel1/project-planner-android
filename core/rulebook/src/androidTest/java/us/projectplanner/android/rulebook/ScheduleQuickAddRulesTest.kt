package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Quick Add wrappers (ScheduleQuickAddRules.kt, 1.127.0 P201–P203 and 1.126.0 P206) answer from the real packed
 * rulebook. Expected values were taken with node from the packed 1.128.0 script for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class ScheduleQuickAddRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private val users = """[{"id":"U1","email":"a@x.test","firstName":"Ann","lastName":"Ay","permissionLevel":"operative","status":"active"},""" +
        """{"id":"U2","email":"m@x.test","firstName":"Max","lastName":"Mo","permissionLevel":"manager","status":"active"}]"""
    private val operatives = """[{"id":"OP1","email":"a@x.test","name":"Ann Ay","isActive":true}]"""

    private fun target(ids: String) =
        obj("""{"personIds":$ids,"operatives":$operatives,"users":$users,"organizationId":"o1","jobCollection":"projects"}""")

    @Test fun anOperativeIsBookedInLabourWithNotes() = runTest {
        val expected = ScheduleQuickAddTarget("bookings", "OP1", null, showNotes = true, accountId = "U1")
        assertEquals(expected, engine.scheduleQuickAddTarget(target("""["U1"]"""))?.value)
        assertEquals(expected, engine.scheduleQuickAddTarget(target("""["OP1"]"""))?.value)
        // Nobody the rulebook books: an answer with no target, not "no answer".
        val nobody = engine.scheduleQuickAddTarget(target("""["nope"]"""))
        assertEquals(Answered<ScheduleQuickAddTarget>(null), nobody)
        assertEquals(listOf(expected, null), engine.scheduleQuickAddTargets(listOf(target("""["U1"]"""), target("""["nope"]"""))))
    }

    @Test fun aManagerIsBookedOnTheJobWithoutNotes() = runTest {
        val input = obj("""{"personIds":["U2"],"people":[{"id":"U2","userId":"U2","kind":"manager","name":"Max Mo","bookingIds":["U2"]}],"jobCollection":"smallWorks"}""")
        assertEquals(
            ScheduleQuickAddTarget("managerSiteBookings", "U2", "small_work", showNotes = false, accountId = "U2"),
            engine.scheduleQuickAddTarget(input)?.value,
        )
    }

    @Test fun personDayHoursAddsTheNewBookingToTheDay() = runTest {
        val input = obj(
            """{"personIds":["OP1","U1"],"dayKey":"2026-12-16","bookings":[{"id":"b1","dayKey":"2026-12-16","personId":"OP1","timeSlot":"AM"}],""" +
                """"policy":null,"timeZone":"Europe/London","newBooking":{"dayKey":"2026-12-16","timeSlot":"FULL DAY","workStartTime":"07:30","workEndTime":"16:00"}}""",
        )
        val hours = engine.personDayHours(input)!!
        assertEquals(listOf("4h", "8h", "12h"), hours.lines.map { it.value })
        assertEquals(listOf("Existing booked", "New booking", "Total booked"), hours.lines.map { it.label })
        assertEquals(12.0, hours.totalHours, 0.0)
        assertNull(hours.shortfall)
    }

    @Test fun anEmptyDayIsShort() = runTest {
        val policy = """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,""" +
            """"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5}"""
        val input = obj("""{"personIds":["OP1"],"dayKey":"2026-12-16","bookings":[],"policy":$policy,"timeZone":"Europe/London"}""")
        val hours = engine.personDayHours(input)!!
        assertEquals(listOf("0h", "0h", "0h"), hours.lines.map { it.value })
        val shortfall = hours.shortfall!!
        assertEquals("Short of a full Wednesday (07:30–16:00)", (shortfall["label"] as JsonPrimitive).content)
        assertEquals("8h", (shortfall["value"] as JsonPrimitive).content)
    }

    @Test fun theEmptyDayLabel() = runTest {
        assertEquals(
            listOf("Pat Lee, Wednesday 16 December, not booked. Quick add a booking.", "Max Mo, Wednesday 16 December, not booked"),
            engine.scheduleEmptyDayLabels(listOf(
                obj("""{"personName":"Pat Lee","dayKey":"2026-12-16","canQuickAdd":true}"""),
                obj("""{"personName":"Max Mo","dayKey":"2026-12-16","canQuickAdd":false}"""),
            )),
        )
    }

    @Test fun customTimesAreChecked() = runTest {
        assertEquals("Choose an end time after the start time.", engine.customHoursTimesError("09:00", "08:00")?.value)
        assertEquals("Choose a start and an end time.", engine.customHoursTimesError(null, null)?.value)
        assertEquals(Answered<String>(null), engine.customHoursTimesError("08:00", "16:00"))
    }
}
