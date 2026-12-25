package us.projectplanner.android.rulebook

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The queue of rule calls ([RuleTurns]) with a stand-in isolate, in the test's own time: what a slow phone does to calls
 * made together. The real isolate, dead or hung: `EngineRecoveryTest` (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RuleTurnsTest {
    /** As the real one: one script at a time, which goes on though its caller has gone. Each rule answers its own name. */
    private class Isolate(private val phone: Phone) {
        private val oneAtATime = Mutex()
        var dead = false

        suspend fun evaluate(code: String): String {
            val rule = phone.takesMs.keys.first { "\"$it\"" in code }
            phone.sent += rule
            return phone.engine.async {
                oneAtATime.withLock {
                    delay(phone.takesMs.getValue(rule))
                    check(!dead) { "the isolate is dead" }
                    JsonArray(listOf(JsonPrimitive("\"$rule\""))).toString()
                }
            }.await()
        }
    }

    /** The engine around the queue, as `SandboxRulebookEngine` does it: which isolate it has, and one rebuild per death. */
    private class Phone(test: TestScope, val takesMs: Map<String, Long>, private val rebuildMs: Long = 1_000L) {
        val engine = CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))
        val sent = mutableListOf<String>()
        var isolate: Isolate? = Isolate(this)
        var rebuilds = 0
        /** What a rebuild makes: null when it fails. */
        var next: () -> Isolate? = { Isolate(this) }
        private var generation = 1
        private val lifecycle = Mutex()

        val turns = RuleTurns<Isolate>(
            scope = engine,
            running = { lifecycle.withLock { isolate?.let { RunningIsolate(it, generation) } } },
            evaluate = { target, code -> target.evaluate(code) },
            limit = { EngineConfig().callTimeout },
            rebuild = { seen ->
                engine.async {
                    lifecycle.withLock {
                        if (seen != generation || isolate == null) return@withLock
                        delay(rebuildMs)
                        rebuilds++
                        isolate = next()?.also { generation++ }
                    }
                }.await()
            },
            notRunning = { "not running" },
        )

        suspend fun ask(rule: String): RuleAnswer = turns.ask(listOf(RuleCall(rule, JsonArray(emptyList())))).single()
    }

    private fun answer(rule: String) = RuleAnswer.Value(JsonPrimitive(rule))

    /** Together they take longer than one call may: the second one's time starts when the first is done, so both answer. */
    @Test fun aSlowFirstCallNeverCostsTheNextOneItsAnswer() = runTest {
        val phone = Phone(this, mapOf("slow" to 9_000L, "quick" to 2_000L))
        val slow = async { phone.ask("slow") }
        val quick = async { phone.ask("quick") }
        assertEquals(listOf(answer("slow"), answer("quick")), awaitAll(slow, quick))
        assertEquals("no longer than the two one after the other", 11_000L, currentTime)
        assertEquals("sent in the order asked", listOf("slow", "quick"), phone.sent)
        assertEquals(0, phone.rebuilds)
    }

    /** A call that passes its own limit has no answer and is not sent again; the one behind it answers from the new isolate. */
    @Test fun aCallThatTakesTooLongLosesOnlyItsOwnAnswer() = runTest {
        val phone = Phone(this, mapOf("hangs" to 3_600_000L, "quick" to 10L))
        val hangs = async { phone.ask("hangs") }
        val quick = async { phone.ask("quick") }
        val none = hangs.await()
        assertTrue("$none", none is RuleAnswer.NoAnswer && none.reason.contains("took longer"))
        assertEquals(answer("quick"), quick.await())
        assertEquals("the quick one was never sent to the isolate that hangs", listOf("hangs", "quick"), phone.sent)
        assertEquals(1, phone.rebuilds)
    }

    @Test fun aCallerThatGoesAwayWhileWaitingLeavesTheQueueAtOnce() = runTest {
        val phone = Phone(this, mapOf("slow" to 9_000L, "left" to 5_000L, "next" to 1_000L))
        val slow = async { phone.ask("slow") }
        runCurrent()
        val left = launch { phone.ask("left") }
        val next = async { phone.ask("next") }
        advanceTimeBy(1_000)
        left.cancel()
        runCurrent()
        assertTrue("gone at once, not at its turn", left.isCompleted)
        assertEquals(listOf(answer("slow"), answer("next")), awaitAll(slow, next))
        assertEquals("the one that left was never sent", listOf("slow", "next"), phone.sent)
        assertEquals(10_000L, currentTime)
    }

    /** Its script runs on, as nothing can stop it: the caller is free at once, and the next call's time doesn't pay for it. */
    @Test fun aCallerThatGoesAwayWhileItsCallRunsIsFreeAtOnceAndCostsTheNextOneNothing() = runTest {
        val phone = Phone(this, mapOf("slow" to 9_000L, "next" to 5_000L))
        val slow = launch { phone.ask("slow") }
        runCurrent()
        val next = async { phone.ask("next") }
        advanceTimeBy(1_000)
        slow.cancel()
        runCurrent()
        assertTrue(slow.isCompleted)
        assertEquals(1_000L, currentTime)
        assertEquals("its time is counted from 9 seconds, not from 1", answer("next"), next.await())
        assertEquals(14_000L, currentTime)
        assertEquals(0, phone.rebuilds)
    }

    /** Nobody is left to rebuild after a call that hangs: the next one does it, and still answers. */
    @Test fun aCallThatHangsAfterItsCallerWentIsClearedAwayByTheNextOne() = runTest {
        val phone = Phone(this, mapOf("hangs" to 3_600_000L, "next" to 10L))
        val hangs = launch { phone.ask("hangs") }
        runCurrent()
        hangs.cancel()
        assertEquals(answer("next"), phone.ask("next"))
        assertEquals(1, phone.rebuilds)
        assertEquals("the limit, the rebuild and its own time", 11_010L, currentTime)
    }

    @Test fun aDeadIsolateWithThreeWaitingIsRebuiltOnceAndAllAnswer() = runTest {
        val phone = Phone(this, mapOf("first" to 100L, "second" to 100L, "third" to 100L, "fourth" to 100L))
        phone.isolate!!.dead = true
        val rules = phone.takesMs.keys.toList()
        assertEquals(rules.map(::answer), rules.map { rule -> async { phone.ask(rule) } }.awaitAll())
        assertEquals(1, phone.rebuilds)
        assertEquals("only the first met the dead one, and was sent again", 5, phone.sent.size)
        assertEquals(listOf("first"), phone.sent.groupBy { it }.filterValues { it.size > 1 }.keys.toList())
    }

    /** The rebuild fails: everybody hears so, and the three behind do not each wait for another try. */
    @Test fun aDeadIsolateThatCannotBeRebuiltAnswersNobodyAndTriesOnce() = runTest {
        val phone = Phone(this, mapOf("first" to 100L, "second" to 100L, "third" to 100L, "fourth" to 100L), rebuildMs = 60_000L)
        phone.isolate!!.dead = true
        phone.next = { null }
        val answers = phone.takesMs.keys.map { rule -> async { phone.ask(rule) } }.awaitAll()
        assertEquals(List(4) { RuleAnswer.NoAnswer("not running") }, answers)
        assertEquals(1, phone.rebuilds)
        assertEquals(60_100L, currentTime)
    }

    @Test fun aCallWhoseIsolateDiesTwiceHasNoAnswerAndTheNextOneStillDoes() = runTest {
        val phone = Phone(this, mapOf("kills" to 100L, "next" to 100L))
        phone.isolate!!.dead = true
        phone.next = { Isolate(phone).also { it.dead = phone.rebuilds == 1 } }
        val kills = phone.ask("kills")
        assertTrue("$kills", kills is RuleAnswer.NoAnswer && kills.reason.contains("died twice"))
        assertEquals(answer("next"), phone.ask("next"))
        assertEquals(2, phone.rebuilds)
    }

    /** Asking again the moment an answer arrives, in the same breath, with others waiting: nothing waits for itself. */
    @Test fun aCallMadeFromAnothersAnswerNeverBlocks() = runTest {
        val phone = Phone(this, mapOf("outer" to 100L, "inner" to 100L, "waiting" to 100L))
        val answers = mutableListOf<RuleAnswer>()
        val outer = launch(UnconfinedTestDispatcher(testScheduler)) {
            answers += phone.ask("outer")
            answers += phone.ask("inner")
        }
        val waiting = async { phone.ask("waiting") }
        outer.join()
        assertEquals(listOf(answer("outer"), answer("inner")), answers)
        assertEquals(answer("waiting"), waiting.await())
        assertEquals(300L, currentTime)
        assertEquals("the one already waiting goes first", listOf("outer", "waiting", "inner"), phone.sent)
    }

    /** A list still goes in one trip, however long. */
    @Test fun aListIsOneTrip() = runTest {
        var trips = 0
        val turns = RuleTurns<Unit>(
            scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
            running = { RunningIsolate(Unit, 1) },
            evaluate = { _, _ -> trips++; JsonArray(List(200) { JsonPrimitive("$it") }).toString() },
            limit = { EngineConfig().callTimeout },
            rebuild = {},
            notRunning = { "not running" },
        )
        val answers = turns.ask(List(200) { RuleCall("rule", JsonArray(listOf(JsonPrimitive(it)))) })
        assertEquals(List(200) { RuleAnswer.Value(JsonPrimitive(it)) }, answers)
        assertEquals(1, trips)
    }
}
