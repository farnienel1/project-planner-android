package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.BookingEnqueueResult
import us.projectplanner.android.data.offline.BookingReplacePayload
import us.projectplanner.android.data.offline.BookingSavePayload
import us.projectplanner.android.data.offline.OpenSessionReads
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.ReplacedBookingPayload
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.CreateGuard
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.BookingRef
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.bookingCreateDocument
import us.projectplanner.android.rulebook.bookingDeleteFingerprint
import us.projectplanner.android.rulebook.bookingReplaceWrites
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.bookingTombstoneWriteFields
import us.projectplanner.android.rulebook.bookingUpdateWriteFields
import us.projectplanner.android.rulebook.managerSiteBookingCreateDocument
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.valueOrNull
import java.util.UUID

/**
 * Edit Booking's writes (wave 3 slice 3B: [BookingEditor] and the queued replay, [OutboxReplayer] / `BookingReplay`)
 * against **web's real security rules** on the Firebase emulator (owner answer Q7: web's `firestore.rules` read in
 * place, never copied): `bookings/{bookingId}` (`bookingWriteAllowed`, `bookingTombstoned`) and
 * `deletedBookings/{bookingId}` (`firestore.rules` ~1345–1365, ~1665–1675 at web `5ff59d8`). Each case shows that the write
 * Android sends, built by the rulebook and sent by the app's own class, is accepted for the person who may make it, and
 * that the same write is refused for a person who may not, even when the phone sends it.
 *
 * Rulebook functions (iOS wrapper in brackets, `CanonicalBusinessEngine.*`): `bookingUpdateWriteFields` (same),
 * `writeMetadataFields(uid, 'android')` (`WriteMetadata.stamped`), `canWriteBooking` / `canDeleteBooking` (same),
 * `bookingTombstonePath` / `bookingTombstoneWriteFields` (same, `FirebaseBackend.deleteBookingWithTombstone`),
 * `bookingDeleteFingerprint` and `offlineDeleteReplayDecision` with `mayDelete` (same, `FirebaseBackend.offlineDeleteAllowed`),
 * `bookingReplaceWrites` and `offlineReplaceReplayDecision` (same, `FirebaseBackend+OfflineReplace.swift`), and
 * `onlineReplaceDecision` for a Replace chosen online (no wrapper yet; `FirebaseBackend.runReplaceTransaction`).
 * The iOS rules suite (`app-tests/rules/firestore.rules.test.mjs`, `ORG_COLLECTIONS` row `bookings`: write "staff",
 * delete "admin") checks roles with a placeholder `{ name }` body against iOS's own rules copy; it has no tombstone,
 * Replace or write-shape case, so these cases go further than their iOS twin.
 *
 * Skipped (not failed) when the emulators are not running, so CI's emulator job (which starts no Firebase emulator)
 * passes without them. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.BookingWriteRulesEmulatorTest`.
 *
 * Runs with `runBlocking`, not `runTest`: the writer's 15-second wait must be real time.
 */
