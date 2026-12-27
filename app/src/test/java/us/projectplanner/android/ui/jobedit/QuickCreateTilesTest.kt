package us.projectplanner.android.ui.jobedit

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.ReadViewer
import us.projectplanner.android.data.ViewerState
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The menus' Quick create tiles besides User (iOS `MainMenuMoreSheet.moreQuickCreateCard`): which, in which order, from the
 * rulebook's `canCreateJob` answers (canned here; the real engine answers them in `JobDetailRulesTest` on an emulator).
 * Task is iOS's tile for everyone; User is added by `quickCreateTiles` (`MenuRowsTest`).
 */
class QuickCreateTilesTest {
    private class Canned(
        var creatable: Set<String>?,
    ) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
            "canCreateJob" -> creatable?.let { RuleAnswer.Value(JsonPrimitive((args[1] as JsonPrimitive).content in it)) } ?: RuleAnswer.NoAnswer(function)
            else -> RuleAnswer.NoAnswer(function)
        }
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
    }

    private val viewer = ViewerState.Ready(ReadViewer(JsonObject(emptyMap()), emptyList(), null, enforcedReads = false, operativeOwnLeave = false))

    @Test fun whoeverMayCreateBothKindsGetsThemInOrder() = runTest {
        assertEquals(listOf("projects", "smallWorks", "task"), QuickCreateViewModel.creatable(Canned(setOf("projects", "smallWorks")), viewer))
    }

    @Test fun aManagerWhoMayCreateProjectsOnlyGetsNoSmallWork() = runTest {
        assertEquals(listOf("projects", "task"), QuickCreateViewModel.creatable(Canned(setOf("projects")), viewer))
    }

    @Test fun anOperativeGetsTaskOnly() = runTest {
        assertEquals(listOf("task"), QuickCreateViewModel.creatable(Canned(emptySet()), viewer))
    }

    /** Known issue #1761: a tile left out for want of an answer went without a word; "Try again" anywhere asks for it once more. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aTileLeftOutIsAskedForAgainOnTryAgainAnywhere() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned(null)
        val retries = ReadRetries()
        val shown = mutableListOf<List<String>>()
        backgroundScope.launch { QuickCreateViewModel.creatable(engine, MutableStateFlow<ViewerState>(viewer), retries.asked).collect { shown += it } }
        assertEquals(listOf(listOf("task")), shown)
        engine.creatable = setOf("projects", "smallWorks")
        retries.ask()
        assertEquals(listOf("projects", "smallWorks", "task"), shown.last())
        // Every tile answered for, a tile they may not have included: nothing is asked again.
        engine.creatable = null
        retries.ask()
        assertEquals(2, shown.size)
    }

    @Test fun aRuleWithNoAnswerLeavesItsTileOut() = runTest {
        assertEquals(listOf("task"), QuickCreateViewModel.creatable(Canned(null), viewer))
    }
}
