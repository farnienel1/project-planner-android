package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * [ScheduleSources.rowsWithIds], [ScheduleSources.rowsOf] and [ScheduleSources.occupying] find exactly what asking row by row
 * ([ScheduleSources.sameId], [ScheduleSources.idIn]) finds, in one trip. The ids' rule is a stand-in in the packed rule's shape;
 * the real one runs in `ScheduleRulesTest`.
 */
class ScheduleSourcesIdsTest {
    private class Engine : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        var silent = false
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            return calls.map { c ->
                val asked = (c.args[0] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()
                when {
                    silent -> RuleAnswer.NoAnswer("silent")
                    c.function == "normalizeDocumentId" -> RuleAnswer.Value(JsonPrimitive(asked.trim().lowercase()))
                    c.function == "bookingOccupiesDay" -> RuleAnswer.Value(JsonPrimitive(asked == "Confirmed"))
                    else -> RuleAnswer.NoAnswer("not canned: ${c.function}")
                }
            }
        }
    }

    private object Nothing : PlannedListener {
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = none
        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String) = none
    }

    private val engine = Engine()
    private val session = Session("u1", null, "o1", "TEST", "UTC", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private fun TestScope.sources() = ScheduleSources(
        engine, OrganizationData(engine, Nothing, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 0L }), Nothing, session, backgroundScope, { 0L },
    )

    private fun row(id: String?, at: Int) = JsonObject(mapOf("id" to (id?.let(::JsonPrimitive) ?: JsonNull), "at" to JsonPrimitive(at)))
    private val rows = listOf("other", null, " ", "Job-7", "job-7", "JOB-8 ", "last").mapIndexed { at, id -> row(id, at) }
    private val asked = listOf("job-7", "JOB-7", "job-8", "gone", "", " ", "other")

    @Test fun theSameRowAsAskingOneByOne() = runTest {
        val sources = sources()
        val oneByOne = asked.associateWith { id -> rows.firstOrNull { sources.sameId((it["id"] as? JsonPrimitive)?.takeUnless { p -> p is JsonNull }?.content, id)!! } }
        val alone = engine.trips.size
        engine.trips.clear()
        val found = sources.rowsWithIds(rows, asked)!!
        for (id in asked) assertSame("\"$id\"", oneByOne[id], found[id])
        assertEquals(1, engine.trips.size)
        check(alone > 20) { alone }
        // The page worked out again: nothing is asked again.
        assertEquals(found, sources.rowsWithIds(rows, asked))
        assertEquals(1, engine.trips.size)
    }

    @Test fun theRowsOfOnePersonAreTheSameToo() = runTest {
        val sources = sources()
        val oneByOne = rows.filter { sources.idIn((it["id"] as? JsonPrimitive)?.takeUnless { p -> p is JsonNull }?.content, asked)!! }
        assertEquals(oneByOne, sources.rowsOf(rows, "id", asked))
        assertEquals(emptyList<JsonObject>(), sources.rowsOf(rows, "id", emptyList()))
        assertEquals(emptyList<JsonObject>(), sources.rowsOf(rows, "id", listOf(" ")))
    }

    /** A long list is asked about no further than the last row looked for. */
    @Test fun aLongListStopsAtTheLastRowLookedFor() = runTest {
        val long = (1..1_000).map { row("job-$it", it) }
        val sources = sources()
        assertEquals(mapOf("job-3" to long[2]), sources.rowsWithIds(long, listOf("job-3")))
        assertEquals(1, engine.trips.size)
        assertEquals(mapOf("job-600" to long[599]), sources.rowsWithIds(long, listOf("job-600")))
        assertEquals("the first 250 are known", 1 + 2 + 1, engine.trips.size)
    }

    @Test fun eachStatusIsAskedAboutOnce() = runTest {
        val week = (1..100).map { JsonObject(mapOf("at" to JsonPrimitive(it), "status" to JsonPrimitive(if (it % 10 == 0) "Cancelled" else "Confirmed"))) } + JsonObject(mapOf("at" to JsonPrimitive(0)))
        assertEquals((1..100).filter { it % 10 != 0 }, sources().occupying(week)!!.map { (it["at"] as JsonPrimitive).content.toInt() })
        assertEquals(listOf(3), engine.trips.map { it.size })
    }

    @Test fun noAnswerIsNeverNoRow() = runTest {
        val sources = sources()
        engine.silent = true
        assertNull(sources.rowsWithIds(rows, asked))
        assertNull(sources.rowsOf(rows, "id", asked))
        assertNull(sources.occupying(rows))
        // It is not kept either.
        engine.silent = false
        assertSame(rows[3], sources.rowsWithIds(rows, asked)!!["job-7"])
        // Nothing to look for, or nowhere to look: nothing is asked.
        engine.silent = true
        assertEquals(emptyMap<String, JsonObject>(), sources.rowsWithIds(rows, emptyList()))
        assertEquals(emptyMap<String, JsonObject>(), sources.rowsWithIds(emptyList(), asked))
    }
}
