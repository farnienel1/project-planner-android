package us.projectplanner.android.data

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
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Which of a person's leave records the viewer may remove ([removableLeaveIds]), and how many trips to the engine that takes. The
 * engine here is a stand-in that answers as the rulebook does for these people; the real one: `PersonLeaveDataTest` and
 * `LeaveDecisionRulesTest` (emulator).
 */
class RemovableLeaveIdsTest {
    /** Counts the trips; [silent] functions give no answer. */
    private class Trips(private val roster: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            return calls.map { if (it.function in silent) RuleAnswer.NoAnswer("silent") else RuleAnswer.Value(answer(it)) }
        }

        private fun answer(call: RuleCall): JsonElement {
            assertEquals("each question carries the whole roster", JsonArray(roster), call.args.last())
            val row = call.args[0] as JsonObject
            return when (call.function) {
                // As the rulebook: the roster row of its userId, else `{ id }` of its operativeId, else nobody.
                "leaveDecisionRequester" -> roster.firstOrNull { it["id"] == row["userId"] } ?: row["operativeId"]?.let { figuresObj("id" to it) } ?: JsonNull
                "canDecideLeave" -> JsonPrimitive((call.args[1] as JsonObject)["manager"] == row["id"])
                else -> error("not asked for: ${call.function}")
            }
        }

        fun asked(function: String) = trips.flatten().count { it.function == function }
    }

    private val sam = figuresObj("id" to "sam", "manager" to "boss")
    private val kim = figuresObj("id" to "kim", "manager" to "somebodyElse")
    private val boss = figuresObj("id" to "boss")
    private val roster = listOf(sam, kim, boss)

    private fun removable(engine: RulebookEngine, records: List<JsonObject>, roster: List<JsonObject> = this.roster) =
        runBlocking { removableLeaveIds(engine, boss, records, roster) }

    /** Failed before: two trips a record, a hundred and twenty for these sixty, each with the whole staff list. */
    @Test fun sixtyRecordsOfOnePersonAreTwoTrips() {
        val engine = Trips(roster)
        val records = (1..60).map { figuresObj("id" to "h$it", "userId" to "sam") }
        assertEquals((1..60).map { "h$it" }.toSet(), removable(engine, records))
        assertEquals("whose they are together, then whether the viewer decides for that one person", listOf(60, 1), engine.trips.map { it.size })
    }

    @Test fun eachRecordGoesByItsOwnPersonAndEachPersonIsAskedAboutOnce() {
        val engine = Trips(roster)
        val records = listOf(
            figuresObj("id" to "h1", "userId" to "sam"), figuresObj("id" to "h2", "userId" to "kim"), figuresObj("id" to "h3"),
            figuresObj("id" to "h4", "operativeId" to "cat"), figuresObj("id" to "h5", "userId" to "sam"), figuresObj("userId" to "sam"),
        )
        assertEquals("not Kim's, nobody's or the catalogue person's, nor the one without an id", setOf("h1", "h5"), removable(engine, records))
        assertEquals("the record without an id is not asked about", 5, engine.asked("leaveDecisionRequester"))
        assertEquals("Sam, Kim and the catalogue person", 3, engine.asked("canDecideLeave"))
    }

    /** A staff list so long that only a few questions fit in a trip still gets every answer, in order. */
    @Test fun aLongStaffListTakesMoreTripsAndGivesTheSameAnswers() {
        val long = roster + (1..400).map { figuresObj("id" to "p$it", "note" to "x".repeat(1_000)) }
        val engine = Trips(long)
        val records = (1..9).map { figuresObj("id" to "h$it", "userId" to if (it % 2 == 0) "kim" else "sam") }
        assertEquals(setOf("h1", "h3", "h5", "h7", "h9"), removable(engine, records, long))
        assertEquals(listOf(2, 2, 2, 2, 1, 1, 1), engine.trips.map { it.size })
    }

    @Test fun noRecordsAskNothing() {
        val engine = Trips(roster)
        assertEquals(emptySet<String>(), removable(engine, emptyList()))
        assertEquals(0, engine.trips.size)
    }

    @Test fun withoutAnAnswerThereIsNoList() {
        val records = listOf(figuresObj("id" to "h1", "userId" to "sam"))
        for (silent in listOf("leaveDecisionRequester", "canDecideLeave")) assertNull(silent, removable(Trips(roster, setOf(silent)), records))
    }
}
