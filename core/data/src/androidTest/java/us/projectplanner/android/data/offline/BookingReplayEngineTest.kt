package us.projectplanner.android.data.offline

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FirestoreJson
import us.projectplanner.android.data.TestEngine
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.bookingCreateDocument
import us.projectplanner.android.rulebook.bookingDeleteFingerprint
import us.projectplanner.android.rulebook.managerSiteBookingCreateDocument

/**
 * Booking items replayed with the real packed rulebook (RULEBOOK §2 "Offline delete", "Offline Replace", "Not
 * synced") and a stand-in for Firestore that runs transactions in memory: no Firestore, so it runs in CI's emulator
 * job. Every expected value was checked with node against canonical-business.js. The app's [CreateGuard] is on: a new
 * labour booking is written only as the rulebook's `bookingCreateDocument` gives it (rulebook 1.123.0, known issue #49
 * closed for creates); a manager schedule booking only as `managerSiteBookingCreateDocument` gives it (1.124.0, web P52).
 */
@RunWith(AndroidJUnit4::class)
class BookingReplayEngineTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val json = Json { encodeDefaults = true }
    private val sink = MemorySink()
    private val store by lazy { OutboxStore(engine, MemoryFile(), Dispatchers.Unconfined) }
    private val results by lazy { OfflineSyncResultStore(engine, MemoryFile(), Dispatchers.Unconfined) }

    /** 24 Nov 2026 09:14 UTC. */
    private val now = 1795511640000L

    private fun TestScope.replayer() = OutboxReplayer(
        store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 5_000), engine, backgroundScope,
        results = results,
        notifier = SyncResultNotifier { _, _ -> true },
    ) { now }

    /** A labour booking: midnight UTC is midnight in London in November. */
    private fun stored(day: String = "2026-11-24", slot: String = "FULL DAY", start: String? = null, end: String? = null): JsonObject {
        val seconds = java.time.Instant.parse("${day}T00:00:00Z").epochSecond
        val fields = mutableMapOf<String, Any?>(
            "operativeId" to "OP-1",
            "projectId" to "Job-1",
            "date" to Timestamp(seconds, 0),
            "timeSlot" to slot,
            "status" to "Confirmed",
        )
        start?.let { fields["workStartTime"] = it }
        end?.let { fields["workEndTime"] = it }
        return FirestoreJson.document(fields)
    }

    private suspend fun fingerprint(doc: JsonObject): String =
        engine.bookingDeleteFingerprint(JsonObject(doc + ("collection" to JsonPrimitive("bookings"))), zone)!!

    private val attempted = SyncSummaryBooking(dayKey = "2026-11-24", timeSlot = "FULL DAY")

    private fun entry(operation: String, actionId: String, payload: JsonObject, id: String, at: Long = 1L) =
        OutboxEntry(id, actionId, operation, "o1", "u1", id, payload, at)

    private suspend fun deleteEntry(id: String = "d1", documentId: String = "b1"): OutboxEntry = entry(
        OutboxOperation.BOOKING_DELETE, "booking.delete",
        json.encodeToJsonElement(BookingDeletePayload("bookings", documentId, fingerprint(stored()), zone, attempted)) as JsonObject,
        id,
    )

    private fun save(documentId: String, isCreate: Boolean, slot: String = "AM") = BookingSavePayload(
        collection = "bookings",
        documentId = documentId,
        isCreate = isCreate,
        set = JsonObject(mapOf("timeSlot" to JsonPrimitive(slot))),
        timeZone = zone,
        summary = SyncSummaryBooking(dayKey = "2026-11-24", timeSlot = slot),
    )

    /** 24 Nov 2026, 00:00 UTC (midnight in London): the new booking's day. */
    private val dayMs = 1795478400000L

    /** A queued create of a new labour booking, as the real `bookingCreateDocument` builds it. */
    private suspend fun created(documentId: String, slot: String = "FULL DAY"): BookingSavePayload {
        val input = JsonObject(mapOf(
            "id" to JsonPrimitive(documentId), "operativeId" to JsonPrimitive("OP-1"), "projectId" to JsonPrimitive("Job-1"),
            "dateMs" to JsonPrimitive(dayMs), "timeSlot" to JsonPrimitive(slot), "status" to JsonPrimitive("Confirmed"),
            "bookedBy" to JsonPrimitive("Booker"), "createdAtMs" to JsonPrimitive(now),
        ))
        val doc = (engine.bookingCreateDocument(input) as CreateDocumentAnswer.Ok).document
        return checkNotNull(BookingSavePayload.create("o1", "bookings", doc, zone, SyncSummaryBooking(dayKey = "2026-11-24", timeSlot = slot)))
    }

    /** A new manager schedule booking, as the real `managerSiteBookingCreateDocument` builds it (1.124.0, web P52). */
    private suspend fun managerDocument(documentId: String): us.projectplanner.android.rulebook.CreateDocument {
        val input = JsonObject(mapOf(
            "id" to JsonPrimitive(documentId), "organizationId" to JsonPrimitive("o1"), "userId" to JsonPrimitive("U-1"),
            "dateMs" to JsonPrimitive(dayMs), "createdAtMs" to JsonPrimitive(now), "timeSlot" to JsonPrimitive("FULL DAY"),
            "locationType" to JsonPrimitive("office"),
        ))
        return (engine.managerSiteBookingCreateDocument(input) as CreateDocumentAnswer.Ok).document
    }

    private fun saveEntry(payload: BookingSavePayload, id: String) = entry(
        OutboxOperation.BOOKING_SAVE, if (payload.isCreate) "booking.create" else "booking.edit",
        json.encodeToJsonElement(payload) as JsonObject, id,
    )

    private suspend fun replaceEntry(id: String = "r1"): OutboxEntry = entry(
        OutboxOperation.BOOKING_REPLACE, "booking.replace",
        json.encodeToJsonElement(BookingReplacePayload(
            created("new1"),
            listOf(ReplacedBookingPayload("bookings", "old1", fingerprint(stored()), summary = attempted)),
        )) as JsonObject,
        id, at = 2L,
    )

    // MARK: - Delete

    @Test fun anUnchangedBookingIsDeletedWithItsTombstone() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = stored()
        assertEquals(BookingEnqueueResult.Queued, store.enqueueBookingDelete(deleteEntry()))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val writes = sink.committed.single()
        assertEquals("organizations/o1/bookings/b1" to null, writes[0])
        assertEquals("organizations/o1/deletedBookings/b1", writes[1].first)
        assertEquals("android", writes[1].second!!["deletedFrom"])
        assertEquals("u1", writes[1].second!!["deletedBy"])
        assertEquals(MemorySink.SERVER_TIME, writes[1].second!!["deletedAt"])
        // A tombstone has no write metadata (RULEBOOK §2).
        assertTrue("updatedBy" !in writes[1].second!!)
    }

    @Test fun aBookingAlreadyDeletedElsewhereIsDone() = runTest {
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertTrue(sink.committed.single().isEmpty())
    }

    @Test fun aBookingChangedElsewhereIsKeptAndShownOnNotSynced() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = stored("2026-11-25", "AM", "08:00", "12:00")
        store.enqueueBookingDelete(deleteEntry())
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals("Changed on another device — not deleted", r.refused.value.single().message)
        val record = results.records.value.single()
        // The live booking as the rulebook's reader reads it, its day in the organisation's zone.
        assertEquals(SyncSummaryBooking(dayKey = "2026-11-25", startTime = "08:00", endTime = "12:00", timeSlot = "AM"), record.live)
        val row = results.rows(results.records.value, "u1", zone, "o1")!!.single()
        assertEquals("You tried to delete Tue 24 Nov · Full day", row.title)
        assertEquals("Now Wed 25 Nov, now 08:00–12:00", row.detail)
        assertEquals("24 Nov, 09:14", row.whenText)
        assertEquals("2026-11-25", row.dayKey)
    }

    @Test fun aPermissionRefusalOfABookingStillThereIsFinal() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = stored()
        sink.errors += "permission-denied"
        store.enqueueBookingDelete(deleteEntry())
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(
            "Not deleted — you can no longer delete this booking, so it is back on the schedule",
            r.refused.value.single().message,
        )
        assertEquals("You no longer have permission", results.rows(results.records.value, "u1", zone, "o1")!!.single().detail)
    }

    @Test fun deletingABookingCreatedOfflineSendsNothing() = runTest {
        store.enqueueBookingSave(saveEntry(save("n1", isCreate = true), "c1"))
        assertEquals(BookingEnqueueResult.DroppedLocal, store.enqueueBookingDelete(deleteEntry(documentId = "n1")))
        assertTrue(store.entries.value.isEmpty())
    }

    // MARK: - Save

    @Test fun anEditOfABookingDeletedElsewhereIsRefusedAsMissing() = runTest {
        sink.updateError = "not-found"
        store.enqueueBookingSave(saveEntry(save("b1", isCreate = false), "e1"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals("This booking was cancelled or deleted on another device.", r.refused.value.single().message)
        val row = results.rows(results.records.value, "u1", zone, "o1")!!.single()
        assertEquals("You tried to change Tue 24 Nov · AM", row.title)
        assertEquals("Deleted on another device", row.detail)
    }

    /**
     * After a refusal the writer asks the real rulebook before it answers, on another thread: the test's own clock would run past the
     * wait for the server meanwhile, and the refusal would be a late one.
     */
    private suspend fun <T> onARealClock(replay: suspend () -> T): T = withContext(Dispatchers.Default) { replay() }

    /** 1.198.0 (P953): a new booking the server refuses is a "Not synced" row with its real reason, and the alert says the same. */
    @Test fun aRefusedNewBookingSaysItsRealReason() = runTest {
        sink.setError = "permission-denied"
        store.enqueueBookingSave(saveEntry(created("n1"), "c1"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), onARealClock { r.replay("u1") })
        val row = results.rows(results.records.value, "u1", zone, "o1")!!.single()
        assertEquals("You tried to book Tue 24 Nov · Full day" to "You no longer have permission", row.title to row.detail)
        assertEquals("You no longer have permission", r.refused.value.single().message)
        assertEquals("another company is open", null, results.rows(results.records.value, "u1", zone, "o2")!!.single().dayKey)
    }

    /** The same for an edit: with no tombstone it is not told as deleted, and the alert and the row say the same. */
    @Test fun aRefusedEditSaysItsRealReason() = runTest {
        sink.updateError = "permission-denied"
        store.enqueueBookingSave(saveEntry(save("b1", isCreate = false), "e1"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), onARealClock { r.replay("u1") })
        val row = results.rows(results.records.value, "u1", zone, "o1")!!.single()
        assertEquals("You tried to change Tue 24 Nov · AM" to "You no longer have permission", row.title to row.detail)
        assertEquals("You no longer have permission", r.refused.value.single().message)
    }

    /** Rulebook 1.123.0: a queued new booking is written whole, `date` and `createdAt` as Timestamps, never numbers. */
    @Test fun aNewBookingIsWrittenWholeWithTimestamps() = runTest {
        store.enqueueBookingSave(saveEntry(created("n1"), "c1"))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertTrue(sink.updates.isEmpty())
        val (path, fields) = sink.sets.single()
        assertEquals("organizations/o1/bookings/n1", path)
        assertEquals("TIMESTAMP($dayMs)", fields["date"])
        assertEquals("TIMESTAMP($now)", fields["createdAt"])
        assertEquals(MemorySink.SERVER_TIME, fields["updatedAt"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("u1", fields["updatedBy"])
        assertEquals("n1", fields["id"])
        assertTrue(store.entries.value.isEmpty())
    }

    /**
     * Since 1.124.0 (web P52) a new manager schedule booking is written as `managerSiteBookingCreateDocument` gives it:
     * through `createDocument`, its `date` a Timestamp, into `managerSiteBookings` only.
     */
    @Test fun aNewManagerScheduleBookingIsWrittenWithTimestamps() = runTest {
        val payload = checkNotNull(BookingSavePayload.create("o1", "managerSiteBookings", managerDocument("n1"), zone))
        store.enqueueBookingSave(saveEntry(payload, "c1"))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields) = sink.sets.single()
        assertEquals("organizations/o1/managerSiteBookings/n1", path)
        assertEquals("TIMESTAMP($dayMs)", fields["date"])
        assertEquals("TIMESTAMP($now)", fields["createdAt"])
        assertEquals("android", fields["updatedFrom"])
        assertTrue(store.entries.value.isEmpty())
    }

    /** A labour booking's document is never queued into `managerSiteBookings` (#203 L3): there is nothing to queue. */
    @Test fun aLabourDocumentIsNeverQueuedAsAManagerScheduleBooking() = runTest {
        val labour = created("n1")
        val doc = checkNotNull(labour.createDocument())
        assertEquals(null, BookingSavePayload.create("o1", "managerSiteBookings", doc, zone))
        assertEquals(null, BookingSavePayload.create("o1", "bookings", managerDocument("n2"), zone))
    }

    // MARK: - Replace

    @Test fun aReplaceWhoseBookingChangedIsRefusedAndShown() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = stored(slot = "AM")
        store.enqueueBookingReplace(replaceEntry())
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals("Changed on another device — not replaced", r.refused.value.single().message)
        val row = results.rows(results.records.value, "u1", zone, "o1")!!.single()
        assertEquals("You tried to replace Tue 24 Nov · Full day with Tue 24 Nov · Full day", row.title)
        assertEquals("Now AM", row.detail)
        assertTrue(sink.committed.single().isEmpty())
    }

    /**
     * The rulebook says create only (the replaced booking is gone): the new booking alone is created, through
     * `createDocument`, its `date` a Timestamp.
     */
    @Test fun aReplaceThatOnlyCreatesWritesTheNewBookingWithTimestamps() = runTest {
        store.enqueueBookingReplace(replaceEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields) = sink.committed.single().single()
        assertEquals("organizations/o1/bookings/new1", path)
        assertEquals("TIMESTAMP($dayMs)", fields!!["date"])
        assertEquals("android", fields["updatedFrom"])
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun deletingTheNewBookingOfAQueuedReplaceDropsIt() = runTest {
        store.enqueueBookingReplace(replaceEntry())
        assertEquals(BookingEnqueueResult.DroppedLocal, store.enqueueBookingDelete(deleteEntry(id = "d2", documentId = "new1")))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun theNotificationTextIsTheRulebooks() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = stored(slot = "AM")
        store.enqueueBookingDelete(deleteEntry())
        val shown = mutableListOf<Pair<String, String>>()
        OutboxReplayer(
            store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 5_000), engine, backgroundScope,
            results = results,
            notifier = SyncResultNotifier { title, body -> shown += title to body; true },
        ) { now }.replay("u1")
        assertEquals("Some changes were not synced" to "1 change from this phone was not saved. Tap to see what happened.", shown.single())
        assertNotNull(results.records.value.single().attempted)
    }
}

/** The outbox and results files in memory. */
private class MemoryFile : OutboxFile {
    var text: String? = null
    override fun read(): String? = text
    override fun write(text: String) { this.text = text }
    override fun keepAside(text: String) = Unit
}

/** Firestore in memory: transactions over [docs] (every read before any write), and a refusal code when asked. */
private class MemorySink : WriteSink {
    val docs = mutableMapOf<String, JsonObject>()
    val committed = mutableListOf<List<Pair<String, Map<String, Any?>?>>>()
    val updates = mutableListOf<Pair<String, Map<String, Any?>>>()
    val sets = mutableListOf<Pair<String, Map<String, Any?>>>()
    /** Codes the next transactions fail with, in order. */
    val errors = ArrayDeque<String>()
    var updateError: String? = null
    var setError: String? = null
    override val serverTimestamp: Any = SERVER_TIME
    override val deleteField: Any = "DELETE"
    override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"

    override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) {
        updates += path to fields
        onComplete(updateError?.let(::Refused))
    }

    override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) {
        sets += path to fields
        onComplete(setError?.let(::Refused))
    }

    override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
        val staged = mutableListOf<Pair<String, Map<String, Any?>?>>()
        val scope = object : TransactionScope {
            override fun read(path: String): JsonObject? = docs[path]
            override fun set(path: String, fields: Map<String, Any?>) { staged += path to fields }
            override fun update(path: String, fields: Map<String, Any?>) = error("the booking replay never updates in a transaction")
            override fun setMerge(path: String, fields: Map<String, Any?>) = error("the booking replay never merges in a transaction")
            override fun delete(path: String) { staged += path to null }
        }
        try {
            body(scope)
        } catch (e: Exception) {
            onComplete(e)
            return
        }
        errors.removeFirstOrNull()?.let { onComplete(Refused(it)); return }
        staged.forEach { (path, fields) -> if (fields == null) docs.remove(path) else docs[path] = JsonObject(emptyMap()) }
        committed += staged.toList()
        onComplete(null)
    }

    override fun errorCode(error: Throwable): String? = (error as? Refused)?.code

    override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = onComplete(null)

    class Refused(val code: String) : Exception(code)

    companion object {
        const val SERVER_TIME = "SERVER_TIME"
    }
}
