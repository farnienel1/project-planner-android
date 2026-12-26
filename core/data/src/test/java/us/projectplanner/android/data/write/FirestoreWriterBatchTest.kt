package us.projectplanner.android.data.write

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.SyncWriteTrigger

/** [FirestoreWriter.batch]: several documents all or nothing, with the single writes' wait, Pending sync and refusals. */
class FirestoreWriterBatchTest {
    private val engine = CannedEngine(cannedWriteRules)
    private val pending = PendingWrites()
    private val fields = JsonObject(mapOf("status" to JsonPrimitive("approved")))

    private fun writer(sink: FakeSink, guard: CreateGuard = CreateGuard.App) =
        FirestoreWriter(engine, sink, pending, waitMillis = 1_000, createGuard = guard)

    private val set = BatchWrite.SetDocument("organizations/o1/warningResolutions/k1", fields, withMetadata = true, serverTimeFields = listOf("resolvedAt"))
    private val bare = BatchWrite.SetDocument("organizations/o1/fileReports/r1", fields, withMetadata = false)
    private val update = BatchWrite.UpdateDocument(
        "organizations/o1/materialCatalogue/c1",
        RulebookWrite(JsonObject(mapOf("name" to JsonPrimitive("Plaster"))), remove = listOf("old")),
        withMetadata = true,
    )
    private val delete = BatchWrite.DeleteDocument("organizations/o1/acceptedBookingClashes/a|b")

