package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Whose pay type the Timesheets and overtime pages decide on (known issue #625). With private pay on, a users row holds
 * no `employmentType` and `parseUserDocument` reads it as self-employed; the type is on `payProfiles/{id}`. The rules
 * answer here as the rulebook does for these people; the real rules are asked in `PayDataTest` on the emulator.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnPayTypeTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun JsonElement.type(): String? = (jsonObject["employmentType"] as? JsonPrimitive)?.contentOrNull
    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
    private val empty = JsonArray(emptyList())
    private fun list(vararg ids: String) = JsonArray(ids.map(::JsonPrimitive))

    /** Mia manages Pia and Sam. Mia and Pia are PAYE, Sam is self-employed. */
    private val types = mapOf("mia" to "paye", "pia" to "paye", "sam" to "self_employed")
    private fun users(privatePay: Boolean) = types.map { (id, type) ->
        StoredDocument(id, if (privatePay) json("""{"email":"$id@example.test"}""") else json("""{"email":"$id@example.test","employmentType":"$type"}"""))
    }
    private val profiles = types.mapValues { (_, type) -> json("""{"employmentType":"$type"}""") }

    /** Also [SavedReportCheckTest]'s. */
    internal val rules: Map<String, (JsonArray) -> JsonElement> = figureDateAnswers + mapOf<String, (JsonArray) -> JsonElement>(
        *otherCompanyAnswers,
        "parseUserDocument" to { a -> JsonObject(mapOf("id" to a[0], "employmentType" to JsonPrimitive("self_employed")) + readEmploymentChange(a[1].jsonObject)) },
        "securitySwitchOn" to { a -> JsonPrimitive(((a[0] as? JsonObject)?.get(a[2].jsonPrimitive.content) as? JsonPrimitive)?.content == "true") },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "dayKeyInOrganizationZone" to { JsonPrimitive("2026-12-08") },
        "addCalendarDayKeys" to { JsonPrimitive("2026-12-09") },
        "organizationDayStartMs" to { JsonPrimitive(1796774400000) },
        "parseOrganizationDocument" to { a -> a[1] },
        "taskViewerRole" to { json("{}") },
        "effectivePermissions" to { json("{}") },
        "personIdSet" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id"))) },
        "bookingIdsForAccount" to { empty },
        "ownReadIdsForAccount" to { empty },
        "formerLoginReadIds" to { JsonArray(emptyList()) },
        "parseInvoicing" to { json("""{"paymentDateMode":"recurring","recurringPaymentDay":"friday"}""") },
        "capitalizeTimesheetWeekday" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.replaceFirstChar(Char::uppercase)) },
        "activePaymentRunSummary" to { json("""{"start":"2026-12-07","end":"2026-12-13","label":"7 – 13 Dec"}""") },
        "paymentRunHoldingDay" to { json("""{"startDayKey":"2026-12-07","endDayKey":"2026-12-13"}""") },
        "resolveOrganizationCurrency" to { JsonPrimitive("GBP") },
        "rosterPeople" to { a -> obj("people" to a[0], "userIdAliases" to json("{}")) },
        "timesheetSelfSigned" to { JsonPrimitive(false) },
        "isOrganizationSuperAdmin" to { JsonPrimitive(false) },
        "canOpenUserTimesheets" to { a -> JsonPrimitive(a[0].jsonObject.getValue("viewer").jsonObject.getValue("id").jsonPrimitive.content == "mia") },
        "seesEveryUserTimesheet" to { JsonPrimitive(false) },
        "exportedTimesheetHistorySubjects" to { empty },
        "userTimesheetSubjects" to { empty },
        "OVERTIME_HUB_LABEL" to { JsonPrimitive("Overtime, Expenses & Price Work") },
        "OVERTIME_MINE_LABEL" to { JsonPrimitive("My Overtime") },
        "OVERTIME_USERS_LABEL" to { JsonPrimitive("Users' Overtime") },
        "TIMESHEET_EXPORT_PAY_LOADING_MESSAGE" to { JsonPrimitive("Loading pay details…") },
        "payePaydayBanner" to { JsonNull },
        // The pay type rules.
        "showsMyTimesheets" to { a -> JsonPrimitive(a[0].type() != "paye") },
        "isPayeAccount" to { a -> JsonPrimitive(a[0].type() == "paye") },
        "overtimeHubAccess" to { a ->
            val viewer = a[0].jsonObject.getValue("viewer")
            val mine = viewer.type() == "paye"
            val users = viewer.jsonObject.getValue("id").jsonPrimitive.content == "mia"
            obj("showButton" to JsonPrimitive(mine || users), "mine" to JsonPrimitive(mine), "users" to JsonPrimitive(users))
        },
        "overtimeUserSubjects" to { a -> if (a[0].jsonObject.getValue("id").jsonPrimitive.content == "mia") list("pia", "sam") else empty },
        // The pay profiles.
        "PAY_PROFILES_COLLECTION" to { JsonPrimitive("payProfiles") },
        "payProfileReadPlan" to { a ->
            val id = a[0].jsonObject.getValue("id").jsonPrimitive.content
            obj("kind" to JsonPrimitive("documents"), "ids" to if (id == "mia") list("mia", "pia", "sam") else list(id))
        },
        "payProfilePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        "parsePayProfileDocument" to { a -> obj("subjectId" to a[0], "fields" to a[1]) },
        "personPayProfileIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id"))) },
        "personPayProfile" to { a -> a[1].jsonArray.firstOrNull { it.jsonObject["subjectId"] == a[0].jsonObject["id"] } ?: JsonNull },
        "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + a[1].jsonObject.getValue("fields").jsonObject) },
        // The PAYE pages.
        "payePayrunPeriod" to { JsonNull },
        "payePastPayruns" to { empty },
        "PAYE_PAYDAY_NOT_SET_MESSAGE" to { JsonPrimitive("Not set") },
        "formatPayePayrunDay" to { a -> a[0] },
        "PAYE_PAGES_COPY" to { json("""{"currentPayrun":"Current","pastPayruns":"Past","customRange":"Custom","noPastPayruns":"None yet","rangeStart":"Start","rangeEnd":"End","savedOvertimeReports":"Saved","savedReportsForRange":"Saved here","savedReportsFailed":"Not loaded","savedReportSaving":"saving…","savedReportChecking":"Checking…","savedReportsUnchecked":"Not checked","waitingForApproval":"Waiting"}""") },
        "payeRangeText" to { a -> JsonPrimitive("${a[0].jsonObject.getValue("start").jsonPrimitive.content} – ${a[0].jsonObject.getValue("end").jsonPrimitive.content}") },
        "PRICE_WORK_ADD_LABEL" to { JsonPrimitive("Add Price Work") },
        "EXPENSE_ADD_LABEL" to { JsonPrimitive("Add Expense") },
        "timesheetClaimRows" to { empty },
        "canViewPayeClaims" to { JsonPrimitive(true) },
        "overtimePersonIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("person").jsonObject.getValue("id"))) },
        "PRICE_WORK_ITEMS_COLLECTION" to { JsonPrimitive("priceWorkItems") },
        "PAYE_CLAIM_REVIEWS_COLLECTION" to { JsonPrimitive("payeClaimReviews") },
        "PAYE_CLAIM_REPORTS_COLLECTION" to { JsonPrimitive("payeClaimReports") },
        "canWritePayeClaim" to { a -> JsonPrimitive(a[0] == a[1].jsonObject["userId"]) },
        "canReviewPayeClaims" to { JsonPrimitive(false) },
        "payeClaimsInRange" to { a -> a[0] },
        "payeClaimsLaterText" to { JsonNull },
        "payeClaimListRows" to { empty },
        "payeClaimsTotal" to { JsonPrimitive(0) },
        "formatMoney" to { JsonPrimitive("£0.00") },
        "payeClaimReportReady" to { JsonPrimitive(false) },
        "payeClaimReportsOfKind" to { a -> a[0] },
        "OVERTIME_REPORT_TOTAL_LABEL" to { JsonPrimitive("Total overtime") },
        "OVERTIME_NO_LINES_MESSAGE" to { JsonPrimitive("There is no overtime in this range.") },
        "payeOvertimeLines" to { empty },
        "overtimeLinesTotal" to { JsonPrimitive(0) },
        "formatOverviewHours" to { JsonPrimitive("0") },
        "bookingLoadStart" to { json("""{"startDayKey":null,"reload":false}""") },
        "bookingQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"bookings"}]}""") },
        "jobQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"projects"},{"kind":"all","collection":"smallWorks"}]}""") },
        // My Timesheets, which the landing's button reads: nothing is stored.
        "timesheetVersionsForPeriod" to { empty },
        "timesheetDocumentId" to { JsonPrimitive("timesheet_1") },
        "selectableTimesheetPaymentRunPeriods" to { empty },
        "payRunListStartDayKey" to { JsonNull },
        "parsePayeClaimReportDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "payeClaimReportRows" to { json("""{"period":"26 Oct – 25 Nov","totalAmount":"£120.00","itemCount":1,"generated":"11 Dec 2026, 12:00 by Pia"}""") },
        "parseOvertimeReportDocument" to { a -> JsonObject(mapOf("id" to a[0], "start" to JsonPrimitive("2026-10-26"), "end" to JsonPrimitive("2026-11-25"))) },
        "overtimeReportRows" to { json("""{"rows":[],"totalValue":"2.5h","generated":"8 Dec 2026, 10:00 by Pia"}""") },
        // The check of a saved report and the lines of its parts (1.194.2): the real answers are asked for on the emulator.
        "overtimeReportCheck" to { a -> OvertimeCanned.howFarRead(a) },
        "OVERTIME_REPORT_OUT_OF_DATE_LABEL" to { JsonPrimitive("Out of date") },
        "parseOvertimeReviewDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "overtimeReportsNewestFirst" to { a -> JsonArray(a[0].jsonArray.reversed()) },
        "parseOvertimeRequestDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "overtimePendingRequests" to { a -> OvertimeCanned.waiting(a) },
        "overtimeRequestTitle" to { a -> a[0].jsonObject.let { JsonPrimitive("Request ${it.getValue("start").jsonPrimitive.content}") } },
        "hasActiveLineManager" to { JsonPrimitive(true) },
        // Asked for on somebody else's page only.
        "canDecideOvertimeRequest" to { JsonPrimitive(true) },
        "overtimeEditableUntil" to { JsonPrimitive("2026-12-31") },
    )

    /**
     * The organisation's documents, answered as [FirestorePlannedListener] answers. [refused]: the server says no, which a
     * plan's document read reports as answered and not listed (only [PlannedRows.sources] says why), and a single document's
     * read as failed. [cached]: only the phone answers, with its copy unless it is [gone]. [silent]: nothing answers yet.
     * [organization] and the people can change.
     */
    private inner class Store(
        val privatePay: Boolean, var refused: Set<String> = emptySet(), var cached: Set<String> = emptySet(), var silent: Set<String> = emptySet(),
        var gone: Set<String> = emptySet(),
    ) : PlannedListener {
        val asked = mutableListOf<String>()
        val organization = MutableStateFlow(json("{}"))
        var reports = listOf("r1")
        var requests = emptyList<StoredDocument>()
        var requestsRefused = false

        /** Each list of rows comes from the server half a second after the phone's own empty copy. */
        var slowServer = false
        private fun profile(ids: List<String>, single: Boolean): Flow<PlannedRows> {
            asked += ids
            if (ids.any(silent::contains)) return flow { awaitCancellation() }
            return flowOf(PlannedRows(
                ids.filterNot { it in refused || it in gone }.mapNotNull { id -> profiles[id]?.let { StoredDocument(id, it) } },
                fromCache = ids.any { it in cached || (single && it in refused) }, failedSources = if (single) ids.count(refused::contains) else 0,
                refused = single && ids.any(refused::contains),
                sources = ids.map { if (it in refused) SourceAnswer.Refused else if (it in cached) SourceAnswer.Waiting else SourceAnswer.Server },
            ))
        }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val ids = queries.filterIsInstance<PlannedQuery.Documents>().filter { it.collection == "payProfiles" }.flatMap { it.ids }
            if (ids.isNotEmpty()) return profile(ids, single = false)
            if (queries.any { it.collection == "overtimeRequests" }) return flowOf(PlannedRows(if (requestsRefused) emptyList() else requests, false, failedSources = if (requestsRefused) 1 else 0))
            val reports = if (queries.any { it.collection in setOf("payeClaimReports", "overtimeReports") }) reports.map { StoredDocument(it, json("{}")) } else emptyList()
            // A phone with no copy first says "nothing", then the server answers (known issue #632).
            val answer = PlannedRows(reports, false, 0)
            return if (slowServer) flow { emit(PlannedRows(emptyList(), fromCache = true, failedSources = 0)); delay(500); emit(answer) } else flowOf(answer)
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(users(privatePay), false, 0))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = organization.map { PlannedRows(listOf(StoredDocument("orgA", it)), false, 0) }
        override fun listenDocument(path: String): Flow<PlannedRows> =
            if ("/payProfiles/" in path) profile(listOf(path.substringAfterLast('/')), single = true) else flowOf(PlannedRows(emptyList(), false, 0))
    }

    private fun switch(on: Boolean) = PlatformConfigSnapshot(obj("privatePay" to JsonPrimitive(on)), fromCache = false, failed = false)

    private class Pages(val pay: PayData, val work: OvertimeWork)

    private fun TestScope.pages(
        uid: String,
        privatePay: Boolean = true,
        store: Store = Store(privatePay),
        config: PlatformConfigSnapshot = switch(privatePay),
        configs: Flow<PlatformConfigSnapshot> = flowOf(config),
        rules: Map<String, (JsonArray) -> JsonElement> = this@OwnPayTypeTest.rules,
    ): Pages {
        val engine = CannedEngine(rules)
        val raw = users(privatePay).firstOrNull { it.id == uid }?.data ?: json("{}")
        val user = JsonObject(mapOf("id" to JsonPrimitive(uid), "employmentType" to JsonPrimitive("self_employed")) + raw)
        val session = Session(uid, "$uid@example.test", "orgA", "Acme", "Europe/London", "operative", user, raw)
        val now = { 1796724000000L }
        val org = OrganizationData(engine, store, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = now)
        val pay = PayData(engine, org, store, session, backgroundScope, nowMs = now, platformConfig = configs)
        return Pages(pay, OvertimeWork(engine, pay, org, store, session, now))
    }

    private suspend fun <T> ready(flow: Flow<PayLoad<T>>): T = when (val load = flow.first { it !is PayLoad.Loading }) {
        is PayLoad.Ready -> load.value
        else -> error("$load")
    }

    /** Runs [check] with the pay type on the users row (private pay off), then on the pay profile (on). */
    private fun bothWays(check: suspend TestScope.(privatePay: Boolean) -> Unit) = listOf(false, true).forEach { on ->
        runTest(UnconfinedTestDispatcher()) { check(on) }
    }

    private suspend fun Pages.landing() = ready(pay.landing.filter { (it as? PayLoad.Ready)?.value?.ownPay?.failed != false })

    // MARK: - Each place, with private pay off and on

    @Test fun myTimesheetsShowsForTheSelfEmployedOnly() = bothWays { on ->
        assertEquals("Pia is PAYE", false, pages("pia", on).landing().showsMine)
        assertEquals("Sam is self-employed", true, pages("sam", on).landing().showsMine)
        assertEquals("the pay day under the run", PayDay(weekday = "Friday"), pages("sam", on).landing().payDay)
    }

    /** Paid on days of the month: the days, and no line at all while the office has chosen none (or left them empty). */
    @Test fun noPayDaysChosenLeavesTheLineOut() = runTest(UnconfinedTestDispatcher()) {
        fun paid(days: String): Map<String, (JsonArray) -> JsonElement> =
            rules + ("parseInvoicing" to { _: JsonArray -> json("""{"paymentDateMode":"specific_dates","paymentDates":$days}""") })
        assertEquals(PayDay(days = listOf("1", "15")), pages("sam", rules = paid("[1,15]")).landing().payDay)
        assertEquals(null, pages("sam", rules = paid("[]")).landing().payDay)
        assertEquals(null, pages("sam", rules = paid("""["",""]""")).landing().payDay)
    }

    @Test fun thePayeOvertimeButtonAndHubFollowThePayType() = bothWays { on ->
        val pia = pages("pia", on)
        assertEquals(listOf(true, true), pia.landing().let { listOf(it.overtimeButton, it.overtimeMine) })
        assertEquals(true, ready(pia.pay.overtimeHub).mine)
        val sam = pages("sam", on)
        assertEquals(listOf(false, false), sam.landing().let { listOf(it.overtimeButton, it.overtimeMine) })
        assertEquals(false, ready(sam.pay.overtimeHub).mine)
    }

    @Test fun theirOwnPayrunsFollowThePayType() = bothWays { on ->
        assertEquals(listOf(true, true), ready(pages("pia", on).pay.ranges("pia")).let { listOf(it.visible, it.paye) })
        assertEquals("no overtime of his own", false, ready(pages("sam", on).pay.ranges("sam")).visible)
    }

    @Test fun theirOwnClaimsFollowThePayType() = bothWays { on ->
        assertEquals(listOf(true, true), ready(claims(pages("pia", on), "pia")).let { listOf(it.paye, it.writable) })
        assertEquals(false, ready(claims(pages("sam", on), "sam")).paye)
    }

    @Test fun theirOwnClaimReportsFollowThePayType() = bothWays { on ->
        assertEquals(listOf("r1"), ready(pages("pia", on).pay.claimReports("pia", "priceWork")).items.map { it.id })
        assertTrue(ready(pages("sam", on).pay.claimReports("sam", "priceWork")).items.isEmpty())
    }

    /** The stored report has no server time yet: "saving…" (`PAYE_PAGES_COPY.savedReportSaving`), then when and by whom. */
    @Test fun aSavedReportSaysSavingUntilTheServersTimeIsBack() = runTest(UnconfinedTestDispatcher()) {
        val row = ready(pages("pia").pay.claimReports("pia", "priceWork")).items.single()
        assertEquals(listOf("26 Oct – 25 Nov · £120.00", 1, "saving…"), listOf(row.title, row.itemCount, row.generated))
        val stamped = rules + ("parsePayeClaimReportDocument" to { a: JsonArray -> obj("id" to a[0], "generatedAtMs" to JsonPrimitive(1_796_990_400_000)) })
        assertEquals("11 Dec 2026, 12:00 by Pia", ready(pages("pia", rules = stamped).pay.claimReports("pia", "priceWork")).items.single().generated)
    }

    /** Past PAYE payruns lists them as `overtimeReportsNewestFirst` orders them; one still saving says so. */
    @Test fun savedOvertimeReportsAreInTheRulebooksOrder() = runTest(UnconfinedTestDispatcher()) {
        val stamped = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "parseOvertimeReportDocument" to { a ->
                val made = if (a[0].jsonPrimitive.content == "r1") JsonNull else JsonPrimitive(1_796_990_400_000)
                obj("id" to a[0], "rangeStart" to JsonPrimitive("2026-10-26"), "rangeEnd" to JsonPrimitive("2026-11-25"), "generatedAtMs" to made)
            },
        )
        val store = Store(privatePay = true).apply { reports = listOf("r1", "r2") }
        val items = ready(pages("pia", store = store, rules = stamped).pay.overtimeReports("pia")).items
        assertEquals(listOf("r2" to "8 Dec 2026, 10:00 by Pia", "r1" to "saving…"), items.map { it.id to it.generated })
    }

    /** What the Add tile and its form say, and whose page it is. */
    @Test fun theRangesPageKnowsWhoseItIsAndWhatAddSays() = runTest(UnconfinedTestDispatcher()) {
        val own = ready(pages("pia").pay.ranges("pia"))
        assertEquals(listOf(true, "Add Price Work", "Add Expense", "Custom"), listOf(own.mine, own.addLabels["priceWork"], own.addLabels["expense"], own.words.customRange))
        assertEquals("a manager adds nothing for them", false, ready(pages("mia").pay.ranges("pia")).mine)
    }

    @Test fun theirOwnOvertimeReportsFollowThePayType() = bothWays { on ->
        assertEquals(1, ready(pages("pia", on).pay.overtimeReports("pia")).items.size)
        assertTrue(ready(pages("sam", on).pay.overtimeReports("sam")).items.isEmpty())
    }

    @Test fun theirOwnOvertimeListFollowsThePayType() = bothWays { on ->
        assertEquals(true, ready(pages("pia", on).pay.overtimeLines("pia", FROM, TO)).visible)
        assertEquals(false, ready(pages("sam", on).pay.overtimeLines("sam", FROM, TO)).visible)
        assertEquals(true, ready(pages("pia", on).work.page("pia", FROM, TO)).visible)
        assertEquals(false, ready(pages("sam", on).work.page("sam", FROM, TO)).visible)
    }

    @Test fun aManagerSeesEachPersonsOwnPayType() = bothWays { on ->
        val mia = pages("mia", on)
        assertEquals(listOf(true, true), ready(mia.pay.ranges("pia")).let { listOf(it.visible, it.paye) })
        assertEquals(listOf(true, false), ready(mia.pay.ranges("sam")).let { listOf(it.visible, it.paye) })
        assertEquals(listOf(true, false), listOf("pia", "sam").map { ready(claims(mia, it)).paye })
        assertEquals(listOf(1, 0), listOf("pia", "sam").map { ready(mia.pay.claimReports(it, "priceWork")).items.size })
    }

    /** A person the viewer may not see: nothing of their pay is asked for. */
    @Test fun nobodysPayIsReadForAPageThatDoesNotShow() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(privatePay = true)
        val sam = pages("sam", store = store, rules = rules + ("canViewPayeClaims" to { JsonPrimitive(false) }))
        assertFalse(ready(sam.pay.ranges("pia")).visible)
        assertFalse(ready(claims(sam, "pia")).visible)
        assertTrue(ready(sam.pay.claimReports("pia", "priceWork")).items.isEmpty())
        assertTrue("${store.asked}", store.asked.isEmpty())
    }

    // MARK: - Users' overtime, the requests that wait, and a notice's payrun

    private suspend fun Pages.people(done: (List<PersonRow>) -> Boolean = { rows -> rows.all { it.paye != null } }) =
        ready(pay.overtimePeople.filter { (it as? PayLoad.Ready)?.value?.let(done) != false })

    @Test fun usersOvertimeListsThePeopleByNameWithTheirPayType() = bothWays { on ->
        val given = rules + ("overtimeUserSubjects" to { _: JsonArray -> list("sam", "pia") })
        assertEquals(listOf(PersonRow("pia", "pia@example.test", true), PersonRow("sam", "sam@example.test", false)), pages("mia", on, rules = given).people())
    }

    /** Pia's is refused: the list gives her no pay type, as her own page does not. She is still listed. */
    @Test fun aPayTypeThatIsNotKnownIsNotGuessed() = runTest(UnconfinedTestDispatcher()) {
        val known = { rows: List<PersonRow> -> rows.last().paye != null }
        assertEquals(listOf(null, false), pages("mia", store = Store(true, refused = setOf("pia"))).people(known).map { it.paye })
        val copy = pages("mia", store = Store(true, cached = setOf("pia"), gone = setOf("pia")))
        assertEquals("the phone holds Sam's only", listOf(null, false), copy.people(known).map { it.paye })
    }

    /** What a row says of a pay type that is not known (web `UsersList`, iOS `employmentTypeTitle`): not loaded once it was refused, loading until then. */
    @Test fun aPayTypeOnItsWayIsLoadingAndARefusedOneIsNot() = runTest(UnconfinedTestDispatcher()) {
        fun said(rows: List<PersonRow>) = rows.map { it.payLoading to it.payUnread }
        val refused = pages("mia", store = Store(true, refused = setOf("pia"))).people { rows -> rows.none { it.payLoading } }
        assertEquals(listOf(false to true, false to false), said(refused))
        val unanswered = flow<PlatformConfigSnapshot> { awaitCancellation() }
        val waiting = ready(pages("mia", configs = unanswered).pay.overtimePeople)
        assertEquals("the switch has not answered", listOf(true to false, true to false), said(waiting))
        assertEquals("nothing is waited for", listOf(false to false, false to false), said(pages("mia").people()))
        // The switch was refused and the phone holds none: nobody's profile is read, so no pay type is on its way.
        val switchRefused = pages("mia", configs = flowOf(PlatformConfigSnapshot(null, fromCache = true, failed = true)))
        assertEquals("the switch was refused", listOf(false to true, false to true), said(switchRefused.people { rows -> rows.none { it.payLoading } }))
    }

    /** The `privatePay` switch is refused, held by nobody, or never answers: the people are listed at once and stay listed. */
    @Test fun thePeopleAreListedWhenTheSwitchCannotBeRead() = runTest(UnconfinedTestDispatcher()) {
        val unread = listOf(true, false).map { flowOf(PlatformConfigSnapshot(null, fromCache = true, failed = it)) } + flow { awaitCancellation() }
        for (configs in unread) {
            val people = pages("mia", configs = configs).pay.overtimePeople
            val seen = mutableListOf<PayLoad<List<PersonRow>>>()
            // Collected here, not in a launch: this test goes on inside the last answer's delivery, and a launch waits for that.
            for (ms in listOf(1L, 60_000L)) {
                seen.clear()
                withTimeoutOrNull(ms) { people.collect { seen += it } }
                assertEquals("after $ms ms", listOf("pia" to null, "sam" to null), (seen.last() as PayLoad.Ready).value.map { it.id to it.paye })
            }
        }
    }

    private fun request(id: String, status: String, atMs: Long, start: String, lines: Int) = StoredDocument(
        id, json("""{"status":"$status","createdAtMs":$atMs,"rangeStart":"$start","rangeEnd":"2026-11-25","lines":[${List(lines) { "{}" }.joinToString(",")}]}"""),
    )
    private val requests = listOf(
        request("R1", "pending", 1, "2026-10-26", 2), request("R2", "approved", 9, "2026-10-26", 1), request("R3", "pending", 5, "2026-11-01", 1),
    )

    @Test fun theRequestsThatWaitAreListedNewestFirst() = bothWays { on ->
        val store = Store(on).apply { requests = this@OwnPayTypeTest.requests }
        val waiting = listOf(OvertimeWaiting("R3", "Request 2026-11-01", 1, "2026-11-01", "2026-11-25"), OvertimeWaiting("R1", "Request 2026-10-26", 2, "2026-10-26", "2026-11-25"))
        assertEquals(waiting, ready(pages("pia", on, store).pay.overtimeWaiting("pia")))
        assertEquals("her manager sees them", waiting, ready(pages("mia", on, store).pay.overtimeWaiting("pia")))
        assertTrue("nobody else does", ready(pages("sam", on, store).pay.overtimeWaiting("pia")).isEmpty())
        // Every range's: the rule is asked with no days. Without its answer the page does not read as if nothing waited.
        val asked = mutableListOf<Int>()
        ready(pages("pia", on, store, rules = rules + ("overtimePendingRequests" to { a: JsonArray -> asked.add(a.size); OvertimeCanned.waiting(a) })).pay.overtimeWaiting("pia"))
        assertEquals(setOf(1), asked.toSet())
        val silent = pages("pia", on, store, rules = rules - "overtimePendingRequests").pay.overtimeWaiting("pia")
        assertEquals(PayLoad.RulesUnavailable, silent.first { it !is PayLoad.Loading })
        store.requestsRefused = true
        assertTrue(ready(pages("pia", on, store).pay.overtimeWaiting("pia")).isEmpty())
    }

    // MARK: - The pay type is not known

    /** Never decided from the bare row (web `ownPay.status !== 'ready'`; iOS `ownPayReady`): Pia has no My Timesheets, and Sam's tile waits. */
    @Test fun whileOrWhenTheirOwnPayCannotBeReadNothingIsDecided() = runTest(UnconfinedTestDispatcher()) {
        for (uid in listOf("pia", "sam")) {
            val p = pages(uid, store = Store(true, refused = setOf(uid)))
            val states = mutableListOf<OwnPayWait?>()
            val mine = mutableListOf<Boolean>()
            p.pay.landing.takeWhile { load -> (load as? PayLoad.Ready)?.value?.let { states += it.ownPay; mine += it.showsMine }; states.lastOrNull()?.failed != true }.collect {}
            assertEquals(OwnPayWait(failed = true, "Loading pay details…"), states.last())
            assertFalse(mine.any { it })
            assertEquals(PayFailed.OWN, ready(p.pay.ranges(uid)).payFailed)
            assertEquals(PayFailed.OWN, ready(claims(p, uid)).payFailed)
            assertTrue(ready(p.pay.claimReports(uid, "priceWork")).failed)
            assertTrue(ready(p.pay.overtimeReports(uid)).failed)
            assertTrue(ready(p.work.page(uid, FROM, TO)).payFailed)
        }
    }

    @Test fun theLandingSaysThePayDetailsAreLoading() = runTest(UnconfinedTestDispatcher()) {
        val p = pages("pia", config = PlatformConfigSnapshot(null, fromCache = true, failed = false))
        val first = p.pay.landing.first { it is PayLoad.Ready } as PayLoad.Ready
        assertEquals(OwnPayWait(failed = false, "Loading pay details…"), first.value.ownPay)
        assertFalse(first.value.showsMine)
    }

    /** `platformConfig/app` never answered: private pay may be on, so the bare row decides nothing (web: `failed`). */
    @Test fun aSwitchNobodyCouldReadIsNotOff() = runTest(UnconfinedTestDispatcher()) {
        for (config in listOf(PlatformConfigSnapshot(null, fromCache = true, failed = false), PlatformConfigSnapshot(null, fromCache = true, failed = true))) {
            val p = pages("pia", config = config)
            assertEquals(true, p.landing().ownPay?.failed)
            assertEquals(PayFailed.OWN, ready(p.pay.ranges("pia")).payFailed)
        }
    }

    @Test fun somebodyElsesPayThatCannotBeReadIsSaidWithTheirName() = runTest(UnconfinedTestDispatcher()) {
        val p = pages("mia", store = Store(true, refused = setOf("pia")))
        val ranges = ready(p.pay.ranges("pia"))
        assertEquals(listOf(true, PayFailed.THEIRS, "pia@example.test"), listOf(ranges.visible, ranges.payFailed, ranges.personName))
        assertEquals(PayFailed.THEIRS, ready(claims(p, "pia")).payFailed)
    }

    /** Offline the phone's copy decides what shows, marked offline (iOS `answeredFromCache`); no copy is never "no profile". */
    @Test fun offlineThePhonesCopyCounts() = runTest(UnconfinedTestDispatcher()) {
        val pia = pages("pia", store = Store(true, cached = setOf("pia")))
        val load = pia.pay.ranges("pia").first { it !is PayLoad.Loading } as PayLoad.Ready
        assertEquals(listOf(true, true, null, true), listOf(load.value.visible, load.value.paye, load.value.payFailed, load.offline))
        assertEquals(listOf(false, true, null), pia.landing().let { listOf(it.showsMine, it.overtimeMine, it.ownPay) })
        val nothing = pages("ghost", store = Store(true, cached = setOf("ghost")))
        assertEquals(OwnPayWait(failed = true, "Loading pay details…", offline = true), nothing.landing().ownPay)
    }

    // MARK: - Read again (known issue #632)

    /** Every state [flow] gives while [change] happens, and the waits after it. */
    private fun <T> TestScope.during(flow: Flow<PayLoad<T>>, change: () -> Unit): List<PayLoad<T>> {
        val seen = mutableListOf<PayLoad<T>>()
        backgroundScope.launch { flow.collect { seen += it } }
        advanceTimeBy(60_000)
        assertTrue("got ${seen.lastOrNull()}", seen.last() is PayLoad.Ready)
        val before = seen.size
        change()
        advanceTimeBy(60_000)
        return seen.drop(before)
    }

    private fun Store.changeOrganization(note: String = "changed") { organization.value = json("""{"note":"$note"}""") }

    /** An open claim form stays on the screen when the organisation changes (web `useOwnPayUser`, iOS `OwnPayOverlay`). */
    @Test fun whileTheirPayIsReadAgainTheLastAnswerStands() = bothWays { on ->
        val mine = Store(on)
        val seen = during(claims(pages("pia", on, mine), "pia")) { mine.changeOrganization() }
        assertFalse("$seen", seen.any { it is PayLoad.Loading || (it as? PayLoad.Ready)?.value?.paye != true })
        val theirs = Store(on)
        val reads = theirs.asked
        val shown = during(pages("mia", on, theirs).pay.ranges("pia")) { reads.clear(); theirs.silent = setOf("pia"); theirs.changeOrganization() }
        assertFalse("$shown", shown.any { it is PayLoad.Loading })
        if (on) assertTrue("it was read again: $reads", "pia" in reads)
    }

    /**
     * Fails without the fix: a page whose list is empty on the phone said "Loading" each time the people or the organisation
     * changed. Now it stands as it was while its rows are read again, as on the iPhone.
     */
    @Test fun whileThePagesRowsAreReadAgainThePageStands() = bothWays { on ->
        for (page in listOf<(Pages) -> Flow<PayLoad<*>>>(
            { claims(it, "pia") }, { claims(it, "sam") }, { it.pay.claimReports("pia", "priceWork") }, { it.pay.overtimeReports("pia") },
            { it.pay.overtimeLines("pia", FROM, TO) }, { it.work.page("pia", FROM, TO) },
        )) {
            val store = Store(on).apply { slowServer = true }
            val mia = pages("mia", on, store)
            val seen = during(page(mia)) { store.changeOrganization() }
            assertFalse("$seen", seen.any { it !is PayLoad.Ready || it.offline })
        }
    }

    /** What was kept is one page's own: somebody made self-employed never sees the page of a PAYE person again. */
    @Test fun aPageKeptIsNotShownForAnotherPayType() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(privatePay = false).apply { slowServer = true }
        var type = "paye"
        val changing = rules + ("isPayeAccount" to { _: JsonArray -> JsonPrimitive(type == "paye") })
        val seen = during(claims(pages("mia", false, store, rules = changing), "pia")) { type = "self_employed"; store.changeOrganization() }
        assertTrue("$seen", seen.none { (it as? PayLoad.Ready)?.value?.paye == true })
        assertNotNull((seen.last() as PayLoad.Ready).value.timesheets)
    }

    /** A refusal drops the last answer: it says the pay could not be loaded, and nothing kept comes back. */
    @Test fun aRefusalDropsTheLastAnswer() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(privatePay = true)
        val pia = pages("pia", store = store)
        val seen = during(pia.pay.ranges("pia")) { store.refused = setOf("pia"); store.changeOrganization() }
        assertEquals(PayFailed.OWN, (seen.last() as PayLoad.Ready).value.payFailed)
        val again = during(pia.pay.ranges("pia")) { store.changeOrganization("again") }
        assertFalse("$again", again.any { (it as? PayLoad.Ready)?.value?.paye == true })
    }

    /** The server not reached keeps the last answer, shown as offline, even with no copy on the phone. */
    @Test fun offlineTheLastAnswerStandsMarkedOffline() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(privatePay = true)
        val pia = pages("pia", store = store)
        val seen = during(pia.pay.ranges("pia")) { store.cached = setOf("pia"); store.gone = setOf("pia"); store.changeOrganization() }
        val last = seen.last() as PayLoad.Ready
        assertEquals(listOf(true, null, true), listOf(last.value.paye, last.value.payFailed, last.offline))
    }

    /** What is known of one person is never used for another, or by another session's pages. */
    @Test fun anAnswerIsOnePersonsOnly() = runTest(UnconfinedTestDispatcher()) {
        val store = Store(privatePay = true)
        val mia = pages("mia", store = store)
        assertTrue(ready(mia.pay.ranges("pia")).paye)
        store.silent = setOf("mia")
        assertTrue("Pia's stands", ready(mia.pay.ranges("pia")).paye)
        assertNull("Sam's is not known", withTimeoutOrNull(60_000) { mia.pay.ranges("sam").first { it !is PayLoad.Loading } })
        assertNull("another session starts with nothing", withTimeoutOrNull(60_000) { pages("mia", store = store).pay.ranges("pia").first { it !is PayLoad.Loading } })
    }

    /** "Private pay is off" is no answer about anybody's pay once it is on. */
    @Test fun privatePayTurnedOnForgetsThatItWasOff() = runTest(UnconfinedTestDispatcher()) {
        val config = MutableStateFlow(switch(false))
        val store = Store(privatePay = true, silent = setOf("pia"))
        val seen = during(pages("pia", store = store, configs = config).pay.landing) { config.value = switch(true) }
        assertEquals(OwnPayWait(failed = false, "Loading pay details…"), (seen.last() as PayLoad.Ready).value.ownPay)
        assertFalse(seen.any { (it as? PayLoad.Ready)?.value?.showsMine == true })
    }

    /** It is forgotten for everybody, not only for the person whose page was open when it was switched on. */
    @Test fun privatePayTurnedOnForgetsThatItWasOffForEverybody() = runTest(UnconfinedTestDispatcher()) {
        var source: Flow<PlatformConfigSnapshot> = flowOf(switch(false))
        val mia = pages("mia", store = Store(privatePay = true), configs = flow { emitAll(source) })
        assertNull(ready(mia.pay.ranges("pia")).payFailed)
        source = flowOf(switch(true))
        assertNull(ready(mia.pay.ranges("sam")).payFailed)
        source = flow { awaitCancellation() }
        assertNotNull("the switch cannot be read, so Pia's pay type is not known", ready(mia.pay.ranges("pia")).payFailed)
    }

    /** The iPhone's two sentences: offline with no copy asks for the internet; a refusal does not. */
    @Test fun offlineAndRefusedAreToldApart() = runTest(UnconfinedTestDispatcher()) {
        val unread = PlatformConfigSnapshot(null, fromCache = true, failed = false)
        assertEquals("the switch itself never came", true, pages("pia", config = unread).landing().ownPay?.offline)
        assertEquals(false, pages("pia", config = PlatformConfigSnapshot(null, fromCache = true, failed = true)).landing().ownPay?.offline)
        assertEquals(false, pages("pia", store = Store(true, refused = setOf("pia"))).landing().ownPay?.offline)
    }

    @Test fun noRulebookAnswerIsNotAPayType() = runTest(UnconfinedTestDispatcher()) {
        for (gone in listOf("overlayPayProfile", "personPayProfile", "securitySwitchOn", "payProfileReadPlan")) {
            val p = pages("pia", rules = rules - gone)
            for (flow in listOf<Flow<PayLoad<*>>>(p.pay.landing.filter { it !is PayLoad.Ready }, p.pay.ranges("pia"), claims(p, "pia"))) {
                assertEquals(gone, PayLoad.RulesUnavailable, flow.first { it !is PayLoad.Loading })
            }
        }
    }

    private fun claims(p: Pages, person: String) = p.pay.claims(person, "priceWork", FROM, TO)

    private companion object {
        const val FROM = "2026-11-26"
        const val TO = "2026-12-25"
    }
}
