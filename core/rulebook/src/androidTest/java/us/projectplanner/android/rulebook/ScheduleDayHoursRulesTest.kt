package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * My Schedule's "Total hours" wrappers (ScheduleDayHoursRules.kt) against the real packed rulebook. Expected values are
 * worked out by hand from web `lib/canonical` (`payrollHours.ts`, `bookingHoursText.ts`): a 07:30–16:00 day less its
 * 30 minute break is 8 hours; 16:00–18:00 at × 1.5 adds 3.
 */
@RunWith(AndroidJUnit4::class)
class ScheduleDayHoursRulesTest {
    private val engine get() = TestEngine.engine
    private val policy = objOf(
        """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,
            "breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5}""",
    )

    private fun day(bookings: String, overtime: String? = null, dayKey: String = "2026-12-16") =
        ScheduleDayHoursInput(dayKey, listOf("OP1"), objsOf(bookings), policy, overtime?.let(::objOf))

    @Test fun aDayWithOvertimeAnEmptyDayAndAPaidBreak() = runTest {
        val long = day(
            """[{"id":"b1","dayKey":"2026-12-16","personId":"OP1","timeSlot":"CUSTOM","workStartTime":"07:30","workEndTime":"18:00"}]""",
            """{"clockHours":2,"multiplier":1.5,"breakHours":0}""",
        )
        val paidBreak = day("[]").copy(policy = objOf(policy.toString().dropLast(1) + ""","breakPaid":true}"""))
        val answers = engine.scheduleDayHours(listOf(long, day("[]"), paidBreak), "Europe/London")!!
        assertEquals(
            DayTotalHours("11", "07:30", "16:00", "8", "incl. 2h OT × 1.5 = 3h", ScheduleDayBreak("30", "12:00", "12:30", 720, 750)),
            answers[0],
        )
        assertEquals("0", answers[1].totalText)
        assertNull(answers[1].overtimeText)
        // A paid break takes nothing off: 8.5 hours, and no break line.
        assertEquals("8.5", answers[2].paidDayText)
        assertNull(answers[2].unpaidBreak)
        assertEquals(emptyList<DayTotalHours>(), engine.scheduleDayHours(emptyList(), "Europe/London"))
    }

    @Test fun leaveSlotsAreTheRulebooksThree() = runTest {
        assertEquals(listOf("AM", "PM", "FULL DAY", "FULL DAY"), listOf("morning", "pm", "full_day", null).map { engine.normalizeHolidayTimeSlot(it) })
    }
}
