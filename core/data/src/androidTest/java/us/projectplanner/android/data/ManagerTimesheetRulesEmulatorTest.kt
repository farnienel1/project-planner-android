package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.TIMESHEET_SIGNED_NOTICE_TYPE
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.rulebook.notificationDocumentId
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetSignedNoticeKey
import java.time.Instant

/**
 * A line manager deciding on and signing off somebody's timesheet, whole, against **web's real security rules** on the
 * Firebase emulator (owner answer Q7: web's `firestore.rules` read in place, never copied): the app's own
 * [ManagerTimesheetSaver] and [TimesheetSignedNotifier] and the real rulebook, over a sheet the person signed with the app's
 * own [OwnTimesheetSaver].
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.ManagerTimesheetRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class ManagerTimesheetRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var sam: WriterRulesRig.Person

        /** Sam's line manager. */
        private lateinit var pat: WriterRulesRig.Person

        /** A line manager of nobody here. */
        private lateinit var mo: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("mgrsign")
                r.organisation()
                // The company's security switches as they are in use, for this test's own organisation.
                r.seed("platformConfig", "app", rigObj(*listOf("enforcedReads", "privatePay", "operativeOwnLeave").map { "${it}OrganizationIds" to listOf(r.org) }.toTypedArray()))
                pat = r.person("pat", "manager")
                mo = r.person("mo", "manager")
                sam = r.person("sam", "operative")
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

    /** Sam's users document: self-employed, £255 a day, Pat their line manager. */
    private val samDocument: JsonObject get() = JsonObject(sam.document + mapOf(
        "employmentType" to JsonPrimitive("self_employed"), "payBasis" to JsonPrimitive("day"), "dayRate" to JsonPrimitive(255),
        "assignedManagerUserId" to JsonPrimitive(pat.uid), "assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive(pat.uid))),
    ))

    private suspend fun samUser(): JsonObject {
        rig().seed("users", sam.uid, samDocument)
        return engine.parseUserDocument(sam.uid, samDocument, null, WriterRulesRig.ZONE)!!
    }

    private suspend fun roster(): List<JsonObject> =
        engine.parseUsers(rig().people.map { StoredDocument(it.uid, if (it.uid == sam.uid) samDocument else it.document) }, null, WriterRulesRig.ZONE)!!

    private suspend fun inputs(person: JsonObject, day: String, end: String? = null, organization: JsonObject = JsonObject(emptyMap())) = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = listOf(sam.uid), roster = roster(),
        bookings = listOf(rigObj(
            "id" to "b-$day", "operativeId" to sam.uid, "projectId" to "p1", "dateMs" to Instant.parse("${day}T00:00:00Z").toEpochMilli(),
            "timeSlot" to if (end == null) "FULL DAY" else "CUSTOM_HOURS", "workStartTime" to end?.let { "07:00" }, "workEndTime" to end, "status" to "Confirmed",
        )),
        managerSiteBookings = emptyList(), operatives = emptyList(), jobs = listOf(rigObj("id" to "p1", "jobNumber" to "J-1", "siteName" to "Station Rd")),
        payRateHistory = emptyList(), organization = organization, bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true,
        payProfileLoaded = true, rateHistoryLoaded = true,
    )

    private fun path(id: String) = "organizations/${rig().org}/settings/$id"
    private suspend fun fields(who: WriterRulesRig.Person, id: String): Map<String, Any?> = who.db.document(path(id)).get().await().data!!

    /** Sam's sheet from [start] to [end], one day booked on [day], an expense on it, signed by Sam. Its document id. */
    private suspend fun signedSheet(person: JsonObject, start: String, end: String, day: String, given: OwnLabourInputs? = null): String {
        val id = engine.timesheetDocumentId(sam.uid, start, WriterRulesRig.ZONE)!!
        rig().seed("organizations/${rig().org}/settings", id, rigObj(
            "userId" to sam.uid, "weekStartKey" to start, "weekEndKey" to end, "priceWorkEntries" to emptyList<Any>(), "expenseEntries" to listOf(expense("EXP-1", day)),
        ))
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val saver = OwnTimesheetSaver(engine, rig().writer(sam.db), OfflineGate(engine), MutableStateFlow(true), scope)
        assertEquals(SignOutcome.Signed, saver.sign(rig().session(sam), OwnSignRequest(id, sam.uid, listOf(sam.uid), start, end, given ?: inputs(person, day)), "c2Ft"))
        return id
    }

    /** An entry as the apps store one (the contract's EXP-1). */
    private fun expense(id: String, day: String, vararg extra: Pair<String, Any?>) = JsonObject(rigObj(
        "id" to id, "title" to "Parking", "details" to "Site visit", "jobNumber" to "", "date" to mapOf("__seconds" to Instant.parse("${day}T12:00:00Z").epochSecond),
        "amount" to 12.5, "receiptName" to "", "managerDecision" to "pending", "managerRevisedAmount" to null,
        "evidence" to listOf(mapOf("path" to "organizations/org1/payeClaims/u1/u1_1.jpg", "name" to "u1_1.jpg", "kind" to "photo", "contentType" to "image/jpeg")),
    ) + rigObj(*extra))

    /** [who] saves [action] as the app does; the notice has been sent (or refused) by the time this returns. */
    private suspend fun save(
        who: WriterRulesRig.Person, person: JsonObject, id: String, start: String, end: String, day: String, action: ManagerAction, shownSignature: String? = null,
    ): ManagerSaveOutcome {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val rosters = NoticeRosterSource { roster() }
        val writer = rig().writer(who.db)
        val rows = BookingLeaveNotices(engine, writer, FirestoreDocumentReader(who.db), rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
        val saver = ManagerTimesheetSaver(engine, writer, OfflineGate(engine), MutableStateFlow(true), scope, TimesheetSignedNotifier(engine, rosters, rows, scope))
        val request = ManagerSheetRequest(id, sam.uid, listOf(sam.uid), start, end, inputs(person, day), SheetReviewer(reviewer = true, subjectSelfSigned = false), shownSignature ?: shown(id))
        val outcome = saver.save(rig().session(who), request, action)
        scope.coroutineContext.job.children.toList().joinAll()
        return outcome
    }

    /** The person's signature as the page shows it. */
    private suspend fun shown(id: String): String? =
        engine.timesheetLoadedSheet(rig().stored(sam.db, path(id))!!, id, WriterRulesRig.ZONE, listOf(sam.uid), System.currentTimeMillis())!!.text("operativeSignedAt")

    @Test fun theLineManagerDecidesThenSignsOffAndThePersonIsTold() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val (start, end, day) = Triple("2026-12-01", "2026-12-15", "2026-12-02")
        val id = signedSheet(person, start, end, day)
        val before = fields(sam, id)
        suspend fun act(action: ManagerAction) = save(pat, person, id, start, end, day, action)

        assertEquals("the expense waits", ManagerSaveOutcome.DecisionsPending, act(ManagerAction.SignOff("cGF0")))
        assertEquals(ManagerSaveOutcome.Saved, act(ManagerAction.Amount(TimesheetAmountEditLists.EXPENSES, "EXP-1", "10")))
        assertEquals(ManagerSaveOutcome.Saved, act(ManagerAction.ApproveLine("op-b-$day-normal")))
        val decided = fields(pat, id)
        assertNull(decided["managerSignedAt"])
        val review = (decided["extraEntryReviews"] as Map<*, *>)["EXP-1"] as Map<*, *>
        assertEquals(listOf("edited", pat.uid), listOf(review["decision"], review["reviewedByUserId"]))
        assertEquals("approved", ((decided["payrollLineReviews"] as Map<*, *>)["op-b-$day-normal"] as Map<*, *>)["decision"])

        assertEquals(ManagerSaveOutcome.Saved, act(ManagerAction.SignOff("cGF0")))
        val saved = fields(sam, id)
        assertTrue("times, not numbers", saved["managerSignedAt"] is Timestamp && saved["approvedAt"] is Timestamp && saved["updatedAt"] is Timestamp)
        assertEquals(listOf("Pat Tester", pat.uid, "cGF0", "Pat Tester", pat.uid, "android"),
            listOf("managerSignedByName", "managerSignedByUserId", "managerSignatureImageBase64", "approvedByName", "updatedBy", "updatedFrom").map(saved::get))
        for (theirs in listOf("operativeSignedAt", "operativeSignedByName", "operativeSignatureImageBase64", "operativeSignedBookings", "operativeSignedBookingsAt", "userId", "expenseEntries")) {
            assertEquals(theirs, before[theirs], saved[theirs])
        }
        val copy = rig().stored(sam.db, path(id))!!.getValue("weeklyReportOverride").jsonObject
        fun paid(list: String) = copy.getValue(list).jsonArray.map { (it.jsonObject.getValue("amount") as JsonPrimitive).doubleOrNull }
        assertEquals(listOf<Double?>(255.0), paid("lines"))
        assertEquals("the amount agreed", listOf<Double?>(10.0), paid("expenses"))

        // Sam is told, in the row the rulebook names for this signature: the security rules took it.
        val signedAt = (saved["managerSignedAt"] as Timestamp).toDate().time
        val key = engine.timesheetSignedNoticeKey(engine.textConstant(TIMESHEET_SIGNED_NOTICE_TYPE)!!, sam.uid, start, WriterRulesRig.ZONE, 0, signedAt)!!.value!!
        val told = rig().stored(sam.db, "organizations/${rig().org}/notifications/${engine.notificationDocumentId(key)}")
        assertNotNull("the notice is in Sam's inbox", told)
        assertEquals(
            listOf("timesheet_signed_by_manager", "Timesheet signed", "Pat Tester signed your timesheet. Next: generate your timesheet.", sam.uid, pat.uid, rig().org),
            listOf("type", "title", "message", "userId", "actorUserId", "organizationId").map { told!!.text(it) },
        )

        // Signed once: the same press again writes nothing.
        assertEquals(ManagerSaveOutcome.NotNow, act(ManagerAction.SignOff("b3RoZXI=")))
        assertEquals("cGF0", fields(sam, id)["managerSignatureImageBase64"])
    }

    /** RULEBOOK §8 1.54.0: a late extra is decided by itself; what is approved joins the signed copy, with no new signature. */
    @Test fun aLateExtraIsApprovedOnTheSignedOffSheet() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val (start, end, day) = Triple("2026-11-01", "2026-11-15", "2026-11-03")
        val id = signedSheet(person, start, end, day)
        suspend fun act(action: ManagerAction) = save(pat, person, id, start, end, day, action)
        assertEquals(ManagerSaveOutcome.Saved, act(ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "EXP-1", TimesheetEntryDecisions.APPROVED)))
        assertEquals(ManagerSaveOutcome.Saved, act(ManagerAction.SignOff("cGF0")))
        // Sam adds another expense after the sign-off.
        rig().seed("organizations/${rig().org}/settings", id, JsonObject((asSeed(rig().stored(sam.db, path(id))!!) as JsonObject) +
            ("lateExtras" to JsonArray(listOf(expense("EXP-2", day, "kind" to "expense", "title" to "Tolls", "amount" to 4))))))
        val signedOff = fields(sam, id)

        val approve = ManagerAction.Decide(TimesheetAmountEditLists.LATE_EXTRAS, "EXP-2", TimesheetEntryDecisions.APPROVED)
        assertEquals(ManagerSaveOutcome.Saved, act(approve))
        val saved = fields(sam, id)
        for (signature in listOf("managerSignedAt", "managerSignatureImageBase64", "operativeSignedAt", "operativeSignatureImageBase64")) assertEquals(signature, signedOff[signature], saved[signature])
        val expenses = rig().stored(sam.db, path(id))!!.getValue("weeklyReportOverride").jsonObject.getValue("expenses").jsonArray.map { it.jsonObject }
        assertEquals(listOf<Pair<String?, Double?>>("EXP-1" to 12.5, "EXP-2" to 4.0), expenses.map { it.text("id") to (it["amount"] as JsonPrimitive).doubleOrNull })
    }

    /** The person signed again after the page was drawn: the rulebook refuses the sign-off, in its own words. */
    @Test fun aSignatureThePageDidNotShowIsNotCounterSigned() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val (start, end, day) = Triple("2026-10-01", "2026-10-15", "2026-10-06")
        val id = signedSheet(person, start, end, day)
        assertEquals(ManagerSaveOutcome.Saved, save(pat, person, id, start, end, day, ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "EXP-1", TimesheetEntryDecisions.DECLINED)))
        val words = engine.textConstant("TIMESHEET_COUNTER_SIGN_CHANGED_MESSAGE")!!
        assertEquals(ManagerSaveOutcome.Refused(words), save(pat, person, id, start, end, day, ManagerAction.SignOff("cGF0"), shownSignature = "2026-10-15T08:00:00.000Z"))
        assertNull(fields(sam, id)["managerSignedAt"])
    }

    /** The security rules themselves: a line manager who is not this person's writes nothing. */
    @Test fun anotherLineManagersSignOffIsRefusedByTheSecurityRules() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val (start, end, day) = Triple("2026-09-01", "2026-09-15", "2026-09-03")
        val id = signedSheet(person, start, end, day)
        val approve = ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "EXP-1", TimesheetEntryDecisions.APPROVED)
        assertTrue(save(mo, person, id, start, end, day, approve) is ManagerSaveOutcome.Failed)
        assertNull(fields(sam, id)["extraEntryReviews"])
    }

    private val tenHourDay = Json.parseToJsonElement(
        """{"countryCode":"GB","payrollTimePolicy":{"standardDayStart":"07:00","standardDayEnd":"16:00","unpaidBreakMinutes":30,"breakWindowStart":"12:00",
            "breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"weekendMultiplier":2}}""",
    ).jsonObject

    /** Sam's stored booking on [day], 07:00–19:00, as the apps store one. Its path. */
    private fun storedBooking(day: String): String {
        rig().seed("organizations/${rig().org}/bookings", "b-$day", rigObj(
            "operativeId" to sam.uid, "projectId" to "p1", "date" to mapOf("__seconds" to Instant.parse("${day}T00:00:00Z").epochSecond),
            "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:00", "workEndTime" to "19:00", "status" to "Confirmed",
        ))
        return "organizations/${rig().org}/bookings/b-$day"
    }

    /** [who] presses ✕ on [lineId] and agrees. */
    private suspend fun remove(who: WriterRulesRig.Person, request: ManagerSheetRequest, lineId: String, day: String): ManagerSaveOutcome {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val remover = ManagerBookingRemover(engine, rig().writer(who.db), OfflineGate(engine), MutableStateFlow(true), ReplaySessionContext(), scope)
        val line = ManagerLabourLine(lineId, day, "J-1 · Station Rd", "", "", false, false, "", "", null, canApprove = true, canRemoveBooking = true)
        return when (val asked = remover.ask(rig().session(who), request, line)) {
            is BookingRemovalAsked.No -> asked.outcome
            is BookingRemovalAsked.Ask -> remover.remove(rig().session(who), request, asked.removal)
        }
    }

    /** RULEBOOK §8 1.72.0, 1.74.0: ✕ changes the booking and records it on the sheet, and the sheet stays with the line manager. */
    @Test fun theLineManagerRemovesOvertimeThenTheWholeBooking() = runBlocking<Unit> {
        rig()
        val person = samUser()
        val (start, end, day) = Triple("2026-11-16", "2026-11-30", "2026-11-23")
        val inputs = inputs(person, day, "19:00", tenHourDay)
        val id = signedSheet(person, start, end, day, inputs)
        val booking = storedBooking(day)
        val request = ManagerSheetRequest(id, sam.uid, listOf(sam.uid), start, end, inputs, SheetReviewer(reviewer = true, subjectSelfSigned = false), shown(id))
        val updated = ManagerSaveOutcome.BookingChanged(engine.textConstant("TIMESHEET_REVIEW_BOOKING_UPDATED_MESSAGE")!!)
        val key = "bookings__b-$day"
        suspend fun edit() = (fields(sam, id)["reviewerBookingEdits"] as Map<*, *>)[key] as Map<*, *>

        // Somebody else's line manager is refused by the security rules, in the rulebook's words.
        assertEquals(ManagerSaveOutcome.Refused(engine.textConstant("TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE")!!), remove(mo, request, "op-b-$day-ot", day))
        assertEquals("19:00", pat.db.document(booking).get().await().getString("workEndTime"))

        assertEquals(updated, remove(pat, request, "op-b-$day-ot", day))
        val trimmed = pat.db.document(booking).get().await()
        assertEquals(listOf("07:00", "16:00", pat.uid, "android"), listOf("workStartTime", "workEndTime", "updatedBy", "updatedFrom").map(trimmed::getString))
        assertEquals(listOf<Any?>(false, pat.uid), listOf(edit()["deleted"], edit()["editedBy"]))
        assertTrue(edit()["editedAt"] is Timestamp)

        // The page now shows the shorter day; then the booking goes.
        val shorter = request.copy(inputs = inputs(person, day, "16:00", tenHourDay))
        assertEquals(updated, remove(pat, shorter, "op-b-$day-normal", day))
        assertFalse(pat.db.document(booking).get().await().exists())
        assertEquals(pat.uid, rig().stored(pat.db, "organizations/${rig().org}/deletedBookings/b-$day")!!.text("deletedBy"))
        val before = edit()["before"] as Map<*, *>
        assertEquals(listOf<Any?>(true, sam.uid, "p1", "19:00"), listOf(edit()["deleted"], before["operativeId"], before["projectId"], before["workEndTime"]))
        assertTrue("its day is a time, not a map", before["date"] is Timestamp)
    }

    /** What is stored as the seed takes it: every stored time (`{ seconds, nanoseconds }`) as a time again, whole seconds. */
    private fun asSeed(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> if (value.keys == setOf("seconds", "nanoseconds")) JsonObject(mapOf("__seconds" to value.getValue("seconds"))) else JsonObject(value.mapValues { asSeed(it.value) })
        is JsonArray -> JsonArray(value.map(::asSeed))
        is JsonPrimitive, JsonNull -> value
    }
}
