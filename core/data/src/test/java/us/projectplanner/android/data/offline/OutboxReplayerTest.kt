package us.projectplanner.android.data.offline

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal

class OutboxReplayerTest {
    private val engine = CannedEngine(cannedOfflineRules)
    private val sink = FakeSink()
    private val store = OutboxStore(engine, MemoryOutboxFile())
    private val replayer = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine) { 42L }

    @Test fun nobodySignedInSendsNothing() = runTest {
        store.enqueue(partialEntry())
        assertEquals(ReplayReport(0, 0, 0), replayer.replay(null))
        assertTrue(sink.written.isEmpty())
        assertEquals(1, store.entries.value.size)
    }

    @Test fun aQueuedChangeIsSentAsAnOfflineReplayAndLeavesTheQueue() = runTest {
        store.enqueue(partialEntry(set = mapOf("firstName" to "Ann"), remove = listOf("nickname")))
        assertEquals(ReplayReport(1, 0, 0), replayer.replay("u1"))
        val (path, fields) = sink.written.single()
        assertEquals("users/u1", path)
        assertEquals("Ann", fields["firstName"])
        assertEquals("DELETE", fields["nickname"])
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertTrue(store.entries.value.isEmpty())
        assertTrue("syncWriteAllowed" in engine.calls)
    }

    @Test fun aChangeWithoutMetadataIsSentWithoutIt() = runTest {
        store.enqueue(partialEntry(actionId = "notifications.own_toggles", withMetadata = false))
        replayer.replay("u1")
        assertEquals(setOf("firstName"), sink.written.single().second.keys)
    }

    @Test fun anotherAccountsChangeIsNeverWrittenAndLeavesTheQueue() = runTest {
        store.enqueue(partialEntry(id = "theirs", userId = "u2"))
        assertEquals(ReplayReport(0, 0, 1), replayer.replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        val refused = replayer.refused.value.single()
        assertEquals("theirs", refused.entry.id)
        assertEquals(42L, refused.atMs)
        replayer.acknowledge(setOf("theirs"))
        assertTrue(replayer.refused.value.isEmpty())
    }

    @Test fun aWriteFirestoreHoldsLeavesTheQueueAndIsNotSentAgain() = runTest {
        sink.answerAtOnce = null
        store.enqueue(partialEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        replayer.replay("u1")
        assertEquals(1, sink.written.size)
    }

    @Test fun aDeletedDocumentIsAFinalRefusalWithTheRulebooksMessage() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("not-found"))
        store.enqueue(partialEntry(id = "a"))
        assertEquals(ReplayReport(0, 0, 1), replayer.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        assertEquals("This was deleted on another device.", replayer.refused.value.single().message)
    }

    @Test fun aPermissionRefusalIsFinalWhenTheRulebookSaysSo() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        store.enqueue(partialEntry(id = "a"))
        assertEquals(ReplayReport(0, 0, 1), replayer.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        assertTrue("replayRefusedIsFinal" in engine.calls)
    }

    @Test fun aPassingFailureStaysQueuedAndCountsUntilTheLimit() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        store.enqueue(partialEntry(id = "a"))
        repeat(OutboxReplayer.MAX_ATTEMPTS) { assertEquals(ReplayReport(0, 1, 0), replayer.replay("u1")) }
        assertEquals(OutboxReplayer.MAX_ATTEMPTS, store.entries.value.single().attemptCount)
        // At the limit it waits for Retry or Discard: not sent again.
        replayer.replay("u1")
        assertEquals(OutboxReplayer.MAX_ATTEMPTS, sink.written.size)
        replayer.retry("a")
        sink.answerAtOnce = Result.success(Unit)
        assertEquals(ReplayReport(1, 0, 0), replayer.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun discardRemovesAChangeUnsent() = runTest {
        store.enqueue(partialEntry(id = "a"))
        replayer.discard("a")
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun withoutARulebookAnswerThePassStopsAndNothingCounts() = runTest {
        val bare = CannedEngine(cannedOfflineRules - "syncWriteAllowed")
        val s = OutboxStore(bare, MemoryOutboxFile())
        val r = OutboxReplayer(s, FirestoreWriter(bare, sink, PendingWrites(), waitMillis = 1_000), bare)
        s.enqueue(partialEntry(id = "a"))
        s.enqueue(partialEntry(id = "b", path = "users/other"))
        assertEquals(ReplayReport(0, 0, 0), r.replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf(0, 0), s.entries.value.map { it.attemptCount })
        assertNull(s.entries.value.first().lastError)
    }

    @Test fun anOperationFromANewerBuildIsKeptAndNotCounted() = runTest {
        store.enqueue(partialEntry(id = "a").copy(operation = "bookingCreate"))
        assertEquals(ReplayReport(0, 1, 0), replayer.replay("u1"))
        assertEquals(0, store.entries.value.single().attemptCount)
        assertTrue(sink.written.isEmpty())
    }
}