@RunWith(AndroidJUnit4::class)
class BookingWriteRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        /** Manages [job]. */
        private lateinit var manager: WriterRulesRig.Person
        /** A manager of the same organisation who does not manage [job]. */
        private lateinit var otherManager: WriterRulesRig.Person
        /** The operative the bookings are for. */
        private lateinit var operative: WriterRulesRig.Person
        private lateinit var job: String
        private lateinit var parsedJob: JsonObject
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("bookings")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                otherManager = r.person("max", "manager")
                operative = r.person("ollie", "operative")
                job = "J-${r.run}"
                val jobData = rigObj("name" to "Writer rules job", "status" to "active", "managerUserIds" to listOf(manager.uid))
                r.seed("organizations/${r.org}/projects", job, jobData)
                parsedJob = TestEngine.engine.parseJobs(listOf(StoredDocument(job, jobData)), "projects", WriterRulesRig.ZONE)!!.single()
                rig = r
            }
        }

        @AfterClass @JvmStatic
        fun tearDown() = scope.cancel()
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine
    private val zone = WriterRulesRig.ZONE
    private val json = Json { encodeDefaults = true }

    /** Mon 11 Jan 2027, 00:00 UTC (London is on UTC in January). */
    private val daySeconds = 1_799_625_600L

    /** A fresh labour booking of [operative] on [job], 08:00–16:00; its id. */
    private fun booking(): String {
        val r = rig()
        val id = "b-" + UUID.randomUUID().toString().take(8)
        r.seed("organizations/${r.org}/bookings", id, rigObj(
            "operativeId" to operative.uid, "projectId" to job, "date" to mapOf("__seconds" to daySeconds),
            "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "08:00", "workEndTime" to "16:00",
            "status" to "Confirmed", "bookedBy" to manager.uid,
        ))
        return id
    }

    private fun path(id: String) = "organizations/${rig().org}/bookings/$id"
    private fun tombstone(id: String) = "organizations/${rig().org}/deletedBookings/$id"

    /** The booking as the screen's live listener reads it, through [who]'s own Firestore. */
    private suspend fun editable(who: WriterRulesRig.Person, id: String) =
        EditableBooking(BookingCollection.LABOUR, id, rig().stored(who.db, path(id))!!)

    private suspend fun access(who: WriterRulesRig.Person, viewerOf: WriterRulesRig.Person = who) =
        BookingAccess(rig().viewer(viewerOf), parsedJob, emptyList())

    private fun store() = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.IO)

    private fun editor(who: WriterRulesRig.Person, online: Boolean = true, outbox: OutboxStore = store()) =
        BookingEditor(engine, rig().writer(who.db), outbox, MutableStateFlow(online))

    /** The slot group the hours sheet sends (BOOKING_SLOT_WRITE_GROUP): 07:30–15:30. */
    private val newHours = rigObj("timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "15:30", "isBreakRemoved" to false)

    // MARK: - Edit

    /** A manager of the job edits the hours: `bookingUpdateWriteFields` + `writeMetadataFields(uid, 'android')`. */
    @Test fun theJobsManagerEditsTheHours() = runBlocking<Unit> {
        val r = rig()
        val id = booking()
        val result = editor(manager).saveEdit(r.session(manager), access(manager), editable(manager, id), newHours)
        assertEquals(BookingEditResult.Confirmed, result)
        val stored = manager.db.document(path(id)).get().await()
        assertEquals("07:30", stored.getString("workStartTime"))
        assertEquals("15:30", stored.getString("workEndTime"))
        assertEquals(manager.uid, stored.getString("updatedBy"))
        assertEquals("android", stored.getString("updatedFrom"))
        assertTrue(stored.get("updatedAt") is Timestamp)
    }

    @Test fun anAdminEditsTheHours() = runBlocking<Unit> {
        val r = rig()
        val id = booking()
        assertEquals(BookingEditResult.Confirmed, editor(admin).saveEdit(r.session(admin), access(admin), editable(admin, id), newHours))
        assertEquals(admin.uid, admin.db.document(path(id)).get().await().getString("updatedBy"))
    }

    /**
     * A manager who does not manage the job: the app refuses first (`canWriteBooking` false: NotAllowed, nothing sent).
     * A phone that judged wrongly (a viewer that says admin) sends the very same write, and the rules refuse it.
     */
    @Test fun aManagerNotOnTheJobIsRefused() = runBlocking<Unit> {
        val r = rig()
        val id = booking()
        val session = r.session(otherManager)
        assertEquals(BookingEditResult.NotAllowed, editor(otherManager).saveEdit(session, access(otherManager), editable(otherManager, id), newHours))
        val sent = editor(otherManager).saveEdit(session, access(otherManager, viewerOf = admin), editable(otherManager, id), newHours)
        assertEquals("permission-denied", (sent as BookingEditResult.Failed).code)
        assertEquals("08:00", admin.db.document(path(id)).get().await().getString("workStartTime"))
    }

    /** The booked operative may not change their own booking's hours (the rules ask for an admin or the job's manager). */
    @Test fun theOperativeCannotEditTheirBooking() = runBlocking<Unit> {
        val r = rig()
        val id = booking()
        assertEquals(BookingEditResult.NotAllowed, editor(operative).saveEdit(r.session(operative), access(operative), editable(operative, id), newHours))
        val write = RulebookWrite.fromAnswer(engine.bookingUpdateWriteFields(editable(operative, id).stored, newHours))!!
        val sent = r.writer(operative.db).update(path(id), write, operative.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true)
        assertEquals("permission-denied", (sent as WriteResult.Failed).code)
        assertEquals("08:00", admin.db.document(path(id)).get().await().getString("workStartTime"))
    }

    // MARK: - Delete with tombstone

    /** The delete and its tombstone in one commit; the tombstone has only its own fields and the server `deletedAt`. */
    @Test fun theJobsManagerDeletesAndLeavesTheTombstone() = runBlocking<Unit> {
        val r = rig()
        val id = booking()
        assertEquals(BookingEditResult.Confirmed, editor(manager).delete(r.session(manager), access(manager), editable(manager, id)))
        assertFalse(admin.db.document(path(id)).get().await().exists())
        val stone = admin.db.document(tombstone(id)).get().await()
        assertEquals(id, stone.getString("bookingId"))
        assertEquals("bookings", stone.getString("collection"))
        assertEquals(manager.uid, stone.getString("deletedBy"))
        assertEquals("android", stone.getString("deletedFrom"))
        assertTrue(stone.get("deletedAt") is Timestamp)
        assertNull("a tombstone carries no write metadata (RULEBOOK §2)", stone.get("updatedBy"))
        // A tombstoned booking id is closed: creating it again is refused, even for the job's manager, whose create of
        // a fresh id is accepted (theJobsManagersReplaceIsAccepted). A hand-built plain create, the guard lifted for this commit only.
        val (fields, tokens) = createFields(manager, id)
        val again = r.writer(manager.db, guard = CreateGuard { true }).transaction(manager.uid, SyncWriteTrigger.USER_ACTION) {
            read(path(id))
            create(path(id), fields, withMetadata = true, tokens = tokens)
            Unit
        }
        assertEquals("$again", "permission-denied", (again as TransactionResult.Failed).code)
        assertFalse(admin.db.document(path(id)).get().await().exists())
    }

    @Test fun anAdminDeletesAndLeavesTheTombstone() = runBlocking<Unit> {
        val r = rig()
        val id = booking()
        assertEquals(BookingEditResult.Confirmed, editor(admin).delete(r.session(admin), access(admin), editable(admin, id)))
        assertFalse(admin.db.document(path(id)).get().await().exists())
        assertEquals(admin.uid, admin.db.document(tombstone(id)).get().await().getString("deletedBy"))
    }

    /** The operative and a manager not on the job: the app refuses first; the same commit sent anyway is refused whole. */
    @Test fun theDeleteIsRefusedForTheOperativeAndAManagerNotOnTheJob() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(operative, otherManager)) {
            val id = booking()
            assertEquals(BookingEditResult.NotAllowed, editor(who).delete(r.session(who), access(who), editable(who, id)))
            val sent = editor(who).delete(r.session(who), access(who, viewerOf = admin), editable(who, id))
            assertEquals("${who.key}: $sent", "permission-denied", (sent as BookingEditResult.Failed).code)
            assertTrue(admin.db.document(path(id)).get().await().exists())
            assertFalse(admin.db.document(tombstone(id)).get().await().exists())
        }
    }

    /** Why the tombstone is written without the write metadata: the rules allow only its own keys. */
    @Test fun aTombstoneWithWriteMetadataIsRefused() = runBlocking<Unit> {
        val r = rig()
        val id = booking()
        val fields = engine.bookingTombstoneWriteFields(id, BookingCollection.LABOUR, manager.uid)!!.value!!
        val at = engine.bookingTombstonePath(r.org, id)!!.value!!
        val result = r.writer(manager.db).transaction(manager.uid, SyncWriteTrigger.USER_ACTION) {
            delete(path(id))
            create(at, fields, withMetadata = true, serverTimeFields = listOf("deletedAt"))
        }
        assertEquals("permission-denied", (result as TransactionResult.Failed).code)
        assertTrue(admin.db.document(path(id)).get().await().exists())
    }

    // MARK: - Queued delete replay (offlineDeleteReplayDecision with mayDelete)

    /** The session open on the phone, as `SessionListsReplayReads` gives it to the replay. */
    private class Reads(override val session: Session, private val access: ReplayBookingAccess) : OpenSessionReads {
        override suspend fun bookingAccess(): ReplayBookingAccess = access
        override suspend fun linkedRowInputs(): LinkedRowInputs? = null
    }

    private fun replayer(who: WriterRulesRig.Person, outbox: OutboxStore, context: ReplaySessionContext?) =
        OutboxReplayer(outbox, rig().writer(who.db), engine, scope, context = context)

    /**
     * Offline, the manager deletes: [BookingEditor] queues it with `bookingDeleteFingerprint`. Back online, the replay
     * reads the booking and its tombstone in one transaction, asks `offlineDeleteReplayDecision` with `mayDelete` =
     * `canDeleteBooking` for the open session (true), and the rules accept the delete and its tombstone.
     */
    @Test fun aQueuedDeleteIsReplayedWithItsTombstone() = runBlocking<Unit> {
        val r = rig()
        val id = booking()
        val outbox = store()
        val session = r.session(manager)
        assertEquals(BookingEditResult.Queued, editor(manager, online = false, outbox = outbox).delete(session, access(manager), editable(manager, id)))
        assertTrue("nothing is sent while offline", admin.db.document(path(id)).get().await().exists())
        val context = ReplaySessionContext().apply { opened(Reads(session, ReplayBookingAccess(r.viewer(manager), listOf(parsedJob), emptyList()))) }
        val report = replayer(manager, outbox, context).replay(manager.uid)
        assertEquals("$report", 1, report.synced)
        assertFalse(admin.db.document(path(id)).get().await().exists())
        val stone = admin.db.document(tombstone(id)).get().await()
        assertEquals(manager.uid, stone.getString("deletedBy"))
        assertEquals("android", stone.getString("deletedFrom"))
        assertTrue(outbox.entries.value.isEmpty())
    }

    /**
     * A delete queued by a phone that judged wrongly (its viewer said admin) for a manager not on the job. At replay:
     * with the session open, `mayDelete` is false and the rulebook refuses it (nothing sent); with no session to judge
     * by (`mayDelete` null, the security rules decide, as iOS), the rules refuse the same commit. Either way the booking
     * stays and has no tombstone.
     */
    @Test fun aQueuedDeleteOfSomeoneWhoMayNotIsRefused() = runBlocking<Unit> {
        val r = rig()
        val session = r.session(otherManager)
        for (judged in listOf(true, false)) {
            val id = booking()
            val outbox = store()
            val queued = editor(otherManager, online = false, outbox = outbox).delete(session, access(otherManager, viewerOf = admin), editable(otherManager, id))
            assertEquals(BookingEditResult.Queued, queued)
            val context = if (judged) {
                ReplaySessionContext().apply { opened(Reads(session, ReplayBookingAccess(r.viewer(otherManager), listOf(parsedJob), emptyList()))) }
            } else {
                null
            }
            val report = replayer(otherManager, outbox, context).replay(otherManager.uid)
            assertEquals("judged=$judged: $report", 0, report.synced)
            assertEquals("judged=$judged: $report", 1, report.refused)
            assertTrue(admin.db.document(path(id)).get().await().exists())
            assertFalse(admin.db.document(tombstone(id)).get().await().exists())
        }
    }

    // MARK: - Replace (bookingReplaceWrites)

    /** A Replace's new booking as the rulebook's create builder gives it (`bookingWriteFields`; no Kotlin wrapper yet). */
    private suspend fun newBookingFields(newId: String, bookedBy: String): JsonObject {
        val input = rigObj(
            "id" to newId, "operativeId" to operative.uid, "projectId" to job, "bookedBy" to bookedBy,
            "status" to "Confirmed", "timeSlot" to "FULL DAY", "dateMs" to daySeconds * 1000,
        )
        val answer = engine.call("bookingWriteFields", JsonArray(listOf(input))).valueOrNull() as JsonObject
        return answer["fields"] as JsonObject
    }

    /**
     * A new labour booking of [operative] on [job] on the test day, as the rulebook's `bookingCreateDocument` builds it
     * (rulebook 1.123.0; iOS twin not yet, iOS hand-off v1.123.0). Its id has the new-document form.
     */
    private suspend fun createDocumentFor(who: WriterRulesRig.Person, newId: String) = (engine.bookingCreateDocument(rigObj(
        "id" to newId, "operativeId" to operative.uid, "projectId" to job, "bookedBy" to who.uid,
        "status" to "Confirmed", "timeSlot" to "FULL DAY", "dateMs" to daySeconds * 1000,
        "createdAtMs" to System.currentTimeMillis(),
    )) as CreateDocumentAnswer.Ok).document

    /**
     * Known issue #49, closed for creates (rulebook 1.123.0): the app's own writer creates a booking from
     * `bookingCreateDocument` through `createDocument`; the rules accept it, `date` and `createdAt` are stored as
     * Timestamps, and a `date >=` query (what every schedule listener runs) finds it.
     */
    @Test fun aCreatedBookingStoresATimestampDateAndIsFoundByADateQuery() = runBlocking<Unit> {
        val r = rig()
        val newId = UUID.randomUUID().toString().uppercase()
        val doc = createDocumentFor(manager, newId)
        assertEquals(WriteResult.Saved, r.writer(manager.db).createDocument(path(newId), doc, manager.uid, SyncWriteTrigger.USER_ACTION))
        val stored = admin.db.document(path(newId)).get().await()
        assertEquals(Timestamp(daySeconds, 0), stored.get("date"))
        assertTrue(stored.get("createdAt") is Timestamp)
        assertTrue(stored.get("updatedAt") is Timestamp)
        assertEquals("android", stored.getString("updatedFrom"))
        assertEquals(manager.uid, stored.getString("updatedBy"))
        val found = admin.db.collection("organizations/${r.org}/bookings")
            .whereGreaterThanOrEqualTo("date", Timestamp(daySeconds, 0))
            .get().await()
        assertTrue(found.documents.any { it.id == newId })
    }

    /** A queued create of [newId], as [us.projectplanner.android.data.BookingSaver] queues it. */
    private suspend fun queuedCreate(newId: String) = OutboxEntry(
        UUID.randomUUID().toString(), "booking.create", OutboxOperation.BOOKING_SAVE, rig().org, manager.uid, newId,
        json.encodeToJsonElement(checkNotNull(BookingSavePayload.create(rig().org, BookingCollection.LABOUR, createDocumentFor(manager, newId), zone))) as JsonObject,
        System.currentTimeMillis(),
    )

    /**
     * A queued create whose reply was lost: the server stored it, an admin changed it, and the app sends its queue again.
     * The real rules let this manager read the booking and its missing tombstone, `offlineReplaceReplayDecision` answers
     * `alreadyApplied`, and the admin's change stays.
     */
    @Test fun aQueuedCreateSentTwiceNeverWritesOverAChangeMadeSince() = runBlocking<Unit> {
        val newId = UUID.randomUUID().toString().uppercase()
        val entry = queuedCreate(newId)
        val outbox = store()
        assertEquals(BookingEnqueueResult.Queued, outbox.enqueueBookingSave(entry))
        assertEquals(1, replayer(manager, outbox, null).replay(manager.uid).synced)
        admin.db.document(path(newId)).update("notes", "Changed by the office").await()
        // The same item again, as it stands in the file of an app closed before the reply came.
        assertEquals(BookingEnqueueResult.Queued, outbox.enqueueBookingSave(entry))
        val report = replayer(manager, outbox, null).replay(manager.uid)
        assertEquals("$report", 1, report.synced)
        assertTrue(outbox.entries.value.isEmpty())
        assertEquals("Changed by the office", admin.db.document(path(newId)).get().await().getString("notes"))
    }

    /** The same, but the booking was deleted meanwhile: it is not brought back and nobody is told it was refused. */
    @Test fun aQueuedCreateSentAgainAfterItsBookingWasDeletedDoesNotBringItBack() = runBlocking<Unit> {
        val newId = UUID.randomUUID().toString().uppercase()
        val entry = queuedCreate(newId)
        val outbox = store()
        outbox.enqueueBookingSave(entry)
        assertEquals(1, replayer(manager, outbox, null).replay(manager.uid).synced)
        assertEquals(BookingEditResult.Confirmed, editor(admin).delete(rig().session(admin), access(admin), editable(admin, newId)))
        outbox.enqueueBookingSave(entry)
        val report = replayer(manager, outbox, null).replay(manager.uid)
        assertEquals("$report", 1, report.synced)
        assertEquals("$report", 0, report.refused)
        assertFalse(admin.db.document(path(newId)).get().await().exists())
    }

    /** The operative may not create a booking: the same rulebook document is refused by the rules. */
    @Test fun theOperativeCannotCreateABooking() = runBlocking<Unit> {
        val r = rig()
        val newId = UUID.randomUUID().toString().uppercase()
        val sent = r.writer(operative.db).createDocument(path(newId), createDocumentFor(operative, newId), operative.uid, SyncWriteTrigger.USER_ACTION)
        assertEquals("permission-denied", (sent as WriteResult.Failed).code)
        assertFalse(admin.db.document(path(newId)).get().await().exists())
    }

    /**
     * Book people's booking of a manager or admin on a job: `managerSiteBookingCreateDocument` in `managerSiteBookings`,
     * made for somebody else. The rules accept it from an admin and the job's manager, as they do a labour booking there,
     * and refuse it from the operative and a manager not on the job.
     */
    @Test fun aManagersJobBookingIsAcceptedFromWhoeverMayBookOnTheJob() = runBlocking<Unit> {
        val r = rig()
        for ((who, accepted) in listOf(admin to true, manager to true, operative to false, otherManager to false)) {
            val newId = UUID.randomUUID().toString().uppercase()
            val document = (engine.managerSiteBookingCreateDocument(rigObj(
                "id" to newId, "organizationId" to r.org, "userId" to otherManager.uid, "locationType" to "project", "locationId" to job,
                "jobCollection" to "projects", "timeSlot" to "FULL DAY", "dateMs" to daySeconds * 1000,
                "createdAtMs" to System.currentTimeMillis(),
            )) as CreateDocumentAnswer.Ok).document
            val at = "organizations/${r.org}/managerSiteBookings/$newId"
            val sent = r.writer(who.db).createDocument(at, document, who.uid, SyncWriteTrigger.USER_ACTION)
            val stored = admin.db.document(at).get().await()
            if (accepted) {
                assertEquals(who.key, WriteResult.Saved, sent)
                assertEquals(otherManager.uid, stored.getString("userId"))
                assertEquals("project", stored.getString("locationType"))
                assertEquals(job, stored.getString("locationId"))
                assertEquals("android", stored.getString("updatedFrom"))
            } else {
                assertEquals("${who.key}: $sent", "permission-denied", (sent as WriteResult.Failed).code)
                assertFalse(stored.exists())
            }
        }
    }

    /**
     * An online Replace whose booking is already gone writes nothing, but still reads that booking, its tombstone, the
     * new booking and the new booking's tombstone (`BookingSaver.replaceOnline`): the job's manager may read all four.
     */
    @Test fun theJobsManagerMayReadWhatARefusedReplaceReads() = runBlocking<Unit> {
        val r = rig()
        val old = booking()
        assertEquals(BookingEditResult.Confirmed, editor(admin).delete(r.session(admin), access(admin), editable(admin, old)))
        val newId = UUID.randomUUID().toString().uppercase()
        val read = r.writer(manager.db).transaction(manager.uid, SyncWriteTrigger.USER_ACTION) {
            listOf(path(old), tombstone(old), path(newId), tombstone(newId)).map { read(it) != null }
        }
        assertEquals(TransactionResult.Committed(listOf(false, true, false, false)), read)
    }

    /** [old] as Book people shows it on the orange row, before anything else happens to it. */
    private suspend fun shown(old: String): BookingSaveExisting =
        bookingSaver("").existing(BookingCollection.LABOUR, old, rig().stored(manager.db, path(old))!!, mayDelete = true, zone)!!.value!!

    private fun bookingSaver(newId: String) =
        BookingSaver(engine, rig().writer(manager.db), store(), BookingCreatedNotices { NoticeReport() }, MutableStateFlow(true), scope, newId = { newId })

    /** The job's manager books [operative] 07:30–15:30 as [newId] in place of [shown], online: the app's own save. */
    private suspend fun replaceOnline(shown: BookingSaveExisting, newId: String): BookingRequestResult {
        val session = rig().session(manager)
        val request = BookingSaveRequest(
            requestId = "r1", collection = BookingCollection.LABOUR, personId = operative.uid, dayKey = "2027-01-11",
            timeSlot = "CUSTOM_HOURS", workStartTime = "07:30", workEndTime = "15:30", locationId = job, jobCollection = "projects",
        )
        val report = bookingSaver(newId).save(session, BookingSaveInput(
            listOf(request), listOf(shown), mapOf("r1" to BookingConflictDecision.REPLACE), booker = session.user,
        ))
        return checkNotNull(report.results["r1"]) { "${report.outcome}" }
    }

    /** Somebody else removed the booking after it was shown: nothing is saved, in the rulebook's words. */
    @Test fun aReplaceOfABookingAlreadyGoneWritesNothing() = runBlocking<Unit> {
        val r = rig()
        val old = booking()
        val shown = shown(old)
        assertEquals(BookingEditResult.Confirmed, editor(admin).delete(r.session(admin), access(admin), editable(admin, old)))
        val newId = UUID.randomUUID().toString().uppercase()
        assertEquals(BookingRequestResult.NotSaved(engine.textConstant("BOOKING_REPLACE_ALREADY_GONE_MESSAGE")!!), replaceOnline(shown, newId))
        assertFalse(admin.db.document(path(newId)).get().await().exists())
        assertEquals(admin.uid, admin.db.document(tombstone(old)).get().await().getString("deletedBy"))
    }

    /**
     * The Replace goes through in one commit. The same save again, as Firestore runs it when the first answer was lost,
     * reads as saved and writes nothing.
     */
    @Test fun aReplaceChosenOnlineIsSavedOnce() = runBlocking<Unit> {
        rig()
        val old = booking()
        val shown = shown(old)
        val newId = UUID.randomUUID().toString().uppercase()
        assertEquals(BookingRequestResult.Saved, replaceOnline(shown, newId))
        val created = admin.db.document(path(newId)).get().await()
        assertEquals("07:30", created.getString("workStartTime"))
        assertEquals(manager.uid, created.getString("updatedBy"))
        assertFalse(admin.db.document(path(old)).get().await().exists())
        val stone = admin.db.document(tombstone(old)).get().await()
        assertEquals(manager.uid, stone.getString("deletedBy"))

        assertEquals(BookingRequestResult.Saved, replaceOnline(shown, newId))
        assertEquals(created.getTimestamp("updatedAt"), admin.db.document(path(newId)).get().await().getTimestamp("updatedAt"))
        assertEquals(stone.getTimestamp("deletedAt"), admin.db.document(tombstone(old)).get().await().getTimestamp("deletedAt"))
    }

    /**
     * The app as shipped: a queued Replace (the new booking from `bookingCreateDocument` and the delete of the one it
     * replaces) is replayed by [OutboxReplayer] with the app's own guard ([CreateGuard.App]): the rules accept the one
     * transaction, the new booking's `date` is a Timestamp, and the old one is gone with its tombstone.
     */
    @Test fun aQueuedReplaceIsReplayedWithATimestampDate() = runBlocking<Unit> {
        val r = rig()
        val old = booking()
        val newId = UUID.randomUUID().toString().uppercase()
        val outbox = store()
        val fingerprint = engine.bookingDeleteFingerprint(JsonObject(editable(manager, old).stored + ("collection" to JsonPrimitive("bookings"))), zone)!!
        val payload = BookingReplacePayload(
            checkNotNull(BookingSavePayload.create(r.org, BookingCollection.LABOUR, createDocumentFor(manager, newId), zone)),
            listOf(ReplacedBookingPayload(BookingCollection.LABOUR, old, fingerprint)),
        )
        val entry = OutboxEntry(
            UUID.randomUUID().toString(), "booking.replace", OutboxOperation.BOOKING_REPLACE, r.org, manager.uid, newId,
            json.encodeToJsonElement(payload) as JsonObject, System.currentTimeMillis(),
        )
        assertEquals(BookingEnqueueResult.Queued, outbox.enqueueBookingReplace(entry))
        val report = replayer(manager, outbox, null).replay(manager.uid)
        assertEquals("$report", 1, report.synced)
        assertTrue(outbox.entries.value.isEmpty())
        val created = admin.db.document(path(newId)).get().await()
        assertEquals(Timestamp(daySeconds, 0), created.get("date"))
        assertEquals("android", created.getString("updatedFrom"))
        assertFalse(admin.db.document(path(old)).get().await().exists())
        assertEquals(manager.uid, admin.db.document(tombstone(old)).get().await().getString("deletedBy"))
    }

    /**
     * The new booking's create fields from `bookingWriteFields`, with its `date` and `createdAt` (millisecond numbers)
     * written as Timestamps by hand, for the rules cases below that send a hand-built commit. The app itself writes
     * `bookingCreateDocument` through `createDocument` (see [aQueuedReplaceIsReplayedWithATimestampDate]).
     */
    private suspend fun createFields(who: WriterRulesRig.Person, newId: String): Pair<JsonObject, Map<String, Any>> {
        val dateToken = "__replaceTestDate__"
        val createdToken = "__replaceTestCreatedAt__"
        val fields = JsonObject(newBookingFields(newId, who.uid) - "updatedAt" + mapOf(
            "date" to JsonPrimitive(dateToken), "createdAt" to JsonPrimitive(createdToken),
        ))
        return fields to mapOf(dateToken to Timestamp(daySeconds, 0), createdToken to Timestamp.now())
    }

    /**
     * The commit a Replace sends once P51 lets the create through: the new booking (plain create, with the write
     * metadata) and, from `bookingReplaceWrites`' plan, the replaced booking's delete and its tombstone (no metadata,
     * server `deletedAt`), as one transaction.
     *
     * This is a hand-built copy of `BookingReplay.replace`, not the app's code path (that one is
     * [aQueuedReplaceIsReplayedWithATimestampDate]), kept so the same commit can be sent by people the rules refuse.
     * It differs from `BookingReplay.replace` in these ways:
     * - it uses the plain create with the guard lifted, not `createDocument`;
     * - it does not read the new booking's tombstone (`newTombstoneAt`);
     * - it does not ask `offlineReplaceReplayDecision`, so it always applies the whole plan;
     * - the builder's `updatedAt` is dropped (the writer's metadata adds the server one) and `date` / `createdAt` are
     *   Timestamps from [createFields], where the app passes the payload's `serverTimeFields`.
     */
    private suspend fun sendReplace(who: WriterRulesRig.Person, old: String, newId: String): TransactionResult<Unit> {
        val r = rig()
        val plan = engine.bookingReplaceWrites(r.org, BookingRef(BookingCollection.LABOUR, newId), listOf(BookingRef(BookingCollection.LABOUR, old)), who.uid)!!.value!!
        val (fields, tokens) = createFields(who, newId)
        return r.writer(who.db, guard = CreateGuard { true }).transaction(who.uid, SyncWriteTrigger.OFFLINE_REPLAY) {
            read(plan.bookingPath)
            plan.deletes.forEach { read(it.path); read(it.tombstonePath) }
            create(plan.bookingPath, fields, withMetadata = true, tokens = tokens)
            plan.deletes.forEach { d ->
                delete(d.path)
                create(d.tombstonePath, d.tombstone, withMetadata = false, serverTimeFields = listOf("deletedAt"))
            }
        }
    }

    @Test fun theJobsManagersReplaceIsAccepted() = runBlocking<Unit> {
        val old = booking()
        val newId = "n-" + UUID.randomUUID().toString().take(8)
        assertEquals(TransactionResult.Committed(Unit), sendReplace(manager, old, newId))
        val created = admin.db.document(path(newId)).get().await()
        assertEquals("android", created.getString("updatedFrom"))
        assertEquals(manager.uid, created.getString("updatedBy"))
        assertFalse(admin.db.document(path(old)).get().await().exists())
        assertEquals(manager.uid, admin.db.document(tombstone(old)).get().await().getString("deletedBy"))
    }

    /** The same Replace from the operative or a manager not on the job: refused whole (nothing created or deleted). */
    @Test fun theSameReplaceIsRefusedForTheOperativeAndAManagerNotOnTheJob() = runBlocking<Unit> {
        rig()
        for (who in listOf(operative, otherManager)) {
            val old = booking()
            val newId = "n-" + UUID.randomUUID().toString().take(8)
            val result = sendReplace(who, old, newId)
            assertEquals("${who.key}: $result", "permission-denied", (result as TransactionResult.Failed).code)
            assertTrue(admin.db.document(path(old)).get().await().exists())
            assertFalse(admin.db.document(path(newId)).get().await().exists())
        }
    }
}

/** The outbox file in memory (the phone's queue, without the disk). */
internal class MemoryOutboxFile : OutboxFile {
    private var text: String? = null
    override fun read(): String? = text
    override fun write(text: String) { this.text = text }
    override fun keepAside(text: String) = Unit
}
