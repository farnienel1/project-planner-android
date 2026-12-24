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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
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
                    is PlannedQuery.Where -> docs.filter { (it.data[q.field] as? JsonPrimitive)?.content in q.values }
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
        config: JsonObject? = JsonObject(emptyMap()),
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
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
        return PayData(engine, org, listener, session, scope, nowMs = now, offlineWaitMs = 200, platformConfig = config?.let { flowOf(PlatformConfigSnapshot(it, fromCache = false, failed = false)) })
    }

    private suspend fun <T> ready(flow: Flow<PayLoad<T>>): T {
        val result = flow.first { it !is PayLoad.Loading }
        assertTrue("got $result", result is PayLoad.Ready)
        return (result as PayLoad.Ready).value
    }

    @Test fun aManagerSeesOperativeTimesheetsWithTheirCounts() = runTest(timeout = 120.seconds) {
        val landing = ready(data("mia").landing.filter { (it as? PayLoad.Ready)?.value?.awaiting != null || it is PayLoad.RulesUnavailable })
        assertEquals("Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec", landing.run.label)
        assertEquals(true, landing.showsUsers)
        assertEquals(false, landing.seesEvery)
        // Mia is PAYE: no My Timesheets (`showsMyTimesheets`), but the Overtime button for her team and herself.
        assertEquals(false, landing.showsMine)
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
        val mine = ready(pay.myTimesheets)
        assertEquals(engine.timesheetDocumentId("ollie", "2026-12-07", zone), mine.currentDocumentId)
        assertEquals(listOf("awaiting"), mine.pending.map { it.bucket })
        assertTrue(mine.past.isEmpty())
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
        assertEquals(original, ready(data("ollie", change = mapOf("settings" to listOf(exported))).myTimesheets).currentDocumentId)
        assertEquals("${original}_rev1", ready(data("ollie", change = mapOf("settings" to listOf(exported, revision))).myTimesheets).currentDocumentId)
    }

    /** The organisation's creator is its Super Admin without the stored flag, so nobody signs after them. */
    @Test fun theCreatorsSignedSheetWaitsForNobody() = runTest(timeout = 120.seconds) {
        val sheet = doc(
            engine.timesheetDocumentId("ada", "2026-11-30", zone)!!, "userId" to "ada", "weekStart" to at("2026-11-30T00:00:00Z"), "weekEnd" to at("2026-12-06T23:59:00Z"),
            "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06", "operativeSignedAt" to at("2026-12-07T09:00:00Z"), "operativeSignedByName" to "Ada Admin",
        )
        suspend fun buckets(vararg creator: Pair<String, Any?>) = ready(data("ada", change = mapOf(
            "settings" to listOf(sheet), "organization" to listOf(organization.copy(data = JsonObject(organization.data + doc("orgA", *creator).data))),
        )).myTimesheets).let { mine -> (mine.pending + mine.past).map { it.bucket } }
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

    /** Known issue #575: My Timesheets opens a sheet kept under an older login as the person's own, so it can be signed. */
    @Test fun anOlderLoginsSheetOpensFromMyTimesheetsToBeSigned() = runBlocking<Unit> {
        val id = engine.timesheetDocumentId("old-ollie", "2026-11-30", zone)!!
        val sheet = doc(id, "userId" to "old-ollie", "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06")
        val people = users.map { if (it.id == "ollie") StoredDocument("ollie", JsonObject(it.data + ("formerUserIds" to JsonArray(listOf(JsonPrimitive("old-ollie")))))) else it }
        val pay = data("ollie", change = mapOf("users" to people, "settings" to listOf(sheet)))
        val mine = ready(pay.myTimesheets)
        val row = (mine.pending + mine.past).single()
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

    @Test fun payeRangesComeFromThePayday() = runTest(timeout = 120.seconds) {
        val ranges = ready(data("mia").ranges("pat"))
        assertEquals(true, ranges.paye)
        assertEquals("PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec", ranges.current?.label)
        assertEquals("2026-10-26", ranges.past.first().start)
        // `formatPayePayrunDay`, as iOS `OvertimeScreenSupport.rangeTitle` and "Paid {day}".
        assertEquals("26 Oct – 25 Nov", ranges.past.first().title)
        assertEquals("25 Nov", ranges.past.first().paidDay)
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

    @Test fun theOvertimeUsersAreTheLineManagersReports() = runTest(timeout = 120.seconds) {
        assertEquals(listOf("ollie", "pat"), ready(data("mia").overtimePeople).map { it.id })
    }

    @Test fun aNeverSavedSheetOfflineShowsEmptyAndOffline() = runTest(timeout = 120.seconds) {
        val sheetId = engine.timesheetDocumentId("ollie", "2026-12-07", zone)!!
        val result = data("ollie", fromCache = true, drop = setOf("settings"), config = null).sheet(sheetId, "ollie", "2026-12-07", "2026-12-13")
            .first { it !is PayLoad.Loading }
        assertTrue("got $result", result is PayLoad.Ready)
        result as PayLoad.Ready
        assertFalse(result.value.exists)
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
