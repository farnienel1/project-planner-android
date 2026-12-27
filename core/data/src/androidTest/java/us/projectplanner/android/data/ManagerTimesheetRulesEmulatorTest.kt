package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.AfterClass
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
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.rulebook.TimesheetCorrection
import us.projectplanner.android.rulebook.notificationDocumentId
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.platformConfigAppPath
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetReviewerCancelChangesConfirmMessage
import us.projectplanner.android.rulebook.timesheetRevisionCancelOutcome
import us.projectplanner.android.rulebook.timesheetSignedNotices
import java.time.Instant

/**
 * A line manager opening, deciding on and signing off somebody's timesheet, whole, against **web's real security rules** on
 * the Firebase emulator (owner answer Q7: web's `firestore.rules` read in place, never copied): the page as the app's own
 * listeners read it ([PayData] over [FirestorePlannedListener]), the app's own [ManagerTimesheetSaver],
 * [ManagerBookingEditor] and [TimesheetSignedNotifier] and the real rulebook, over a sheet the person signed with the app's
 * own [OwnTimesheetSaver] from their own page. The company's `enforcedReads`, `privatePay` and `operativeOwnLeave` switches
 * are all on: Pat is a manager and no admin, Sam an operative with an older login, whose pay is on his pay profile alone.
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
        private val documents = mutableMapOf<String, JsonObject>()
        private lateinit var sam: WriterRulesRig.Person

        /** Sam's line manager. */
        private lateinit var pat: WriterRulesRig.Person

        /** Sam's other line manager. */
        private lateinit var kim: WriterRulesRig.Person

        /** A line manager of nobody here. */
        private lateinit var mo: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("mgrsign")
                r.organisation()
                // The switches as the company has them on, for this test's own organisation.
                r.seed("platformConfig", "app", rigObj(*listOf("enforcedReads", "privatePay", "operativeOwnLeave").map { "${it}OrganizationIds" to listOf(r.org) }.toTypedArray()))
                pat = r.person("pat", "manager")
                kim = r.person("kim", "manager")
                mo = r.person("mo", "manager")
                sam = r.person("sam", "operative")
                documents += listOf(pat, kim, mo).associate { it.uid to it.document }
                documents[sam.uid] = JsonObject(sam.document + rigObj(
                    "assignedManagerUserId" to pat.uid, "assignedManagerUserIds" to listOf(pat.uid, kim.uid), "formerUserIds" to listOf("old-${sam.uid}"),
                ))
                r.seed("users", sam.uid, documents.getValue(sam.uid))
                // Self-employed at £255 a day, said on the pay profile alone.
                r.seed("organizations/${r.org}/payProfiles", sam.uid, rigObj("userId" to sam.uid, "employmentType" to "self_employed", "payBasis" to "day", "dayRate" to 255))
                r.seed("organizations/${r.org}/projects", "p1", rigObj("jobNumber" to "J-1", "siteName" to "Station Rd", "isLive" to true))
                rig = r
            }
        }

        /** The switches are one document for every company of the emulator: leave it as the other classes expect it. */
        @AfterClass @JvmStatic
        fun switchOff() {
            rig?.seed("platformConfig", "app", JsonObject(emptyMap()))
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

    private class Period(val start: String, val end: String, val day: String)

    private suspend fun session(who: WriterRulesRig.Person): Session {
        val document = documents.getValue(who.uid)
        val user = engine.parseUserDocument(who.uid, document, null, WriterRulesRig.ZONE)!!
        return rig().session(who).copy(permissionLevel = engine.permissionLevelOf(user)!!, user = user, userDocument = document)
    }

    private suspend fun roster(): List<JsonObject> =
        engine.parseUsers(documents.map { (id, document) -> StoredDocument(id, document) }, null, WriterRulesRig.ZONE)!!

    /** Sam's sheet as [who]'s app opens it: the first page, all of it from the server, that [take] takes something from. */
    private suspend fun <T : Any> opens(who: WriterRulesRig.Person, id: String, period: Period, take: (SheetDetail) -> T?): T {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val session = session(who)
            val listener = FirestorePlannedListener(who.db)
            val path = engine.platformConfigAppPath()!!
            val config = PlatformConfigRepository(who.db)
            val org = OrganizationData(engine, listener, session, config.config(path), flowOf(listOf(period.start)), scope)
            val pay = PayData(engine, org, listener, session, scope, platformConfig = config.configSnapshots(path))
            var last: PayLoad<SheetDetail>? = null
            val taken = withTimeoutOrNull(60_000) {
                pay.sheet(id, sam.uid, period.start, period.end).mapNotNull { last = it; (it as? PayLoad.Ready)?.takeIf { page -> !page.offline }?.value?.let(take) }.firstOrNull()
            }
            assertNotNull("${who.key} opens $id: $last", taken)
            return taken!!
        } finally {
            scope.cancel()
        }
    }

    /** Pat's page once Sam's bookings and pay are read and [ok] holds. */
    private suspend fun patReviews(id: String, period: Period, ok: (ManagerSheet) -> Boolean = { true }): ManagerSheet =
        opens(pat, id, period) { page -> page.manager?.takeIf { it.wait == null && it.canReview && ok(it) } }

    private fun path(id: String) = "organizations/${rig().org}/settings/$id"
    private suspend fun fields(who: WriterRulesRig.Person, id: String): Map<String, Any?> = who.db.document(path(id)).get().await().data!!

    /** A stored booking of [person] on [day], 07:30 to [end] (a full day without one), made and last changed at [written]. Its path. */
    private fun booked(id: String, person: String, day: String, end: String? = null, job: String = "p1", written: String? = null): String {
        val times = written?.let { mapOf("__seconds" to Instant.parse(it).epochSecond) }
        rig().seed("organizations/${rig().org}/bookings", id, JsonObject((if (times == null) JsonObject(emptyMap()) else rigObj("createdAt" to times, "updatedAt" to times)) + rigObj(
            "operativeId" to person, "projectId" to job, "date" to mapOf("__seconds" to Instant.parse("${day}T00:00:00Z").epochSecond),
            "timeSlot" to if (end == null) "FULL DAY" else "CUSTOM_HOURS", "workStartTime" to end?.let { "07:30" }, "workEndTime" to end, "status" to "Confirmed",
        )))
        return "organizations/${rig().org}/bookings/$id"
    }

    /** Sam's sheet for [period], one day booked in it and an expense on it, signed by Sam from his own page. Its document id. */
    private suspend fun signedSheet(period: Period, end: String? = null, more: () -> Unit = {}): String {
        val id = engine.timesheetDocumentId(sam.uid, period.start, WriterRulesRig.ZONE)!!
        booked("b-${period.day}", sam.uid, period.day, end)
        more()
        rig().seed("organizations/${rig().org}/settings", id, rigObj(
            "userId" to sam.uid, "weekStartKey" to period.start, "weekEndKey" to period.end, "priceWorkEntries" to emptyList<Any>(), "expenseEntries" to listOf(expense("EXP-1", period.day)),
        ))
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val saver = OwnTimesheetSaver(engine, rig().writer(sam.db), OfflineGate(engine), MutableStateFlow(true), scope)
        val page = opens(sam, id, period) { (it.signing?.offer as? SignOffer.Open)?.page }
        assertEquals(SignOutcome.Signed, saver.sign(session(sam), page.request, page.shown, "c2Ft"))
        return id
    }

    /**
     * An entry as the apps store one (the contract's EXP-1), its receipt in Sam's own folder: the rulebook leaves out a file
     * in anybody else's, and an entry whose files changed waits for a decision again.
     */
    private fun expense(id: String, day: String, vararg extra: Pair<String, Any?>) = JsonObject(rigObj(
        "id" to id, "title" to "Parking", "details" to "Site visit", "jobNumber" to "", "date" to mapOf("__seconds" to Instant.parse("${day}T12:00:00Z").epochSecond),
        "amount" to 12.5, "receiptName" to "", "managerDecision" to "pending", "managerRevisedAmount" to null,
        "evidence" to listOf(mapOf("path" to "organizations/${rig().org}/payeClaims/${sam.uid}/u1_1.jpg", "name" to "u1_1.jpg", "kind" to "photo", "contentType" to "image/jpeg")),
    ) + rigObj(*extra))

    /** The stored sheet with [extra] on it, as another app would have left it. */
    private suspend fun change(id: String, vararg extra: Pair<String, JsonElement>) =
        rig().seed("organizations/${rig().org}/settings", id, JsonObject((asSeed(rig().stored(sam.db, path(id))!!) as JsonObject) + mapOf(*extra)))

    /** The sheet as a page that has loaded it shows it: what is stored now. */
    private suspend fun loaded(id: String, owners: List<String>): JsonObject =
        engine.timesheetLoadedSheet(rig().stored(sam.db, path(id))!!, id, WriterRulesRig.ZONE, owners, System.currentTimeMillis())!!

    /** [save] from a page that shows the last save by now, as the next press on it waits to ([ManagerSheetRequest.shown]). */
    private suspend fun save(who: WriterRulesRig.Person, request: ManagerSheetRequest, action: ManagerAction): ManagerSaveOutcome =
        saveFrom(who, request.copy(shown = loaded(request.documentId, request.ownerUserIds)), action)

    /** [who] saves [action] from the page of [request] as the app does; the notice has been sent (or refused) by the time this returns. */
    private suspend fun saveFrom(who: WriterRulesRig.Person, request: ManagerSheetRequest, action: ManagerAction): ManagerSaveOutcome {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val rosters = NoticeRosterSource { roster() }
        val writer = rig().writer(who.db)
        val rows = BookingLeaveNotices(engine, writer, FirestoreDocumentReader(who.db), rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
        val saver = ManagerTimesheetSaver(engine, writer, OfflineGate(engine), MutableStateFlow(true), scope, TimesheetSignedNotifier(engine, rosters, rows, scope))
        val outcome = saver.save(session(who), request, action)
        scope.coroutineContext.job.children.toList().joinAll()
        return outcome
    }

    /** The whole review: an amount changed, a day approved, then the signature, each a partial write the rules allow. */
    @Test fun aLineManagerDecidesAndSignsOffAsWebsRulesAllow() = runBlocking<Unit> {
        rig()
        val period = Period("2026-12-01", "2026-12-15", "2026-12-02")
        // One day was booked under the login Sam had before: it is his, on his page and on Pat's.
        val id = signedSheet(period) { booked("b-old", "old-${sam.uid}", "2026-12-03") }
        // The expense changed after somebody reviewed it, so it waits for a decision again.
        change(id, "extraEntryReviews" to rigObj("EXP-1" to mapOf("decision" to "approved", "revisedAmount" to null, "reviewedAmount" to 5, "reviewedByUserId" to pat.uid)))
        val before = fields(sam, id)

        val page = patReviews(id, period) { it.lines.size == 2 }
        assertEquals(listOf("op-b-2026-12-02-normal", "op-b-old-normal"), page.lines.map { it.id })
        assertEquals(listOf("J-1 · Station Rd", "J-1 · Station Rd"), page.lines.map { it.title })
        assertEquals("his day rate, from the pay profile Pat may read", listOf("£255.00", "£255.00", "£510.00"), page.lines.map { it.amount } + page.totals!!.labour)
        assertEquals(ManagerSignOff.Open(again = false, enabled = true, decisionsPending = true), page.signOff)
        suspend fun act(action: ManagerAction) = save(pat, page.request, action)

        assertEquals("the expense waits", ManagerSaveOutcome.DecisionsPending, act(ManagerAction.SignOff("cGF0")))
        assertEquals(ManagerSaveOutcome.Saved, act(ManagerAction.Amount(TimesheetAmountEditLists.EXPENSES, "EXP-1", "10")))
        assertEquals(ManagerSaveOutcome.Saved, act(ManagerAction.ApproveLine("op-b-2026-12-02-normal")))
        val decided = fields(pat, id)
        assertNull(decided["managerSignedAt"])
        val review = (decided["extraEntryReviews"] as Map<*, *>)["EXP-1"] as Map<*, *>
        assertEquals(listOf("edited", pat.uid), listOf(review["decision"], review["reviewedByUserId"]))
        assertEquals("approved", ((decided["payrollLineReviews"] as Map<*, *>)["op-b-2026-12-02-normal"] as Map<*, *>)["decision"])

        assertEquals(ManagerSaveOutcome.Saved, act(ManagerAction.SignOff("cGF0")))
        val saved = fields(sam, id)
        assertTrue("times, not numbers", saved["managerSignedAt"] is Timestamp && saved["approvedAt"] is Timestamp && saved["updatedAt"] is Timestamp)
        assertEquals(listOf("Pat Tester", pat.uid, "cGF0", "Pat Tester", pat.uid, "android"),
            listOf("managerSignedByName", "managerSignedByUserId", "managerSignatureImageBase64", "approvedByName", "updatedBy", "updatedFrom").map(saved::get))
        for (theirs in listOf("operativeSignedAt", "operativeSignedByName", "operativeSignatureImageBase64", "operativeSignedBookings", "operativeSignedBookingsAt", "userId")) {
            assertEquals(theirs, before[theirs], saved[theirs])
        }
        val copy = rig().stored(sam.db, path(id))!!.getValue("weeklyReportOverride").jsonObject
        fun paid(list: String) = copy.getValue(list).jsonArray.map { (it.jsonObject.getValue("amount") as JsonPrimitive).doubleOrNull }
        assertEquals(listOf<Double?>(255.0, 255.0), paid("lines"))
        assertEquals("the amount agreed", listOf<Double?>(10.0), paid("expenses"))
        // Sam is told, and Kim, his other line manager, in the rows the rulebook names for this signature: the security rules took them.
        val signedAt = (saved["managerSignedAt"] as Timestamp).toDate().time
        val people = roster()
        fun one(who: WriterRulesRig.Person) = people.first { it.text("id") == who.uid }
        val (row, others) = engine.timesheetSignedNotices(
            subject = one(sam), signer = one(pat), signedByName = "Pat Tester",
            periodStartDayKey = period.start, periodEndDayKey = period.end, timeZone = WriterRulesRig.ZONE, revision = 0, signedAtMs = signedAt,
            changedByReviewer = false, payChanged = false, roster = people,
        )!!.let { it.first() to it.drop(1) }
        assertEquals("not Mo, who is no line manager of his", listOf(kim.uid), others.map { it.text("userId") })
        val kims = rig().stored(kim.db, "organizations/${rig().org}/notifications/${others.single().text("id")}")
        assertNotNull("the notice is in Kim's inbox", kims)
        assertEquals(
            listOf("line_manager_peer_update", others.single().text("message"), kim.uid, sam.uid, pat.uid),
            listOf("type", "message", "userId", "deepLinkUserId", "actorUserId").map { kims!!.text(it) },
        )
        val told = rig().stored(sam.db, "organizations/${rig().org}/notifications/${row.text("id")}")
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
        val period = Period("2026-11-01", "2026-11-15", "2026-11-03")
        val id = signedSheet(period)
        val request = patReviews(id, period).request
        assertEquals(ManagerSaveOutcome.Saved, save(pat, request, ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "EXP-1", TimesheetEntryDecisions.APPROVED)))
        assertEquals(ManagerSaveOutcome.Saved, save(pat, request, ManagerAction.SignOff("cGF0")))
        // Sam adds another expense after the sign-off.
        change(id, "lateExtras" to JsonArray(listOf(expense("EXP-2", period.day, "kind" to "expense", "title" to "Tolls", "amount" to 4))))
        val signedOff = fields(sam, id)

        val late = opens(pat, id, period) { page -> page.manager?.takeIf { it.wait == null && it.lateExtras.any { extra -> extra.reviewable } } }
        assertEquals("one signature is enough", ManagerSignOff.None, late.signOff)
        assertEquals(ManagerSaveOutcome.Saved, save(pat, late.request, ManagerAction.Decide(TimesheetAmountEditLists.LATE_EXTRAS, "EXP-2", TimesheetEntryDecisions.APPROVED)))
        val saved = fields(sam, id)
        for (signature in listOf("managerSignedAt", "managerSignatureImageBase64", "operativeSignedAt", "operativeSignatureImageBase64")) assertEquals(signature, signedOff[signature], saved[signature])
        val expenses = rig().stored(sam.db, path(id))!!.getValue("weeklyReportOverride").jsonObject.getValue("expenses").jsonArray.map { it.jsonObject }
        assertEquals(listOf<Pair<String?, Double?>>("EXP-1" to 12.5, "EXP-2" to 4.0), expenses.map { it.text("id") to (it["amount"] as JsonPrimitive).doubleOrNull })
    }

    /**
     * Known issue #885 (RULEBOOK §8 1.43.0): an old sheet, signed off before its bookings had loaded, so its signed copy holds no
     * labour. Sam's page and Pat's show the live labour, and Pat's visit saves the copy built again, both signatures as they were.
     */
    @Test fun aSignedCopyWithoutItsLabourIsBuiltAgainByTheReviewersVisit() = runBlocking<Unit> {
        rig()
        val period = Period("2026-01-16", "2026-01-31", "2026-01-20")
        val id = signedSheet(period) { booked("b-${period.day}", sam.uid, period.day, written = "2026-01-05T08:00:00Z") }
        val request = patReviews(id, period).request
        assertEquals(ManagerSaveOutcome.Saved, save(pat, request, decide("EXP-1", TimesheetEntryDecisions.APPROVED)))
        assertEquals(ManagerSaveOutcome.Saved, save(pat, request, ManagerAction.SignOff("cGF0")))
        val signedCopy = (asSeed(rig().stored(sam.db, path(id))!!) as JsonObject).getValue("weeklyReportOverride").jsonObject
        change(id, "weeklyReportOverride" to JsonObject(signedCopy + ("lines" to JsonArray(emptyList()))))
        val before = fields(sam, id)

        val own = opens(sam, id, period) { page -> page.takeIf { (it.labour as? SheetLabour.Ready)?.copyBeingRebuilt == true } }
        assertEquals("£255.00", (own.labour as SheetLabour.Ready).totals.labour)
        assertNull("his line manager's visit saves it", own.signing!!.rebuild)
        val page = opens(pat, id, period) { page -> page.manager?.takeIf { it.wait == null && it.rebuildsSignedCopy } }
        assertEquals(listOf("£255.00", "£12.50", "£267.50"), page.totals!!.run { listOf(labour, expenses, total) })
        assertEquals("nothing to sign again", ManagerSignOff.Done, page.signOff)

        assertEquals(ManagerSaveOutcome.Saved, saveFrom(pat, page.request, ManagerAction.RebuildSignedCopy))
        val saved = fields(sam, id)
        val copy = rig().stored(sam.db, path(id))!!.getValue("weeklyReportOverride").jsonObject
        fun paid(list: String) = copy.getValue(list).jsonArray.map { (it.jsonObject.getValue("amount") as JsonPrimitive).doubleOrNull }
        assertEquals("the labour, and the money as signed", listOf(listOf<Double?>(255.0), listOf<Double?>(12.5)), listOf(paid("lines"), paid("expenses")))
        for (kept in listOf("managerSignedAt", "managerSignatureImageBase64", "approvedAt", "operativeSignedAt", "operativeSignatureImageBase64", "operativeSignedBookings", "expenseEntries")) {
            assertEquals(kept, before[kept], saved[kept])
        }
        for (kept in listOf("approvedAt", "approvedByName")) assertEquals(kept, (before["weeklyReportOverride"] as Map<*, *>)[kept], (saved["weeklyReportOverride"] as Map<*, *>)[kept])
        assertEquals("once is enough", ManagerSaveOutcome.AlreadySaved, saveFrom(pat, page.request, ManagerAction.RebuildSignedCopy))
    }

    /** The person signed again after the page was drawn: the rulebook refuses the sign-off, in its own words. */
    @Test fun aSignatureThePageDidNotShowIsNotCounterSigned() = runBlocking<Unit> {
        rig()
        val period = Period("2026-10-01", "2026-10-15", "2026-10-06")
        val id = signedSheet(period)
        val request = patReviews(id, period).request
        val words = engine.textConstant("TIMESHEET_COUNTER_SIGN_CHANGED_MESSAGE")!!
        val earlier = JsonObject(request.shown + ("operativeSignedAt" to JsonPrimitive("2026-10-15T08:00:00.000Z")))
        assertEquals(ManagerSaveOutcome.Changed(words), saveFrom(pat, request.copy(shown = earlier), ManagerAction.SignOff("cGF0")))
        assertNull(fields(sam, id)["managerSignedAt"])
    }

    /** The stored expenses, as another app would write them back. */
    private suspend fun expenses(id: String): List<JsonElement> = (asSeed(rig().stored(sam.db, path(id))!!) as JsonObject).getValue("expenseEntries").jsonArray

    /** The expense [entryId] as it is stored now. */
    private suspend fun storedExpense(id: String, entryId: String): Map<*, *> =
        (fields(sam, id)["expenseEntries"] as List<*>).map { it as Map<*, *> }.single { it["id"] == entryId }

    private fun decide(entryId: String, decision: String) = ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, entryId, decision)

    /**
     * RULEBOOK §8 1.171.0 (P763, known issues #641 (5), #152 (9)): an expense added and approved on another device after this
     * page opened is not on it, so its signature would leave it out of what is paid. Nothing is signed until the page shows it.
     */
    @Test fun anExpenseAddedSinceThePageOpenedIsNotSignedOff() = runBlocking<Unit> {
        rig()
        val period = Period("2026-05-16", "2026-05-31", "2026-05-19")
        val id = signedSheet(period)
        assertEquals(ManagerSaveOutcome.Saved, save(pat, patReviews(id, period).request, decide("EXP-1", TimesheetEntryDecisions.APPROVED)))
        val opened = patReviews(id, period) { it.signOff == ManagerSignOff.Open(again = false, enabled = true, decisionsPending = false) }.request
        change(id, "expenseEntries" to JsonArray(expenses(id) + expense("EXP-2", period.day, "title" to "Tolls", "amount" to 4)))
        assertEquals(ManagerSaveOutcome.Saved, save(pat, opened, decide("EXP-2", TimesheetEntryDecisions.APPROVED)))

        assertEquals(ManagerSaveOutcome.Changed(engine.textConstant("TIMESHEET_SIGN_CHANGED_MESSAGE")!!), saveFrom(pat, opened, ManagerAction.SignOff("cGF0")))
        assertNull(fields(sam, id)["managerSignedAt"])
        assertNull(fields(sam, id)["weeklyReportOverride"])

        val now = patReviews(id, period) { it.signOff == ManagerSignOff.Open(again = false, enabled = true, decisionsPending = false) }.request
        assertEquals(ManagerSaveOutcome.Saved, saveFrom(pat, now, ManagerAction.SignOff("cGF0")))
        val paid = rig().stored(sam.db, path(id))!!.getValue("weeklyReportOverride").jsonObject.getValue("expenses").jsonArray.map { it.jsonObject.text("id") }
        assertEquals(listOf("EXP-1", "EXP-2"), paid.map { it!! }.sorted())
    }

    /** RULEBOOK §8 1.171.0: the second of two reviewers, whose page is older, leaves the first one's decision as it is. */
    @Test fun aSecondReviewersOlderPageDoesNotApproveAgain() = runBlocking<Unit> {
        rig()
        val period = Period("2026-04-01", "2026-04-15", "2026-04-07")
        val id = signedSheet(period)
        val older = patReviews(id, period).request
        assertEquals(ManagerSaveOutcome.Saved, save(pat, older, decide("EXP-1", TimesheetEntryDecisions.DECLINED)))
        val declined = fields(sam, id)

        assertEquals(ManagerSaveOutcome.Saved, saveFrom(pat, older, ManagerAction.ApproveLine("op-b-2026-04-07-normal")))
        val saved = fields(sam, id)
        assertEquals("approved", ((saved["payrollLineReviews"] as Map<*, *>)["op-b-2026-04-07-normal"] as Map<*, *>)["decision"])
        for (field in listOf("extraEntryReviews", "expenseEntries")) assertEquals(field, declined[field], saved[field])
        assertEquals("declined", ((saved["extraEntryReviews"] as Map<*, *>)["EXP-1"] as Map<*, *>)["decision"])
    }

    /** RULEBOOK §8 1.171.0: a new amount decided on £12.50 the person has made £80 since: their £80 stays, and it waits to be decided. */
    @Test fun aNewAmountOnAChangedAmountWaits() = runBlocking<Unit> {
        rig()
        val period = Period("2026-04-16", "2026-04-30", "2026-04-21")
        val id = signedSheet(period)
        val older = patReviews(id, period).request
        change(id, "expenseEntries" to JsonArray(listOf(expense("EXP-1", period.day, "amount" to 80))))

        assertEquals(ManagerSaveOutcome.Saved, saveFrom(pat, older, ManagerAction.Amount(TimesheetAmountEditLists.EXPENSES, "EXP-1", "10")))
        val stored = storedExpense(id, "EXP-1")
        assertEquals(80.0, (stored["amount"] as Number).toDouble(), 0.0)
        assertEquals("pending" to null, stored["managerDecision"] to stored["managerRevisedAmount"])
        val again = patReviews(id, period) { it.signOff == ManagerSignOff.Open(again = false, enabled = true, decisionsPending = true) }
        assertEquals(ManagerSaveOutcome.DecisionsPending, saveFrom(pat, again.request, ManagerAction.SignOff("cGF0")))
    }

    /** RULEBOOK §8 1.171.0: failed before, when the reviewer's whole list went over the entry the person was adding. */
    @Test fun aDeclineWhileThePersonAddsAnEntryKeepsBoth() = runBlocking<Unit> {
        rig()
        val period = Period("2026-03-01", "2026-03-15", "2026-03-03")
        val id = signedSheet(period)
        val older = patReviews(id, period).request
        change(id, "expenseEntries" to JsonArray(expenses(id) + expense("EXP-2", period.day, "title" to "Tolls", "amount" to 4)))
        val added = storedExpense(id, "EXP-2")

        assertEquals(ManagerSaveOutcome.Saved, saveFrom(pat, older, decide("EXP-1", TimesheetEntryDecisions.DECLINED)))
        assertEquals("declined", storedExpense(id, "EXP-1")["managerDecision"])
        assertEquals("exactly as it was stored, its day a time", added, storedExpense(id, "EXP-2"))
        assertTrue(added["date"] is Timestamp)
        assertFalse("nobody has decided on it", "EXP-2" in (fields(sam, id)["extraEntryReviews"] as Map<*, *>).keys)
    }

    /** The page without the labour ([TimesheetEntryReviewer], [TimesheetEntryAmountEditor]): the same plan, and what is added meanwhile stays. */
    @Test fun aPageWithoutTheLabourDecidesThroughTheSamePlan() = runBlocking<Unit> {
        rig()
        val period = Period("2026-05-01", "2026-05-15", "2026-05-05")
        val id = signedSheet(period)
        val page = patReviews(id, period).request
        val request = EntryReviewRequest(id, page.personId, page.ownerUserIds, page.startDayKey, page.endDayKey, page.who, page.shown)
        change(id, "expenseEntries" to JsonArray(expenses(id) + expense("EXP-2", period.day, "title" to "Tolls", "amount" to 4)))
        val writer = rig().writer(pat.db)
        val gate = OfflineGate(engine)
        val online = MutableStateFlow(true)
        suspend fun decline() = TimesheetEntryReviewer(engine, writer, gate, online).decide(session(pat), request, TimesheetEntryKinds.EXPENSE, "EXP-1", TimesheetEntryDecisions.DECLINED)

        // Signed with its bookings: whether they changed since can't be told without the labour, so nothing is decided here (known issue #152).
        assertEquals(EntryReviewOutcome.NoLongerDecidable, decline())
        assertEquals("pending", storedExpense(id, "EXP-1")["managerDecision"])
        // Signed on an app from before 1.47.0, which kept no bookings.
        rig().seed("organizations/${rig().org}/settings", id, JsonObject((asSeed(rig().stored(sam.db, path(id))!!) as JsonObject) - "operativeSignedBookings"))
        assertEquals(EntryReviewOutcome.Saved, decline())
        assertEquals("declined", storedExpense(id, "EXP-1")["managerDecision"])
        assertEquals("pending", storedExpense(id, "EXP-2")["managerDecision"])
        val next = request.copy(shown = loaded(id, page.ownerUserIds))
        assertEquals(AmountEditOutcome.Saved, TimesheetEntryAmountEditor(engine, writer, gate, online).edit(session(pat), next, TimesheetEntryKinds.EXPENSE, "EXP-2", "3"))
        val review = (fields(sam, id)["extraEntryReviews"] as Map<*, *>)["EXP-2"] as Map<*, *>
        assertEquals(listOf<Any?>("edited", 3.0, pat.uid), listOf(review["decision"], (review["revisedAmount"] as Number).toDouble(), review["reviewedByUserId"]))
        assertEquals(4.0, (storedExpense(id, "EXP-2")["amount"] as Number).toDouble(), 0.0)
    }

    /** The security rules themselves: a line manager who is not this person's writes nothing, and their page offers nothing. */
    @Test fun anotherLineManagersDecisionIsRefusedByTheSecurityRules() = runBlocking<Unit> {
        rig()
        val period = Period("2026-09-01", "2026-09-15", "2026-09-03")
        val id = signedSheet(period)
        val request = patReviews(id, period).request
        assertTrue(save(mo, request, ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "EXP-1", TimesheetEntryDecisions.APPROVED)) is ManagerSaveOutcome.Failed)
        assertNull(fields(sam, id)["extraEntryReviews"])
    }

    /** [who] presses ✕ on [line] and agrees. */
    private suspend fun remove(who: WriterRulesRig.Person, request: ManagerSheetRequest, line: ManagerLabourLine): ManagerSaveOutcome {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val remover = ManagerBookingEditor(engine, rig().writer(who.db), OfflineGate(engine), MutableStateFlow(true), ReplaySessionContext(), scope)
        return when (val asked = remover.ask(session(who), request, line)) {
            is BookingRemovalAsked.No -> asked.outcome
            is BookingRemovalAsked.Ask -> remover.remove(session(who), request, asked.removal)
        }
    }

    /** RULEBOOK §8 1.72.0, 1.74.0: ✕ changes the booking and records it on the sheet, and the sheet stays with the line manager. */
    @Test fun theLineManagerRemovesOvertimeThenTheWholeBooking() = runBlocking<Unit> {
        rig()
        val period = Period("2026-11-16", "2026-11-30", "2026-11-23")
        val id = signedSheet(period, end = "19:00")
        val booking = "organizations/${rig().org}/bookings/b-2026-11-23"
        val updated = ManagerSaveOutcome.BookingChanged(engine.textConstant("TIMESHEET_REVIEW_BOOKING_UPDATED_MESSAGE")!!)
        suspend fun edit() = (fields(sam, id)["reviewerBookingEdits"] as Map<*, *>)["bookings__b-2026-11-23"] as Map<*, *>
        val page = patReviews(id, period) { it.lines.size == 2 }
        val overtime = page.lines.single { it.id == "op-b-2026-11-23-ot" }

        // Somebody else's line manager is refused by the security rules, in the rulebook's words.
        assertEquals(ManagerSaveOutcome.Refused(engine.textConstant("TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE")!!), remove(mo, page.request, overtime))
        assertEquals("19:00", pat.db.document(booking).get().await().getString("workEndTime"))

        assertEquals(updated, remove(pat, page.request, overtime))
        val trimmed = pat.db.document(booking).get().await()
        assertEquals(listOf("07:30", "16:00", pat.uid, "android"), listOf("workStartTime", "workEndTime", "updatedBy", "updatedFrom").map(trimmed::getString))
        assertEquals(listOf<Any?>(false, pat.uid), listOf(edit()["deleted"], edit()["editedBy"]))
        assertTrue(edit()["editedAt"] is Timestamp)

        // The page now shows the shorter day, still Pat's to review; then the booking goes.
        val shorter = patReviews(id, period) { it.lines.size == 1 }
        assertEquals(updated, remove(pat, shorter.request, shorter.lines.single()))
        assertFalse(pat.db.document(booking).get().await().exists())
        assertEquals(pat.uid, rig().stored(pat.db, "organizations/${rig().org}/deletedBookings/b-2026-11-23")!!.text("deletedBy"))
        val before = edit()["before"] as Map<*, *>
        assertEquals(listOf<Any?>(true, sam.uid, "p1", "19:00"), listOf(edit()["deleted"], before["operativeId"], before["projectId"], before["workEndTime"]))
        assertTrue("its day is a time, not a map", before["date"] is Timestamp)
    }

    private suspend fun <T> editing(who: WriterRulesRig.Person, work: suspend (ManagerBookingEditor) -> T): T =
        work(ManagerBookingEditor(engine, rig().writer(who.db), OfflineGate(engine), MutableStateFlow(true), ReplaySessionContext(), CoroutineScope(Dispatchers.Default + SupervisorJob())))

    /** [who] presses ⚙ on [line] and saves [typed]. */
    private suspend fun changeHours(who: WriterRulesRig.Person, request: ManagerSheetRequest, line: ManagerLabourLine, typed: HoursTyped): ManagerSaveOutcome = editing(who) { editor ->
        when (val asked = editor.hours(session(who), request, line)) {
            is BookingHoursAsked.No -> asked.outcome
            is BookingHoursAsked.Open -> editor.saveHours(session(who), request, asked.hours, typed)
        }
    }

    /** RULEBOOK §8 1.72.0: ⚙ changes the booking's hours, or from its overtime line its rate, and records it on the sheet. */
    @Test fun theLineManagerChangesABookingsHoursThenItsRate() = runBlocking<Unit> {
        rig()
        val period = Period("2026-10-16", "2026-10-31", "2026-10-21")
        val id = signedSheet(period, end = "19:00")
        val booking = "organizations/${rig().org}/bookings/b-2026-10-21"
        val updated = ManagerSaveOutcome.BookingChanged(engine.textConstant("TIMESHEET_REVIEW_BOOKING_UPDATED_MESSAGE")!!)
        val page = patReviews(id, period) { it.lines.size == 2 }
        val (standard, overtime) = page.lines
        val shorter = HoursTyped("07:30", "18:00", breakRemoved = true, rate = null)

        assertEquals(ManagerSaveOutcome.Refused(engine.textConstant("TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE")!!), changeHours(mo, page.request, standard, shorter))
        val open = editing(pat) { (it.hours(session(pat), page.request, standard) as BookingHoursAsked.Open).hours to it }
        assertEquals(listOf("07:30", "19:00", false, false), open.first.run { listOf(start, end, breakRemoved, overtimeLine) })
        assertEquals("the hours as they are are what the page pays", page.totals!!.labour, open.second.preview(session(pat), open.first, HoursTyped("07:30", "19:00", breakRemoved = false, rate = null))!!.value!!.amount)
        assertEquals("the same hours are not saved again", ManagerSaveOutcome.Saved, changeHours(pat, page.request, standard, HoursTyped("07:30", "19:00", breakRemoved = false, rate = null)))
        assertNull(fields(sam, id)["reviewerBookingEdits"])

        assertEquals(updated, changeHours(pat, page.request, standard, shorter))
        val changed = pat.db.document(booking).get().await()
        assertEquals(listOf<Any?>("CUSTOM_HOURS", "07:30", "18:00", true, pat.uid, "android"), listOf("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved", "updatedBy", "updatedFrom").map(changed::get))
        val edit = (fields(sam, id)["reviewerBookingEdits"] as Map<*, *>)["bookings__b-2026-10-21"] as Map<*, *>
        assertEquals(listOf<Any?>(false, pat.uid, "19:00"), listOf(edit["deleted"], edit["editedBy"], (edit["before"] as Map<*, *>)["workEndTime"]))

        // Still Pat's to review; the rate changes from the overtime line, and the booking keeps its break.
        val again = patReviews(id, period) { fresh -> fresh.lines.any { it.id == overtime.id && it.amount != overtime.amount } }
        assertEquals(updated, changeHours(pat, again.request, again.lines.single { it.id == overtime.id }, HoursTyped("07:30", "18:00", breakRemoved = false, rate = 3.0)))
        val rated = pat.db.document(booking).get().await()
        assertEquals(listOf<Any?>(3.0, true), listOf(rated.getDouble("otMultiplierOverride"), rated.get("isBreakRemoved")))
    }

    /**
     * RULEBOOK §8 1.76.0, 1.90.0: Make changes on a signed-off sheet, then Cancel changes. One booking is changed, one removed
     * and the declined expense given an amount; then the hours, the booking (under a new id) and the decision are back, and the sheet
     * reads as signed off by the signature it had. (The other way round: [aDeclineOrACutThatIsCancelledPaysAgain].) The removed
     * one is on a job Pat manages: web's rules let only the job's manager or an admin make a booking again.
     */
    @Test fun changesMadeAfterSignOffAreCancelledWhole() = runBlocking<Unit> {
        rig()
        val period = Period("2026-08-16", "2026-08-31", "2026-08-18")
        val org = "organizations/${rig().org}"
        rig().seed("$org/projects", "p2", rigObj("jobNumber" to "J-2", "siteName" to "Mill Lane", "isLive" to true, "managerUserIds" to listOf(pat.uid)))
        val id = signedSheet(period, end = "19:00") { booked("b-gone", sam.uid, "2026-08-19", job = "p2") }
        val first = patReviews(id, period) { it.lines.size == 3 }
        assertEquals(ManagerSaveOutcome.Saved, save(pat, first.request, ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "EXP-1", TimesheetEntryDecisions.DECLINED)))
        assertEquals(ManagerSaveOutcome.Saved, save(pat, first.request, ManagerAction.SignOff("cGF0")))
        val signedAt = fields(pat, id)["managerSignedAt"]

        suspend fun done(ok: (ManagerSheet) -> Boolean) = opens(pat, id, period) { page -> page.manager?.takeIf { it.wait == null && ok(it) } }
        val page = done { it.signOff == ManagerSignOff.Done && it.changes == BookingChanges.AFTER_MAKE_CHANGES }
        assertNull("nothing changed yet", page.cancelChanges)
        val changed = page.lines.single { it.id == "op-b-2026-08-18-normal" }
        val gone = page.lines.single { it.id == "op-b-gone-normal" }
        val shorter = HoursTyped("07:30", "17:00", breakRemoved = false, rate = null)
        assertEquals("not before Make changes", ManagerSaveOutcome.NotNow, changeHours(pat, page.request, changed, shorter))
        val making = page.making(page.correction!!.signedOff)
        assertTrue(making.making)
        assertEquals("Make changes has no ✓", ManagerSaveOutcome.NotNow, save(pat, making.request, ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "EXP-1", TimesheetEntryDecisions.APPROVED)))
        assertEquals(ManagerSaveOutcome.Saved, save(pat, making.request, ManagerAction.Amount(TimesheetAmountEditLists.EXPENSES, "EXP-1", "10")))
        assertEquals("edited", ((fields(pat, id)["extraEntryReviews"] as Map<*, *>)["EXP-1"] as Map<*, *>)["decision"])
        val updated = ManagerSaveOutcome.BookingChanged(engine.textConstant("TIMESHEET_REVIEW_BOOKING_UPDATED_MESSAGE")!!)
        val paid = opens(pat, id, period) { sheet -> sheet.manager?.takeIf { it.wait == null && it.cancelChanges != null } }
        assertEquals(updated, changeHours(pat, paid.making(paid.correction?.signedOff).request, changed, shorter))
        val reopened = patReviews(id, period)
        assertEquals(updated, remove(pat, reopened.request, gone))
        assertFalse(pat.db.document("$org/bookings/b-gone").get().await().exists())

        val cancel = done { it.cancelChanges != null && it.lines.none { line -> line.id == gone.id } }
        assertEquals(engine.timesheetReviewerCancelChangesConfirmMessage(3), cancel.cancelChanges!!.question)
        val undo = ReviewerChangesUndo(engine, rig().writer(pat.db), OfflineGate(engine), MutableStateFlow(true), CoroutineScope(Dispatchers.Default + SupervisorJob())) { "b-again" }
        assertEquals(ManagerSaveOutcome.BookingChanged(engine.textConstant("TIMESHEET_REVIEWER_CANCEL_CHANGES_DONE_MESSAGE")!!), undo.cancel(session(pat), cancel.request))

        assertEquals("19:00", pat.db.document("$org/bookings/b-2026-08-18").get().await().getString("workEndTime"))
        val back = pat.db.document("$org/bookings/b-again").get().await()
        assertEquals(listOf<Any?>("b-again", sam.uid, "p2", "b-gone", pat.uid, "android"), listOf("id", "operativeId", "projectId", "restoredFrom", "updatedBy", "updatedFrom").map(back::get))
        assertTrue("its day and its making are times", back.get("date") is Timestamp && back.get("createdAt") is Timestamp)
        val sheet = fields(sam, id)
        assertEquals("the same signature", signedAt, sheet["managerSignedAt"])
        assertEquals("declined", ((sheet["extraEntryReviews"] as Map<*, *>)["EXP-1"] as Map<*, *>)["decision"])
        assertEquals("only the booking made again is remembered", setOf("bookings__b-gone", "bookings__b-again"), (sheet["reviewerBookingEdits"] as Map<*, *>).keys)
        val after = done { it.lines.size == 3 && it.signOff == ManagerSignOff.Done }
        assertEquals(listOf(null, BookingChanges.AFTER_MAKE_CHANGES), listOf(after.cancelChanges, after.changes))
    }

    /**
     * RULEBOOK §8 1.173.0 (P785, known issue #840): an approved expense that Make changes declines, or cuts to £5, pays its £12.50 again
     * once that is cancelled, and nobody has to sign again. Failed before: the entry kept its own £0 or £5, and the lower one counts.
     */
    @Test fun aDeclineOrACutThatIsCancelledPaysAgain() = runBlocking<Unit> {
        rig()
        val period = Period("2026-02-01", "2026-02-15", "2026-02-03")
        val id = signedSheet(period)
        val first = patReviews(id, period).request
        assertEquals(ManagerSaveOutcome.Saved, save(pat, first, decide("EXP-1", TimesheetEntryDecisions.APPROVED)))
        assertEquals(ManagerSaveOutcome.Saved, save(pat, first, ManagerAction.SignOff("cGF0")))
        suspend fun page(ok: (ManagerSheet) -> Boolean) = opens(pat, id, period) { page -> page.manager?.takeIf { it.wait == null && ok(it) } }
        val signedOff = fields(pat, id)
        // An approval is kept in the reviews; the entry itself stays as Sam stored it, and that is what goes back.
        val entry = storedExpense(id, "EXP-1")
        assertEquals("pending" to null, entry["managerDecision"] to entry["managerRevisedAmount"])
        val paid = page { it.signOff == ManagerSignOff.Done }.totals!!

        for (pressed in listOf(decide("EXP-1", TimesheetEntryDecisions.DECLINED), ManagerAction.Amount(TimesheetAmountEditLists.EXPENSES, "EXP-1", "5"))) {
            val open = page { it.signOff == ManagerSignOff.Done && it.cancelChanges == null }
            assertEquals("$pressed", ManagerSaveOutcome.Saved, saveFrom(pat, open.making(open.correction!!.signedOff).request, pressed))
            assertFalse("$pressed", signedOff["expenseEntries"] == fields(pat, id)["expenseEntries"])
            val record = (fields(pat, id)["reviewerBookingEdits"] as Map<*, *>).values.single() as Map<*, *>
            assertEquals("the save keeps what the entry said", mapOf("managerDecision" to "pending", "managerRevisedAmount" to null), record["beforeEntry"])

            val cancel = page { it.cancelChanges != null }
            val undo = ReviewerChangesUndo(engine, rig().writer(pat.db), OfflineGate(engine), MutableStateFlow(true), CoroutineScope(Dispatchers.Default + SupervisorJob()))
            assertEquals(ManagerSaveOutcome.BookingChanged(engine.textConstant("TIMESHEET_REVIEWER_CANCEL_CHANGES_DONE_MESSAGE")!!), undo.cancel(session(pat), cancel.request))
            val back = fields(pat, id)
            for (field in listOf("expenseEntries", "priceWorkEntries", "extraEntryReviews", "managerSignedAt", "weeklyReportOverride")) {
                assertEquals("$pressed: $field", signedOff[field], back[field])
            }
            assertEquals("$pressed", paid, page { it.signOff == ManagerSignOff.Done && it.cancelChanges == null }.totals)
        }
    }

    /** [who]'s revisions as the app makes them; the notice has been sent (or refused) by the time this returns. */
    private suspend fun revising(who: WriterRulesRig.Person, work: suspend (TimesheetRevisions) -> RevisionOutcome): RevisionOutcome {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val rosters = NoticeRosterSource { roster() }
        val writer = rig().writer(who.db)
        val gate = OfflineGate(engine)
        val rows = BookingLeaveNotices(engine, writer, FirestoreDocumentReader(who.db), rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
        val undo = ReviewerChangesUndo(engine, writer, gate, MutableStateFlow(true), scope)
        val outcome = work(TimesheetRevisions(engine, writer, gate, MutableStateFlow(true), scope, undo, TimesheetRevisionNotifier(engine, rosters, rows, scope)))
        scope.coroutineContext.job.children.toList().joinAll()
        return outcome
    }

    /** Sam's sheet for [period] (07:30 to 19:00 on its day), signed by both and exported, and Pat's page of it, which offers a revision. */
    private suspend fun exportedSheet(period: Period): Pair<String, ManagerSheet> {
        val id = signedSheet(period, end = "19:00")
        val request = patReviews(id, period).request
        assertEquals(ManagerSaveOutcome.Saved, save(pat, request, ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "EXP-1", TimesheetEntryDecisions.APPROVED)))
        assertEquals(ManagerSaveOutcome.Saved, save(pat, request, ManagerAction.SignOff("cGF0")))
        fun at(day: String) = JsonObject(mapOf("__seconds" to JsonPrimitive(Instant.parse("${day}T00:00:00Z").epochSecond)))
        change(id, "weekStart" to at(period.start), "weekEnd" to at(period.end), "exportedAt" to at(period.end))
        return id to opens(pat, id, period) { page -> page.manager?.takeIf { it.wait == null && it.correction?.action == TimesheetCorrection.CREATE_REVISION } }
    }

    /** RULEBOOK §8 1.55.0, 1.90.0: an exported sheet stays as it is; its line manager corrects it in a draft, then sends it to be signed. */
    @Test fun anExportedSheetIsCorrectedInARevisionThePersonIsToldAbout() = runBlocking<Unit> {
        rig()
        val period = Period("2026-07-16", "2026-07-31", "2026-07-20")
        val (id, page) = exportedSheet(period)
        val exported = fields(pat, id)
        val draftId = "${id}_rev1"
        assertTrue("the security rules hold somebody else's line manager back", (revising(mo) { it.create(session(mo), page.request) } as RevisionOutcome.Stopped).outcome is ManagerSaveOutcome.Failed)

        assertEquals(RevisionOutcome.Open(draftId), revising(pat) { it.create(session(pat), page.request) })
        val made = fields(pat, draftId)
        for (copied in listOf("userId", "weekStart", "weekEnd", "weekStartKey", "weekEndKey", "priceWorkEntries", "expenseEntries", "extraEntryReviews")) assertEquals(copied, exported[copied], made[copied])
        assertEquals(listOf<Any?>(id, 1L, id, pat.uid, true, "android"), listOf("revisionOf", "revision", "previousVersionId", "revisionCreatedBy", "revisionDraft", "updatedFrom").map(made::get))
        assertTrue("made at the server's time, with no signature", made["revisionCreatedAt"] is Timestamp && "operativeSignedAt" !in made && "exportedAt" !in made)
        assertEquals("a second press opens the same one", RevisionOutcome.Open(draftId, alreadyOpen = true), revising(pat) { it.create(session(pat), page.request) })
        assertEquals(made, fields(pat, draftId))

        val draft = opens(pat, draftId, period) { sheet -> sheet.manager?.takeIf { it.wait == null && it.draft != null } }
        assertEquals(id, draft.draft!!.previousId)
        assertFalse("nothing differs from the exported sheet yet", draft.draft!!.draft.canSend)
        assertEquals(listOf(id), draft.cards!!.earlier.map { it.documentId })
        assertEquals(BookingChanges.OPEN, draft.changes)
        val monday = draft.lines.single { it.id == "op-b-2026-07-20-normal" }
        val updated = ManagerSaveOutcome.BookingChanged(engine.textConstant("TIMESHEET_REVIEW_BOOKING_UPDATED_MESSAGE")!!)
        assertEquals(updated, changeHours(pat, draft.request, monday, HoursTyped("07:30", "17:00", breakRemoved = false, rate = null)))
        val ready = opens(pat, draftId, period) { sheet -> sheet.manager?.takeIf { it.draft?.draft?.canSend == true } }

        assertEquals(RevisionOutcome.Told(engine.textConstant("TIMESHEET_REVISION_DRAFT_SENT_MESSAGE")!!), revising(pat) { it.send(session(pat), ready.request) })
        val sent = fields(sam, draftId)
        assertFalse("Sam may sign it now", "revisionDraft" in sent)
        assertEquals("the exported sheet is as it was", exported, fields(pat, id))
        val told = rig().stored(sam.db, "organizations/${rig().org}/notifications/${engine.notificationDocumentId("timesheetRevision|$draftId|${sam.uid}")}")
        assertNotNull("the notice is in Sam's inbox", told)
        assertEquals(listOf("timesheet_revision_to_sign", "Timesheet revision", sam.uid, pat.uid), listOf("type", "title", "userId", "actorUserId").map { told!!.text(it) })
        assertEquals("sent once", RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow), revising(pat) { it.send(session(pat), ready.request) })
        assertEquals("a sent one is not deleted", RevisionOutcome.Stopped(ManagerSaveOutcome.NotNow), revising(pat) { it.cancel(session(pat), ready.request, id) })
    }

    @Test fun aCancelledRevisionPutsItsBookingBackAndIsDeleted() = runBlocking<Unit> {
        rig()
        val period = Period("2026-06-16", "2026-06-30", "2026-06-17")
        val (id, page) = exportedSheet(period)
        val exported = fields(pat, id)
        val draftId = "${id}_rev1"
        val booking = pat.db.document("organizations/${rig().org}/bookings/b-2026-06-17")
        assertEquals(RevisionOutcome.Open(draftId), revising(pat) { it.create(session(pat), page.request) })
        val draft = opens(pat, draftId, period) { sheet -> sheet.manager?.takeIf { it.wait == null && it.draft != null } }
        changeHours(pat, draft.request, draft.lines.single { it.id == "op-b-2026-06-17-normal" }, HoursTyped("07:30", "17:00", breakRemoved = false, rate = null))
        assertEquals("17:00", booking.get().await().getString("workEndTime"))

        val cancelled = engine.timesheetRevisionCancelOutcome(0)!!.message
        assertEquals(RevisionOutcome.Open(id, cancelled), revising(pat) { it.cancel(session(pat), draft.request, id) })
        assertFalse(pat.db.document(path(draftId)).get().await().exists())
        assertEquals("19:00", booking.get().await().getString("workEndTime"))
        assertEquals(exported, fields(pat, id))
        assertNotNull("another may be made", opens(pat, id, period) { sheet -> sheet.manager?.correction?.takeIf { it.action == TimesheetCorrection.CREATE_REVISION } })
    }

    /** What is stored as the seed takes it: every stored time (`{ seconds, nanoseconds }`) as a time again, whole seconds. */
    private fun asSeed(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> if (value.keys == setOf("seconds", "nanoseconds")) JsonObject(mapOf("__seconds" to value.getValue("seconds"))) else JsonObject(value.mapValues { asSeed(it.value) })
        is JsonArray -> JsonArray(value.map(::asSeed))
        is JsonPrimitive, JsonNull -> value
    }
}
