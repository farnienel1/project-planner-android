package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The hours buttons of a variation's labour line against the real packed rulebook (RULEBOOK 1.181.0 §22, P592). */
@RunWith(AndroidJUnit4::class)
class VariationHourRulesTest {
    private val engine get() = TestEngine.engine

    /** A weekday from [start] to [end] with [unpaid] minutes off for the break. */
    private suspend fun buttons(start: String, end: String, unpaid: Int) = engine.variationHourShortcuts(
        objOf("""{"standardDayStart":"$start","standardDayEnd":"$end","unpaidBreakMinutes":$unpaid,"breakPaid":false,"paidHoursDerived":true}"""),
        "2026-12-21",
    )

    private fun day(half: Double, full: Double, more: Double) =
        listOf(VariationHourShortcut("Half day", half), VariationHourShortcut("Full day", full), VariationHourShortcut("Day + 2", more))

    @Test fun theButtonsAreTheCompanysOwnDay() = runTest {
        assertEquals(day(4.0, 8.0, 10.0), buttons("08:00", "16:30", 30))
        assertEquals(day(3.75, 7.5, 9.5), buttons("07:30", "15:00", 0))
    }

    /** No buttons is an answer: the hours are typed. */
    @Test fun withoutAPaidDayThereAreNoButtons() = runTest {
        assertEquals(emptyList<VariationHourShortcut>(), engine.variationHourShortcuts(null, "2026-12-21"))
    }
}
