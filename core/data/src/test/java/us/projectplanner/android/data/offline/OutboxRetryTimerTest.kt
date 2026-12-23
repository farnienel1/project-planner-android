package us.projectplanner.android.data.offline

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.offlineRetryDelaySeconds

/**
 * iOS `OutboxRetryPolicy` and `SmartCacheService.updateOutboxRetryTimer` (parity A81), with the waits from the rulebook
 * (1.147.0, P150: `offlineRetryDelaySeconds`), on the test's virtual clock. The canned waits are node's answers from the
 * packed 1.147.0 rulebook: pass 0 → 60 s, 1 → 120, 2 → 300, 3 and every later pass → 600 (`OFFLINE_RETRY_DELAYS_SECONDS`).
 */
class OutboxRetryTimerTest {
    private val minute = 60_000L

    /** Node's `offlineRetryDelaySeconds(pass)` for passes 0 to 20. */
    private val rulebookSeconds = (0..20).associateWith { listOf(60.0, 120.0, 300.0).getOrElse(it) { 600.0 } }

    /** The timer's wait as `OutboxSync` asks it in the app: the rulebook's seconds, in milliseconds. */
    private val rulebookWaits: suspend (Int) -> Long? = { pass -> rulebookSeconds[pass]?.let { (it * 1000).toLong() } }

    /** The timer asks the rulebook for each pass in turn, and waits exactly that long before it (a fake clock). */
    @Test fun eachPassWaitsTheRulebooksTime() = runTest(UnconfinedTestDispatcher()) {
        val asked = mutableListOf<Int>()
        val passesAt = mutableListOf<Long>()
        OutboxRetryTimer(MutableStateFlow(1), MutableStateFlow(true), { pass -> asked += pass; rulebookWaits(pass) }) {
            passesAt += testScheduler.currentTime
        }.start(backgroundScope)
        testScheduler.advanceTimeBy(48 * minute + 1)
        testScheduler.runCurrent()
        // 1, then + 2, + 5, + 10, + 10, + 10, + 10 minutes.
        assertEquals(listOf(1L, 3L, 8L, 18L, 28L, 38L, 48L), passesAt.map { it / minute })
        assertEquals((0..7).toList(), asked)
    }

    /** No answer from the rulebook: no timer pass is guessed, and nothing is sent by the timer. */
    @Test fun noAnswerNoTimerPass() = runTest(UnconfinedTestDispatcher()) {
        val retryable = MutableStateFlow(1)
        var answer = false
        var passes = 0
        OutboxRetryTimer(retryable, MutableStateFlow(true), { pass -> if (answer) rulebookWaits(pass) else null }) { passes++ }
            .start(backgroundScope)
        testScheduler.advanceTimeBy(60 * minute)
        testScheduler.runCurrent()
        assertEquals(0, passes)
        // The rulebook answers again and a change is queued: the timer starts from the first wait.
        answer = true
        retryable.value = 2
        testScheduler.advanceTimeBy(minute)
        testScheduler.runCurrent()
        assertEquals(1, passes)
    }

    /**
     * The rulebook not running yet (or failed until "Try again"): no wait is guessed, and once it runs with the phone
     * online the timer asks again and keeps to the rulebook's waits.
     */
    @Test fun theTimerAsksAgainOnceTheRulebookRuns() = runTest(UnconfinedTestDispatcher()) {
        val ready = MutableStateFlow(false)
        var passes = 0
        val passesAt = mutableListOf<Long>()
        OutboxRetryTimer(MutableStateFlow(1), ready, { pass -> if (ready.value) rulebookWaits(pass) else null }) {
            passes++
            passesAt += testScheduler.currentTime
        }.start(backgroundScope)
        testScheduler.advanceTimeBy(30 * minute)
        testScheduler.runCurrent()
        assertEquals(0, passes)
        ready.value = true
        testScheduler.advanceTimeBy(3 * minute)
        testScheduler.runCurrent()
        assertEquals(listOf(31L, 33L), passesAt.map { it / minute })
    }

    /** An answer that is not a wait (0 or less) is treated as no answer, so the timer never spins. */
    @Test fun aWaitOfNothingIsNoAnswer() = runTest(UnconfinedTestDispatcher()) {
        var passes = 0
        OutboxRetryTimer(MutableStateFlow(1), MutableStateFlow(true), { 0L }) { passes++ }.start(backgroundScope)
        testScheduler.advanceTimeBy(60 * minute)
        testScheduler.runCurrent()
        assertEquals(0, passes)
    }

