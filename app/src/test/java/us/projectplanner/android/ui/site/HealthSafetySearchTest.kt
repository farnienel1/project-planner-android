package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsOtherView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState
import java.io.File

/**
 * The search boxes over a job's RAMS and Other H&S documents (parity A54, iOS `ramsSearchText` / `otherSearchText`). Which
 * documents match is the contract's own sample of `healthSafetyDocumentSearch` for the same documents and text; the real
 * rule is tested on the emulator (core/rulebook `HealthSafetySearchRulesTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HealthSafetySearchTest {
    private inner class Canned(var silent: Set<String> = emptySet()) : RulebookEngine {
        var hold: CompletableDeferred<Unit>? = null
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private suspend fun answer(function: String, args: JsonArray): RuleAnswer = when (function) {
            in silent -> RuleAnswer.NoAnswer("silent: $function")
            "HEALTH_SAFETY_DOCUMENT_SEARCH_COPY" -> RuleAnswer.Value(COPY)
            "healthSafetyDocumentSearch" -> {
                hold?.await()
                RuleAnswer.Value(sampled(args.single().jsonObject))
            }
            else -> RuleAnswer.NoAnswer("not canned: $function")
        }
    }

    /** The contract's answer for this kind, text and these documents, in the ids the call gave them. */
    private fun sampled(input: JsonObject): JsonElement {
        fun said(row: JsonElement) = listOf("title", "trade", "status", "category", "fileName").map { row.jsonObject[it] ?: "none" }
        val given = input["documents"]!!.jsonArray
        val sample = contract.single { call ->
            val asked = call["input"]!!.jsonObject
            asked["kind"] == input["kind"] && asked["search"] == input["search"] && asked["documents"]!!.jsonArray.map(::said) == given.map(::said)
        }
        val ids = sample["input"]!!.jsonObject["documents"]!!.jsonArray.map { it.jsonObject["id"] }
        return JsonArray(sample["expected"]!!.jsonArray.map { given[ids.indexOf(it)].jsonObject["id"]!! })
    }

    private val hot = HsRamsView("R-1", "Hot works", "Plumbing", "1", "active", null, null, "weld.pdf", null, active = true)
    private val height = HsRamsView("R-2", "Working at height", "General", "2", "superseded", null, null, null, null, active = false)
    private val sheet = HsOtherView("O-1", "COSHH sheet", null, "site_wide", null, null, "Glue.PDF", null)
    private val permit = HsOtherView("O-2", "Permit", "Electrical", "trade", null, null, null, null)
    private val page = MutableStateFlow(HealthSafetyPage(SiteJob("p1", "projects", "P1", "High Street"), false, emptyList(), listOf(hot, height), listOf(sheet, permit)))

    private fun TestScope.search(engine: Canned = Canned()): HealthSafetySearch {
        val search = HealthSafetySearch(engine, page, backgroundScope)
        backgroundScope.launch { search.rams.collect {} }
        backgroundScope.launch { search.others.collect {} }
        return search
    }

    private fun <T> StateFlow<HsSearchAnswer<T>>.found(): List<T> = (value.found as PageState.Ready).value

    @Test fun nothingTypedShowsEveryDocumentUnderTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val search = search()
        assertEquals(listOf(hot, height), search.rams.found())
        assertEquals(listOf(sheet, permit), search.others.found())
        assertEquals("Search RAMS…", search.rams.value.words!!.placeholder)
        assertEquals("Search other documents…", search.others.value.words!!.placeholder)
    }

    @Test fun whatIsTypedIsAskedAsItIsAndEachListHasItsOwn() = runTest(UnconfinedTestDispatcher()) {
        val search = search()
        search.searchRams(" HOT ")
        assertEquals(" HOT ", search.ramsText.value)
        assertEquals(listOf(hot), search.rams.found())
        assertEquals("the other list is not searched", listOf(sheet, permit), search.others.found())
        search.searchRams("SUPERSEDED")
        assertEquals("a RAMS by its status", listOf(height), search.rams.found())
        search.searchOthers("site_wide")
        assertEquals("a document by its category as stored", listOf(sheet), search.others.found())
        search.searchOthers("zzz")
        assertEquals(emptyList<HsOtherView>(), search.others.found())
        search.clear()
        assertEquals("" to "", search.ramsText.value to search.otherText.value)
        assertEquals(listOf(hot, height) to listOf(sheet, permit), search.rams.found() to search.others.found())
    }

    /** The reader does not dedupe ids: only the row that matches is shown. */
    @Test fun twoRowsWithOneIdMatchEachForItself() = runTest(UnconfinedTestDispatcher()) {
        page.value = page.value.copy(rams = listOf(hot, height.copy(id = "R-1")))
        val search = search()
        search.searchRams("SUPERSEDED")
        assertEquals(listOf(height.copy(id = "R-1")), search.rams.found())
    }

    @Test fun theLastAnswerStaysUntilTheNextOneIsHere() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val search = search(engine)
        val hold = CompletableDeferred<Unit>()
        engine.hold = hold
        search.searchRams("weld")
        assertEquals("the letters are in the box at once", "weld", search.ramsText.value)
        assertEquals(listOf(hot, height), search.rams.found())
        hold.complete(Unit)
        assertEquals(listOf(hot), search.rams.found())
    }

    @Test fun noAnswerIsNeverTheWholeList() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val search = search(engine)
        engine.silent = setOf("healthSafetyDocumentSearch")
        search.searchRams("weld")
        assertEquals(PageState.RulesUnavailable, search.rams.value.found)
        assertEquals("the box stays, to try again", "Search RAMS…", search.rams.value.words!!.placeholder)
        engine.silent = emptySet()
        search.searchRams("plumb")
        assertEquals(listOf(hot), search.rams.found())
        engine.silent = setOf("HEALTH_SAFETY_DOCUMENT_SEARCH_COPY")
        search.searchRams("weld")
        assertNull(search.rams.value.words)
        assertEquals(PageState.RulesUnavailable, search.rams.value.found)
    }

    private companion object {
        val contract: List<JsonObject> by lazy {
            Json.parseToJsonElement(File("../core/rulebook/src/androidTest/assets/CrossPlatformContract.json").readText())
                .jsonObject["ruleCalls"]!!.jsonArray.map { it.jsonObject }
                .filter { it["function"]!!.jsonPrimitive.content == "healthSafetyDocumentSearch" }
        }

        /** `HEALTH_SAFETY_DOCUMENT_SEARCH_COPY` as packed (core/rulebook `HealthSafetySearchRulesTest` reads the real one). */
        val COPY: JsonElement = JsonObject(
            mapOf("rams" to Triple("Search RAMS…", "No matching RAMS", "Try a different title, trade, or file name."), "other" to Triple("Search other documents…", "No matching documents", "Try a different title, trade, or file name."))
                .mapValues { (_, words) -> JsonObject(mapOf("placeholder" to JsonPrimitive(words.first), "emptyTitle" to JsonPrimitive(words.second), "emptyMessage" to JsonPrimitive(words.third))) },
        )
    }
}
