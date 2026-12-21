package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * My Schedule's "Book more than one day" without Android (iOS `MyScheduleView` `isMultiDaySelectionEnabled`,
 * `selectedDates`): on with the day shown, a tap picks or unpicks, Clear empties it, and a day that would mix weekdays and
 * weekend days is refused with the rulebook's words. The rulebook is canned: `bookingDaysMixWeekdayAndWeekend` answers
 * "mixed" when the days include [SATURDAY] and a weekday (the real rule is checked against the engine in
 * `ScheduleWizardRules` tests).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MultiDayPickerTest {
    /** [gate]: when set, the mix rule answers only once it completes (an engine that answers late). */
    private class Canned(var answers: Boolean = true, var gate: CompletableDeferred<Unit>? = null) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (!answers || function != "bookingDaysMixWeekdayAndWeekend") return RuleAnswer.NoAnswer(function)
            gate?.await()
            val days = (args[0] as JsonArray).map { (it as JsonPrimitive).content }
            return RuleAnswer.Value(JsonPrimitive(SATURDAY in days && days.any { it != SATURDAY }))
        }
        override suspend fun batch(calls: List<RuleCall>) = calls.map { c ->
            if (answers && c.function == "WEEKEND_WEEKDAY_MIX_MESSAGE") RuleAnswer.Value(JsonPrimitive(MIX)) else RuleAnswer.NoAnswer(c.function)
        }
    }

    @Test
    fun onStartsWithTheDayShownAndTapsPickAndUnpick() = runTest(UnconfinedTestDispatcher()) {
        val picker = MultiDayPicker(Canned(), ZONE, backgroundScope) {}
        assertNull(picker.picked.value)
        // Off: a tap picks nothing.
        picker.tap(TUESDAY)
        assertNull(picker.picked.value)
        picker.toggle(TUESDAY)
        assertEquals(listOf(TUESDAY), picker.picked.value)
        picker.tap(THURSDAY)
        advanceUntilIdle()
        picker.tap(MONDAY)
        advanceUntilIdle()
        assertEquals(listOf(MONDAY, TUESDAY, THURSDAY), picker.picked.value)
        picker.tap(TUESDAY)
        assertEquals(listOf(MONDAY, THURSDAY), picker.picked.value)
        // Clear keeps it on with nothing picked; off drops everything.
        picker.clear()
        assertEquals(emptyList<String>(), picker.picked.value)
        picker.toggle(TUESDAY)
        assertNull(picker.picked.value)
    }

    @Test
    fun aWeekendDayWithWeekdaysIsRefusedWithTheRulebookWords() = runTest(UnconfinedTestDispatcher()) {
        val picker = MultiDayPicker(Canned(), ZONE, backgroundScope) {}
        picker.toggle(MONDAY)
        picker.tap(SATURDAY)
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), picker.picked.value)
        assertEquals(MIX, picker.message.value)
        picker.messageShown()
        assertNull(picker.message.value)
    }

    /**
     * Review of PR #303: after Clear, Monday then Saturday tapped before the rulebook answers. Each alone is fine, but
     * together they mix a weekday and a weekend day: Saturday must be asked about with Monday and refused.
     */
    @Test
    fun twoQuickTapsAreCheckedTogetherNotEachAlone() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        val picker = MultiDayPicker(Canned(gate = gate), ZONE, backgroundScope) {}
        picker.toggle(TUESDAY)
        picker.clear()
        picker.tap(MONDAY)
        picker.tap(SATURDAY)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), picker.picked.value)
        assertEquals(MIX, picker.message.value)
    }

    /** Cleared while the rulebook was answering: the day is asked about again with what is picked now. */
    @Test
    fun picksChangedWhileAskingAreAskedAgain() = runTest(UnconfinedTestDispatcher()) {
        val gate = CompletableDeferred<Unit>()
        val picker = MultiDayPicker(Canned(gate = gate), ZONE, backgroundScope) {}
        picker.toggle(SATURDAY)
        picker.tap(MONDAY)
        picker.clear()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), picker.picked.value)
        assertNull(picker.message.value)
    }

    @Test
    fun noRulebookAnswerPicksNothingAndSaysSo() = runTest(UnconfinedTestDispatcher()) {
        var unavailable = 0
        val picker = MultiDayPicker(Canned(answers = false), ZONE, backgroundScope) { unavailable++ }
        picker.toggle(MONDAY)
        picker.tap(TUESDAY)
        advanceUntilIdle()
        assertEquals(listOf(MONDAY), picker.picked.value)
        assertEquals(1, unavailable)
        assertNull(picker.message.value)
    }

    @Test
    fun aNewVisitStartsOff() = runTest(UnconfinedTestDispatcher()) {
        val picker = MultiDayPicker(Canned(), ZONE, backgroundScope) {}
        picker.toggle(MONDAY)
        picker.tap(SATURDAY)
        advanceUntilIdle()
        picker.reset()
        assertNull(picker.picked.value)
        assertNull(picker.message.value)
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val MONDAY = "2026-12-14"
        const val TUESDAY = "2026-12-15"
        const val THURSDAY = "2026-12-17"
        const val SATURDAY = "2026-12-19"
        const val MIX = "Weekends cannot be booked alongside Weekdays. Make your weekday booking first then weekend separately."
    }
}
