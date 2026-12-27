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
import us.projectplanner.android.data.AppForegrounds
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.RulebookStamp

/** Who asks the rule engine to start again after "This phone needs an update" or "Couldn't load the rules" (the pages: `StartupScreensTest`). */
@OptIn(ExperimentalCoroutinesApi::class)
class StartupViewModelTest {
    /** Started again, it comes to [next]: by default the phone's WebView is still too old each time it is asked. */
    private class Engine(first: EngineState, var next: EngineState = EngineState.Unsupported("JavaScriptSandbox")) : RulebookEngine {
        override val state = MutableStateFlow(first)
        var starts = 0
        override suspend fun start() {
            starts++
            state.value = EngineState.Starting
            state.value = next
        }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("not asked")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { RuleAnswer.NoAnswer("not asked") }
    }

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun reset() = Dispatchers.resetMain()

    @Test fun theAppOpenedAgainAsksOnceMoreWhenThePhoneWasTooOld() {
        val engine = Engine(EngineState.Unsupported("JavaScriptSandbox"))
        val startup = StartupViewModel(engine, AppForegrounds())
        assertEquals("once, though the phone is still too old", 1, engine.starts)
        startup.retry()
        assertEquals(2, engine.starts)
    }

    private val failed = EngineState.Failed("recovery failed")
    private val ready = EngineState.Ready(RulebookStamp("1.0.0", "x"), 5)

    /** Failed before: the page waited for "Try again", though the phone's WebView was back a moment later. */
    @Test fun rulesThatFailedAreTriedOnceForEachReturnToTheApp() {
        val foregrounds = AppForegrounds()
        val engine = Engine(ready, next = failed)
        StartupViewModel(engine, foregrounds)
        engine.state.value = failed
        assertEquals("not by itself", 0, engine.starts)
        foregrounds.post()
        assertEquals("once, though they failed again", 1, engine.starts)
        engine.next = ready
        foregrounds.post()
        assertEquals(2, engine.starts)
        foregrounds.post()
        assertEquals("loaded: left alone", 2, engine.starts)
    }

    @Test fun theAppOpenedAgainTriesOnceMoreWhenTheRulesHadFailed() {
        val engine = Engine(failed, next = failed)
        StartupViewModel(engine, AppForegrounds())
        assertEquals("once, though they failed again", 1, engine.starts)
    }

    @Test fun anEngineThatIsStartingOrReadyIsLeftAlone() {
        for (state in listOf(EngineState.Starting, ready)) {
            val foregrounds = AppForegrounds()
            val engine = Engine(state)
            StartupViewModel(engine, foregrounds)
            foregrounds.post()
            assertEquals("$state", 0, engine.starts)
        }
    }
}
