package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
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
@OptIn(ExperimentalCoroutinesApi::class)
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

    /** The signal is just back: it sends the booking as [fp] a moment after this phone has first looked on the server. */
    private fun TestScope.sendsItLater(fp: String = "fp-n1") = FirestoreQueue(sink) { sent ->
        launch {
            delay(2_000)
            sink.docs[path] = storedBooking(fp)
            sent(null)
        }
    }

    private fun wrote() = sink.committed.flatten().map { it.first }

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

    /** Fails when the first look is the last one: it came before Firestore's copy did. */
    @Test fun lookedForTooEarlyItIsLookedForAgain() = runTest {
        val store = openedAgain()
        store.enqueueBookingDelete(delete())
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsItLater()).replay("u1"))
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

    /** Its tombstone says it is gone, whatever Firestore still holds: nothing is waited for. */
    @Test fun oneWithItsTombstoneIsDoneThoughFirestoreHoldsMore() = runTest {
        val store = openedAgain()
        store.enqueueBookingDelete(delete())
        sink.docs[tombstone] = storedBooking()
        val before = currentTime
        assertEquals(ReplayReport(1, 0, 0), replayer(store, stillHoldsIt).replay("u1"))
        assertEquals(before, currentTime)
        assertTrue("nothing written", wrote().isEmpty())
        assertTrue(store.ids().isEmpty())
    }

    /** Fails without the cure: their own edit, still with Firestore, was taken for somebody else's and the delete was lost. */
    @Test fun theirOwnEditStillWithFirestoreIsNotSomebodyElsesChange() = runTest {
        val store = storeOf(MemoryOutboxFile())
        sink.docs[path] = storedBooking("fp-before")
        store.enqueueBookingDelete(delete(fingerprint = "fp-edited"))
        val r = replayer(store, stillHoldsIt)
        assertEquals(ReplayReport(0, 1, 0), r.replay("u1"))
        assertEquals(listOf("d1" to 0), store.entries.value.map { it.id to it.attemptCount })
        assertTrue(r.refused.value.isEmpty() && results.records.value.isEmpty())
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsItLater("fp-edited")).replay("u1"))
        assertFalse(path in sink.docs)
    }

    // MARK: - An edit the app had given to Firestore when Android closed it

    private fun edit(id: String = "e1", baseline: String = "fp-n1", slot: String = "AM") =
        saveEntry(savePayload(documentId = "n1", set = mapOf("timeSlot" to slot), baseline = baseline), id = id)

    /** The app opened again after it was closed right as [edit] was given to Firestore. */
    private suspend fun TestScope.openedAgainAfterAnEdit(): OutboxStore {
        val file = MemoryOutboxFile()
        val store = storeOf(file)
        store.enqueueBookingSave(edit())
        var asClosed = ""
        sink.answerAtOnce = null
        sink.onUpdate = { asClosed = file.text.orEmpty() }
        replayer(store).replay("u1")
        assertEquals(listOf(path), sink.written.map { it.first })
        sink.onUpdate = null
        sink.answerAtOnce = Result.success(Unit)
        sink.written.clear()
        sink.docs[path] = storedBooking("fp-n1")
        return storeOf(MemoryOutboxFile(asClosed)).also { it.load() }
    }

    /** Fails without the mark: it was compared with the copy before the edit, and kept as changed by somebody else. */
    @Test fun deletedAfterItsEditWasHandedOverItIsComparedWithTheEditedCopy() = runTest {
        val store = openedAgainAfterAnEdit()
        store.enqueueBookingDelete(delete(fingerprint = "fp-edited"))
        assertEquals("fp-edited", store.entries.value.single().deletePayload().fingerprint)
        val r = replayer(store, sendsItLater("fp-edited"))
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue(r.refused.value.isEmpty() && results.records.value.isEmpty())
    }

    /** The same for a Replace. */
    @Test fun replacedAfterItsEditWasHandedOverItIsComparedWithTheEditedCopy() = runTest {
        val store = openedAgainAfterAnEdit()
        store.enqueueBookingReplace(replaceEntry(newId = "new1", replaced = listOf(ReplacedBookingPayload("bookings", "n1", "fp-edited")), id = "r1"))
        assertEquals("fp-edited", store.entries.value.single().replacePayload().replaced.single().fingerprint)
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsItLater("fp-edited")).replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue("organizations/o1/bookings/new1" in sink.docs)
    }

    /** A second edit never left the phone: the delete is compared with the copy before that one, as Firestore sends it. */
    @Test fun aLaterEditThatNeverLeftThePhoneIsNotWhatItIsComparedWith() = runTest {
        val store = openedAgainAfterAnEdit()
        store.enqueueBookingSave(edit("e2", baseline = "fp-edited", slot = "PM"))
        assertEquals("it does not join the one handed over", listOf("e1", "e2"), store.ids())
        store.enqueueBookingDelete(delete(fingerprint = "fp-twice"))
        assertEquals("fp-edited", store.entries.value.single().deletePayload().fingerprint)
    }

    /** Fails when the mark stays: the server holds the copy before the edit, and the delete is compared with that. */
    @Test fun anEditTheServerFailedIsNotWithFirestoreAnyMore() = runTest {
        val store = storeOf(MemoryOutboxFile())
        store.enqueueBookingSave(edit())
        sink.docs[path] = storedBooking("fp-n1")
        sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        assertEquals(ReplayReport(0, 1, 0), replayer(store).replay("u1"))
        assertEquals(listOf("e1" to false), store.entries.value.map { it.id to it.handedOver })
        sink.answerAtOnce = Result.success(Unit)
        store.enqueueBookingDelete(delete(fingerprint = "fp-edited"))
        assertEquals("fp-n1", store.entries.value.single().deletePayload().fingerprint)
        assertEquals(ReplayReport(1, 0, 0), replayer(store).replay("u1"))
        assertFalse(path in sink.docs)
    }

    /** The server's answer came after the wait: the edit goes back in the queue, and nothing of it is with Firestore. */
    @Test fun anEditFailedAfterTheWaitIsNotWithFirestoreEither() = runTest {
        val store = openedAgainAfterAnEdit()
        assertTrue(store.entries.value.single().handedOver)
        sink.answerAtOnce = null
        replayer(store).replay("u1")
        assertTrue("Firestore holds it", store.ids().isEmpty())
        sink.finish!!(Refusal("unavailable"))
        testScheduler.runCurrent()
        assertEquals(listOf("e1" to false), store.entries.value.map { it.id to it.handedOver })
    }

    /** A pass that gives Firestore nothing says nothing of an earlier one that did. */
    @Test fun aPassWithoutTheRulesLeavesTheMarkAsItWas() = runTest {
        val rules = CannedEngine(cannedBookingRules + ("syncWriteAllowed" to { _ -> JsonPrimitive(false) }))
        suspend fun marksAfter(store: OutboxStore) = OutboxReplayer(
            store, FirestoreWriter(rules, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope, results = results,
        ) { 42L }.let { it.replay("u1"); store.entries.value.map { e -> e.handedOver } }
        assertEquals(listOf(true), marksAfter(openedAgainAfterAnEdit()))
        val never = storeOf(MemoryOutboxFile())
        never.enqueueBookingSave(edit())
        assertEquals(listOf(false), marksAfter(never))
        assertTrue(sink.written.isEmpty())
    }

    /** Fails when it stays: the edit of a booking that never came would be refused as deleted on another device. */
    @Test fun theEditBehindARefusedBookingGoesWithIt() = runTest {
        val store = openedAgain()
        store.enqueueBookingSave(edit())
        assertEquals(listOf("c1", "e1"), store.ids())
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val r = replayer(store)
        assertEquals("one booking, one message", ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(listOf("create"), results.records.value.map { it.kind })
        assertTrue(store.ids().isEmpty())
    }

    /** The same when the refusal came after the wait: the booking had left the queue by then. */
    @Test fun theEditBehindABookingRefusedLateGoesWithIt() = runTest {
        val store = storeOf(MemoryOutboxFile())
        store.enqueueBookingSave(createEntry())
        sink.answerAtOnce = null
        replayer(store).replay("u1")
        assertTrue("Firestore holds it", store.ids().isEmpty())
        store.enqueueBookingSave(edit())
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "other"), id = "x1"))
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals("another booking's stays", listOf("x1"), store.ids())
        assertEquals(listOf("create"), results.records.value.map { it.kind })
    }

    /** An edit made while the Replace was being sent waits behind it, and changes nothing once the Replace is undone. */
    @Test fun theEditBehindAReplaceThatIsUndoneGoesWithIt() = runTest {
        val store = storeOf(MemoryOutboxFile())
        store.enqueueBookingReplace(replaceEntry(newId = "n1", id = "r1"))
        store.claim("r1")
        store.enqueueBookingSave(edit())
        store.release("r1")
        assertEquals(listOf("r1", "e1"), store.ids())
        assertTrue(store.undo("r1"))
        assertTrue(store.ids().isEmpty())
    }

    /**
     * Fails when they always go: the new booking waited too long through a sign-out and went to "Not synced", but Firestore had
     * sent it meanwhile. Its edit, made since, is asked about by itself.
     */
    @Test fun theEditBehindOneThatIsOnlyLeftUnsentStays() = runTest {
        val store = openedAgain()
        var now = 1_000L
        val rules = CannedEngine(cannedWaitingRules + cannedBookingRules)
        val r = OutboxReplayer(
            store, FirestoreWriter(rules, sink, PendingWrites(), waitMillis = 1_000), rules, backgroundScope,
            results = results, waiting = WaitingChanges(rules, { "o1" }, now = { now }),
        ) { now }
        r.putAside("u1", null)
        now += KEPT_DAYS_MS + 1
        r.signedIn("u1")
        store.enqueueBookingSave(edit())
        assertEquals(listOf("c1", "e1"), store.ids())
        sink.docs[path] = storedBooking("fp-n1")
        assertEquals(ReplayReport(synced = 1, failed = 0, refused = 1), r.replay("u1"))
        assertEquals(listOf("create"), results.records.value.map { it.kind })
        assertEquals("the edit is sent", listOf(path), sink.written.map { it.first })
        assertTrue(store.ids().isEmpty())
    }

    @Test fun theEditBehindADiscardedBookingGoesWithItAndNoOtherBookings() = runTest {
        val store = openedAgain()
        store.enqueueBookingSave(edit())
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "other"), id = "x1"))
        replayer(store).discard("c1")
        assertEquals(listOf("x1"), store.ids())
    }

    // MARK: - Several at once

    private fun deleteOf(id: String) = deleteEntry(documentId = id, fingerprint = "fp-$id", id = "d-$id")

    /** Fails without the cure: each waited its 15 seconds, though the server had every one of them. */
    @Test fun deletesOfBookingsTheServerHasWaitForNothing() = runTest {
        val store = storeOf(MemoryOutboxFile())
        val ids = (1..10).map { "b$it" }
        ids.forEach {
            sink.docs["organizations/o1/bookings/$it"] = storedBooking("fp-$it")
            store.enqueueBookingDelete(deleteOf(it))
        }
        assertEquals(ReplayReport(10, 0, 0), replayer(store, stillHoldsIt).replay("u1"))
        assertEquals("no wait at all", 0L, currentTime)
        assertTrue(ids.none { "organizations/o1/bookings/$it" in sink.docs })
    }

    /** Fails without the cure: ten waits one after another, with every later change behind them. */
    @Test fun aWaitThatRanOutIsNotRepeatedInThatPass() = runTest {
        val store = storeOf(MemoryOutboxFile())
        (1..10).forEach { store.enqueueBookingDelete(deleteOf("b$it")) }
        store.enqueueBookingReplace(replaceEntry(newId = "new1", replaced = listOf(ReplacedBookingPayload("bookings", "b11", "fp-b11")), id = "r1"))
        store.enqueue(partialEntry(id = "p1"))
        val r = replayer(store, stillHoldsIt)
        assertEquals("what comes after them is sent", ReplayReport(1, 11, 0), r.replay("u1"))
        assertEquals("one wait for the whole pass", FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, currentTime)
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
        assertTrue(wrote().isEmpty())
        assertEquals("none of them counted as a try", setOf(0), store.entries.value.map { it.attemptCount }.toSet())
        // The next pass may wait again: the signal can be back.
        r.replay("u1")
        assertEquals(2 * FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, currentTime)
    }

    // MARK: - The other answers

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

    /** Discard of the delete is Undo by another button: fails when the create it had taken goes with it. */
    @Test fun discardingTheDeleteGivesTheBookingBack() = runTest {
        val store = openedAgain()
        store.enqueueBookingDelete(delete())
        replayer(store).discard("d1")
        assertEquals(listOf("c1" to true), store.entries.value.map { it.id to it.handedOver })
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
        assertTrue("nothing yet", wrote().isEmpty())
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsItLater()).replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue(tombstone in sink.docs)
        assertTrue("organizations/o1/bookings/new1" in sink.docs)
    }

    /** Fails without the cure: with no mark left on this phone the new booking was made beside the one it replaces. */
    @Test fun aReplaceOfABookingOnlyFirestoreHoldsWaitsForIt() = runTest {
        val store = storeOf(MemoryOutboxFile())
        store.enqueueBookingReplace(replaceEntry(newId = "new1", replaced = listOf(ReplacedBookingPayload("bookings", "n1", "fp-n1")), id = "r1"))
        assertEquals(ReplayReport(0, 1, 0), replayer(store, stillHoldsIt).replay("u1"))
        assertTrue("nothing yet", wrote().isEmpty())
        assertEquals(listOf("r1" to 0), store.entries.value.map { it.id to it.attemptCount })
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsItLater()).replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue(tombstone in sink.docs)
        assertTrue("organizations/o1/bookings/new1" in sink.docs)
    }

    /** Fails when only a Replace with nothing left to delete waits: the first was deleted, and the second came after it. */
    @Test fun aReplaceOfTwoWaitsForTheOneStillOnItsWay() = runTest {
        val there = "organizations/o1/bookings/b2"
        val store = storeOf(MemoryOutboxFile())
        sink.docs[there] = storedBooking("fp-b2")
        val both = listOf(ReplacedBookingPayload("bookings", "b2", "fp-b2"), ReplacedBookingPayload("bookings", "n1", "fp-n1"))
        store.enqueueBookingReplace(replaceEntry(newId = "new1", replaced = both, id = "r1"))
        assertEquals(ReplayReport(0, 1, 0), replayer(store, stillHoldsIt).replay("u1"))
        assertTrue("nothing yet, not even the one that is there", wrote().isEmpty() && there in sink.docs)
        assertEquals(listOf("r1" to 0), store.entries.value.map { it.id to it.attemptCount })
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsItLater()).replay("u1"))
        assertTrue(there !in sink.docs && path !in sink.docs)
        assertTrue(tombstone in sink.docs && "organizations/o1/deletedBookings/b2" in sink.docs)
        assertTrue("organizations/o1/bookings/new1" in sink.docs)
    }

    /** Fails without the cure: their own edit, still with Firestore, was taken for somebody else's and the Replace was refused. */
    @Test fun aReplaceThatFindsAChangeTooEarlyLooksAgain() = runTest {
        val store = storeOf(MemoryOutboxFile())
        sink.docs[path] = storedBooking("fp-before")
        store.enqueueBookingReplace(replaceEntry(newId = "new1", replaced = listOf(ReplacedBookingPayload("bookings", "n1", "fp-edited")), id = "r1"))
        val r = replayer(store, stillHoldsIt)
        assertEquals(ReplayReport(0, 1, 0), r.replay("u1"))
        assertTrue(wrote().isEmpty() && r.refused.value.isEmpty() && results.records.value.isEmpty())
        assertEquals(listOf("r1" to 0), store.entries.value.map { it.id to it.attemptCount })
        assertEquals(ReplayReport(1, 0, 0), replayer(store, sendsItLater("fp-edited")).replay("u1"))
        assertFalse(path in sink.docs)
        assertTrue("organizations/o1/bookings/new1" in sink.docs)
    }

    /** Its tombstone says it is gone: the new booking is made at once. */
    @Test fun aReplaceOfADeletedBookingWaitsForNothing() = runTest {
        val store = storeOf(MemoryOutboxFile())
        sink.docs[tombstone] = storedBooking()
        store.enqueueBookingReplace(replaceEntry(newId = "new1", replaced = listOf(ReplacedBookingPayload("bookings", "n1", "fp-n1")), id = "r1"))
        assertEquals(ReplayReport(1, 0, 0), replayer(store, stillHoldsIt).replay("u1"))
        assertEquals(0L, currentTime)
        assertEquals(listOf("organizations/o1/bookings/new1"), wrote())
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
