package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Known issue #13: a Projects / Small works list update asks the rulebook only for the cards and tabs whose inputs
 * changed (iOS `WorksListScreenCache`). The engine is a stand-in that counts trips and calls and gives canned answers
 * carrying the job's id, so a kept answer can be told from a fresh one; nothing here is a business rule.
 */
class WorksListAnswerCacheTest {
    private class CountingEngine : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        var trips = 0
        val calls = mutableListOf<RuleCall>()
        /** Functions that have no answer (the engine threw or timed out). */
        val failing = mutableSetOf<String>()
        /** Bumped to tell answers asked later from kept ones. */
        var stamp = 1

        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            batch(listOf(RuleCall(function, args))).single()

        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips++
            this.calls += calls
            return calls.map { c ->
                if (c.function in failing) return@map RuleAnswer.NoAnswer("failing: ${c.function}")
                val answer: JsonElement = when (c.function) {
                    "worksCards" -> JsonArray(jobIds(c).map { id ->
                        JsonObject(mapOf(
                            "status" to JsonPrimitive("status-$id-$stamp"),
                            "progress" to JsonPrimitive(stamp),
                            "deadline" to JsonObject(mapOf("label" to JsonPrimitive("days-$id-$stamp"), "tone" to JsonPrimitive("ok"))),
                            "type" to JsonObject(mapOf("label" to JsonPrimitive("type-$id-$stamp"), "swatch" to JsonPrimitive("proj"))),
                            "managerName" to JsonPrimitive("manager-$id-$stamp"),
                        ))
                    })
                    "worksTabCounts" -> JsonObject(mapOf("all" to JsonPrimitive((c.args[0] as JsonArray).size)))
                    "worksInTab" -> c.args[0]
                    else -> return@map RuleAnswer.NoAnswer("not canned: ${c.function}")
                }
                RuleAnswer.Value(answer)
            }
        }

        fun reset() {
            trips = 0
            calls.clear()
        }

        private fun jobIds(call: RuleCall): List<String> =
            ((call.args[0] as JsonObject)["jobs"] as JsonArray).map { ((it as JsonObject)["id"] as JsonPrimitive).content }

        /** The jobs whose card was asked for, in every call. */
        fun cardsAsked(): List<String> = calls.filter { it.function == "worksCards" }.flatMap(::jobIds)
    }

    private fun job(id: String, vararg extra: Pair<String, String>) =
        JsonObject(mapOf("id" to JsonPrimitive(id)) + extra.map { (k, v) -> k to JsonPrimitive(v) })

    private val jobs = (1..200).map { job("job-$it", "siteName" to "Site $it") }
    private val roster = jobManagerRoster(listOf(JsonObject(mapOf("id" to JsonPrimitive("m1")))), emptyList(), "org-1")
    private val today = "2026-12-12T09:00:00.000Z"
    private val tomorrow = "2026-12-13T00:00:00.000Z"
    private val zone = "Europe/London"

    @Test fun aChangeToOneJobAsksOnlyThatJobsCard() = runTest {
        val engine = CountingEngine()
        val cache = WorksListAnswerCache()
        val first = engine.worksCards(jobs, today, zone, roster, cache)!!
        assertEquals("the whole list in one call", 1, engine.calls.size)
        engine.reset()
        engine.stamp = 2

        // A booking or edit that changes job-7's row: only its card's inputs changed.
        val changed = jobs.map { if (it == jobs[6]) job("job-7", "siteName" to "Site 7", "endDate" to "2027-01-31") else it }
        val second = engine.worksCards(changed, today, zone, roster, cache)!!

        assertEquals(listOf("job-7"), engine.cardsAsked())
        assertEquals(1, engine.calls.size)
        assertEquals(1, engine.trips)
        assertEquals("status-job-7-2", second[6].status)
        assertEquals(first.filterIndexed { i, _ -> i != 6 }, second.filterIndexed { i, _ -> i != 6 })
        assertEquals(200, cache.cardsKept())
    }

    @Test fun aNewlyVisibleJobAsksOnlyItsCard() = runTest {
        val engine = CountingEngine()
        val cache = WorksListAnswerCache()
        engine.worksCards(jobs, today, zone, roster, cache)!!
        engine.reset()

        // A new booking puts job-201 on an operative's list.
        engine.worksCards(jobs + job("job-201"), today, zone, roster, cache)!!

        assertEquals(listOf("job-201"), engine.cardsAsked())
    }

    @Test fun theSameInputsMakeNoTrip() = runTest {
        val engine = CountingEngine()
        val cache = WorksListAnswerCache()
        val first = engine.worksCards(jobs, today, zone, roster, cache)!!
        val firstTabs = engine.worksTabs(jobs, today, zone, cache)!!
        engine.reset()

        // Equal but newly built rows and roster (a listener re-delivered the same documents).
        val again = jobs.map { JsonObject(it.toMap()) }
        val sameRoster = jobManagerRoster(listOf(JsonObject(mapOf("id" to JsonPrimitive("m1")))), emptyList(), "org-1")
        assertEquals(first, engine.worksCards(again, today, zone, sameRoster, cache))
        assertEquals(firstTabs, engine.worksTabs(again, today, zone, cache))
        assertEquals(0, engine.trips)
    }

    @Test fun theOrganisationsMidnightAsksTheDatedAnswersAgain() = runTest {
        val engine = CountingEngine()
        val cache = WorksListAnswerCache()
        engine.worksCards(jobs, today, zone, roster, cache)!!
        engine.worksTabs(jobs, today, zone, cache)!!
        engine.reset()
        engine.stamp = 2

        val next = engine.worksCards(jobs, tomorrow, zone, roster, cache)!!
        engine.worksTabs(jobs, tomorrow, zone, cache)!!

        // Status, ring and days chip read the day: every card is asked again, in one call with the new moment.
        assertEquals(200, engine.cardsAsked().size)
        assertEquals(listOf(tomorrow), engine.calls.filter { it.function == "worksCards" }.map { ((it.args[0] as JsonObject)["now"] as JsonPrimitive).content })
        assertEquals("status-job-1-2", next[0].status)
        // The tabs move at midnight too.
        assertEquals(1, engine.calls.count { it.function == "worksTabCounts" })
        assertEquals(3, engine.calls.count { it.function == "worksInTab" })
    }

    @Test fun anotherRosterAsksTheCardsAgain() = runTest {
        val engine = CountingEngine()
        val cache = WorksListAnswerCache()
        engine.worksCards(jobs, today, zone, roster, cache)!!
        engine.reset()

        val renamed = jobManagerRoster(listOf(JsonObject(mapOf("id" to JsonPrimitive("m1"), "name" to JsonPrimitive("Bo")))), emptyList(), "org-1")
        engine.worksCards(jobs, today, zone, renamed, cache)!!

        assertEquals(200, engine.cardsAsked().size)
        assertEquals("in one call, with the new roster", listOf(renamed), engine.calls.map { (it.args[0] as JsonObject)["roster"] })
    }

    @Test fun anotherOrganisationOrSignOutStartsEmpty() = runTest {
        val engine = CountingEngine()
        val cache = WorksListAnswerCache()
        cache.openOrganization("org-1")
        engine.worksCards(jobs, today, zone, roster, cache)!!
        engine.worksTabs(jobs, today, zone, cache)!!
        cache.openOrganization("org-1")
        assertEquals(200, cache.cardsKept())
        engine.reset()

        cache.openOrganization("org-2")
        assertEquals(0, cache.cardsKept())
        assertEquals(0, cache.tabListsKept())
        engine.worksCards(jobs, today, zone, roster, cache)!!
        engine.worksTabs(jobs, today, zone, cache)!!
        assertEquals(200, engine.cardsAsked().size)
        assertEquals(1, engine.calls.count { it.function == "worksTabCounts" })

        cache.clear()
        assertEquals(0, cache.cardsKept())
        assertEquals(0, cache.tabListsKept())
    }

    @Test fun aMissingAnswerFailsTheListAsBeforeAndKeepsNothingNew() = runTest {
        val engine = CountingEngine()
        val cache = WorksListAnswerCache()
        engine.worksCards(jobs, today, zone, roster, cache)!!
        engine.reset()

        val changed = jobs.map { if (it == jobs[6]) job("job-7", "endDate" to "2027-01-31") else it }
        engine.failing += "worksCards"
        assertNull(engine.worksCards(changed, today, zone, roster, cache))
        // Without a cache the same failure gives the same answer: no list.
        assertNull(engine.worksCards(changed, today, zone, roster))

        // Answered again later: only the changed card is asked, and its answer is the rulebook's.
        engine.failing.clear()
        engine.reset()
        engine.stamp = 3
        val after = engine.worksCards(changed, today, zone, roster, cache)
        assertNotNull(after)
        assertEquals(listOf("job-7"), engine.cardsAsked())
        assertEquals("days-job-7-3", after!![6].deadlineLabel)

        engine.failing += "worksInTab"
        assertNull(engine.worksTabs(changed, today, zone, cache))
        assertEquals(0, cache.tabListsKept())
    }

    @Test fun noCacheAsksEveryCardAsBefore() = runTest {
        val engine = CountingEngine()
        engine.worksCards(jobs, today, zone, roster)!!
        engine.worksCards(jobs, today, zone, roster)!!
        assertEquals(400, engine.cardsAsked().size)
    }

    @Test fun theCacheHoldsOnlyTheLastListAndAFewTabLists() = runTest {
        val engine = CountingEngine()
        val cache = WorksListAnswerCache(tabLists = 2)
        engine.worksCards(jobs, today, zone, roster, cache)!!
        engine.worksCards(jobs.take(10), today, zone, roster, cache)!!
        assertEquals(10, cache.cardsKept())
        (1..5).forEach { n -> engine.worksTabs(jobs.take(n), today, zone, cache)!! }
        assertEquals(2, cache.tabListsKept())
    }
}
