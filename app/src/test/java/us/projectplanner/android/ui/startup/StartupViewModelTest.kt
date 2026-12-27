package us.projectplanner.android.ui.startup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.AppForegrounds
import us.projectplanner.android.data.ReadRetries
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
        val startup = StartupViewModel(engine, AppForegrounds(), ReadRetries())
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
        StartupViewModel(engine, foregrounds, ReadRetries())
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

    /** Back from the Play Store with a newer WebView, the app lock over the app: the page that asks is not there then, so it is asked here. */
    @Test fun aPhoneThatWasTooOldIsTriedOnEachReturnToTheApp() {
        val foregrounds = AppForegrounds()
        val old = EngineState.Unsupported("JavaScriptSandbox")
        val engine = Engine(ready, next = old)
        StartupViewModel(engine, foregrounds, ReadRetries())
        engine.state.value = old
        foregrounds.post()
        assertEquals("once, though it is still too old", 1, engine.starts)
        engine.next = ready
        foregrounds.post()
        assertEquals(ready, engine.state.value)
    }

    @Test fun theAppOpenedAgainTriesOnceMoreWhenTheRulesHadFailed() {
        val engine = Engine(failed, next = failed)
        StartupViewModel(engine, AppForegrounds(), ReadRetries())
        assertEquals("once, though they failed again", 1, engine.starts)
    }

    @Test fun anEngineThatIsStartingOrReadyIsLeftAlone() {
        for (state in listOf(EngineState.Starting, ready)) {
            val foregrounds = AppForegrounds()
            val engine = Engine(state)
            StartupViewModel(engine, foregrounds, ReadRetries())
            foregrounds.post()
            assertEquals("$state", 0, engine.starts)
        }
    }

    /** Known issue #1761: the page about the rules took the open app's place, and a half-filled form went with it. */
    @Test fun onceOpenTheAppStaysUnderThePageAboutTheRules() {
        val engine = Engine(EngineState.Starting, next = failed)
        val startup = StartupViewModel(engine, AppForegrounds(), ReadRetries())
        assertEquals("a cold start", AppRules(EngineState.Starting, appOpen = false), startup.rules.value)
        engine.state.value = failed
        assertEquals("never open yet", AppRules(failed, appOpen = false), startup.rules.value)
        engine.state.value = ready
        assertEquals(AppRules(ready, appOpen = true), startup.rules.value)
        for (now in listOf(failed, EngineState.Starting, EngineState.Unsupported("JavaScriptSandbox"), ready)) {
            engine.state.value = now
            assertEquals("open, and then $now", AppRules(now, appOpen = true), startup.rules.value)
        }
    }

    /** Closed with Back on Android 10 and 11 and opened again, or closed by Android: nothing is open under the page. */
    @Test fun anAppOpenedAnewIsOpenOnlyWithTheRules() {
        assertEquals(false, StartupViewModel(Engine(failed, next = failed), AppForegrounds(), ReadRetries()).rules.value.appOpen)
        assertEquals(true, StartupViewModel(Engine(ready), AppForegrounds(), ReadRetries()).rules.value.appOpen)
    }

    /** A page that was asked meanwhile has its own "Couldn't load the rules": the one Try again is enough for it too. */
    @Test fun whatHadNoAnswerMeanwhileIsAskedAgainOnceTheRulesAreBack() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        var asked = 0
        backgroundScope.launch { retries.asked.collect { asked++ } }
        val engine = Engine(EngineState.Starting, next = failed)
        val startup = StartupViewModel(engine, AppForegrounds(), retries)
        engine.state.value = ready
        assertEquals("nothing was asked before the app was open", 0, asked)
        engine.state.value = failed
        startup.retry()
        assertEquals("failed again", 0, asked)
        engine.next = ready.copy(startupMillis = 7)
        startup.retry()
        assertEquals(1, asked)
    }
}
