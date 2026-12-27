package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CancelledBooking
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.WriteSink

/**
 * A new booking the app had given to Firestore when Android closed it: it is on this phone's queue and on Firestore's own,
 * which is kept through the restart. What the person does with it then, still without a signal (known issue #1962).
 */
class HandedOverBookingTest {
    private val engine = CannedEngine(cannedBookingRules)
    private val sink = FakeSink()
    private val results = OfflineSyncResultStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val cancelled = mutableListOf<CancelledBooking>()
    private val path = "organizations/o1/bookings/n1"
    private val tombstone = "organizations/o1/deletedBookings/n1"

    /** [sink] with Firestore's own queue: [onWait] is asked to say when everything in it has been sent. */
    private class FirestoreQueue(sink: WriteSink, private val onWait: ((Throwable?) -> Unit) -> Unit) : WriteSink by sink {
        override fun waitForPendingWrites(onComplete: (Throwable?) -> Unit) = onWait(onComplete)
    }

    /** The signal is back: Firestore sends the booking it had kept, and only then says so. */
    private val sendsIt = FirestoreQueue(sink) { sent ->
        sink.docs[path] = storedBooking("fp-n1")
        sent(null)
    }

    /** It has not sent it yet. */
    private val stillHoldsIt = FirestoreQueue(sink) { }

    private fun TestScope.replayer(store: OutboxStore, to: WriteSink = sink) = OutboxReplayer(
        store, FirestoreWriter(engine, to, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
        results = results,
        cancelled = { cancelled += it },
    ) { 42L }

    private fun storeOf(file: MemoryOutboxFile) = OutboxStore(engine, file, Dispatchers.Unconfined)

    private fun createEntry() = saveEntry(
        savePayload(documentId = "n1", isCreate = true, set = mapOf("timeSlot" to "FULL DAY"), timestamps = mapOf("date" to 1_797_206_400_000L)),
        id = "c1",
    )

    private fun delete(id: String = "d1", fingerprint: String = "fp-n1") = deleteEntry(documentId = "n1", fingerprint = fingerprint, id = id)

    private fun OutboxStore.ids() = entries.value.map { it.id }

    /** The queue's file as it is when Android closes the app right as the new booking is given to Firestore. */
    private suspend fun TestScope.closedWhileSending(): String {
        val file = MemoryOutboxFile()
        val store = storeOf(file)
        store.enqueueBookingSave(createEntry())
        var asClosed = ""
        sink.answerAtOnce = null
        sink.onUpdate = { asClosed = file.text.orEmpty() }
        replayer(store).replay("u1")
        assertEquals(listOf(path), sink.sets.map { it.first })
        sink.onUpdate = null
        sink.answerAtOnce = Result.success(Unit)
        sink.written.clear()
        sink.sets.clear()
        sink.committed.clear()
        return asClosed
    }

    /** The app opened again after that. */
    private suspend fun TestScope.openedAgain() = storeOf(MemoryOutboxFile(closedWhileSending())).also { it.load() }

    // MARK: - Deleted

    /** Fails without the cure: the delete only took it off this phone's list, and Firestore's copy came on the schedule. */
    @Test fun deletedAfterTheAppWasClosedItDoesNotComeBack() = runTest {
        val store = openedAgain()
        assertEquals(BookingEnqueueResult.Queued, store.enqueueBookingDelete(delete()))
        assertEquals("the create is not sent by this phone's queue any more", listOf("d1"), store.ids())
        val r = replayer(store, sendsIt)
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue("no late copy can bring it back", tombstone in sink.docs)
        assertTrue(store.ids().isEmpty())
        assertTrue(r.refused.value.isEmpty())
        assertTrue(results.records.value.isEmpty())
        assertEquals("told as any booking deleted from the schedule", listOf("n1"), cancelled.map { it.bookingId })
    }

    /** Fails without the cure: not there yet was taken for gone. */
    @Test fun whileFirestoreStillHoldsItTheDeleteWaits() = runTest {
        val store = openedAgain()
        store.enqueueBookingDelete(delete())
        assertEquals(ReplayReport(0, 1, 0), replayer(store, stillHoldsIt).replay("u1"))
        assertEquals("not a try the server answered", listOf("d1" to 0), store.entries.value.map { it.id to it.attemptCount })
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsIt).replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue(tombstone in sink.docs)
    }

