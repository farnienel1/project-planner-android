package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CancelledBooking
import us.projectplanner.android.data.ChangedBooking
import us.projectplanner.android.data.LinkedRowInputs
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.cannedEditRules
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.rulebook.SyncWriteTrigger

/**
 * Known issue #50: a queued delete's replay passes `mayDelete` = `canDeleteBooking` for the signed-in person on the live
 * booking and its job, as iOS `FirebaseBackend.offlineDeleteAllowed` does, and leaves it out (the security rules
 * decide) when this phone cannot judge. Canned rulebook answers (BookingFakes.kt, BookingEditorTest.kt's
 * `cannedEditRules`); the real `canDeleteBooking` is tested on the emulator (core/rulebook BookingEditRulesTest).
 */
class BookingReplayMayDeleteTest {
    /** Every `offlineDeleteReplayDecision` input, to see what `mayDelete` was passed. */
    private val decisions = mutableListOf<JsonObject>()
    private val engine = CannedEngine(
        cannedEditRules + mapOf(
            "normalizeDocumentId" to { a: JsonArray -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) },
            // As the packed reader, the collection of the booking's job is kept (`jobCollection`).
            "parseBookingDocument" to { a: JsonArray ->
                val read = cannedEditRules.getValue("parseBookingDocument")(a).jsonObject
                val named = a[1].jsonObject["jobCollection"]
                val booking = read["booking"] as? JsonObject
                if (named == null || booking == null) read else JsonObject(read + ("booking" to JsonObject(booking + ("jobCollection" to named))))
            },
            // As the packed reader, the collection is filled in from `locationType` when it is not stored.
            "parseManagerSiteBookingDocument" to { a: JsonArray ->
                val read = cannedEditRules.getValue("parseManagerSiteBookingDocument")(a).jsonObject
                val place = mapOf("project" to "projects", "small_work" to "smallWorks")[a[1].jsonObject["locationType"]?.jsonPrimitive?.content]
                val booking = read["booking"] as? JsonObject
                if (place == null || booking == null) read else JsonObject(read + ("booking" to JsonObject(booking + ("jobCollection" to (a[1].jsonObject["jobCollection"] ?: JsonPrimitive(place))))))
            },
            "offlineDeleteReplayDecision" to { a: JsonArray ->
                decisions += a[0].jsonObject
                cannedEditRules.getValue("offlineDeleteReplayDecision")(a)
            },
        ),
    )
    private val sink = FakeSink()
    private val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val context = ReplaySessionContext()

    /** Each "Booking cancelled" a replay asked for (RULEBOOK §13 1.138.0). */
    private val cancelled = mutableListOf<CancelledBooking>()

    /** Each booking change a replay told the overtime reopen notice of (RULEBOOK §25). */
    private val reopened = mutableListOf<ChangedBooking>()

    private fun TestScope.replayer() = OutboxReplayer(
        store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope,
        context = context,
        cancelled = { cancelled += it },
        reopened = { reopened += it },
    ) { 42L }

    private fun session(org: String = "o1", uid: String = "u1") = Session(
        uid = uid, email = "u1@example.test", organizationId = org, organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private class Reads(override val session: Session, private val access: ReplayBookingAccess?) : OpenSessionReads {
        var asked = 0
        override suspend fun bookingAccess(): ReplayBookingAccess? { asked++; return access }
        override suspend fun linkedRowInputs(): LinkedRowInputs? = null
    }

    private fun viewer(admin: Boolean = false, manager: Boolean = true, uid: String = "u1") = JsonObject(mapOf(
        "uid" to JsonPrimitive(uid),
        "role" to JsonObject(mapOf(
            "isAdmin" to JsonPrimitive(admin),
            "isManager" to JsonPrimitive(manager),
            "isOperativeMode" to JsonPrimitive(false),
        )),
    ))

    private fun job(id: String, managers: List<String>) = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "managerIds" to JsonArray(managers.map(::JsonPrimitive)),
    ))

    /** A stored labour booking on job [projectId]; `fp` stands for its fingerprint (BookingFakes.kt). */
    private fun labour(projectId: String = "J-1", fp: String = "fp1") = JsonObject(mapOf(
        "fp" to JsonPrimitive(fp),
        "date" to JsonObject(mapOf("seconds" to JsonPrimitive(1_764_000_000L), "nanoseconds" to JsonPrimitive(0))),
        "projectId" to JsonPrimitive(projectId),
        "timeSlot" to JsonPrimitive("FULL DAY"),
    ))

    private fun mayDeletePassed(): JsonElement? = decisions.last()["mayDelete"]

    @Test fun aManagerOfTheJobMayDeleteAndTheDeleteGoesAhead() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job("J-1", listOf("u1"))), emptyList())))
        sink.docs["organizations/o1/bookings/b1"] = labour()
        store.enqueueBookingDelete(deleteEntry(id = "d-told"))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(JsonPrimitive(true), mayDeletePassed())
        assertFalse("organizations/o1/bookings/b1" in sink.docs)
        // Applied by this phone: the booker and the job's managers are told, with the copy the replay read.
        assertEquals(
            listOf(CancelledBooking("o1", "u1", "bookings", "b1", labour(), "Europe/London", SyncWriteTrigger.OFFLINE_REPLAY)),
            cancelled,
        )
        assertEquals(
            listOf(ChangedBooking("o1", "u1", "bookings", "b1", labour(), null, "Europe/London", "d-told", SyncWriteTrigger.OFFLINE_REPLAY)),
            reopened,
        )
    }

    @Test fun someoneWhoMayNoLongerDeleteIsRefusedBeforeTheServerIsAsked() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job("J-1", listOf("someone-else"))), emptyList())))
        sink.docs["organizations/o1/bookings/b1"] = labour()
        store.enqueueBookingDelete(deleteEntry())
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(JsonPrimitive(false), mayDeletePassed())
        // Refused: nobody is told.
        assertTrue(cancelled.isEmpty())
        assertTrue(reopened.isEmpty())
        // The rulebook's refusal: nothing deleted, the person told in its words.
        assertTrue("organizations/o1/bookings/b1" in sink.docs)
        assertEquals(
            "Not deleted — you can no longer delete this booking, so it is back on the schedule",
            r.refused.value.single().message,
        )
    }

    /** A small work whose id a project has too: a delete of its booking is judged by its own managers, as the security rules do. */
    @Test fun aBookingOnASmallWorkIsJudgedByTheSmallWorksManagers() = runTest {
        suspend fun asked(collection: String?, smallWorkOf: String, projectOf: String): JsonElement? {
            context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job("J-1", listOf(projectOf))), emptyList(), twinSmallWorks = listOf(job("j-1", listOf(smallWorkOf))))))
            val stored = collection?.let { JsonObject(labour() + ("jobCollection" to JsonPrimitive(it))) } ?: labour()
            sink.docs["organizations/o1/bookings/b1"] = stored
            store.enqueueBookingDelete(deleteEntry(id = "d-$collection-$smallWorkOf"))
            replayer().replay("u1")
            return mayDeletePassed()
        }
        assertEquals(JsonPrimitive(true), asked("smallWorks", smallWorkOf = "u1", projectOf = "someone-else"))
        assertEquals(JsonPrimitive(false), asked("smallWorks", smallWorkOf = "someone-else", projectOf = "u1"))
        assertEquals(JsonPrimitive(true), asked("projects", smallWorkOf = "someone-else", projectOf = "u1"))
    }

    /**
     * An old labour booking that does not say which of the two it is on: the security rules take the managers of either
     * (`callerManagesJobAt`), so this phone refuses neither the small work's manager nor the project's.
     */
    @Test fun anOldLabourBookingOnAJobStoredTwiceIsLeftToTheSecurityRules() = runTest {
        for (project in listOf("u1", "someone-else")) {
            val small = if (project == "u1") "someone-else" else "u1"
            context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job("J-1", listOf(project))), emptyList(), twinSmallWorks = listOf(job("j-1", listOf(small))))))
            // A booking of its own each time: a deleted one leaves its marker behind.
            sink.docs["organizations/o1/bookings/b-$project"] = labour()
            store.enqueueBookingDelete(deleteEntry(documentId = "b-$project", id = "d-$project"))
            assertEquals("the project is $project's", ReplayReport(1, 0, 0), replayer().replay("u1"))
            assertNull(mayDeletePassed())
            assertFalse("organizations/o1/bookings/b-$project" in sink.docs)
        }
        // A job stored once is judged as before.
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job("J-1", listOf("someone-else"))), emptyList(), twinSmallWorks = listOf(job("J-2", listOf("u1"))))))
        sink.docs["organizations/o1/bookings/b1"] = labour()
        store.enqueueBookingDelete(deleteEntry(id = "d-once"))
        assertEquals(ReplayReport(0, 0, 1), replayer().replay("u1"))
        assertEquals(JsonPrimitive(false), mayDeletePassed())
    }

    /**
     * A manager's booking with `locationType: small_work` and no stored `jobCollection`: its reader fills the collection in,
     * the security rules do not, so the project's manager is not refused here either.
     */
    @Test fun aManagersSmallWorkBookingWithNoStoredCollectionIsLeftToTheSecurityRules() = runTest {
        fun stored(collection: String?) = JsonObject(
            labour() - "projectId" + listOfNotNull("userId" to "someone", "locationType" to "small_work", "locationId" to "J-1", collection?.let { "jobCollection" to it }).associate { (k, v) -> k to JsonPrimitive(v) },
        )
        suspend fun asked(collection: String?): JsonElement? {
            context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job("J-1", listOf("u1"))), emptyList(), twinSmallWorks = listOf(job("J-1", listOf("someone-else"))))))
            sink.docs["organizations/o1/managerSiteBookings/m1"] = stored(collection)
            store.enqueueBookingDelete(deleteEntry(documentId = "m1", collection = "managerSiteBookings", id = "d-$collection"))
            replayer().replay("u1")
            return mayDeletePassed()
        }
        assertNull(asked(null))
        assertFalse("the delete goes ahead", "organizations/o1/managerSiteBookings/m1" in sink.docs)
        assertEquals("one that says so is the small work's", JsonPrimitive(false), asked("smallWorks"))
    }

    @Test fun jobIdsCompareAsTheRulebookNormalisesThem() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job(" j-1 ", listOf("u1"))), emptyList())))
        sink.docs["organizations/o1/bookings/b1"] = labour(projectId = "J-1")
        store.enqueueBookingDelete(deleteEntry())
        replayer().replay("u1")
        assertEquals(JsonPrimitive(true), mayDeletePassed())
    }

    @Test fun aJobThatIsNotLoadedLeavesItToTheSecurityRules() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(admin = true), emptyList(), emptyList())))
        sink.docs["organizations/o1/bookings/b1"] = labour()
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        // iOS: `jobFieldsById[jobKey] == nil` → nil, never a guess from a missing job.
        assertNull(mayDeletePassed())
    }

    @Test fun noOpenSessionOrAnotherOrganisationOrAccountJudgesNothing() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = labour()
        store.enqueueBookingDelete(deleteEntry(id = "d-none"))
        replayer().replay("u1")
        assertNull(mayDeletePassed())

        val other = Reads(session(org = "o2"), ReplayBookingAccess(viewer(admin = true), emptyList(), emptyList()))
        context.opened(other)
        sink.docs["organizations/o1/bookings/b2"] = labour()
        store.enqueueBookingDelete(deleteEntry(documentId = "b2", id = "d-other-org"))
        replayer().replay("u1")
        assertNull(mayDeletePassed())
        assertEquals(0, other.asked)

        val otherAccount = Reads(session(uid = "u9"), ReplayBookingAccess(viewer(admin = true), emptyList(), emptyList()))
        context.opened(otherAccount)
        sink.docs["organizations/o1/bookings/b3"] = labour()
        store.enqueueBookingDelete(deleteEntry(documentId = "b3", id = "d-other-account"))
        replayer().replay("u1")
        assertNull(mayDeletePassed())
        assertEquals(0, otherAccount.asked)
    }

    @Test fun listsNotLoadedInTimeJudgeNothing() = runTest {
        context.opened(Reads(session(), access = null))
        sink.docs["organizations/o1/bookings/b1"] = labour()
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertNull(mayDeletePassed())
    }

    @Test fun anAlreadyGoneBookingIsNotJudged() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), emptyList(), emptyList())))
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertNull(mayDeletePassed())
        // Already gone: nobody is told (RULEBOOK §13 "a refused or already-gone delete writes nothing").
        assertTrue(cancelled.isEmpty())
    }

    @Test fun aManagersOwnOfficeBookingNeedsNoJob() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), emptyList(), emptyList())))
        sink.docs["organizations/o1/managerSiteBookings/m1"] = JsonObject(mapOf(
            "fp" to JsonPrimitive("fp1"),
            "date" to JsonObject(mapOf("seconds" to JsonPrimitive(1_764_000_000L), "nanoseconds" to JsonPrimitive(0))),
            "userId" to JsonPrimitive("u1"),
            "locationType" to JsonPrimitive("office"),
        ))
        store.enqueueBookingDelete(deleteEntry(documentId = "m1", collection = "managerSiteBookings"))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(JsonPrimitive(true), mayDeletePassed())
    }

    // MARK: - "Not synced": somebody else moved it (known issue #51; iOS `OfflineSyncSummary.stored`)

    private val results = OfflineSyncResultStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val placeEngine = CannedEngine(engine.answers + mapOf(
        "clashJobPlaceLabel" to { a: JsonArray -> a[0].jsonObject.let { JsonPrimitive("${it["jobNumber"]!!.jsonPrimitive.content} ${it["siteName"]!!.jsonPrimitive.content}") } },
        "bookingJobLabel" to { _: JsonArray -> JsonPrimitive("Deleted job") },
        "secondBookingPlaceLabel" to { a: JsonArray -> JsonPrimitive(if (a[0].jsonObject["locationType"] == JsonPrimitive("office")) "Office" else "Site") },
    ))

    private fun named(id: String, number: String, site: String) = JsonObject(job(id, listOf("u1")) + mapOf("jobNumber" to JsonPrimitive(number), "siteName" to JsonPrimitive(site)))

    /** [stored] deleted offline (its row said "Station Road, J-1"), and [live] on the server when the phone is back. */
    private suspend fun TestScope.refusedDelete(stored: JsonObject?, live: JsonObject, collection: String = "bookings"): OfflineSyncResultRecord {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(named("J-1", "J-1", "Station Road"), named("J-2", "J-2", "High Street")), emptyList())))
        sink.docs["organizations/o1/$collection/b1"] = live
        store.enqueueBookingDelete(deleteEntry(collection = collection, summary = SyncSummaryBooking("2026-11-24", "Station Road, J-1"), stored = stored))
        val replayer = OutboxReplayer(store, FirestoreWriter(placeEngine, sink, PendingWrites(), waitMillis = 1_000), placeEngine, backgroundScope, context = context, results = results) { 42L }
        assertEquals(ReplayReport(0, 0, 1), replayer.replay("u1"))
        return results.records.value.single()
    }

    @Test fun aBookingMovedToAnotherJobNamesTheNewJob() = runTest {
        val record = refusedDelete(labour("J-1"), labour("j-2", fp = "fp2"))
        assertEquals("J-2 High Street", record.live?.place)
        assertEquals("the person's own row is worded as they saw it", "Station Road, J-1", record.attempted?.place)
    }

    @Test fun aBookingMovedToAJobThisPhoneDoesNotHaveSaysSoAsTheIphone() = runTest {
        assertEquals("Deleted job", refusedDelete(labour("J-1"), labour("J-9", fp = "fp2")).live?.place)
    }

    @Test fun aBookingStillOnItsJobIsNotToldAsMoved() = runTest {
        val record = refusedDelete(labour("J-1"), labour(" j-1 ", fp = "fp2"))
        assertEquals(record.attempted?.place, record.live?.place)
    }

    @Test fun aManagersDayMovedToTheOfficeSaysOffice() = runTest {
        fun manager(vararg place: Pair<String, String>) = JsonObject(labour() - "projectId" + mapOf("fp" to JsonPrimitive("fp2"), "userId" to JsonPrimitive("u1")) + place.associate { (k, v) -> k to JsonPrimitive(v) })
        val record = refusedDelete(manager("locationType" to "project", "locationId" to "J-1"), manager("locationType" to "office"), "managerSiteBookings")
        assertEquals("Office", record.live?.place)
    }

    /** Queued by an earlier version of the app: what it was on is not known, so the place is left out as before. */
    @Test fun anOlderEntrySaysNothingAboutThePlace() = runTest {
        assertNull(refusedDelete(null, labour("J-2", fp = "fp2")).live?.place)
    }

    /** The replaced booking is named as the iPhone names it ("You tried to replace …"), and where it went. */
    @Test fun aReplaceNamesTheBookingItWasToReplaceAndItsNewJob() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(named("J-1", "J-1", "Station Road"), named("J-2", "J-2", "High Street")), emptyList())))
        sink.docs["organizations/o1/bookings/old1"] = labour("J-2", fp = "fp2")
        store.enqueueBookingReplace(replaceEntry(replaced = listOf(ReplacedBookingPayload("bookings", "old1", "fp1", stored = labour("J-1")))))
        OutboxReplayer(store, FirestoreWriter(placeEngine, sink, PendingWrites(), waitMillis = 1_000), placeEngine, backgroundScope, context = context, results = results) { 42L }.replay("u1")
        val record = results.records.value.single()
        assertEquals("J-1 Station Road", record.replaced.single().place)
        assertEquals("FULL DAY", record.replaced.single().timeSlot)
        assertEquals("J-2 High Street", record.live?.place)
    }

    @Test fun aClosedSessionIsForgottenButANewerOneStays() {
        val first = Reads(session(), null)
        val second = Reads(session(), null)
        context.opened(first)
        context.opened(second)
        context.closed(first)
        assertEquals(second, context.current(" O1 ", "u1"))
        context.closed(second)
        assertNull(context.current("o1", "u1"))
    }

    // MARK: - A queued Replace (iOS `FirebaseBackend.replaceBookingOffline` passes `offlineDeleteAllowed` for each booking)

    private val replaces = mutableListOf<JsonObject>()

    private val replaceEngine = CannedEngine(
        engine.answers + ("offlineReplaceReplayDecision" to { a: JsonArray ->
            replaces += a[0].jsonObject
            cannedEditRules.getValue("offlineReplaceReplayDecision")(a)
        }),
    )

    private fun TestScope.replaceReplayer() = OutboxReplayer(
        store, FirestoreWriter(replaceEngine, sink, PendingWrites(), waitMillis = 1_000), replaceEngine, backgroundScope, context = context,
    ) { 42L }

    private fun replacedMayDelete(): JsonElement? = (replaces.last()["replaced"] as JsonArray).single().jsonObject["mayDelete"]

    @Test fun aReplaceOfABookingThePersonMayNoLongerDeleteIsRefusedWhole() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job("J-1", listOf("someone-else"))), emptyList())))
        sink.docs["organizations/o1/bookings/old1"] = labour()
        store.enqueueBookingReplace(replaceEntry())
        val r = replaceReplayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(JsonPrimitive(false), replacedMayDelete())
        assertEquals(REPLACE_REFUSED, r.refused.value.single().message)
        // Both bookings are as they were: the old one stays, the new one was never made.
        assertEquals(setOf("organizations/o1/bookings/old1"), sink.docs.keys)
    }

    @Test fun aReplaceByTheJobsManagerGoesAheadAndAnUnloadedJobIsLeftToTheRules() = runTest {
        context.opened(Reads(session(), ReplayBookingAccess(viewer(), listOf(job("J-1", listOf("u1"))), emptyList())))
        sink.docs["organizations/o1/bookings/old1"] = labour()
        store.enqueueBookingReplace(replaceEntry())
        assertEquals(ReplayReport(1, 0, 0), replaceReplayer().replay("u1"))
        assertEquals(JsonPrimitive(true), replacedMayDelete())
        assertFalse("organizations/o1/bookings/old1" in sink.docs)

        context.opened(Reads(session(), ReplayBookingAccess(viewer(), emptyList(), emptyList())))
        sink.docs["organizations/o1/bookings/old2"] = labour()
        store.enqueueBookingReplace(replaceEntry(newId = "new2", replaced = listOf(ReplacedBookingPayload("bookings", "old2", "fp1"))))
        assertEquals(ReplayReport(1, 0, 0), replaceReplayer().replay("u1"))
        assertNull(replacedMayDelete())
    }
}
