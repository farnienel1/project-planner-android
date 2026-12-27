package us.projectplanner.android.rulebook

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Connecting again after the engine died ([withMoreTries]), with a stand-in connection and in the test's own time: one that fails once,
 * twice, always, and one that hangs. The real engine with failed connections: `EngineRecoveryTest` (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineRebuildTest {
    /** The engine as `SandboxRulebookEngine` has it: it died, and the next [failures] connections fail, each after [connectMs]. */
    private class Phone(private val test: TestScope, private var failures: Int, private val connectMs: Long = 100L) {
        private val engine = CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))
        private val lifecycle = Mutex()
        private var isolate: String? = "dead"
        private var generation = 1
        val triedAt = mutableListOf<Long>()
        var why: String? = null

        val turns = RuleTurns<String>(
            scope = engine,
            running = { lifecycle.withLock { isolate?.let { RunningIsolate(it, generation) } } },
            evaluate = { target, _ ->
                check(target != "dead") { "the isolate is dead" }
                JsonArray(listOf(JsonPrimitive("\"answer\""))).toString()
            },
            limit = { EngineConfig().callTimeout },
            rebuild = { seen -> engine.async { lifecycle.withLock { recover(seen) } }.await() },
            notRunning = { "not running" },
        )

        private suspend fun recover(seen: Int) {
            if (seen != generation || isolate == null) return
            isolate = null
            try {
                isolate = withMoreTries(EngineConfig().reconnectPauses, EngineConfig().connectTimeout, { test.currentTime }) {
                    triedAt += test.currentTime
                    delay(connectMs)
                    check(failures-- <= 0) { "no WebView to connect to" }
                    "new"
                }
                generation++
            } catch (e: IllegalStateException) {
                why = e.message
            }
        }

        suspend fun ask(): RuleAnswer = turns.ask(listOf(RuleCall("rule", JsonArray(emptyList())))).single()
    }

    private val answer = RuleAnswer.Value(JsonPrimitive("answer"))
    private val none = RuleAnswer.NoAnswer("not running")

    @Test fun aConnectionThatFailsOnceIsTriedAgainAfterASecond() = runTest {
        val phone = Phone(this, failures = 1)
        assertEquals(answer, phone.ask())
        assertEquals(listOf(0L, 1_100L), phone.triedAt)
    }

    @Test fun aConnectionThatFailsTwiceIsTriedAThirdTimeAfterThreeSecondsMore() = runTest {
        val phone = Phone(this, failures = 2)
        assertEquals(answer, phone.ask())
        assertEquals(listOf(0L, 1_100L, 4_200L), phone.triedAt)
    }

    /** It ends, once for everybody: nobody waiting behind it begins the three tries again, nor does a later question. */
    @Test fun aConnectionThatAlwaysFailsIsTriedThreeTimesAndNoMore() = runTest {
        val phone = Phone(this, failures = Int.MAX_VALUE)
        assertEquals(List(4) { none }, List(4) { async { phone.ask() } }.awaitAll())
        assertEquals(none, phone.ask())
        advanceUntilIdle()
        assertEquals(listOf(0L, 1_100L, 4_200L), phone.triedAt)
        assertEquals("the last failure is the one told", "no WebView to connect to", phone.why)
        assertEquals("the tries and their pauses, and nothing after", 4_300L, currentTime)
    }

    /** Whoever asks waits only as long as they want to; the engine comes back all the same, and the next question finds it. */
    @Test fun aCallerWithATimeLimitIsFreeAtItsOwnTime() = runTest {
        val phone = Phone(this, failures = 2)
        assertNull(withTimeoutOrNull(500.milliseconds) { phone.ask() })
        assertEquals(500L, currentTime)
        assertEquals(answer, phone.ask())
        assertEquals("one rebuild for both", listOf(0L, 1_100L, 4_200L), phone.triedAt)
    }

    /** A connection that hangs until its limit has kept the pages waiting for a minute already: no second minute. */
    @Test fun aConnectionThatHangsIsNotTriedAgain() = runTest {
        val phone = Phone(this, failures = Int.MAX_VALUE, connectMs = EngineConfig().connectTimeout.inWholeMilliseconds)
        assertEquals(none, phone.ask())
        assertEquals(listOf(0L), phone.triedAt)
    }

    @Test fun theEngineBeingShutDownIsNotAFailedTry() = runTest {
        var tries = 0
        val ended = runCatching { withMoreTries(listOf(1.seconds, 3.seconds), 60.seconds, { currentTime }) { tries++; throw CancellationException("shut down") } }
        assertTrue("$ended", ended.exceptionOrNull() is CancellationException)
        assertEquals(1, tries)
    }
}
