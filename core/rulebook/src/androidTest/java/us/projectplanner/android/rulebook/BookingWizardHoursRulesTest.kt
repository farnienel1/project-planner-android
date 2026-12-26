package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wizard's person line, time on site and the time wheels (BookingWizardRules.kt, rulebook 1.127.0, Android P210–P212)
 * answer from the real packed rulebook. The cases are web's own (`canonical.test.ts`, "1.127.0 P210 / P211 / P212"), plus
 * the inputs the JVM tests of Edit booking and the wizard can (`booking-editor-canned.json` `wheel` / `onSite`,
 * `ScheduleWizardHoursAnswers.kt`), so those canned answers are checked here against the engine.
 */
@RunWith(AndroidJUnit4::class)
class BookingWizardHoursRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** The organisation's default working hours (`parsePayrollPolicy(null)`): 07:30–16:00, 30 min unpaid break 12:00–12:30. */
    private val policy = obj(
        """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}""",
    )

    private fun day(dayKey: String, choice: String) = BookingPersonHoursDay(dayKey, obj(choice))

    private val customNoBreak = """{"timeSlot":"custom_hours","workStartTime":"08:00","workEndTime":"12:00","isBreakRemoved":true}"""

    @Test fun aPersonsLineIsTheRulebooks() = runTest {
        // A Saturday whose rules take no unpaid break off has no "no break" to mention (web's case).
        assertEquals("08:00–12:00", engine.bookingPersonHoursText(listOf(day("2026-12-19", customNoBreak)), policy, zone))
        assertEquals("08:00–12:00 · no break", engine.bookingPersonHoursText(listOf(day("2026-12-16", customNoBreak)), policy, zone))
        assertEquals("", engine.bookingPersonHoursText(emptyList(), policy, zone))
        // Custom hours still missing a time: no line.
        assertEquals(
            "",
            engine.bookingPersonHoursText(listOf(day("2026-12-16", """{"timeSlot":"CUSTOM_HOURS","workStartTime":"08:00"}""")), policy, zone),
        )
        // Full day: the day's working hours; AM / PM by name; a rate of its own.
        val fullDay = """{"timeSlot":"FULL DAY","isBreakRemoved":false}"""
        assertEquals("FULL DAY · 07:30–16:00", engine.bookingPersonHoursText(listOf(day("2026-12-14", fullDay), day("2026-12-15", fullDay)), policy, zone))
        assertEquals("AM", engine.bookingPersonHoursText(listOf(day("2026-12-14", """{"timeSlot":"AM","isBreakRemoved":false}""")), policy, zone))
        assertEquals(
            "07:00–16:00 · OT 2×",
            engine.bookingPersonHoursText(
                listOf(day("2026-12-14", """{"timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"16:00","isBreakRemoved":false,"otMultiplierOverride":2}""")),
                policy,
                zone,
            ),
        )
        // Days that read differently.
        assertEquals(
            "Varies by day · tap to edit",
            engine.bookingPersonHoursText(listOf(day("2026-12-14", fullDay), day("2026-12-15", customNoBreak)), policy, zone),
        )
    }

    @Test fun timeOnSiteIsTheRulebooks() = runTest {
        assertEquals(Answered(BookingOnSiteHours(9.25, "9.25h on site")), engine.bookingOnSiteHours("07:00", "16:15"))
        assertEquals(Answered<BookingOnSiteHours>(null), engine.bookingOnSiteHours("07:00", "07:00"))
        assertEquals(Answered<BookingOnSiteHours>(null), engine.bookingOnSiteHours("07:00", null))
        assertEquals(Answered<BookingOnSiteHours>(null), engine.bookingOnSiteHours("22:00", "06:00"))
        assertEquals(Answered(BookingOnSiteHours(8.0, "8h on site")), engine.bookingOnSiteHours("22:00", "06:00", allowOvernight = true))
        // The inputs the JVM tests can (Edit booking's `onSite`, the wizard's sheet).
        val canned = mapOf(
            ("09:15" to "17:15") to "8h on site",
            ("07:30" to "17:15") to "9.75h on site",
            ("07:30" to "12:00") to "4.5h on site",
            ("08:00" to "16:30") to "8.5h on site",
            ("07:30" to "16:30") to "9h on site",
            ("07:30" to "16:00") to "8.5h on site",
            ("07:30" to "17:00") to "9.5h on site",
            ("07:00" to "16:00") to "9h on site",
            ("06:00" to "16:00") to "10h on site",
        )
        for ((times, text) in canned) assertEquals(times.toString(), text, engine.bookingOnSiteHours(times.first, times.second)?.value?.text)
        assertNull(engine.bookingOnSiteHours("16:00", "07:00")?.value)
        assertNull(engine.bookingOnSiteHours("16:00", "16:00")?.value)
    }

    @Test fun everyTimePickerGoesInQuarterHours() = runTest { assertEquals(15, engine.bookingTimeStepMinutes()) }

    @Test fun theWheelsOpenOnTheNearestQuarterHour() = runTest {
        // Web's cases: the start wheel for each time, the finish 16:00.
        for ((time, opens) in listOf("07:07" to "07:00", "07:08" to "07:15", "00:00" to "00:00", "23:59" to "23:45", "24:00" to "23:45", "nonsense" to "08:00")) {
            assertEquals(time, opens, engine.bookingWheelTimes(time, "16:00")?.start)
        }
        assertEquals(BookingWheelTimes("07:15", "16:00", startMoved = true, endMoved = false, midnightFinish = false), engine.bookingWheelTimes("07:20", "16:00"))
        assertEquals(BookingWheelTimes("09:15", "17:15", startMoved = true, endMoved = true, midnightFinish = false), engine.bookingWheelTimes("09:10", "17:20"))
        // No time: BOOKING_WHEEL_FALLBACK, not moved (nothing stored to keep).
        assertEquals(BookingWheelTimes("08:00", "16:30", startMoved = false, endMoved = false, midnightFinish = false), engine.bookingWheelTimes(null, null))
        // On a quarter hour: as given (the JVM tests' other inputs).
        for ((start, end) in listOf("07:30" to "16:00", "07:30" to "12:00", "12:30" to "16:00", "08:00" to "16:30", "07:30" to "13:00", "07:00" to "16:00")) {
            assertEquals(BookingWheelTimes(start, end, startMoved = false, endMoved = false, midnightFinish = false), engine.bookingWheelTimes(start, end))
        }
    }

    /** 1.166.0 (owner, 24 Dec): 24:00 is offered only for a finish of exactly 24:00, and it can be saved (web `launchR4.test`). */
    @Test fun midnightIsOfferedOnlyForAFinishOfMidnight() = runTest {
        assertEquals(BookingWheelTimes("16:00", "23:45", startMoved = false, endMoved = true, midnightFinish = true), engine.bookingWheelTimes("16:00", "24:00"))
        for ((start, end) in listOf("16:00" to "23:45", "16:00" to "23:59", "24:00" to "16:00", "16:00" to "00:00", "07:30" to "16:00", null to null)) {
            assertEquals("$start $end", false, engine.bookingWheelTimes(start, end)?.midnightFinish)
        }
        val fields = engine.customHoursBookingFields("16:00", "24:00", false, null, null) as CustomHoursFields.Ok
        assertEquals("24:00", fields.workEndTime)
        assertEquals("8h on site", engine.bookingOnSiteHours("16:00", "24:00")?.value?.text)
    }
}
