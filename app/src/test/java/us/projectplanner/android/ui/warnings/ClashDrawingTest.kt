package us.projectplanner.android.ui.warnings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.rulebook.ClashLane

/** The clash drawing's stretch of day and hour marks, as iOS `WarningTimelineMath.fitWindow` / `axisTicks`, and the headers' colours. */
class ClashDrawingTest {
    private fun lane(start: Int, end: Int, allDay: Boolean = false) = ClashLane(start, end, allDay)

    @Test fun anHourEitherSideOfTheBookings() {
        // 07:30–12:00 and 10:00–16:00: 06:00 to 17:00. Eleven hours take a mark every two (iOS `axisTicks`: `Int(11 / 2) + 1` is six).
        assertEquals(ClashWindow(360, 1020, listOf(360, 480, 600, 720, 840, 960)), ClashWindow.of(listOf(lane(450, 720), lane(600, 960))))
    }

    @Test fun aShortClashStillShowsEightHours() {
        // 13:00–14:00 alone is 12:00–15:00, widened to the left as the iPhone does.
        assertEquals(ClashWindow(420, 900, listOf(480, 600, 720, 840)), ClashWindow.of(listOf(lane(780, 840), lane(780, 840))))
        // An early one cannot go before midnight, so it widens to the right.
        assertEquals(0 to 480, ClashWindow.of(listOf(lane(0, 60))).let { it.start to it.end })
    }

    @Test fun onlyAllDayBookingsShowTheWorkingDay() {
        assertEquals(ClashWindow(360, 1200, listOf(360, 540, 720, 900, 1080)), ClashWindow.of(listOf(lane(0, 1440, allDay = true), lane(450, 960, allDay = true))))
    }

    /** An all-day booking runs the whole width; a night booking past midnight stays inside the drawing. */
    @Test fun everythingStaysInsideTheDrawing() {
        val window = ClashWindow.of(listOf(lane(0, 1440, allDay = true), lane(1320, 1800)))
        assertEquals(1440, window.end)
        assertEquals(0f, window.fraction(0))
        assertEquals(1f, window.fraction(1800))
        assertTrue(window.ticks.size <= 6 && window.ticks.all { it in window.start..window.end })
        // The whole day: a mark every six hours.
        assertEquals(listOf(0, 360, 720, 1080, 1440), ClashWindow.of(listOf(lane(30, 1430))).ticks)
    }

    /** White words on every header, and on the green and blue buttons, at 4.5:1 or better. */
    @Test fun whiteReadsOnEveryHeader() {
        fun contrast(ground: Color) = 1.05 / (ground.luminance() + 0.05)
        val kinds = listOf(null, NoticeRow.UNBOOKED, NoticeRow.LEAVE, NoticeRow.MATERIALS, NoticeRow.QUALIFICATION, NoticeRow.UNVERIFIED)
        for (kind in kinds) for (severity in listOf(SEVERITY_HIGH, SEVERITY_MEDIUM, SEVERITY_LOW, null)) for (colour in warningHeader(severity, kind)) {
            assertTrue("$kind $severity $colour is ${contrast(colour)}:1", contrast(colour) >= 4.5)
        }
        for (colour in WARNING_APPROVE_GREENS) assertTrue("$colour is ${contrast(colour)}:1", contrast(colour) >= 4.5)
    }
}