    @Test fun onlyANewlyQueuedChangeRestartsTheWaits() {
        assertTrue(OutboxRetryTimer.restartsBackoff(previousRetryable = 1, retryable = 2))
        assertFalse(OutboxRetryTimer.restartsBackoff(previousRetryable = 2, retryable = 2))
        assertFalse(OutboxRetryTimer.restartsBackoff(previousRetryable = 2, retryable = 1))
    }

    /** iOS `autoRetryableCount(signedInUserId:)`: the signed-in account's changes under the try limit. */
    @Test fun onlyTheSignedInAccountsChangesUnderTheTryLimitKeepTheTimerAlive() {
        val entries = listOf(
            partialEntry(id = "a", userId = "u1"),
            partialEntry(id = "b", userId = " u1 ", attempts = OutboxReplayer.MAX_ATTEMPTS - 1),
            partialEntry(id = "c", userId = "u1", attempts = OutboxReplayer.MAX_ATTEMPTS),
            partialEntry(id = "d", userId = "u2"),
        )
        assertEquals(2, OutboxRetryTimer.retryableCount(entries, "u1"))
        assertEquals(1, OutboxRetryTimer.retryableCount(entries, "u2"))
        assertEquals(0, OutboxRetryTimer.retryableCount(entries, null))
        assertEquals(0, OutboxRetryTimer.retryableCount(entries, "  "))
    }

