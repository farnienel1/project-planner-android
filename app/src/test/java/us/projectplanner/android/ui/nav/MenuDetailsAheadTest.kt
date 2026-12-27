package us.projectplanner.android.ui.nav

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.MenuDetails
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.ui.endAll

/**
 * Known issue #430: the More rows' counts are read once before the sheet is first opened ([MenuViewModel.openDetails]),
 * so it opens with them, as the iPhone's, whose stores are attached from sign-in. The answers are stand-ins; the real
 * `mainMenuRowDetails` is `MainMenuRulesTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MenuDetailsAheadTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    /** [pages]: the person's `navigationPages`; [tiles]: their `homeQuickActionChoices`. */
    private class Engine(private val pages: List<String>, private val tiles: List<String>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function) }

        private fun answer(function: String): RuleAnswer {
            val value: JsonElement = when (function) {
                "isOrganizationSuperAdmin" -> JsonPrimitive(false)
                "navigationPages" -> JsonArray(pages.map(::JsonPrimitive))
                "MENU_ITEM_LABELS", "NAVIGATION_PAGE_LABELS" -> JsonObject(emptyMap())
                "homeQuickActionChoices" -> JsonArray(tiles.map(::JsonPrimitive))
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    private open class Creator : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
            flowOf(PlannedRows(listOf(StoredDocument("org1", JsonObject(mapOf("creatorUserId" to JsonPrimitive("u1"))))), fromCache = false, failedSources = 0))
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    /** The lists the details are made from: [listened] while somebody collects them. */
    private class Lists {
        val details = MutableStateFlow<MenuDetails>(MenuDetails.Loading)
        var opened = 0
        var listened = false
        val flow: Flow<MenuDetails> = details.onStart { opened++; listened = true }.onCompletion { listened = false }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test", timeZone = "Europe/London",
        permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(mapOf("role" to JsonPrimitive("admin"))),
    )

    /** Known issue #1761: the rules went as the menu was made. "Try again" somewhere else is enough for it too, and a menu that is there is left alone. */
    @Test fun aMenuWithNoAnswerIsAskedAgainOnTryAgainAnywhere() = menuTest {
        val well = Engine(emptyList(), emptyList())
        var asked = 0
        var lost = true
        val engine = object : RulebookEngine by well {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
                asked++
                return if (lost) calls.map { RuleAnswer.NoAnswer("lost") } else well.batch(calls)
            }
        }
        val retries = ReadRetries()
        val model = MenuViewModel(engine, object : Creator() { override val retryAsks = retries.asked }).also(models::add)
        model.open(session)
        assertEquals(MenuState.RulesUnavailable, model.state.value)
        lost = false
        retries.ask()
        assertTrue("got ${model.state.value}", model.state.value is MenuState.Ready)
        val before = asked
        retries.ask()
        assertEquals("asked for nothing", before, asked)
    }

    private val models = mutableListOf<MenuViewModel>()

    private fun menuTest(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        try { body() } finally { endAll(models) }
    }

    private fun menu(engine: Engine, lists: Lists): MenuViewModel {
        val model = MenuViewModel(engine, Creator()).also(models::add)
        model.openDetails(session) { lists.flow }
        model.open(session)
        assertTrue("got ${model.state.value}", model.state.value is MenuState.Ready)
        return model
    }

    /** Fails without the fix: the sheet's first opening found [MenuDetails.Loading], and only then were the lists read. */
    @Test fun moreFindsItsCountsWaitingAndNothingIsListenedToMeanwhile() = menuTest {
        val lists = Lists()
        val model = menu(Engine(emptyList(), listOf("staff-clients")), lists)
        assertEquals("the first page's own questions go first", 0, lists.opened)
        advanceTimeBy(2_001)
        assertTrue(lists.listened)
        lists.details.value = counts
        advanceTimeBy(20_000)
        assertFalse("the lists are let go again", lists.listened)
        assertEquals("and the sheet opens with the counts", counts, model.details.value)
        assertEquals(1, lists.opened)
    }

    @Test fun somebodyWhoseMenuHasNoSuchRowReadsNothing() = menuTest {
        val lists = Lists()
        val model = menu(Engine(emptyList(), emptyList()), lists)
        advanceTimeBy(60_000)
        assertEquals(0, lists.opened)
        assertEquals(MenuDetails.Loading, model.details.value)
    }

    private val counts = MenuDetails.Ready(mapOf("clients" to "2 on file"))
}
