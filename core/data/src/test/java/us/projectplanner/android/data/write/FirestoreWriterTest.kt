package us.projectplanner.android.data.write

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.SyncWriteTrigger

/** The writer's plumbing with a stand-in engine and sink (WriteFakes.kt). */
class FirestoreWriterTest {
    private val rules = cannedWriteRules
    private val write = RulebookWrite(JsonObject(mapOf("name" to JsonPrimitive("A"))), listOf("old"))

    private fun writer(sink: FakeSink, engine: CannedEngine = CannedEngine(rules), pending: PendingWrites = PendingWrites()) =
        FirestoreWriter(engine, sink, pending, waitMillis = 1_000)

    @Test fun aUserActionWritesTheFieldsWithMetadata() = runTest {
        val sink = FakeSink()
        val result = writer(sink).update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals(WriteResult.Saved, result)
        val (path, fields) = sink.written.single()
        assertEquals("users/u1", path)
        assertEquals(
            mapOf("name" to "A", "old" to "DELETE", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            fields,
        )
    }

    /** RULEBOOK §13: marking a notification read writes `isRead` only (`notificationReadWriteFields`). */
    @Test fun withoutMetadataOnlyTheBuildersFieldsAreWritten() = runTest {
        val sink = FakeSink()
        writer(sink).update(
            "organizations/o/notifications/n",
            RulebookWrite(JsonObject(mapOf("isRead" to JsonPrimitive(true)))),
            "u1",
            SyncWriteTrigger.USER_ACTION,
            withMetadata = false,
        )
        assertEquals(mapOf("isRead" to true), sink.written.single().second)
    }

    @Test fun aTriggerTheRulebookRefusesWritesNothing() = runTest {
        val sink = FakeSink()
        val result = writer(sink).update("users/u1", write, "u1", "listenerSnapshot", withMetadata = true)
        assertEquals(WriteResult.NotAllowed, result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noRulebookAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(
            WriteResult.RulesUnavailable,
            writer(sink, CannedEngine(emptyMap())).update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = false),
        )
        assertEquals(
            WriteResult.RulesUnavailable,
            writer(sink, CannedEngine(rules - "writeMetadataFields"))
                .update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true),
        )
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anEmptyWriteWritesNothing() = runTest {
        val sink = FakeSink()
        val result = writer(sink)
            .update("users/u1", RulebookWrite(JsonObject(emptyMap())), "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals(WriteResult.NothingToWrite, result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aSlowServerIsPendingSyncUntilTheWriteLands() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val pending = PendingWrites()
        val heard = mutableListOf<Throwable?>()
        val result = writer(sink, pending = pending)
            .update("users/U1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true, onSettledAfterTimeout = { heard += it })
        assertEquals(WriteResult.PendingSync, result)
        assertTrue(pending.isPending("users/u1"))
        sink.finish!!(null)
        assertFalse(pending.isPending("users/u1"))
        assertEquals(listOf<Throwable?>(null), heard)
        assertEquals(1, sink.written.size) // never sent twice
    }

    @Test fun aLateRefusalIsHeardByTheCaller() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val heard = mutableListOf<Throwable?>()
        writer(sink).update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true, onSettledAfterTimeout = { heard += it })
        val refusal = Refusal("permission-denied")
        sink.finish!!(refusal)
        assertEquals(listOf<Throwable?>(refusal), heard)
    }

    @Test fun anAnswerInTimeIsNotReportedAgain() = runTest {
        val heard = mutableListOf<Throwable?>()
        writer(FakeSink()).update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true, onSettledAfterTimeout = { heard += it })
        assertTrue(heard.isEmpty())
    }

