package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
@OptIn(ExperimentalCoroutinesApi::class)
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
            if (function == "MATERIAL_STATUS_LABELS") return RuleAnswer.Value(statusLabels)
            if (function == "tidyUkPostcodesInText") tidied[args.single().jsonPrimitive.content]?.let { return RuleAnswer.Value(JsonPrimitive(it)) }
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private companion object {
        /** `MATERIAL_STATUS_LABELS`, as the rulebook gives it (1.176.0); `MaterialsRulesTest` asks the real one. */
        val statusLabels = Json.parseToJsonElement("""{"draft":"Draft","sentForQuote":"Sent for quote","ordered":"Ordered"}""")
        /** `tidyUkPostcodesInText`, as the rulebook answers it; `JobEditRulesTest` asks the real one. */
        val tidied = mapOf("1 High Street" to "1 High Street", "1 High St, London sw1x9hr" to "1 High St, London SW1X 9HR")
    }

    private fun engine(silent: Set<String> = emptySet()) = Canned(rows("calls"), silent)

    private fun live(items: List<JsonObject>, fromCache: Boolean = false, failed: Int = 0) = Live.Rows(items, fromCache, failed)

    private fun sources(
        jobs: Live? = live(rows("jobs")),
        orgDoc: Live = live(listOf(org("ie"))),
        lines: Live = live(rows("lines")),
    ) = MaterialSendListData.Sources(jobs, lines, live(rows("wholesalers")), orgDoc)

    private val delivery = "2026-12-11T08:00:00.000Z"

    @Test fun theDaysLinesInTheReadersOrderWithTheJobAndCountry() = runTest {
        val state = MaterialSendListData.assemble(engine(), sources(), "j1", "2026-12-10", delivery) as ReadState.Ready
        val list = state.value
        assertEquals("P-104", list.jobNumber)
        assertEquals("Acme House", list.siteName)
        assertEquals("1 High Street", list.siteAddress)
        // m3 is another day. The order is the reader's (iOS passes the lines unsorted; m2 was added later but stays
        // second), and the wholesalers keep the query's order (iOS `loadWholesalers` does not sort): P79 (d).
        assertEquals(listOf("m1", "m2"), list.lines.map { it.text("id") })
        assertEquals(listOf("zeta Supplies", "Alpha Wholesale"), list.wholesalers.map { it.text("name") })
        assertEquals("IE", list.countryCode)
        assertEquals(delivery, list.deliveryAt)
        assertEquals("the rulebook's words for a line's status", mapOf("draft" to "Draft", "sentForQuote" to "Sent for quote", "ordered" to "Ordered"), list.statusLabels)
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

    /** The page shows the postcode tidied (iOS `displaySiteAddress`); what is sent keeps the stored address. No answer: no guess. */
    @Test fun theAddressIsTidiedForThePageAndKeptAsStored() = runTest {
        val jobs = live(rows("jobs").map { JsonObject(it + ("siteAddress" to JsonPrimitive("1 High St, London sw1x9hr"))) })
        val list = (MaterialSendListData.assemble(engine(), sources(jobs = jobs), "j1", "2026-12-10", delivery) as ReadState.Ready).value
        assertEquals("1 High St, London sw1x9hr", list.siteAddress)
        assertEquals("1 High St, London SW1X 9HR", list.siteAddressShown)
        val silent = engine(setOf("tidyUkPostcodesInText"))
        assertEquals(ReadState.RulesUnavailable, MaterialSendListData.assemble(silent, sources(), "j1", "2026-12-10", delivery))
        val noJob = MaterialSendListData.assemble(silent, sources(), "other", "2026-12-10", delivery) as ReadState.Ready
        assertEquals("no address, nothing to ask", "", noJob.value.siteAddressShown)
    }

    /** P782, known issue #820: the day is the reader's `dayKey`, also for a line with no `date`; one with no day at all is on none. */
    @Test fun aLineStoredWithoutADayIsOnTheReadersDay() = runTest {
        val line = rows("lines").first()
        val added = JsonObject(line + mapOf("id" to JsonPrimitive("m-added"), "dateMs" to JsonNull, "dayKey" to JsonPrimitive("2026-12-10")))
        val none = JsonObject(line + mapOf("id" to JsonPrimitive("m-none"), "dateMs" to JsonNull, "addedAtMs" to JsonNull, "dayKey" to JsonNull))
        val state = MaterialSendListData.assemble(engine(), sources(lines = live(listOf(added, none))), "j1", "2026-12-10", delivery) as ReadState.Ready
        assertEquals(listOf("m-added"), state.value.lines.map { it.text("id") })
    }

    @Test fun waitsForEverySource() = runTest {
        assertEquals(ReadState.Loading, MaterialSendListData.assemble(engine(), sources(jobs = null), "j1", "2026-12-10", delivery))
        assertEquals(ReadState.Loading, MaterialSendListData.assemble(engine(), sources(orgDoc = live(emptyList(), fromCache = true)), "j1", "2026-12-10", delivery))
    }

    @Test fun noAnswerOrNoOrganisationIsRulesUnavailable() = runTest {
        assertEquals(ReadState.RulesUnavailable, MaterialSendListData.assemble(engine(setOf("parseCompanyDetails")), sources(), "j1", "2026-12-10", delivery))
        assertEquals("no words of its own", ReadState.RulesUnavailable, MaterialSendListData.assemble(engine(setOf("MATERIAL_STATUS_LABELS")), sources(), "j1", "2026-12-10", delivery))
        assertEquals(ReadState.RulesUnavailable, MaterialSendListData.assemble(engine(), sources(lines = Live.RulesUnavailable), "j1", "2026-12-10", delivery))
        assertEquals(ReadState.RulesUnavailable, MaterialSendListData.assemble(engine(), sources(orgDoc = live(emptyList())), "j1", "2026-12-10", delivery))
    }

    @Test fun noDeliveryAnswerThenTryAgainReachesReady() = runTest {
        val retries = MutableStateFlow(0)
        var asked = 0
        val states = mutableListOf<ReadState<MaterialSendList>>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            MaterialSendListData.stateOf(
                flowOf(sources()), retries,
                delivery = { asked++; if (asked == 1) null else delivery },
            ) { s, d -> MaterialSendListData.assemble(engine(), s, "j1", "2026-12-10", d) }.toList(states)
        }
        assertEquals(listOf<ReadState<MaterialSendList>>(ReadState.RulesUnavailable), states)
        retries.value = 1
        assertEquals(2, states.size)
        assertEquals(delivery, (states.last() as ReadState.Ready).value.deliveryAt)
        job.cancel()
    }

    @Test fun aFailedSourceIsCounted() = runTest {
        val state = MaterialSendListData.assemble(engine(), sources(lines = live(rows("lines"), failed = 1)), "j1", "2026-12-10", delivery) as ReadState.Ready
        assertEquals(1, state.failedSources)
    }

    /** The page's ticks wait for the server's lines: the phone's own copy may miss some, and so may a read that failed. */
    @Test fun theLinesAreReadOnceTheServerHasAnsweredThem() = runTest {
        suspend fun read(lines: Live) =
            (MaterialSendListData.assemble(engine(), sources(lines = lines), "j1", "2026-12-10", delivery) as ReadState.Ready).value.linesRead
        assertEquals(true, read(live(rows("lines"))))
        assertEquals(false, read(Live.Rows(rows("lines"), fromCache = true, failedSources = 0, serverAnswered = false)))
        assertEquals(false, read(Live.Rows(rows("lines"), fromCache = true, failedSources = 1, serverAnswered = true)))
        assertEquals("a line of their own on its way to the server", true, read(Live.Rows(rows("lines"), fromCache = true, failedSources = 0, serverAnswered = true)))
    }
}
