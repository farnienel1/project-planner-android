package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `formatOverviewHoursEach`, `payrollHoursResultEach` and `payrollMultipliedHoursEach` ask in one engine trip, send each
 * figure exactly as the single wrapper does, keep the order, and give no list at all when any answer is missing. The
 * engine here is canned (it echoes what it was asked); the real answers are checked on the emulator
 * (`MyProfileRulesTest`, `ScheduleRulesTest`).
 */
class HoursEachTripsTest {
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

    /** Text "h<figure>" for each figure asked: a canned echo, not the rule. */
    private fun echoHours() = TripEngine { JsonPrimitive("h" + (it.args[0] as JsonPrimitive).content) }

    @Test fun manyHoursGoInOneTripInOrder() = runBlocking<Unit> {
        val engine = echoHours()
        assertEquals(listOf("h8.5", "h1.875", "h0.0"), engine.formatOverviewHoursEach(listOf(8.5, 1.875, 0.0)))
        assertEquals(1, engine.trips.size)
        assertEquals(List(3) { "formatOverviewHours" }, engine.trips.single().map { it.function })
    }

    @Test fun eachHoursCallIsTheSingleCall() = runBlocking<Unit> {
        val engine = echoHours()
        engine.formatOverviewHours(7.333333)
        engine.formatOverviewHoursEach(listOf(7.333333))
        assertEquals(engine.trips[0].single(), engine.trips[1].single())
    }

    @Test fun oneMissingOrNonTextHoursAnswerIsNoList() = runBlocking<Unit> {
        assertNull(TripEngine(failAt = 1) { JsonPrimitive("x") }.formatOverviewHoursEach(listOf(1.0, 2.0, 3.0)))
        assertNull(TripEngine { JsonPrimitive(8) }.formatOverviewHoursEach(listOf(8.0)))
        assertNull(TripEngine { JsonNull }.formatOverviewHoursEach(listOf(8.0)))
    }

    @Test fun noFiguresNeedNoTrip() = runBlocking<Unit> {
        val engine = echoHours()
        assertEquals(emptyList<String>(), engine.formatOverviewHoursEach(emptyList()))
        assertEquals(emptyList<JsonObject>(), engine.payrollHoursResultEach(emptyList(), DAY, POLICY, ZONE))
        assertEquals(emptyList<Maybe<JsonObject>>(), engine.payrollMultipliedHoursEach(emptyList()))
        assertEquals(0, engine.trips.size)
    }

    private fun booking(rate: Double?) = JsonObject(mapOf(
        "timeSlot" to JsonPrimitive("CUSTOM_HOURS"),
        "otMultiplierOverride" to (rate?.let(::JsonPrimitive) ?: JsonNull),
    ))

    /** `{ "asked": <the call's input> }`: a canned echo, not the rule. */
    private fun echoObject() = TripEngine { JsonObject(mapOf("asked" to it.args[0])) }

    @Test fun manyPayrollResultsGoInOneTripAsTheSingleCallSendsThem() = runBlocking<Unit> {
        val engine = echoObject()
        val bookings = listOf(booking(null), booking(1.5), booking(2.0))
        val each = engine.payrollHoursResultEach(bookings, DAY, POLICY, ZONE)!!
        assertEquals(1, engine.trips.size)
        engine.payrollHoursResult(bookings[1], DAY, POLICY, ZONE)
        assertEquals(engine.trips[1].single(), engine.trips[0][1])
        assertEquals(bookings, each.map { (it["asked"] as JsonObject)["booking"] })
    }

    @Test fun oneMissingPayrollResultIsNoList() = runBlocking<Unit> {
        val bookings = listOf(booking(null), booking(1.5))
        assertNull(TripEngine(failAt = 1) { JsonObject(emptyMap()) }.payrollHoursResultEach(bookings, DAY, POLICY, ZONE))
        assertNull(TripEngine { JsonPrimitive("x") }.payrollHoursResultEach(bookings, DAY, POLICY, ZONE))
    }

    @Test fun multipliedHoursKeepTheRulebooksNoneApartFromNoAnswer() = runBlocking<Unit> {
        val results = listOf(JsonObject(mapOf("n" to JsonPrimitive(0))), JsonObject(mapOf("n" to JsonPrimitive(1))))
        // The first result has hours at a multiplier, the second none (JSON null): canned.
        val engine = TripEngine { c ->
            val n = ((c.args[0] as JsonObject)["n"] as JsonPrimitive).content
            if (n == "0") JsonObject(mapOf("text" to JsonPrimitive("1.25h × 1.5 = 1.88h"))) else JsonNull
        }
        val each = engine.payrollMultipliedHoursEach(results)!!
        assertEquals(1, engine.trips.size)
        assertEquals(listOf(true, false), each.map { it.value != null })
        engine.payrollMultipliedHours(results[0])
        assertEquals(engine.trips[1].single(), engine.trips[0][0])
        assertNull(TripEngine(failAt = 0) { JsonNull }.payrollMultipliedHoursEach(results))
        assertNull(TripEngine { JsonPrimitive(3) }.payrollMultipliedHoursEach(results))
    }

    /** Fewer answers than questions is no answer, never a short list or a crash in the editor. */
    @Test fun fewerAnswersThanQuestionsIsNoList() = runBlocking<Unit> {
        assertNull(TripEngine(short = 1) { JsonPrimitive("x") }.formatOverviewHoursEach(listOf(1.0, 2.0)))
        assertNull(TripEngine(short = 1) { JsonObject(emptyMap()) }.payrollHoursResultEach(listOf(booking(null), booking(2.0)), DAY, POLICY, ZONE))
        assertNull(TripEngine(short = 1) { JsonNull }.payrollMultipliedHoursEach(listOf(JsonObject(emptyMap()), JsonObject(emptyMap()))))
    }

    private companion object {
        const val DAY = "2026-12-09"
        const val ZONE = "Europe/London"
        val POLICY = JsonObject(mapOf("standardPaidHours" to JsonPrimitive(8)))
    }
}
