package us.projectplanner.android.ui.startup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** Who asks the rule engine to look at the phone again after "This phone needs an update" (the page: `StartupScreensTest`). */
@OptIn(ExperimentalCoroutinesApi::class)
class StartupViewModelTest {
    /** The phone's WebView is still too old each time it is asked. */
    private class Engine(first: EngineState) : RulebookEngine {
        override val state = MutableStateFlow(first)
        var starts = 0
        override suspend fun start() {
            starts++
            state.value = EngineState.Starting
            state.value = EngineState.Unsupported("JavaScriptSandbox")
        }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("not asked")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { RuleAnswer.NoAnswer("not asked") }
    }

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun reset() = Dispatchers.resetMain()

    @Test fun theAppOpenedAgainAsksOnceMoreWhenThePhoneWasTooOld() {
        val engine = Engine(EngineState.Unsupported("JavaScriptSandbox"))
        val startup = StartupViewModel(engine)
        assertEquals("once, though the phone is still too old", 1, engine.starts)
        startup.retry()
        assertEquals(2, engine.starts)
    }

    @Test fun anEngineThatIsStartingOrFailedIsLeftAlone() {
        for (state in listOf(EngineState.Starting, EngineState.Failed("the pack does not match"))) {
            val engine = Engine(state)
            StartupViewModel(engine)
            assertEquals("$state", 0, engine.starts)
        }
    }
}
