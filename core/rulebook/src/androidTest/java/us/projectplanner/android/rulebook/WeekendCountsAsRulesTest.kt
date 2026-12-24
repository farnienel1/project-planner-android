package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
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
}
