package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What happens when the engine dies or hangs. Phase 2 found that an out-of-memory error can kill the whole sandbox
 * process, so the engine must be able to reconnect the sandbox, not just make a new isolate. Each case ends with the
 * engine answering again.
 */
@RunWith(AndroidJUnit4::class)
class EngineRecoveryTest {
    private val engine get() = TestEngine.engine
    private val aucklandArgs = JsonArray(listOf(JsonPrimitive("2026-12-08T11:00:00Z"), JsonPrimitive("Pacific/Auckland")))
    private val auckland = RuleAnswer.Value(JsonPrimitive("2026-12-09"))

    @Test fun anOutOfMemoryDeathIsRecoveredAndTheCallStillAnswers() = runTest(timeout = 120.seconds) {
        assertEquals(auckland, engine.call("dayKeyInOrganizationZone", aucklandArgs))
        val before = engine.recoveries
        try {
            engine.evaluateForTest("var a=[];while(true){a.push(new Array(1e6).fill(1))}", 60.seconds)
        } catch (_: Exception) {
            // expected: the isolate (or the whole sandbox) dies
        }
        assertEquals(auckland, engine.call("dayKeyInOrganizationZone", aucklandArgs))
        assertEquals("recovered once", before + 1, engine.recoveries)
        assertNotEquals(RecoveryPath.NONE, engine.lastRecoveryPath)
        assertTrue(engine.state.value is EngineState.Ready)
    }

    @Test fun aDeadSandboxIsReconnectedAndTheCallStillAnswers() = runTest(timeout = 120.seconds) {
        val before = engine.recoveries
        engine.killSandboxForTest()
        assertEquals(auckland, engine.call("dayKeyInOrganizationZone", aucklandArgs))
        assertEquals("recovered once", before + 1, engine.recoveries)
        assertEquals("the whole sandbox was rebuilt", RecoveryPath.NEW_SANDBOX, engine.lastRecoveryPath)
        assertTrue(engine.state.value is EngineState.Ready)
    }

    /** The phone's WebView is being replaced: two connections fail. Before, the first one closed the whole open app. */
    @Test fun aConnectionThatFailsTwiceIsTriedAThirdTimeAndTheCallStillAnswers() = runTest(timeout = 120.seconds) {
        val before = engine.recoveries
        engine.connectionsToFailForTest = 2
        engine.killSandboxForTest()
        assertEquals(auckland, engine.call("dayKeyInOrganizationZone", aucklandArgs))
        assertEquals("both failed", 0, engine.connectionsToFailForTest)
        assertEquals("recovered once", before + 1, engine.recoveries)
        assertEquals(RecoveryPath.NEW_SANDBOX, engine.lastRecoveryPath)
        assertTrue(engine.state.value is EngineState.Ready)
    }

    /** It never comes back: three tries, then the engine says so, nobody tries again by themselves, and "Try again" loads it. */
    @Test fun aConnectionThatAlwaysFailsEndsAndTryAgainLoadsTheRules() = runTest(timeout = 120.seconds) {
        engine.connectionsToFailForTest = 100
        engine.killSandboxForTest()
        try {
            assertTrue(engine.call("dayKeyInOrganizationZone", aucklandArgs) is RuleAnswer.NoAnswer)
            assertTrue("${engine.state.value}", engine.state.value is EngineState.Failed)
            assertTrue(engine.call("dayKeyInOrganizationZone", aucklandArgs) is RuleAnswer.NoAnswer)
            assertEquals("three tries, and none for the second call", 97, engine.connectionsToFailForTest)
            // A start has one try, and says so at once.
            engine.start()
            assertTrue("${engine.state.value}", engine.state.value is EngineState.Failed)
            assertEquals(96, engine.connectionsToFailForTest)
        } finally {
            engine.connectionsToFailForTest = 0
            engine.start()
        }
        assertTrue("${engine.state.value}", engine.state.value is EngineState.Ready)
        assertEquals(auckland, engine.call("dayKeyInOrganizationZone", aucklandArgs))
    }

