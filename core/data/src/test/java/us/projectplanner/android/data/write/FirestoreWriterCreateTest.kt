package us.projectplanner.android.data.write

import kotlinx.coroutines.launch
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.RuleAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.SyncWriteTrigger

/** [FirestoreWriter.create], [FirestoreWriter.transaction] and the [CreateGuard] (known issue #49). */
class FirestoreWriterCreateTest {
    private val engine = CannedEngine(cannedWriteRules)
    private val fields = JsonObject(mapOf("status" to JsonPrimitive("Pending")))

    private fun writer(sink: FakeSink, guard: CreateGuard = CreateGuard.App) =
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, createGuard = guard)

    @Test fun theGuardRefusesAPlainCreateOfABookingOrLeaveRequest() {
        for (c in listOf("bookings", "managerSiteBookings", "subcontractorBookings", "holidayBookings")) {
            assertFalse(c, CreateGuard.App.allows("organizations/o1/$c/n1"))
        }
        assertTrue(CreateGuard.App.allows("organizations/o1/deletedBookings/b1"))
        assertTrue(CreateGuard.App.allows("users/u1"))
        assertNull(CreateGuard.organizationCollection("organizations/o1/bookings"))
    }

    /**
     * Rulebook 1.123.0 (web P51) and 1.124.0 (web P52, #203 L1): the four booking and leave collections are created only
     * from a create builder's document, never by a plain set.
     */
    @Test fun theGuardAllowsACreateDocumentOnlyWhereTheRulebookHasABuilder() {
        for (c in listOf("bookings", "subcontractorBookings", "holidayBookings", "managerSiteBookings")) {
            assertTrue(c, CreateGuard.App.allowsCreateDocument("organizations/o1/$c/n1"))
            assertFalse(c, writer(FakeSink()).createAllowed("organizations/o1/$c/n1"))
            assertTrue(c, writer(FakeSink()).createDocumentAllowed("organizations/o1/$c/n1"))
        }
        assertTrue(CreateGuard.App.allowsCreateDocument("organizations/o1/notifications/n1"))
        // Every guarded collection has a builder. Inbox rows (1.125.0, `notificationCreateDocument`) and jobs (1.128.0,
        // `jobCreateDocument`, both kinds) clients (1.158.0) and a person's
        // qualifications row (1.169.0, `operatives`) have a builder too, but a plain set may still write them (not guarded).
        assertEquals(
            CreateGuard.CREATED_THROUGH_CREATE_DOCUMENT + "notifications" + "projects" + "smallWorks" + "clients" + "operatives",
            CreateDocumentFields.BUILDER_COLLECTIONS.values.flatten().toSet(),
        )
        assertEquals(8, CreateDocumentFields.BUILDER_COLLECTIONS.size)
        assertEquals(setOf("projects", "smallWorks"), CreateDocumentFields.BUILDER_COLLECTIONS["jobCreateDocument"])
        assertTrue(CreateGuard.App.allowsCreateDocument("organizations/o1/projects/n1"))
        assertTrue(CreateGuard.App.allowsCreateDocument("organizations/o1/smallWorks/n1"))
    }

    @Test fun aGuardedCreateWritesNothing() = runTest {
        val sink = FakeSink()
        val result = writer(sink).create("organizations/o1/bookings/n1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals(WriteResult.NotAllowed, result)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aSetOfAGuardedDocumentWritesNothing() = runTest {
        // A set can create the document, so setMerge and setDocument pass the same guard as create (known issue #49).
        for (c in listOf("bookings", "managerSiteBookings", "subcontractorBookings", "holidayBookings")) {
            val sink = FakeSink()
            val w = writer(sink)
            assertEquals(c, WriteResult.NotAllowed, w.setMerge("organizations/o1/$c/n1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true))
            assertEquals(c, WriteResult.NotAllowed, w.setDocument("organizations/o1/$c/n1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true))
            assertTrue(c, sink.written.isEmpty())
            assertFalse(c, w.createAllowed("organizations/o1/$c/n1"))
        }
    }

    @Test fun aSetOfAnUnguardedDocumentStillWrites() = runTest {
        val sink = FakeSink()
        val result = writer(sink).setMerge("organizations/o1/worksListPicks/u1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = false)
        assertEquals(WriteResult.Saved, result)
        assertTrue(sink.sets.single().third)
    }

    @Test fun anEditCarryingAnInstantInADateFieldWaitsOnP51() {
        val w = writer(FakeSink())
        val path = "organizations/o1/bookings/b1"
        assertTrue(w.editWaitsOnP51(path, JsonObject(mapOf("date" to JsonPrimitive(1_764_000_000_000L)))))
        val stamp = JsonObject(mapOf("seconds" to JsonPrimitive(1_764_000_000L), "nanoseconds" to JsonPrimitive(0)))
        assertTrue(w.editWaitsOnP51(path, JsonObject(mapOf("workStartTime" to stamp))))
        assertTrue(w.editWaitsOnP51(path, JsonObject(mapOf("workEndTime" to JsonPrimitive(1_764_000_000_000L)))))
        // Text clock times and other fields are not instants.
        assertFalse(w.editWaitsOnP51(path, JsonObject(mapOf("workStartTime" to JsonPrimitive("08:00"), "timeSlot" to JsonPrimitive("AM")))))
        assertFalse(w.editWaitsOnP51(path, JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(true)))))
        // Outside the guarded collections, or with the guard lifted, nothing waits.
        assertFalse(w.editWaitsOnP51("organizations/o1/projects/p1", JsonObject(mapOf("date" to JsonPrimitive(1L)))))
        assertFalse(writer(FakeSink(), guard = { true }).editWaitsOnP51(path, JsonObject(mapOf("date" to JsonPrimitive(1L)))))
    }

    /** Known issue #128: a create that asks for the server's answer (claims, audits, reports) never waits for ever. */
    @Test fun aCreateThatWaitsForTheServerIsPendingSyncAtTheLimitWhenItNeverAnswers() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        var sending = false
        val result = writer(sink).create(
            "organizations/o1/expenseItems/e1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true,
            serverTimeFields = listOf("createdAt"), wait = null, onSending = { sending = true },
        )
        assertEquals(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, testScheduler.currentTime)
        assertTrue(sending)
        assertEquals(WriteResult.PendingSync, result)
        assertEquals(1, sink.sets.size)
    }

    /**
     * Known issue #128: the caller is cancelled at the very moment the server answers (the answer is in, the waiting
     * coroutine not yet resumed). The late-answer hook still hears the answer, so a follower never waits for ever.
     */
    @Test fun aCallerCancelledAsTheServerAnswersStillHearsTheAnswer() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null }
        var heard: Any? = "nothing"
        val save = launch {
            writer(sink).create(
                "organizations/o1/expenseItems/e1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true,
                wait = null, onSettledAfterTimeout = { heard = it },
            )
        }
        runCurrent()
        val refusal = Refusal("permission-denied")
        sink.finish!!(refusal)
        save.cancel()
        runCurrent()
        assertTrue(save.isCancelled)
        assertEquals(refusal, heard)
    }

    /**
     * Known issue #128: the caller is cancelled while the rulebook reads the server's refusal
     * (`editOfMissingDocumentIsRefused`). The late-answer hook still hears the refusal.
     */
    @Test fun aCallerCancelledWhileTheRefusalIsReadStillHearsIt() = runTest {
        val refusal = Refusal("permission-denied")
        val sink = FakeSink().apply { answerAtOnce = Result.failure(refusal) }
        val gate = CompletableDeferred<Unit>()
        val slow = object : RulebookEngine by engine {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
                if (function == "editOfMissingDocumentIsRefused") gate.await()
                return engine.call(function, args, memo)
            }
        }
        var heard: Any? = "nothing"
        val save = launch {
            FirestoreWriter(slow, sink, PendingWrites()).create(
                "organizations/o1/expenseItems/e1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true,
                wait = null, onSettledAfterTimeout = { heard = it },
            )
        }
        runCurrent()
        assertEquals("nothing", heard)
        save.cancel()
        runCurrent()
        assertTrue(save.isCancelled)
        assertEquals(refusal, heard)
    }

    private val leaveDays = JsonObject(
        mapOf("userId" to JsonPrimitive("olly"), "days" to JsonPrimitive(1.5), "reason" to JsonPrimitive("Carried over"), "yearKey" to JsonPrimitive("2026-01-01")),
    )

    /** [leaveDays] as the server holds them once saved (this fake's server time is a text). */
    private val savedLeaveDays = JsonObject(
        leaveDays + mapOf("updatedBy" to "u1", "updatedFrom" to "android", "createdAt" to "SERVER_TIME", "updatedAt" to "SERVER_TIME").mapValues { JsonPrimitive(it.value) },
    )

    /** Extra leave days sent by a phone that was refused, with [stored] on the server; what the save and its late hook came to. */
    private suspend fun refusedLeaveDays(stored: JsonObject?, code: String = "permission-denied"): WriteResult {
        val path = "organizations/o1/annualLeaveAdjustments/n1"
        val sink = FakeSink().apply {
            answerAtOnce = Result.failure(Refusal(code))
            if (stored != null) onServer[path] = stored
        }
        return writer(sink).create(path, leaveDays, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("createdAt"), wait = null)
    }

    /**
     * Known issue #1493: the days were saved, the answer was lost, and Firestore's second send was refused because such a
     * record may never be changed. Told as failed, the manager would add the days twice.
     */
    @Test fun aNewDocumentSavedWithItsAnswerLostIsSaved() = runTest {
        assertEquals(WriteResult.Saved, refusedLeaveDays(savedLeaveDays))
    }

    @Test fun aRefusedNewDocumentStaysRefused() = runTest {
        val stored = savedLeaveDays
        fun refused(result: WriteResult, code: String = "permission-denied") = assertEquals(code, (result as WriteResult.Failed).code)
        refused(refusedLeaveDays(null))
        refused(refusedLeaveDays(JsonObject(stored + ("days" to JsonPrimitive(2)))))
        refused(refusedLeaveDays(JsonObject(stored + ("updatedBy" to JsonPrimitive("u2")))))
        refused(refusedLeaveDays(JsonObject(stored - "reason")))
        // Only a refusal is looked into: nothing else comes from a second send.
        refused(refusedLeaveDays(stored, code = "invalid-argument"), "invalid-argument")
    }

    /** The same after the wait has run out: whoever follows the late answer hears that it was saved, and Pending sync goes. */
    @Test fun aLateAnswerLostTheSameWayIsSavedToo() = runTest {
        val path = "organizations/o1/annualLeaveAdjustments/n1"
        val sink = FakeSink().apply { answerAtOnce = null }
        val pending = PendingWrites()
        var heard: Any? = "nothing"
        val result = FirestoreWriter(engine, sink, pending).create(
            path, leaveDays, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = false, wait = null, onSettledAfterTimeout = { heard = it },
        )
        assertEquals(WriteResult.PendingSync, result)
        assertTrue(pending.isPending(path))
        sink.onServer[path] = leaveDays
        sink.finish!!(Refusal("permission-denied"))
        assertNull(heard)
        assertFalse(pending.isPending(path))
    }

    /** A document written over what may already stand there is never looked into: its content proves nothing. */
    @Test fun aRefusedSetOverADocumentThatMayStandStaysRefused() = runTest {
        val path = "organizations/o1/worksListPicks/u1"
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")); onServer[path] = fields }
        val merged = writer(sink).setMerge(path, fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = false)
        val whole = writer(sink).setDocument(path, fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = false)
        assertTrue(merged is WriteResult.Failed)
        assertTrue(whole is WriteResult.Failed)
    }

    /** A sink that throws never took the write: `onSending` is not called, so the caller still deletes its files. */
    @Test fun aSinkThatThrowsIsNeverSending() = runTest {
        for (update in listOf(false, true)) {
            val sink = FakeSink().apply { throwing = IllegalArgumentException("bad path") }
            var sending = false
            val thrown = runCatching {
                if (update) {
                    writer(sink).update(
                        "organizations/o1/expenseItems/e1", RulebookWrite(fields), "u1", SyncWriteTrigger.USER_ACTION,
                        withMetadata = true, wait = null, onSending = { sending = true },
                    )
                } else {
                    writer(sink).create(
                        "organizations/o1/expenseItems/e1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true,
                        wait = null, onSending = { sending = true },
                    )
                }
            }.exceptionOrNull()
            assertTrue(thrown is IllegalArgumentException)
            assertFalse("update=$update", sending)
        }
    }

    @Test fun aCreateIsAWholeSetNeverAMerge() = runTest {
        val sink = FakeSink()
        val result = writer(sink).create("organizations/o1/notifications/n1", fields, "u1", SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals(WriteResult.Saved, result)
        val (path, written, merge) = sink.sets.single()
        assertEquals("organizations/o1/notifications/n1", path)
        assertFalse(merge)
        assertEquals(mapOf("status" to "Pending", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), written)
    }

    @Test fun aTransactionCommitsItsWritesTogether() = runTest {
        val sink = FakeSink()
        sink.docs["a/1"] = fields
        val result = writer(sink).transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) {
            val seen = read("a/1") != null
            delete("a/1")
            create("a/2", fields, withMetadata = false, serverTimeFields = listOf("deletedAt"))
            seen
        }
        assertEquals(TransactionResult.Committed(true), result)
        assertEquals(listOf("a/1" to null, "a/2" to mapOf("status" to "Pending", "deletedAt" to "SERVER_TIME")), sink.committed.single())
    }

    @Test fun aTransactionUpdateWritesServerTimeFieldsAndMetadata() = runTest {
        val sink = FakeSink()
        sink.docs["a/1"] = fields
        val write = RulebookWrite(JsonObject(mapOf("x.y" to JsonPrimitive("z"))), listOf("old"))
        val result = writer(sink).transaction("u1", SyncWriteTrigger.USER_ACTION) {
            update("a/1", write, withMetadata = true, serverTimeFields = listOf("resolvedAt"))
        }
        assertEquals(TransactionResult.Committed(Unit), result)
        val (path, written) = sink.committedUpdates.single()
        assertEquals("a/1", path)
        assertEquals("z", written["x.y"])
        assertEquals("DELETE", written["old"])
        assertEquals("SERVER_TIME", written["resolvedAt"])
        assertEquals("SERVER_TIME", written["updatedAt"])
        assertEquals("android", written["updatedFrom"])
        assertEquals("u1", written["updatedBy"])
    }

    @Test fun aServerTimeFieldAloneIsStillAnUpdate() = runTest {
        val sink = FakeSink()
        sink.docs["a/1"] = fields
        writer(sink).transaction("u1", SyncWriteTrigger.USER_ACTION) {
            update("a/1", RulebookWrite(JsonObject(emptyMap())), withMetadata = false, serverTimeFields = listOf("seenAt"))
        }
        assertEquals(mapOf("seenAt" to "SERVER_TIME"), sink.committedUpdates.single().second)
    }

    @Test fun aTransactionMergeSetWritesNestedMapsWithMetadataAndKeepsOtherFields() = runTest {
        val sink = FakeSink()
        sink.docs["a/1"] = JsonObject(mapOf("documents" to JsonObject(mapOf("trade" to JsonPrimitive("kept"))), "other" to JsonPrimitive("kept")))
        val payload = JsonObject(mapOf("documents" to JsonObject(mapOf("insurance" to JsonArray(listOf(JsonPrimitive("e1")))))))
        val result = writer(sink).transaction("u1", SyncWriteTrigger.USER_ACTION) { setMerge("a/1", payload, withMetadata = true) }
        assertEquals(TransactionResult.Committed(Unit), result)
        val (path, written) = sink.committedMerges.single()
        assertEquals("a/1", path)
        assertEquals(mapOf("insurance" to listOf("e1")), written["documents"])
        assertEquals("SERVER_TIME", written["updatedAt"])
        assertEquals("android", written["updatedFrom"])
        assertEquals("u1", written["updatedBy"])
        // A merge: the other section and the other field stay.
        val stored = sink.docs.getValue("a/1")
        assertEquals(JsonPrimitive("kept"), stored["other"])
        assertEquals(JsonPrimitive("kept"), (stored["documents"] as JsonObject)["trade"])
    }

    @Test fun aTransactionMergeSetCreatesAMissingDocument() = runTest {
        val sink = FakeSink()
        writer(sink).transaction("u1", SyncWriteTrigger.USER_ACTION) { setMerge("a/new", fields, withMetadata = false) }
        assertEquals(mapOf("status" to "Pending"), sink.committedMerges.single().second)
        assertTrue("a/new" in sink.docs)
    }

    @Test fun aDottedKeyInAMergeSetEndsTheTransactionWithNothingWritten() = runTest {
        val sink = FakeSink()
        val result = writer(sink).transaction("u1", SyncWriteTrigger.USER_ACTION) {
            setMerge("a/1", JsonObject(mapOf("documents.insurance" to JsonPrimitive("x"))), withMetadata = true)
        }
        assertEquals(TransactionResult.NotAllowed, result)
        assertTrue(sink.committedMerges.isEmpty())
    }

    @Test fun aTransactionMergeSetOfAGuardedDocumentWritesNothing() = runTest {
        // A merge can create the document, so it passes the create guard as every other set (known issue #49).
        val sink = FakeSink()
        val result = writer(sink).transaction("u1", SyncWriteTrigger.USER_ACTION) {
            setMerge("organizations/o1/bookings/n1", fields, withMetadata = true)
        }
        assertEquals(TransactionResult.NotAllowed, result)
        assertTrue(sink.committedMerges.isEmpty())
    }

    @Test fun anUpdateOfAMissingDocumentRefusesTheWholeTransaction() = runTest {
        val sink = FakeSink()
        sink.docs["a/1"] = fields
        val result = writer(sink).transaction("u1", SyncWriteTrigger.USER_ACTION) {
            delete("a/1")
            create("a/2", fields, withMetadata = false)
            update("gone/1", RulebookWrite(fields), withMetadata = false)
        }
        assertEquals("not-found", (result as TransactionResult.Failed).code)
        // Nothing was applied: the staged delete and create are not committed either.
        assertTrue(sink.committed.isEmpty())
        assertTrue(sink.committedUpdates.isEmpty())
        assertTrue("a/1" in sink.docs)
        assertFalse("a/2" in sink.docs)
    }

    @Test fun aGuardedCreateEndsTheTransactionWithNothingWritten() = runTest {
        val sink = FakeSink()
        sink.docs["organizations/o1/bookings/old"] = fields
        val result = writer(sink).transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) {
            delete("organizations/o1/bookings/old")
            create("organizations/o1/bookings/n1", fields, withMetadata = true)
        }
        assertEquals(TransactionResult.NotAllowed, result)
        assertTrue(sink.committed.isEmpty())
        assertTrue("organizations/o1/bookings/old" in sink.docs)
    }

    @Test fun aDottedKeyIsNeverSet() = runTest {
        val sink = FakeSink()
        val dotted = JsonObject(mapOf("a.b" to JsonPrimitive(1)))
        assertEquals(
            TransactionResult.NotAllowed,
            writer(sink).transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) { create("x/1", dotted, withMetadata = false) },
        )
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun noRulebookAnswerInsideEndsTheTransaction() = runTest {
        val sink = FakeSink()
        val result = writer(sink).transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) {
            delete("x/1")
            noAnswer()
        }
        assertEquals(TransactionResult.RulesUnavailable, result)
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun aServerRefusalGivesItsCode() = runTest {
        val sink = FakeSink()
        sink.transactionErrors += Refusal("permission-denied")
        val result = writer(sink).transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) { delete("x/1") }
        assertEquals("permission-denied", (result as TransactionResult.Failed).code)
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun aTriggerTheRulebookRefusesRunsNothing() = runTest {
        val sink = FakeSink()
        assertEquals(TransactionResult.NotAllowed, writer(sink).transaction("u1", "listenerSnapshot") { delete("x/1") })
        assertEquals(0, sink.transactionRuns)
        assertEquals(
            TransactionResult.RulesUnavailable,
            FirestoreWriter(CannedEngine(emptyMap()), sink, PendingWrites()).transaction("u1", SyncWriteTrigger.OFFLINE_REPLAY) { 1 },
        )
    }
}
