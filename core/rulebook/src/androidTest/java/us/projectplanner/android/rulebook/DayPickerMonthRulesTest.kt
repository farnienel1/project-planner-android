package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The day pickers' month (known issue #135) against the real packed rulebook: `clampMonthDayInZone` gives a month's
 * first and last day, the weeks are `organizationWeekDayKeys`' (Monday first), and the words `englishDayKeyText`'s.
 * Expected values are node's answers. iOS: no wrapper for `clampMonthDayInZone` (its graphical `DatePicker` lays the
 * month out itself in `OrganizationRulebookContext.timeZone`).
 */
@RunWith(AndroidJUnit4::class)
class DayPickerMonthRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun aMonthsEndsAreTheRulebooks() = runTest {
        for (zone in listOf("Europe/London", "Pacific/Auckland", "America/Los_Angeles")) {
            assertEquals(zone, "2026-12-01", engine.clampMonthDayInZone(2026, 12, 1, zone))
            assertEquals(zone, "2026-12-31", engine.clampMonthDayInZone(2026, 12, 31, zone))
            assertEquals(zone, "2026-02-28", engine.clampMonthDayInZone(2026, 2, 31, zone))
            assertEquals(zone, "2028-02-29", engine.clampMonthDayInZone(2028, 2, 31, zone))
            assertEquals(zone, "2026-09-30", engine.clampMonthDayInZone(2026, 9, 31, zone))
        }
    }

    @Test fun theMonthsFirstWeekStartsOnTheOrganisationsMonday() = runTest {
        val week = engine.organizationWeek("2026-12-01", "Europe/London")!!
        assertEquals("2026-11-30", organizationWeekStartDayKeyOf(week))
        assertEquals("2026-12-06", organizationWeekDayKeysOf(week)!!.last())
        assertEquals(34, engine.calendarDaysBetween("2026-11-30", "2027-01-03"))
    }

    @Test fun theMonthsWordsAreTheRulebooks() = runTest {
        assertEquals("1 December 2026", engine.englishDayKeyText("2026-12-01", "dayMonthYear"))
        assertEquals("Monday 30 November", engine.englishDayKeyText("2026-11-30", "weekdayDayMonth"))
        assertEquals("Tuesday, 15 December 2026", engine.englishDayKeyText("2026-12-15", "weekdayDayMonthYear"))
        assertEquals("1 Sept 2026", engine.englishDayKeyText("2026-09-01", "dayShortMonthYear"))
    }
}
