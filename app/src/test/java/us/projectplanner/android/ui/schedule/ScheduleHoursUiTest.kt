package us.projectplanner.android.ui.schedule

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.PricedBooking
import us.projectplanner.android.rulebook.ScheduleDayBreak
import us.projectplanner.android.rulebook.DayTotalHours

/** Where the "Total hours" card draws the rulebook's hours: `payrollHoursResult`'s segments and the day's break. */
class ScheduleHoursUiTest {
    private val noon = ScheduleDayBreak("30", "12:00", "12:30", 720, 750)
    private val hours = DayTotalHours("11", "07:30", "16:00", "8", "incl. 2h OT × 1.5 = 3h", noon)

    private fun priced(segments: String, booking: String = "{}") = PricedBooking(
        booking = Json.parseToJsonElement(booking).jsonObject, dayKey = "2026-12-16",
        result = Json.parseToJsonElement("""{"segments":[$segments]}""").jsonObject,
        hoursLabel = "11h", overtime = null, start = "07:30", end = "18:00",
    )

    private val day = """{"kind":"standardWindow","clockStart":"07:30","clockEnd":"16:00"}"""
    private val evening = """{"kind":"outsideWindow","clockStart":"16:00","clockEnd":"18:00"}"""

    @Test fun standardHoursThenHoursAtAMultiplier() {
        val ui = ScheduleHoursUi.of(hours, listOf(priced("$day,$evening")), null)
        assertEquals(listOf(ScheduleHoursPiece(450, 960, false), ScheduleHoursPiece(960, 1080, true)), ui.pieces)
        assertEquals(noon, ui.unpaidBreak)
        assertEquals(ScheduleHoursPiece(720, 750, false), ui.breakPiece)
    }

    /** The rulebook tells hours past midnight as the next day's clock, and midnight itself as 23:59. */
    @Test fun aNightRunsToTheEndOfTheDay() {
        val ui = ScheduleHoursUi.of(hours, listOf(priced("""{"kind":"allHoursMultiplier","clockStart":"20:00","clockEnd":"01:00"}""")), null)
        assertEquals(listOf(ScheduleHoursPiece(1200, 1440, true)), ui.pieces)
    }

    @Test fun aSegmentWithNoClockIsNotDrawn() {
        assertEquals(emptyList<ScheduleHoursPiece>(), ScheduleHoursUi.of(hours, listOf(priced("""{"kind":"outsideWindow"}""")), null).pieces)
    }

    @Test fun theBreakShowsOnlyWhenABookingKeepsIt() {
        val without = priced(day, """{"isBreakRemoved":true}""")
        assertNull(ScheduleHoursUi.of(hours, listOf(without), null).unpaidBreak)
        assertNull(ScheduleHoursUi.of(hours, listOf(without), null).breakPiece)
        assertEquals(noon, ScheduleHoursUi.of(hours, listOf(without, priced(evening)), null).unpaidBreak)
        assertNull(ScheduleHoursUi.of(hours.copy(unpaidBreak = null), listOf(priced(day)), null).unpaidBreak)
    }

    /** iOS draws the stripe only over hours worked; the line under the bar stays. */
    @Test fun aBreakOutsideTheHoursWorkedHasNoStripe() {
        val ui = ScheduleHoursUi.of(hours, listOf(priced(evening)), null)
        assertNull(ui.breakPiece)
        assertEquals(noon, ui.unpaidBreak)
    }

    @Test fun aDayOffKeepsItsSlot() {
        val ui = ScheduleHoursUi.of(hours, emptyList(), "PM")
        assertEquals("PM", ui.leaveSlot)
        assertNull(ui.unpaidBreak)
    }
}
