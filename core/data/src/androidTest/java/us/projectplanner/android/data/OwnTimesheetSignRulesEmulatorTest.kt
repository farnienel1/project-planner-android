package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.signedTimesheetBookingRecord
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetBookingDocuments
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetPayrollLines
import us.projectplanner.android.rulebook.timesheetSignedLiveLines
import us.projectplanner.android.rulebook.timesheetSubmittedNotice
import java.time.Instant

/** What a page opened now to sign [request] shows: the sheet stored at [path], and the bookings [request] has. */
internal suspend fun RulebookEngine.shownNow(db: FirebaseFirestore, path: String, request: OwnSignRequest): SignShown {
    val zone = WriterRulesRig.ZONE
    val stored = db.document(path).get().await().takeIf { it.exists() }?.let { FirestoreJson.document(it.data) }
    val sheet = timesheetLoadedSheet(stored ?: JsonObject(emptyMap()), request.documentId, zone, request.ownerUserIds, System.currentTimeMillis())!!
    val policy = parsePayrollTimePolicyState(request.inputs.organization, zone)!!
    val input = OwnTimesheetLabour(this, zone).linesInput(request.inputs, policy, request.startDayKey, request.endDayKey)
    val lines = timesheetPayrollLines(input)!!.getValue("lines").jsonArray
    val bookings = timesheetBookingDocuments(input.getValue("bookings").jsonArray, input.getValue("managerSiteBookings").jsonArray, zone)!!
    return SignShown(sheet, signedTimesheetBookingRecord(timesheetSignedLiveLines(lines)!!, bookings)!!)
}

