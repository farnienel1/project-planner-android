package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [isWeekendDayKeys] (known issue #116) asks `isWeekendDayKey(dayKey, timeZone)` for every day in one trip and keeps
 * exactly the days the engine says yes to: Kotlin never decides which weekday is a weekend.
 */
class WeekendDayKeysTripTest {
    /** Canned answers, not the rule: [weekend] is whatever the test says, so a Wednesday can be a "weekend" here. */
    private class CannedEngine(private val weekend: Set<String>, private val silent: Set<String> = emptySet(), private val short: Boolean = false) : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            val answers = calls.map { c ->
                val day = c.args[0].jsonPrimitive.content
                when (day) {
                    in silent -> RuleAnswer.NoAnswer("canned")
                    "string" -> RuleAnswer.Value(JsonPrimitive("true"))
                    else -> RuleAnswer.Value(JsonPrimitive(day in weekend))
                }
            }
            return if (short) answers.drop(1) else answers
        }
    }

    private val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")

    @Test fun oneTripWithEachDayAndTheOrganisationsZone() = runBlocking<Unit> {
        val engine = CannedEngine(weekend = setOf("2026-12-12", "2026-12-13"))
        assertEquals(setOf("2026-12-12", "2026-12-13"), engine.isWeekendDayKeys(week, "Australia/Sydney"))
        assertEquals(1, engine.trips.size)
        assertEquals(week.map { RuleCall("isWeekendDayKey", JsonArray(listOf(JsonPrimitive(it), JsonPrimitive("Australia/Sydney")))) }, engine.trips.single())
    }

    @Test fun theEnginesAnswerIsKeptEvenWhenItIsNotSaturdayAndSunday() = runBlocking<Unit> {
        val engine = CannedEngine(weekend = setOf("2026-12-09"))
        assertEquals(setOf("2026-12-09"), engine.isWeekendDayKeys(week, "Europe/London"))
    }

    @Test fun anyDayWithoutAnAnswerIsNoAnswerForTheRange() = runBlocking<Unit> {
        assertNull(CannedEngine(weekend = setOf("2026-12-12"), silent = setOf("2026-12-10")).isWeekendDayKeys(week, "Europe/London"))
        assertNull(CannedEngine(weekend = emptySet()).isWeekendDayKeys(listOf("string"), "Europe/London"))
        assertNull(CannedEngine(weekend = emptySet(), short = true).isWeekendDayKeys(week, "Europe/London"))
    }

    @Test fun noDaysAsksNothing() = runBlocking<Unit> {
        val engine = CannedEngine(weekend = emptySet())
        assertEquals(emptySet<String>(), engine.isWeekendDayKeys(emptyList(), "Europe/London"))
        assertEquals(0, engine.trips.size)
    }
}
