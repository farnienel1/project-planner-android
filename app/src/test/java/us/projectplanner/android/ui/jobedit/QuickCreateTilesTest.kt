package us.projectplanner.android.ui.jobedit

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.ReadViewer
import us.projectplanner.android.data.ViewerState
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The More sheet's Quick create tiles (iOS `MainMenuMoreSheet.moreQuickCreateCard`): which tiles, in which order, from
 * the rulebook's `canCreateJob` and `isAdminOutsideOperativeMode` answers (canned here; the real engine answers them in
 * `JobDetailRulesTest` and `HomeOverviewRulesTest` on an emulator). Task is iOS's tile for everyone.
 */
class QuickCreateTilesTest {
    private class Canned(
        private val creatable: Set<String>?,
        private val admin: Boolean?,
    ) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
            "canCreateJob" -> creatable?.let { RuleAnswer.Value(JsonPrimitive((args[1] as JsonPrimitive).content in it)) } ?: RuleAnswer.NoAnswer(function)
            "isAdminOutsideOperativeMode" -> admin?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer(function)
            else -> RuleAnswer.NoAnswer(function)
        }
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
    }

    private val viewer = ViewerState.Ready(ReadViewer(JsonObject(emptyMap()), emptyList(), null, enforcedReads = false, operativeOwnLeave = false))
    private val user = JsonObject(mapOf("id" to JsonPrimitive("u1")))

    @Test fun anAdminGetsIosFourTilesInOrder() = runTest {
        assertEquals(
            listOf("projects", "smallWorks", "user", "task"),
            QuickCreateViewModel.creatable(Canned(setOf("projects", "smallWorks"), admin = true), viewer, user),
        )
    }

    @Test fun aManagerWhoMayCreateJobsGetsNoUserTile() = runTest {
        assertEquals(
            listOf("projects", "task"),
            QuickCreateViewModel.creatable(Canned(setOf("projects"), admin = false), viewer, user),
        )
    }

    @Test fun anOperativeGetsTaskOnly() = runTest {
        assertEquals(listOf("task"), QuickCreateViewModel.creatable(Canned(emptySet(), admin = false), viewer, user))
    }

    @Test fun aRuleWithNoAnswerLeavesItsTileOut() = runTest {
        assertEquals(listOf("task"), QuickCreateViewModel.creatable(Canned(null, admin = null), viewer, user))
    }
}