    @Test fun withNoWaitLimitItWaitsForTheServerUpToTheServerAnswerLimit() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val pending = PendingWrites()
        val job = async {
            writer(sink, pending = pending).update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null)
        }
        testScheduler.advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS - 1)
        testScheduler.runCurrent()
        assertFalse(job.isCompleted)
        assertFalse(pending.isPending("users/u1"))
        sink.finish!!(null)
        assertEquals(WriteResult.Saved, job.await())
    }

    /** Known issue #128: a server that never answers (a sign-out or account switch mid-save) ends the wait. */
    @Test fun withNoWaitLimitAServerThatNeverAnswersFailsAtTheLimitNotPendingSync() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val pending = PendingWrites()
        val heard = mutableListOf<Throwable?>()
        val job = async {
            writer(sink, pending = pending)
                .update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null, onSettledAfterTimeout = { heard += it })
        }
        testScheduler.advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS)
        testScheduler.runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(
            WriteResult.Failed(FirestoreWriter.TRY_AGAIN_MESSAGE, FirestoreWriter.SERVER_ANSWER_TIMED_OUT_CODE, stillHeld = true),
            job.await(),
        )
        assertEquals(60_000L, FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS)
        assertEquals("deadline-exceeded", FirestoreWriter.SERVER_ANSWER_TIMED_OUT_CODE)
        // Firestore still holds the write: its document shows Pending sync until it lands, and it is never sent twice.
        assertTrue(pending.isPending("users/u1"))
        sink.finish!!(null)
        assertFalse(pending.isPending("users/u1"))
        assertEquals(listOf<Throwable?>(null), heard)
        assertEquals(1, sink.written.size)
    }

    @Test fun theServerAnswerLimitIsTheWritersOwnAndOnlyForWaitNull() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val short = FirestoreWriter(CannedEngine(rules), sink, PendingWrites(), waitMillis = 1_000, serverAnswerMillis = 5_000)
        val bounded = async { short.update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null) }
        testScheduler.advanceTimeBy(4_999)
        testScheduler.runCurrent()
        assertFalse(bounded.isCompleted)
        testScheduler.advanceTimeBy(1)
        testScheduler.runCurrent()
        assertEquals(FirestoreWriter.SERVER_ANSWER_TIMED_OUT_CODE, (bounded.await() as WriteResult.Failed).code)
        // A save with its own wait still reports Pending sync when that wait runs out, and is not a failure.
        val timed = short.update("users/u2", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals(WriteResult.PendingSync, timed)
    }

    @Test fun aServerRefusalWithinTheLimitIsStillTheServersAnswer() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val result = writer(sink).update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null)
        assertEquals("permission-denied", (result as WriteResult.Failed).code)
        assertFalse(result.stillHeld)
    }

    @Test fun aMissingDocumentIsRefusedWithTheRulebooksMessage() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("not-found")) }
        val result = writer(sink).update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals(WriteResult.Refused("This was deleted on another device."), result)
    }

    @Test fun aRefusalTheRulebookCannotReadIsNoAnswer() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("not-found")) }
        assertEquals(
            WriteResult.RulesUnavailable,
            writer(sink, CannedEngine(rules - "editOfMissingDocumentIsRefused"))
                .update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true),
        )
        assertEquals(
            WriteResult.RulesUnavailable,
            writer(sink, CannedEngine(rules - "EDIT_OF_MISSING_DOCUMENT_MESSAGE"))
                .update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true),
        )
    }

    @Test fun anotherRefusalIsFirestoresMessage() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val result = writer(sink).update("users/u1", write, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals(WriteResult.Failed("refused: permission-denied", "permission-denied"), result)
    }

    @Test fun pendingCountsEachWrite() {
        val pending = PendingWrites()
        pending.mark("a/b"); pending.mark("A/B")
        pending.settle("a/b")
        assertTrue(pending.isPending("a/b"))
        pending.settle("a/b")
        assertFalse(pending.isPending("a/b"))
        assertNull(pending.paths.value["a/b"])
    }

    /** The My list document: set-merged, server-time `updatedAt`, no metadata (web firestore.rules worksListPicks). */
    @Test fun aSetMergeWritesTheFieldsAndServerTimeOnly() = runTest {
        val sink = FakeSink()
        val fields = JsonObject(mapOf("projects" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("j1")))))
        val result = writer(sink).setMerge(
            path = "organizations/o/worksListPicks/u1", fields = fields, uid = "u1", trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = false, serverTimeFields = listOf("updatedAt"),
        )
        assertEquals(WriteResult.Saved, result)
        val (path, written, merge) = sink.sets.single()
        assertEquals("organizations/o/worksListPicks/u1", path)
        assertTrue(merge)
        assertEquals(mapOf("projects" to listOf("j1"), "updatedAt" to "SERVER_TIME"), written)
    }

    @Test fun aWholeDocumentSetDoesNotMerge() = runTest {
        val sink = FakeSink()
        writer(sink).setDocument(
            path = "users/u1/private/taxIds", fields = JsonObject(mapOf("vatNumber" to JsonPrimitive("GB1"))), uid = "u1",
            trigger = SyncWriteTrigger.USER_ACTION, withMetadata = false,
        )
        assertFalse(sink.sets.single().third)
    }

    /** RULEBOOK §1: dotted keys belong to partial updates only. */
    @Test fun aSetWithADottedKeyWritesNothing() = runTest {
        val sink = FakeSink()
        val result = writer(sink).setMerge(
            path = "users/u1", fields = JsonObject(mapOf("a.b" to JsonPrimitive(1))), uid = "u1",
            trigger = SyncWriteTrigger.USER_ACTION, withMetadata = false,
        )
        assertEquals(WriteResult.NotAllowed, result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aSetRefusedByTheRulebookTriggerWritesNothing() = runTest {
        val sink = FakeSink()
        val result = writer(sink).setDocument(
            path = "users/u1/private/taxIds", fields = JsonObject(mapOf("vatNumber" to JsonPrimitive("GB1"))), uid = "u1",
            trigger = "listenerSnapshot", withMetadata = false,
        )
        assertEquals(WriteResult.NotAllowed, result)
        assertTrue(sink.written.isEmpty())
    }
}
