package us.projectplanner.android.data.write

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.SyncWriteTrigger

/**
 * [FirestoreWriter.createDocument], [TransactionWriter.createDocument], [BatchWrite.CreateDocument] and their one
 * converter [CreateDocumentFields] (RULEBOOK §1 "Create documents", 1.123.0). The builder answers are the 1.123.0
 * pack's (see CreateDocumentSamples.kt).
 */
class FirestoreWriterCreateDocumentTest {
    private val engine = CannedEngine(cannedWriteRules)
    private val booking = createDocumentOf(BOOKING_CREATE_ANSWER)
    private val subcontractor = createDocumentOf(SUBCONTRACTOR_CREATE_ANSWER)
    private val leavePending = createDocumentOf(LEAVE_PENDING_CREATE_ANSWER)
    private val leaveApproved = createDocumentOf(LEAVE_APPROVED_CREATE_ANSWER)
    private val bookingPath = "organizations/o1/bookings/A1B2C3D4-0000-4000-8000-000000000001"
    private val metadata = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

    private fun writer(sink: FakeSink, guard: CreateGuard = CreateGuard.App) =
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, createGuard = guard)

    @Test fun aNewBookingIsWrittenWholeWithTimestampsServerTimeAndMetadata() = runTest {
        val sink = FakeSink()
        val result = writer(sink).createDocument(bookingPath, booking, "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(WriteResult.Saved, result)
        val (path, written, merge) = sink.sets.single()
        assertEquals(bookingPath, path)
        assertFalse(merge)
        assertEquals(
            mapOf(
                "id" to "A1B2C3D4-0000-4000-8000-000000000001", "operativeId" to "U-1", "projectId" to "job-1",
                "date" to "TIMESTAMP(1797206400000)", "timeSlot" to "CUSTOM_HOURS", "bookedBy" to "Sam Lee", "notes" to "",
                "status" to "Confirmed", "isBreakRemoved" to false, "createdAt" to "TIMESTAMP(1765700000000)",
                "workStartTime" to "07:00", "workEndTime" to "16:00", "bookingGroupId" to "G-1", "jobCollection" to "projects",
            ) + metadata,
            written,
        )
    }

    /** Known issue #1493: the booking was saved, its answer lost, and Firestore's second send refused. Nothing there: refused. */
    @Test fun aBookingSavedWithItsAnswerLostIsSaved() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        suspend fun send() = writer(sink).createDocument(bookingPath, booking, "u1", SyncWriteTrigger.USER_ACTION)
        assertTrue(send() is WriteResult.Failed)
        // As the fake wrote it: its times are texts.
        val written = sink.sets.single().second.mapValues { (_, v) -> if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v as String) }
        sink.onServer[bookingPath] = JsonObject(written)
        assertEquals(WriteResult.Saved, send())
    }

    @Test fun aNewSubcontractorBookingIsWrittenWhole() = runTest {
        val sink = FakeSink()
        val result = writer(sink).createDocument("organizations/o1/subcontractorBookings/S-1", subcontractor, "u1", SyncWriteTrigger.USER_ACTION)
        assertEquals(WriteResult.Saved, result)
        val written = sink.sets.single().second
        assertEquals("TIMESTAMP(1765670400000)", written["date"])
        assertEquals("TIMESTAMP(1765700000000)", written["createdAt"])
        assertEquals(emptyList<Any>(), written["bookedContactIds"])
        assertEquals("SERVER_TIME", written["updatedAt"])
        assertEquals("android", written["updatedFrom"])
    }

    @Test fun aPendingLeaveRequestKeepsItsNullsAndTakesServerTimes() = runTest {
        val sink = FakeSink()
        assertEquals(WriteResult.Saved, writer(sink).createDocument("organizations/o1/holidayBookings/H-1", leavePending, "u1", SyncWriteTrigger.USER_ACTION))
        val written = sink.sets.single().second
        assertEquals("TIMESTAMP(1797811200000)", written["startDate"])
        assertEquals("TIMESTAMP(1797984000000)", written["endDate"])
        for (key in listOf("operativeId", "approvedByUserId", "cancellationRequestedAt", "cancellationRequestedByUserId", "decisionNote", "approvedAt")) {
            assertTrue(key, written.containsKey(key))
            assertEquals(key, null, written[key])
        }
        assertEquals("SERVER_TIME", written["createdAt"])
        assertEquals("SERVER_TIME", written["updatedAt"])
    }

    @Test fun anApprovedLeaveRequestTakesTheServerTimeForApprovedAt() = runTest {
        val sink = FakeSink()
        assertEquals(WriteResult.Saved, writer(sink).createDocument("organizations/o1/holidayBookings/H-2", leaveApproved, "u1", SyncWriteTrigger.USER_ACTION))
        val written = sink.sets.single().second
        assertEquals("SERVER_TIME", written["approvedAt"])
        assertEquals("TIMESTAMP(1783292400000)", written["startDate"])
    }

    @Test fun aNullTimestampFieldStaysNull() {
        val doc = leavePending.withSet { put("endDate", JsonNull) }
        val fields = (CreateDocumentFields.toFirestore(doc, FakeSink(), "organizations/o1/holidayBookings/H-1", null).let {
            // No metadata given while the document asks for it: no answer.
            assertEquals(CreateFields.NoAnswer, it)
            CreateDocumentFields.toFirestore(doc.copy(withWriteMetadata = false), FakeSink(), "organizations/o1/holidayBookings/H-1", null)
        } as CreateFields.Ready).fields
        assertTrue(fields.containsKey("endDate"))
        assertEquals(null, fields["endDate"])
        // Without write metadata nothing of it is added.
        assertFalse(fields.containsKey("updatedBy"))
        assertEquals("SERVER_TIME", fields["updatedAt"])
    }

    @Test fun aTimestampFieldThatIsNotANumberIsNoAnswer() = runTest {
        for (bad in listOf(JsonPrimitive("1797206400000"), JsonPrimitive(true), JsonPrimitive(1.5), JsonObject(mapOf("seconds" to JsonPrimitive(1))))) {
            val sink = FakeSink()
            val doc = booking.withSet { put("date", bad) }
            assertEquals("$bad", WriteResult.RulesUnavailable, writer(sink).createDocument(bookingPath, doc, "u1", SyncWriteTrigger.USER_ACTION))
            assertTrue(sink.written.isEmpty())
        }
        // A Timestamp field missing from `set` is no answer too.
        val sink = FakeSink()
        assertEquals(WriteResult.RulesUnavailable, writer(sink).createDocument(bookingPath, booking.withSet { remove("createdAt") }, "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun anIdMismatchIsRefused() = runTest {
        val sink = FakeSink()
        val w = writer(sink)
        // The path's id is not the document's.
        assertEquals(WriteResult.NotAllowed, w.createDocument("organizations/o1/bookings/OTHER", booking, "u1", SyncWriteTrigger.USER_ACTION))
        // The `id` field is not the document id.
        assertEquals(WriteResult.NotAllowed, w.createDocument(bookingPath, booking.withSet { put("id", JsonPrimitive("OTHER")) }, "u1", SyncWriteTrigger.USER_ACTION))
        assertEquals(WriteResult.NotAllowed, w.createDocument(bookingPath, booking.withSet { remove("id") }, "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.written.isEmpty())
    }

    /**
     * Each builder's document goes only into its own collection (CreateDocumentFields.BUILDER_COLLECTIONS, a safety
     * catch): a labour booking is never written as a leave request or a subcontractor booking, and so on, even with a
     * matching id. A document whose builder is unknown or blank is refused everywhere.
     */
    @Test fun aDocumentIsWrittenOnlyIntoItsOwnBuildersCollection() = runTest {
        val sink = FakeSink()
        val w = writer(sink, CreateGuard { true })
        val docs = listOf(booking, subcontractor, leavePending, createDocumentOf(MANAGER_SITE_CREATE_ANSWER))
        val collections = listOf("bookings", "subcontractorBookings", "holidayBookings", "managerSiteBookings", "users")
        for (doc in docs) for (collection in collections) {
            val path = "organizations/o1/$collection/${doc.documentId}"
            val own = collection in CreateDocumentFields.BUILDER_COLLECTIONS[doc.builder].orEmpty()
            val result = w.createDocument(path, doc, "u1", SyncWriteTrigger.USER_ACTION)
            if (own) assertEquals("${doc.builder} into $collection", WriteResult.Saved, result)
            else assertEquals("${doc.builder} into $collection", WriteResult.NotAllowed, result)
        }
        assertEquals(listOf("bookings", "subcontractorBookings", "holidayBookings", "managerSiteBookings"), sink.sets.map { it.first.split('/')[2] })
        for (builder in listOf("", "managerSiteBookingCreateDocument")) {
            assertEquals(WriteResult.NotAllowed, w.createDocument(bookingPath, booking.copy(builder = builder), "u1", SyncWriteTrigger.USER_ACTION))
        }
        assertEquals(4, sink.sets.size)
    }

    /**
     * An inbox row (`notificationCreateDocument`, 1.125.0 P190): its `set` has no `id` field, so the row id is the path's
     * last part alone; written whole with the server's `createdAt` and no write metadata. One at another id or outside
     * `notifications` is refused.
     */
    @Test fun anInboxRowIsWrittenWholeAtItsIdWithTheServersTime() = runTest {
        val sink = FakeSink()
        val w = writer(sink)
        val row = createDocumentOf(NOTIFICATION_CREATE_ANSWER)
        assertEquals(WriteResult.Saved, w.createDocument("organizations/ORG/notifications/N-1", row, "M-1", SyncWriteTrigger.USER_ACTION))
        val (path, written, merge) = sink.sets.single()
        assertEquals("organizations/ORG/notifications/N-1", path)
        assertFalse(merge)
        assertEquals("SERVER_TIME", written["createdAt"])
        assertFalse("no write metadata", "updatedBy" in written)
        assertFalse("no id field", "id" in written)
        assertEquals(WriteResult.NotAllowed, w.createDocument("organizations/ORG/notifications/N-2", row, "M-1", SyncWriteTrigger.USER_ACTION))
        assertEquals(WriteResult.NotAllowed, w.createDocument("organizations/ORG/bookings/N-1", row, "M-1", SyncWriteTrigger.USER_ACTION))
        assertEquals(1, sink.sets.size)
    }

    /**
     * #235 review L2: a later pack whose inbox row carries `id` equal to its `documentId` is still written (so a pack
     * change cannot silently stop every inbox row); an `id` that is not the row's id is refused.
     */
    @Test fun anInboxRowWithItsOwnIdFieldIsWrittenAndAnyOtherIdIsRefused() = runTest {
        val sink = FakeSink()
        val w = writer(sink)
        val row = createDocumentOf(NOTIFICATION_CREATE_ANSWER)
        val path = "organizations/ORG/notifications/N-1"
        assertEquals(WriteResult.Saved, w.createDocument(path, row.withSet { put("id", JsonPrimitive("N-1")) }, "M-1", SyncWriteTrigger.USER_ACTION))
        assertEquals("N-1", sink.sets.single().second["id"])
        assertEquals(WriteResult.NotAllowed, w.createDocument(path, row.withSet { put("id", JsonPrimitive("N-2")) }, "M-1", SyncWriteTrigger.USER_ACTION))
        assertEquals(WriteResult.NotAllowed, w.createDocument(path, row.withSet { put("id", JsonNull) }, "M-1", SyncWriteTrigger.USER_ACTION))
        assertEquals(1, sink.sets.size)
    }

    @Test fun aServerTimeFieldAlsoInSetIsRefused() = runTest {
        val sink = FakeSink()
        val doc = booking.withSet { put("updatedAt", JsonPrimitive(1)) }
        assertEquals(WriteResult.NotAllowed, writer(sink).createDocument(bookingPath, doc, "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aDottedKeyIsRefused() = runTest {
        val sink = FakeSink()
        val w = writer(sink)
        assertEquals(WriteResult.NotAllowed, w.createDocument(bookingPath, booking.withSet { put("a.b", JsonPrimitive(1)) }, "u1", SyncWriteTrigger.USER_ACTION))
        assertEquals(WriteResult.NotAllowed, w.createDocument(bookingPath, booking.copy(serverTimeFields = listOf("x.y")), "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.written.isEmpty())
    }

    /** Rulebook 1.124.0 (web P52, #203 L1): a new manager schedule booking is written whole from its own builder. */
    @Test fun aNewManagerScheduleBookingIsWrittenWholeFromItsBuilder() = runTest {
        val sink = FakeSink()
        val w = writer(sink)
        val manager = createDocumentOf(MANAGER_SITE_CREATE_ANSWER)
        assertTrue(w.createDocumentAllowed("organizations/o1/managerSiteBookings/M-1"))
        assertEquals(WriteResult.Saved, w.createDocument("organizations/o1/managerSiteBookings/M-1", manager, "u1", SyncWriteTrigger.USER_ACTION))
        val (path, written, merge) = sink.sets.single()
        assertEquals("organizations/o1/managerSiteBookings/M-1", path)
        assertFalse(merge)
        assertEquals(
            mapOf(
                "id" to "M-1", "organizationId" to "org", "userId" to "u1", "date" to "TIMESTAMP(1765670400000)",
                "createdAt" to "TIMESTAMP(1765600000000)", "timeSlot" to "FULL_DAY", "locationType" to "project",
                "isBreakRemoved" to false, "locationId" to "job-1", "otMultiplierOverride" to 2L, "jobCollection" to "projects",
            ) + metadata,
            written,
        )
    }

    /** A labour booking's document is never written as a manager schedule booking, nor the other way round. */
    @Test fun aManagerAndALabourDocumentNeverSwapCollections() = runTest {
        val sink = FakeSink()
        val w = writer(sink)
        val manager = createDocumentOf(MANAGER_SITE_CREATE_ANSWER)
        assertEquals(WriteResult.NotAllowed, w.createDocument("organizations/o1/managerSiteBookings/A1B2C3D4-0000-4000-8000-000000000001", booking, "u1", SyncWriteTrigger.USER_ACTION))
        assertEquals(WriteResult.NotAllowed, w.createDocument("organizations/o1/bookings/M-1", manager, "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aTriggerTheRulebookRefusesOrNoAnswerWritesNothing() = runTest {
        val sink = FakeSink()
        assertEquals(WriteResult.NotAllowed, writer(sink).createDocument(bookingPath, booking, "u1", "listenerSnapshot"))
        val silent = FirestoreWriter(CannedEngine(emptyMap()), sink, PendingWrites(), waitMillis = 1_000)
        assertEquals(WriteResult.RulesUnavailable, silent.createDocument(bookingPath, booking, "u1", SyncWriteTrigger.USER_ACTION))
        // No metadata answer: nothing written.
        val noMetadata = FirestoreWriter(CannedEngine(cannedWriteRules - "writeMetadataFields"), sink, PendingWrites(), waitMillis = 1_000)
        assertEquals(WriteResult.RulesUnavailable, noMetadata.createDocument(bookingPath, booking, "u1", SyncWriteTrigger.USER_ACTION))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aSlowServerIsPendingSync() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        var sending = false
        val result = writer(sink).createDocument(bookingPath, booking, "u1", SyncWriteTrigger.USER_ACTION, onSending = { sending = true })
        assertEquals(WriteResult.PendingSync, result)
        assertTrue(sending)
        assertEquals(1, sink.sets.size)
    }

    @Test fun aTransactionCreatesTheDocumentTheSameWay() = runTest {
        val sink = FakeSink()
        val result = writer(sink).transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) { createDocument(bookingPath, booking) }
        assertEquals(TransactionResult.Committed(Unit), result)
        val (path, written) = sink.committed.single().single()
        assertEquals(bookingPath, path)
        assertEquals("TIMESTAMP(1797206400000)", written!!["date"])
        assertEquals("TIMESTAMP(1765700000000)", written["createdAt"])
        assertEquals("SERVER_TIME", written["updatedAt"])
        assertEquals("android", written["updatedFrom"])
        assertEquals("u1", written["updatedBy"])
    }

    @Test fun aTransactionCreateThatIsRefusedOrUnreadableWritesNothing() = runTest {
        val sink = FakeSink()
        sink.docs["organizations/o1/bookings/old"] = JsonObject(emptyMap())
        val w = writer(sink)
        val refused = w.transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) {
            delete("organizations/o1/bookings/old")
            createDocument("organizations/o1/managerSiteBookings/A1B2C3D4-0000-4000-8000-000000000001", booking)
        }
        assertEquals(TransactionResult.NotAllowed, refused)
        val mismatch = w.transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) { createDocument("organizations/o1/bookings/OTHER", booking) }
        assertEquals(TransactionResult.NotAllowed, mismatch)
        val unreadable = w.transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) {
            createDocument(bookingPath, booking.withSet { put("date", JsonPrimitive("soon")) })
        }
        assertEquals(TransactionResult.RulesUnavailable, unreadable)
        assertTrue(sink.committed.isEmpty())
        assertTrue("organizations/o1/bookings/old" in sink.docs)
    }

    @Test fun aBatchCreatesSeveralDocumentsTogether() = runTest {
        val sink = FakeSink()
        val result = writer(sink).batch(
            listOf(
                BatchWrite.CreateDocument(bookingPath, booking),
                BatchWrite.CreateDocument("organizations/o1/holidayBookings/H-1", leavePending),
            ),
            "u1",
            SyncWriteTrigger.USER_ACTION,
        )
        assertEquals(WriteResult.Saved, result)
        val ops = sink.batches.single()
        assertEquals(2, ops.size)
        val first = ops[0] as SinkOp.SetDoc
        assertFalse(first.merge)
        assertEquals("TIMESTAMP(1797206400000)", first.fields["date"])
        assertEquals("u1", first.fields["updatedBy"])
        assertEquals("TIMESTAMP(1797811200000)", (ops[1] as SinkOp.SetDoc).fields["startDate"])
        assertEquals(1, engine.calls.count { it == "writeMetadataFields" })
    }

    @Test fun aBatchWithARefusedOrUnreadableCreateWritesNothing() = runTest {
        val sink = FakeSink()
        val w = writer(sink)
        val other = BatchWrite.SetDocument("organizations/o1/fileReports/r1", JsonObject(mapOf("a" to JsonPrimitive(1))), withMetadata = false)
        assertEquals(
            WriteResult.NotAllowed,
            w.batch(listOf(other, BatchWrite.CreateDocument("organizations/o1/managerSiteBookings/A1B2C3D4-0000-4000-8000-000000000001", booking)), "u1", SyncWriteTrigger.USER_ACTION),
        )
        assertEquals(
            WriteResult.NotAllowed,
            w.batch(listOf(other, BatchWrite.CreateDocument("organizations/o1/bookings/OTHER", booking)), "u1", SyncWriteTrigger.USER_ACTION),
        )
        assertEquals(
            WriteResult.RulesUnavailable,
            w.batch(listOf(other, BatchWrite.CreateDocument(bookingPath, booking.withSet { put("date", JsonPrimitive("soon")) })), "u1", SyncWriteTrigger.USER_ACTION),
        )
        assertTrue(sink.batches.isEmpty())
    }
}
