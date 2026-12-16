package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Quick Add without Android (slice S6; iOS `ScheduleQuickAddSheet`): the chips the day offers and their times, the
 * chip it opens on, the weekend lines, the hours card, and "Couldn't load the rules" when an answer is missing. The
 * answers are the packed rulebook's own ([QUICK_ADD_ANSWERS], generated with node from 1.124.0).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickAddControllerTest {
    private class Canned(answers: Map<String, String>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        private val parsed = answers.mapValues { Json.parseToJsonElement(it.value) }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(function: String, key: String): RuleAnswer =
            if (function in silent) RuleAnswer.NoAnswer(key) else parsed[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(key)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer(function, "$function $args")
        override suspend fun batch(calls: List<RuleCall>) = calls.map { answer(it.function, (if (it.constant) "#" else "") + "${it.function} ${it.args}") }
    }

    private val policy: JsonElement = Json.parseToJsonElement(
        """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,""" +
            """"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,""" +
            """"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30",""" +
            """"definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},""" +
            """"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30",""" +
            """"definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}""",
    )

    private suspend fun QuickAddController.ready(): QuickAddUi.Ready = ui.first { it is QuickAddUi.Ready } as QuickAddUi.Ready

    @Test
    fun aWeekdayOpensOnFullDayWithItsTimesAndTheHoursCard() = runTest(UnconfinedTestDispatcher()) {
        var closed = 0
        val c = QuickAddController(Canned(QUICK_ADD_ANSWERS), "Ann Ay", WEDNESDAY, policy, ZONE, backgroundScope) { closed++ }
        val r = c.ready()
        assertEquals("Wednesday 16 Dec", r.dateText)
        // 1.124.0 offers Full day and Custom on a weekday (no AM / PM since 1.20.0).
        assertEquals(listOf(QuickAddChip("FULL DAY", "FULL_DAY", "07:30" to "16:00", enabled = true)), r.firstRow)
        assertEquals(listOf(QuickAddChip("CUSTOM", "CUSTOM", null, enabled = false)), r.secondRow)
        assertEquals("FULL DAY", r.selected)
        assertTrue(r.weekendNotes.isEmpty())
        assertFalse(r.customNotBuilt)
        val breakdown = r.breakdown!!
        assertEquals("Wednesday, full day", breakdown.headerDetail)
        assertEquals(listOf("normal", "total"), breakdown.rows.map { it.kind })
        assertEquals("8h", breakdown.rows.last().value)
        assertEquals("Total paid hours, 8 hours", breakdown.rows.last().accessibilityLabel)
        c.cancel()
        assertEquals(1, closed)
    }

    @Test
    fun customCannotBePickedOnAndroid() = runTest(UnconfinedTestDispatcher()) {
        val c = QuickAddController(Canned(QUICK_ADD_ANSWERS), "Ann Ay", WEDNESDAY, policy, ZONE, backgroundScope) {}
        c.ready()
        c.select("CUSTOM")
        assertEquals("FULL DAY", c.ready().selected)
    }

    @Test
    fun onlyTheSlotsTheRulebookOffersAreDrawn() = runTest(UnconfinedTestDispatcher()) {
        // A made-up answer (not the pack's): a day offering Full day alone gets no Custom chip; Android never adds one.
        val onlyFullDay = QUICK_ADD_ANSWERS + ("""allowedTimeSlotsOnDay ["$WEDNESDAY",null,"$ZONE"]""" to """["FULL DAY"]""")
        val c = QuickAddController(Canned(onlyFullDay), "Ann Ay", WEDNESDAY, policy, ZONE, backgroundScope) {}
        val r = c.ready()
        assertEquals(listOf("FULL DAY"), r.firstRow.map { it.word })
        assertTrue(r.secondRow.isEmpty())
        assertEquals("FULL DAY", r.selected)
    }

    @Test
    fun aSaturdayOffersOnlyCustomWithItsWeekendLineAndNoCard() = runTest(UnconfinedTestDispatcher()) {
        val c = QuickAddController(Canned(QUICK_ADD_ANSWERS), "Ann Ay", SATURDAY, policy, ZONE, backgroundScope) {}
        val r = c.ready()
        assertEquals("Saturday 19 Dec", r.dateText)
        assertTrue(r.firstRow.isEmpty())
        assertEquals(listOf("CUSTOM"), r.secondRow.map { it.word })
        assertEquals("CUSTOM", r.selected)
        assertTrue(r.customNotBuilt)
        assertNull(r.breakdown)
        assertEquals(1, r.weekendNotes.size)
        assertTrue(r.weekendNotes.single().startsWith("Saturday is paid on the hours you enter"))
    }

    @Test
    fun noWorkingHoursLeavesTheNamedChipsOff() = runTest(UnconfinedTestDispatcher()) {
        // iOS: `clocks == nil` disables Full day / AM / PM (no `halfDayWindows` for a day with no working hours).
        val c = QuickAddController(Canned(QUICK_ADD_ANSWERS), "Ann Ay", WEDNESDAY, JsonNull, ZONE, backgroundScope) {}
        val r = c.ready()
        assertEquals(listOf(QuickAddChip("FULL DAY", "FULL_DAY", null, enabled = false)), r.firstRow)
        assertNull(r.breakdown)
    }

    @Test
    fun aMissingAnswerSaysTheRulesCouldNotLoad() = runTest(UnconfinedTestDispatcher()) {
        for (function in listOf("englishDayKeyText", "allowedTimeSlotsOnDay", "namedSlotKind", "weekendBookingNotes", "bookingHoursBreakdownDays")) {
            val c = QuickAddController(Canned(QUICK_ADD_ANSWERS, silent = setOf(function)), "Ann Ay", WEDNESDAY, policy, ZONE, backgroundScope) {}
            assertEquals(function, QuickAddUi.RulesUnavailable, c.ui.first { it != QuickAddUi.Loading })
        }
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val WEDNESDAY = "2026-12-16"
        const val SATURDAY = "2026-12-19"
    }
}
