package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal

class OutboxSyncTest {
    @Test fun aPassRunsOnlyWhenOnlineSignedInAndTheRulesAreRunning() = runTest(UnconfinedTestDispatcher()) {
        val engine = CannedEngine(cannedOfflineRules)
        val sink = FakeSink()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
        )
        val online = MutableStateFlow(false)
        val uid = MutableStateFlow<String?>(null)
        val ready = MutableStateFlow(false)
        OutboxSync(online, uid, ready, store.changes, replayer).start(backgroundScope)

        store.enqueue(partialEntry(id = "a", path = "users/a"))
        uid.value = "u1"
        online.value = true
        testScheduler.runCurrent()
        assertEquals(0, sink.written.size) // the rulebook is still starting

        ready.value = true
        testScheduler.runCurrent()
        assertEquals(1, sink.written.size)

        // Queued while already online: sent without waiting for a reconnect.
        store.enqueue(partialEntry(id = "b", path = "users/b"))
        testScheduler.runCurrent()
        assertEquals(2, sink.written.size)

        uid.value = null
        store.enqueue(partialEntry(id = "c", path = "users/c"))
        testScheduler.runCurrent()
        assertEquals(2, sink.written.size) // signed out

        online.value = false
        uid.value = "u1"
        testScheduler.runCurrent()
        assertEquals(2, sink.written.size) // offline

        online.value = true
        testScheduler.runCurrent()
        assertEquals(3, sink.written.size)
    }

    /** A forced sign-out (a revoked session) clears the queue too, as every iOS sign-out does. */
    @Test fun anySignOutClearsTheQueue() = runTest(UnconfinedTestDispatcher()) {
        val engine = CannedEngine(cannedOfflineRules)
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, FakeSink(), PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
        )
        val uid = MutableStateFlow<String?>("u1")
        OutboxSync(MutableStateFlow(false), uid, MutableStateFlow(true), store.changes, replayer).start(backgroundScope)
        store.enqueue(partialEntry(id = "a"))
        testScheduler.runCurrent()
        assertEquals(1, store.entries.value.size)
        uid.value = null
        testScheduler.runCurrent()
        assertEquals(0, store.entries.value.size)
    }

    /** iOS `willEnterForegroundNotification` → `refreshConnectionAndSync`: a return to the app sends what is waiting. */
    @Test fun comingBackToTheAppStartsAPass() = runTest(UnconfinedTestDispatcher()) {
        val engine = CannedEngine(cannedOfflineRules)
        val sink = FakeSink()
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
        )
        val online = MutableStateFlow(true)
        val sync = OutboxSync(online, MutableStateFlow("u1"), MutableStateFlow(true), store.changes, replayer)
        sync.start(backgroundScope)
        // A change that failed once (the server didn't answer) waits in the queue with nothing new to trigger a pass.
        sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        store.enqueue(partialEntry(id = "a", path = "users/a"))
        testScheduler.runCurrent()
        assertEquals(1, sink.written.size)
        assertEquals(1, store.entries.value.size)

        sink.answerAtOnce = Result.success(Unit)
        sync.appForegrounded()
        testScheduler.runCurrent()
        assertEquals(2, sink.written.size)
        assertEquals(0, store.entries.value.size)

        // Offline, a return sends nothing; the connection coming back does.
        online.value = false
        store.enqueue(partialEntry(id = "b", path = "users/b"))
        sync.appForegrounded()
        testScheduler.runCurrent()
        assertEquals(2, sink.written.size)
        online.value = true
        testScheduler.runCurrent()
        assertEquals(3, sink.written.size)
    }
}
