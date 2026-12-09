package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.CreateGuard
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal

/**
 * Booking items replayed through the rulebook's decisions (RULEBOOK §2 "Offline delete", "Offline Replace", "Not
 * synced"), with canned answers (BookingFakes.kt) and a fake transactional sink. The real rulebook runs the same paths
 * on the emulator (core/data androidTest BookingReplayEngineTest).
 */
class BookingReplayTest {
    private val engine = CannedEngine(cannedBookingRules)
    private val sink = FakeSink()
    private val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val results = OfflineSyncResultStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val notified = mutableListOf<Pair<String, String>>()
    private var notificationsOn = true

    /** [guard]: the app's [CreateGuard.UntilP51] unless a test lets creates through to see the write itself. */
    private fun TestScope.replayer(guard: CreateGuard = CreateGuard.UntilP51) = OutboxReplayer(
        store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, createGuard = guard), engine, backgroundScope,
        results = results,
        notifier = SyncResultNotifier { title, body -> notified += title to body; notificationsOn },
    ) { 42L }

    private val allowAll = CreateGuard { true }

    // MARK: - Delete

    @Test fun anUnchangedBookingIsDeletedWithItsTombstoneInOneTransaction() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val writes = sink.committed.single()
        assertEquals("organizations/o1/bookings/b1" to null, writes[0])
        val (path, fields) = writes[1]
        assertEquals("organizations/o1/deletedBookings/b1", path)
        // The tombstone: the rulebook's fields and the server `deletedAt`, never write metadata (RULEBOOK §2).
        assertEquals(
            mapOf("bookingId" to "b1", "collection" to "bookings", "deletedBy" to "u1", "deletedFrom" to "android", "deletedAt" to "SERVER_TIME"),
            fields,
        )
        assertTrue(store.entries.value.isEmpty())
        assertTrue(results.records.value.isEmpty())
    }

    @Test fun aBookingAlreadyGoneLeavesTheQueueWithNothingWritten() = runTest {
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf(emptyList<Pair<String, Map<String, Any?>?>>()), sink.committed)
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aBookingChangedElsewhereIsNotDeletedAndIsRecordedForNotSynced() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp-other")
        val entry = deleteEntry(id = "d-changed")
        store.enqueueBookingDelete(entry)
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertTrue(sink.committed.single().isEmpty())
        assertEquals("Changed on another device — not deleted", r.refused.value.single().message)
        val record = results.records.value.single()
        assertEquals("d-changed", record.id)
        assertEquals("delete", record.kind)
        assertEquals("changed", record.reason)
        assertTrue(record.liveRead)
        assertEquals("2026-11-24", record.attempted?.dayKey)
        assertEquals(42L, record.atMs)
        assertTrue(store.entries.value.isEmpty())
        // One local notification, the rulebook's words.
        assertEquals("Some changes were not synced" to "1 change from this phone was not saved. Tap to see what happened.", notified.single())
        assertFalse(results.showsBanner.value)
    }

    @Test fun withNotificationsOffTheBannerShowsInstead() = runTest {
        notificationsOn = false
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp-other")
        store.enqueueBookingDelete(deleteEntry())
        replayer().replay("u1")
        assertTrue(results.showsBanner.value)
        assertTrue(results.records.value.single().announced)
    }

    @Test fun aPermissionRefusalOfABookingStillThereIsFinalAndRecorded() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("permission-denied")
        store.enqueueBookingDelete(deleteEntry())
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(
            "Not deleted — you can no longer delete this booking, so it is back on the schedule",
            r.refused.value.single().message,
        )
        assertEquals("permission", results.records.value.single().reason)
        // The booking stays: nothing was committed by the refused transaction; the fresh read wrote nothing.
        assertTrue("organizations/o1/bookings/b1" in sink.docs)
    }

    @Test fun aPermissionRefusalOfABookingNowGoneIsDone() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("permission-denied")
        // Another device deletes it between the refused try and the fresh read (the second transaction).
        sink.beforeTransaction = { run -> if (run == 2) sink.docs.remove("organizations/o1/bookings/b1") }
        store.enqueueBookingDelete(deleteEntry())
        val r = replayer()
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertEquals(2, sink.transactionRuns)
        assertTrue(results.records.value.isEmpty())
        assertTrue(r.refused.value.isEmpty())
    }

    @Test fun anOutageIsRetriedAndCounted() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("unavailable")
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertEquals(1, store.entries.value.single().attemptCount)
        assertTrue(results.records.value.isEmpty())
    }

    @Test fun withoutARulebookAnswerNothingIsWrittenOrCounted() = runTest {
        val bare = CannedEngine(cannedBookingRules - "offlineDeleteReplayDecision")
        val s = OutboxStore(bare, MemoryOutboxFile(), Dispatchers.Unconfined)
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        s.enqueueBookingDelete(deleteEntry())
        val r = OutboxReplayer(s, FirestoreWriter(bare, sink, PendingWrites(), waitMillis = 1_000), bare, backgroundScope) { 42L }
        assertEquals(ReplayReport(0, 0, 0), r.replay("u1"))
        assertTrue(sink.committed.isEmpty())
        assertEquals(0, s.entries.value.single().attemptCount)
        assertTrue("organizations/o1/bookings/b1" in sink.docs)
    }

    // MARK: - Save

    @Test fun aQueuedEditIsAPartialUpdateWithMetadata() = runTest {
        store.enqueueBookingSave(saveEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/bookings/b1", path)
        assertEquals(mapOf("timeSlot" to "AM", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), fields)
        assertTrue(sink.sets.isEmpty())
    }

    @Test fun anEditOfABookingDeletedElsewhereIsRefusedAndRecordedAsMissing() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("not-found"))
        val entry = saveEntry(id = "s-missing")
        store.enqueueBookingSave(entry)
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals("This booking was cancelled or deleted on another device.", r.refused.value.single().message)
        val record = results.records.value.single()
        assertEquals("edit", record.kind)
        assertEquals("missing", record.reason)
    }

    /** Until web P51 a new booking is never written (CreateGuard): it stays queued and is not counted as a try. */
    @Test fun aQueuedCreateWaitsForP51AndIsNotCounted() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true)))
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertTrue(sink.written.isEmpty())
        val kept = store.entries.value.single()
        assertEquals(0, kept.attemptCount)
        assertEquals(BookingReplay.WAITS_FOR_UPDATE, kept.lastError)
    }

    @Test fun aCreateTheGuardAllowsIsAPlainSetNeverAMerge() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true)))
        assertEquals(ReplayReport(1, 0, 0), replayer(allowAll).replay("u1"))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/bookings/n1", path)
        assertFalse(merge)
        assertEquals("android", fields["updatedFrom"])
    }

    // MARK: - Replace

    @Test fun aReplaceWaitsForP51BecauseItCreatesTheNewBooking() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        store.enqueueBookingReplace(replaceEntry())
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertTrue(sink.committed.isEmpty())
        assertTrue("organizations/o1/bookings/old1" in sink.docs)
        assertEquals(BookingReplay.WAITS_FOR_UPDATE, store.entries.value.single().lastError)
    }

    @Test fun anAppliedReplaceCreatesAndDeletesWithTombstonesTogether() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        store.enqueueBookingReplace(replaceEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer(allowAll).replay("u1"))
        val writes = sink.committed.single().map { it.first to (it.second != null) }
        assertEquals(
            listOf(
                "organizations/o1/bookings/new1" to true,
                "organizations/o1/bookings/old1" to false,
                "organizations/o1/deletedBookings/old1" to true,
            ),
            writes,
        )
    }

    @Test fun aReplaceWhoseBookingChangedIsRefusedAndRecorded() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp-other")
        store.enqueueBookingReplace(replaceEntry(id = "r-changed"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(REPLACE_CHANGED, r.refused.value.single().message)
        val record = results.records.value.single()
        assertEquals("replace", record.kind)
        assertEquals("changed", record.reason)
        assertTrue(record.liveRead)
        assertTrue(sink.committed.single().isEmpty())
    }

    @Test fun aReplaceAlreadyAppliedLeavesTheQueue() = runTest {
        sink.docs["organizations/o1/bookings/new1"] = storedBooking("x")
        store.enqueueBookingReplace(replaceEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aSecondPermissionRefusalOfAReplaceIsFinal() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("permission-denied")
        sink.transactionErrors += Refusal("permission-denied")
        store.enqueueBookingReplace(replaceEntry())
        val r = replayer(allowAll)
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(2, sink.transactionRuns)
        assertEquals(REPLACE_REFUSED, r.refused.value.single().message)
        assertEquals("permission", results.records.value.single().reason)
    }

    @Test fun aRefusedReplaceGivesBackTheEditItTook() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp-other")
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1"), id = "edit-old1", createdAtMs = 5L))
        store.enqueueBookingReplace(replaceEntry(id = "r1"))
        assertEquals(listOf("r1"), store.entries.value.map { it.id })
        replayer().replay("u1")
        // The edit is queued again; the next pass sends it (or the rulebook refuses it), nothing is lost.
        assertEquals(listOf("edit-old1"), store.entries.value.map { it.id })
    }

    @Test fun anotherAccountsBookingItemIsNotSent() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        val theirs = deleteEntry().copy(userId = "u2")
        store.enqueueBookingDelete(theirs)
        assertEquals(ReplayReport(0, 0, 0, waiting = 1), replayer().replay("u1"))
        assertTrue(sink.committed.isEmpty())
        assertNull(results.records.value.firstOrNull())
    }
}
