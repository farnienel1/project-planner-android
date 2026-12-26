package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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

    /**
     * RULEBOOK §2 "Signed out by the app" (1.190.0, point 46): a sign-out nobody chose (a revoked session) keeps the changes
     * for the person who made them, out of the next person's sight, says how many, and sends them when that person is back.
     */
    @Test fun aSignOutNobodyChoseKeepsTheQueueForThatPerson() = runTest(UnconfinedTestDispatcher()) {
        val engine = CannedEngine(cannedWaitingRules)
        val sink = FakeSink().apply { docs["users/u1"] = json("Old") }
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope, waiting = WaitingChanges(engine, { "o1" }, now = { 1L }),
        )
        val uid = MutableStateFlow<String?>("u1")
        val online = MutableStateFlow(false)
        val kept = mutableListOf<Int>()
        val audits = object : AlsoWaiting {
            override val waiting = MutableStateFlow(0)
            override suspend fun waitingFor(userId: String) = if (userId == "u1") 2 else 0
            override suspend fun sendAll() = Unit
        }
        OutboxSync(online, uid, MutableStateFlow(true), store.changes, replayer, others = audits, onKept = { kept += it }).start(backgroundScope)
        store.enqueue(partialEntry(id = "a", before = mapOf("firstName" to "Old")))
        testScheduler.runCurrent()
        uid.value = null
        testScheduler.runCurrent()
        assertEquals("the change and the two site audits", listOf(3), kept)
        assertEquals("nobody sees it", 0, store.entries.value.size)
        online.value = true
        uid.value = "u2"
        testScheduler.runCurrent()
        assertEquals("never as somebody else", 0, sink.written.size)
        assertEquals(0, store.entries.value.size)
        uid.value = "u1"
        testScheduler.runCurrent()
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
        assertEquals("u1", sink.written.single().second["updatedBy"])
        assertEquals(0, store.everyEntry.value.size)
    }

    /** A change kept for another company goes when that company is opened, not before. */
    @Test fun openingItsCompanySendsWhatWaitsForIt() = runTest(UnconfinedTestDispatcher()) {
        val engine = CannedEngine(cannedWaitingRules)
        val sink = FakeSink()
        val open = MutableStateFlow<String?>("o2")
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
        val replayer = OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope, waiting = WaitingChanges(engine, { open.value }, now = { 1L }),
        )
        OutboxSync(MutableStateFlow(true), MutableStateFlow("u1"), MutableStateFlow(true), store.changes, replayer, openOrganizationId = open).start(backgroundScope)
        store.enqueue(partialEntry(id = "a"))
        testScheduler.runCurrent()
        assertEquals(0, sink.written.size)
        assertEquals("still theirs to see", 1, store.entries.value.size)
        open.value = "o1"
        testScheduler.runCurrent()
        assertEquals(1, sink.written.size)
    }

    private fun json(firstName: String) = JsonObject(mapOf("firstName" to JsonPrimitive(firstName)))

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
