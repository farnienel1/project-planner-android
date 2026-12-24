package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Known issue #824: one stored record the reader fails on is left out and every other one stays, as on the iPhone. An
 * engine that gave no answer is still no list. The engine is canned: it fails on any record that carries `"odd": true`,
 * as the packed readers fail on a date no calendar has (checked on the emulator in `ReadPlanReadersTest`).
 */
class OddRecordsTest {
    private class Engine(private val down: Boolean = false) : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            return calls.map { c ->
                when {
                    down -> RuleAnswer.NoAnswer("timed out")
                    "\"odd\":true" in c.args.toString() -> RuleAnswer.NoAnswer("${c.function} threw: Invalid time value", threw = true)
                    c.function.endsWith("Documents") -> RuleAnswer.Value(JsonArray((c.args[0] as JsonArray).map { row((it as JsonObject)["id"]!!) }))
                    c.function == "parseDeadlineItem" -> RuleAnswer.Value(c.args[0])
                    else -> RuleAnswer.Value(row(c.args[0]))
                }
            }
        }

        private fun row(id: JsonElement) = JsonObject(mapOf("id" to id))
    }

    private fun stored(id: String, odd: Boolean = false, note: String = "") =
        StoredDocument(id, JsonObject(mapOf("odd" to JsonPrimitive(odd), "note" to JsonPrimitive(note))))
    private val documents = listOf(stored("a"), stored("b", odd = true), stored("c"))
    private fun List<JsonObject?>?.ids() = this?.map { it?.text("id") }

    @Test fun anOddRecordLeavesTheRestOfTheListAlone() = runBlocking {
        assertEquals(listOf("a", "c"), Engine().readEach("parseTaskDocument", documents).ids())
        assertEquals(emptyList<String>(), Engine().readEach("parseTaskDocument", listOf(documents[1])).ids())
    }

    @Test fun leaveAndPayHistoryKeepEveryOtherRecord() = runBlocking {
        assertEquals(listOf("a", "c"), Engine().parseHolidays(documents, "Europe/London").ids())
        assertEquals(listOf("a", "c"), Engine().parsePayRateHistoryDocuments(documents, "Europe/London").ids())
        // A list with nothing odd in it is still one question.
        val engine = Engine()
        assertEquals(listOf("a", "c"), engine.parseHolidays(listOf(documents[0], documents[2]), "Europe/London").ids())
        assertEquals(1, engine.trips.size)
    }

    @Test fun qualificationsAndDeadlinesKeepEveryOtherRow() = runBlocking {
        assertEquals(listOf("a", null, "c"), Engine().parseQualificationDocuments(documents).ids())
        val items = listOf("a" to false, "b" to true, "c" to false).map { (id, odd) -> JsonObject(mapOf("id" to JsonPrimitive(id), "odd" to JsonPrimitive(odd))) }
        assertEquals(listOf("a", "c"), Engine().parseDeadlineItems(items, "job", "Europe/London")?.map { it.item }.ids())
    }

    /** Never a short list for the engine's own fault: the page says "Couldn't load the rules". */
    @Test fun anEngineThatGivesNoAnswerIsStillNoList() = runBlocking {
        assertNull(Engine(down = true).readEach("parseTaskDocument", documents))
        assertNull(Engine(down = true).parseHolidays(documents, "Europe/London"))
        assertNull(Engine(down = true).parsePayRateHistoryDocuments(documents, "Europe/London"))
        assertNull(Engine(down = true).parseQualificationDocuments(documents))
    }

    /** Records with a signature or a long note each: fewer to a trip, in order, none lost; one too big for a trip goes alone. */
    @Test fun largeRecordsGoInSmallerTrips() = runBlocking {
        val engine = Engine()
        val large = (0 until 50).map { stored("r$it", note = "x".repeat(150_000)) } + stored("huge", note = "x".repeat(CHARS_PER_TRIP + 1)) + stored("last")
        assertEquals(large.map { it.id }, engine.readEach("parseTaskDocument", large).ids())
        assertTrue(engine.trips.filter { it.size > 1 }.all { trip -> trip.sumOf { it.args.toString().length } <= CHARS_PER_TRIP })
        assertEquals(listOf(13, 13, 13, 11, 1, 1), engine.trips.map { it.size })
    }
}
