package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/** Queuing booking changes (RULEBOOK §2, iOS `OfflineOutboxStore` enqueue rules) with canned answers (BookingFakes.kt). */
class BookingOutboxStoreTest {
    private val engine = CannedEngine(cannedBookingRules)
    private val file = MemoryOutboxFile()
    private val store = OutboxStore(engine, file, Dispatchers.Unconfined)

    @Test fun aDeleteIsQueuedUnderTheRulebooksActionId() = runTest {
        assertEquals(BookingEnqueueResult.Queued, store.enqueueBookingDelete(deleteEntry()))
        assertEquals("booking.delete", store.entries.value.single().actionId)
        assertTrue("bookingDeleteOfflineAction" in engine.calls)
    }

    @Test fun aSubcontractorBookingDeleteIsOnlineOnly() = runTest {
        assertEquals(BookingEnqueueResult.OnlineOnly, store.enqueueBookingDelete(deleteEntry(collection = "subcontractorBookings")))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun withoutARulebookAnswerNothingIsQueued() = runTest {
        val bare = OutboxStore(CannedEngine(cannedBookingRules - "bookingDeleteOfflineAction"), MemoryOutboxFile(), Dispatchers.Unconfined)
        assertEquals(BookingEnqueueResult.RulesUnavailable, bare.enqueueBookingDelete(deleteEntry()))
        assertTrue(bare.entries.value.isEmpty())
    }

    @Test fun deletingABookingCreatedOfflineSendsNothing() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true)))
        assertEquals(BookingEnqueueResult.DroppedLocal, store.enqueueBookingDelete(deleteEntry(documentId = "N1")))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aDeleteReplacesAQueuedEditAndKeepsItsBaseline() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(baseline = "fp-synced")))
        store.enqueueBookingDelete(deleteEntry(fingerprint = "fp-after-edit"))
        val only = store.entries.value.single()
        assertEquals(OutboxOperation.BOOKING_DELETE, only.operation)
        assertEquals("fp-synced", only.deletePayload().fingerprint)
    }

    /** RULEBOOK §2 "A queued delete replaces any queued edit": every one, not just the first; the oldest baseline. */
    @Test fun aDeleteReplacesEveryQueuedEditAndKeepsTheOldestBaseline() = runTest {
        // A field inside another field never joins (Firestore refuses `a` with `a.b`), so these stay two edits.
        store.enqueueBookingSave(saveEntry(savePayload(set = mapOf("notes" to "a"), baseline = "fp-oldest"), id = "e1", createdAtMs = 1L))
        store.enqueueBookingSave(saveEntry(savePayload(set = mapOf("notes.x" to "b"), baseline = "fp-later"), id = "e2", createdAtMs = 2L))
        assertEquals(listOf("e1", "e2"), store.entries.value.map { it.id })
        assertEquals(BookingEnqueueResult.Queued, store.enqueueBookingDelete(deleteEntry(fingerprint = "fp-now", id = "d1")))
        val only = store.entries.value.single()
        assertEquals("d1", only.id)
        assertEquals("fp-oldest", only.deletePayload().fingerprint)
    }

    @Test fun deletingABookingCreatedOfflineDropsItsCreateAndEveryLaterSave() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true), id = "c1", createdAtMs = 1L))
        // A dotted field never joins a create, so this edit is queued on its own.
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", set = mapOf("notes.x" to "b")), id = "e1", createdAtMs = 2L))
        assertEquals(listOf("c1", "e1"), store.entries.value.map { it.id })
        assertEquals(BookingEnqueueResult.DroppedLocal, store.enqueueBookingDelete(deleteEntry(documentId = "n1")))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aReplaceTakesEveryQueuedEditAndUndoGivesThemAllBack() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", set = mapOf("notes" to "a"), baseline = "fp-oldest"), id = "e1", createdAtMs = 1L))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", set = mapOf("notes.x" to "b"), baseline = "fp-later"), id = "e2", createdAtMs = 2L))
        store.enqueueBookingReplace(replaceEntry(id = "r1"))
        assertEquals(listOf("r1"), store.entries.value.map { it.id })
        val row = store.entries.value.single().replacePayload().replaced.single()
        assertEquals("fp-oldest", row.fingerprint)
        assertEquals(listOf("e1", "e2"), row.allTaken().map { it.id })
        assertTrue(store.undo("r1"))
        assertEquals(listOf("e1", "e2"), store.entries.value.map { it.id })
    }

    @Test fun twoEditsBecomeOneWithTheFirstBaseline() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(set = mapOf("timeSlot" to "AM"), baseline = "fp1")))
        store.enqueueBookingSave(saveEntry(savePayload(set = mapOf("timeSlot" to "PM", "notes" to "x"), baseline = "fp2")))
        val save = store.entries.value.single().savePayload()
        assertEquals(JsonPrimitive("PM"), save.set["timeSlot"])
        assertEquals(JsonPrimitive("x"), save.set["notes"])
        assertEquals("fp1", save.baselineFingerprint)
    }

    @Test fun anEditOfAQueuedCreateStaysACreate() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, set = mapOf("timeSlot" to "AM"))))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", set = mapOf("timeSlot" to "PM"))))
        val save = store.entries.value.single().savePayload()
        assertTrue(save.isCreate)
        assertEquals(JsonPrimitive("PM"), save.set["timeSlot"])
    }

    @Test fun aReplaceTakesTheReplacedBookingsQueuedEdit() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", baseline = "fp-synced"), id = "e1"))
        assertEquals(BookingEnqueueResult.Queued, store.enqueueBookingReplace(replaceEntry(id = "r1")))
        val replace = store.entries.value.single()
        assertEquals("r1", replace.id)
        val row = replace.replacePayload().replaced.single()
        assertEquals("fp-synced", row.fingerprint)
        assertEquals("e1", row.taken?.id)
        assertFalse(row.createdOffline)
    }

    @Test fun aReplaceOfABookingCreatedOfflineMarksIt() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", isCreate = true), id = "c1"))
        store.enqueueBookingReplace(replaceEntry(id = "r1"))
        val row = store.entries.value.single().replacePayload().replaced.single()
        assertTrue(row.createdOffline)
        assertEquals("c1", row.taken?.id)
    }

    @Test fun deletingTheNewBookingOfAQueuedReplaceDropsItAndGivesBackWhatItTook() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1"), id = "e1", createdAtMs = 5L))
        store.enqueueBookingReplace(replaceEntry(newId = "new1", id = "r1"))
        assertEquals(BookingEnqueueResult.DroppedLocal, store.enqueueBookingDelete(deleteEntry(documentId = "new1")))
        assertEquals(listOf("e1"), store.entries.value.map { it.id })
    }

    @Test fun anEditOfTheNewBookingJoinsTheReplace() = runTest {
        store.enqueueBookingReplace(replaceEntry(newId = "new1", id = "r1"))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "new1", set = mapOf("timeSlot" to "PM"))))
        val replace = store.entries.value.single().replacePayload()
        assertEquals(JsonPrimitive("PM"), replace.booking.set["timeSlot"])
        assertTrue(replace.booking.isCreate)
    }

    @Test fun aReplaceRemovingAnotherReplacesNewBookingIsRefused() = runTest {
        store.enqueueBookingReplace(replaceEntry(newId = "new1", id = "r1"))
        val second = replaceEntry(newId = "new2", replaced = listOf(ReplacedBookingPayload("bookings", "new1", "fp")), id = "r2")
        assertEquals(BookingEnqueueResult.Conflict, store.enqueueBookingReplace(second))
        assertEquals(listOf("r1"), store.entries.value.map { it.id })
    }

    @Test fun undoDeleteRemovesItUnsent() = runTest {
        store.enqueueBookingDelete(deleteEntry(id = "d1"))
        assertTrue(store.undo("d1"))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun undoReplaceGivesBackTheTakenChangesInTheirPlace() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "x"), id = "first", createdAtMs = 1L))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1"), id = "e1", createdAtMs = 5L))
        store.enqueueBookingReplace(replaceEntry(id = "r1", createdAtMs = 20L))
        assertTrue(store.undo("r1"))
        assertEquals(listOf("first", "e1"), store.entries.value.map { it.id })
    }

    @Test fun onlyADeleteOrAReplaceCanBeUndone() = runTest {
        store.enqueueBookingSave(saveEntry(id = "e1"))
        assertFalse(store.undo("e1"))
        assertEquals(1, store.entries.value.size)
    }

    @Test fun anItemBeingSentCannotBeUndone() = runTest {
        store.enqueueBookingDelete(deleteEntry(id = "d1"))
        store.claim("d1")
        assertFalse(store.undo("d1"))
        store.release("d1")
        assertTrue(store.undo("d1"))
    }

    @Test fun theQueueSurvivesARestart() = runTest {
        store.enqueueBookingReplace(replaceEntry(id = "r1"))
        val again = OutboxStore(engine, file, Dispatchers.Unconfined)
        again.load()
        assertEquals("r1", again.entries.value.single().id)
        assertEquals("new1", again.entries.value.single().replacePayload().booking.documentId)
    }
}