    /** The same for one that had left this phone's queue after the wait: only Firestore holds it, and nothing marks it. */
    @Test fun aBookingOnlyFirestoreHoldsIsDeletedOnceItHasLanded() = runTest {
        val store = storeOf(MemoryOutboxFile())
        assertEquals(BookingEnqueueResult.Queued, store.enqueueBookingDelete(delete()))
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsIt).replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue(tombstone in sink.docs)
    }

    @Test fun oneThatNeverReachedTheServerEndsQuietly() = runTest {
        val store = openedAgain()
        store.enqueueBookingDelete(delete())
        val r = replayer(store)
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertTrue("nothing written", sink.committed.all { it.isEmpty() } && sink.written.isEmpty())
        assertTrue(store.ids().isEmpty())
        assertTrue(r.refused.value.isEmpty())
        assertTrue(results.records.value.isEmpty())
        assertTrue("nobody hears of a booking that never was", cancelled.isEmpty())
    }

    /** A pass that could not even look at the server gave nothing to Firestore. */
    @Test fun neverHandedOverItIsDroppedAndNothingIsSent() = runTest {
        val store = storeOf(MemoryOutboxFile())
        store.enqueueBookingSave(createEntry())
        sink.transactionErrors += Refusal("unavailable")
        assertEquals(ReplayReport(0, 1, 0), replayer(store).replay("u1"))
        assertFalse(store.entries.value.single().handedOver)
        assertEquals(BookingEnqueueResult.DroppedLocal, store.enqueueBookingDelete(delete()))
        assertTrue(store.ids().isEmpty())
        assertEquals(ReplayReport(0, 0, 0), replayer(store).replay("u1"))
        assertTrue(sink.written.isEmpty() && sink.committed.isEmpty())
    }

    @Test fun aQueueFromBeforeTheMarkIsReadAndDroppedAsBefore() = runTest {
        val old = closedWhileSending().replace(Regex("\"handedOver\":(true|false),"), "")
        assertFalse("handedOver" in old)
        val store = storeOf(MemoryOutboxFile(old)).also { it.load() }
        assertEquals(listOf("c1" to false), store.entries.value.map { it.id to it.handedOver })
        assertEquals(BookingEnqueueResult.DroppedLocal, store.enqueueBookingDelete(delete()))
        assertTrue(store.ids().isEmpty())
    }

    @Test fun aDeleteQueuedBeforeTheMarkIsStillSent() = runTest {
        val file = MemoryOutboxFile()
        storeOf(file).enqueueBookingDelete(delete())
        val old = file.text.orEmpty().replace(",\"taken\":[]", "")
        assertFalse("taken" in old)
        val store = storeOf(MemoryOutboxFile(old))
        sink.docs[path] = storedBooking("fp-n1")
        assertEquals(ReplayReport(1, 0, 0), replayer(store).replay("u1"))
        assertFalse(path in sink.docs)
    }

    /** Undone, the booking is wanted after all: it is in the queue again, also when it was deleted twice. */
    @Test fun undoingTheDeleteGivesTheBookingBack() = runTest {
        val store = openedAgain()
        store.enqueueBookingDelete(delete("d1"))
        store.enqueueBookingDelete(delete("d2"))
        assertEquals(listOf("d2"), store.ids())
        assertTrue(store.undo("d2"))
        assertEquals(listOf("c1" to true), store.entries.value.map { it.id to it.handedOver })
        assertEquals(ReplayReport(1, 0, 0), replayer(store).replay("u1"))
        assertEquals(listOf(path), sink.sets.map { it.first })
    }

    /** Changed by somebody meanwhile: the usual answer of a delete, and the create it had taken is not sent again. */
    @Test fun changedElsewhereItIsKeptAndToldAsAnyOther() = runTest {
        val store = openedAgain()
        store.enqueueBookingDelete(delete())
        sink.docs[path] = storedBooking("fp-other")
        assertEquals(ReplayReport(0, 0, 1), replayer(store).replay("u1"))
        assertEquals("changed", results.records.value.single().reason)
        assertTrue(path in sink.docs)
        assertTrue(store.ids().isEmpty())
    }

    // MARK: - Edited, replaced

    /** Fails without the cure: the edit went into the create, which is not written again once the server holds it. */
    @Test fun anEditOfItIsSentAfterIt() = runTest {
        val store = openedAgain()
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", baseline = "fp-n1"), id = "e1"))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", set = mapOf("timeSlot" to "PM"), baseline = "fp-am"), id = "e2"))
        assertEquals("a second edit joins the first", listOf("c1", "e1"), store.ids())
        sink.docs[path] = storedBooking("fp-n1")
        assertEquals(ReplayReport(2, 0, 0), replayer(store).replay("u1"))
        val (at, fields) = sink.written.single()
        assertEquals(path, at)
        assertEquals("PM", fields["timeSlot"])
    }

    @Test fun deletedAfterAnEditItIsComparedWithWhatFirestoreSends() = runTest {
        val store = openedAgain()
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", baseline = "fp-n1"), id = "e1"))
        store.enqueueBookingDelete(delete(fingerprint = "fp-edited"))
        assertEquals("fp-n1", store.entries.value.single().deletePayload().fingerprint)
        assertTrue(store.undo("d1"))
        assertEquals(listOf("c1", "e1"), store.ids())
    }

    /** Fails without the cure: the Replace left it alone, and both bookings ended up on the schedule. */
    @Test fun replacedItIsDeletedOnceFirestoreHasSentIt() = runTest {
        val store = openedAgain()
        store.enqueueBookingReplace(replaceEntry(newId = "new1", replaced = listOf(ReplacedBookingPayload("bookings", "n1", "fp-n1")), id = "r1"))
        assertFalse(store.entries.value.single().replacePayload().replaced.single().createdOffline)
        assertEquals(ReplayReport(0, 1, 0), replayer(store, stillHoldsIt).replay("u1"))
        assertTrue("nothing yet", sink.committed.isEmpty())
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsIt).replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue(tombstone in sink.docs)
        assertTrue("organizations/o1/bookings/new1" in sink.docs)
    }

    // MARK: - A phone with no space left

    @Test fun onAFullPhoneANewBookingIsSentAllTheSame() = runTest {
        val file = MemoryOutboxFile()
        val store = storeOf(file)
        store.enqueueBookingSave(createEntry())
        file.full = true
        assertEquals(ReplayReport(1, 0, 0), replayer(store).replay("u1"))
        assertEquals(listOf(path), sink.sets.map { it.first })
        assertTrue(store.ids().isEmpty())
    }
}
