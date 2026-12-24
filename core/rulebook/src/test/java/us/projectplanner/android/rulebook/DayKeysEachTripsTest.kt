package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `addCalendarDayKeysEach` (Daily Overview) asks in one engine trip, sends each question exactly as the single wrapper
 * does, keeps the order, and gives no list at all when any answer is missing, is not text, or the engine gives back a
 * different number of answers. The engine here is canned (it echoes what it was asked); the real
 * answers are checked on the emulator (`DailyOverviewLabelsTest`).
 */
class DayKeysEachTripsTest {
    /** Records every trip; answers each call with [answer], or no answer for the call at [failAt]. */
    private class TripEngine(
        private val failAt: Int = -1,
        /** Answers this many fewer calls than asked (an engine breaking the one-answer-per-call contract). */
        private val short: Int = 0,
        private val answer: (RuleCall) -> JsonElement,
    ) : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            return calls.mapIndexed { n, c -> if (n == failAt) RuleAnswer.NoAnswer("canned") else RuleAnswer.Value(answer(c)) }
                .dropLast(short)
        }
    }

    /** Text "<arg0>|<arg1>" for each call: a canned echo, not the rule. */
    private fun echo() = TripEngine { c -> JsonPrimitive(c.args.joinToString("|") { (it as? JsonPrimitive)?.content ?: it.toString() }) }

    @Test fun manyDayStepsGoInOneTripInOrder() = runBlocking<Unit> {
        val engine = echo()
        val steps = listOf("2026-12-09" to -1, "2026-12-09" to 1, "2026-12-31" to 1)
        assertEquals(listOf("2026-12-09|-1", "2026-12-09|1", "2026-12-31|1"), engine.addCalendarDayKeysEach(steps))
        assertEquals(1, engine.trips.size)
        assertEquals(List(3) { "addCalendarDayKeys" }, engine.trips.single().map { it.function })
    }

    @Test fun eachDayStepIsTheSingleCall() = runBlocking<Unit> {
        val engine = echo()
        engine.addCalendarDayKeys("2026-12-09", -1)
        engine.addCalendarDayKeysEach(listOf("2026-12-09" to -1))
        assertEquals(engine.trips[0].single(), engine.trips[1].single())
    }

    @Test fun oneMissingOrNonTextDayKeyIsNoList() = runBlocking<Unit> {
        val steps = listOf("2026-12-09" to -1, "2026-12-09" to 1)
        assertNull(TripEngine(failAt = 1) { JsonPrimitive("2026-12-10") }.addCalendarDayKeysEach(steps))
        assertNull(TripEngine { JsonPrimitive(20261210) }.addCalendarDayKeysEach(steps))
        assertNull(TripEngine { JsonNull }.addCalendarDayKeysEach(steps))
    }

    /** Fewer answers than questions is no answer, never a short list or a crash on the screen. */
    @Test fun fewerAnswersThanQuestionsIsNoList() = runBlocking<Unit> {
        assertNull(TripEngine(short = 1) { JsonPrimitive("2026-12-10") }.addCalendarDayKeysEach(listOf("2026-12-09" to -1, "2026-12-09" to 1)))
    }

    @Test fun nothingToAskNeedsNoTrip() = runBlocking<Unit> {
        val engine = echo()
        assertEquals(emptyList<String>(), engine.addCalendarDayKeysEach(emptyList()))
        assertEquals(0, engine.trips.size)
    }
}
