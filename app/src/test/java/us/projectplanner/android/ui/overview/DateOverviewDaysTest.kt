package us.projectplanner.android.ui.overview

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.dates.CannedDays
import us.projectplanner.android.ui.dates.DayPickerBounds
import us.projectplanner.android.ui.dates.PickedDay

/**
 * Date Overview's state as [DailyOverviewViewModel] drives it (iOS `HistoricDailyOverviewView`): it opens on the
 * organisation's today with the rulebook's ends, a pick moves the day only through the rulebook and only inside the ends,
 * Done closes it, and no rulebook answer leaves it closed. Canned answers are the packed rulebook's (node).
 */
class DateOverviewDaysTest {
    private val day = 86_400_000L

    private fun millis(key: String) = PickedDay.utcMillis(key)!!

    @Test fun opensOnTheOrganisationsToday() = runTest {
        val days = DateOverviewDays(CannedDays())
        assertNull(days.bounds.value)
        assertNull(days.day.value)
        assertTrue(days.open("2026-12-12T11:30:00.000Z", "Pacific/Auckland"))
        assertEquals(DayPickerBounds("2026-12-13", "2025-12-13", "2027-12-13"), days.bounds.value)
        assertEquals("2026-12-13", days.day.value)
    }

    @Test fun openingAgainKeepsTheDayShown() = runTest {
        val engine = CannedDays()
        val days = DateOverviewDays(engine)
        days.open("2026-12-12T10:30:00.000Z", "Europe/London")
        assertTrue(days.pick(millis("2026-12-14")))
        val asked = engine.asked.size
        assertTrue(days.open("2026-12-12T10:30:00.000Z", "Europe/London"))
        assertEquals("2026-12-14", days.day.value)
        assertEquals("no second rulebook trip", asked, engine.asked.size)
    }

    @Test fun aPickMovesTheDayThroughTheRulebook() = runTest {
        val engine = CannedDays()
        val days = DateOverviewDays(engine)
        days.open("2026-12-12T10:30:00.000Z", "Europe/London")
        engine.asked.clear()
        assertTrue(days.pick(millis("2025-12-12")))
        assertEquals("2025-12-12", days.day.value)
        assertEquals(listOf("addCalendarDayKeys(2025-12-12|0)", "addCalendarDayKeys(2025-12-12|0)"), engine.asked)
        assertFalse("the day already shown is not a change", days.pick(millis("2025-12-12")))
    }

    @Test fun aDayOutsideTheEndsIsIgnored() = runTest {
        val days = DateOverviewDays(CannedDays())
        days.open("2026-12-12T10:30:00.000Z", "Europe/London")
        assertFalse(days.pick(millis("2027-12-12") + day))
        assertFalse(days.pick(millis("2025-12-12") - day))
        assertEquals("2026-12-12", days.day.value)
        assertTrue(days.pick(millis("2027-12-12")))
    }

    @Test fun nothingIsPickedWhileClosed() = runTest {
        val days = DateOverviewDays(CannedDays())
        assertFalse(days.pick(millis("2026-12-12")))
        assertNull(days.day.value)
    }

    @Test fun doneCloses() = runTest {
        val days = DateOverviewDays(CannedDays())
        days.open("2026-12-12T10:30:00.000Z", "Europe/London")
        days.close()
        assertNull(days.bounds.value)
        assertNull(days.day.value)
        // Opening again starts on today, as iOS's new sheet does.
        days.open("2026-12-12T10:30:00.000Z", "Europe/London")
        assertEquals("2026-12-12", days.day.value)
    }

    /** Midnight: today shown is the new today, a day picked stays, the ends move with today; without an answer nothing does. */
    @Test fun aNewDayMovesTodayOnAndLeavesAPickedDay() = runTest {
        val engine = CannedDays()
        val days = DateOverviewDays(engine)
        assertTrue("closed: nothing to move", days.movesOn("2026-12-12T10:30:00.000Z", "Pacific/Auckland"))
        assertNull(days.bounds.value)
        days.open("2026-12-12T10:30:00.000Z", "Pacific/Auckland")
        assertEquals("2026-12-12", days.day.value)
        engine.missing += "dateOverviewPickerRange"
        assertFalse(days.movesOn("2026-12-12T11:30:00.000Z", "Pacific/Auckland"))
        assertEquals("2026-12-12", days.day.value)
        engine.missing.clear()
        assertTrue(days.movesOn("2026-12-12T11:30:00.000Z", "Pacific/Auckland"))
        assertEquals("2026-12-13", days.day.value)
        assertEquals(DayPickerBounds("2026-12-13", "2025-12-13", "2027-12-13"), days.bounds.value)

        val picked = DateOverviewDays(engine)
        picked.open("2026-12-12T10:30:00.000Z", "Pacific/Auckland")
        picked.pick(millis("2026-12-14"))
        assertTrue(picked.movesOn("2026-12-12T11:30:00.000Z", "Pacific/Auckland"))
        assertEquals("2026-12-14", picked.day.value)
        assertEquals("2026-12-13", picked.bounds.value?.todayKey)
    }

    @Test fun noRulebookAnswerStaysClosed() = runTest {
        val days = DateOverviewDays(CannedDays(silent = true))
        assertFalse(days.open("2026-12-12T10:30:00.000Z", "Europe/London"))
        assertNull(days.bounds.value)
        assertNull(days.day.value)
    }
}
