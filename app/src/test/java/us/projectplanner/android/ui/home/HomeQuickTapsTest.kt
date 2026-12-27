package us.projectplanner.android.ui.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.schedule.LateRulebook

/** Known issue #1718: quick taps on Home's own settings, with a rulebook that answers late (stand-in answers). */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeQuickTapsTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private object Rules : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.Value(
            when (function) {
                "homeQuickActionLayout" -> args[0].takeIf { it != JsonNull } ?: TILES
                "homeQuickActionChoices" -> TILES
                "homeQuickActionTitle" -> args[0]
                "homeQuickActionRemovable" -> JsonPrimitive(true)
                "isOrganizationSuperAdmin" -> JsonPrimitive(false)
                "homeQuickActionOrderStorageKey", "homeQuickActionHintStorageKey", "homeOverviewMetricsStorageKey" -> JsonPrimitive(function)
                "homeOverviewChosenMetrics" -> JsonArray((args[0] as JsonArray).distinct())
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            },
        )
    }

    private object Company : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private class Order : HomeQuickActionStore {
        var ids: List<String>? = null
        override fun order(key: String) = ids
        override fun setOrder(key: String, ids: List<String>) { this.ids = ids }
        override fun hintShown(key: String) = true
        override fun markHintShown(key: String) = Unit
    }

    private class Figures : HomeMetricsStore {
        var ids: List<String>? = null
        override fun get(key: String) = ids
        override fun set(key: String, ids: List<String>) { this.ids = ids }
    }

    private val session = Session(
        uid = "u1", email = "me@example.test", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private val HomeQuickActionsViewModel.tiles get() = (state.value as HomeQuickActionsState.Ready).tiles.map { it.id }

    @Test fun twoTilesRemovedQuicklyAreBothGone() {
        val rules = LateRulebook(Rules, "homeQuickActionLayout")
        val order = Order()
        val model = HomeQuickActionsViewModel(rules, Company, order)
        model.open(session)
        assertEquals(listOf("a", "b", "c"), model.tiles)
        rules.holds()
        model.remove("a")
        model.remove("b")
        rules.answers()
        assertEquals(listOf("c"), order.ids)
        assertEquals(listOf("c"), model.tiles)
    }

    /** Two quick ⊕ both count, one taken off meanwhile stays off, and Save keeps them all. */
    @Test fun figuresAddedQuicklyAreAllSaved() {
        val rules = LateRulebook(Rules, "homeOverviewChosenMetrics")
        val figures = Figures()
        val model = HomeOverviewViewModel(figures)
        model.open(rules, "u1")
        model.openCustomise(listOf("a", "b"))
        rules.holds()
        model.addMetric("c")
        model.addMetric("d")
        model.removeMetric("a")
        model.saveCustomise()
        rules.answers()
        assertEquals(listOf("b", "c", "d"), figures.ids)
        assertNull(model.draft.value)
    }

    private companion object {
        val TILES = JsonArray(listOf("a", "b", "c").map(::JsonPrimitive))
    }
}
