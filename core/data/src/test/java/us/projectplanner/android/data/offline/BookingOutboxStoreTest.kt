package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.CreateDocumentFields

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

    /** Fails when an edit joins the first that waits: the second is sent after it, and the newest slot is lost. */
    @Test fun anEditJoinsOnlyTheLastWaitingChangeOfItsBooking() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(set = mapOf("timeSlot" to "AM")), id = "e1"))
        store.claim("e1")
        store.enqueueBookingSave(saveEntry(savePayload(set = mapOf("timeSlot" to "PM")), id = "e2"))
        store.release("e1")
        store.enqueueBookingSave(saveEntry(savePayload(set = mapOf("timeSlot" to "FULL DAY")), id = "e3"))
        assertEquals(listOf("e1" to "AM", "e2" to "FULL DAY"), store.entries.value.map { it.id to (it.savePayload().set["timeSlot"] as JsonPrimitive).content })
    }

    /** The same for the new booking of a Replace. */
    @Test fun anEditDoesNotGoIntoAReplaceWithALaterEditBehindIt() = runTest {
        store.enqueueBookingReplace(replaceEntry(newId = "new1", id = "r1"))
        store.claim("r1")
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "new1", set = mapOf("timeSlot" to "AM")), id = "e1"))
        store.release("r1")
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "new1", set = mapOf("timeSlot" to "PM")), id = "e2"))
        assertEquals(listOf("r1", "e1"), store.entries.value.map { it.id })
        assertEquals(JsonPrimitive("PM"), store.entries.value.last().savePayload().set["timeSlot"])
    }

    @Test fun anEditOfAQueuedCreateStaysACreate() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, set = mapOf("timeSlot" to "AM"))))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", set = mapOf("timeSlot" to "PM"))))
        val save = store.entries.value.single().savePayload()
        assertTrue(save.isCreate)
        assertEquals(JsonPrimitive("PM"), save.set["timeSlot"])
    }

    /** Plan 1.123.0 #203 L2: an edit joined into a queued create keeps the create's builder, so the replay still writes it. */
    @Test fun anEditJoinedIntoAQueuedCreateKeepsItsBuilder() = runTest {
        val create = savePayload(
            documentId = "n1", isCreate = true, collection = "managerSiteBookings", builder = "managerSiteBookingCreateDocument",
            timestamps = mapOf("date" to 1_765_670_400_000L, "createdAt" to 1_765_600_000_000L),
        )
        store.enqueueBookingSave(saveEntry(create))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", set = mapOf("timeSlot" to "PM"), collection = "managerSiteBookings")))
        val save = store.entries.value.single().savePayload()
        assertTrue(save.isCreate)
        assertEquals("managerSiteBookingCreateDocument", save.builder)
        assertEquals("managerSiteBookingCreateDocument", save.createDocument()?.builder)
        assertEquals(JsonPrimitive("PM"), save.set["timeSlot"])
    }

    /** #203 L2: an edit joined into a queued Replace (its new booking) keeps the new booking's builder too. */
    @Test fun anEditJoinedIntoAQueuedReplaceKeepsTheNewBookingsBuilder() = runTest {
        store.enqueueBookingReplace(replaceEntry(newId = "new1", id = "r1"))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "new1", set = mapOf("timeSlot" to "PM"))))
        val booking = store.entries.value.single().replacePayload().booking
        assertTrue(booking.isCreate)
        assertEquals("bookingCreateDocument", booking.builder)
        assertEquals("bookingCreateDocument", booking.createDocument()?.builder)
        assertEquals(listOf("date", "createdAt"), booking.timestampFields)
    }

    /**
     * #203 L4: an edit that changes `date` joined into a queued create that has it as a Timestamp field: the newer value
     * wins and `date` stays a Timestamp field (never a bare number on the server), `createdAt` untouched; the joined
     * create still passes the writer's checks.
     */
    @Test fun anEditWithADateJoinedIntoAQueuedCreateKeepsDateATimestampField() = runTest {
        val create = savePayload(
            documentId = "n1", isCreate = true,
            timestamps = mapOf("date" to 1_797_206_400_000L, "createdAt" to 1_765_700_000_000L),
        )
        store.enqueueBookingSave(saveEntry(create))
        val edit = savePayload(documentId = "n1").copy(
            set = JsonObject(mapOf("date" to JsonPrimitive(1_797_292_800_000L), "timeSlot" to JsonPrimitive("PM"))),
        )
        store.enqueueBookingSave(saveEntry(edit))
        val save = store.entries.value.single().savePayload()
        assertTrue(save.isCreate)
        assertEquals(JsonPrimitive(1_797_292_800_000L), save.set["date"])
        assertEquals(JsonPrimitive(1_765_700_000_000L), save.set["createdAt"])
        assertEquals(listOf("date", "createdAt"), save.timestampFields)
        val doc = save.createDocument()!!
        assertNull(CreateDocumentFields.problem(doc, "organizations/o1/bookings/n1"))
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

    /** Fails without the fix: the page that had queued the create was told that it was refused, so the next press booked the same people again. */
    @Test fun aCreateTakenByAReplaceIsStillInTheQueue() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", isCreate = true), id = "c1"))
        store.enqueueBookingReplace(replaceEntry(id = "r1"))
        assertFalse("inside the Replace", store.leftUnsent("c1"))
        assertTrue(store.leftUnsent("c2"))
        assertTrue(store.undo("r1"))
        assertFalse("back in the queue", store.leftUnsent("c1"))
        store.enqueueBookingReplace(replaceEntry(id = "r2"))
        store.remove("r2")
        assertTrue("the Replace was carried out: there is no such booking", store.leftUnsent("c1"))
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
        // Also while the first Replace is being sent: the iPhone asks this first.
        store.claim("r1")
        assertEquals(BookingEnqueueResult.Conflict, store.enqueueBookingReplace(second))
        assertEquals(listOf("r1"), store.entries.value.map { it.id })
    }

    /** RULEBOOK §2, 1.175.0 (P60): a booking whose own save is on its way is not replaced; once it has gone it is. */
    @Test fun replacingABookingBeingSentIsRefusedAndNothingIsTaken() = runTest {
        for (created in listOf(false, true)) {
            val store = OutboxStore(CannedEngine(cannedBookingRules), MemoryOutboxFile(), Dispatchers.Unconfined)
            store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", isCreate = created), id = "e1"))
            store.claim("e1")
            val before = store.entries.value
            assertEquals("created $created", BookingEnqueueResult.BeingSent, store.enqueueBookingReplace(replaceEntry(id = "r1")))
            assertEquals("created $created", before, store.entries.value)
            store.release("e1")
            assertEquals("created $created", BookingEnqueueResult.Queued, store.enqueueBookingReplace(replaceEntry(id = "r1")))
            assertEquals("created $created", listOf("r1"), store.entries.value.map { it.id })
        }
    }

    /** Its delete on its way is refused too (iOS `isInFlight` goes by the booking, whatever is being sent). */
    @Test fun replacingABookingWhoseDeleteIsBeingSentIsRefused() = runTest {
        store.enqueueBookingDelete(deleteEntry(documentId = "OLD1", id = "d1"))
        store.claim("d1")
        assertEquals(BookingEnqueueResult.BeingSent, store.enqueueBookingReplace(replaceEntry(id = "r1")))
        assertEquals(listOf("d1"), store.entries.value.map { it.id })
    }

    /** Another booking being sent, or the same id in the other collection, is no reason to refuse. */
    @Test fun anotherBookingBeingSentDoesNotStopAReplace() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "x"), id = "e1"))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", collection = "managerSiteBookings"), id = "e2"))
        store.claim("e1")
        store.claim("e2")
        assertEquals(BookingEnqueueResult.Queued, store.enqueueBookingReplace(replaceEntry(id = "r1")))
        assertEquals(listOf("e1", "e2", "r1"), store.entries.value.map { it.id })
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
