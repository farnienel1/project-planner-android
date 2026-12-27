package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentId
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Pay pages from stored documents, through the readers and the pay rules (RULEBOOK §4.5, §8, §26), as the app runs
 * them. Today is Tuesday 8 December 2026 in London; pay runs are Monday–Sunday, the PAYE payday is the 25th.
 * Ollie (self-employed operative) reports to Mia (PAYE manager); Ada is the admin; Pat is a PAYE operative of Mia's.
 */
@RunWith(AndroidJUnit4::class)
class PayDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun at(iso: String) = Timestamp(Instant.parse(iso).epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    private val organization = doc(
        "orgA", "name" to "Acme Build", "countryCode" to "GB", "currencyCode" to "GBP",
        "invoicing" to mapOf("paymentRunMode" to "recurring_timeframe", "recurringRunStartDay" to "monday", "recurringRunEndDay" to "sunday", "recurringPaymentDay" to "friday", "payePayday" to 25),
    )

    private val users = listOf(
        doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true, "employmentType" to "paye"),
        doc("mia", "organizationId" to "orgA", "email" to "mia@example.test", "role" to "manager", "firstName" to "Mia", "surname" to "Manager", "passwordSet" to true, "employmentType" to "paye"),
        doc("ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true, "employmentType" to "self_employed", "assignedManagerUserIds" to listOf("mia")),
        doc("pat", "organizationId" to "orgA", "email" to "pat@example.test", "role" to "operative", "firstName" to "Pat", "surname" to "Paye", "passwordSet" to true, "employmentType" to "paye", "assignedManagerUserIds" to listOf("mia")),
    )

    /** Ollie signed last week's sheet (30 Nov – 6 Dec) with one expense; Mia has not counter-signed. */
    private suspend fun stored(): Map<String, List<StoredDocument>> {
        val sheetId = engine.timesheetDocumentId("ollie", "2026-11-30", zone)!!
        val sheet = doc(
            sheetId,
            "userId" to "ollie", "weekStart" to at("2026-11-30T00:00:00Z"), "weekEnd" to at("2026-12-06T23:59:00Z"),
            "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06",
            "operativeSignedAt" to at("2026-12-07T09:00:00Z"), "operativeSignedByName" to "Ollie Op",
            "expenseEntries" to listOf(mapOf("id" to "e1", "title" to "Fuel", "amount" to 20.0, "date" to at("2026-12-02T12:00:00Z"))),
        )
        return mapOf(
            "organization" to listOf(organization),
            "users" to users,
            "operatives" to emptyList(),
            "settings" to listOf(sheet),
            "priceWorkItems" to listOf(doc("pw1", "userId" to "pat", "title" to "Tiling", "amount" to 120.0, "startDate" to at("2026-12-03T12:00:00Z"), "jobNumber" to "J-1")),
            "expenseItems" to emptyList(),
            "payeClaimReviews" to emptyList(),
            "overtimeReports" to listOf(
                doc("r1", "userId" to "pat", "userName" to "Pat Paye", "rangeStart" to "2026-10-26", "rangeEnd" to "2026-11-25", "totals" to mapOf("overtimeHours" to 2.5), "generatedBy" to "pat"),
            ),
        )
    }

    /** Runs a plan's queries over [stored], honouring `field == / in values` as Firestore would. */
    private class Listener(private val stored: Map<String, List<StoredDocument>>, private val fromCache: Boolean = false) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { q ->
                val docs = stored[q.collection].orEmpty()
                when (q) {
                    is PlannedQuery.Where ->
                        if (q.op == "!=") docs.filter { it.data[q.field].let { v -> v != null && v !is JsonNull } }
                        else docs.filter { (it.data[q.field] as? JsonPrimitive)?.content in q.values }
                    is PlannedQuery.Documents -> docs.filter { it.id in q.ids }
                    else -> docs
                }
            }.distinctBy { it.id }, fromCache, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), fromCache, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), fromCache, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> {
            val (collection, id) = path.split('/').takeLast(2)
            return flowOf(PlannedRows(stored[collection].orEmpty().filter { it.id == id }, fromCache, 0))
        }
    }

    /**
     * [fromCache]: every listener gives only a cache snapshot (offline); [drop] leaves those collections out. [config]:
     * `platformConfig/app` as the server gave it (`{}`: private pay is off); null: no reader of it.
     */
    private suspend fun data(
        uid: String, fromCache: Boolean = false, drop: Set<String> = emptySet(), change: Map<String, List<StoredDocument>> = emptyMap(),
        config: JsonObject? = JsonObject(emptyMap()), neededDays: MutableStateFlow<List<String>> = MutableStateFlow(emptyList()),
    ): PayData {
        val all = stored() + change
        val docs = all.mapValues { (k, v) -> if (k in drop) emptyList() else v }
        val raw = all.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
        val listener = Listener(docs, fromCache)
        val scope = CoroutineScope(Dispatchers.Default)
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), neededDays, scope, nowMs = now)
        return PayData(
            engine, org, listener, session, scope, nowMs = now, offlineWaitMs = 200, needDays = { neededDays.value = it },
            platformConfig = config?.let { flowOf(PlatformConfigSnapshot(it, fromCache = false, failed = false)) },
        )
    }

    private suspend fun <T> ready(flow: Flow<PayLoad<T>>): T {
        val result = flow.first { it !is PayLoad.Loading }
        assertTrue("got $result", result is PayLoad.Ready)
        return (result as PayLoad.Ready).value
    }

    /** My Timesheets, once their own pay is known. */
    private suspend fun list(pay: PayData): MyTimesheets = ready(pay.myTimesheets.filter { it !is PayLoad.Ready || it.value.ownPay == null })

    @Test fun aManagerSeesOperativeTimesheetsWithTheirCounts() = runTest(timeout = 120.seconds) {
        val landing = ready(data("mia").landing.filter { (it as? PayLoad.Ready)?.value?.awaiting != null || it is PayLoad.RulesUnavailable })
        assertEquals("Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec", landing.run.label)
        assertEquals(true, landing.showsUsers)
        assertEquals(false, landing.seesEvery)
        // Mia is PAYE: no My Timesheets (`showsMyTimesheets`), but the Overtime button for her team and herself.
        assertEquals(false, landing.showsMine)
        assertEquals("opened from an old notification", true, list(data("mia")).noneThisRun)
        assertEquals(true, landing.overtimeButton)
        assertEquals(1, landing.awaiting)
        assertEquals(0, landing.signed)
        assertEquals(0, landing.exported)
    }

    @Test fun theQueueListsOlliesSignedSheetAsAwaiting() = runTest(timeout = 120.seconds) {
        val users = ready(data("mia").userTimesheets)
        assertEquals(listOf("ollie"), users.awaiting.map { it.personId })
        assertEquals("2026-11-30" to "2026-12-06", users.awaiting.single().let { it.startDayKey to it.endDayKey })
        assertEquals("", users.awaiting.single().revisionLabel)
        assertTrue(users.exported.isEmpty())
    }

    @Test fun anOperativeHasMyTimesheetsOnly() = runTest(timeout = 120.seconds) {
        val pay = data("ollie")
        // My Timesheets is decided once their own pay is read.
        val landing = ready(pay.landing.filter { (it as? PayLoad.Ready)?.value?.ownPay == null })
        assertEquals(true, landing.showsMine)
        assertEquals(false, landing.showsUsers)
        val mine = list(pay)
        assertEquals(engine.timesheetDocumentId("ollie", "2026-12-07", zone), mine.currentDocumentId)
        assertEquals(listOf("awaiting"), mine.pending.map { it.bucket })
        // Every run before this one, a run nobody opened too (iOS `selectablePayPeriods`): the waiting one, then the rest.
        assertEquals(listOf("2026-11-30" to "2026-12-06", "2026-11-23" to "2026-11-29"), mine.past.take(2).map { it.startDayKey to it.endDayKey })
        assertEquals(listOf("awaiting", "unsigned"), mine.past.take(2).map { it.bucket })
        assertEquals(120, mine.past.size)
        val untouched = mine.past[1]
        assertEquals(engine.timesheetDocumentId("ollie", "2026-11-23", zone), untouched.documentId)
        val opened = ready(pay.sheet(untouched.documentId, untouched.personId, untouched.startDayKey, untouched.endDayKey))
        assertEquals(listOf("2026-11-23", "2026-11-29", false), listOf(opened.startDayKey, opened.endDayKey, opened.exists))
        assertNotNull("theirs to sign, as this run's", opened.signing)
    }

    /** Web and iOS open the pay run's latest version: after an export, the revision, not the exported original. */
    @Test fun theCurrentPeriodOpensTheLatestVersionOfItsSheet() = runTest(timeout = 120.seconds) {
        val original = engine.timesheetDocumentId("ollie", "2026-12-07", zone)!!
        val week = arrayOf(
            "userId" to "ollie", "weekStart" to at("2026-12-07T00:00:00Z"), "weekEnd" to at("2026-12-13T23:59:00Z"),
            "weekStartKey" to "2026-12-07", "weekEndKey" to "2026-12-13", "operativeSignedAt" to at("2026-12-08T08:00:00Z"), "operativeSignedByName" to "Ollie Op",
        )
        val exported = doc(original, *week, "managerSignedAt" to at("2026-12-08T09:00:00Z"), "managerSignedByName" to "Mia Manager", "exportedAt" to at("2026-12-08T09:30:00Z"))
        val revision = doc("${original}_rev1", *week, "revision" to 1, "revisionOf" to original)
        assertEquals(original, list(data("ollie", change = mapOf("settings" to listOf(exported)))).currentDocumentId)
        assertEquals("${original}_rev1", list(data("ollie", change = mapOf("settings" to listOf(exported, revision)))).currentDocumentId)
    }

    /** iOS `PersonTimesheetLookup.exportedPlan`: a revision started since does not take the exported pay run off the list. */
    @Test fun anExportedPayRunStaysListedWhileItsRevisionIsOpen() = runTest(timeout = 120.seconds) {
        val original = engine.timesheetDocumentId("ollie", "2026-11-30", zone)!!
        val week = arrayOf<Pair<String, Any?>>("userId" to "ollie", "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06")
        val signed = arrayOf<Pair<String, Any?>>("operativeSignedAt" to at("2026-12-07T08:00:00Z"), "managerSignedAt" to at("2026-12-07T09:00:00Z"))
        val exported = doc(original, *week, *signed, "exportedAt" to at("2026-12-07T09:30:00Z"))
        val first = doc("${original}_rev1", *week, *signed, "revision" to 1, "revisionOf" to original, "exportedAt" to at("2026-12-07T10:30:00Z"))
        val open = doc("${original}_rev2", *week, "revision" to 2, "revisionOf" to original)
        val users = ready(data("ada", change = mapOf("settings" to listOf(exported, first, open))).userTimesheets)
        val row = users.exported.single()
        assertEquals("${original}_rev1", row.documentId)
        assertEquals(listOf("Original", "REV 1"), row.versions.map { it.label })
        assertEquals(listOf(false, true), row.versions.map { it.latest })
        assertEquals("Mia Manager", row.lineManager)
        assertTrue("the run can be picked", users.exportedRuns.any { it.key == "2026-11-30|2026-12-06" })
    }

    /** A signed week of [run] (its Monday) stored under [userId] exactly as given (null: none stored). */
    private fun signedSheet(id: String, userId: String?, run: String, end: String, vararg more: Pair<String, Any?>) =
        doc(id, *listOfNotNull(userId?.let { "userId" to it }).toTypedArray(), "weekStartKey" to run, "weekEndKey" to end, "operativeSignedAt" to at("2026-12-07T08:00:00Z"), "operativeSignedByName" to "Ollie Op", *more)

    /**
     * Known issue #819, on the real rulebook (`ownTimesheetPerPeriod`): Ollie's login was replaced. Of two sheets of one pay
     * run the one under his login now is listed, and opens from the card at the top for this run; the one under the old login
     * is listed for a run with no other, and for one whose other sheet is empty while his old one is signed (1.190.0, point 22).
     */
    @Test fun ofTwoSheetsForOnePayRunOnlyTheOneUnderHisPresentLoginIsListed() = runTest(timeout = 120.seconds) {
        suspend fun id(login: String, run: String) = engine.timesheetDocumentId(login, run, zone)!!
        suspend fun draft(login: String, run: String, end: String) =
            doc(id(login, run), "userId" to login, "weekStart" to at("${run}T00:00:00Z"), "weekStartKey" to run, "weekEndKey" to end)
        suspend fun written(login: String, run: String, end: String) = draft(login, run, end).let { StoredDocument(it.id, JsonObject(it.data + doc("x", "managerNote" to "Which site was Tuesday?").data)) }
        suspend fun signed(login: String, run: String, end: String) = signedSheet(id(login, run), login, run, end, "weekStart" to at("${run}T00:00:00Z"))
        val sheets = listOf(
            signed("ollie-old", "2026-12-07", "2026-12-13"), written("ollie", "2026-12-07", "2026-12-13"),
            written("ollie", "2026-11-30", "2026-12-06"), signed("ollie-old", "2026-11-30", "2026-12-06"),
            signed("ollie-old", "2026-11-23", "2026-11-29"),
            draft("ollie", "2026-11-16", "2026-11-22"), signed("ollie-old", "2026-11-16", "2026-11-22"),
        )
        val people = users.map { if (it.id == "ollie") StoredDocument("ollie", JsonObject(it.data + doc("x", "formerUserIds" to listOf("ollie-old")).data)) else it }
        val mine = list(data("ollie", change = mapOf("settings" to sheets, "users" to people)))
        assertEquals(id("ollie", "2026-12-07"), mine.currentDocumentId)
        assertEquals("unsigned", mine.current?.bucket)
        assertEquals(
            listOf(id("ollie", "2026-11-30") to "unsigned", id("ollie-old", "2026-11-23") to "awaiting", id("ollie-old", "2026-11-16") to "awaiting"),
            mine.past.take(3).map { it.documentId to it.bucket },
        )
        assertEquals("one row for each pay run", mine.past.size, mine.past.distinctBy { it.startDayKey to it.endDayKey }.size)
        assertEquals("nothing waits for a sheet that is not listed", listOf(id("ollie-old", "2026-11-23"), id("ollie-old", "2026-11-16")), mine.pending.map { it.documentId })
    }

    /** Web `loadRecentRunTimesheetsForIds`: a recent sheet under an oddly cased id, or under none, is still that person's to an admin. */
    @Test fun anAdminSeesASheetStoredUnderAnotherSpellingOfAnIdOrUnderNone() = runTest(timeout = 120.seconds) {
        val sheets = listOf(
            signedSheet(engine.timesheetDocumentId("OLLIE", "2026-11-30", zone)!!, "OLLIE", "2026-11-30", "2026-12-06"),
            signedSheet(engine.timesheetDocumentId("ollie", "2026-11-23", zone)!!, null, "2026-11-23", "2026-11-29"),
            // Older than the six pay runs read this way: the known limit on every platform.
            signedSheet(engine.timesheetDocumentId("OLLIE", "2026-08-03", zone)!!, "OLLIE", "2026-08-03", "2026-08-09"),
        )
        val change = mapOf("settings" to sheets)
        assertEquals(
            setOf("ollie" to "2026-11-30", "ollie" to "2026-11-23"),
            ready(data("ada", change = change).userTimesheets).awaiting.map { it.personId to it.startDayKey }.toSet(),
        )
        assertEquals("only an admin's page reads by pay run", emptyList<SheetRow>(), ready(data("mia", change = change).userTimesheets).awaiting)
    }

    /** Ollie signed a Monday and Tuesday 1 December; the second booking is on [tuesday] now. [exported]: signed off and exported since. */
    private suspend fun olliesSignedWeek(tuesday: String, exported: Boolean): Map<String, List<StoredDocument>> {
        val sheet = stored().getValue("settings").single()
        fun signed(id: String, day: String) = mapOf("bookingId" to id, "collection" to "bookings", "fingerprint" to "$day|FULL DAY|||||confirmed", "personId" to "ollie", "place" to "job|job-1")
        val record = doc(
            sheet.id, "operativeSignedBookings" to listOf(signed("b1", "2026-11-30"), signed("b2", "2026-12-01")),
            "operativeSignedBookingsSignedAt" to at("2026-12-07T09:00:00Z"), "operativeSignedBookingsAt" to at("2026-12-07T09:00:00Z"),
        ).data
        val extra = if (!exported) emptyMap() else doc("x", "managerSignedAt" to at("2026-12-07T10:00:00Z"), "managerSignedByName" to "Mia Manager", "exportedAt" to at("2026-12-07T11:00:00Z")).data
        fun booking(id: String, day: String) = doc(id, "operativeId" to "ollie", "projectId" to "job-1", "date" to at("${day}T00:00:00Z"), "status" to "Confirmed", "timeSlot" to "FULL DAY")
        return mapOf(
            "settings" to listOf(StoredDocument(sheet.id, JsonObject(sheet.data + record + extra))),
            "bookings" to listOf(booking("b1", "2026-11-30"), booking("b2", tuesday)),
            "projects" to listOf(doc("job-1", "jobNumber" to "C1", "siteName" to "One")),
        )
    }

    /**
     * Parity A65, known issue #837 (iOS `mustSignAgain`, `revisionDue`): the same sheet on Ollie's own list. Its Tuesday
     * moved, so he signs again, or signs the update of the exported one; in the rulebook's words, and under Pending.
     */
    @Test fun anOwnSheetWhoseBookingsChangedSaysSoAndIsPending() = runTest(timeout = 240.seconds) {
        for ((exported, words) in listOf(
            false to OwnSheetChange(
                "Bookings changed — sign again", "Bookings changed since you signed",
                "One or more bookings have changed since you signed your timesheet. Please review and sign again, or speak to your line manager if something isn't correct.",
            ),
            true to OwnSheetChange(
                "Update to sign", "Update to your exported timesheet",
                "A booking has changed since this timesheet was exported. The exported timesheet stays as it was; please review and sign the update (a revision), or speak to your line manager if something isn't correct.",
            ),
        )) {
            val pay = data("ollie", change = olliesSignedWeek("2026-12-02", exported))
            val mine = ready(pay.myTimesheets.filter { it !is PayLoad.Ready || it.value.pending.any { row -> row.change != null } })
            assertEquals(listOf("2026-11-30" to words), mine.pending.map { it.startDayKey to it.change })
            assertEquals(words, mine.past.first().change)
            // The landing's button says it too (iOS `ownSheetTriangleMessage`).
            assertEquals(words, ready(pay.landing.filter { it !is PayLoad.Ready || it.value.mineChange != null }).mineChange)
        }
    }

    /** iOS `ownSheetTriangleMessage`: no booking moved, but the server marked that the pay did. The landing says that; the list has one sentence for every change. */
    @Test fun theLandingSaysWhenOnlyThePayOfAnOwnSheetChanged() = runTest(timeout = 240.seconds) {
        val week = olliesSignedWeek("2026-12-01", exported = false)
        val marker = doc("x", "payChangeMarker" to mapOf(
            "forSignedAtMs" to Instant.parse("2026-12-07T09:00:00Z").toEpochMilli(), "forManagerSignedAtMs" to 0, "waitingFor" to "person",
            "dayKeys" to listOf("2026-12-01"), "source" to "payRate", "sourceId" to "rate-2",
        )).data
        val pay = data("ollie", change = week + ("settings" to week.getValue("settings").map { StoredDocument(it.id, JsonObject(it.data + marker)) }))
        val change = ready(pay.landing.filter { it !is PayLoad.Ready || it.value.mineChange != null }).mineChange
        assertEquals("Bookings changed since you signed" to engine.textConstant("SIGNED_TIMESHEET_PAY_CHANGED_MESSAGE"), change?.let { it.label to it.message })
        val mine = ready(pay.myTimesheets.filter { it !is PayLoad.Ready || it.value.pending.any { row -> row.change != null } })
        assertEquals(listOf(engine.textConstant("SIGNED_TIMESHEET_CHANGED_MESSAGE")), mine.pending.map { it.change?.message })
    }

    /** RULEBOOK §8 (1.11.0): Pat, PAYE until 2 December, has no timesheet for the runs before that day. */
    @Test fun aRunThePersonWasPayeThroughoutIsNotOnTheirList() = runTest(timeout = 120.seconds) {
        val change = arrayOf<Pair<String, Any?>>("employmentType" to "self_employed", "employmentTypeTransitionFrom" to "paye", "employmentTypeEffectiveAt" to at("2026-12-02T00:00:00Z"))
        val people = users.map { if (it.id == "pat") StoredDocument("pat", JsonObject(it.data + doc("pat", *change).data)) else it }
        val mine = ready(data("pat", change = mapOf("users" to people)).myTimesheets.filter { it !is PayLoad.Ready || it.value.ownPay == null })
        assertEquals(listOf("2026-11-30" to "2026-12-06"), mine.past.map { it.startDayKey to it.endDayKey })
    }

    /**
     * Parity A66 (iOS `operativeSummary`, `queueChange`, `statusPillCore`): Ollie signed a Monday and a Tuesday. A row has
     * its figures once the pay run's bookings are asked for and here; when the Tuesday then moves, the sheet is back with
     * him and leaves the list, and an exported one has an update due.
     */
    @Test fun aRowHasItsFiguresAndFollowsWhatItsBookingsDidSince() = runTest(timeout = 240.seconds) {
        suspend fun lists(tuesday: String, exported: Boolean, until: (UserTimesheets) -> Boolean): UserTimesheets {
            val days = MutableStateFlow(emptyList<String>())
            val pay = data("mia", neededDays = days, change = olliesSignedWeek(tuesday, exported))
            return ready(pay.userTimesheets.filter { it !is PayLoad.Ready || until(it.value) }).also { assertEquals("the page asked for the pay run's bookings", listOf("2026-11-30"), days.value) }
        }
        val same = lists("2026-12-01", exported = false) { lists -> lists.awaiting.any { it.figures != null } }
        assertEquals("Hrs 16 · OT 0 · PW £0.00 · Exp £20.00", same.awaiting.single().figures)
        assertEquals("2026-12-07" to "2026-12-13", same.run?.let { it.startDayKey to it.endDayKey })
        val moved = lists("2026-12-02", exported = false) { it.awaiting.isEmpty() }
        assertEquals("back with Ollie to sign again", emptyList<SheetRow>(), moved.awaiting + moved.signed + moved.exported)
        val due = lists("2026-12-02", exported = true) { lists -> lists.exported.any { it.updateDue != null } }
        assertEquals("Update to sign", due.exported.single().updateDue)
    }

    /** Web `loadExportedTimesheetHistory`: an exported sheet stays listed after its person has left the organisation. */
    @Test fun anAdminKeepsTheExportedSheetsOfPeopleWhoHaveLeft() = runTest(timeout = 120.seconds) {
        val signed = arrayOf<Pair<String, Any?>>("managerSignedAt" to at("2026-12-07T09:00:00Z"))
        val gone = engine.timesheetDocumentId("jane", "2026-11-30", zone)!!
        val nobody = engine.timesheetDocumentId("abcdefgh12", "2026-11-30", zone)!!
        val change = mapOf(
            "settings" to listOf(
                signedSheet(gone, "jane", "2026-11-30", "2026-12-06", *signed, "exportedAt" to at("2026-12-07T10:00:00Z")),
                signedSheet(nobody, "abcdefgh12", "2026-11-30", "2026-12-06", *signed, "exportedAt" to at("2026-12-07T09:30:00Z")),
                signedSheet(engine.timesheetDocumentId("jane", "2026-11-23", zone)!!, "jane", "2026-11-23", "2026-11-29", *signed),
            ),
            "deletedPeople" to listOf(doc("jane", "displayName" to "Jane Smith", "personIds" to listOf("jane"), "deletedAt" to at("2026-12-08T08:00:00Z"))),
        )
        val users = ready(data("ada", change = change).userTimesheets)
        assertEquals(listOf(gone to "Former: Jane Smith", nobody to "Unknown person · ABCDEFGH"), users.exported.map { it.documentId to it.name })
        assertEquals(listOf(LeftPerson("Former person"), LeftPerson(null)), users.exported.map { it.left })
        assertEquals(listOf("—", "—"), users.exported.map { it.lineManager })
        assertTrue("a sheet nobody exported is nobody's to sign off", users.awaiting.isEmpty() && users.signed.isEmpty())
        assertEquals("a line manager sees only their own people", emptyList<SheetRow>(), ready(data("mia", change = change).userTimesheets).exported)
    }

    /** The organisation's creator is its Super Admin without the stored flag, so nobody signs after them. */
    @Test fun theCreatorsSignedSheetWaitsForNobody() = runTest(timeout = 120.seconds) {
        val sheet = doc(
            engine.timesheetDocumentId("ada", "2026-11-30", zone)!!, "userId" to "ada", "weekStart" to at("2026-11-30T00:00:00Z"), "weekEnd" to at("2026-12-06T23:59:00Z"),
            "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06", "operativeSignedAt" to at("2026-12-07T09:00:00Z"), "operativeSignedByName" to "Ada Admin",
        )
        suspend fun buckets(vararg creator: Pair<String, Any?>) = list(data("ada", change = mapOf(
            "settings" to listOf(sheet), "organization" to listOf(organization.copy(data = JsonObject(organization.data + doc("orgA", *creator).data))),
        ))).let { mine -> (mine.pending + mine.past).filter { it.documentId == sheet.id }.map { it.bucket }.distinct() }
        assertEquals("an admin with a line manager's signature to come", listOf("awaiting"), buckets("creatorUserId" to "mia"))
        assertEquals(listOf("signed"), buckets("creatorUserId" to "ada"))
    }

    @Test fun theSheetShowsItsEntriesAndSignaturesButNoTotalWithoutASnapshot() = runTest(timeout = 120.seconds) {
        val sheetId = engine.timesheetDocumentId("ollie", "2026-11-30", zone)!!
        val sheet = ready(data("mia").sheet(sheetId, "ollie", null, null))
        assertEquals("Ollie Op", sheet.personName)
        assertEquals(true, sheet.operativeSigned)
        assertEquals(false, sheet.managerSigned)
        assertEquals("2026-12-07", sheet.operativeSignedDayKey)
        assertEquals(true, sheet.payVisible)
        assertEquals(listOf("Fuel"), sheet.expenses.map { it.title })
        assertEquals("£20.00", sheet.expenses.single().amount)
        assertNull(sheet.total)
    }

    /** Known issue #401: whose turn it is, the leave of the pay run and the payment run, on the person's own sheet. */
    @Test fun thePersonsOwnSheetSaysWhoseTurnItIsAndShowsTheirLeave() = runBlocking<Unit> {
        val leave = doc("h1", "userId" to "ollie", "startDate" to at("2026-12-01T00:00:00Z"), "endDate" to at("2026-12-02T00:00:00Z"), "status" to "Approved", "timeSlot" to "FULL DAY")
        val waiting = leave.copy(id = "h2", data = JsonObject(leave.data + ("status" to JsonPrimitive("Pending"))))
        val id = engine.timesheetDocumentId("ollie", "2026-11-30", zone)!!
        suspend fun opened(change: Map<String, List<StoredDocument>>, person: String = "ollie") =
            data(person, change = change).sheet(id, "ollie", null, null).first { it is PayLoad.RulesUnavailable || (it as? PayLoad.Ready)?.value?.let { s -> s.cards != null || person != "ollie" } == true }
                .let { (it as PayLoad.Ready).value }

        val sheet = opened(mapOf("holidayBookings" to listOf(leave, waiting)))
        val cards = sheet.cards!!
        assertEquals(OwnSheetStatus("Waiting for Mia Manager to sign off", "waiting"), cards.status)
        assertEquals(listOf("2026-12-01", "2026-12-02"), cards.leave.map { it.dayKey })
        assertEquals("Annual leave (full day) · 07:30–16:00", cards.leave.first().label)
        assertEquals(false, cards.rulesUnavailable)
        assertNull(cards.changes)
        assertEquals(emptyList<EarlierVersion>(), cards.earlier)
        assertEquals(listOf(SheetPayRun(week = "In arrears: Monday to Sunday (of the previous week)", payoutWeekday = "Friday")), sheet.payRuns!!.runs)

        val unsigned = doc(id, "userId" to "ollie", "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06")
        assertEquals(OwnSheetStatus("Your turn: sign your timesheet", "action"), opened(mapOf("settings" to listOf(unsigned))).cards!!.status)
        val theirs = opened(emptyMap(), person = "mia")
        assertNull("a reviewer's page has its own cards", theirs.cards)
        assertNull(theirs.payRuns)
    }

    /** Runs on fixed days of the month, through the real rulebook: each run's days, and its own payment date when one is set. */
    @Test fun theirSheetListsTheRunsOfFixedDaysWithTheirPayouts() = runBlocking<Unit> {
        val id = engine.timesheetDocumentId("ollie", "2026-12-01", zone)!!
        val fixedDays = doc(
            "orgA", "name" to "Acme Build", "countryCode" to "GB", "currencyCode" to "GBP",
            "invoicing" to mapOf(
                "paymentRunMode" to "date_ranges", "paymentDateMode" to "specific_dates",
                "paymentRunDateRanges" to listOf(mapOf("startDay" to 1, "endDay" to 15), mapOf("startDay" to 16, "endDay" to 31)),
                "paymentDates" to listOf("20", ""), "noteToUsers" to "Send price work by Thursday.",
            ),
        )
        val unsigned = doc(id, "userId" to "ollie", "weekStartKey" to "2026-12-01", "weekEndKey" to "2026-12-15")
        val runs = data("ollie", change = mapOf("organization" to listOf(fixedDays), "settings" to listOf(unsigned))).sheet(id, "ollie", null, null)
            .first { it is PayLoad.RulesUnavailable || (it as? PayLoad.Ready)?.value?.payRuns != null }.let { (it as PayLoad.Ready).value.payRuns!! }
        assertEquals(listOf(SheetPayRun(days = "1" to "15", payoutDay = "20"), SheetPayRun(days = "16" to "31")), runs.runs)
        assertEquals("Send price work by Thursday.", runs.note)
    }

    /** Known issue #575: My Timesheets opens a sheet kept under an older login as the person's own, so it can be signed. */
    @Test fun anOlderLoginsSheetOpensFromMyTimesheetsToBeSigned() = runBlocking<Unit> {
        val id = engine.timesheetDocumentId("old-ollie", "2026-11-30", zone)!!
        val sheet = doc(id, "userId" to "old-ollie", "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06")
        val people = users.map { if (it.id == "ollie") StoredDocument("ollie", JsonObject(it.data + ("formerUserIds" to JsonArray(listOf(JsonPrimitive("old-ollie")))))) else it }
        val pay = data("ollie", change = mapOf("users" to people, "settings" to listOf(sheet)))
        val mine = list(pay)
        val row = (mine.pending + mine.past).single { it.documentId == id }
        assertTrue("that run once, not an empty one beside it", mine.past.count { it.startDayKey == row.startDayKey } == 1)
        assertEquals(listOf(id, "ollie"), listOf(row.documentId, row.personId))
        val opened = ready(pay.sheet(row.documentId, row.personId, row.startDayKey, row.endDayKey))
        assertNotNull(opened.signing)
        assertEquals(false, opened.signElsewhere)
        // Price work and expenses go on that login's sheet too, for either of the person's ids.
        val entries = opened.ownEntries!!
        assertEquals(listOf(id, "ollie", setOf("ollie", "old-ollie")), entries.request.let { listOf(it.documentId, it.personId, it.ownerUserIds.toSet()) })
        assertEquals(listOf(true, false, true), listOf(entries.mayAdd, entries.mayAddLate, entries.mayEdit))
    }

    @Test fun payeClaimsAreTheRulebooksRowsAndTotal() = runTest(timeout = 120.seconds) {
        val claims = ready(data("mia").claims("pat", "priceWork", "2026-11-26", "2026-12-25"))
        assertEquals(true, claims.visible)
        assertEquals(listOf("Tiling"), claims.rows.map { it.title })
        assertEquals("£120.00", claims.rows.single().figure)
        assertEquals("Needs review", claims.rows.single().reviewLabel)
        assertEquals("£120.00", claims.total)
    }

    /** Ollie is self-employed: his page, and Mia's page of him, list the expense on his timesheet, read only. */
    @Test fun aSelfEmployedPersonsClaimsComeFromTheirTimesheets() = runTest(timeout = 120.seconds) {
        for (viewer in listOf("ollie", "mia")) {
            val claims = ready(data(viewer).claims("ollie", "expense", "2026-11-26", "2026-12-25"))
            assertEquals(viewer, listOf(true, false, false), listOf(claims.visible, claims.paye, claims.writable))
            val row = claims.timesheets!!.rows.single()
            assertEquals(viewer, listOf("Fuel", "£20.00", "2 Dec", "£20.00"), listOf(row.title, row.figure, row.dates, claims.timesheets!!.total))
        }
        assertEquals("none on it", emptyList<TimesheetClaim>(), ready(data("ollie").claims("ollie", "priceWork", "2026-11-26", "2026-12-25")).timesheets!!.rows)
    }

    @Test fun payeRangesComeFromThePayday() = runTest(timeout = 120.seconds) {
        val ranges = ready(data("mia").ranges("pat"))
        assertEquals(true, ranges.paye)
        assertEquals("PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec", ranges.current?.label)
        assertEquals("2026-10-26", ranges.past.first().start)
        // `formatPayePayrunDay`, as iOS `OvertimeScreenSupport.rangeTitle` and "Paid {day}".
        assertEquals("26 Oct – 25 Nov", ranges.past.first().title)
        assertEquals("Paid 25 Nov", ranges.past.first().paidText)
        assertEquals(listOf("Add Price Work", "Custom date range", false), listOf(ranges.addLabels["priceWork"], ranges.words.customRange, ranges.mine))
        // Custom date range opens on the organisation's today.
        assertEquals("2026-12-08", ranges.todayKey)
    }

    /** Past PAYE payruns' "SAVED OVERTIME REPORTS" (G73): the range title and `overtimeReportRows`, for whom the viewer may see. */
    @Test fun pastPayrunsListTheSavedOvertimeReports() = runTest(timeout = 120.seconds) {
        val reports = ready(data("mia").overtimeReports("pat"))
        assertFalse(reports.failed)
        assertEquals(listOf("r1"), reports.items.map { it.id })
        assertEquals("26 Oct – 25 Nov", reports.items.single().rangeTitle)
        assertEquals("Total overtime: 2.5h", reports.items.single().rows.text("total"))
        // Ollie may not see Pat's overtime: no reports, and no read.
        assertTrue(ready(data("ollie").overtimeReports("pat")).items.isEmpty())
    }

    /** Whether a saved report still matches (`overtimeReportCheck`, 1.194.2): checked over its own days, not the payrun that runs now. */
    @Test fun aSavedOvertimeReportIsCheckedAgainstTheBookingsOfItsOwnDays() = runTest(timeout = 120.seconds) {
        // 07:00 to 18:00 on a Monday: past both ends of the working day. On a job: `parseBookingDocument` rejects a booking without one.
        fun longDay(date: String) = mapOf("bookings" to listOf(
            doc("b1", "operativeId" to "pat", "projectId" to "p1", "date" to at("${date}T00:00:00Z"), "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:00", "workEndTime" to "18:00", "status" to "Confirmed"),
        ))
        // The test's clock jumps over the page's ten-second wait while the real engine is still answering, so "not read" can come
        // first and the answer after it, as on a slow phone: the answer is what is waited for.
        val waiting = setOf(OvertimeReportCheck.Checking, OvertimeReportCheck.Unread)
        suspend fun item(change: Map<String, List<StoredDocument>>) = ready(data("mia", change = change).overtimeReports("pat").filter { load ->
            (load as? PayLoad.Ready)?.value?.items?.none { it.check in waiting } != false
        }).items.single()
        assertEquals(OvertimeReportCheck.UpToDate, item(emptyMap()).check)
        assertEquals("overtime of another payrun", OvertimeReportCheck.UpToDate, item(longDay("2026-12-07")).check)
        val changed = item(longDay("2026-11-09"))
        assertEquals("booked on one of its days since", OvertimeReportCheck.OutOfDate, changed.check)
        assertEquals("Out of date", changed.outOfDateLabel)
        assertEquals("Out of date: a booking changed after this report was generated. Generate a replacement report.", changed.rows.text("outOfDateNote"))
        assertEquals("and the first says nothing of it", "", item(emptyMap()).rows.text("outOfDateNote"))
    }

    @Test fun theOvertimeUsersAreTheLineManagersReports() = runTest(timeout = 120.seconds) {
        assertEquals(listOf("ollie", "pat"), ready(data("mia").overtimePeople).map { it.id })
        // With their pay type, from the users row and, with private pay on, from the pay profile.
        for (mia in listOf(data("mia"), data("mia", change = stripped, config = privatePay))) {
            val known = ready(mia.overtimePeople.filter { load -> (load as? PayLoad.Ready)?.value?.all { it.paye != null } != false })
            assertEquals(listOf("Ollie Op" to false, "Pat Paye" to true), known.map { it.name to it.paye })
        }
    }

    private val requests = mapOf("overtimeRequests" to listOf(
        doc("REQ-1", "userId" to "pat", "status" to "pending", "rangeStart" to "2026-10-26", "rangeEnd" to "2026-11-25", "createdAt" to at("2026-12-01T09:00:00Z"),
            "lines" to listOf(mapOf("bookingId" to "b1", "collection" to "bookings", "dayKey" to "2026-11-02", "action" to "keep"))),
        doc("REQ-2", "userId" to "pat", "status" to "approved", "rangeStart" to "2026-09-26", "rangeEnd" to "2026-10-25", "createdAt" to at("2026-11-01T09:00:00Z")),
    ))

    /** The ranges page's "Waiting for approval" (`overtimeRequestTitle`). */
    @Test fun aWaitingRequestIsListedForWhoeverMaySeeIt() = runTest(timeout = 120.seconds) {
        val mia = data("mia", change = requests)
        assertEquals(listOf(OvertimeWaiting("REQ-1", "Overtime request · 26 Oct – 25 Nov", 1, "2026-10-26", "2026-11-25")), ready(mia.overtimeWaiting("pat")))
        assertTrue(ready(data("ollie", change = requests).overtimeWaiting("pat")).isEmpty())
    }

    /** Known issue #1227: claims this phone never read are not "none". */
    @Test fun claimsThatWereNotReadAreNotNone() = runTest(timeout = 120.seconds) {
        suspend fun unread(drop: Set<String>): NotRead? {
            val page = data("mia", fromCache = true, drop = drop).claims("pat", "priceWork", "2026-11-26", "2026-12-25").first { it !is PayLoad.Loading }
            assertTrue("got $page", page is PayLoad.Ready)
            return (page as PayLoad.Ready).unread
        }
        assertEquals(NotRead.WAITING, unread(setOf("priceWorkItems")))
        assertNull(unread(emptySet()))
    }

    /** Known issue #1410: the same for the timesheet lists and their counts, and for the people of Users' overtime. */
    @Test fun timesheetListsThatWereNotReadAreNotNone() = runTest(timeout = 120.seconds) {
        suspend fun <T> unread(flow: Flow<PayLoad<T>>): NotRead? = (flow.first { it !is PayLoad.Loading } as PayLoad.Ready).unread
        val offline = data("mia", fromCache = true, drop = setOf("settings"))
        assertEquals(NotRead.WAITING, unread(offline.userTimesheets))
        val landing = ready(offline.landing.filter { (it as? PayLoad.Ready)?.offline == true })
        assertEquals("no 0 of what nobody read", listOf(null, null, null), listOf(landing.awaiting, landing.signed, landing.exported))
        val own = data("ollie", fromCache = true, drop = setOf("settings")).myTimesheets.filter { (it as? PayLoad.Ready)?.value?.ownPay == null }
        assertEquals(NotRead.WAITING, unread(own))
        // This phone's own copy of them is something to show.
        assertNull(unread(data("mia", fromCache = true).userTimesheets))
        assertNull(unread(data("ollie", fromCache = true).myTimesheets.filter { (it as? PayLoad.Ready)?.value?.ownPay == null }))
        // The server says there are none.
        assertNull(unread(data("mia", drop = setOf("settings")).userTimesheets))
    }

    /** Nobody has said it was never saved, so the page does not show it as a new one (iOS `periodLoadFailed`). */
    @Test fun aSheetThePhoneHoldsNoCopyOfOfflineIsUnread() = runTest(timeout = 120.seconds) {
        val sheetId = engine.timesheetDocumentId("ollie", "2026-12-07", zone)!!
        val result = data("ollie", fromCache = true, drop = setOf("settings"), config = null).sheet(sheetId, "ollie", "2026-12-07", "2026-12-13")
            .first { it !is PayLoad.Loading }
        assertTrue("got $result", result is PayLoad.Ready)
        result as PayLoad.Ready
        assertFalse(result.value.exists)
        assertTrue(result.value.unread)
        assertTrue(result.offline)
    }

    @Test fun anUnreadOrganisationGivesNoPaydayBannerAndNoRanges() = runTest(timeout = 120.seconds) {
        val pay = data("mia", fromCache = true, drop = setOf("organization"))
        val hub = pay.overtimeHub.first { it !is PayLoad.Loading }
        assertTrue("got $hub", hub is PayLoad.Ready)
        assertNull((hub as PayLoad.Ready).value.banner)
        assertTrue(hub.offline)
        assertEquals(PayLoad.RulesUnavailable, pay.ranges("pat").first { it !is PayLoad.Loading })
    }

    // MARK: - Private pay on: the pay type is on `payProfiles`, not on the users row (known issue #625)

    private val privatePay = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))
    private val stripped = mapOf(
        "users" to users.map { it.copy(data = JsonObject(it.data - "employmentType")) },
        "payProfiles" to users.map { StoredDocument(it.id, JsonObject(mapOf("userId" to JsonPrimitive(it.id), "employmentType" to it.data.getValue("employmentType")))) },
    )

    @Test fun withPrivatePayOnAPayePersonHasOvertimeAndNoTimesheets() = runTest(timeout = 120.seconds) {
        val pat = data("pat", change = stripped, config = privatePay)
        val landing = ready(pat.landing.filter { (it as? PayLoad.Ready)?.value?.ownPay == null })
        assertEquals(listOf(false, true, true), listOf(landing.showsMine, landing.overtimeButton, landing.overtimeMine))
        assertEquals(true, ready(pat.overtimeHub).mine)
        assertEquals(listOf(true, true), ready(pat.ranges("pat")).let { listOf(it.visible, it.paye) })
        val claims = ready(pat.claims("pat", "priceWork", "2026-11-26", "2026-12-25"))
        assertEquals(listOf(true, true), listOf(claims.paye, claims.writable))
        assertEquals(listOf("pw1"), claims.rows.map { it.id })
        assertEquals(listOf("r1"), ready(pat.overtimeReports("pat")).items.map { it.id })
        assertTrue(ready(pat.overtimeLines("pat", "2026-11-26", "2026-12-25")).visible)
    }

    @Test fun withPrivatePayOnASelfEmployedPersonKeepsTheirTimesheets() = runTest(timeout = 120.seconds) {
        val ollie = data("ollie", change = stripped, config = privatePay)
        val landing = ready(ollie.landing.filter { (it as? PayLoad.Ready)?.value?.ownPay == null })
        assertEquals(listOf(true, false), listOf(landing.showsMine, landing.overtimeMine))
        assertFalse(ready(ollie.ranges("ollie")).visible)
    }

    // MARK: - A line manager on somebody's sheet (A67): the person's bookings and pay, read by the page itself

    /**
     * Known issue #1981, through the real rulebook: Ollie added a receipt, under the login he has now, to a sheet kept under his older one.
     * Failed before: his line manager's page had no file to open. A file of somebody else's stays out.
     */
    @Test fun aReceiptAddedUnderThePresentLoginIsOnAnOlderLoginsSheet() = runTest(timeout = 120.seconds) {
        val id = engine.timesheetDocumentId("old-ollie", "2026-11-30", zone)!!
        val files = listOf("ollie", "old-ollie", "pat").map { who ->
            mapOf("path" to "organizations/orgA/payeClaims/$who/${who}_1796200000000.jpg", "name" to "Receipt", "kind" to "photo", "contentType" to "image/jpeg")
        }
        val sheet = doc(
            id, "userId" to "old-ollie", "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06",
            "expenseEntries" to listOf(mapOf("id" to "e1", "title" to "Fuel", "amount" to 20.0, "date" to at("2026-12-02T12:00:00Z"), "evidence" to files)),
        )
        val people = users.map { if (it.id == "ollie") StoredDocument("ollie", JsonObject(it.data + ("formerUserIds" to JsonArray(listOf(JsonPrimitive("old-ollie")))))) else it }
        suspend fun fuel(viewer: String) =
            ready(data(viewer, change = mapOf("users" to people, "settings" to listOf(sheet))).sheet(id, "ollie", "2026-11-30", "2026-12-06")).expenses.single()
        val reviewed = fuel("mia")
        assertEquals(files.take(2).map { it["path"] }, reviewed.evidence.map { it.text("path") })
        assertEquals("2 pieces of evidence", reviewed.evidenceCount)
        assertEquals("his own page counts them too", "2 pieces of evidence", fuel("ollie").evidenceCount)
    }

    /** Ollie and Mia were each at work on Wednesday 2 December: only his day is on his sheet. */
    private val booked = mapOf(
        "projects" to listOf(doc("p1", "jobNumber" to "J-1", "siteName" to "Station Rd", "isLive" to true)),
        "bookings" to listOf("ollie", "mia").map { who ->
            doc("b-$who", "operativeId" to who, "projectId" to "p1", "date" to at("2026-12-02T00:00:00Z"), "timeSlot" to "FULL DAY", "status" to "Confirmed")
        },
    )
    private val dayPay = FirestoreJson.document(mapOf("payBasis" to "day", "dayRate" to 255))

    private suspend fun miaReviewsOllie(change: Map<String, List<StoredDocument>>, config: JsonObject) {
        val id = engine.timesheetDocumentId("ollie", "2026-11-30", zone)!!
        val sheet = ready(data("mia", change = booked + change, config = config).sheet(id, "ollie", "2026-11-30", "2026-12-06").filter { (it as? PayLoad.Ready)?.value?.manager.let { m -> m != null && m.wait == null } || it is PayLoad.RulesUnavailable })
        val managed = sheet.manager!!
        assertEquals(listOf(listOf("op-b-ollie-normal", "2026-12-02", "J-1 · Station Rd", "£255.00")), managed.lines.map { listOf(it.id, it.dayKey, it.title, it.amount) })
        assertEquals(listOf(true, true), managed.lines.single().let { listOf(it.canApprove, it.canRemoveBooking) })
        // His expense is on the total: the rulebook's reader gives one nobody decided as approved.
        assertEquals(listOf("£255.00", "£20.00", "£275.00"), managed.totals!!.let { listOf(it.labour, it.expenses, it.total) })
        assertEquals(ManagerSignOff.Open(again = false, enabled = true, decisionsPending = false), managed.signOff)
        assertEquals("Mia Manager", managed.signerName)
        assertEquals(listOf("b-ollie"), managed.request.inputs.bookings.map { it.text("id") })
        assertNull("her page, not his own", sheet.signing)
    }

    @Test fun aLineManagerSeesThePersonsLabourTotalAndSignOff() = runTest(timeout = 120.seconds) {
        miaReviewsOllie(mapOf("users" to users.map { if (it.id == "ollie") it.copy(data = JsonObject(it.data + dayPay)) else it }), config = JsonObject(emptyMap()))
    }

    /** Ollie's pay is on his pay profile alone, which his line manager reads by its id. */
    @Test fun withPrivatePayOnALineManagerSeesTheSameLabourAndSignOff() = runTest(timeout = 120.seconds) {
        val profiles = stripped.getValue("payProfiles").map { if (it.id == "ollie") it.copy(data = JsonObject(it.data + dayPay)) else it }
        miaReviewsOllie(stripped + ("payProfiles" to profiles), config = privatePay)
    }

    @Test fun withPrivatePayOnALineManagerSeesEachPersonsPayType() = runTest(timeout = 120.seconds) {
        val mia = data("mia", change = stripped, config = privatePay)
        assertEquals(listOf(true, false), listOf("pat", "ollie").map { ready(mia.ranges(it)).paye })
        assertEquals(listOf("pw1"), ready(mia.claims("pat", "priceWork", "2026-11-26", "2026-12-25")).rows.map { it.id })
    }

    @Test fun anOperativeCannotOpenSomeoneElsesOvertime() = runTest(timeout = 120.seconds) {
        val pay = data("ollie")
        assertFalse(ready(pay.ranges("pat")).visible)
        assertFalse(ready(pay.overtimeLines("pat", "2026-11-26", "2026-12-25")).visible)
    }
}
