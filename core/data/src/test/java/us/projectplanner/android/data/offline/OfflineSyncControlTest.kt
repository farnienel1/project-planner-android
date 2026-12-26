package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OfflineSyncControlTest {
    private val engine = CannedEngine(cannedOfflineRules)
    private val sink = FakeSink()
    private val file = MemoryOutboxFile()
    private val store = OutboxStore(engine, file, Dispatchers.Unconfined)
    private val online = MutableStateFlow(true)

    private fun TestScope.parts(): Pair<OutboxReplayer, OfflineSyncControl> {
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
        )
        return replayer to OfflineSyncControl(store, replayer, online, backgroundScope, finishSyncMillis = 5_000)
    }

    @Test fun syncBeforeSignOutSendsAndSaysNothingIsLeft() = runTest {
        val (_, control) = parts()
        store.enqueue(partialEntry(id = "a"))
        assertEquals(0, control.syncBeforeSignOut("u1"))
        assertEquals(1, sink.written.size)
    }

    @Test fun syncBeforeSignOutSaysWhatIsStillWaiting() = runTest {
        val (_, control) = parts()
        sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        store.enqueue(partialEntry(id = "a"))
        assertEquals(1, control.syncBeforeSignOut("u1"))
    }

    @Test fun syncBeforeSignOutNeverWaitsLongerThanTheLimit() = runTest {
        // The server never answers and the writer waits without limit: only the sign-out limit ends the wait.
        val slow = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 60_000), engine, backgroundScope,
        )
        val slowControl = OfflineSyncControl(store, slow, online, backgroundScope, finishSyncMillis = 5_000)
        sink.answerAtOnce = null
        store.enqueue(partialEntry(id = "a"))
        val start = testScheduler.currentTime
        assertEquals(1, slowControl.syncBeforeSignOut("u1"))
        assertEquals(5_000, testScheduler.currentTime - start)
    }

    /** iOS `PendingSyncCount`, `SignOutConfirmation`: submitted site audits count beside the queue and are tried before a sign-out and by "Retry now". */
    @Test fun waitingSiteAuditsCountAndAreTriedToo() = runTest {
        val replayer = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope)
        var tries = 0
        val audits = object : AlsoWaiting {
            override val waiting = MutableStateFlow(2)
            override suspend fun sendAll() { tries++; waiting.value = 1 }
        }
        val control = OfflineSyncControl(store, replayer, online, backgroundScope, finishSyncMillis = 5_000, others = audits)
        store.enqueue(partialEntry(id = "a"))
        assertEquals(3, control.waitingCount.first())
        assertEquals("the change went, one audit did not", 1, control.syncBeforeSignOut("u1"))
        assertEquals(1, tries)
        control.retryNow("u1")
        runCurrent()
        assertEquals(2, tries)
        online.value = false
        control.retryNow("u1")
        assertEquals("offline nothing is tried", 1, control.syncBeforeSignOut("u1"))
        assertEquals(2, tries)
    }

    @Test fun clearOnSignOutLeavesNothingForTheNextAccount() = runTest {
        val (replayer, control) = parts()
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        store.enqueue(partialEntry(id = "a"))
        replayer.replay("u1")
        store.enqueue(partialEntry(id = "b", path = "users/b"))
        assertEquals(1, control.refused.value.size)
        control.clearOnSignOut()
        assertTrue(control.entries.value.isEmpty())
        assertTrue(control.refused.value.isEmpty())
    }

    /** RULEBOOK §29: a chosen sign-out removes the person's site audit drafts, a forced one keeps them; so does the queue. */
    @Test fun onlyAChosenSignOutClearsTheDraftsAndTheQueue() = runTest {
        for (chosen in listOf(false, true)) {
            val replayer = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope)
            var draftsCleared = false
            val control = OfflineSyncControl(store, replayer, online, backgroundScope, alsoClear = { draftsCleared = true })
            store.enqueue(partialEntry(id = "a"))
            control.clearOnSignOut(chosen)
            assertEquals(chosen, draftsCleared)
            assertTrue("nothing for the next account", control.entries.value.isEmpty())
            store.signedIn("u1")
            assertEquals(if (chosen) emptyList() else listOf("a"), control.entries.value.map { it.id })
        }
    }

    @Test fun theTryLimitIsReadFromTheEntry() = runTest {
        val (_, control) = parts()
        assertTrue(control.reachedAttemptLimit(partialEntry(attempts = OutboxReplayer.MAX_ATTEMPTS)))
        assertFalse(control.reachedAttemptLimit(partialEntry(attempts = OutboxReplayer.MAX_ATTEMPTS - 1)))
    }

    @Test fun syncingIsTrueOnlyWhileAPassSendsSomething() = runTest {
        val (replayer, _) = parts()
        val seen = mutableListOf<Boolean>()
        sink.onUpdate = { seen += replayer.syncing.value }
        replayer.replay("u1")
        assertTrue(seen.isEmpty())
        store.enqueue(partialEntry(id = "a"))
        replayer.replay("u1")
        assertEquals(listOf(true), seen)
        assertFalse(replayer.syncing.value)
    }

    /** After a restart the saved queue is counted at once, offline too: the sign-out warning never misses it. */
    @Test fun theSavedQueueIsReadAtStart() = runTest {
        OutboxStore(engine, file, Dispatchers.Unconfined).enqueue(partialEntry(id = "a"))
        val fresh = OutboxStore(engine, file, Dispatchers.Unconfined)
        val replayer = OutboxReplayer(fresh, FirestoreWriter(engine, sink, PendingWrites()), engine, backgroundScope)
        online.value = false
        val control = OfflineSyncControl(fresh, replayer, online, backgroundScope)
        testScheduler.runCurrent()
        assertEquals(listOf("a"), control.entries.value.map { it.id })
    }

    /** Offline, nothing is handed to Firestore's own queue: the change stays in the sync list and the warning. */
    @Test fun offlineNothingIsSent() = runTest {
        val (_, control) = parts()
        store.enqueue(partialEntry(id = "a"))
        online.value = false
        control.retryNow("u1")
        testScheduler.runCurrent()
        assertEquals(1, control.syncBeforeSignOut("u1"))
        assertTrue(sink.written.isEmpty())
    }

    /** A write the server fails after a sign-out is not reported to, or queued for, the next account. */
    @Test fun aLateFailureAfterSignOutIsDropped() = runTest {
        val (replayer, control) = parts()
        sink.answerAtOnce = null
        store.enqueue(partialEntry(id = "a"))
        replayer.replay("u1")
        control.clearOnSignOut()
        replayer.signedIn("u2")
        sink.finish!!(Refusal("unavailable"))
        testScheduler.runCurrent()
        assertTrue(control.entries.value.isEmpty())
        assertTrue(control.refused.value.isEmpty())
    }

    /** A sign-out somebody chose takes their own changes, never what waits here for somebody else, and counts only theirs. */
    @Test fun aChosenSignOutLeavesSomebodyElsesChanges() = runTest {
        val (replayer, control) = parts()
        online.value = false
        store.enqueue(partialEntry(id = "a"))
        control.clearOnSignOut(chosen = false)
        replayer.takeUpAccount("u2")
        store.enqueue(partialEntry(id = "b", path = "users/u2", userId = "u2"))
        assertEquals(1, control.waitingCount.first())
        assertEquals(1, control.syncBeforeSignOut("u2"))
        control.clearOnSignOut()
        replayer.takeUpAccount("u1")
        assertEquals(listOf("a"), control.entries.value.map { it.id })
    }

    /** Signed out by the app while a change is on its way: it is not kept as well once the server has it. */
    @Test fun aChangeSentDuringAForcedSignOutIsNotKept() = runTest {
        val (replayer, control) = parts()
        store.enqueue(partialEntry(id = "a"))
        sink.onUpdate = { backgroundScope.launch { control.clearOnSignOut(chosen = false) }; testScheduler.runCurrent() }
        replayer.replay("u1")
        replayer.takeUpAccount("u1")
        assertEquals(1, sink.written.size)
        assertTrue(control.entries.value.isEmpty())
    }

    /** Home's ↻ Refresh and pull to refresh, online: what is waiting is sent before the call returns. */
    @Test fun refreshConnectionAndSyncSendsWhatIsWaitingWhenOnline() = runTest {
        val (_, control) = parts()
        store.enqueue(partialEntry(id = "a"))
        assertTrue(control.refreshConnectionAndSync("u1"))
        assertEquals(1, sink.written.size)
        assertTrue(control.entries.value.isEmpty())
        assertFalse(control.syncing.value)
    }

    /** Offline, the refresh sends nothing (iOS `refreshConnectionAndSync` syncs only when online) and returns at once. */
    @Test fun refreshConnectionAndSyncSendsNothingOffline() = runTest {
        val (_, control) = parts()
        store.enqueue(partialEntry(id = "a"))
        online.value = false
        val start = testScheduler.currentTime
        assertFalse(control.refreshConnectionAndSync("u1"))
        testScheduler.runCurrent()
        assertEquals(0, testScheduler.currentTime - start)
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf("a"), control.entries.value.map { it.id })
    }

    /** A pass already sending is waited for (iOS `performSync` is single-flight), so the spinner stays until it ends. */
    @Test fun refreshConnectionAndSyncWaitsForAPassAlreadySending() = runTest {
        val (replayer, control) = parts()
        sink.answerAtOnce = null
        store.enqueue(partialEntry(id = "a"))
        backgroundScope.launch { replayer.replay("u1") }
        testScheduler.runCurrent()
        assertTrue(control.syncing.value)
        val start = testScheduler.currentTime
        assertTrue(control.refreshConnectionAndSync("u1"))
        assertTrue(testScheduler.currentTime - start >= 1_000)
        assertFalse(control.syncing.value)
        assertTrue(sink.written.isNotEmpty())
    }

    /** A pass that throws mid-run (the queue file can't be saved) ends "Syncing…" and lets the refresh return. */
    @Test fun aPassThatThrowsNeverLeavesTheSpinnerOn() = runTest {
        val failing = object : OutboxFile {
            var fail = false
            private val inner = MemoryOutboxFile()
            override fun read(): String? = inner.read()
            override fun write(text: String) {
                if (fail) throw java.io.IOException("disk full")
                inner.write(text)
            }
            override fun keepAside(text: String) = inner.keepAside(text)
        }
        val broken = OutboxStore(engine, failing, Dispatchers.Unconfined)
        val replayer = OutboxReplayer(broken, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope)
        val control = OfflineSyncControl(broken, replayer, online, backgroundScope, finishSyncMillis = 5_000)
        broken.enqueue(partialEntry(id = "a"))
        failing.fail = true
        val start = testScheduler.currentTime
        assertTrue(control.refreshConnectionAndSync("u1"))
        assertTrue(testScheduler.currentTime - start < 5_000)
        assertFalse(replayer.syncing.value)
        assertFalse(replayer.passRunning.value)
    }

    /** A pass that never ends: the refresh still returns at the limit (as Sync now before sign-out). */
    @Test fun refreshConnectionAndSyncNeverWaitsLongerThanTheLimit() = runTest {
        val slow = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 60_000), engine, backgroundScope)
        val control = OfflineSyncControl(store, slow, online, backgroundScope, finishSyncMillis = 5_000)
        sink.answerAtOnce = null
        store.enqueue(partialEntry(id = "a"))
        val start = testScheduler.currentTime
        assertTrue(control.refreshConnectionAndSync("u1"))
        assertEquals(5_000, testScheduler.currentTime - start)
    }
}
