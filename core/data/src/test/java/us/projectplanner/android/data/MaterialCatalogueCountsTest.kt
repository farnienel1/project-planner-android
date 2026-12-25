package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.MaterialCatalogueCounts
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The catalogue's three figures (`materialCatalogueCounts`, 1.169.0): asked for the whole catalogue, again at the
 * company's midnight, and never in the way of the list. The rule itself is tested on the emulator
 * (core/rulebook MaterialCatalogueRulesTest); here it is a stand-in that only records what it was given.
 */
@OptIn(ExperimentalCoroutinesApi::class) // TestCoroutineScheduler.advanceTimeBy / runCurrent
class MaterialCatalogueCountsTest {
    /** 23:30 on 11 December in London (GMT). */
    private val lateOn11th = 1_797_031_800_000L
    private val session = Session("ada", "ada@test.example", "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private class Catalogue(ids: List<String>, override val retryAsks: Flow<Unit>? = null) : PlannedListener {
        val rows = MutableStateFlow(rowsOf(ids))
        fun rowsOf(ids: List<String>) = PlannedRows(ids.map { StoredDocument(it, JsonObject(emptyMap())) }, fromCache = false, failedSources = 0)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = rows
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    /** What the figures were asked with: the items' keys and the rest of the call. */
    private val asked = mutableListOf<Pair<List<JsonObject>, JsonObject>>()

    private fun text(value: JsonElement) = (value as JsonPrimitive).content

    private fun engine(counts: Boolean = true) = CannedEngine(
        buildMap {
            put("parseMaterialCatalogueDocument") { a ->
                JsonObject(mapOf("id" to a[0], "name" to a[0], "brand" to JsonPrimitive("Prysmian"), "category" to JsonPrimitive("Electrical"), "createdAtMs" to JsonPrimitive(lateOn11th)))
            }
            for (name in listOf("materialSizeText", "materialBrandText", "materialContentText")) put(name) { JsonPrimitive("") }
            put("MATERIAL_ORDER_UNIT_DETAILS") { JsonObject(emptyMap()) }
            put("catalogueRecordFromItem") { a -> a[0] }
            put("rankMaterialRecords") { JsonArray(listOf(JsonObject(mapOf("index" to JsonPrimitive(0))))) }
            put("dayKeyInOrganizationZone") { a -> JsonPrimitive(text(a[0]).take(10)) }
            put("addCalendarDayKeys") { a -> JsonPrimitive(if (text(a[0]) == "2026-12-11") "2026-12-12" else "2026-12-13") }
            put("organizationDayStartMs") { a -> JsonPrimitive(if (text(a[0]) == "2026-12-12") 1_797_033_600_000L else 1_797_120_000_000L) }
            if (counts) put("materialCatalogueCounts") { a ->
                val items = (a[0] as JsonArray).map { it as JsonObject }
                asked += items to a[1] as JsonObject
                val today = if (text((a[1] as JsonObject).getValue("nowMs")).toLong() < 1_797_033_600_000L) items.size else 0
                JsonObject(mapOf("brands" to JsonPrimitive(1), "categories" to JsonPrimitive(1), "addedToday" to JsonPrimitive(today)))
            }
        },
    )

    private fun TestScope.data(engine: CannedEngine, listener: PlannedListener, withCounts: Boolean = true) =
        MaterialCatalogueData(engine, listener, session, backgroundScope, withCounts) { lateOn11th + testScheduler.currentTime }

    private fun figures(state: ReadState<MaterialCatalogue>?) = (state as ReadState.Ready).value.counts

    @Test fun addedTodayTurnsOverAtTheCompanysMidnight() = runTest {
        val seen = mutableListOf<ReadState<MaterialCatalogue>>()
        data(engine(), Catalogue(listOf("a", "b"))).state("").onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(Answered(MaterialCatalogueCounts(1, 1, 2)), figures(seen.last()))
        assertEquals(setOf("brand", "category", "createdAtMs"), asked.single().first.flatMap { it.keys }.toSet())
        assertEquals("Europe/London", text(asked.single().second.getValue("timeZone")))

        advanceTimeBy(29 * 60_000L)
        runCurrent()
        assertEquals("not before midnight", 1, asked.size)
        advanceTimeBy(2 * 60_000L)
        runCurrent()
        assertEquals(Answered(MaterialCatalogueCounts(1, 1, 0)), figures(seen.last()))
    }

    /** A search shows fewer items; the figures stay the whole catalogue's, and are not counted again for each letter. */
    @Test fun aSearchKeepsTheWholeCataloguesFigures() = runTest {
        val data = data(engine(), Catalogue(listOf("a", "b")))
        val seen = mutableListOf<ReadState<MaterialCatalogue>>()
        data.state("").launchIn(backgroundScope)
        data.state("a").onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(1, (seen.last() as ReadState.Ready).value.matches?.size)
        assertEquals(Answered(MaterialCatalogueCounts(1, 1, 2)), figures(seen.last()))
        assertEquals(1, asked.size)
    }

    @Test fun anItemAddedCountsAtOnce() = runTest {
        val listener = Catalogue(listOf("a"))
        val seen = mutableListOf<ReadState<MaterialCatalogue>>()
        data(engine(), listener).state("").onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        listener.rows.value = listener.rowsOf(listOf("a", "b", "c"))
        runCurrent()
        assertEquals(3, figures(seen.last())?.value?.addedToday)
    }

    @Test fun noAnswerForTheFiguresKeepsTheList() = runTest {
        val seen = mutableListOf<ReadState<MaterialCatalogue>>()
        data(engine(counts = false), Catalogue(listOf("a", "b"))).state("").onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(listOf("a", "b"), (seen.last() as ReadState.Ready).value.items.map { text(it.row.getValue("id")) })
        assertEquals(Answered(null), figures(seen.last()))
    }

    /** The pages that only look items up do not ask for the figures. */
    @Test fun otherPagesDoNotCount() = runTest {
        val seen = mutableListOf<ReadState<MaterialCatalogue>>()
        data(engine(), Catalogue(listOf("a")), withCounts = false).state("").onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        assertNull(figures(seen.last()))
        assertEquals(emptyList<Any>(), asked)
    }

    /** Known issue #792: Try again on the figures counts them again; the list stays and is not read again. */
    @Test fun tryAgainCountsTheFiguresAgain() = runTest {
        val retries = ReadRetries()
        val listener = Catalogue(listOf("a", "b"), retries.asked)
        val rules = Quiet(engine())
        val seen = mutableListOf<ReadState<MaterialCatalogue>>()
        MaterialCatalogueData(rules, listener, session, backgroundScope, withCounts = true) { lateOn11th + testScheduler.currentTime }
            .state("").onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(Answered(null), figures(seen.last()))
        rules.answers = true
        retries.askAndWait()
        runCurrent()
        assertEquals(Answered(MaterialCatalogueCounts(1, 1, 2)), figures(seen.last()))
        assertEquals(1, asked.size)
        // They are there: another Try again does not count again.
        retries.askAndWait()
        runCurrent()
        assertEquals(1, asked.size)
    }

    /** [rules] with no answer for the figures until [answers]. */
    private class Quiet(private val rules: RulebookEngine) : RulebookEngine by rules {
        var answers = false
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (function == "materialCatalogueCounts" && !answers) RuleAnswer.NoAnswer(function) else rules.call(function, args, memo)
    }
}