/**
 * Signing your own timesheet, whole, against **web's real security rules** on the Firebase emulator (owner answer Q7:
 * web's `firestore.rules` read in place, never copied): the app's own [OwnTimesheetSaver], [TimesheetSubmittedNotifier],
 * [BookingLeaveNotices] and the real rulebook.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.OwnTimesheetSignRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class OwnTimesheetSignRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null

        /** Signs for a line manager to counter-sign. */
        private lateinit var sam: WriterRulesRig.Person
        private lateinit var pat: WriterRulesRig.Person

        /** An admin who signs for themselves. */
        private lateinit var ada: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("ownsign")
                r.organisation()
                // As an operative meets it once the owner has switched everything on.
                r.securitySwitchesOn()
                pat = r.person("pat", "manager")
                sam = r.person("sam", "operative")
                ada = r.person("ada", "admin")
                rig = r
            }
        }
    }

    private val engine get() = TestEngine.engine

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private object NoQueue : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private val pay = mapOf("employmentType" to JsonPrimitive("self_employed"), "payBasis" to JsonPrimitive("day"), "dayRate" to JsonPrimitive(255))

    /** The users documents as [user] stored them, over the rig's own. */
    private val documents = mutableMapOf<String, JsonObject>()

    /** [who]'s users document with their pay, stored too, as the app's readers give it. */
    private suspend fun user(who: WriterRulesRig.Person, extra: Map<String, JsonElement>): JsonObject {
        val document = JsonObject(who.document + pay + extra)
        rig().seed("users", who.uid, document)
        documents[who.uid] = document
        return engine.parseUserDocument(who.uid, document, null, WriterRulesRig.ZONE)!!
    }

    private suspend fun samUser() = user(sam, mapOf("assignedManagerUserId" to JsonPrimitive(pat.uid), "assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive(pat.uid)))))
    private suspend fun adaUser() = user(ada, mapOf("timesheetSelfSign" to JsonPrimitive(true)))

    /** Everyone, as the app's people reader has them. */
    private suspend fun roster(): List<JsonObject> =
        engine.parseUsers(rig().people.map { StoredDocument(it.uid, documents[it.uid] ?: it.document) }, null, WriterRulesRig.ZONE)!!

    /** One full day on [day] for [person]; [finish] makes it 07:30 to then. */
    private fun booking(person: JsonObject, day: String, finish: String? = null) = rigObj(
        "id" to "b-$day", "operativeId" to person.text("id"), "projectId" to "p1", "dateMs" to Instant.parse("${day}T00:00:00Z").toEpochMilli(),
        "timeSlot" to (if (finish == null) "FULL DAY" else "CUSTOM_HOURS"), "workStartTime" to finish?.let { "07:30" }, "workEndTime" to finish, "status" to "Confirmed",
    )

    private suspend fun inputs(person: JsonObject, bookings: List<JsonObject>) = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = listOf(person.text("id")!!), roster = roster(), bookings = bookings,
        managerSiteBookings = emptyList(), operatives = emptyList(), jobs = listOf(rigObj("id" to "p1", "jobNumber" to "J-1", "siteName" to "Station Rd")),
        payRateHistory = emptyList(), organization = JsonObject(emptyMap()), bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true,
        payProfileLoaded = true, rateHistoryLoaded = true,
    )

    /** What the page would hand over for [who]'s own sheet. */
    private suspend fun request(who: WriterRulesRig.Person, person: JsonObject, start: String, end: String, bookings: List<JsonObject>): OwnSignRequest {
        val id = engine.timesheetDocumentId(who.uid, start, WriterRulesRig.ZONE)!!
        return OwnSignRequest(id, who.uid, listOf(who.uid), start, end, inputs(person, bookings))
    }

    private fun path(id: String) = "organizations/${rig().org}/settings/$id"

    /** The server saves the first commit, its answer is lost, and the transaction runs again, as Firestore does. */
    private class LostReply(private val sink: WriteSink) : WriteSink by sink {
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = sink.runTransaction(body) { first ->
            if (first != null) onComplete(first) else sink.runTransaction(body, onComplete)
        }
    }

    /** What [who]'s page shows when it is opened to sign now: the sheet as stored, and the bookings [request] has. */
    private suspend fun page(who: WriterRulesRig.Person, request: OwnSignRequest) = engine.shownNow(who.db, path(request.documentId), request)

    /** [who] signs as the app does, and the notice has been sent (or refused) by the time this returns. */
    private suspend fun sign(who: WriterRulesRig.Person, request: OwnSignRequest, drawing: String = "bmV3", replyLost: Boolean = false, shown: SignShown? = null): SignOutcome =
        saving(who, replyLost) { saver -> saver.sign(rig().session(who), request, shown ?: page(who, request), drawing) }

    /** [save] with the app's own saver as [who]; what it sends has been sent (or refused) by the time this returns. */
    private suspend fun <T> saving(who: WriterRulesRig.Person, replyLost: Boolean = false, save: suspend (OwnTimesheetSaver) -> T): T {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val rosters = NoticeRosterSource { roster() }
        val writer = rig().writer(who.db)
        val signer = if (replyLost) FirestoreWriter(engine, LostReply(FirestoreWriteSink(who.db)), PendingWrites()) else writer
        val rows = BookingLeaveNotices(engine, writer, FirestoreDocumentReader(who.db), rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
        val saver = OwnTimesheetSaver(engine, signer, OfflineGate(engine), MutableStateFlow(true), scope, TimesheetSubmittedNotifier(engine, rosters, rows, scope))
        val outcome = save(saver)
        scope.coroutineContext.job.children.toList().joinAll()
        return outcome
    }

    /** Pat's inbox holds the row the rulebook names for [person]'s signature now on [id]: the security rules took it. */
    private suspend fun assertPatWasTold(person: JsonObject, id: String, start: String) {
        val signedAt = (fields(sam, id)["operativeSignedAt"] as Timestamp).toDate().time
        val notice = engine.timesheetSubmittedNotice(person, pat.uid, start, WriterRulesRig.ZONE, 0, signedAt)!!.value!!
        val told = rig().stored(pat.db, "organizations/${rig().org}/notifications/${notice.text("id")}")
        assertNotNull("the notice is in the line manager's inbox", told)
        assertEquals(
            listOf("timesheet_pending_manager_signoff", "Timesheet needs sign-off", "Sam Tester submitted a timesheet that needs your signature.", pat.uid, sam.uid, rig().org),
            listOf("type", "title", "message", "userId", "actorUserId", "organizationId").map { told!!.text(it) },
        )
    }

    private suspend fun fields(who: WriterRulesRig.Person, id: String): Map<String, Any?> = who.db.document(path(id)).get().await().data!!

    @Test fun aFirstSignatureIsAcceptedAndNothingOfTheLineManagersIsWritten() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val request = request(sam, person, "2026-12-01", "2026-12-15", listOf(booking(person, "2026-12-02")))
        assertEquals(SignOutcome.Signed, sign(sam, request))

        val saved = fields(sam, request.documentId)
        assertTrue("a time, not a number", saved["operativeSignedAt"] is Timestamp)
        assertTrue(saved["operativeSignedBookingsAt"] is Timestamp && saved["updatedAt"] is Timestamp)
        assertEquals(listOf("Sam Tester", "bmV3", sam.uid, "2026-12-01", "2026-12-15", sam.uid, "android"),
            listOf("operativeSignedByName", "operativeSignatureImageBase64", "userId", "weekStartKey", "weekEndKey", "updatedBy", "updatedFrom").map(saved::get))
        val record = (saved["operativeSignedBookings"] as List<*>).single() as Map<*, *>
        assertEquals("b-2026-12-02", record["bookingId"])
        assertEquals(25_500L, (record["amountPence"] as Number).toLong())
        for (theirs in listOf("managerSignedAt", "managerSignedByName", "managerSignedByUserId", "approvedAt", "weeklyReportOverride")) assertNull(theirs, saved[theirs])

        // The line manager is told, in the row the rulebook names for this signature.
        assertPatWasTold(person, request.documentId, "2026-12-01")

        // Signed once: the same press again, from the sheet as it now is, writes nothing.
        assertEquals(SignOutcome.NotNow, sign(sam, request(sam, person, "2026-12-01", "2026-12-15", listOf(booking(person, "2026-12-02"))), "b3RoZXI="))
        assertEquals("bmV3", fields(sam, request.documentId)["operativeSignatureImageBase64"])
    }

    /** The bookings changed after both had signed: the person signs again, and the line manager's own fields are not theirs to touch. */
    @Test fun signingAgainAfterAChangedBookingLeavesTheLineManagersFields() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val id = engine.timesheetDocumentId(sam.uid, "2026-11-16", WriterRulesRig.ZONE)!!
        val before = listOf(booking(person, "2026-11-17"))
        assertEquals(SignOutcome.Signed, sign(sam, request(sam, person, "2026-11-16", "2026-11-30", before)))
        assertPatWasTold(person, id, "2026-11-16")
        // Pat counter-signs. The seed stands in for the app's own sign-off, which is not built yet.
        val signed = rig().stored(sam.db, path(id))!!
        val at = JsonObject(mapOf("__seconds" to JsonPrimitive(System.currentTimeMillis() / 1000)))
        val copy = JsonObject(mapOf("approvedAt" to at, "approvedByName" to JsonPrimitive("Pat Tester"), "lines" to JsonArray(listOf(rigObj("id" to "op-b-2026-11-17-normal", "amount" to 255)))))
        rig().seed("organizations/${rig().org}/settings", id, JsonObject(asSeed(signed) + mapOf(
            "managerSignedAt" to at, "approvedAt" to at, "managerSignedByName" to JsonPrimitive("Pat Tester"), "managerSignedByUserId" to JsonPrimitive(pat.uid),
            "managerSignatureImageBase64" to JsonPrimitive("cGF0"), "weeklyReportOverride" to copy,
        )))
        val both = fields(sam, id)
        // Unchanged bookings: nothing to sign again.
        assertEquals(SignOutcome.NotNow, sign(sam, request(sam, person, "2026-11-16", "2026-11-30", before), "YWdhaW4="))

        val changed = listOf(booking(person, "2026-11-17", finish = "19:00"))
        assertEquals(SignOutcome.Signed, sign(sam, request(sam, person, "2026-11-16", "2026-11-30", changed), "YWdhaW4="))
        val saved = fields(sam, id)
        assertEquals("YWdhaW4=", saved["operativeSignatureImageBase64"])
        // A notice of its own for the new signature.
        assertPatWasTold(person, id, "2026-11-16")
        for (theirs in listOf("managerSignedAt", "managerSignedByName", "managerSignedByUserId", "managerSignatureImageBase64", "approvedAt", "weeklyReportOverride")) {
            assertEquals(theirs, both[theirs], saved[theirs])
        }
    }

    /** Sam's sheet for the pay run from [start] to [end], stored under [old], a login they had before, as the page would hand it over. */
    private suspend fun olderSheet(old: String, start: String, end: String): OwnSignRequest {
        val person = user(sam, mapOf(
            "assignedManagerUserId" to JsonPrimitive(pat.uid), "assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive(pat.uid))),
            "formerUserIds" to JsonArray(listOf(JsonPrimitive(old))),
        ))
        val id = engine.timesheetDocumentId(old, start, WriterRulesRig.ZONE)!!
        rig().seed("organizations/${rig().org}/settings", id, rigObj("userId" to old, "weekStartKey" to start, "weekEndKey" to end))
        return request(sam, person, start, end, listOf(booking(person, start))).copy(documentId = id, ownerUserIds = listOf(sam.uid, old))
    }

    /**
     * Known issue #575: a sheet kept under a login the person had before is theirs to sign, and stays that login's sheet.
     * With private pay on, the rules let them read it while that login still has its `users` document (same email).
     */
    @Test fun aSheetUnderAnOlderLoginIsSignedToo() = runBlocking<Unit> {
        rig()
        val old = "old-${sam.uid}"
        rig().seed("users", old, sam.document)
        val sheet = olderSheet(old, "2026-09-01", "2026-09-15")
        assertEquals(SignOutcome.Signed, sign(sam, sheet))

        val saved = fields(sam, sheet.documentId)
        assertEquals(listOf(old, "Sam Tester", "bmV3", sam.uid), listOf("userId", "operativeSignedByName", "operativeSignatureImageBase64", "updatedBy").map(saved::get))
        assertNull(rig().stored(sam.db, path(engine.timesheetDocumentId(sam.uid, "2026-09-01", WriterRulesRig.ZONE)!!)))
    }

    /**
     * Known issue #760 (P750): with private pay on, the rules let nobody but an admin read a sheet whose login no longer has
     * a `users` document (nor an Operatives row with the person's email). Signing says it failed, never that it was signed. When web lets the person read it, this
     * test fails: change it then to expect [SignOutcome.Signed].
     */
    @Test fun aSheetUnderALoginThatIsGoneIsNotSaidToBeSigned() = runBlocking<Unit> {
        rig()
        val sheet = olderSheet("gone-${sam.uid}", "2026-07-01", "2026-07-15")
        val outcome = sign(sam, sheet, shown = page(ada, sheet))
        assertTrue("$outcome", outcome is SignOutcome.Failed)
        assertNull(rig().stored(ada.db, path(sheet.documentId))!!["operativeSignedAt"])
    }

    /** Saved, but the answer was lost and the transaction ran again: signed once, and the notice is one the rules accept. */
    @Test fun aSignatureWhoseReplyWasLostIsSignedAndTold() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val request = request(sam, person, "2026-10-01", "2026-10-15", listOf(booking(person, "2026-10-05")))
        assertEquals(SignOutcome.Signed, sign(sam, request, replyLost = true))
        assertEquals("bmV3", fields(sam, request.documentId)["operativeSignatureImageBase64"])
        assertPatWasTold(person, request.documentId, "2026-10-01")
    }

    @Test fun anAdminWhoSignsForThemselvesGetsTheirSignedCopy() = runBlocking<Unit> {
        rig()
        val person = adaUser()
        val request = request(ada, person, "2026-12-01", "2026-12-15", listOf(booking(person, "2026-12-03")))
        assertEquals(SignOutcome.Signed, sign(ada, request))
        val copy = rig().stored(ada.db, path(request.documentId))!!["weeklyReportOverride"]!!.jsonObject
        assertEquals("Ada Tester", copy.text("approvedByName"))
        assertEquals(true, (copy["selfSigned"] as? JsonPrimitive)?.booleanOrNull)
        assertEquals(255.0, (copy["lines"]!!.jsonArray.single().jsonObject["amount"] as JsonPrimitive).doubleOrNull!!, 0.0)
        val told = ada.db.collection("organizations/${rig().org}/notifications").whereEqualTo("actorUserId", ada.uid).get().await()
        assertTrue("nobody else signs it, so nobody is told", told.isEmpty)
    }

    /**
     * Known issue #885 (RULEBOOK §8 1.43.0): signed before their bookings had loaded, so their signed copy holds no labour. Their
     * own visit saves it built again, once; the signature stays as it is, and nobody is told.
     */
    @Test fun aSelfSignedCopyWithoutItsLabourIsBuiltAgainByTheirOwnVisit() = runBlocking<Unit> {
        rig()
        val person = adaUser()
        val written = Instant.parse("2026-11-02T08:00:00Z").toEpochMilli()
        val booked = JsonObject(booking(person, "2026-11-03") + mapOf("createdAtMs" to JsonPrimitive(written), "updatedAtMs" to JsonPrimitive(written)))
        val request = request(ada, person, "2026-11-01", "2026-11-15", listOf(booked))
        assertEquals(SignOutcome.Signed, sign(ada, request))
        val signed = rig().stored(ada.db, path(request.documentId))!!
        val empty = JsonObject(asSeed(signed["weeklyReportOverride"]!!.jsonObject) + ("lines" to JsonArray(emptyList())))
        rig().seed("organizations/${rig().org}/settings", request.documentId, JsonObject(asSeed(signed) + ("weeklyReportOverride" to empty)))
        val before = fields(ada, request.documentId)

        assertNull(saving(ada) { it.rebuildSignedCopy(rig().session(ada), request) })
        val after = fields(ada, request.documentId)
        val copy = rig().stored(ada.db, path(request.documentId))!!["weeklyReportOverride"]!!.jsonObject
        assertEquals(255.0, (copy["lines"]!!.jsonArray.single().jsonObject["amount"] as JsonPrimitive).doubleOrNull!!, 0.0)
        for (kept in listOf("operativeSignedAt", "operativeSignedByName", "operativeSignatureImageBase64", "operativeSignedBookings")) assertEquals(kept, before[kept], after[kept])
        val copies = listOf(before, after).map { it["weeklyReportOverride"] as Map<*, *> }
        for (kept in listOf("approvedAt", "approvedByName", "selfSigned")) assertEquals(kept, copies[0][kept], copies[1][kept])
        val told = ada.db.collection("organizations/${rig().org}/notifications").whereEqualTo("actorUserId", ada.uid).get().await()
        assertTrue("nobody is told", told.isEmpty)

        assertNull("once is enough", saving(ada) { it.rebuildSignedCopy(rig().session(ada), request) })
        assertEquals("nothing written", after, fields(ada, request.documentId))
    }

    /**
     * P601 (1.167.0): an expense from another phone after the page was opened to sign is not signed for. Loaded again, it is,
     * and what is newer stays as stored.
     */
    @Test fun aSheetChangedOnAnotherDeviceIsSignedOnlyOnceItIsShown() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val request = request(sam, person, "2026-10-16", "2026-10-31", listOf(booking(person, "2026-10-19")))
        val opened = page(sam, request)
        assertEquals("nothing on it yet", JsonArray(emptyList()), opened.sheet["expenseEntries"])
        // After it was opened: a note and an expense from another phone (the entry's shape is the contract's EXP-1).
        rig().seed("organizations/${rig().org}/settings", request.documentId, rigObj(
            "userId" to sam.uid, "weekStartKey" to "2026-10-16", "weekEndKey" to "2026-10-31", "managerNote" to "From another phone",
            "expenseEntries" to listOf(rigObj(
                "id" to "EXP-1", "title" to "Parking", "details" to "Site visit", "jobNumber" to "", "date" to mapOf("__seconds" to 1_792_368_000L),
                "amount" to 12.5, "receiptName" to "", "managerDecision" to "pending", "managerRevisedAmount" to null,
                "evidence" to listOf(mapOf("path" to "organizations/org1/payeClaims/u1/u1_1.jpg", "name" to "u1_1.jpg", "kind" to "photo", "contentType" to "image/jpeg")),
            )),
            "priceWorkEntries" to emptyList<Any>(),
        ))
        val newer = fields(sam, request.documentId)
        val changed = SignOutcome.Changed("This timesheet changed after you opened it. Check the new figures, then sign.")
        assertEquals(changed, sign(sam, request, shown = opened))
        assertEquals("nothing written", newer, fields(sam, request.documentId))
        // A booking that ends later than the one on the page is not signed for either.
        val shown = page(sam, request)
        val longer = request(sam, person, "2026-10-16", "2026-10-31", listOf(booking(person, "2026-10-19", finish = "19:00")))
        assertEquals(changed, sign(sam, longer, shown = shown))
        assertEquals("nothing written", newer, fields(sam, request.documentId))
        assertEquals(SignOutcome.Signed, sign(sam, request, shown = shown))
        val saved = fields(sam, request.documentId)
        assertEquals("bmV3", saved["operativeSignatureImageBase64"])
        assertNotNull(saved["operativeSignedAt"])
        for (field in listOf("managerNote", "expenseEntries", "priceWorkEntries")) assertEquals(field, newer[field], saved[field])
    }

    /** Nothing stored when it was opened, and a note alone since: signed (no figure changed), and the note is not wiped. */
    @Test fun aNoteFromAnotherPhoneIsKept() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val request = request(sam, person, "2026-08-01", "2026-08-15", listOf(booking(person, "2026-08-03")))
        val opened = page(sam, request)
        rig().seed("organizations/${rig().org}/settings", request.documentId, rigObj(
            "userId" to sam.uid, "weekStartKey" to "2026-08-01", "weekEndKey" to "2026-08-15", "managerNote" to "From another phone",
        ))
        assertEquals(SignOutcome.Signed, sign(sam, request, shown = opened))
        val saved = fields(sam, request.documentId)
        assertEquals(listOf("From another phone", "bmV3"), listOf("managerNote", "operativeSignatureImageBase64").map(saved::get))
    }

    /** [document] as the seed takes it: its stored times (`{ seconds, nanoseconds }`) as times again. */
    private fun asSeed(document: JsonObject): Map<String, JsonElement> = document.mapValues { (_, value) ->
        (value as? JsonObject)?.takeIf { it.keys == setOf("seconds", "nanoseconds") }?.let { JsonObject(mapOf("__seconds" to it.getValue("seconds"))) } ?: value
    }
}
