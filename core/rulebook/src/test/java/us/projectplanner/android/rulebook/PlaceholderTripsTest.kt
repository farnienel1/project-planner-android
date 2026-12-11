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

/** `isLegacyPlaceholderDocumentIds` asks in trips of [READ_EACH_PER_TRIP], like the other per-id wrappers. */
class PlaceholderTripsTest {
    /** Answers true for "P" only; records the size of every trip. A canned answer, not the rule. */
    private class TripEngine(private val failAt: Int = -1) : RulebookEngine {
        val trips = mutableListOf<Int>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            val trip = trips.size
            trips += calls.size
            return calls.map { c ->
                if (trip == failAt) RuleAnswer.NoAnswer("canned") else RuleAnswer.Value(JsonPrimitive(c.args[0].jsonPrimitive.content == "P"))
            }
        }
    }

    @Test fun manyIdsGoInTripsAndKeepTheirOrder() = runBlocking<Unit> {
        val ids = List(READ_EACH_PER_TRIP * 2 + 3) { if (it == READ_EACH_PER_TRIP + 1) "P" else "job-$it" }
        val engine = TripEngine()
        val answers = engine.isLegacyPlaceholderDocumentIds(ids)!!
        assertEquals(listOf(READ_EACH_PER_TRIP, READ_EACH_PER_TRIP, 3), engine.trips)
        assertEquals(ids.size, answers.size)
        assertEquals(listOf(READ_EACH_PER_TRIP + 1), answers.indices.filter { answers[it] })
    }

    @Test fun noAnswerInAnyTripIsNoAnswer() = runBlocking<Unit> {
        val ids = List(READ_EACH_PER_TRIP + 1) { "job-$it" }
        assertNull(TripEngine(failAt = 1).isLegacyPlaceholderDocumentIds(ids))
    }

    @Test fun noIdsNeedNoTrip() = runBlocking<Unit> {
        val engine = TripEngine()
        assertEquals(emptyList<Boolean>(), engine.isLegacyPlaceholderDocumentIds(emptyList()))
        assertEquals(emptyList<Int>(), engine.trips)
    }
}
