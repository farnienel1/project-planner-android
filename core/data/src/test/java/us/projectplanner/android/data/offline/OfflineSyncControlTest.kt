package us.projectplanner.android.data.offline

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    private val engine = CannedEngine(cannedWaitingRules)
    private val sink = FakeSink()
    private val file = MemoryOutboxFile()
    private val store = OutboxStore(engine, file, Dispatchers.Unconfined)
    private val online = MutableStateFlow(true)

    private fun TestScope.parts(): Pair<OutboxReplayer, OfflineSyncControl> {
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
            waiting = WaitingChanges(engine, { "o1" }, now = { 1L }),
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

    /**
     * The signal is back and a pass began by itself; it still asks which companies are theirs, and sends nothing yet. Sync now
     * said at once that both changes were still waiting; it waits for that pass, and only the other company's is left.
     */
    @Test fun syncBeforeSignOutWaitsForAPassStillAtItsChecks() = runTest {
        val companies = CompletableDeferred<List<String>>()
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
            waiting = WaitingChanges(engine, { "o1" }, { companies.await() }, now = { 1L }),
        )
        val control = OfflineSyncControl(store, replayer, online, backgroundScope, finishSyncMillis = 5_000)
        store.enqueue(partialEntry(id = "a"))
        store.enqueue(partialEntry(id = "b", path = "users/b", organizationId = "o2"))
        backgroundScope.launch { replayer.replay("u1") }
        runCurrent()
        assertTrue(replayer.passRunning.value)
        assertFalse("nothing is being sent yet", replayer.syncing.value)
        backgroundScope.launch {
            delay(1_000)
            companies.complete(listOf("o1", "o2"))
        }
        assertEquals(1, control.syncBeforeSignOut("u1"))
        assertEquals(listOf("b"), control.entries.value.map { it.id })
        assertEquals(1, sink.written.size)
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
        replayer.signedIn("u1")
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        store.enqueue(partialEntry(id = "a"))
        replayer.replay("u1")
        store.enqueue(partialEntry(id = "b", path = "users/b"))
        assertEquals(1, control.refused.value.size)
        control.clearOnSignOut()
        assertTrue(control.entries.value.isEmpty())
        assertTrue(control.refused.value.isEmpty())
    }

    /**
     * RULEBOOK §2 "Signed out by the app" and §29: a chosen sign-out removes the person's own changes and site audit drafts; one
     * the app makes keeps them all, out of sight, and says how many (the site audits still to send too).
     */
    @Test fun onlyAChosenSignOutClearsTheQueueAndTheDrafts() = runTest {
        for (chosen in listOf(false, true)) {
            val (replayer, _) = parts()
            var draftsCleared = false
            val audits = object : AlsoWaiting {
                override val waiting = MutableStateFlow(2)
                override suspend fun sendAll() = Unit
            }
            val control = OfflineSyncControl(store, replayer, online, backgroundScope, alsoClear = { draftsCleared = true }, others = audits)
            replayer.signedIn("u1")
            store.enqueue(partialEntry(id = "a"))
            assertEquals(if (chosen) 0 else 3, control.clearOnSignOut(chosen))
            replayer.signedIn(null)
            assertEquals(chosen, draftsCleared)
            assertTrue("nobody sees it", control.entries.value.isEmpty())
            replayer.signedIn("u1")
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
        replayer.signedIn("u1")
        store.enqueue(partialEntry(id = "a"))
        replayer.replay("u1")
        control.clearOnSignOut()
        replayer.signedIn("u2")
        sink.finish!!(Refusal("unavailable"))
        testScheduler.runCurrent()
        assertTrue(control.entries.value.isEmpty())
        assertTrue(control.refused.value.isEmpty())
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

    /** A pass on a phone whose queue file can't be saved ends "Syncing…" and lets the refresh return. */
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

    /** The same when the pass throws (here: the queue file can't even be read). */
    @Test fun aPassThatCannotReadTheQueueNeverLeavesTheSpinnerOn() = runTest {
        val unreadable = object : OutboxFile {
            override fun read(): String? = throw java.io.IOException("I/O error")
            override fun write(text: String) = Unit
            override fun keepAside(text: String) = Unit
        }
        val broken = OutboxStore(engine, unreadable, Dispatchers.Unconfined)
        val replayer = OutboxReplayer(broken, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope)
        val control = OfflineSyncControl(broken, replayer, online, backgroundScope, finishSyncMillis = 5_000)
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
