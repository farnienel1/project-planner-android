package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The overtime booking inputs ask each booking's organisation day through the one list wrapper of
 * `dayKeyInOrganizationZone`, `dayKeysInOrganizationZone` (known issue #117): in trips of 250, in booking order, and no
 * list at all when one day has no answer. The answers are canned (the instant's first ten characters); the real rule is
 * checked by `ScheduleRulesTest` and `ScheduleWarningWrappersTest` (core:rulebook, emulator).
 */
class OvertimeBookingInputsTest {
    private class DayEngine(private val answer: (String) -> JsonElement) : RulebookEngine {
        val trips = mutableListOf<Int>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls.size
            return calls.map { c ->
                if (c.function == "dayKeyInOrganizationZone") RuleAnswer.Value(answer(c.args[0].jsonPrimitive.content)) else RuleAnswer.NoAnswer("not canned")
            }
        }
    }

    private val day = 86_400_000L
    private fun booking(i: Int) = JsonObject(mapOf("id" to JsonPrimitive("b$i"), "operativeId" to JsonPrimitive("op1"), "dateMs" to JsonPrimitive(i * day)))

    @Test fun manyBookingsGoInTripsOf250InOrder() = runTest {
        val engine = DayEngine { JsonPrimitive(it.take(10)) }
        val labour = (0 until 251).map(::booking)
        val rows = overtimeBookingInputs(engine, labour, emptyList(), emptyList(), "Europe/London")!!
        assertEquals(listOf(250, 1), engine.trips)
        assertEquals("1970-01-01", rows.first()["dayKey"]!!.jsonPrimitive.content)
        assertEquals("1970-09-08", rows.last()["dayKey"]!!.jsonPrimitive.content)
        assertEquals((0 until 251).map { "b$it" }, rows.map { it["id"]!!.jsonPrimitive.content })
    }

    @Test fun oneDayWithoutAnAnswerIsNoList() = runTest {
        val engine = DayEngine { if (it.startsWith("1970-01-02")) JsonNull else JsonPrimitive(it.take(10)) }
        assertNull(overtimeBookingInputs(engine, (0 until 3).map(::booking), emptyList(), emptyList(), "Europe/London"))
    }
}
