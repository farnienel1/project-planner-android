package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.platformConfigAppPath
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentId
import java.time.Instant

/**
 * An operative's own timesheet, overtime and claims read **through the app's own listeners** ([FirestorePlannedListener],
 * [OrganizationData], [PayData], [OvertimeWork]) against **web's real security rules** on the Firebase emulator, and the
 * timesheet signed from what was read ([OwnTimesheetSaver]), with the company's `enforcedReads`, `privatePay` and
 * `operativeOwnLeave` switches (`platformConfig/app`) all on, then all off; and the same for a manager. `OwnTimesheetSignRulesEmulatorTest` hands the saver
 * its bookings and leaves the switch off, so it could not see a refused read.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.OperativeSheetReadsEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class OperativeSheetReadsEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var mia: WriterRulesRig.Person

        /** Self-employed, so he has timesheets; Pia is PAYE, so she has overtime and claims. Mia manages both. */
        private lateinit var sam: WriterRulesRig.Person
        private lateinit var pia: WriterRulesRig.Person

        /** PAYE, with a second users document on the same email that nothing links to this one. */
        private lateinit var tom: WriterRulesRig.Person

        /** As Tom, but self-employed, so she signs timesheets. */
        private lateinit var bea: WriterRulesRig.Person

        /** Self-employed, and a manager until this pay run: two of the days are stored from then. */
        private lateinit var kit: WriterRulesRig.Person
        private lateinit var ada: WriterRulesRig.Person
        private val documents = mutableMapOf<String, JsonObject>()

        private fun seconds(day: String) = JsonObject(mapOf("__seconds" to JsonPrimitive(Instant.parse("${day}T00:00:00Z").epochSecond)))

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("opreads")
                r.organisation()
                mia = r.person("mia", "manager")
                sam = r.person("sam", "operative")
                pia = r.person("pia", "operative")
                tom = r.person("tom", "operative")
                bea = r.person("bea", "operative")
                kit = r.person("kit", "operative")
                ada = r.person("ada", "admin")
                val org = "organizations/${r.org}"
                for ((who, type) in listOf(mia to "self_employed", sam to "self_employed", pia to "paye", tom to "paye", bea to "self_employed", kit to "self_employed", ada to "self_employed")) {
                    val managed = who != mia
                    val document = JsonObject(who.document + rigObj(
                        "employmentType" to type, "payBasis" to "day", "dayRate" to 255, "formerUserIds" to if (who == tom || who == bea) emptyList() else listOf("old-${who.uid}"),
                        "assignedManagerUserId" to if (managed) mia.uid else null, "assignedManagerUserIds" to if (managed) listOf(mia.uid) else emptyList<String>(),
                    ))
                    documents[who.uid] = document
                    r.seed("users", who.uid, document)
                    // Where the pay is once `privatePay` is on.
                    r.seed("$org/payProfiles", who.uid, rigObj("userId" to who.uid, "employmentType" to type, "payBasis" to "day", "dayRate" to 255))
                }
                for (who in listOf(tom, bea)) r.seed("users", "second-${who.uid}", who.document)
                r.seed("$org/projects", "p1", rigObj("jobNumber" to "J-1", "siteName" to "Station Rd", "isLive" to true))
                for (who in listOf(sam, pia)) {
                    // Bookings under their login, the login they had before and their row on the Operatives page: all theirs.
                    r.seed("$org/operatives", "row-${who.uid}", rigObj("name" to "${who.key} tester", "email" to who.email))
                    r.seed("$org/bookings", "b1-${who.uid}", labour(who.uid, "2026-12-02"))
                    r.seed("$org/bookings", "b2-${who.uid}", labour("old-${who.uid}", "2026-12-03"))
                    r.seed("$org/bookings", "b3-${who.uid}", labour("row-${who.uid}", "2026-12-04"))
                }
                // A job that was deleted since: the server says so, and it must not keep him from signing.
                r.seed("$org/bookings", "b4-${sam.uid}", JsonObject(labour(sam.uid, "2026-12-05") + ("projectId" to JsonPrimitive("gone"))))
                r.seed("$org/operatives", "row-${bea.uid}", rigObj("name" to "bea tester", "email" to bea.email))
                r.seed("$org/bookings", "b1-${bea.uid}", labour(bea.uid, "2026-12-02"))
                r.seed("$org/bookings", "b2-${bea.uid}", labour("second-${bea.uid}", "2026-12-03"))
                r.seed("$org/bookings", "b3-${bea.uid}", labour("row-${bea.uid}", "2026-12-04"))
                r.seed("$org/bookings", "nov-${sam.uid}", labour(sam.uid, "2026-11-27"))
                r.seed("$org/bookings", "b1-${kit.uid}", labour(kit.uid, "2026-12-02"))
                // As a manager: a day under this login, and one under the login they had before.
                for ((id, user, day) in listOf(Triple("m1", kit.uid, "2026-12-03"), Triple("m2", "old-${kit.uid}", "2026-12-04"))) {
                    r.seed("$org/managerSiteBookings", "$id-${kit.uid}", rigObj("userId" to user, "date" to seconds(day), "timeSlot" to "FULL DAY", "locationType" to "office"))
                }
                r.seed("$org/managerSiteBookings", "office", rigObj("userId" to mia.uid, "date" to seconds("2026-12-02"), "timeSlot" to "FULL DAY", "locationType" to "office"))
                r.seed("$org/overtimeRequests", "request", rigObj("userId" to pia.uid, "rangeStart" to FROM, "rangeEnd" to TO, "status" to "withdrawn", "lines" to emptyList<String>()))
                r.seed("$org/priceWorkItems", "claim", rigObj("userId" to pia.uid, "title" to "Tiling", "amount" to 120, "startDate" to seconds("2026-12-03")))
                r.seed("$org/priceWorkItems", "claim-tom", rigObj("userId" to tom.uid, "title" to "Plastering", "amount" to 80, "startDate" to seconds("2026-12-03")))
                rig = r
            }
        }

        /** 07:30 to 19:00, so it holds overtime. */
        private fun labour(person: String, day: String) = rigObj(
            "operativeId" to person, "projectId" to "p1", "date" to seconds(day), "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "19:00", "status" to "Confirmed",
        )

        /** The switch is one document for every company of the emulator: leave it as the other classes expect it. */
        @AfterClass @JvmStatic
        fun switchOff() {
            rig?.seed("platformConfig", "app", JsonObject(emptyMap()))
        }

        private val SWITCHES = listOf("enforcedReadsOrganizationIds", "privatePayOrganizationIds", "operativeOwnLeaveOrganizationIds")
        private const val FROM = "2026-11-26"
        private const val TO = "2026-12-25"
    }

    private val engine get() = TestEngine.engine

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private class Pages(val session: Session, val pay: PayData, val work: OvertimeWork, val saver: OwnTimesheetSaver)

    /** [who]'s pages over the app's own listeners, with the three switches on ([enforced]) or off for this company. */
    private suspend fun <T> pages(who: WriterRulesRig.Person, enforced: Boolean, use: suspend (Pages) -> T): T {
        rig().seed("platformConfig", "app", if (enforced) rigObj(*SWITCHES.map { it to listOf(rig().org) }.toTypedArray()) else JsonObject(emptyMap()))
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val document = documents.getValue(who.uid)
            val user = engine.parseUserDocument(who.uid, document, null, WriterRulesRig.ZONE)!!
            val session = rig().session(who).copy(permissionLevel = engine.permissionLevelOf(user)!!, user = user, userDocument = document)
            val listener = FirestorePlannedListener(who.db)
            val path = engine.platformConfigAppPath()!!
            val config = PlatformConfigRepository(who.db)
            val org = OrganizationData(engine, listener, session, config.config(path), flowOf(listOf(FROM)), scope)
            val pay = PayData(engine, org, listener, session, scope, platformConfig = config.configSnapshots(path))
            val saver = OwnTimesheetSaver(engine, rig().writer(who.db), OfflineGate(engine), MutableStateFlow(true), scope)
            return use(Pages(session, pay, OvertimeWork(engine, pay, org, listener, session), saver))
        } finally {
            scope.cancel()
        }
    }

    /** The first page [ok] takes; the last one seen is in the failure. */
    private suspend fun <T> shown(what: String, flow: Flow<PayLoad<T>>, ok: (PayLoad.Ready<T>) -> Boolean): T {
        var last: PayLoad<T>? = null
        val page = withTimeoutOrNull(60_000) { flow.first { last = it; it is PayLoad.Ready && ok(it) } }
        assertTrue("$what: $last", page != null)
        return (page as PayLoad.Ready).value
    }

    /** [who] opens the pay run and signs it from what the page read: the signature is for [signed], the bookings of its days. */
    private suspend fun signs(who: WriterRulesRig.Person, enforced: Boolean, start: String, end: String, signed: List<String>) = pages(who, enforced) { p ->
        val id = engine.timesheetDocumentId(who.uid, start, WriterRulesRig.ZONE)!!
        // Up to date (no "Last updated"), with the job of each line, and to be signed.
        val sheet = shown("${who.key}, switch $enforced", p.pay.sheet(id, who.uid, start, end)) {
            !it.offline && (it.value.signing?.offer as? SignOffer.Open)?.page?.request?.inputs?.jobs?.map { job -> job.text("jobNumber") } == listOf("J-1")
        }
        assertTrue("the labour lines show", (sheet.labour as SheetLabour.Ready).lines.isNotEmpty())
        val page = (sheet.signing!!.offer as SignOffer.Open).page
        assertEquals(SignOutcome.Signed, p.saver.sign(p.session, page.request, page.shown, "bmV3"))
        val saved = rig().stored(who.db, "organizations/${rig().org}/settings/$id")!!
        assertEquals("bmV3", saved.text("operativeSignatureImageBase64"))
        assertEquals(signed, (saved["operativeSignedBookings"] as JsonArray).map { it.jsonObject.text("bookingId")!! }.sorted())
    }

    private fun List<JsonObject>.ids() = map { it.text("id")!! }.sorted()

    // MARK: - The timesheet

    /** The bug: with the switch on the manager site bookings were asked for too, refused, and nobody could sign. */
    @Test fun anOperativeSignsTheirTimesheetWithTheSwitchOn() = runBlocking<Unit> {
        rig()
        signs(sam, enforced = true, "2026-12-01", "2026-12-15", listOf("b1-${sam.uid}", "b2-${sam.uid}", "b3-${sam.uid}", "b4-${sam.uid}"))
    }

    @Test fun anOperativeSignsTheirTimesheetWithTheSwitchOff() = runBlocking<Unit> {
        rig()
        signs(sam, enforced = false, "2026-11-26", "2026-11-28", listOf("nov-${sam.uid}"))
    }

    /**
     * A second users document on the same email that nothing links to theirs (known issue #722): the rules refuse its
     * bookings, and asking for them refused all of them, so nothing could be signed. Their own and their Operatives row's
     * are read and signed for; the second document's (`b2`) are left out, as on web.
     */
    @Test fun anOperativeWithAnUnlinkedSecondLoginSignsTheirOwnBookings() = runBlocking<Unit> {
        rig()
        signs(bea, enforced = true, "2026-12-01", "2026-12-15", listOf("b1-${bea.uid}", "b3-${bea.uid}"))
    }

    /**
     * RULEBOOK §8 1.167.0 (P601), whole and through the app's own reads: [who] opens their sheet to sign it, their line
     * manager declines an expense, and the signature is refused in the rule's words with nothing written. The page then shows
     * the new figures by itself, and the next one signs those. Then the same with a booking, which only the page can tell.
     */
    private suspend fun signsOnlyWhatTheySaw(who: WriterRulesRig.Person) = pages(who, enforced = true) { p ->
        val start = "2026-12-16"
        val end = "2026-12-31"
        val org = "organizations/${rig().org}"
        val id = engine.timesheetDocumentId(who.uid, start, WriterRulesRig.ZONE)!!
        val changed = SignOutcome.Changed(engine.textConstant("TIMESHEET_SIGN_CHANGED_MESSAGE")!!)
        fun book(key: String, day: String, finish: String) =
            rig().seed("$org/bookings", "$key-${who.uid}", JsonObject(labour(who.uid, day) + ("workEndTime" to JsonPrimitive(finish))))
        fun store(decision: String) = rig().seed("$org/settings", id, rigObj(
            "userId" to who.uid, "weekStartKey" to start, "weekEndKey" to end, "priceWorkEntries" to emptyList<String>(),
            "expenseEntries" to listOf(rigObj(
                "id" to "EX-1", "title" to "Parking", "details" to "", "jobNumber" to "J-1", "date" to seconds("2026-12-17"), "amount" to 160, "receiptName" to "",
                "evidence" to listOf(rigObj("path" to "$org/payeClaims/${who.uid}/${who.uid}_1.pdf", "name" to "r.pdf", "kind" to "file", "contentType" to "application/pdf")),
                "managerDecision" to decision, "managerRevisedAmount" to null,
            )),
        ))
        /** The page to sign once [ok] holds for it. */
        suspend fun page(what: String, ok: (SignPage) -> Boolean): SignPage {
            val sheet = shown("${who.key}: $what", p.pay.sheet(id, who.uid, start, end)) {
                !it.offline && (it.value.signing?.offer as? SignOffer.Open)?.page?.let(ok) == true
            }
            return (sheet.signing!!.offer as SignOffer.Open).page
        }
        suspend fun stored() = rig().stored(who.db, "$org/settings/$id")!!
        fun SignPage.expense() = (shown.sheet["expenseEntries"] as JsonArray).singleOrNull()?.jsonObject?.text("managerDecision")

        book("c1", "2026-12-17", "19:00")
        store("approved")
        val before = page("opened") { it.expense() == "approved" && it.shown.bookings.size == 1 }
        store("declined")
        assertEquals(changed, p.saver.sign(p.session, before.request, before.shown, "bmV3"))
        assertEquals("nothing written", null, stored()["operativeSignedAt"])

        val declined = page("the expense declined") { it.expense() == "declined" }
        // The booking ends later now; the page has it, the signature was opened before.
        book("c1", "2026-12-17", "20:00")
        val now = page("the booking changed") { it.shown.bookings != declined.shown.bookings }
        assertEquals(changed, p.saver.sign(p.session, now.request, declined.shown, "bmV3"))
        assertEquals("nothing written", null, stored()["operativeSignedAt"])

        assertEquals(SignOutcome.Signed, p.saver.sign(p.session, now.request, now.shown, "bmV3"))
        val saved = stored()
        assertEquals("bmV3", saved.text("operativeSignatureImageBase64"))
        assertEquals(now.shown.bookings.single().jsonObject["amountPence"], (saved["operativeSignedBookings"] as JsonArray).single().jsonObject["amountPence"])
        assertEquals("declined", (saved["expenseEntries"] as JsonArray).single().jsonObject.text("managerDecision"))
    }

    /** With a login they had before. */
    @Test fun anOperativeSignsOnlyTheFiguresTheySaw() = runBlocking<Unit> {
        rig()
        signsOnlyWhatTheySaw(sam)
    }

    /** With a second users document on the same email that nothing links to theirs. */
    @Test fun anOperativeWithAnUnlinkedSecondLoginSignsOnlyTheFiguresTheySaw() = runBlocking<Unit> {
        rig()
        signsOnlyWhatTheySaw(bea)
    }

    @Test fun aManagersTimesheetHasTheirSiteBookingsWithTheSwitchOn() = runBlocking<Unit> {
        rig()
        signs(mia, enforced = true, "2026-12-01", "2026-12-15", listOf("office"))
    }

    /**
     * Known issue #733, whole (RULEBOOK §8 and §17, 1.183.0): the days from when they were a manager are read with the switch
     * on, and signed for. The one under the login they had before is read too; the rule puts it only on a sheet that was
     * signed with it.
     */
    @Test fun somebodyWhoWasAManagerSignsForThoseDaysToo() = runBlocking<Unit> {
        rig()
        signs(kit, enforced = true, "2026-12-01", "2026-12-15", listOf("b1-${kit.uid}", "m1-${kit.uid}"))
    }

    /**
     * What that rests on, the security rules of 1.183.0: an operative reads the manager site bookings under their own logins
     * whatever the switch says, and with it on nobody else's. Before them, theirs were refused too (known issue #1470).
     */
    @Test fun theRulesGiveAnOperativeTheirOwnManagerSiteBookingsOnly() = runBlocking<Unit> {
        rig()
        for (enforced in listOf(false, true)) for ((whose, refused) in listOf(listOf(kit.uid, "old-${kit.uid}") to false, listOf(mia.uid) to enforced)) {
            val rows = pages(kit, enforced) {
                withTimeoutOrNull(30_000) {
                    FirestorePlannedListener(kit.db).listen(rig().org, listOf(PlannedQuery.Where("managerSiteBookings", "userId", "in", whose))).first { it.failedSources > 0 || !it.fromCache }
                }
            }
            assertEquals("switch $enforced, $whose", if (refused) 1 else 0, rows?.failedSources)
        }
    }

    @Test fun myTimesheetsIsUpToDateForSomeoneWithAnOlderLogin() = runBlocking<Unit> {
        rig()
        for (enforced in listOf(true, false)) pages(sam, enforced) { p -> shown("switch $enforced", p.pay.myTimesheets) { !it.offline && it.value.ownPay == null } }
    }

    /** An old build stored it without `userId`: found by its document id, which the rules let an admin ask for. */
    @Test fun anAdminsOldSheetStoredWithoutTheirIdIsListed() = runBlocking<Unit> {
        rig()
        val old = engine.timesheetDocumentId(ada.uid, "2026-11-16", WriterRulesRig.ZONE)!!
        rig().seed("organizations/${rig().org}/settings", old, rigObj("weekStartKey" to "2026-11-16", "weekEndKey" to "2026-11-22", "exportedAt" to mapOf("__seconds" to 1_795_424_400)))
        pages(ada, enforced = true) { p ->
            val mine = shown("an admin's list", p.pay.myTimesheets) { !it.offline && it.value.past.any { row -> row.bucket == "exported" } }
            val sheets = mine.past.filter { it.bucket != "unsigned" }
            assertEquals("no other run has a sheet", setOf(old), sheets.map { it.documentId }.toSet())
            // Under its own week only (rulebook 1.201.0, known issue #838): the company's run of 16 to 30 is what is left of it, with no sheet yet.
            assertEquals(listOf("2026-11-16" to "2026-11-22"), sheets.map { it.startDayKey to it.endDayKey })
            val half = mine.past.filter { it.startDayKey in "2026-11-16".."2026-11-30" }
            assertEquals(listOf("2026-11-23" to "2026-11-30", "2026-11-16" to "2026-11-22"), half.map { it.startDayKey to it.endDayKey })
        }
    }

    // MARK: - Overtime and claims

    private suspend fun overtime(who: WriterRulesRig.Person, enforced: Boolean) = pages(who, enforced) { p ->
        val what = "${who.key}, switch $enforced"
        val page = shown(what, p.work.page(pia.uid, FROM, TO)) { !it.offline && it.value.bookings.size == 3 && it.value.bookings.all { b -> b.text("jobNumber") == "J-1" } }
        assertTrue(what, page.visible)
        assertEquals(what, listOf("b1-${pia.uid}", "b2-${pia.uid}", "b3-${pia.uid}"), page.bookings.ids())
        assertEquals(what, listOf("request"), page.requests.ids())
        assertFalse("$what: overtime to show", page.lines.isEmpty())
        assertEquals(page.lines.size, shown(what, p.pay.overtimeLines(pia.uid, FROM, TO)) { !it.offline && it.value.lines.isNotEmpty() }.lines.size)
        assertEquals(what, listOf("claim"), shown(what, p.pay.claims(pia.uid, "priceWork", FROM, TO)) { !it.offline }.rows.map { it.id })
    }

    @Test fun anOperativesOvertimeAndClaimsAreUpToDateWithTheSwitchOnAndOff() = runBlocking<Unit> {
        rig()
        for (enforced in listOf(true, false)) overtime(pia, enforced)
    }

    /** One id the rules refuse must not mark the page: the second login's documents are not theirs to read. */
    @Test fun anUnlinkedSecondLoginDoesNotMarkClaimsOrMyTimesheets() = runBlocking<Unit> {
        rig()
        for (enforced in listOf(true, false)) pages(tom, enforced) { p ->
            assertEquals("switches $enforced", listOf("claim-tom"), shown("claims, switches $enforced", p.pay.claims(tom.uid, "priceWork", FROM, TO)) { !it.offline }.rows.map { it.id })
            shown("My Timesheets, switches $enforced", p.pay.myTimesheets) { !it.offline && it.value.ownPay == null }
        }
    }

    @Test fun theirLineManagerReadsTheSamePageWithTheSwitchOnAndOff() = runBlocking<Unit> {
        rig()
        for (enforced in listOf(true, false)) overtime(mia, enforced)
    }
}