    @Test fun setsUpdatesAndDeletesGoInOneBatch() = runTest {
        val sink = FakeSink()
        val result = writer(sink).batch(listOf(set, bare, update, delete), "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(WriteResult.Saved, result)
        val ops = sink.batches.single()
        assertEquals(4, ops.size)
        assertEquals(
            SinkOp.SetDoc(
                "organizations/o1/warningResolutions/k1",
                mapOf("status" to "approved", "resolvedAt" to "SERVER_TIME", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
                merge = false,
            ),
            ops[0],
        )
        // No metadata where the operation does not ask for it (a document whose rules refuse it).
        assertEquals(SinkOp.SetDoc("organizations/o1/fileReports/r1", mapOf("status" to "approved"), merge = false), ops[1])
        assertEquals(
            SinkOp.UpdateDoc(
                "organizations/o1/materialCatalogue/c1",
                mapOf("name" to "Plaster", "old" to "DELETE", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            ),
            ops[2],
        )
        assertEquals(SinkOp.DeleteDoc("organizations/o1/acceptedBookingClashes/a|b"), ops[3])
        // The metadata is asked once for the whole batch.
        assertEquals(1, engine.calls.count { it == "writeMetadataFields" })
    }

    @Test fun aMergedSetStaysAMerge() = runTest {
        val sink = FakeSink()
        writer(sink).batch(listOf(set.copy(merge = true)), "u1", SyncWriteTrigger.USER_ACTION)
        assertTrue((sink.batches.single().single() as SinkOp.SetDoc).merge)
    }

    @Test fun anEmptyUpdateIsLeftOutAndNothingLeftWritesNothing() = runTest {
        val sink = FakeSink()
        val empty = BatchWrite.UpdateDocument("organizations/o1/materialCatalogue/c1", RulebookWrite(JsonObject(emptyMap())), withMetadata = true)
        assertEquals(WriteResult.NothingToWrite, writer(sink).batch(listOf(empty), "u1", SyncWriteTrigger.USER_ACTION))
        assertEquals(WriteResult.NothingToWrite, writer(sink).batch(emptyList(), "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.batches.isEmpty())
        assertEquals(WriteResult.Saved, writer(sink).batch(listOf(empty, delete), "u1", SyncWriteTrigger.USER_ACTION))
        assertEquals(listOf(SinkOp.DeleteDoc(delete.path)), sink.batches.single())
    }

    @Test fun aGuardedSetStopsTheWholeBatch() = runTest {
        val sink = FakeSink()
        val booking = BatchWrite.SetDocument("organizations/o1/bookings/n1", fields, withMetadata = true)
        assertEquals(WriteResult.NotAllowed, writer(sink).batch(listOf(set, booking), "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.batches.isEmpty())
    }

    /**
     * Rulebook 1.123.0: the same booking goes through as a create builder's document ([BatchWrite.CreateDocument]),
     * beside the other operations, with its Timestamp fields as Timestamps.
     */
    @Test fun aBookingCreateDocumentGoesInTheBatchWhereAPlainSetCannot() = runTest {
        val sink = FakeSink()
        val doc = createDocumentOf(BOOKING_CREATE_ANSWER)
        val create = BatchWrite.CreateDocument("organizations/o1/bookings/${doc.documentId}", doc)
        assertEquals(WriteResult.Saved, writer(sink).batch(listOf(set, create, delete), "u1", SyncWriteTrigger.USER_ACTION))
        val ops = sink.batches.single()
        assertEquals(3, ops.size)
        val written = (ops[1] as SinkOp.SetDoc)
        assertFalse(written.merge)
        assertEquals("TIMESTAMP(1797206400000)", written.fields["date"])
        assertEquals("SERVER_TIME", written.fields["updatedAt"])
        assertEquals(1, engine.calls.count { it == "writeMetadataFields" })
    }

    /**
     * New documents only, saved with their answer lost and refused when Firestore sent them again: they are looked for on the
     * server, as one is (known issue #1493). A batch with anything else in it stays the refusal it was.
     */
    @Test fun newDocumentsSavedWithTheirAnswerLostAreSaved() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val doc = createDocumentOf(BOOKING_CREATE_ANSWER)
        val create = BatchWrite.CreateDocument("organizations/o1/bookings/${doc.documentId}", doc)
        suspend fun send(vararg ops: BatchWrite) = writer(sink).batch(ops.toList(), "u1", SyncWriteTrigger.USER_ACTION)
        assertTrue("nothing there: refused", send(create) is WriteResult.Failed)
        val sent = (sink.batches.single().single() as SinkOp.SetDoc).fields
        sink.onServer[create.path] = JsonObject(sent.mapValues { (_, v) -> if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v as String) })
        assertEquals(WriteResult.Saved, send(create))
        sink.looked.clear()
        assertTrue(send(create, delete) is WriteResult.Failed)
        assertTrue(send(set) is WriteResult.Failed)
        assertTrue(sink.looked.isEmpty())
    }

    @Test fun aDottedKeyInASetStopsTheWholeBatch() = runTest {
        val sink = FakeSink()
        val dotted = BatchWrite.SetDocument("organizations/o1/x/1", JsonObject(mapOf("a.b" to JsonPrimitive(1))), withMetadata = false)
        assertEquals(WriteResult.NotAllowed, writer(sink).batch(listOf(set, dotted), "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun moreThanFirestoresLimitWritesNothing() = runTest {
        val sink = FakeSink()
        val many = (0..FirestoreWriter.MAX_BATCH_OPERATIONS).map { BatchWrite.DeleteDocument("organizations/o1/x/$it") }
        assertEquals(WriteResult.NotAllowed, writer(sink).batch(many, "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.batches.isEmpty())
        assertEquals(WriteResult.Saved, writer(sink).batch(many.drop(1), "u1", SyncWriteTrigger.USER_ACTION))
    }

    @Test fun aTriggerTheRulebookRefusesOrNoAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(WriteResult.NotAllowed, writer(sink).batch(listOf(set), "u1", "background"))
        val silent = FirestoreWriter(CannedEngine(emptyMap()), sink, pending, waitMillis = 1_000)
        assertEquals(WriteResult.RulesUnavailable, silent.batch(listOf(set), "u1", SyncWriteTrigger.USER_ACTION))
        val noMetadata = FirestoreWriter(CannedEngine(cannedWriteRules - "writeMetadataFields"), sink, pending, waitMillis = 1_000)
        assertEquals(WriteResult.RulesUnavailable, noMetadata.batch(listOf(set), "u1", SyncWriteTrigger.USER_ACTION))
        // A batch that needs no metadata does not ask for it.
        assertEquals(WriteResult.Saved, noMetadata.batch(listOf(bare, delete), "u1", SyncWriteTrigger.USER_ACTION))
        assertEquals(1, sink.batches.size)
    }

    @Test fun aSlowServerMarksEveryDocumentPendingUntilTheBatchLands() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        var late: Throwable? = Refusal("unset")
        val result = writer(sink).batch(listOf(set, delete), "u1", SyncWriteTrigger.USER_ACTION) { late = it }
        assertEquals(WriteResult.PendingSync, result)
        assertTrue(pending.isPending(set.path))
        assertTrue(pending.isPending(delete.path))
        sink.finish!!(null)
        assertEquals(null, late)
        assertFalse(pending.isPending(set.path))
        assertFalse(pending.isPending(delete.path))
    }

    /** Known issue #128: a batch that asks for the server's answer (the PAYE claim review) never waits for ever. */
    @Test fun aBatchThatWaitsForTheServerIsPendingSyncAtTheLimitWhenItNeverAnswers() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        var late: Throwable? = Refusal("unset")
        val result = writer(sink).batch(listOf(set, delete), "u1", SyncWriteTrigger.USER_ACTION, wait = null) { late = it }
        assertEquals(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, testScheduler.currentTime)
        assertEquals(WriteResult.PendingSync, result)
        assertTrue(pending.isPending(set.path))
        assertTrue(pending.isPending(delete.path))
        sink.finish!!(null)
        assertEquals(null, late)
        assertFalse(pending.isPending(set.path))
        assertEquals(1, sink.batches.size)
    }

    @Test fun aBatchWithAnUpdateOfAMissingDocumentIsTheRulebooksRefusal() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("not-found")) }
        val result = writer(sink).batch(listOf(set, update), "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(WriteResult.Refused("This was deleted on another device."), result)
    }

    @Test fun aBatchOfSetsAndDeletesIsReadAsACreate() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val result = writer(sink).batch(listOf(set, delete), "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(WriteResult.Failed("refused: permission-denied", "permission-denied"), result)
        val gone = FakeSink().apply { answerAtOnce = Result.failure(Refusal("not-found")) }
        assertEquals(WriteResult.Failed("refused: not-found", "not-found"), writer(gone).batch(listOf(set), "u1", SyncWriteTrigger.USER_ACTION))
    }

    @Test fun aBareDeleteOfABookingStopsTheWholeBatch() = runTest {
        for (collection in listOf("bookings", "managerSiteBookings", "subcontractorBookings")) {
            val sink = FakeSink()
            val result = writer(sink).batch(listOf(delete, BatchWrite.DeleteDocument("organizations/o1/$collection/b1")), "u1", SyncWriteTrigger.USER_ACTION)
            assertEquals(collection, WriteResult.NotAllowed, result)
            assertTrue(sink.batches.isEmpty())
        }
        // Even with the create guard off: the tombstone rule is the writer's own.
        val sink = FakeSink()
        assertEquals(WriteResult.NotAllowed, writer(sink, CreateGuard { true }).batch(listOf(BatchWrite.DeleteDocument("organizations/o1/bookings/b1")), "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.batches.isEmpty())
    }

    /**
     * Leave is not tombstoned: the rulebook's `TOMBSTONED_BOOKING_COLLECTIONS` (1.133.0) is `bookings`,
     * `managerSiteBookings`, `subcontractorBookings`, so removing your own leave (P300) is a bare delete, as iOS
     * `deleteHolidayBooking`.
     */
    @Test fun aLeaveRecordIsABareDelete() = runTest {
        assertEquals(setOf("bookings", "managerSiteBookings", "subcontractorBookings"), FirestoreWriter.DELETED_WITH_TOMBSTONE)
        val sink = FakeSink()
        val result = writer(sink).batch(listOf(BatchWrite.DeleteDocument("organizations/o1/holidayBookings/h1")), "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(WriteResult.Saved, result)
        assertEquals(1, sink.batches.size)
    }

    private fun sets(n: Int) = (1..n).map { BatchWrite.SetDocument("organizations/o1/materialCatalogue/c$it", fields, withMetadata = true) }

    @Test fun manyOperationsGoInChunksOfFiveHundred() = runTest {
        val sink = FakeSink()
        val result = writer(sink).batchInChunks(sets(1_201), "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(ChunkedWriteResult(1_201, 1_201, pendingSync = false, stoppedWith = null), result)
        assertEquals(listOf(500, 500, 201), sink.batches.map { it.size })
    }

    @Test fun aChunkIsCutBeforeTenMebibytes() = runTest {
        val sink = FakeSink()
        // About 1 MiB of text per document: a chunk holds only a few.
        val big = JsonObject(mapOf("notes" to JsonPrimitive("x".repeat(1_000_000))))
        val ops = (1..10).map { BatchWrite.SetDocument("organizations/o1/materialCatalogue/c$it", big, withMetadata = false) }
        val result = writer(sink).batchInChunks(ops, "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(10, result.written)
        assertTrue("${sink.batches.map { it.size }}", sink.batches.size > 1)
        assertTrue(sink.batches.all { it.size <= 4 })
        assertEquals(10, sink.batches.sumOf { it.size })
    }

    @Test fun theRunStopsAtTheFirstRefusedChunkAndCountsWhatWasWritten() = runTest {
        val sink = FakeSink()
        var commits = 0
        sink.onUpdate = { _ -> }
        val failing = object : WriteSink by sink {
            override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) {
                commits++
                if (commits == 2) onComplete(Refusal("permission-denied")) else sink.commitBatch(ops, onComplete)
            }
        }
        val result = FirestoreWriter(engine, failing, pending, waitMillis = 1_000).batchInChunks(sets(1_201), "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(500, result.written)
        assertEquals(1_201, result.total)
        assertEquals("permission-denied", (result.stoppedWith as WriteResult.Failed).code)
        // The third chunk was never sent.
        assertEquals(2, commits)
    }

    @Test fun progressIsHeardAfterEachChunkThatWentAndNotForARefusedOne() = runTest {
        val sink = FakeSink()
        val heard = mutableListOf<Int>()
        writer(sink).batchInChunks(sets(1_201), "u1", SyncWriteTrigger.USER_ACTION) { heard += it }
        assertEquals(listOf(500, 1_000, 1_201), heard)

        var commits = 0
        val failing = object : WriteSink by FakeSink() {
            override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) {
                commits++
                onComplete(if (commits == 2) Refusal("permission-denied") else null)
            }
        }
        val stopped = mutableListOf<Int>()
        FirestoreWriter(engine, failing, pending, waitMillis = 1_000).batchInChunks(sets(1_201), "u1", SyncWriteTrigger.USER_ACTION) { stopped += it }
        assertEquals(listOf(500), stopped)
    }

    @Test fun aChunkHeldAsPendingSyncCountsAsWrittenAndTheRunGoesOn() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        val result = writer(sink).batchInChunks(sets(600), "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(ChunkedWriteResult(600, 600, pendingSync = true, stoppedWith = null), result)
        assertEquals(listOf(500, 100), sink.batches.map { it.size })
    }
}