    /**
     * The time to connect ran out (a slow phone). The connection that comes in after all is closed, so "Try again" can have one: the phone
     * gives an app one at a time, and a cancelled one would have stood in the way for as long as the app runs.
     */
    @Test fun aConnectionThatComesInTooLateDoesNotStopTheNextStart() = runTest(timeout = 120.seconds) {
        engine.close()
        try {
            val impatient = SandboxRulebookEngine(TestEngine.context, EngineConfig(connectTimeout = 1.milliseconds))
            impatient.start()
            assertTrue("${impatient.state.value}", impatient.state.value is EngineState.Failed)
        } finally {
            // In real time: the late connection is on its way for a moment yet.
            withContext(Dispatchers.Default) {
                withTimeoutOrNull(60.seconds) {
                    do {
                        delay(200.milliseconds)
                        engine.start()
                    } while (engine.state.value !is EngineState.Ready)
                }
            }
        }
        assertTrue("${engine.state.value}", engine.state.value is EngineState.Ready)
        assertEquals(auckland, engine.call("dayKeyInOrganizationZone", aucklandArgs))
    }

    @Test fun aCallThatHangsHasNoAnswerAndTheEngineIsRebuilt() = runTest(timeout = 120.seconds) {
        // A test-only function that never returns. The rebuild reloads the real script, which removes it again.
        engine.evaluateForTest("ProjectPlannerCanonical.hangForTest=function(){while(true){}};'ok'")
        val before = engine.recoveries
        engine.callTimeoutForTest = 500.milliseconds
        try {
            val answer = engine.call("hangForTest", JsonArray(emptyList()))
            assertTrue("$answer", answer is RuleAnswer.NoAnswer && answer.reason.contains("took longer"))
        } finally {
            engine.callTimeoutForTest = null
        }
        assertEquals("rebuilt once, not retried", before + 1, engine.recoveries)
        assertEquals(auckland, engine.call("dayKeyInOrganizationZone", aucklandArgs))
        assertTrue("the test function is gone", engine.call("hangForTest", JsonArray(emptyList())) is RuleAnswer.NoAnswer)
    }

    /** On a slow phone: together they take longer than one call may, but the second one's time starts when its turn comes ([RuleTurns]). */
    @Test fun twoCallsSentTogetherThatEachFitTheLimitBothAnswer() = runTest(timeout = 120.seconds) {
        // A test-only function that keeps the engine busy for so long, then answers its second argument.
        engine.evaluateForTest("ProjectPlannerCanonical.busyForTest=function(ms,name){var end=Date.now()+ms;while(Date.now()<end){}return name};'ok'")
        val before = engine.recoveries
        engine.callTimeoutForTest = 8.seconds
        try {
            val answers = listOf("first", "second").map { name ->
                async { engine.call("busyForTest", JsonArray(listOf(JsonPrimitive(5_000), JsonPrimitive(name)))) }
            }.awaitAll()
            assertEquals(listOf("first", "second").map { RuleAnswer.Value(JsonPrimitive(it)) }, answers)
        } finally {
            engine.callTimeoutForTest = null
            engine.evaluateForTest("delete ProjectPlannerCanonical.busyForTest;'ok'")
        }
        assertEquals("nothing was rebuilt", before, engine.recoveries)
    }

    @Test fun aMissingFunctionInABatchHasNoAnswerAndTheOthersStillAnswer() = runTest {
        val before = engine.recoveries
        val answers = engine.batch(listOf(
            RuleCall("dayKeyInOrganizationZone", aucklandArgs),
            RuleCall("noSuchRulebookFunction", JsonArray(emptyList())),
            RuleCall("toString", JsonArray(emptyList())),
        ))
        assertEquals(auckland, answers[0])
        assertTrue("${answers[1]}", answers[1] is RuleAnswer.NoAnswer)
        assertTrue("inherited names are not rulebook functions: ${answers[2]}", answers[2] is RuleAnswer.NoAnswer)
        assertEquals("no restart for a missing function", before, engine.recoveries)
    }
}
