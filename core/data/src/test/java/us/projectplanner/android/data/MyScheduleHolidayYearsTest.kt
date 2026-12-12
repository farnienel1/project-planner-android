package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which calendar years' bank holidays My Schedule asks for (known issue #23): only the week shown, from its
 * organisation-zone day keys (`organizationWeek`'s `dayKeys`). Which days are holidays stays the rulebook's.
 */
class MyScheduleHolidayYearsTest {
    @Test fun aWeekInsideOneYearAsksForThatYearOnly() {
        val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
        assertEquals(setOf(2026), MyScheduleData.holidayYearsOf(week))
    }

    @Test fun aWeekOverTheNewYearAsksForBothYears() {
        val week = listOf("2026-12-28", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02", "2027-01-03")
        assertEquals(setOf(2026, 2027), MyScheduleData.holidayYearsOf(week))
    }

    @Test fun aKeyWithNoYearIsNoAnswer() {
        assertEquals(null, MyScheduleData.holidayYearsOf(listOf("2026-12-28", "")))
        assertEquals(null, MyScheduleData.holidayYearsOf(listOf("Dec-28")))
    }

    @Test fun noDaysAsksForNoYears() {
        assertEquals(emptySet<Int>(), MyScheduleData.holidayYearsOf(emptyList()))
    }
}
