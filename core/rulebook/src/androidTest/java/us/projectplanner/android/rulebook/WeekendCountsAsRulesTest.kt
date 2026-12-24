package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** "Week at a glance"'s weekend figure (WeekendCountsAsRules.kt, parity A72) against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class WeekendCountsAsRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun theWindowCountsAsTheStoredNumberTheWeekdayPaidDayOrTheDefault() = runTest {
        val policy = objOf("""{"standardDayStart":"08:00","standardDayEnd":"16:00","unpaidBreakMinutes":45,"breakPaid":false}""")
        assertEquals(6.5, engine.weekendCountsAsHours(objOf("""{"countsAsStandardHours":6.5}"""), policy)!!, 0.0)
        assertEquals("the weekday paid day", 7.25, engine.weekendCountsAsHours(objOf("""{"countsAsStandardHours":6.5,"countsAsFollowsWeekday":true}"""), policy)!!, 0.0)
        assertEquals("the rulebook's default", 8.0, engine.weekendCountsAsHours(JsonObject(emptyMap()), policy)!!, 0.0)
    }

    @Test fun aWeekendLunchIsItsOwnOrTheWeekdayOne() = runTest {
        val policy = objOf("""{"unpaidBreakMinutes":30,"breakWindowStart":"12:00","breakWindowEnd":"12:30","breakPaid":false}""")
        assertEquals(objOf("""{"paid":true,"minutes":30,"start":"12:00","end":"12:30"}"""), engine.weekendBreakFor(policy, JsonObject(emptyMap())))
        assertEquals(
            objOf("""{"paid":false,"minutes":45,"start":"11:30","end":"12:15"}"""),
            engine.weekendBreakFor(policy, objOf("""{"breakPaid":false,"breakMinutes":45,"breakWindowStart":"11:30","breakWindowEnd":"12:15"}""")),
        )
    }

    @Test fun theDayRateNoteNamesTheWindowAndADayWithoutOneHasNone() = runTest {
        val policy = objOf(
            """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"breakPaid":false,
            "saturday":{"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2},
            "sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2}}""",
        )
        assertEquals(
            "On a day rate, a booking that covers 07:30–13:00 is paid one full day. On an hourly rate it is paid as 8 hours. Hours outside the window are paid as overtime at ×2.",
            engine.weekendDayRateNote(policy, "saturday"),
        )
        assertNull(engine.weekendDayRateNote(policy, "sunday"))
    }

    @Test fun theCountsAsBoxTakesItsWordsStepsAndCapFromTheRulebook() = runTest {
        val copy = engine.weekendCountsAsCopy("sunday")!!
        assertEquals(listOf("Counts as", "Same as Monday–Friday"), listOf("label", "sameAsWeekdayLabel").map { (copy[it] as JsonPrimitive).content })
        // 08:00–16:00 less 45 minutes is 7.25 paid hours: the cap is 7 on the half-hour grid.
        val policy = objOf("""{"standardDayStart":"08:00","standardDayEnd":"16:00","unpaidBreakMinutes":45,"breakPaid":false}""")
        assertEquals(JsonPrimitive(7), engine.weekendCountsAsMax(policy))
        assertEquals("a stored 7.25 goes down to 7", JsonPrimitive(7), engine.weekendCountsAsStep(7.25, up = false, policy))
        assertEquals(JsonPrimitive(6.5), engine.weekendCountsAsStep(7.0, up = false, policy))
        assertEquals("never over the cap", JsonPrimitive(7), engine.weekendCountsAsStep(7.0, up = true, policy))
        assertEquals("never under an hour", JsonPrimitive(1), engine.weekendCountsAsStep(1.0, up = false, policy))
    }

    @Test fun theTimesOfferedAreTheRulebooksSteps() = runTest {
        assertEquals(WorkingHoursSteps(dayMinutes = 30, breakMinutes = 15, breakLeast = 0, breakMost = 120), engine.workingHoursSteps())
        assertEquals(listOf(true, false), listOf("07:30", "07:45").map { engine.payrollPolicyTimeOnStep(it) })
        assertEquals(listOf(true, false), listOf("10:45", "10:50").map { engine.payrollBreakTimeOnStep(it) })
        assertEquals(listOf(true, false), listOf(45, 20).map { engine.payrollBreakMinutesOnStep(JsonPrimitive(it)) })
    }
}