    private class Rig(scope: TestScope, online: Boolean = true) {
        val engine = CannedEngine(
            cannedOfflineRules + ("offlineRetryDelaySeconds" to { args ->
                // Node's answers (1.147.0): 60, 120, 300, then 600 seconds.
                JsonPrimitive(listOf(60, 120, 300).getOrElse(args[0].jsonPrimitive.int) { 600 })
            }),
        )
        val sink = FakeSink()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, scope.backgroundScope,
        )
        val online = MutableStateFlow(online)
        val uid = MutableStateFlow<String?>("u1")
        val sync = OutboxSync(
            this.online, uid, MutableStateFlow(true), store.changes, replayer, entries = store.entries,
            // As the app's DataModule: the rulebook's seconds, in milliseconds.
            retryDelayMillis = { pass -> engine.offlineRetryDelaySeconds(pass)?.let { (it * 1000).toLong() } },
        ).also { it.start(scope.backgroundScope) }
    }

    /** A change that failed (a weak signal: the phone still says online) is sent by the timer, with no other trigger. */
    @Test fun aFailedChangeIsSentAgainAfterOneMinute() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this)
        rig.sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        rig.store.enqueue(partialEntry(id = "a", path = "users/a"))
        testScheduler.runCurrent()
        assertEquals(1, rig.sink.written.size)
        assertEquals(1, rig.store.entries.value.size)

        rig.sink.answerAtOnce = Result.success(Unit)
        testScheduler.advanceTimeBy(minute - 1)
        testScheduler.runCurrent()
        assertEquals(1, rig.sink.written.size)
        testScheduler.advanceTimeBy(1)
        testScheduler.runCurrent()
        assertEquals(2, rig.sink.written.size)
        assertTrue(rig.store.entries.value.isEmpty())

        // The queue is empty: the timer has stopped.
        testScheduler.advanceTimeBy(60 * minute)
        testScheduler.runCurrent()
        assertEquals(2, rig.sink.written.size)
    }

    /** iOS `performSync(countsAsAttempt: false)`: a timer pass never uses up one of the change's tries. */
    @Test fun aTimerPassThatFailsUsesUpNoTry() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this)
        rig.sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        rig.store.enqueue(partialEntry(id = "a", path = "users/a"))
        testScheduler.runCurrent()
        assertEquals(1, rig.store.entries.value.single().attemptCount)

        // Passes at 1, 3 (1 + 2), 8 (+ 5) and 18 (+ 10) minutes, then every 10.
        testScheduler.advanceTimeBy(minute)
        testScheduler.runCurrent()
        assertEquals(2, rig.sink.written.size)
        testScheduler.advanceTimeBy(2 * minute)
        testScheduler.runCurrent()
        assertEquals(3, rig.sink.written.size)
        testScheduler.advanceTimeBy(5 * minute)
        testScheduler.runCurrent()
        assertEquals(4, rig.sink.written.size)
        testScheduler.advanceTimeBy(10 * minute - 1)
        testScheduler.runCurrent()
        assertEquals(4, rig.sink.written.size)
        testScheduler.advanceTimeBy(1)
        testScheduler.runCurrent()
        assertEquals(5, rig.sink.written.size)

        val entry = rig.store.entries.value.single()
        assertEquals(1, entry.attemptCount)
    }

    /** Offline, a timer pass sends nothing (the connection coming back sends it, as before). */
    @Test fun offlineTheTimerSendsNothing() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, online = false)
        rig.store.enqueue(partialEntry(id = "a", path = "users/a"))
        testScheduler.advanceTimeBy(30 * minute)
        testScheduler.runCurrent()
        assertTrue(rig.sink.written.isEmpty())
        assertEquals(1, rig.store.entries.value.size)
    }

    /** A change stopped at the try limit waits for Retry or Discard: the timer does not send it. */
    @Test fun aChangeAtTheTryLimitIsNotRetriedByTheTimer() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this, online = false)
        rig.store.enqueue(partialEntry(id = "a", path = "users/a", attempts = OutboxReplayer.MAX_ATTEMPTS))
        rig.online.value = true
        testScheduler.advanceTimeBy(30 * minute)
        testScheduler.runCurrent()
        assertTrue(rig.sink.written.isEmpty())
    }

    /** Another account's change never keeps the timer going for this one, and is never sent as this one. */
    @Test fun anotherAccountsChangeNeverStartsTheTimer() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this)
        rig.sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        rig.store.enqueue(partialEntry(id = "a", path = "users/a", userId = "u2"))
        testScheduler.advanceTimeBy(30 * minute)
        testScheduler.runCurrent()
        assertTrue(rig.sink.written.isEmpty())
    }

    /** A newly queued change starts the waits again from one minute. */
    @Test fun aNewChangeRestartsTheWaitsFromOneMinute() = runTest(UnconfinedTestDispatcher()) {
        val rig = Rig(this)
        rig.sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        rig.store.enqueue(partialEntry(id = "a", path = "users/a"))
        testScheduler.runCurrent()
        testScheduler.advanceTimeBy(minute) // first timer pass at 1 minute; the next would be 2 minutes later
        testScheduler.runCurrent()
        val before = rig.sink.written.size
        // A second change queued: its own pass at once (both fail), then the timer starts again from 1 minute.
        rig.store.enqueue(partialEntry(id = "b", path = "users/b"))
        testScheduler.runCurrent()
        val afterQueue = rig.sink.written.size
        assertTrue(afterQueue > before)
        testScheduler.advanceTimeBy(minute)
        testScheduler.runCurrent()
        assertTrue(rig.sink.written.size > afterQueue)
    }

    /** A send under way finishes even when a newly queued change restarts the timer (no half-sent change). */
    @Test fun aSendUnderWayFinishesWhenTheTimerRestarts() = runTest(UnconfinedTestDispatcher()) {
        val retryable = MutableStateFlow(1)
        val release = CompletableDeferred<Unit>()
        var started = 0
        var finished = 0
        OutboxRetryTimer(retryable, MutableStateFlow(true), rulebookWaits) {
            started++
            release.await()
            finished++
        }.start(backgroundScope)
        testScheduler.advanceTimeBy(minute)
        testScheduler.runCurrent()
        assertEquals(1, started)
        retryable.value = 2 // a new change: the timer restarts while the first send is still running
        testScheduler.runCurrent()
        release.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(1, finished)
        // The restarted timer sends again one minute later.
        testScheduler.advanceTimeBy(minute)
        testScheduler.runCurrent()
        assertEquals(2, started)
    }

    @Test fun replayWithoutCountingLeavesTheTryCount() = runTest {
        val engine = CannedEngine(cannedOfflineRules)
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("unavailable")) }
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        val replayer = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope)
        store.enqueue(partialEntry(id = "a", path = "users/a"))
        replayer.replay("u1", countsAsAttempt = false)
        assertEquals(0, store.entries.value.single().attemptCount)
        replayer.replay("u1")
        assertEquals(1, store.entries.value.single().attemptCount)
    }
}
