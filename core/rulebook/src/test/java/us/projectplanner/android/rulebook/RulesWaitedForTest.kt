package us.projectplanner.android.rulebook

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page's questions wait while the engine is lost, and only then (known issue #1761). */
@OptIn(ExperimentalCoroutinesApi::class)
class RulesWaitedForTest {
    private val none = JsonArray(emptyList())
    private val yes = RuleAnswer.Value(JsonPrimitive(true))
    private val lost = RuleAnswer.NoAnswer("the rule engine isn't running")
    private val ready = EngineState.Ready(RulebookStamp("1.0.0", "x"), 5)
    private val failed = EngineState.Failed("recovery failed")

    private inner class Engine(first: EngineState) : RulebookEngine {
        override val state = MutableStateFlow(first)
        var asked = 0
        var answers: () -> RuleAnswer = { if (state.value is EngineState.Ready) yes else lost }
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            asked++
            return calls.map { answers() }
        }
    }

    private val person = MutableStateFlow<String?>("u1")
    private fun RulebookEngine.waitedFor() = RulesWaitedFor(this, { person.value }, person)
    private fun waitTest(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { body() }

    @Test fun aQuestionPutWhileTheEngineIsLostIsAnsweredOnceItIsBack() = waitTest {
        val engine = Engine(failed)
        val one = async { engine.waitedFor().call("f", none) }
        val many = async { engine.waitedFor().batch(listOf(RuleCall("f", none), RuleCall("g", none))) }
        assertFalse("nothing is said meanwhile", one.isCompleted || many.isCompleted)
        engine.state.value = EngineState.Starting
        engine.state.value = failed
        assertFalse("tried again, and failed again", one.isCompleted || many.isCompleted)
        engine.state.value = ready
        assertEquals(yes, one.await())
        assertEquals(listOf(yes, yes), many.await())
    }

    /** The question the engine was lost on: well when it was asked, gone by the time it had no answer. */
    @Test fun theQuestionThatFoundTheEngineLostIsAskedAgainToo() = waitTest {
        val engine = Engine(ready)
        engine.answers = { lost.also { engine.state.value = failed } }
        val answer = async { engine.waitedFor().call("f", none) }
        assertFalse(answer.isCompleted)
        engine.answers = { yes }
        engine.state.value = ready.copy(startupMillis = 7)
        assertEquals(yes, answer.await())
        assertEquals(2, engine.asked)
    }

    @Test fun aWellEnginesSilenceIsHandedOnAtOnce() = waitTest {
        val slow = Engine(ready).apply { answers = { RuleAnswer.NoAnswer("a rule call took too long") } }
        assertTrue(slow.waitedFor().call("f", none) is RuleAnswer.NoAnswer)
        assertEquals(1, slow.asked)
        val threw = Engine(failed).apply { answers = { RuleAnswer.NoAnswer("it threw", threw = true) } }
        assertTrue(threw.waitedFor().call("f", none).threw)
        assertEquals(1, threw.asked)
    }

    /** Signed out from the lock while the rules are away: what they had asked for is not taken up for who signs in next. */
    @Test fun somebodyWhoGoesTakesTheirQuestionsWithThem() = waitTest {
        val engine = Engine(failed)
        val answer = async { engine.waitedFor().call("f", none) }
        person.value = null
        assertEquals(lost, answer.await())
        engine.state.value = ready
        assertEquals("never asked for them again", 1, engine.asked)
    }
}
