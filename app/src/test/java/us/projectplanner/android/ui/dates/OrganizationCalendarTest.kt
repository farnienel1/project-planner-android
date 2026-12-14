package us.projectplanner.android.ui.dates

import java.util.TimeZone
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The day pickers' month grid (known issue #135) from the rulebook's own answers (`org-calendar-canned.json`, the packed
 * script run with node): today is the organisation's (`dayKeyInOrganizationZone`), the month's ends are
 * `clampMonthDayInZone`'s, the rows are the rulebook's Monday-first weeks (`organizationWeekDayKeys`,
 * `calendarDaysBetween`, `addCalendarDayKeys`) and every word is `englishDayKeyText`'s. Nothing here works a date out.
 */
class OrganizationCalendarTest {
    private val london = "Europe/London"
    private val auckland = "Pacific/Auckland"
    private val lateEvening = "2026-12-12T23:30:00.000Z"

    private fun calendar(zone: String = london, engine: CannedDays = CannedDays(resource = "/org-calendar-canned.json")) =
        OrganizationCalendar(engine, zone) { lateEvening }

    private inline fun <T> inPhoneZone(zone: String, block: () -> T): T {
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try {
            return block()
        } finally {
            TimeZone.setDefault(before)
        }
    }

    @Test fun todayIsTheOrganisationsWhateverThePhonesZone() = runTest {
        // 23:30 UTC on 12 December: still the 12th in London, already the 13th in Auckland. A phone in Honolulu (the
        // 12th, 13:30) or Kiritimati (the 13th) changes neither.
        for (phone in listOf("Pacific/Honolulu", "Pacific/Kiritimati", "UTC")) {
            inPhoneZone(phone) {
                assertEquals(phone, "2026-12-12", calendar(london).today())
                assertEquals(phone, "2026-12-13", calendar(auckland).today())
            }
        }
    }

    @Test fun decemberIsLaidOutInTheOrganisationsWeeks() = runTest {
        val month = calendar().month("2026-12-12")!!
        assertEquals("December 2026", month.title)
        assertEquals(2026, month.year)
        assertEquals("2026-12-01", month.firstKey)
        assertEquals("2026-12-31", month.lastKey)
        assertEquals(listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"), month.weekdays.map { it.short })
        assertEquals(listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"), month.weekdays.map { it.name })
        assertEquals(5, month.weeks.size)
        assertTrue(month.weeks.all { it.size == 7 })
        // 1 December 2026 is a Tuesday: Monday 30 November is a blank cell; the 31st is a Thursday, then three blanks.
        assertNull(month.weeks.first().first())
        assertEquals(PickerDay("2026-12-01", "1", "Tuesday, 1 December 2026"), month.weeks.first()[1])
        assertEquals(PickerDay("2026-12-31", "31", "Thursday, 31 December 2026"), month.weeks.last()[3])
        assertEquals(listOf(null, null, null), month.weeks.last().drop(4))
        assertEquals((1..31).map { "$it" }, month.weeks.flatten().filterNotNull().map { it.number })
        assertEquals("2026-11-30", month.previousMonthKey)
        assertEquals("2027-01-01", month.nextMonthKey)
    }

    @Test fun anyDayOfTheMonthOpensTheSameMonth() = runTest {
        assertEquals(calendar().month("2026-12-12"), calendar().month("2026-12-01"))
        assertEquals("November 2026", calendar().month("2026-11-30")!!.title)
        assertEquals("January 2027", calendar().month("2027-01-01")!!.title)
    }

    @Test fun monthsOfFourFiveAndSixWeeks() = runTest {
        // February 2027 starts on a Monday and ends on a Sunday: four rows, no blanks.
        val february2027 = calendar().month("2027-02-10")!!
        assertEquals(4, february2027.weeks.size)
        assertTrue(february2027.weeks.flatten().all { it != null })
        // June 2026 starts on a Monday.
        assertEquals("2026-06-01", calendar().month("2026-06-15")!!.weeks.first().first()?.key)
        // August 2026 starts on a Saturday and has 31 days: six rows.
        assertEquals(6, calendar().month("2026-08-15")!!.weeks.size)
        // February 2026 starts on a Sunday: six blanks first.
        assertEquals(6, calendar().month("2026-02-10")!!.weeks.first().count { it == null })
        // 2028 is a leap year.
        assertEquals("2028-02-29", calendar().month("2028-02-10")!!.lastKey)
    }

    @Test fun theMonthIsTheSameInEveryOrganisationZone() = runTest {
        val londonMonth = calendar(london).month("2026-12-12")!!
        val aucklandMonth = calendar(auckland).month("2026-12-12")!!
        assertEquals(londonMonth, aucklandMonth)
    }

    @Test fun noAnswerAnywhereMeansNoMonth() = runTest {
        for (function in listOf("clampMonthDayInZone", "organizationWeekDayKeys", "calendarDaysBetween", "addCalendarDayKeys", "englishDayKeyText")) {
            val engine = CannedDays(resource = "/org-calendar-canned.json").apply { missing += function }
            assertNull(function, calendar(engine = engine).month("2026-12-12"))
        }
        val silent = CannedDays(silent = true, resource = "/org-calendar-canned.json")
        assertNull(calendar(engine = silent).today())
    }

    @Test fun textThatIsNotADayAsksNothing() = runTest {
        val engine = CannedDays(resource = "/org-calendar-canned.json")
        assertNull(calendar(engine = engine).month(""))
        assertNull(calendar(engine = engine).month("12/12/2026"))
        assertNull(calendar(engine = engine).month("2026-13-01"))
        assertTrue(engine.asked.isEmpty())
        assertEquals(2026 to 12, OrganizationCalendar.yearMonthOf("2026-12-12"))
        assertNull(OrganizationCalendar.yearMonthOf(null))
        assertNull(OrganizationCalendar.yearMonthOf("2026-00-12"))
    }

    @Test fun theMonthChooserListsTheYearsTwelveMonths() = runTest {
        val months = calendar().monthsOf(2026)!!
        assertEquals(listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sept", "Oct", "Nov", "Dec"), months.map { it.name })
        assertEquals(PickerMonthChoice("2026-09-01", "2026-09-30", "Sept", "September 2026"), months[8])
        assertEquals("2026-02-28", months[1].lastKey)
    }
}
