package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

/**
 * What happens when the engine dies. Phase 2 found that an out-of-memory error kills the whole sandbox process, so
 * recreating the isolate is not enough: the engine must reconnect, reload, and retry the call once.
 */
@RunWith(AndroidJUnit4::class)
class EngineRecoveryTest {
    private val engine get() = TestEngine.engine
    private val aucklandArgs = JsonArray(listOf(JsonPrimitive("2026-12-08T11:00:00Z"), JsonPrimitive("Pacific/Auckland")))

    @Test fun anOutOfMemoryDeathIsRecoveredAndTheCallStillAnswers() = runTest(timeout = 120.seconds) {
        assertEquals(RuleAnswer.Value(JsonPrimitive("2026-12-09")), engine.call("dayKeyInOrganizationZone", aucklandArgs))
        val before = engine.recoveries
        // Fill the heap until the isolate is killed.
        runCatching { engine.evaluateForTest("var a=[];while(true){a.push(new Array(1e6).fill(1))}", 60.seconds) }
        val answer = engine.call("dayKeyInOrganizationZone", aucklandArgs)
        assertEquals(RuleAnswer.Value(JsonPrimitive("2026-12-09")), answer)
        assertEquals("recovered once", before + 1, engine.recoveries)
        assertTrue(engine.state.value is EngineState.Ready)
    }

    @Test fun aMissingFunctionInABatchHasNoAnswerAndTheOthersStillAnswer() = runTest {
        val before = engine.recoveries
        val answers = engine.batch(listOf(
            RuleCall("dayKeyInOrganizationZone", aucklandArgs),
            RuleCall("noSuchRulebookFunction", JsonArray(emptyList())),
        ))
        assertEquals(RuleAnswer.Value(JsonPrimitive("2026-12-09")), answers[0])
        assertTrue("${answers[1]}", answers[1] is RuleAnswer.NoAnswer)
        assertEquals("no restart for a missing function", before, engine.recoveries)
    }
}
