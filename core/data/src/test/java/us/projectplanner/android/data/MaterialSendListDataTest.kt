package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text

/**
 * The Send list's data (parity A49) from its sources. `material-send-list-canned.json` was produced by running the packed
 * `canonical-business.js` 1.122.2 with node: the job, lines and wholesalers are the rulebook readers' own rows, and each
 * call is a function, its exact arguments and the answer (`parseCompanyDetails`). Nothing here decides a rule: the
 * tests check the day's lines are the reader's `dayKey` ones, the order is display order only, the country is the
 * company parser's, and a missing answer is "Couldn't load the rules — try again".
 */
class MaterialSendListDataTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-send-list-canned.json")!!.readText()).jsonObject

    private fun rows(name: String) = canned[name]!!.jsonArray.map { it.jsonObject }
    private fun org(name: String) = canned["organizations"]!!.jsonObject[name]!!.jsonObject

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private fun engine(silent: Set<String> = emptySet()) = Canned(rows("calls"), silent)

    private fun live(items: List<JsonObject>, fromCache: Boolean = false, failed: Int = 0) = Live.Rows(items, fromCache, failed)

    private fun sources(
        jobs: Live? = live(rows("jobs")),
        orgDoc: Live = live(listOf(org("ie"))),
        lines: Live = live(rows("lines")),
    ) = MaterialSendListData.Sources(jobs, lines, live(rows("wholesalers")), orgDoc)

    private val delivery = "2026-12-11T08:00:00.000Z"

    @Test fun theDaysLinesNewestFirstWithTheJobAndCountry() = runTest {
        val state = MaterialSendListData.assemble(engine(), sources(), "j1", "2026-12-10", delivery) as ReadState.Ready
        val list = state.value
        assertEquals("P-104", list.jobNumber)
        assertEquals("Acme House", list.siteName)
        assertEquals("1 High Street", list.siteAddress)
        // m3 is another day; m2 was added after m1.
        assertEquals(listOf("m2", "m1"), list.lines.map { it.text("id") })
        assertEquals(listOf("Alpha Wholesale", "zeta Supplies"), list.wholesalers.map { it.text("name") })
        assertEquals("IE", list.countryCode)
        assertEquals(delivery, list.deliveryAt)
    }

    @Test fun noStoredCountryIsTheParsersDefault() = runTest {
        val state = MaterialSendListData.assemble(engine(), sources(orgDoc = live(listOf(org("none")))), "j1", "2026-12-10", delivery) as ReadState.Ready
        assertEquals("GB", state.value.countryCode)
    }

    @Test fun aJobOutsideThePersonsListsIsBare() = runTest {
        val state = MaterialSendListData.assemble(engine(), sources(), "other", "2026-12-10", delivery) as ReadState.Ready
        assertEquals("", state.value.jobNumber)
        assertEquals("", state.value.siteAddress)
    }

    @Test fun waitsForEverySource() = runTest {
        assertEquals(ReadState.Loading, MaterialSendListData.assemble(engine(), sources(jobs = null), "j1", "2026-12-10", delivery))
        assertEquals(ReadState.Loading, MaterialSendListData.assemble(engine(), sources(orgDoc = live(emptyList(), fromCache = true)), "j1", "2026-12-10", delivery))
    }

    @Test fun noAnswerOrNoOrganisationIsRulesUnavailable() = runTest {
        assertEquals(ReadState.RulesUnavailable, MaterialSendListData.assemble(engine(setOf("parseCompanyDetails")), sources(), "j1", "2026-12-10", delivery))
        assertEquals(ReadState.RulesUnavailable, MaterialSendListData.assemble(engine(), sources(lines = Live.RulesUnavailable), "j1", "2026-12-10", delivery))
        assertEquals(ReadState.RulesUnavailable, MaterialSendListData.assemble(engine(), sources(orgDoc = live(emptyList())), "j1", "2026-12-10", delivery))
    }

    @Test fun aFailedSourceIsCounted() = runTest {
        val state = MaterialSendListData.assemble(engine(), sources(lines = live(rows("lines"), failed = 1)), "j1", "2026-12-10", delivery) as ReadState.Ready
        assertEquals(1, state.failedSources)
    }
}
