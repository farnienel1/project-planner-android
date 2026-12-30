package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant

/**
 * What the pay pages ask the database for, and what a refused read does to them, with the security rules' `enforcedReads`
 * switch off and on. [Rules] refuses what web's `firestore.rules` refuse these people (checked against the real rules in
 * `OperativeSheetReadsEmulatorTest`); the rulebook's answers are stand-ins, and `bookingQueryPlan` answers as the packed
 * rule does: a manager reads every booking, an operative `bookings` under their own ids and, given `ownManagerBookingIds`
 * (rulebook 1.183.0), `managerSiteBookings` under those.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OperativeSheetReadsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
    private fun list(values: Collection<String>) = JsonArray(values.map(::JsonPrimitive))
    private fun JsonElement.id() = jsonObject.getValue("id").jsonPrimitive.content
    private val empty = JsonArray(emptyList())

    /** Mia manages Sam and Pia, who each had an older login and have a row on the Operatives page. Pia is PAYE. */
    private val users = listOf("mia" to "self_employed", "sam" to "self_employed", "pia" to "paye").map { (id, type) ->
        StoredDocument(id, json("""{"email":"$id@example.test","employmentType":"$type","formerUserIds":["$id-old"]}"""))
    }
    private val operatives = listOf("sam", "pia").map { StoredDocument("$it-row", json("""{"email":"$it@example.test"}""")) }
    private val stored = mapOf(
        "operatives" to operatives,
        "bookings" to users.flatMap { u -> listOf(booking(u.id), booking("${u.id}-row")) },
        "managerSiteBookings" to listOf(StoredDocument("office", json("""{"userId":"mia","locationId":"job-mia","dateMs":$TUESDAY}"""))),
        "projects" to listOf("sam", "sam-row", "pia", "pia-row", "mia").map { job("job-$it") },
        "overtimeRequests" to listOf(StoredDocument("r1", json("""{"userId":"pia"}"""))),
        "priceWorkItems" to listOf(StoredDocument("pw1", json("""{"userId":"pia"}"""))),
    )
    private fun booking(person: String, id: String = "b-$person", at: Long = TUESDAY) =
        StoredDocument(id, json("""{"operativeId":"$person","projectId":"job-${id.removePrefix("b-")}","dateMs":$at}"""))
    private fun job(id: String) = StoredDocument(id, json("""{"jobNumber":"No. $id"}"""))

    /** The person's own id, their older login and their Operatives rows, in the rulebook's order. */
    private fun ids(person: JsonObject, rows: JsonArray) = listOf(person.id()) + (person["formerUserIds"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content } +
        rows.filter { it.jsonObject["email"] == person["email"] }.map { it.id() }

    /** Everybody here is at home, where both rules give the same ids. */
    private fun accountIds(a: JsonArray): JsonElement = list((a[0].jsonObject.getValue("aliasIds").jsonArray + a[1].jsonArray.filter { it.jsonObject["email"] == a[0].jsonObject["email"] }.map { JsonPrimitive(it.id()) }).map { it.jsonPrimitive.content }.distinct())

    private val rules: Map<String, (JsonArray) -> JsonElement> = figureDateAnswers + mapOf<String, (JsonArray) -> JsonElement>(
        *otherCompanyAnswers,
        "parseUserDocument" to { a -> JsonObject(mapOf("id" to a[0]) + readEmploymentChange(a[1].jsonObject)) },
        "parseOperativeDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "parseBookingDocument" to { a -> obj("ok" to JsonPrimitive(true), "booking" to JsonObject(mapOf("id" to a[0]) + a[1].jsonObject)) },
        "parseManagerSiteBookingDocument" to { a -> obj("ok" to JsonPrimitive(true), "booking" to JsonObject(mapOf("id" to a[0]) + a[1].jsonObject)) },
        "parsePayRateHistoryDocuments" to { a -> a[0] },
        "securitySwitchOn" to { a -> JsonPrimitive(((a[0] as? JsonObject)?.get(a[2].jsonPrimitive.content) as? JsonPrimitive)?.content == "true") },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "dayKeyInOrganizationZone" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.take(10)) },
        "addCalendarDayKeys" to { JsonPrimitive("2026-12-09") },
        "organizationDayStartMs" to { JsonPrimitive(1796774400000) },
        "taskViewerRole" to { json("{}") },
        "effectivePermissions" to { json("{}") },
        "personIdSet" to { a -> list(ids(a[0].jsonObject, empty)) },
        "bookingIdsForAccount" to { a -> accountIds(a) },
        "ownReadIdsForAccount" to { a -> accountIds(a) },
        "formerLoginReadIds" to { empty },
        "overtimePersonIds" to { a -> a[0].jsonObject.let { o -> list(ids(o.getValue("person").jsonObject, o.getValue("operatives").jsonArray)) } },
        "bookingLoadStart" to { json("""{"startDayKey":null,"reload":false}""") },
        "bookingQueryPlan" to { a ->
            val queries = if (a[0].jsonObject["uid"] == JsonPrimitive("mia")) """{"kind":"all","collection":"bookings"},{"kind":"all","collection":"managerSiteBookings"},{"kind":"all","collection":"subcontractorBookings"}"""
            else listOfNotNull(
                """{"kind":"own","collection":"bookings","field":"operativeId","op":"in","values":${a[2].jsonObject.getValue("ownBookingIds")}}""",
                *a[2].jsonObject["formerLoginIds"]?.jsonArray.orEmpty()
                    .map { """{"kind":"own","collection":"bookings","field":"operativeId","op":"in","values":[$it],"mayBeRefused":true}""" }.toTypedArray(),
                a[2].jsonObject["ownManagerBookingIds"]?.let { """{"kind":"own","collection":"managerSiteBookings","field":"userId","op":"in","values":$it}""" },
            ).joinToString(",")
            json("""{"queries":[$queries]}""")
        },
        // Staff list every job, an operative the jobs whose ids they give.
        "jobQueryPlan" to { a ->
            val ids = a[1].jsonObject.getValue("documentIds")
            val staff = a[0].jsonObject["uid"] == JsonPrimitive("mia")
            val queries = if (!staff && ids.jsonArray.isEmpty()) "" else listOf("projects", "smallWorks").joinToString(",") { if (staff) """{"kind":"all","collection":"$it"}""" else """{"kind":"documents","collection":"$it","ids":$ids}""" }
            json("""{"queries":[$queries]}""")
        },
        // An operative's jobs are also those of their tasks and deadlines (known issue #11): nobody here has one.
        "liveCollection" to { json("""{"path":"organizations/{orgId}/tasks"}""") },
        "jobReadIds" to { a ->
            val held = a[1].jsonObject
            JsonArray((held.getValue("bookings").jsonArray.mapNotNull { it.jsonObject["projectId"] } + held.getValue("managerSiteBookings").jsonArray.mapNotNull { it.jsonObject["locationId"] })
                .distinct().sortedBy { it.jsonPrimitive.content })
        },
        cannedWorkDocuments,
        "parseJobDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "parseInvoicing" to { json("{}") },
        "activePaymentRunSummary" to { json("""{"start":"2026-12-07","end":"2026-12-13","payDate":"2026-12-18","label":"7 – 13 Dec"}""") },
        "paymentRunHoldingDay" to { json("""{"startDayKey":"2026-12-07","endDayKey":"2026-12-13"}""") },
        "resolveOrganizationCurrency" to { JsonPrimitive("GBP") },
        "rosterPeople" to { a -> obj("people" to a[0], "userIdAliases" to json("{}")) },
        "timesheetSelfSigned" to { JsonPrimitive(false) },
        "isOrganizationSuperAdmin" to { JsonPrimitive(false) },
        // My Timesheets and one sheet.
        "timesheetDocumentId" to { a -> JsonPrimitive("timesheet_${a[0].jsonPrimitive.content}_1") },
        "timesheetVersionsForPeriod" to { empty },
        // The organisation's own runs are left to the tests of the list: here only the stored sheets'.
        "selectableTimesheetPaymentRunPeriods" to { a -> a[0].jsonObject.getValue("observedPeriods") },
        // No first day for the lists of pay runs, unless a test gives one.
        "payRunListStartDayKey" to { JsonNull },
        "canViewPersonPay" to { JsonPrimitive(true) },
        "timesheetRevisionLabel" to { JsonPrimitive("") },
        "lineManagerIds" to { list(listOf("mia")) },
        "timesheetWriterIsReviewer" to { JsonPrimitive(false) },
        "seesEveryUserTimesheet" to { JsonPrimitive(false) },
        "rateHistoryQueryPlan" to { json("""{"kind":"all"}""") },
        "PAY_RATE_HISTORY_COLLECTION" to { JsonPrimitive("operativeDayRateHistory") },
        "parseTimesheetStatusFields" to { json("{}") },
        "timesheetDecisionsApply" to { json("""{"onLines":true,"inTotals":true}""") },
        "parseTimesheetEntries" to { json("""{"priceWorkEntries":[],"expenseEntries":[]}""") },
        // The amounts here are whole pence already.
        "roundPennies" to { a -> a[0] },
        "timesheetTotals" to { json("""{"labour":255,"priceWork":0,"expenses":0,"extras":0,"submittedExtras":0,"total":255,"source":"live"}""") },
        "timesheetTotalsShown" to { json("""{"totals":{"labour":255,"priceWork":0,"expenses":0,"extras":0,"submittedExtras":0,"total":255,"source":"live"},"extrasLabel":"Extras (price work & expenses)","extras":0,"extrasShown":false,"extrasWas":null,"note":null}""") },
        "isTimesheetOperativeSigned" to { JsonPrimitive(false) },
        "isTimesheetManagerSigned" to { JsonPrimitive(false) },
        "timesheetSheetIsRevision" to { JsonPrimitive(false) },
        "timesheetListBucket" to { JsonPrimitive("unsigned") },
        "showsMyTimesheets" to { JsonPrimitive(true) },
        "TIMESHEET_EXPORT_PAY_LOADING_MESSAGE" to { JsonPrimitive("Loading pay details…") },
        // As the packed rule: a failed read is said, one still to come is waited for.
        "timesheetSnapshotReady" to { a ->
            fun on(name: String) = a[0].jsonObject[name] == JsonPrimitive(true)
            val failed = on("bookingsFailed")
            val ready = !failed && on("bookingsLoaded") && on("payProfileLoaded") && on("rateHistoryLoaded")
            obj("ready" to JsonPrimitive(ready), "failed" to JsonPrimitive(failed), "message" to if (ready) JsonNull else JsonPrimitive(if (failed) FAILED else LOADING))
        },
        "parsePayrollTimePolicyState" to { json("{}") },
        "timesheetPayrollLines" to { json("""{"lines":[],"calculationFailed":false}""") },
        "timesheetLineDisplayOrder" to { a -> a[0] },
        "timesheetDaysForPerson" to { empty },
        "timesheetEntryStartDayKey" to { a -> a[0].jsonObject.getValue("todayKey") },
        "timesheetEntryFingerprintMap" to { json("{}") },
        "formatMoney" to { JsonPrimitive("£255.00") },
        "timesheetLoadedSheet" to { json("{}") },
        // Adding and changing entries on one's own sheet.
        "timesheetEntryListTitles" to { json("""{"priceWork":"Price work","expenses":"Expenses"}""") },
        "timesheetOwnerCanAddExtras" to { json("""{"allowed":true,"message":null}""") },
        "timesheetOwnerCanAddLateExtras" to { json("""{"allowed":false,"message":null}""") },
        "canEditTimesheetEntry" to { json("""{"allowed":true,"message":null}""") },
        "timesheetEntryChangeWarning" to { JsonNull },
        "TIMESHEET_LATE_EXTRA_ADD_CONFIRM_MESSAGE" to { JsonPrimitive("late?") },
        "TIMESHEET_ENTRY_DELETE_CONFIRM_MESSAGE" to { JsonPrimitive("delete?") },
        "TIMESHEET_ENTRY_EDIT_LABEL" to { JsonPrimitive("Edit") },
        "TIMESHEET_ENTRY_DELETE_LABEL" to { JsonPrimitive("Delete") },
        "CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE" to { JsonPrimitive("Only a receipt name") },
        "TIMESHEET_REVIEW_AND_SIGN_REVISION_LABEL" to { JsonPrimitive("Review and sign again") },
        "timesheetRevisionDraftState" to { json("""{"personMaySign":true}""") },
        "timesheetSignaturesFrozen" to { JsonPrimitive(false) },
        "personSignatureName" to { a -> JsonPrimitive(a[0].id()) },
        "timesheetBookingDocuments" to { a -> JsonArray(a[0].jsonArray + a[1].jsonArray) },
        "timesheetSignedLiveLines" to { a -> a[0] },
        "signedTimesheetBookingRecord" to { _ -> JsonArray(emptyList()) },
        "timesheetReviewerChangesForPerson" to { json("""{"heading":"","summary":"","rows":[],"collapsedCount":0,"showAllLabel":null}""") },
        // Price work and expenses on the person's own page.
        "timesheetEntryListTitles" to { json("""{"priceWork":"Price work","expenses":"Expenses"}""") },
        "timesheetOwnerCanAddExtras" to { json("""{"allowed":true,"message":null}""") },
        "timesheetOwnerCanAddLateExtras" to { json("""{"allowed":false,"message":null}""") },
        "canEditTimesheetEntry" to { json("""{"allowed":true,"message":null}""") },
        "timesheetEntryChangeWarning" to { JsonNull },
        "TIMESHEET_LATE_EXTRA_ADD_CONFIRM_MESSAGE" to { JsonPrimitive("Add it late?") },
        "TIMESHEET_ENTRY_DELETE_CONFIRM_MESSAGE" to { JsonPrimitive("Delete it?") },
        "TIMESHEET_ENTRY_EDIT_LABEL" to { JsonPrimitive("Edit") },
        "TIMESHEET_ENTRY_DELETE_LABEL" to { JsonPrimitive("Delete") },
        "CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE" to { JsonPrimitive("Only a receipt name") },
        // The PAYE pages.
        "overtimeHubAccess" to { a -> obj("mine" to JsonPrimitive(a[0].jsonObject.getValue("viewer").jsonObject["employmentType"] == JsonPrimitive("paye"))) },
        "overtimeUserSubjects" to { a -> list(if (a[0].id() == "mia") listOf("sam", "pia") else emptyList()) },
        "isPayeAccount" to { a -> JsonPrimitive(a[0].jsonObject["employmentType"] == JsonPrimitive("paye")) },
        "formatPayePayrunDay" to { a -> a[0] },
        "PAYE_PAGES_COPY" to { json("""{"currentPayrun":"Current","pastPayruns":"Past","customRange":"Custom","noPastPayruns":"None yet","rangeStart":"Start","rangeEnd":"End","savedOvertimeReports":"Saved","savedReportsForRange":"Saved here","savedReportsFailed":"Not loaded","savedReportSaving":"saving…","savedReportChecking":"Checking…","savedReportsUnchecked":"Not checked","waitingForApproval":"Waiting"}""") },
        "payeRangeText" to { a -> JsonPrimitive("${a[0].jsonObject.getValue("start").jsonPrimitive.content} – ${a[0].jsonObject.getValue("end").jsonPrimitive.content}") },
        "OVERTIME_REPORT_TOTAL_LABEL" to { JsonPrimitive("Total overtime") },
        "OVERTIME_NO_LINES_MESSAGE" to { JsonPrimitive("There is no overtime in this range.") },
        // The lines are stood in for by the bookings the rule was given.
        "payeOvertimeLines" to { a -> linesAskedWith = a[0].jsonObject; empty },
        "overtimeLinesTotal" to { JsonPrimitive(0) },
        "formatOverviewHours" to { JsonPrimitive("0") },
        "parseOvertimeRequestDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "overtimePendingRequests" to { a -> OvertimeCanned.waiting(a) },
        "hasActiveLineManager" to { JsonPrimitive(true) },
        "overtimeEditableUntil" to { JsonPrimitive("2026-12-31") },
        "canDecideOvertimeRequest" to { JsonPrimitive(true) },
        "canViewPayeClaims" to { JsonPrimitive(true) },
        "PRICE_WORK_ITEMS_COLLECTION" to { JsonPrimitive("priceWorkItems") },
        "PAYE_CLAIM_REVIEWS_COLLECTION" to { JsonPrimitive("payeClaimReviews") },
        "canWritePayeClaim" to { a -> JsonPrimitive(a[0] == a[1].jsonObject["userId"]) },
        "canReviewPayeClaims" to { JsonPrimitive(false) },
        "parsePriceWorkDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "payeClaimsInRange" to { a -> a[0] },
        "payeClaimsLaterText" to { JsonNull },
        "payeClaimListRow" to { json("""{"title":"Tiling","figure":"£1.00","subtitle":""}""") },
        "payeClaimReviewState" to { json("""{"state":"waiting","label":"Needs review"}""") },
        "payeClaimsTotal" to { JsonPrimitive(1) },
        "canEditPayeClaim" to { JsonPrimitive(true) },
        "claimEvidenceCountText" to { JsonPrimitive("") },
        "payeClaimReportReady" to { JsonPrimitive(false) },
        // A self-employed person's claims: one entry for each sheet the rule was given.
        "overtimeReportsNewestFirst" to { a -> a[0] },
        "timesheetClaimRows" to { a ->
            claimSheetsAskedWith = a[0].jsonArray
            JsonArray(a[0].jsonArray.map { obj("sheetId" to it.jsonObject.getValue("id"), "id" to JsonPrimitive("e1"), "title" to JsonPrimitive("Tiling"), "amount" to JsonPrimitive(255), "startDate" to JsonPrimitive("2026-12-07"), "endDate" to JsonPrimitive("2026-12-07"), "receiptName" to JsonPrimitive("Receipt noted")) })
        },
        "priceWorkJobNumberText" to { JsonPrimitive("—") },
    )
    private var claimSheetsAskedWith: JsonArray? = null
    private var linesAskedWith: JsonObject? = null

    /**
     * Answers [uid] as Firestore does under web's security rules: every query on its own, a refused one with nothing and
     * counted as failed, unless the read says a refusal is none ([PlannedQuery.Where.skipRefused]). [refused] and
     * [unanswered] (only the phone's empty copy) name collections. A job document that
     * is not in [data] is gone, which is an answer; one in [jobsToCome] has not answered. The Schedule (the plan's own
     * `in` query) has downloaded only the bookings under the Operatives row, so the rest of the jobs are not in its list.
     * [published]: the security rules are those of rulebook 1.183.0, which let an operative read the manager site bookings
     * under their own logins.
     */
    private inner class Rules(
        private val uid: String, private val enforced: Boolean, var refused: Set<String> = emptySet(), private val unanswered: Set<String> = emptySet(),
        private val data: Map<String, List<StoredDocument>> = stored, private val published: Boolean = false,
    ) : PlannedListener {
        val jobsToCome = MutableStateFlow(emptySet<String>())

        /** Collections whose rows are only the copy this phone kept: the server has not answered yet. */
        val fromPhone = MutableStateFlow(emptySet<String>())

        /** Collections whose read failed over the copy this phone kept: that copy is what the rows are. */
        val failing = MutableStateFlow(emptySet<String>())

        /** One read each ("collection field value"): broken off with an error that is no refusal, and not answered yet. */
        var broken = emptySet<String>()
        var silent = emptySet<String>()
        private fun Set<String>.has(q: PlannedQuery) = q is PlannedQuery.Where && q.values.any { "${q.collection} ${q.field} $it" in this }

        /** The people list; a new person starts every page's reads again. */
        val people = MutableStateFlow(users)

        /** "collection field value", one for each value asked for. */
        val asked = mutableSetOf<String>()
        fun askedFor(collection: String) = asked.filter { it.startsWith("$collection ") }.map { it.substringAfterLast(' ') }

        private fun allows(q: PlannedQuery): Boolean {
            val manager = uid == "mia"
            val field = (q as? PlannedQuery.Where)?.field
            val values = (q as? PlannedQuery.Where)?.values
            return when (q.collection) {
                in refused -> false
                "managerSiteBookings" -> manager || !enforced || published && values?.all { it in setOf(uid, "$uid-old") } == true
                "subcontractorBookings" -> manager || !enforced
                "bookings" -> manager || !enforced || values?.all { it in setOf(uid, "$uid-old", "$uid-row") } == true
                "settings" -> manager || values == listOf(uid)
                "overtimeRequests", "overtimeReviews", "overtimeReports", "priceWorkItems", "payeClaimReviews" ->
                    values?.all { it == uid || (uid == "mia" && it in setOf("sam", "pia")) } == true && (field == "userId" || uid != values.single())
                else -> true
            }
        }

        /** Refused where that is a failure: a read marked `skipRefused` just has no rows then. */
        private fun fails(q: PlannedQuery) = !allows(q) && (q as? PlannedQuery.Where)?.skipRefused != true

        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            for (q in queries) when (q) {
                is PlannedQuery.Where -> q.values.forEach { asked += "${q.collection} ${q.field} $it" }
                is PlannedQuery.Documents -> return jobs(q)
                else -> asked += "${q.collection} all"
            }
            val waits = queries.any { it.collection in unanswered || silent.has(it) }
            val rows = queries.filter { allows(it) && it.collection !in unanswered && !broken.has(it) && !silent.has(it) }.flatMap { q ->
                data[q.collection].orEmpty().filter { d -> q !is PlannedQuery.Where || (q.op == PlannedQuery.ID_STARTS_WITH && q.values.any(d.id::startsWith)) || ((d.data[q.field] as? JsonPrimitive)?.content in q.values && (q.op != "in" || q.collection == "managerSiteBookings" || d.id.endsWith("-row"))) }
            }
            val failed = queries.count { fails(it) || broken.has(it) }
            return combine(fromPhone, failing) { kept, broken ->
                // As the real reads: a failed one has said something, though not what is there ([PlannedRows.serverAnswered]).
                val silent = waits || queries.any { it.collection in kept }
                val bad = failed + queries.count { it.collection in broken }
                PlannedRows(rows.distinctBy { it.id }, fromCache = silent || bad > 0, failedSources = bad, serverAnswered = !silent)
            }
        }
        private fun jobs(q: PlannedQuery.Documents): Flow<PlannedRows> {
            q.ids.forEach { asked += "${q.collection} id $it" }
            return jobsToCome.map { toCome ->
                PlannedRows(data[q.collection].orEmpty().filter { it.id in q.ids && it.id !in toCome }, fromCache = q.ids.any { it in toCome }, failedSources = 0)
            }
        }
        override fun listenUsers(organizationId: String) = people.flatMapLatest { whole("users", it) }
        override fun listenOrganization(organizationId: String) = whole("organizations", listOf(StoredDocument("orgA", json("{}"))))
        private fun whole(name: String, rows: List<StoredDocument>) = fromPhone.map { kept ->
            if (name in refused) PlannedRows(emptyList(), fromCache = true, failedSources = 1) else PlannedRows(rows, fromCache = name in kept, failedSources = 0)
        }
        override fun listenDocument(path: String) = flowOf(PlannedRows(emptyList(), false, 0))
    }

    /** [reads], where the tasks have said nothing yet, as online on a phone that has never read them. */
    private class SilentTasks(private val reads: PlannedListener) : PlannedListener by reads {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (queries.any { it.collection == "tasks" }) flow { awaitCancellation() } else reads.listen(organizationId, queries, dateFromMs)
    }

    /** [reads], with the sheet [id] stored. */
    private class HasSheet(private val reads: PlannedListener, private val id: String, private val data: JsonObject) : PlannedListener by reads {
        override fun listenDocument(path: String): Flow<PlannedRows> =
            if (path.endsWith("/settings/$id")) flowOf(PlannedRows(listOf(StoredDocument(id, data)), fromCache = false, failedSources = 0)) else reads.listenDocument(path)
    }

    /** [reads], with the collection or document [failing] ends with not readable until somebody asks again ([ReadRetries]). */
    private class FailsUntilAsked(private val reads: PlannedListener, private val failing: String, retries: ReadRetries) : PlannedListener by reads {
        private val failed = MutableStateFlow(true)

        init {
            retries.add { failed.value = false; Job().apply { complete() } }
        }

        private fun untilAsked(rows: Flow<PlannedRows>): Flow<PlannedRows> =
            failed.flatMapLatest { if (it) flowOf(PlannedRows(emptyList(), fromCache = true, failedSources = 1)) else rows }

        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val rows = reads.listen(organizationId, queries, dateFromMs)
            return if (queries.any { it.collection == failing }) untilAsked(rows) else rows
        }

        override fun listenDocument(path: String): Flow<PlannedRows> {
            val rows = reads.listenDocument(path)
            return if (path.endsWith("/$failing")) untilAsked(rows) else rows
        }
    }

    /**
     * [reads], where the document [sheet] is not stored and loses the signal with the list of people ([fromPhone]). As
     * Firestore's: a listener attached after that has no answer from the server, so [PlannedRows.signalLost] is false.
     */
    private class LosesSignal(private val reads: PlannedListener, private val fromPhone: Flow<Set<String>>, private val sheet: String) : PlannedListener by reads {
        override fun listenDocument(path: String): Flow<PlannedRows> = if (!path.endsWith("/$sheet")) reads.listenDocument(path) else flow {
            var answered = false
            fromPhone.collect { kept ->
                val lost = "users" in kept
                if (!lost) answered = true
                emit(PlannedRows(emptyList(), fromCache = lost, failedSources = 0, signalLost = lost && answered))
            }
        }
    }

    private class Pages(val pay: PayData, val work: OvertimeWork, val exports: TimesheetExportSource, val snapshot: PayrunSnapshotData)

    private fun TestScope.pages(
        uid: String, reads: PlannedListener, enforced: Boolean, rules: Map<String, (JsonArray) -> JsonElement> = this@OperativeSheetReadsTest.rules, privatePay: Boolean = false,
        level: String = "operative", person: JsonObject = JsonObject(emptyMap()), needed: MutableList<List<String>> = mutableListOf(),
        now: () -> Long = { 1796724000000L }, otherCompany: OrganizationSessionInputs? = null,
    ): Pages {
        val engine = CannedEngine(rules)
        val raw = JsonObject((users.firstOrNull { it.id == uid }?.data ?: json("""{"email":"$uid@example.test","formerUserIds":[]}""")) + person)
        val session = Session(uid, "$uid@example.test", "orgA", "Acme", "Europe/London", level, JsonObject(raw + ("id" to JsonPrimitive(uid))), raw, otherCompany = otherCompany)
        val config = obj("enforcedReads" to JsonPrimitive(enforced), "privatePay" to JsonPrimitive(privatePay))
        val configs = flowOf(PlatformConfigSnapshot(config, fromCache = false, failed = false))
        val org = OrganizationData(engine, reads, session, MutableStateFlow(config), flowOf(emptyList()), backgroundScope, nowMs = now)
        val pay = PayData(engine, org, reads, session, backgroundScope, nowMs = now, platformConfig = configs, needDays = { needed += it })
        return Pages(pay, OvertimeWork(engine, pay, org, reads, session, now), TimesheetExportReads(engine, org, reads, session, pay, configs), PayrunSnapshotData(engine, pay, org, reads, session, configs, ReportServerReads()))
    }

    /** Runs [check] with `enforcedReads` off, then on. */
    private fun switchOffAndOn(check: suspend TestScope.(enforced: Boolean) -> Unit) = listOf(false, true).forEach { on -> runTest(UnconfinedTestDispatcher()) { check(on) } }

    private suspend fun <T> settled(flow: Flow<PayLoad<T>>): PayLoad.Ready<T> =
        flow.first { it !is PayLoad.Loading }.let { it as? PayLoad.Ready ?: error("$it") }

    /** Once every read has answered: the first page may still be waiting for one. Rules without an answer end the wait, and the test. */
    private suspend fun ownSheet(p: Pages, uid: String): PayLoad.Ready<SheetDetail> {
        var last: PayLoad<SheetDetail>? = null
        return p.pay.sheet("timesheet_${uid}_1", uid, "2026-12-07", "2026-12-13")
            .first { load -> last = load; load == PayLoad.RulesUnavailable || (load as? PayLoad.Ready)?.value?.labour.let { it != null && it != SheetLabour.Waiting(LOADING, failed = false) } } as? PayLoad.Ready ?: error("$last")
    }

    // MARK: - The person's own timesheet

    /** Sam's own expenses, one of each decision, with `timesheetLineAmountShown` as the rulebook has it. */
    private fun decidedEntries(onLines: Boolean): Map<String, (JsonArray) -> JsonElement> {
        fun row(id: String, amount: Int, decision: String, revised: String) =
            """{"id":"$id","title":"Tolls","dayKey":"2026-12-08","amount":$amount,"managerDecision":"$decision","managerRevisedAmount":$revised}"""
        val rows = listOf(row("edited", 160, "edited", "100"), row("declined", 40, "declined", "null"), row("changed", 20, "pending", "0"), row("new", 15, "pending", "null"))
        // The person's own answers last: the reviewer's `timesheetRevisionDraftState` does not say whether the person may sign.
        return cannedMakeChangesRules + rules + mapOf<String, (JsonArray) -> JsonElement>(
            "timesheetDecisionsApply" to { obj("onLines" to JsonPrimitive(onLines), "inTotals" to JsonPrimitive(onLines)) },
            "parseTimesheetEntries" to { json("""{"priceWorkEntries":[],"expenseEntries":[${rows.joinToString(",")}]}""") },
            "timesheetEntryEffectiveAmount" to { a -> if (a[0] == JsonPrimitive("declined")) JsonPrimitive(0) else if (a[1] == JsonNull) a[2] else a[1] },
            "timesheetLineAmountShown" to { a ->
                val line = a[0].jsonObject
                fun number(name: String) = line.getValue(name).jsonPrimitive.content.toDouble()
                val was = number("amount").takeIf { line["decisionsApply"] == JsonPrimitive(true) && it != number("paidAmount") }
                obj("amount" to JsonPrimitive(if (was == null) number("amount") else number("paidAmount")), "was" to (was?.let { JsonPrimitive(it) } ?: JsonNull))
            },
            "claimEvidenceCountText" to { JsonPrimitive("") },
            "timesheetEntryChangeWarning" to { JsonNull },
            "formatMoney" to { a -> JsonPrimitive("£" + a[0].jsonPrimitive.content) },
        )
    }

    /**
     * The line manager's decisions show before anybody signs (1.171.0, P764), and not on a sheet exported without them; one
     * declined and changed since pays nothing on either (web `TimesheetPeriodPage`).
     */
    @Test fun theLineManagersDecisionsShowOnThePersonsOwnEntriesWhenTheRulesSaySo() = switchOffAndOn { on ->
        suspend fun shown(onLines: Boolean) = ownSheet(pages("sam", Rules("sam", on), on, decidedEntries(onLines)), "sam").value
        val before = shown(onLines = true)
        assertFalse("nobody has signed", before.managerSigned)
        assertTrue(before.decisionsApply)
        assertEquals(
            listOf("£100.0" to "£160.0", "£0.0" to "£40.0", "£0.0" to "£20.0", "£15.0" to null),
            before.expenses.map { it.shownAmount to it.shownAmountWas },
        )
        val exported = shown(onLines = false)
        assertFalse(exported.decisionsApply)
        assertEquals(
            listOf("£160.0" to null, "£40.0" to null, "£0.0" to "£20.0", "£15.0" to null),
            exported.expenses.map { it.shownAmount to it.shownAmountWas },
        )
    }

    /** Without the rulebook's answer whether they count there is no page, never a figure: the person's own and a reviewer's. */
    @Test fun noAnswerWhetherTheDecisionsCountIsNoSheet() = runTest(UnconfinedTestDispatcher()) {
        for ((uid, answers) in listOf("sam" to rules, "mia" to reviewing + cannedMakeChangesRules)) {
            for (wrong in listOf(null, """{}""", """{"onLines":true}""", """{"onLines":"true","inTotals":true}""")) {
                val none = if (wrong == null) answers - "timesheetDecisionsApply" else answers + ("timesheetDecisionsApply" to { _: JsonArray -> json(wrong) })
                val sheet = pages(uid, Rules(uid, enforced = true), true, none).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
                assertEquals("$uid: $wrong", PayLoad.RulesUnavailable, sheet.first { it !is PayLoad.Loading })
            }
        }
    }

    /** The jobs of the sheet are those of its bookings: it never waits for the tasks (known issue #11). */
    @Test fun theOwnTimesheetShowsWhileTheTasksAreSilent() = switchOffAndOn { on ->
        val labour = ownSheet(pages("sam", SilentTasks(Rules("sam", on)), on), "sam").value.labour
        assertTrue("$labour", labour is SheetLabour.Ready)
    }

    /** Fails without the fix: the refused manager site bookings said "Could not load the bookings" and nobody could sign. */
    @Test fun anOperativeSeesTheirLabourAndSignsWithTheSwitchOffAndOn() = switchOffAndOn { on ->
        val reads = Rules("sam", on)
        val load = ownSheet(pages("sam", reads, on), "sam")
        val offer = load.value.signing!!.offer
        assertTrue("$offer", offer is SignOffer.Open)
        val inputs = (offer as SignOffer.Open).page.request.inputs
        assertEquals(listOf("b-sam", "b-sam-row"), inputs.bookings.map { it.text("id") })
        assertEquals("loaded, from the server, nothing failed", listOf(true, true, false), listOf(inputs.bookingsLoaded, inputs.bookingsFromServer, inputs.bookingsFailed))
        assertFalse("nothing is marked as last updated", load.offline)
        assertEquals("under their logins only, and refused with the switch on, which is none", listOf("sam", "sam-old"), reads.askedFor("managerSiteBookings").sorted())
        assertEquals(emptyList<JsonObject>(), inputs.managerSiteBookings)
    }

    /** Fails without the fix: the Schedule had not downloaded the earlier day, and its job was signed as "Unknown Project". */
    @Test fun signingWaitsForTheJobOfEachBookingInThePayRun() = switchOffAndOn { on ->
        // An older booking's job is not waited for, nor asked for.
        val older = stored + ("bookings" to stored.getValue("bookings") + booking("sam", "b-older", at = TUESDAY - 30L * 86_400_000))
        val reads = Rules("sam", on, data = older).apply { jobsToCome.value = setOf("job-sam", "job-older") }
        val sam = pages("sam", reads, on)
        val early = sam.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").first { load -> (load as? PayLoad.Ready)?.value?.labour != null && "projects id job-sam" in reads.asked } as PayLoad.Ready
        assertEquals("the page's own words while it loads", SignOffer.Held(LOADING, failed = false), early.value.signing!!.offer)
        reads.jobsToCome.value = setOf("job-older")
        val offer = ownSheet(sam, "sam").value.signing!!.offer as SignOffer.Open
        assertEquals(setOf("No. job-sam", "No. job-sam-row"), offer.page.request.inputs.jobs.map { it.text("jobNumber") }.toSet())
        assertFalse("projects id job-older" in reads.asked)
    }

    /** A job that was deleted, or that the rules refuse, has answered: it must not keep the person from signing. */
    @Test fun aJobThatIsGoneDoesNotHoldTheSignature() = switchOffAndOn { on ->
        val gone = stored + ("projects" to stored.getValue("projects").filter { it.id != "job-sam" })
        val offer = ownSheet(pages("sam", Rules("sam", on, data = gone), on), "sam").value.signing!!.offer as SignOffer.Open
        assertEquals(listOf("No. job-sam-row"), offer.page.request.inputs.jobs.map { it.text("jobNumber") })
        assertEquals(listOf("b-sam", "b-sam-row"), offer.page.request.inputs.bookings.map { it.text("id") })
    }

    @Test fun aManagersSignatureWaitsForTheListOfJobs() = runTest(UnconfinedTestDispatcher()) {
        val load = pages("mia", Rules("mia", true, unanswered = setOf("projects")), true).pay
            .sheet("timesheet_mia_1", "mia", "2026-12-07", "2026-12-13").first { (it as? PayLoad.Ready)?.value?.labour != null } as PayLoad.Ready
        assertEquals(SignOffer.Held(LOADING, failed = false), load.value.signing!!.offer)
    }

    // MARK: - Days booked while they were a manager (known issue #733, rulebook 1.183.0)

    /** Sam was a manager earlier in the pay run: a day of his from then, and his stored [sheets]. */
    private fun moved(vararg sheets: StoredDocument, at: Long = TUESDAY) = stored + mapOf(
        "managerSiteBookings" to listOf(StoredDocument("before", json("""{"userId":"sam","dateMs":$at}"""))), "settings" to sheets.toList(),
    )

    private var managerDaysAsked: JsonObject? = null

    /**
     * One line of £100 for each booking the lines rule is given. `ownTimesheetManagerBookings` stands in as the packed rule
     * answers for a sheet nobody signed: none when the other sheets could not be read, else those no other sheet `holds`.
     */
    private val movedRules: Map<String, (JsonArray) -> JsonElement> = rules + mapOf<String, (JsonArray) -> JsonElement>(
        "ownTimesheetManagerBookings" to { a ->
            val input = a[0].jsonObject.also { managerDaysAsked = it }
            val others = input["otherSheets"] as? JsonArray
            JsonArray(input.getValue("managerSiteBookings").jsonArray.filter { row ->
                others != null && others.none { sheet -> (sheet.jsonObject["holds"] as? JsonArray).orEmpty().any { it.jsonPrimitive.content == row.id() } }
            })
        },
        "timesheetVersionsForPeriod" to { a ->
            fun id(row: JsonElement) = row.jsonObject.getValue("documentId").jsonPrimitive.content
            JsonArray(a[0].jsonArray.filter { id(it).startsWith("timesheet_") }.groupBy { id(it).substringBefore("_rev") }.values.map(::JsonArray))
        },
        "timesheetPayrollLines" to { a ->
            val given = a[0].jsonObject.getValue("bookings").jsonArray + a[0].jsonObject.getValue("managerSiteBookings").jsonArray
            obj("lines" to JsonArray(given.map { obj("id" to JsonPrimitive("line-${it.id()}")) }), "calculationFailed" to JsonPrimitive(false))
        },
        "timesheetLineIsEmptyStandardPart" to { JsonPrimitive(false) },
        "timesheetLineDisplay" to { json("""{"title":"Line","times":""}""") },
        "parseMultipliedHoursText" to { JsonNull },
        "timesheetLineAmountShown" to { a -> obj("amount" to a[0].jsonObject.getValue("amount"), "was" to JsonNull) },
        "timesheetTotalsShown" to { a ->
            val pay = a[0].jsonObject.getValue("payrollLines").jsonArray.size * 100
            json("""{"totals":{"labour":$pay,"priceWork":0,"expenses":0,"extras":0,"submittedExtras":0,"total":$pay,"source":"live"},"extrasLabel":"Extras","extras":0,"extrasShown":false,"extrasWas":null,"note":null}""")
        },
        "formatMoney" to { a -> JsonPrimitive("£" + a[0].jsonPrimitive.content) },
        "signedTimesheetBookingRecord" to { a -> a[0] },
    )

    private fun lines(load: PayLoad.Ready<SheetDetail>) = (load.value.labour as SheetLabour.Ready).lines.map { it.id }

    /**
     * The day is in the lines, the total and what is signed. Before the new security rules are live they refuse the read once
     * the switch is on: then there is no such day, nothing is said to have failed, and Sam signs the rest as before.
     */
    @Test fun someoneMovedFromManagerToOperativeSignsForTheirManagerDays() = switchOffAndOn { on ->
        for (published in listOf(false, true)) {
            val what = "switch $on, new security rules $published"
            managerDaysAsked = null
            val reads = Rules("sam", on, data = moved(), published = published)
            val load = ownSheet(pages("sam", reads, on, movedRules), "sam")
            val read = published || !on
            val expected = listOf("line-b-sam", "line-b-sam-row") + if (read) listOf("line-before") else emptyList()
            assertEquals(what, expected, lines(load))
            val page = (load.value.signing!!.offer as SignOffer.Open).page
            assertEquals(what, "£${expected.size * 100}.0", page.total)
            assertEquals(what, expected, page.shown.bookings.map { it.id() })
            assertFalse(what, load.offline)
            assertEquals("his logins, never his Operatives row", listOf("sam", "sam-old"), reads.askedFor("managerSiteBookings").sorted())
            assertEquals(what, if (read) JsonPrimitive("sam") else null, managerDaysAsked?.get("personId"))
            assertEquals("$what: read, and there is none", if (read) empty else null, managerDaysAsked?.get("otherSheets"))
        }
    }

    /**
     * Rulebook 1.194.0 (§17, point 93): in another company a booking under a login he had before is read on its own. The
     * security rules answer a login that is gone and refuse one that is still there: that one read is then no bookings, and
     * the rest of the page is read, shown and signed as before.
     */
    @Test fun aBookingUnderALoginFromBeforeIsReadOnItsOwnAndRefusedIsNone() = switchOffAndOn { on ->
        val data = stored + ("bookings" to stored.getValue("bookings") + booking("sam-was"))
        val former = movedRules + mapOf<String, (JsonArray) -> JsonElement>("formerLoginReadIds" to { list(listOf("sam-was")) })
        for (gone in listOf(true, false)) {
            val rules = Rules("sam", on, data = data, published = true)
            // The rules take `sam-was` in a read of its own, once that login is gone; never beside another id.
            val reads = object : PlannedListener by rules {
                override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
                    val (was, rest) = queries.filterIsInstance<PlannedQuery.Where>().partition { "sam-was" in it.values }
                    if (was.isEmpty()) return rules.listen(organizationId, queries, dateFromMs)
                    assertEquals("alone, and a refusal of it is none", listOf(PlannedQuery.Where("bookings", "operativeId", "in", listOf("sam-was"), skipRefused = true)), was)
                    val now = rules.listen(organizationId, rest, dateFromMs)
                    return if (gone) now.map { it.copy(documents = it.documents + booking("sam-was")) } else now.map { it.copy(skipped = listOf("sam-was")) }
                }
            }
            val load = ownSheet(pages("sam", reads, on, former), "sam")
            val what = "switch $on, the login gone $gone"
            assertEquals(what, listOf("line-b-sam", "line-b-sam-row") + if (gone) listOf("line-b-sam-was") else emptyList(), lines(load))
            assertTrue(what, load.value.signing!!.offer is SignOffer.Open)
            assertFalse(what, load.offline)
        }
    }

    /** What pays a day already is the rulebook's to say: it is given his other sheets, never the open one or another version of it. */
    @Test fun aDayOnAnotherSheetOfTheirsIsNotOnThisOne() = runTest(UnconfinedTestDispatcher()) {
        val holds = json("""{"userId":"sam","holds":["before"],"operativeSignatureImageBase64":"cGlj"}""")
        suspend fun shown(vararg ids: String): List<String> {
            val reads = Rules("sam", true, data = moved(*ids.map { StoredDocument(it, holds) }.toTypedArray()), published = true)
            return lines(ownSheet(pages("sam", reads, true, movedRules), "sam"))
        }
        assertEquals(listOf("line-b-sam", "line-b-sam-row"), shown("timesheet_sam_0"))
        assertEquals("without the drawing", JsonArray(listOf(json("""{"userId":"sam","holds":["before"]}"""))), managerDaysAsked!!["otherSheets"])
        assertEquals(listOf("line-b-sam", "line-b-sam-row", "line-before"), shown("timesheet_sam_1", "timesheet_sam_1_rev1", "deadlines_j1"))
        assertEquals(empty, managerDaysAsked!!["otherSheets"])
    }

    /** Another sheet may have paid the day: nothing is signed until the server has said, or that read has failed. */
    @Test fun signingWaitsForTheirOtherSheets() = runTest(UnconfinedTestDispatcher()) {
        val reads = Rules("sam", true, data = moved(), published = true).apply { fromPhone.value = setOf("settings") }
        val sam = pages("sam", reads, true, movedRules)
        val early = sam.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").first { (it as? PayLoad.Ready)?.value?.noSignal != null } as PayLoad.Ready
        assertEquals(SignOffer.Held(LOADING, failed = false), early.value.signing!!.offer)
        assertEquals("the phone's copy of them is not an answer", JsonNull, managerDaysAsked!!["otherSheets"])
        reads.fromPhone.value = emptySet()
        val answered = ownSheet(sam, "sam")
        assertTrue(answered.value.signing!!.offer is SignOffer.Open)
        assertEquals(listOf("line-b-sam", "line-b-sam-row", "line-before"), lines(answered))

        val failed = ownSheet(pages("sam", FailsUntilAsked(Rules("sam", true, data = moved(), published = true), "settings", ReadRetries()), true, movedRules), "sam")
        assertTrue(failed.value.signing!!.offer is SignOffer.Open)
        assertEquals("could not be read, which is not 'none'", JsonNull, managerDaysAsked!!["otherSheets"])
        assertEquals(listOf("line-b-sam", "line-b-sam-row"), lines(failed))
    }

    /** Only a refusal is "none": a read that failed otherwise, or has not answered, holds the signature as his other bookings do. */
    @Test fun managerDaysThatDidNotComeStillHoldTheSignature() = runTest(UnconfinedTestDispatcher()) {
        val failed = ownSheet(pages("sam", FailsUntilAsked(Rules("sam", true, data = moved(), published = true), "managerSiteBookings", ReadRetries()), true, movedRules), "sam")
        assertEquals(SignOffer.Held(FAILED, failed = true), failed.value.signing!!.offer)
        assertTrue(failed.offline)
        val missing = pages("sam", Rules("sam", true, unanswered = setOf("managerSiteBookings"), data = moved(), published = true), true, movedRules).pay
            .sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").first { (it as? PayLoad.Ready)?.offline == true } as PayLoad.Ready
        assertEquals(SignOffer.Held(LOADING, failed = false), missing.value.signing!!.offer)
    }

    /** No such day in the pay run, or somebody who reads every booking: the rule is not asked and nothing more is waited for. */
    @Test fun withoutSuchADayAndForAManagerNothingChanges() = switchOffAndOn { on ->
        managerDaysAsked = null
        val before = Rules("sam", on, data = moved(at = TUESDAY - 30L * 86_400_000), published = true)
        val sam = (ownSheet(pages("sam", before, on, movedRules), "sam").value.signing!!.offer as SignOffer.Open).page.request.inputs
        assertEquals(listOf("before") to null, sam.managerSiteBookings.map { it.text("id") } to sam.ownManagerDays)
        val load = ownSheet(pages("mia", Rules("mia", on), on, movedRules), "mia")
        assertEquals(listOf("line-b-mia", "line-office"), lines(load))
        assertNull((load.value.signing!!.offer as SignOffer.Open).page.request.inputs.ownManagerDays)
        assertNull(managerDaysAsked)
    }

    @Test fun aManagersOwnSheetHasTheirSiteBookings() = switchOffAndOn { on ->
        val reads = Rules("mia", on)
        val offer = ownSheet(pages("mia", reads, on), "mia").value.signing!!.offer as SignOffer.Open
        assertEquals(listOf("office"), offer.page.request.inputs.managerSiteBookings.map { it.text("id") })
        assertEquals(listOf("mia", "mia-old"), reads.askedFor("managerSiteBookings").sorted())
    }

    @Test fun aManagersRefusedOrMissingSiteBookingsStillHoldTheSignature() = runTest(UnconfinedTestDispatcher()) {
        val refused = ownSheet(pages("mia", Rules("mia", true, refused = setOf("managerSiteBookings")), true), "mia")
        assertEquals(SignOffer.Held(FAILED, failed = true), refused.value.signing!!.offer)
        assertTrue(refused.offline)
        val missing = pages("mia", Rules("mia", true, unanswered = setOf("managerSiteBookings")), true).pay
            .sheet("timesheet_mia_1", "mia", "2026-12-07", "2026-12-13").first { (it as? PayLoad.Ready)?.offline == true } as PayLoad.Ready
        assertEquals(SignOffer.Held(LOADING, failed = false), missing.value.signing!!.offer)
    }

    @Test fun anOperativesOwnBookingsRefusedStillHoldTheSignature() = runTest(UnconfinedTestDispatcher()) {
        val sam = ownSheet(pages("sam", Rules("sam", true, refused = setOf("bookings")), true), "sam")
        assertEquals(SignOffer.Held(FAILED, failed = true), sam.value.signing!!.offer)
    }

    /**
     * RULEBOOK §7 and §8, 1.190.0: a stored date no calendar has never stops a list, but no pay is worked out from it: the read
     * it came with counts as failed, in the words this page has for that, and there is nothing to sign.
     */
    @Test fun aStoredDateNoCalendarHasHoldsTheFiguresAndTheSignature() = switchOffAndOn { on ->
        val bookings = stored + ("bookings" to stored.getValue("bookings") + booking("sam", "b-odd", at = ODD_DATE))
        val held = ownSheet(pages("sam", Rules("sam", on, data = bookings), on), "sam")
        assertEquals(SignOffer.Held(FAILED, failed = true), held.value.signing!!.offer)
        val sites = stored + ("managerSiteBookings" to stored.getValue("managerSiteBookings") + StoredDocument("odd", json("""{"userId":"mia","dateMs":$ODD_DATE}""")))
        assertEquals("their own manager days", SignOffer.Held(FAILED, failed = true), ownSheet(pages("mia", Rules("mia", on, data = sites), on), "mia").value.signing!!.offer)
        val rates = stored + ("operativeDayRateHistory" to listOf(StoredDocument("odd", json("""{"userId":"sam","effectiveAt":$ODD_DATE}"""))))
        assertEquals("a pay rate", PayInputFailed.HISTORY, (ownSheet(pages("sam", Rules("sam", on, data = rates), on), "sam").value.labour as SheetLabour.Waiting).payFailed)
        val change = stored + ("payProfiles" to listOf(StoredDocument("sam", json("""{"employmentType":"self_employed","employmentTypeTransitionFrom":"paye","employmentTypeEffectiveAt":$ODD_DATE}"""))))
        val payType = ownSheet(pages("sam", Rules("sam", on, data = change), on, rules + privatePayRules, privatePay = true), "sam")
        assertEquals("a change of employment type", PayInputFailed.PROFILE, (payType.value.labour as SheetLabour.Waiting).payFailed)
    }

    /** Sam's pay profile with the type he had before, and [day] beside it (null: none at all). */
    private fun changedType(day: Long?, now: String = "self_employed", before: String = "paye") = "payProfiles" to listOf(
        StoredDocument("sam", JsonObject(json("""{"employmentType":"$now","employmentTypeTransitionFrom":"$before"}""") + listOfNotNull(day?.let { "employmentTypeEffectiveAt" to JsonPrimitive(it) }))),
    )

    /**
     * An old type with no day beside it is no change of type (`parseUserDocument`), on the pay profile as on the person: he signs
     * and is exported. Failed before: his pay counted as not read.
     */
    @Test fun anOldTypeWithNoDayOnThePayProfileHoldsNothing() = switchOffAndOn { on ->
        val data = stored + changedType(day = null)
        assertTrue(ownSheet(pages("sam", Rules("sam", on, data = data), on, rules + privatePayRules, privatePay = true), "sam").value.signing!!.offer is SignOffer.Open)
        val mia = pages("mia", Rules("mia", on, data = data), on, reviewing + privatePayRules, privatePay = true)
        assertEquals(ExportPayStatus.READY, (mia.exports.read(listOf("sam"), labour = true) as ExportInputs.Ready).people.getValue("sam").pay)
    }

    /** RULEBOOK §7 and §8, 1.190.0: an export works out no pay from a stored date no calendar has: what it came with did not load. */
    @Test fun anExportHasNoFiguresFromAStoredDateNoCalendarHas() = runTest(UnconfinedTestDispatcher()) {
        suspend fun exported(change: Pair<String, List<StoredDocument>>? = null, labour: Boolean = true): List<Any> {
            val mia = pages("mia", Rules("mia", true, data = stored + listOfNotNull(change)), true, reviewing + privatePayRules + visiting, privatePay = true)
            val sam = (mia.exports.read(listOf("sam"), labour) as ExportInputs.Ready).people.getValue("sam")
            return listOf(sam.pay, sam.inputs.bookingsLoaded, sam.inputs.bookingsFailed, sam.inputs.rateHistoryLoaded)
        }
        assertEquals(listOf(ExportPayStatus.READY, true, false, true), exported())
        val bookings = "bookings" to stored.getValue("bookings") + booking("sam", "b-odd", at = ODD_DATE)
        assertEquals("a booking", listOf(ExportPayStatus.READY, false, true, true), exported(bookings))
        val sites = "managerSiteBookings" to stored.getValue("managerSiteBookings") + StoredDocument("odd", json("""{"userId":"sam","dateMs":$ODD_DATE}"""))
        assertEquals("a manager day", listOf(ExportPayStatus.READY, false, true, true), exported(sites))
        val rates = "operativeDayRateHistory" to listOf(StoredDocument("odd", json("""{"userId":"sam","effectiveAt":$ODD_DATE}""")))
        assertEquals("a pay rate", listOf(ExportPayStatus.READY, true, false, false), exported(rates))
        assertEquals("his change of employment type", listOf(ExportPayStatus.FAILED, false, false, false), exported(changedType(ODD_DATE)))
        assertEquals("and in a PDF of the signed copy", ExportPayStatus.FAILED, exported(changedType(ODD_DATE), labour = false).first())
    }

    /** [reads] of a company with a name: the Snapshot takes no figures from settings that are not there. */
    private class NamedCompany(private val reads: PlannedListener) : PlannedListener by reads {
        override fun listenOrganization(organizationId: String) =
            reads.listenOrganization(organizationId).map { rows -> rows.copy(documents = listOf(StoredDocument("orgA", JsonObject(mapOf("name" to JsonPrimitive("Acme")))))) }
    }

    /** What the Payrun Snapshot asks besides. `reportReadsCheck` says what it was told failed. */
    private val snapshotRules get() = listed + privatePayRules + (rosterAnswers.toMap() - "effectivePermissions") + mapOf<String, (JsonArray) -> JsonElement>(
        "canOpenWeeklyReport" to { JsonPrimitive(true) },
        "PAYRUN_SNAPSHOT_COLUMNS" to { empty },
        "PAYRUN_SNAPSHOT_PERIOD_LABELS" to { json("{}") },
        "payrunSnapshotPeriods" to { json("{}") },
        "userTimesheetSubjects" to { empty },
        "weeklyReportPersonName" to { a -> JsonPrimitive("${a[0].id()}'s name") },
        "reportReadsCheck" to { a ->
            val failed = a[0].jsonObject.filterValues { it == JsonPrimitive(true) || (it as? JsonArray)?.isNotEmpty() == true }
            obj("ready" to JsonPrimitive(failed.isEmpty()), "failedNames" to empty, "message" to if (failed.isEmpty()) JsonNull else JsonPrimitive("$failed"))
        },
    ) + listOf(
        "PAYRUN_SNAPSHOT_LABEL", "PAYRUN_SNAPSHOT_EMPLOYMENT_NOTE", "PAYRUN_SNAPSHOT_CUSTOM_INVALID_MESSAGE", "PAYRUN_SNAPSHOT_EMPTY_MESSAGE", "OVERTIME_REQUESTS_COLLECTION",
        "OVERTIME_REVIEWS_COLLECTION", "OVERTIME_REPORTS_COLLECTION", "PAYE_CLAIM_REPORTS_COLLECTION", "PRICE_WORK_ITEMS_COLLECTION", "EXPENSE_ITEMS_COLLECTION", "MEMBER_NAMES_COLLECTION",
    ).associateWith { name -> { _: JsonArray -> JsonPrimitive(name) } }

    /**
     * RULEBOOK §7 and §8, 1.190.0: nobody has figures in the Payrun Snapshot when a booking is on a day no calendar has (it may
     * be in the period), or when the day somebody changed employment type is one: it stops, and says which, or whose pay.
     */
    @Test fun theSnapshotStopsAtAStoredDateNoCalendarHas() = runTest(UnconfinedTestDispatcher()) {
        suspend fun load(change: Pair<String, List<StoredDocument>>? = null) =
            pages("mia", NamedCompany(Rules("mia", true, data = stored + listOfNotNull(change))), true, snapshotRules, privatePay = true).snapshot.load.first { it !is PayrunSnapshotLoad.Loading }
        assertTrue("${load()}", load() is PayrunSnapshotLoad.Ready)
        val bookings = "bookings" to stored.getValue("bookings") + booking("sam", "b-odd", at = ODD_DATE)
        assertEquals("a booking", PayrunSnapshotLoad.Stopped("{bookingsFailed=true}"), load(bookings))
        val sites = "managerSiteBookings" to listOf(StoredDocument("odd", json("""{"userId":"mia","dateMs":$ODD_DATE}""")))
        assertEquals("a manager day", PayrunSnapshotLoad.Stopped("{bookingsFailed=true}"), load(sites))
        assertEquals("Sam's change of type", PayrunSnapshotLoad.Stopped("""{payFailedNames=["sam's name"]}"""), load(changedType(ODD_DATE)))
        assertTrue("an old type with no day is no change", load(changedType(day = null)) is PayrunSnapshotLoad.Ready)
    }

    /**
     * Users' overtime: somebody whose change of type has no day any calendar has is neither PAYE nor self-employed: their pay was
     * not read (web `UsersList`). Failed before: he was listed with the type he has now.
     */
    @Test fun usersOvertimeSaysThePayTypeThatCannotBeRead() = runTest(UnconfinedTestDispatcher()) {
        for (private in listOf(false, true)) for ((day, unread) in listOf(ODD_DATE to true, null to false)) {
            val changed = changedType(day, now = "paye", before = "self_employed")
            val reads = Rules("mia", true, data = stored + changed)
            if (!private) reads.people.value = users.map { if (it.id == "sam") StoredDocument("sam", JsonObject(it.data + changed.second.single().data)) else it }
            val people = onceRead(pages("mia", reads, true, rules + privatePayRules + visiting, privatePay = private).pay.overtimePeople).value.associateBy { it.id }
            val name = people.getValue("sam").name
            assertEquals("private pay $private, day $day", PersonRow("sam", name, paye = if (unread) null else true, payUnread = unread), people.getValue("sam"))
            assertFalse(people.getValue("pia").payUnread)
        }
    }

    /** The sheet itself: not read, in the page's words for that, and never an empty one to fill in. */
    @Test fun aSheetWithADayNoCalendarHasIsASheetNotRead() = runTest(UnconfinedTestDispatcher()) {
        val odd = HasSheet(Rules("sam", true), "timesheet_sam_1", json("""{"userId":"sam","weekStart":$ODD_DATE}"""))
        val sheet = settled(pages("sam", odd, true).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")).value
        assertEquals(listOf(true, null, null), listOf(sheet.unread, sheet.signing, sheet.labour))
    }

    /** Fails without the fix: a second login the rules cannot prove theirs is not in the plan, and must not be asked for. */
    @Test fun onlyTheIdsOfThePlanAreAskedForOnAPersonsOwnPages() = switchOffAndOn { on ->
        val second = rules + ("overtimePersonIds" to { a: JsonArray -> JsonArray((rules.getValue("overtimePersonIds")(a) as JsonArray) + JsonPrimitive("second")) })
        val sam = Rules("sam", on)
        assertTrue(ownSheet(pages("sam", sam, on, second), "sam").value.signing!!.offer is SignOffer.Open)
        assertEquals(listOf("sam", "sam-old", "sam-row"), sam.askedFor("bookings").sorted())
        val pia = Rules("pia", on)
        assertFalse(settled(pages("pia", pia, on, second).work.page("pia", FROM, TO)).offline)
        assertFalse(settled(pages("pia", pia, on, second).pay.overtimeLines("pia", FROM, TO)).offline)
        assertEquals(listOf("pia", "pia-old", "pia-row"), pia.askedFor("bookings").sorted())
    }

    /** Signed, then a booking changed: the page's status is the rulebook's "sign again", never the list's "Pending". */
    @Test fun aSignedSheetWhoseBookingsChangedSaysToSignAgain() = runTest(UnconfinedTestDispatcher()) {
        fun signed(change: JsonElement, again: Boolean) = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "isTimesheetOperativeSigned" to { JsonPrimitive(true) },
            "timesheetListBucket" to { JsonPrimitive("awaiting") },
            "signedTimesheetChangeForPeriod" to { change },
            "signedTimesheetActions" to { json("""{"personMaySignAgain":$again,"lineManagerMayCounterSign":${!again},"mayExport":${!again},"mayGenerateInvoice":${!again},"rebuildSnapshot":$again}""") },
            "SIGNED_TIMESHEET_CHANGED_MESSAGE" to { JsonPrimitive("Changed since you signed.") },
            "SIGNED_TIMESHEET_CHANGED_STATUS" to { JsonPrimitive("Bookings changed — sign again") },
        )
        val changed = json("""{"changed":true,"exported":false,"reopened":true,"waitingFor":"person","bookingsChanged":true,"message":null}""")
        val sheet = ownSheet(pages("sam", Rules("sam", true), true, signed(changed, again = true)), "sam").value
        assertEquals("awaiting" to "Bookings changed — sign again", sheet.bucket to sheet.signAgain)
        assertNull(ownSheet(pages("sam", Rules("sam", true), true, signed(JsonNull, again = false)), "sam").value.signAgain)
    }

    /**
     * Sam's line manager signed this sheet; now nobody is over him and his own signature completes it. Fails without the fix: the
     * old signature still named his lists "(after review)", his extras "Approved extras" and put the note under his total.
     */
    @Test fun aSelfSignedSheetSaysNothingOfAnEarlierLineManagersSignature() = runTest(UnconfinedTestDispatcher()) {
        val signedOff = json("""{"userId":"sam","operativeSignedAt":"2026-12-14","managerSignedAt":"2026-12-13","managerNote":"Two sites"}""")
        var approvedOf: JsonArray? = null
        val totalsAsked = mutableListOf<JsonElement?>()
        fun answers(selfSigned: Boolean) = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "timesheetSelfSigned" to { JsonPrimitive(selfSigned) },
            // As the packed rule for a sheet its person has signed.
            "timesheetSelfApproved" to { a -> approvedOf = a; JsonObject(a[0].jsonObject + ("managerSignedAt" to JsonNull)) },
            "parseTimesheetStatusFields" to { a -> a[0] },
            "isTimesheetOperativeSigned" to { JsonPrimitive(true) },
            "isTimesheetManagerSigned" to { a -> JsonPrimitive(a[0].jsonObject["managerSignedAt"] !is JsonNull) },
            "signedTimesheetChangeForPeriod" to { JsonNull },
            "timesheetLoadedSheet" to { a -> a[0] },
            "timesheetEntryListTitles" to { a -> if (a[0] == JsonPrimitive(true)) json("""{"priceWork":"Price work (after review)","expenses":"Expenses (after review)"}""") else json("""{"priceWork":"Price Work","expenses":"Expenses"}""") },
            "timesheetTotalsShown" to { a -> totalsAsked += a[0].jsonObject["managerHasSigned"]; rules.getValue("timesheetTotalsShown")(a) },
        )
        suspend fun shown(selfSigned: Boolean) = ownSheet(pages("sam", HasSheet(Rules("sam", true), "timesheet_sam_1", signedOff), true, answers(selfSigned)), "sam").value
        val theirs = shown(selfSigned = false)
        assertEquals("their line manager's: as it is stored", "Price work (after review)", theirs.entryTitles?.priceWork)
        assertTrue(theirs.managerSigned)
        assertNull("not asked", approvedOf)
        assertEquals(JsonPrimitive(true), totalsAsked.last())

        val own = shown(selfSigned = true)
        assertEquals("Price Work" to "Expenses", own.entryTitles?.priceWork to own.entryTitles?.expenses)
        assertEquals(JsonArray(listOf(signedOff, json("""{"selfSigned":true}"""))), approvedOf)
        assertFalse(own.managerSigned)
        assertEquals(JsonPrimitive(false), totalsAsked.last())
        assertEquals("the cards read the same sheet", JsonNull, own.cardsInput!!.data["managerSignedAt"])
        assertEquals("a save is compared with what is stored", signedOff, own.ownEntries!!.request.shown)
        val none = pages("sam", HasSheet(Rules("sam", true), "timesheet_sam_1", signedOff), true, answers(selfSigned = true) - "timesheetSelfApproved")
        assertEquals("no answer: never a guess", PayLoad.RulesUnavailable, none.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").first { it !is PayLoad.Loading })
    }

    /**
     * The note to the line manager is read only where the security rules take none: an exported sheet as they read it, and a
     * draft update. Fails without the fix: an export time that an invoice left (`exportedAtStored`) closed it too.
     */
    @Test fun theNoteIsClosedOnlyWhereItsSaveWouldBeRefused() = runTest(UnconfinedTestDispatcher()) {
        suspend fun note(frozen: Boolean, maySign: Boolean = true): OwnNote {
            val answers = rules + mapOf<String, (JsonArray) -> JsonElement>(
                "timesheetLoadedSheet" to { json("""{"managerNote":"Late on Monday","exportedAtStored":true}""") },
                "timesheetSignaturesFrozen" to { JsonPrimitive(frozen) },
                "timesheetRevisionDraftState" to { json("""{"personMaySign":$maySign}""") },
                "TIMESHEET_REVISION_DRAFT_REFUSED_MESSAGE" to { JsonPrimitive("Being prepared.") },
            )
            return ownSheet(pages("sam", Rules("sam", true), true, answers), "sam").value.note!!
        }
        assertEquals("Late on Monday" to true, note(frozen = false).let { it.stored to it.open })
        assertEquals("Late on Monday" to false, note(frozen = true).let { it.stored to it.open })
        assertFalse(note(frozen = false, maySign = false).open)
    }

    /** What a save of an entry is compared with (RULEBOOK §8 1.171.0): the sheet this page shows, or null when nothing was stored for it. */
    @Test fun anEntrysSaveIsGivenTheSheetThePageShows() = runTest(UnconfinedTestDispatcher()) {
        val answers = rules + mapOf<String, (JsonArray) -> JsonElement>("timesheetLoadedSheet" to { a -> JsonObject(a[0].jsonObject.filterKeys { it == "userId" } + ("read" to JsonPrimitive(true))) })
        val open = ownSheet(pages("sam", HasSheet(Rules("sam", true), "timesheet_sam_1", json("""{"userId":"sam","managerNote":"Late"}""")), true, answers), "sam").value
        assertEquals(json("""{"userId":"sam","read":true}"""), open.ownEntries!!.request.shown)
        assertEquals("the note's too", open.ownEntries!!.request.shown, open.note!!.request.shown)
        val none = ownSheet(pages("sam", Rules("sam", true), true, answers), "sam").value
        assertNull("nothing stored is said as nothing, never as an empty sheet", none.ownEntries!!.request.shown)
        assertNull(none.shownToReviewer)
    }

    // MARK: - What could not be read, and Retry

    /** Fails without the fix: the card said the pay was still loading, for ever (iOS `PayInputsLoad.historyFailedMessage`). */
    @Test fun aPayHistoryThatFailedIsSaidAndRetryReadsIt() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val sam = pages("sam", FailsUntilAsked(Rules("sam", true), "operativeDayRateHistory", retries), true)
        assertEquals(SheetLabour.Waiting(LOADING, failed = false, payFailed = PayInputFailed.HISTORY), ownSheet(sam, "sam").value.labour)
        retries.askAndWait()
        assertTrue(ownSheet(sam, "sam").value.signing!!.offer is SignOffer.Open)
    }

    /** The pay history is read from the list the rulebook names (known issue #405); with no name, no pay is guessed. */
    @Test fun withNoNameForThePayHistoryTheSheetSaysTheRulesDidNotLoad() = runTest(UnconfinedTestDispatcher()) {
        val sam = pages("sam", Rules("sam", true), true, rules - "PAY_RATE_HISTORY_COLLECTION")
        val sheet = sam.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").first { load ->
            load == PayLoad.RulesUnavailable || (load as? PayLoad.Ready)?.value?.labour.let { it != null && it != SheetLabour.Waiting(LOADING, failed = false) }
        }
        assertEquals(PayLoad.RulesUnavailable, sheet)
    }

    /** Known issue #793. Fails without the fix: with no signal nothing told the page that "Loading…" would never end. */
    @Test fun withNoSignalThePageKnowsWhatItWaitsForUntilTheSignalIsBack() = runTest(UnconfinedTestDispatcher()) {
        for ((kept, waitsFor) in listOf("bookings" to SheetNoSignal.BOOKINGS, "operativeDayRateHistory" to SheetNoSignal.PAY_HISTORY)) {
            var workedOut = 0
            val counted = rules + ("timesheetPayrollLines" to { a: JsonArray -> workedOut++; rules.getValue("timesheetPayrollLines")(a) })
            val reads = Rules("sam", true).apply { fromPhone.value = setOf(kept) }
            val sam = pages("sam", reads, true, counted)
            val sheets = sam.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
            val loading = sheets.first { (it as? PayLoad.Ready)?.value?.labour != null } as PayLoad.Ready
            assertEquals("$kept may still come", listOf<Any?>(null, false, 0), listOf(loading.value.noSignal, loading.offline, workedOut))
            val stopped = sheets.first { (it as? PayLoad.Ready)?.value?.noSignal != null } as PayLoad.Ready
            assertEquals(listOf<Any?>(waitsFor, true), listOf(stopped.value.noSignal, stopped.offline))
            assertEquals("the phone has no line to show", SheetLabour.Waiting(LOADING, failed = false), stopped.value.labour)
            assertTrue("it looked for the last ones it had: $kept", workedOut > 0)
            assertEquals(SignOffer.Held(LOADING, failed = false), stopped.value.signing!!.offer)
            reads.fromPhone.value = emptySet()
            val back = ownSheet(sam, "sam").value
            assertNull(back.noSignal)
            assertTrue(back.signing!!.offer is SignOffer.Open)
        }
    }

    /** The jobs of the bookings are waited for as well: without them the page stayed on "Loading…", and was not said to be offline. */
    @Test fun withNoSignalForAJobThePageSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val reads = Rules("sam", true).apply { jobsToCome.value = setOf("job-sam") }
        val stopped = pages("sam", reads, true).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
            .first { (it as? PayLoad.Ready)?.value?.noSignal != null } as PayLoad.Ready
        assertEquals(listOf<Any?>(SheetNoSignal.BOOKINGS, true), listOf(stopped.value.noSignal, stopped.offline))
    }

    /** Private pay that never comes for want of a signal; the pay history missing too, that is said first, as on the iPhone. */
    @Test fun withNoSignalForTheirPayDetailsThePageKnowsWhichIsMissing() = runTest(UnconfinedTestDispatcher()) {
        val withProfiles = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "payProfileReadPlan" to { json("""{"kind":"all"}""") },
            "PAY_PROFILES_COLLECTION" to { JsonPrimitive("payProfiles") },
        )
        for ((kept, waitsFor) in listOf(
            setOf("payProfiles") to SheetNoSignal.PAY_DETAILS,
            setOf("payProfiles", "operativeDayRateHistory") to SheetNoSignal.PAY_HISTORY,
        )) {
            val reads = Rules("sam", true).apply { fromPhone.value = kept }
            val stopped = pages("sam", reads, true, withProfiles, privatePay = true).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
                .first { (it as? PayLoad.Ready)?.value?.noSignal != null } as PayLoad.Ready
            assertEquals("$kept", listOf<Any?>(waitsFor, true), listOf(stopped.value.noSignal, stopped.offline))
        }
    }

    /**
     * The app was left for a minute: who the sheet is read for still stands ([OrganizationData.viewer]), the sheet does not.
     * What is signed or exported from it is read again first, so the page is loading until then, as before.
     */
    @Test fun aSheetThatComesBackIsReadAgainFirst() = runTest(UnconfinedTestDispatcher()) {
        val sam = pages("sam", Rules("sam", true), true)
        val sheet = sam.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
        settled(sheet)
        advanceTimeBy(60_000)
        assertEquals(PayLoad.Loading, sheet.first())
        settled(sheet)
    }

    /** Private pay the server refused is an answer: the page says that read failed, and never that there is no signal. */
    @Test fun refusedPrivatePayIsNotNoSignal() = runTest(UnconfinedTestDispatcher()) {
        val withProfiles = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "payProfileReadPlan" to { json("""{"kind":"all"}""") },
            "PAY_PROFILES_COLLECTION" to { JsonPrimitive("payProfiles") },
        )
        val sam = pages("sam", FailsUntilAsked(Rules("sam", true), "payProfiles", ReadRetries()), true, withProfiles, privatePay = true)
        var last: PayLoad<SheetDetail>? = null
        backgroundScope.launch { sam.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").collect { last = it } }
        advanceTimeBy(60_000)
        val sheet = (last as PayLoad.Ready).value
        assertEquals(PayInputFailed.PROFILE, (sheet.labour as SheetLabour.Waiting).payFailed)
        assertNull(sheet.noSignal)
    }

    /** The same for the person's private pay (iOS `PrivatePayOverlayReadiness.ownFailedMessage`). */
    @Test fun privatePayThatFailedIsSaid() = runTest(UnconfinedTestDispatcher()) {
        val withProfiles = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "payProfileReadPlan" to { json("""{"kind":"all"}""") },
            "PAY_PROFILES_COLLECTION" to { JsonPrimitive("payProfiles") },
        )
        val sam = pages("sam", FailsUntilAsked(Rules("sam", true), "payProfiles", ReadRetries()), true, withProfiles, privatePay = true)
        assertEquals(SheetLabour.Waiting(LOADING, failed = false, payFailed = PayInputFailed.PROFILE), ownSheet(sam, "sam").value.labour)
    }

    /** Fails without the fix: a sheet nobody could read was shown as a new, empty one (iOS `periodLoadFailed`). */
    @Test fun aSheetThatCouldNotBeReadIsNotAnEmptyOne() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val sam = pages("sam", FailsUntilAsked(Rules("sam", true), "settings/timesheet_sam_1", retries), true).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
        assertEquals(listOf(true, true), settled(sam).let { listOf(it.value.unread, it.offline) })
        retries.askAndWait()
        assertEquals("the server has none: a new sheet", listOf(false, false), settled(sam).value.let { listOf(it.unread, it.exists) })
    }

    /**
     * A pay run's sheet is not stored until something is saved. The signal going changes the list of people too, so the
     * page reads its sheet again: it stays the new sheet the server said it was. Opened with no signal, nobody has said.
     */
    @Test fun aNewSheetStaysWhenTheSignalGoes() = runTest(UnconfinedTestDispatcher()) {
        fun samsSheet(reads: Rules) =
            pages("sam", LosesSignal(reads, reads.fromPhone, "timesheet_sam_1"), true).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
        fun shown(load: PayLoad<SheetDetail>) = (load as? PayLoad.Ready ?: error("$load")).let { listOf(it.value.unread, it.value.exists, it.offline) }

        val online = Rules("sam", true)
        val seen = mutableListOf<PayLoad<SheetDetail>>()
        val sheet = samsSheet(online)
        backgroundScope.launch { sheet.collect { seen += it } }
        advanceTimeBy(60_000)
        assertEquals("the server has none: a new sheet", listOf(false, false, false), shown(seen.last()))
        online.fromPhone.value = setOf("users")
        advanceTimeBy(60_000)
        assertEquals("the signal went", listOf(false, false, true), shown(seen.last()))

        val offline = Rules("sam", true).apply { fromPhone.value = setOf("users") }
        assertEquals("opened with no signal", listOf(true, false, true), shown(settled(samsSheet(offline))))
    }

    // MARK: - Reviewing somebody's timesheet (A67)

    /** The reviewer's page stops at its own "not yet" here ([ManagerSheetBuilder]): what it read is in its request. */
    private val reviewing: Map<String, (JsonArray) -> JsonElement> = rules + mapOf(
        "timesheetWriterIsReviewer" to { JsonPrimitive(true) },
        "seesEveryUserTimesheet" to { JsonPrimitive(false) },
        "isTimesheetExported" to { JsonPrimitive(false) },
        "currencySymbol" to { JsonPrimitive("£") },
        "isTimesheetFullySigned" to { JsonPrimitive(false) },
        "isTimesheetAwaitingSignOff" to { JsonPrimitive(true) },
        "timesheetLineReviewActionsAllowed" to { JsonPrimitive(true) },
        "signedTimesheetChangeForPeriod" to { JsonNull },
        "signedTimesheetActions" to { json("""{"personMaySignAgain":false,"lineManagerMayCounterSign":true,"mayExport":true,"mayGenerateInvoice":true,"rebuildSnapshot":false}""") },
        "timesheetLoadedSheet" to { json("""{"exportedAtStored":false}""") },
        "timesheetTotals" to { json("""{"pendingEntries":0}""") },
        "timesheetLateExtrasSummary" to { json("""{"pending":0}""") },
        "timesheetSnapshotReady" to { json("""{"ready":false,"failed":false,"message":"$LOADING"}""") },
    )

    private suspend fun samsReviewed(p: Pages, ok: (OwnLabourInputs) -> Boolean): OwnLabourInputs =
        p.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").mapNotNull { (it as? PayLoad.Ready)?.value?.manager?.request?.inputs }.first(ok)

    /**
     * A reviewer signs off the person's days, never their own. Pia stands in for a viewer whose plan reads only their own
     * bookings: her own must not take the place of Sam's, and a list the rules refuse her is a failed read, not "none".
     */
    @Test fun aReviewersPageReadsThePersonsBookingsAndNeverTheirOwn() = switchOffAndOn { on ->
        for (viewer in listOf("mia", "pia")) {
            val reads = Rules(viewer, on)
            val refused = on && viewer == "pia"
            val inputs = samsReviewed(pages(viewer, reads, on, reviewing)) { if (refused) it.bookingsFailed else it.bookingsLoaded }
            assertEquals("$viewer, switch $on", if (refused) emptyList() else listOf("b-sam", "b-sam-row"), inputs.bookings.map { it.text("id") })
            assertEquals("$viewer, switch $on", listOf(!refused, refused), listOf(inputs.bookingsLoaded, inputs.bookingsFailed))
            assertTrue("${reads.asked}", reads.asked.containsAll(listOf("bookings operativeId sam", "managerSiteBookings userId sam", "managerSiteBookings userId sam-row")))
        }
    }

    // MARK: - Somebody whose own company is another one (owner, 26 Dec 2026: a rate of another company is never used)

    /** What Sam's document says while he is only visiting orgA: orgB pays him 999 a day, through PAYE. */
    private val samElsewhere = json("""{"email":"sam@example.test","formerUserIds":["sam-old"],"organizationId":"orgB","role":"admin","payBasis":"day","dayRate":999,"employmentType":"paye"}""")

    /** [reads] in a company whose `members` lists Sam while his own document names orgB, so the list of its people lacks him. */
    private inner class SamVisits(private val reads: Rules) : PlannedListener by reads {
        private fun one(id: String, data: JsonObject) = flowOf(PlannedRows(listOf(StoredDocument(id, data)), fromCache = false, failedSources = 0))
        override fun listenUsers(organizationId: String) = reads.listenUsers(organizationId).map { rows -> rows.copy(documents = rows.documents.filterNot { it.id == "sam" }) }
        override fun listenOrganization(organizationId: String) = one("orgA", json("""{"members":{"mia":"manager","pia":"operative","sam":"operative"}}"""))
        override fun listenDocument(path: String) = if (path == "users/sam") one("sam", samElsewhere) else reads.listenDocument(path)
    }

    private val visiting: Map<String, (JsonArray) -> JsonElement> = rosterAnswers.toMap() - "effectivePermissions" + mapOf<String, (JsonArray) -> JsonElement>(
        "MEMBER_LINE_MANAGERS_COLLECTION" to { JsonPrimitive("memberLineManagers") },
        "parseMemberLineManagerDocuments" to { json("{}") },
        "withOrganizationLineManager" to { a -> a[0] },
        "payProfilePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        // Sam's own session: his document without the other company's pay, as `organizationSessionUser` answers.
        "organizationSessionUser" to { a ->
            val input = a[0].jsonObject
            val cleaned = cannedOrganizationPayPerson.second(JsonArray(listOf(obj("organizationId" to input.getValue("organizationId"), "person" to input.getValue("user"), "payProfile" to JsonNull)))).jsonObject
            obj(
                "profile" to json("""{"organizationId":"orgA","home":false,"source":"members","level":"operative","isSuperAdmin":false,"isActive":true,"permissions":{},"annualLeaveSelfBook":false,"timesheetSelfSign":false,"assignedManagerUserIds":[],"assignedManagerUserId":null,"hasNoLineManager":false}"""),
                "user" to JsonObject(cleaned + mapOf("organizationId" to JsonPrimitive("orgA"), "role" to JsonPrimitive("operative"))),
            )
        },
    )

    /** What a page shows once Sam's own document is in too: the page itself never waits for it. */
    private fun <T> TestScope.onceRead(page: Flow<PayLoad<T>>): PayLoad.Ready<T> {
        var last: PayLoad<T>? = null
        val job = backgroundScope.launch { page.collect { last = it } }
        advanceTimeBy(60_000)
        job.cancel()
        return last as? PayLoad.Ready ?: error("$last")
    }

    /** The day rate a `timesheetPayrollLines` input is priced with: the pay profile's here, else the one on the person it holds; null: "Rate not set". */
    private fun rateIn(input: JsonObject): JsonElement? =
        (input["payProfile"] as? JsonObject)?.getValue("fields")?.jsonObject?.get("dayRate") ?: input.getValue("person").jsonObject["dayRate"]

    /**
     * Sam's timesheet for his line manager (its lines, its sign-off and the copy stored with it are worked out from these
     * inputs), in an export, PDF or invoice of it, and as he sees it himself: the same rate, which is this company's or none, and
     * the rule is told his own company is another one. Failed before: the first two were priced at orgB's 999, and with private pay
     * off none of them had the rate this company keeps for him.
     */
    @Test fun aVisitorsTimesheetIsPricedAsThisCompanyPaysThem() = runTest(UnconfinedTestDispatcher()) {
        for (here in listOf(null, json("""{"dayRate":150}"""))) for (private in listOf(false, true)) {
            val data = stored + ("payProfiles" to listOfNotNull(here?.let { StoredDocument("sam", it) }))
            fun rate(inputs: OwnLabourInputs) = OwnTimesheetLabour(CannedEngine(rules), "Europe/London").linesInput(inputs, json("{}"), "2026-12-07", "2026-12-13").let { rateIn(it) to it["otherCompanyPerson"] }
            val mia = pages("mia", SamVisits(Rules("mia", true, data = data)), true, reviewing + privatePayRules + visiting, privatePay = private)
            val reviewed = rate(samsReviewed(mia) { it.bookingsLoaded && it.payProfileLoaded })
            val exported = rate((mia.exports.read(listOf("sam"), labour = true) as ExportInputs.Ready).people.getValue("sam").also { assertEquals(ExportPayStatus.READY, it.pay) }.inputs)

            var asked: JsonObject? = null
            val own = rules + privatePayRules + visiting + ("timesheetPayrollLines" to { a: JsonArray -> asked = a[0].jsonObject; json("""{"lines":[],"calculationFailed":false}""") })
            val membership = OrganizationSessionInputs(membership = null, membersRole = "operative", creatorUserId = null, lineManagerRecord = null)
            // As `organizationSessionUser` leaves his document: the open company, and his own beside it.
            val signedIn = json("""{"organizationId":"orgA","homeOrganizationId":"orgB"}""")
            onceRead(pages("sam", SamVisits(Rules("sam", true, data = data)), true, own, privatePay = private, person = signedIn, otherCompany = membership).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13"))
            assertEquals("pay here: $here, private pay $private", List(3) { here?.get("dayRate") to JsonPrimitive(true) }, listOf(reviewed, exported, rateIn(asked!!) to asked!!["otherCompanyPerson"]))
        }
        // Pia is of this company: with the switch off her pay is on her row, and the rule is told nothing.
        val pia = pages("mia", SamVisits(Rules("mia", true)), true, reviewing + privatePayRules + visiting).pay.sheet("timesheet_pia_1", "pia", "2026-12-07", "2026-12-13")
            .mapNotNull { (it as? PayLoad.Ready)?.value?.manager?.request?.inputs }.first { it.bookingsLoaded && it.payProfileLoaded }
        assertFalse(pia.otherCompanyPerson)
        assertFalse("otherCompanyPerson" in OwnTimesheetLabour(CannedEngine(rules), "Europe/London").linesInput(pia, json("{}"), "2026-12-07", "2026-12-13"))
    }

    /** The same for whether he is PAYE, on Users' overtime and his claims: orgB's PAYE is not this company's. */
    @Test fun aVisitorIsPayeOnlyWhenThisCompanySaysSo() = runTest(UnconfinedTestDispatcher()) {
        for ((type, paye) in listOf(null to false, "self_employed" to false, "paye" to true)) for (private in listOf(false, true)) {
            val data = stored + ("payProfiles" to listOfNotNull(type?.let { StoredDocument("sam", json("""{"employmentType":"$it"}""")) }))
            val mia = pages("mia", SamVisits(Rules("mia", true, data = data)), true, rules + privatePayRules + visiting, privatePay = private)
            val case = "$type, private pay $private"
            val people = onceRead(mia.pay.overtimePeople).value.associateBy { it.id }
            // Nobody chose a type for him here: "Not set", which is neither PAYE nor self-employed (RULEBOOK §8, 1.189.0).
            assertEquals(case, (if (type == null) null else paye) to (if (type == null) "Not set" else null), people.getValue("sam").let { it.paye to it.typeNotSet })
            assertNull("$case: Pia is of this company", people.getValue("pia").typeNotSet)
            assertEquals(case, paye, onceRead(mia.pay.claims("sam", "priceWork", FROM, TO)).value.paye)
        }
    }

    // MARK: - What a line manager who is no admin was not given (owner, 26 Dec 2026: pay nobody read is never "no pay")

    /**
     * [reads] for a line manager: each pay profile is a document of its own. One in [refused] has answered, with nothing, as in
     * [FirestorePlannedListener]: only [PlannedRows.sources] says it is not "none stored". Asked for alone it is a failed read.
     * [sheets]: her people's stored timesheets, for the list of them. The read of one in [failed] ends with an error instead.
     */
    private class PayByPerson(
        private val reads: PlannedListener, private val stored: Map<String, JsonObject>, private val refused: Set<String>, private val sheets: List<StoredDocument> = emptyList(),
        private val failed: Set<String> = emptySet(),
    ) : PlannedListener by reads {
        /** The ids of the pay profiles asked for. */
        val asked = mutableSetOf<String>()
        private fun answer(id: String) = if (id in refused) SourceAnswer.Refused else if (id in failed) SourceAnswer.Failed else SourceAnswer.Server
        private fun held(ids: List<String>) = ids.filter { it !in refused && it !in failed }.mapNotNull { id -> stored[id]?.let { StoredDocument(id, it) } }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            if (sheets.isNotEmpty() && queries.all { it.collection == "settings" }) return flowOf(PlannedRows(sheets, fromCache = false, failedSources = 0))
            val ids = (queries.singleOrNull() as? PlannedQuery.Documents)?.takeIf { it.collection == "payProfiles" }?.ids ?: return reads.listen(organizationId, queries, dateFromMs)
            asked += ids
            val errors = ids.count(failed::contains)
            return flowOf(PlannedRows(held(ids), fromCache = errors > 0, failedSources = errors, sources = ids.map(::answer)))
        }
        override fun listenDocument(path: String): Flow<PlannedRows> {
            if ("/payProfiles/" !in path) return reads.listenDocument(path)
            val id = path.substringAfterLast('/')
            asked += id
            return flowOf(if (id in refused || id in failed) PlannedRows(emptyList(), fromCache = true, failedSources = 1, refused = id in refused) else PlannedRows(held(listOf(id)), fromCache = false, failedSources = 0))
        }
        override fun listenOldLoginDocument(path: String): Flow<PlannedRows> =
            if (path.substringAfterLast('/') in refused) flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0)) else listenDocument(path)
    }

    /** Mia is no admin: the plans name the people whose pay she may see, [people] of them, and their older logins are tried after. */
    private fun forALineManager(vararg people: String): Map<String, (JsonArray) -> JsonElement> = privatePayRules + visiting + mapOf<String, (JsonArray) -> JsonElement>(
        "payProfileReadPlan" to { obj("kind" to JsonPrimitive("documents"), "ids" to list(listOf("mia") + people)) },
        "rateHistoryQueryPlan" to { obj("kind" to JsonPrimitive("people"), "userIds" to list(listOf("mia") + people), "operativeIds" to empty) },
        "personPayProfileIds" to { a -> list(ids(a[0].jsonObject, empty)) },
        "personPayProfile" to { a -> ids(a[0].jsonObject, empty).firstNotNullOfOrNull { id -> a[1].jsonArray.firstOrNull { it.jsonObject["subjectId"] == JsonPrimitive(id) } } ?: JsonNull },
    )

    /**
     * His line manager's page of Sam's timesheet (what is signed off is worked out from the same inputs) and an export of it, for
     * Sam of this company and Sam visiting it. The server refuses Mia his pay, whether or not the plan asks for it: neither has
     * his pay, so neither shows "Rate not set" or £0. The plan leaving him out, his rate changes are not "none" either (that
     * failed before: they counted as read).
     */
    @Test fun aLineManagersPageAndExportWaitForPayTheyWereNotGiven() = runTest(UnconfinedTestDispatcher()) {
        for (visits in listOf(false, true)) for (planned in listOf(true, false)) {
            val rules = reviewing + if (planned) forALineManager("sam", "pia") else forALineManager("pia")
            fun mia(refused: Set<String>) = Rules("mia", true).let { if (visits) SamVisits(it) else it }
                .let { pages("mia", PayByPerson(it, mapOf("sam" to json("""{"dayRate":150}""")), refused), true, rules, privatePay = true) }
            val case = "visits $visits, planned $planned"
            val page = samsReviewed(mia(setOf("sam"))) { it.bookingsLoaded && it.payFailed != null }
            assertFalse(case, page.payProfileLoaded)
            assertEquals(case, planned, page.rateHistoryLoaded)
            assertEquals(case, if (planned) PayInputFailed.PROFILE else PayInputFailed.HISTORY, page.payFailed)
            suspend fun exported(refused: Set<String>) = (mia(refused).exports.read(listOf("sam"), labour = true) as ExportInputs.Ready).people.getValue("sam")
            assertEquals(case, ExportPayStatus.FAILED, exported(setOf("sam")).pay)
            // Given his pay all the same, the rate changes still count only when they were asked for.
            assertEquals(case, listOf(true, planned), exported(emptySet()).inputs.let { listOf(it.payProfileLoaded, it.rateHistoryLoaded) })
        }
    }

    /**
     * What this company pays somebody of another company, with private pay off and on (RULEBOOK §8, 1.189.0): none stored is "no
     * rate here", a refusal is Mia not being given it, and a read that failed is not known. The last two price nothing, and only
     * the failed one says the pay could not be read. With the switch off nobody else's profile is asked for.
     */
    @Test fun missingRefusedAndFailedPayOfAVisitorAreKeptApart() = runTest(UnconfinedTestDispatcher()) {
        for (private in listOf(false, true)) {
            fun reads(stored: Map<String, JsonObject> = emptyMap(), refused: Set<String> = emptySet(), failed: Set<String> = emptySet()) =
                PayByPerson(SamVisits(Rules("mia", true)), stored, refused, failed = failed)
            suspend fun read(reads: PayByPerson): Triple<Boolean, PayInputFailed?, String> {
                val mia = pages("mia", reads, true, reviewing + forALineManager("sam", "pia"), privatePay = private)
                val page = samsReviewed(mia) { it.bookingsLoaded && (it.payProfileLoaded || it.payFailed != null) }
                assertTrue(page.otherCompanyPerson)
                assertNull("nothing of orgB's pay", page.payProfile?.takeIf { !page.payProfileLoaded })
                return Triple(page.payProfileLoaded, page.payFailed, (mia.exports.read(listOf("sam"), labour = true) as ExportInputs.Ready).people.getValue("sam").pay)
            }
            val case = "private pay $private"
            assertEquals(case, Triple(true, null, ExportPayStatus.READY), read(reads(mapOf("sam" to json("""{"dayRate":150}""")))))
            val none = reads()
            assertEquals("$case, none stored", Triple(true, null, ExportPayStatus.READY), read(none))
            if (!private) assertEquals("only his", setOf("sam", "sam-old"), none.asked)
            assertEquals("$case, refused", Triple(false, PayInputFailed.PROFILE, ExportPayStatus.FAILED), read(reads(refused = setOf("sam"))))
            assertEquals("$case, failed", Triple(false, PayInputFailed.NOT_READ, ExportPayStatus.FAILED), read(reads(failed = setOf("sam"))))
        }
    }

    /**
     * This company's line manager for Sam is in a record of its own, read after its people. Until it is in, Mia is not his line
     * manager and the plan leaves his pay out; then the plan is asked again and his pay read (RULEBOOK §8, 1.189.0).
     */
    @Test fun hisPayIsReadOnceTheLineManagersRecordIsIn() = runTest(UnconfinedTestDispatcher()) {
        for (private in listOf(false, true)) {
            val records = MutableStateFlow(emptyList<StoredDocument>())
            val pay = PayByPerson(SamVisits(Rules("mia", true)), mapOf("sam" to json("""{"dayRate":150}""")), refused = emptySet())
            val reads = object : PlannedListener by pay {
                override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
                    if (queries.any { it.collection == "memberLineManagers" }) records.map { PlannedRows(it, fromCache = false, failedSources = 0) } else pay.listen(organizationId, queries, dateFromMs)
            }
            val plans = mutableListOf<List<String>>()
            fun managed(person: JsonElement) = person.jsonObject["lineManager"] == JsonPrimitive("mia")
            val answers = reviewing + forALineManager("pia") + mapOf<String, (JsonArray) -> JsonElement>(
                "parseMemberLineManagerDocuments" to { a -> JsonObject(a[0].jsonArray.associate { it.id() to it.jsonObject.getValue("data") }) },
                "withOrganizationLineManager" to { a -> (a[1].jsonObject["record"] as? JsonObject)?.let { JsonObject(a[0].jsonObject + ("lineManager" to it.getValue("userId"))) } ?: a[0] },
                "payProfileReadPlan" to { a ->
                    val ids = listOf("mia", "pia") + a[1].jsonArray.filter(::managed).map { it.id() }
                    plans += ids
                    obj("kind" to JsonPrimitive("documents"), "ids" to list(ids))
                },
                "rateHistoryQueryPlan" to { a -> obj("kind" to JsonPrimitive("people"), "userIds" to list(listOf("mia") + a[1].jsonArray.filter(::managed).map { it.id() }), "operativeIds" to empty) },
            )
            val seen = mutableListOf<OwnLabourInputs>()
            backgroundScope.launch {
                pages("mia", reads, true, answers, privatePay = private).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
                    .mapNotNull { (it as? PayLoad.Ready)?.value?.manager?.request?.inputs }.collect { seen += it }
            }
            advanceTimeBy(60_000)
            assertFalse("private pay $private: ${plans.toSet()}", plans.any { "sam" in it })
            assertFalse(seen.last().rateHistoryLoaded)
            records.value = listOf(StoredDocument("sam", json("""{"userId":"mia"}""")))
            advanceTimeBy(60_000)
            assertTrue("private pay $private: asked again", "sam" in plans.last())
            assertEquals("private pay $private", listOf<Any?>(true, true, JsonPrimitive(150)), seen.last().let { listOf(it.payProfileLoaded, it.rateHistoryLoaded, it.payProfile?.getValue("fields")?.jsonObject?.get("dayRate")) })
        }
    }

    /**
     * User timesheets of a line manager who is no admin. Sam's pay is refused: his signed sheet keeps its place and has no
     * figures, as before the pay is read, while Pia's says her bookings changed. Failed before: he counted as self-employed with
     * no pay, so his sheet moved to the ones waiting for a signature. Pay stored under the login he had before is his.
     */
    @Test fun aLineManagersListSaysNothingOfPayTheyWereNotGiven() = runTest(UnconfinedTestDispatcher()) {
        val moved = """"moved":{"reopened":true,"changed":true,"waitingFor":"lineManager"}"""
        val sheets = listOf(sheet("sam", "2026-12-07", "2026-12-13", "signed", moved), sheet("pia", "2026-12-07", "2026-12-13", "signed", moved))
        val typesAsked = mutableMapOf<String, JsonElement?>()
        val answers = listed + forALineManager("sam", "pia") + mapOf<String, (JsonArray) -> JsonElement>(
            "exportedTimesheetHistorySubjects" to { JsonArray(listOf("sam", "pia").map { obj("userId" to JsonPrimitive(it)) }) },
            "userTimesheetQueue" to { a ->
                JsonArray(a[0].jsonObject.getValue("sheets").jsonArray.mapIndexed { i, row ->
                    val change = row.jsonObject["bookingsChange"] != null
                    obj("sheetIndex" to JsonPrimitive(i), "personId" to row.jsonObject.getValue("userId"), "bucket" to JsonPrimitive(if (change) "awaiting" else "signed"))
                })
            },
            "timesheetPayrollLines" to { a ->
                val person = a[0].jsonObject.getValue("person").jsonObject
                typesAsked[person.id()] = person["employmentType"]
                json("""{"lines":[],"calculationFailed":false}""")
            },
            "timesheetRowFigures" to { json("""{"lineText":"Hrs 16"}""") },
            "paymentRunPeriodText" to { JsonPrimitive("") },
        )
        val pia = "pia" to json("""{"employmentType":"self_employed"}""")
        for (visits in listOf(false, true)) {
            val rules = Rules("mia", true)
            fun list(profiles: Map<String, JsonObject>, refused: Set<String>): Map<String, Pair<String, String?>> {
                typesAsked.clear()
                val page = onceRead(pages("mia", PayByPerson(if (visits) SamVisits(rules) else rules, profiles, refused, sheets), true, answers, privatePay = true, level = "manager").pay.userTimesheets)
                return (page.value.awaiting + page.value.signed).associate { it.personId to (it.bucket to it.figures) }
            }
            val changed = "awaiting" to "Hrs 16"
            assertEquals("refused, visits $visits", mapOf("sam" to ("signed" to null), "pia" to changed), list(mapOf(pia), setOf("sam")))
            assertEquals("nothing is worked out for him", setOf("pia"), typesAsked.keys)
            assertEquals("none stored, visits $visits", mapOf("sam" to changed, "pia" to changed), list(mapOf(pia), emptySet()))
            assertNotEquals("orgB's PAYE is not his here", JsonPrimitive("paye"), typesAsked["sam"])
            assertEquals("under his login from before, visits $visits", mapOf("sam" to changed, "pia" to changed), list(mapOf(pia, "sam-old" to json("""{"employmentType":"paye"}""")), emptySet()))
            assertEquals(JsonPrimitive("paye"), typesAsked["sam"])
        }
    }

    /**
     * The versions of an exported pay run have what each was signed at (`timesheetExportedTotal`), whatever is known of the
     * person's pay: it is still coming, the read of it failed or was refused, their change of employment type has no day any
     * calendar has. Failed before: they said "—" until it was here. Whose pay this viewer may not see has no versions at all.
     */
    @Test fun anExportedPayRunsVersionsHaveTheirTotalsWithoutThePay() = runTest(UnconfinedTestDispatcher()) {
        val sheets = listOf("sam", "pia").flatMap { person ->
            val first = sheet(person, "2026-11-30", "2026-12-06", "exported")
            listOf(first, StoredDocument("${first.id}_rev1", first.data))
        }
        val answers = listed + forALineManager("sam", "pia") + mapOf<String, (JsonArray) -> JsonElement>(
            "exportedTimesheetHistorySubjects" to { JsonArray(listOf("sam", "pia").map { obj("userId" to JsonPrimitive(it)) }) },
            "userTimesheetQueue" to { empty },
            "timesheetVersionsForPeriod" to { a ->
                JsonArray(a[0].jsonArray.groupBy { it.jsonObject.getValue("data").jsonObject["userId"] }.values.map { rows ->
                    JsonArray(rows.map { JsonObject(it.jsonObject + mapOf("exported" to JsonPrimitive(true), "baseDocumentId" to rows.first().jsonObject.getValue("documentId"))) })
                })
            },
            "timesheetEarlierVersions" to { a -> JsonArray(a[0].jsonArray.dropLast(1).reversed()) },
            "timesheetExportedTotal" to { JsonPrimitive(1250) },
            "timesheetRevisionCopy" to { json("""{"label":"REV 1","invoiceNumber":"","differenceText":"+£1.00","note":""}""") },
            "TIMESHEET_ORIGINAL_VERSION_LABEL" to { JsonPrimitive("Original") },
            "TIMESHEET_REVISION_TOTAL_UNKNOWN" to { JsonPrimitive("Total not available") },
            "paymentRunPeriodText" to { JsonPrimitive("") },
        )
        fun UserTimesheets.totals() = exported.associate { row -> row.personId to row.versions.map { it.total to it.difference } }
        fun totals(sam: JsonObject, refused: Set<String> = emptySet(), rules: Rules = Rules("mia", true), failed: Set<String> = emptySet()): Map<String, List<Pair<String?, String?>>> =
            onceRead(pages("mia", PayByPerson(rules, mapOf("sam" to sam), refused, sheets, failed), true, answers, privatePay = true, level = "manager").pay.userTimesheets).value.totals()
        val known = List(2) { "£255.00" to "+£1.00" }
        val odd = changedType(ODD_DATE).second.single().data
        assertEquals(mapOf("sam" to known, "pia" to known), totals(json("""{"employmentType":"self_employed"}""")))
        assertEquals("his change of employment type", mapOf("sam" to known, "pia" to known), totals(odd))
        assertEquals("the bookings failed too", mapOf("sam" to known, "pia" to known), totals(odd, rules = Rules("mia", true, refused = setOf("bookings"))))
        assertEquals("his pay was refused", mapOf("sam" to known, "pia" to known), totals(json("{}"), refused = setOf("sam")))
        assertEquals("the read of it failed", mapOf("sam" to known, "pia" to known), totals(json("{}"), failed = setOf("mia", "sam", "pia")))

        val seen = mutableListOf<Map<String, List<Pair<String?, String?>>>>()
        val slow = SlowServer(PayByPerson(Rules("mia", true), mapOf("sam" to json("{}")), emptySet(), sheets), setOf("payProfiles"))
        backgroundScope.launch { pages("mia", slow, true, answers, privatePay = true, level = "manager").pay.userTimesheets.collect { page -> (page as? PayLoad.Ready)?.let { seen += it.value.totals() } } }
        advanceTimeBy(400)
        assertEquals("while it is coming", mapOf("sam" to known, "pia" to known), seen.lastOrNull())
        advanceTimeBy(60_000)
        assertEquals("and once it is here", listOf(mapOf("sam" to known, "pia" to known)), seen.distinct())

        val notHis = answers + mapOf<String, (JsonArray) -> JsonElement>("canViewPersonPay" to { a -> JsonPrimitive(a[1].jsonObject["id"] != JsonPrimitive("sam")) })
        val page = onceRead(pages("mia", PayByPerson(Rules("mia", true), mapOf("sam" to json("{}")), emptySet(), sheets, emptySet()), true, notHis, privatePay = true, level = "manager").pay.userTimesheets).value
        assertEquals("whose pay she may not see", mapOf("sam" to emptyList(), "pia" to known), page.totals())
    }

    /**
     * Known issue #152 (1): the person's leave beside the sheet, from the app's one leave list. Somebody at the operative level
     * may read only their own once `operativeOwnLeave` is on (`readsEveryLeave` false): their page shows none, as the iPhone.
     */
    @Test fun aReviewersPageHasThePersonsLeave() = switchOffAndOn { on ->
        val leave = reviewing + mapOf<String, (JsonArray) -> JsonElement>(
            "operativeOwnLeaveEnabled" to { JsonPrimitive(on) },
            "leaveQueryPlan" to { a ->
                val whole = a[0].jsonObject["uid"] == JsonPrimitive("mia") || a[1].jsonObject["operativeOwnLeave"] != JsonPrimitive(true)
                json(if (whole) """{"readsEveryLeave":true,"queries":[{"kind":"all","collection":"holidayBookings"}]}""" else """{"readsEveryLeave":false,"queries":[{"kind":"own","collection":"holidayBookings","anyOf":[{"field":"userId","op":"in","values":["pia"]}]}]}""")
            },
            "parseHolidayDocuments" to { a -> JsonArray(a[0].jsonArray.map { JsonObject(mapOf("id" to it.jsonObject.getValue("id")) + it.jsonObject.getValue("data").jsonObject) }) },
            "leaveRecordsForAccount" to { a -> JsonArray(a[0].jsonArray.filter { it.jsonObject["userId"] == a[1].jsonObject["id"] }) },
            "timesheetLeaveLines" to { a -> JsonArray(a[0].jsonArray.map { obj("id" to it.jsonObject.getValue("id"), "dayKey" to a[1].jsonObject.getValue("startDayKey"), "timeSlot" to JsonPrimitive("Full Day"), "label" to JsonPrimitive("Annual leave")) }) },
            "effectivePayrollTimePolicy" to { json("{}") },
            "leaveHalfDayWindows" to { json("""{"day":{"start":450,"end":960},"am":{"start":450,"end":705},"pm":{"start":705,"end":960}}""") },
            "formatClockMinutes" to { a -> JsonPrimitive("m${a[0]}") },
        )
        val data = stored + ("holidayBookings" to listOf(StoredDocument("h-sam", json("""{"userId":"sam"}""")), StoredDocument("h-pia", json("""{"userId":"pia"}"""))))
        for (viewer in listOf("mia", "pia")) {
            val reads = Rules(viewer, on, refused = emptySet(), data = if (on && viewer == "pia") stored else data)
            val shown = pages(viewer, reads, on, leave).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").mapNotNull { (it as? PayLoad.Ready)?.value?.reviewLeave }.first()
            val expected = if (on && viewer == "pia") ReviewLeave() else ReviewLeave(listOf(SheetLeaveLine("h-sam", "2026-12-07", "Annual leave · m450–m960")))
            assertEquals("$viewer, switch $on", expected, shown)
        }
    }

    /**
     * Fails without the fix: Sam's booking filed under his Operatives row was never asked for once that list was refused,
     * and the sheet could be signed off without it, with nothing said.
     */
    @Test fun aRefusedListOfPeopleHoldsTheSignOff() = switchOffAndOn { on ->
        assertEquals("both are asked for when the lists are read", listOf("b-sam", "b-sam-row"), samsReviewed(pages("mia", Rules("mia", on), on, reviewing)) { it.bookingsLoaded }.bookings.map { it.text("id") })
        val held = samsReviewed(pages("mia", Rules("mia", on, refused = setOf("operatives")), on, reviewing)) { it.bookings.isNotEmpty() }
        assertEquals(listOf(false, false, true), listOf(held.bookingsLoaded, held.bookingsFromServer, held.bookingsFailed))
    }

    /** Without the organisation there is no currency and no working hours: the page says so, and offers nothing to sign off. */
    @Test fun aRefusedOrganisationOffersNoSignOff() = switchOffAndOn { on ->
        val seen = mutableListOf<PayLoad<SheetDetail>>()
        val sheet = pages("mia", Rules("mia", on, refused = setOf("organizations")), on, reviewing).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")
        backgroundScope.launch { sheet.collect { seen += it } }
        advanceTimeBy(60_000)
        assertEquals(PayLoad.RulesUnavailable, seen.last())
        assertTrue("$seen", seen.none { (it as? PayLoad.Ready)?.value?.manager != null })
    }

    /** The labour page and the page without labour both hand the reviewer's save the sheet they show; a box keeps the one it opened with. */
    @Test fun aReviewersSaveIsGivenTheSheetThePageShows() = runTest(UnconfinedTestDispatcher()) {
        val answers = reviewing + ("timesheetLoadedSheet" to { a: JsonArray -> JsonObject(a[0].jsonObject.filterKeys { it == "userId" } + ("exportedAtStored" to JsonPrimitive(false))) })
        val sheet = settled(pages("mia", HasSheet(Rules("mia", enforced = true), "timesheet_sam_1", json("""{"userId":"sam","managerNote":"Late"}""")), true, answers).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")).value
        val shown = json("""{"userId":"sam","exportedAtStored":false}""")
        assertEquals(shown, sheet.manager!!.request.shown)
        assertEquals(shown, sheet.shownToReviewer)
        val opened = json("""{"userId":"sam","managerNote":"when the box opened"}""")
        assertEquals(opened, sheet.savingOn(opened).shownToReviewer)
        assertEquals("only the sheet it is compared with", sheet, sheet.savingOn(opened).savingOn(shown))
        // A plan without the person's bookings: no labour part, the ✓ ✕ ⚙ alone.
        val request = EntryReviewRequest("timesheet_sam_1", "sam", listOf("sam"), "2026-12-07", "2026-12-13", SheetReviewer(reviewer = true, subjectSelfSigned = false), shown)
        val plain = sheet.copy(manager = null, review = SheetReview(request.who, canDecide = true, request = request))
        assertEquals(shown to opened, plain.shownToReviewer to plain.savingOn(opened).shownToReviewer)
        assertEquals(plain, plain.savingOn(null))
    }

    /**
     * An open box is known after a restart by its sheet's mark. The rulebook reads a date that is not stored as the moment of
     * reading: left in, the mark was another one after every restart, and the box always closed.
     */
    @Test fun theSameSheetHasTheSameMarkWheneverItIsRead() = runTest(UnconfinedTestDispatcher()) {
        suspend fun mark(at: Long, readAs: String, stored: JsonObject = json("""{"userId":"sam","managerNote":"Late"}""")): String {
            val answers = reviewing + ("timesheetLoadedSheet" to { a: JsonArray ->
                assertEquals(JsonPrimitive(at), a[1].jsonObject["nowMs"])
                json("""{"exportedAtStored":false,"managerNote":${a[0].jsonObject["managerNote"]},"expenseEntries":[{"id":"E1","date":"$readAs"}],"weeklyReportOverride":{"approvedAt":"$readAs"}}""")
            })
            val sheet = settled(pages("mia", HasSheet(Rules("mia", enforced = true), "timesheet_sam_1", stored), true, answers, now = { at }).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")).value
            return sheetMark(sheet.shownToReviewer, sheet.shownReadAtMs)
        }
        val opened = mark(1796724000000L, "2026-12-08T10:00:00.000Z")
        assertEquals(opened, mark(1796724060250L, "2026-12-08T10:01:00.250Z"))
        assertNotEquals("a stored date counts", opened, mark(1796724000000L, "2026-12-07T00:00:00.000Z"))
        assertNotEquals("and so does everything else", opened, mark(1796724000000L, "2026-12-08T10:00:00.000Z", json("""{"userId":"sam","managerNote":"Later"}""")))
        assertEquals("in whatever order the fields came", sheetMark(json("""{"a":1,"b":{"c":2,"d":[3]}}"""), null), sheetMark(json("""{"b":{"d":[3],"c":2},"a":1}"""), null))
    }

    /**
     * The ⚙ box opens on what the person asks now for an item they changed after it was declined (RULEBOOK §8, 1.167.0:
     * `pending` with a revised amount of 0), never on that £0. Fails without the fix. The others keep the reviewer's own
     * revised amount, or the item's.
     */
    @Test fun theAmountBoxOpensOnWhatADeclinedItemsOwnerAsksNow() = runTest(UnconfinedTestDispatcher()) {
        fun row(id: String, decision: String, revised: String) =
            """{"id":"$id","title":"Tolls","dayKey":"2026-12-08","amount":20,"managerDecision":"$decision","managerRevisedAmount":$revised}"""
        val rows = listOf(row("changed", "pending", "0"), row("edited", "edited", "12.5"), row("declined", "declined", "null"), row("new", "pending", "null"))
        val answers = reviewing + cannedMakeChangesRules + mapOf(
            "parseTimesheetEntries" to { _: JsonArray -> json("""{"priceWorkEntries":[],"expenseEntries":[${rows.joinToString(",")}]}""") },
            "timesheetEntryEffectiveAmount" to { a: JsonArray -> if (a[0] == JsonPrimitive("declined")) JsonPrimitive(0) else if (a[1] == JsonNull) a[2] else a[1] },
            "formatMoney" to { a: JsonArray -> JsonPrimitive("£" + a[0].jsonPrimitive.content) },
        )
        val sheet = settled(pages("mia", Rules("mia", enforced = true), true, answers).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")).value
        assertEquals(listOf("changed" to 20.0, "edited" to 12.5, "declined" to 20.0, "new" to 20.0), sheet.expenses.map { it.id to it.editAmount })
        assertEquals(listOf("£20.0", "£12.5", "£20.0", "£20.0"), sheet.expenses.map { it.editAmountText })
        assertEquals("it counts £0 until it is reviewed again", listOf("£0.0", "£12.5", "£0.0", "£20.0"), sheet.expenses.map { it.decidedAmount })
        assertEquals(listOf("changed"), sheet.expenses.filter { it.declinedWaiting != null }.map { it.id })
    }

    /**
     * Known issue #1981: Sam added a receipt, under the login he has now, to a sheet kept under his older one. Failed before: the entries
     * were read without his other logins, so his line manager's page had no file and no count, and his own no count.
     */
    @Test fun aFileAddedUnderThePresentLoginIsOnAnOlderLoginsSheet() = runTest(UnconfinedTestDispatcher()) {
        val file = json("""{"path":"organizations/orgA/payeClaims/sam/sam_1796724000000.jpg","name":"Receipt","kind":"photo"}""")
        val entry = json("""{"id":"e1","title":"Tolls","dayKey":"2026-12-08","amount":20,"managerDecision":"pending","managerRevisedAmount":null}""")
        val read = mapOf<String, (JsonArray) -> JsonElement>(
            // As the packed rule: a file of a login that is neither the sheet's own nor one it was given is left out.
            "parseTimesheetEntries" to { a ->
                val his = JsonPrimitive("sam") in (a[2].jsonObject["ownerUserIds"] as? JsonArray).orEmpty()
                obj("priceWorkEntries" to empty, "expenseEntries" to JsonArray(listOf(JsonObject(entry + ("evidence" to JsonArray(if (his) listOf(file) else emptyList()))))))
            },
            "timesheetEntryEffectiveAmount" to { a -> a[2] },
            "timesheetLineAmountShown" to { a -> obj("amount" to a[0].jsonObject.getValue("amount"), "was" to JsonNull) },
            "claimEvidenceCountText" to { a -> JsonPrimitive("files: ${a[0].jsonPrimitive.content}") },
        )
        suspend fun expense(viewer: String, answers: Map<String, (JsonArray) -> JsonElement>) =
            settled(pages(viewer, Rules(viewer, enforced = true), true, answers).pay.sheet("timesheet_sam-old_1", "sam", "2026-12-07", "2026-12-13")).value.expenses.single()
        val reviewed = expense("mia", reviewing + cannedMakeChangesRules + read)
        assertEquals(listOf(file), reviewed.evidence)
        assertEquals("files: 1", reviewed.evidenceCount)
        assertEquals("his own page counts it too", "files: 1", expense("sam", cannedMakeChangesRules + rules + read).evidenceCount)
    }

    /** The ⚙ box opens in whole pence, rounded by the rulebook (`roundPennies`; its own answers, node): 1.005 is 1.00, not 1.01. */
    @Test fun theAmountBoxOpensInTheRulebooksPennies() = runTest(UnconfinedTestDispatcher()) {
        val pennies = mapOf(22.125 to 22.13, 22.135 to 22.14, 1.005 to 1.0)
        val rows = pennies.keys.map { """{"id":"e$it","title":"Tolls","dayKey":"2026-12-08","amount":$it,"managerDecision":"pending","managerRevisedAmount":null}""" }
        val answers = reviewing + cannedMakeChangesRules + mapOf(
            "parseTimesheetEntries" to { _: JsonArray -> json("""{"priceWorkEntries":[],"expenseEntries":[${rows.joinToString(",")}]}""") },
            "timesheetEntryEffectiveAmount" to { a: JsonArray -> a[2] },
            "formatMoney" to { a: JsonArray -> JsonPrimitive("£" + a[0].jsonPrimitive.content) },
            "roundPennies" to { a: JsonArray -> JsonPrimitive(pennies.getValue(a[0].jsonPrimitive.content.toDouble())) },
        )
        val sheet = settled(pages("mia", Rules("mia", enforced = true), true, answers).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")).value
        assertEquals(pennies.values.toList(), sheet.expenses.map { it.editAmount })
    }

    /** An old copy of the lists may lack an id of the person's, or have their old pay. */
    @Test fun aReviewerWaitsForTheServersListsOfPeople() = runTest(UnconfinedTestDispatcher()) {
        for (list in listOf("users", "operatives", "organizations")) {
            val reads = Rules("mia", enforced = true).apply { fromPhone.value = setOf(list) }
            val mia = pages("mia", reads, true, reviewing)
            val held = samsReviewed(mia) { it.bookings.isNotEmpty() }
            assertEquals(list, listOf(false, false, false), listOf(held.bookingsLoaded, held.bookingsFromServer, held.bookingsFailed))
            reads.fromPhone.value = emptySet()
            assertTrue(list, samsReviewed(mia) { it.bookingsLoaded }.bookingsLoaded)
        }
    }

    /** The person's own signature freezes the same lines, so it waits for the same lists. */
    @Test fun thePersonsOwnSignatureWaitsForTheListsOfPeopleToo() = switchOffAndOn { on ->
        for (list in listOf("operatives", "organizations")) {
            assertEquals(list, SignOffer.Held(FAILED, failed = true), ownSheet(pages("sam", Rules("sam", on, refused = setOf(list)), on), "sam").value.signing!!.offer)
        }
        for (list in listOf("users", "operatives", "organizations")) {
            val reads = Rules("sam", on).apply { fromPhone.value = setOf(list) }
            val sam = pages("sam", reads, on)
            val held = sam.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").first { (it as? PayLoad.Ready)?.value?.labour != null } as PayLoad.Ready
            assertEquals(list, SignOffer.Held(LOADING, failed = false), held.value.signing!!.offer)
            reads.fromPhone.value = emptySet()
            assertTrue(list, ownSheet(sam, "sam").value.signing!!.offer is SignOffer.Open)
        }
    }

    /** What is signed off holds each job's number and name: a job list only this phone kept may be an old one. */
    @Test fun aReviewerWaitsForTheServersJobs() = runTest(UnconfinedTestDispatcher()) {
        val reads = Rules("mia", enforced = true)
        reads.fromPhone.value = setOf("projects")
        val mia = pages("mia", reads, true, reviewing)
        val held = samsReviewed(mia) { it.jobs.isNotEmpty() && it.bookings.isNotEmpty() }
        assertTrue("the kept copy has the jobs", held.jobs.map { it.text("id") }.containsAll(listOf("job-sam", "job-sam-row")))
        assertFalse(held.bookingsLoaded)
        reads.fromPhone.value = emptySet()
        assertTrue(samsReviewed(mia) { it.bookingsLoaded }.bookingsLoaded)
        // Nor does a list whose read failed: the sheet would go to the office without job numbers and names.
        for (list in listOf("projects", "smallWorks")) {
            reads.failing.value = setOf(list)
            val settled = onceRead(pages("mia", reads, true, reviewing).pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13")).value.manager!!.request.inputs
            assertEquals(list, listOf(true, true, false), listOf(settled.bookings.isNotEmpty(), settled.jobs.isNotEmpty(), settled.bookingsLoaded))
        }
    }

    /** No answer about what the person may read is no answer about their bookings: never a guess either way. */
    @Test fun withoutAPlanThePagesSayTheRulesCouldNotBeLoaded() = runTest(UnconfinedTestDispatcher()) {
        val none = rules - "bookingQueryPlan"
        val sam = pages("sam", Rules("sam", true), true, none)
        assertEquals(PayLoad.RulesUnavailable, sam.pay.sheet("timesheet_sam_1", "sam", "2026-12-07", "2026-12-13").first { it !is PayLoad.Loading && (it as? PayLoad.Ready)?.value?.labour == null })
        val pia = pages("pia", Rules("pia", true), true, none)
        assertEquals(PayLoad.RulesUnavailable, pia.pay.overtimeLines("pia", FROM, TO).first { it !is PayLoad.Loading })
        assertEquals(PayLoad.RulesUnavailable, pia.work.page("pia", FROM, TO).first { it !is PayLoad.Loading })
        assertFalse("a page without bookings still opens", settled(pia.pay.claims("pia", "priceWork", FROM, TO)).offline)
    }

    /** The rules let an operative list only their own login's sheets: the older login's refused read hides nothing and marks nothing. */
    @Test fun myTimesheetsIsNotMarkedOfflineForAnOlderLogin() = switchOffAndOn { on ->
        val reads = Rules("sam", on)
        assertFalse(mine(pages("sam", reads, on)).offline)
        assertEquals("a manager's older sheets are still asked for", listOf("sam", "sam-old"), reads.askedFor("settings"))
        assertTrue("their own refused is said", mine(pages("sam", Rules("sam", on, refused = setOf("settings")), on)).offline)
    }

    /** Their list, once their own pay is known, and [ok]. */
    private suspend fun mine(p: Pages, ok: (MyTimesheets) -> Boolean = { true }): PayLoad.Ready<MyTimesheets> =
        settled(p.pay.myTimesheets.filter { it !is PayLoad.Ready || it.value.ownPay == null && ok(it.value) })

    /** [rules] with stored sheets to list, each the only version of its run. A sheet's `state` stands for its list bucket. */
    private val listed = rules + mapOf<String, (JsonArray) -> JsonElement>(
        "TIMESHEET_DOCUMENT_PREFIX" to { JsonPrimitive("timesheet_") },
        "timesheetDocumentId" to { a -> JsonPrimitive("timesheet_${a[0].jsonPrimitive.content}_${a[1].jsonPrimitive.content}") },
        "timesheetDocumentSubjectId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.removePrefix("timesheet_").substringBeforeLast('_')) },
        "timesheetVersionsForPeriod" to { a -> JsonArray(a[0].jsonArray.map { JsonArray(listOf(JsonObject(it.jsonObject + ("baseDocumentId" to it.jsonObject.getValue("documentId"))))) }) },
        "timesheetLatestVersion" to { a -> a[0].jsonArray.last() },
        "timesheetStoredStartDayKey" to { JsonPrimitive("") },
        "resolveTimesheetPeriod" to { a -> a[0].jsonObject.let { o -> obj("startDayKey" to o.getValue("storedStartDayKey"), "endDayKey" to (o["storedEndDayKey"]?.takeIf { it != JsonNull } ?: o.getValue("storedStartDayKey"))) } },
        // As the packed rule: the newest first, and of one pay run the one under the login they have now, else the last one read; an
        // `empty` one gives way to a signed one.
        "ownTimesheetPerPeriod" to { a ->
            listedFrom = a[0].jsonArray.map { it.jsonObject }
            val sorted = listedFrom.sortedWith(compareByDescending<JsonObject> { it.getValue("weekStart").jsonPrimitive.long }.thenBy { it.text("userId").equals(a[1].jsonPrimitive.content, ignoreCase = true) })
            val kept = LinkedHashMap<Any, JsonObject>()
            for (row in sorted) {
                val run = row.text("startDayKey") to row.text("endDayKey")
                val signed = kept[run]?.getValue("sheet")?.jsonObject?.get("state")?.let { it != JsonPrimitive("unsigned") } == true
                if (!signed || "empty" !in row.getValue("sheet").jsonObject) kept[run] = row
            }
            JsonArray(kept.values.toList())
        },
        "timesheetIsEmpty" to { a -> JsonPrimitive("empty" in a[0].jsonObject) },
        "timesheetSheetHasActivity" to { a -> JsonPrimitive(a[0].jsonObject["state"] != JsonPrimitive("unsigned")) },
        // As the packed rule for rows without a last day: the first day must be the same, and one with something on it goes first.
        "pickTimesheetRowForPeriod" to { a ->
            val rows = a[0].jsonArray.map { it.jsonObject }
            assertTrue("known by the first day alone", rows.all { it["endDayKey"] == JsonNull })
            val sameDay = rows.indices.filter { rows[it]["startDayKey"] == a[1].jsonObject["startDayKey"] }
            JsonPrimitive(sameDay.firstOrNull { rows[it]["hasActivity"] == JsonPrimitive(true) } ?: sameDay.firstOrNull() ?: -1)
        },
        "documentInstantMs" to { a -> (a[0] as? JsonObject)?.let { JsonPrimitive(it.getValue("seconds").jsonPrimitive.long * 1000) } ?: JsonNull },
        "organizationDayStartMs" to { a -> JsonPrimitive(dayStart(a[0].jsonPrimitive.content)) },
        "parseTimesheetStatusFields" to { a -> a[0] },
        // As the packed rule: a booking change moves a signed sheet to whoever signs next, never an exported one.
        "timesheetListBucket" to { a ->
            val state = a[0].jsonObject["state"] ?: JsonPrimitive("unsigned")
            when (a.getOrNull(2)?.jsonObject?.get("waitingFor")?.takeIf { state != JsonPrimitive("exported") }) {
                JsonPrimitive("person") -> JsonPrimitive("unsigned")
                JsonPrimitive("lineManager") -> JsonPrimitive("awaiting")
                else -> state
            }
        },
        // The last six pay runs, whose bookings are checked for changes, start on 23 November.
        "TIMESHEET_CHANGE_SCAN_RUNS" to { JsonPrimitive(6) },
        "selectableTimesheetPaymentRunPeriods" to { a ->
            val stored = a[0].jsonObject.getValue("observedPeriods").jsonArray
            if (stored.isEmpty()) runs("2026-12-07" to "2026-12-13", "2026-11-23" to "2026-11-29")(empty) else stored
        },
        "parsePayrunSnapshotSheet" to { a -> obj("documentId" to a[0], "userId" to (a[1].jsonObject["userId"] ?: JsonNull)) },
        // A sheet's `moved` stands for what its bookings did since, `late` for its late extras: those are on the sheet itself.
        "payrunSnapshotBookingChanges" to { a ->
            changesAskedWith += a[0].jsonObject
            val from = (a[0].jsonObject["bookingsLoadedFrom"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
            obj(
                "sheets" to JsonArray(a[0].jsonObject.getValue("sheets").jsonArray.map { row ->
                    val data = row.jsonObject.getValue("sheet").jsonObject
                    val change = data["late"] ?: data["moved"]?.takeIf { from != null && from <= data.text("weekStartKey")!! }
                    JsonObject(row.jsonObject - "sheet" + listOfNotNull(change?.let { "bookingsChange" to it }))
                }),
                "unreadPersonIds" to empty, "unread" to empty,
            )
        },
        // What one sheet's change says of itself, for the landing's button.
        "timesheetLoadedSheet" to { a -> a[0] },
        "signedTimesheetChangeForPeriod" to { a -> changeSaidOf += a[0].jsonObject; a[0].jsonObject.getValue("sheet").jsonObject.let { it["late"] ?: it["moved"] } ?: JsonNull },
        "signedTimesheetActions" to { a ->
            val person = a[0].jsonObject["waitingFor"] == JsonPrimitive("person")
            json("""{"personMaySignAgain":$person,"lineManagerMayCounterSign":${!person},"mayExport":false,"mayGenerateInvoice":false,"rebuildSnapshot":true}""")
        },
        "timesheetRevisionDue" to { a ->
            val latest = a[0].jsonObject.getValue("chain").jsonArray.last().jsonObject.getValue("data").jsonObject
            obj("due" to JsonPrimitive(latest["state"] == JsonPrimitive("exported") && a[0].jsonObject.getValue("change").jsonObject["exported"] == JsonPrimitive(true)))
        },
    ) + listOf("SIGNED_TIMESHEET_CHANGED_STATUS", "SIGNED_TIMESHEET_CHANGED_LABEL", "SIGNED_TIMESHEET_CHANGED_MESSAGE", "TIMESHEET_REVISION_DUE_STATUS", "TIMESHEET_REVISION_DUE_NOTICE_TITLE", "TIMESHEET_REVISION_DUE_MESSAGE")
        .associateWith { name -> { _: JsonArray -> JsonPrimitive(name) } }
    private val changesAskedWith = mutableListOf<JsonObject>()

    /** The sheets `ownTimesheetPerPeriod` was last given. */
    private var listedFrom = emptyList<JsonObject>()
    private fun dayStart(day: String) = Instant.parse("${day}T00:00:00Z").toEpochMilli()
    private val changeSaidOf = mutableListOf<JsonObject>()
    private fun sheet(person: String, start: String, end: String, state: String = "unsigned", more: String = """"note":"" """) =
        StoredDocument("timesheet_${person}_$start", json("""{"userId":"$person","weekStartKey":"$start","weekEndKey":"$end","state":"$state",$more}"""))

    /** With `privatePay` on: everyone's pay profile, filed under their users id. */
    private val privatePayRules = mapOf<String, (JsonArray) -> JsonElement>(
        "payProfileReadPlan" to { json("""{"kind":"all"}""") },
        "PAY_PROFILES_COLLECTION" to { JsonPrimitive("payProfiles") },
        "parsePayProfileDocument" to { a -> obj("subjectId" to a[0], "fields" to a[1]) },
        "personPayProfileIds" to { a -> list(listOf(a[0].id())) },
        "personPayProfile" to { a -> a[1].jsonArray.firstOrNull { it.jsonObject["subjectId"] == a[0].jsonObject["id"] } ?: JsonNull },
        "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + ((a[1] as? JsonObject)?.getValue("fields")?.jsonObject ?: JsonObject(emptyMap()))) },
    )
    private fun runs(vararg runs: Pair<String, String>): (JsonArray) -> JsonElement =
        { JsonArray(runs.map { (start, end) -> obj("startDayKey" to JsonPrimitive(start), "endDayKey" to JsonPrimitive(end)) }) }
    private fun SheetRow.line() = "$startDayKey–$endDayKey $documentId $bucket"

    /** [reads], and how often the company's [collection] (its sheets, unless said) was asked for. */
    private class CountsReads(private val reads: PlannedListener, private val collection: String = "settings") : PlannedListener by reads {
        var count = 0

        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            if (queries.any { it.collection == collection }) count++
            return reads.listen(organizationId, queries, dateFromMs)
        }

        override fun listenDocument(path: String): Flow<PlannedRows> {
            if ("/$collection/" in path) count++
            return reads.listenDocument(path)
        }
    }

    /**
     * iOS `MyTimesheetsHubView.loadPastWeeks`: every run the rulebook gives but the one now, newest first, opened yet or
     * not; one waiting for the manager is in both parts. A run that starts on a stored sheet's first day opens that sheet.
     * Fails without the fix: only stored sheets were listed.
     */
    @Test fun aPayRunNobodyOpenedIsListedAndOpensAsTheirOwnSheet() = switchOffAndOn { on ->
        var asked: JsonObject? = null
        val sheets = listOf(sheet("sam", "2026-11-23", "2026-11-29", "awaiting"), sheet("sam", "2026-12-07", "2026-12-13"))
        val given = runs("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06", "2026-11-23" to "2026-12-07", "2026-11-23" to "2026-11-29", "2026-11-16" to "2026-11-22")
        val answers = listed + mapOf<String, (JsonArray) -> JsonElement>(
            "selectableTimesheetPaymentRunPeriods" to { a -> asked = a[0].jsonObject; given(a) },
            "timesheetDaysForPerson" to { a -> JsonArray(listOf("startDayKey", "endDayKey").map { a[1].jsonObject.getValue(it) }) },
            "timesheetEntryStartDayKey" to { a -> a[0].jsonObject.getValue("dayKeys").jsonArray.last() },
        )
        val reads = CountsReads(Rules("sam", on, data = stored + ("settings" to sheets)))
        val sam = pages("sam", reads, on, answers)
        val mine = mine(sam).value
        assertEquals("timesheet_sam_2026-12-07", mine.currentDocumentId)
        assertEquals(listOf("2026-11-23–2026-11-29 timesheet_sam_2026-11-23 awaiting"), mine.pending.map { it.line() })
        assertEquals(
            listOf(
                "2026-11-30–2026-12-06 timesheet_sam_2026-11-30 unsigned",
                "2026-11-23–2026-12-07 timesheet_sam_2026-11-23 awaiting",
                "2026-11-23–2026-11-29 timesheet_sam_2026-11-23 awaiting",
                "2026-11-16–2026-11-22 timesheet_sam_2026-11-16 unsigned",
            ),
            mine.past.map { it.line() },
        )
        assertEquals("one read for each of their two logins, none for a run", 2, reads.count)
        assertEquals("the days of the stored sheets", 2, asked!!.getValue("observedPeriods").jsonArray.size)
        assertEquals("the organisation's today, not the phone's", JsonPrimitive("2026-12-08"), asked!!["referenceDayKey"])

        val untouched = mine.past.first()
        val opened = sam.pay.sheet(untouched.documentId, untouched.personId, untouched.startDayKey, untouched.endDayKey)
            .first { (it as? PayLoad.Ready)?.value?.labour is SheetLabour.Ready }.let { (it as PayLoad.Ready).value }
        assertEquals(listOf("2026-11-30", "2026-12-06", false), listOf(opened.startDayKey, opened.endDayKey, opened.operativeSigned))
        assertEquals("extras go on that run's sheet", untouched.documentId, opened.ownEntries?.request?.documentId)
        assertEquals("on a day of it, not today (1.201.0)", "2026-12-06", opened.ownEntries?.form?.startDay)
    }

    /**
     * RULEBOOK §4.5 (1.201.0, 1.204.0): after the payment run setting changed, a stored sheet keeps its days, so the organisation's run
     * may not be this person's. The stored run is listed and the card is the listed run that holds today. Fails without the fix:
     * the card was the organisation's run, some of whose days stood on the stored sheet under it once more.
     */
    @Test fun theCardIsTheListedRunOfTodayWhenAStoredSheetTookTheFirstDayOfThisRun() = switchOffAndOn { on ->
        val now = mapOf<String, (JsonArray) -> JsonElement>(
            "activePaymentRunSummary" to { json("""{"start":"2026-12-01","end":"2026-12-15","label":"1 – 15 Dec"}""") },
            "paymentRunHoldingDay" to { json("""{"startDayKey":"2026-12-01","endDayKey":"2026-12-15"}""") },
        )
        val periodText = "paymentRunPeriodText" to { a: JsonArray -> JsonPrimitive(a.joinToString(" to ") { it.jsonPrimitive.content }) }
        fun sam(sheets: List<StoredDocument>, vararg given: Pair<String, String>, rules: Map<String, (JsonArray) -> JsonElement> = emptyMap()) =
            pages("sam", Rules("sam", on, data = stored + ("settings" to sheets)), on, listed + now + periodText + ("selectableTimesheetPaymentRunPeriods" to runs(*given)) + rules)
        // The days the stored sheet does not hold are a run of their own, which nobody opened yet.
        val rest = mine(sam(listOf(sheet("sam", "2026-12-01", "2026-12-05", "awaiting")), "2026-12-06" to "2026-12-15", "2026-12-01" to "2026-12-05", "2026-11-16" to "2026-11-30")).value
        assertEquals(PayRun("2026-12-06", "2026-12-15", "2026-12-06 to 2026-12-15"), rest.run)
        assertEquals("timesheet_sam_2026-12-06", rest.currentDocumentId)
        assertNull("nothing is stored for it", rest.current)
        assertFalse(rest.noneThisRun)
        assertEquals(listOf("2026-12-01–2026-12-05 timesheet_sam_2026-12-01 awaiting"), rest.pending.map { it.line() })
        assertEquals("nothing twice", listOf("2026-12-01–2026-12-05 timesheet_sam_2026-12-01 awaiting", "2026-11-16–2026-11-30 timesheet_sam_2026-11-16 unsigned"), rest.past.map { it.line() })
        // The stored one holds today itself.
        val longer = mine(sam(listOf(sheet("sam", "2026-12-01", "2026-12-31")), "2026-12-01" to "2026-12-31", "2026-11-16" to "2026-11-30")).value
        assertEquals(listOf("2026-12-01", "2026-12-31", "timesheet_sam_2026-12-01"), listOf(longer.run.startDayKey, longer.run.endDayKey, longer.currentDocumentId))
        assertEquals("2026-12-01–2026-12-31 timesheet_sam_2026-12-01 unsigned", longer.current?.line())
        assertEquals(listOf("2026-11-16–2026-11-30 timesheet_sam_2026-11-16 unsigned"), longer.past.map { it.line() })
        // None of the stored sheets begins on the organisation's first day (1.204.0): a week that ends inside its run is enough.
        val week = mine(sam(listOf(sheet("sam", "2026-11-30", "2026-12-06", "awaiting")), "2026-12-07" to "2026-12-15", "2026-11-30" to "2026-12-06", "2026-11-16" to "2026-11-29")).value
        assertEquals(listOf("2026-12-07", "2026-12-15", "timesheet_sam_2026-12-07"), listOf(week.run.startDayKey, week.run.endDayKey, week.currentDocumentId))
        assertEquals(listOf("2026-11-30–2026-12-06 timesheet_sam_2026-11-30 awaiting", "2026-11-16–2026-11-29 timesheet_sam_2026-11-16 unsigned"), week.past.map { it.line() })
        // A run nobody can show them (PAYE on all of it) is no card: the organisation's own stays.
        val paye = "showsMyTimesheets" to { a: JsonArray -> JsonPrimitive(a[1].jsonObject.text("startDayKey") != "2026-12-06") }
        val hidden = mine(sam(listOf(sheet("sam", "2026-12-01", "2026-12-05")), "2026-12-06" to "2026-12-15", "2026-12-01" to "2026-12-05", rules = mapOf(paye))).value
        assertEquals("1 – 15 Dec", hidden.run.label)
        // The present run is listed: as before.
        val listedNow = mine(sam(emptyList(), "2026-12-01" to "2026-12-15", "2026-11-16" to "2026-11-30")).value
        assertEquals(listOf("1 – 15 Dec", "timesheet_sam_2026-12-01"), listOf(listedNow.run.label, listedNow.currentDocumentId))
    }

    /**
     * RULEBOOK §4.5 (1.204.0): the run now begins on the first day no ended run holds, which the summary of the setting does not know. It
     * is named in the summary's words where the two are one run, else by `paymentRunLabel`, with the pay day where both end
     * together. Fails without the fix: the card was the whole half month, whose first days are on a week that was sent.
     */
    @Test fun theRunNowBeginsWhereTheLastOneEnded() = switchOffAndOn { on ->
        suspend fun run(start: String, end: String): PayRun {
            val answers = listed + mapOf<String, (JsonArray) -> JsonElement>(
                "activePaymentRunSummary" to { json("""{"start":"2026-12-01","end":"2026-12-15","payDate":"2026-12-18","label":"1 – 15 Dec (Pay 18 Dec)"}""") },
                "paymentRunHoldingDay" to { a ->
                    assertEquals("today's, for the organisation", listOf(JsonPrimitive("2026-12-08"), empty), listOf(a[0].jsonObject["dayKey"], a[0].jsonObject["storedRuns"]))
                    json("""{"startDayKey":"$start","endDayKey":"$end"}""")
                },
                "paymentRunLabel" to { a -> JsonPrimitive("${a[0].jsonObject.text("startDayKey")} ${a[0].jsonObject.text("endDayKey")} ${(a.getOrNull(1) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content ?: "-"}") },
                "selectableTimesheetPaymentRunPeriods" to runs(start to end),
            )
            return mine(pages("sam", Rules("sam", on, data = stored), on, answers)).value.run
        }
        assertEquals(PayRun("2026-12-07", "2026-12-15", "2026-12-07 2026-12-15 2026-12-18"), run("2026-12-07", "2026-12-15"))
        assertEquals("its pay day is not the setting's", PayRun("2026-12-07", "2026-12-08", "2026-12-07 2026-12-08 -"), run("2026-12-07", "2026-12-08"))
        assertEquals("1 – 15 Dec (Pay 18 Dec)", run("2026-12-01", "2026-12-15").label)
    }

    /**
     * RULEBOOK §4.5 (1.204.0; web `currentUnsure`): once the payment runs were changed, only the stored sheets say which run is theirs. While
     * those are not read the card names none, and the page that exports it says nothing about it. Never changed: the setting says it.
     */
    @Test fun whichRunIsTheirsIsNotSaidWhileTheirSheetsAreNotRead() = switchOffAndOn { on ->
        val changed = "parseInvoicing" to { _: JsonArray -> json("""{"paymentRunHistory":[{"recordedAtDayKey":"2026-12-01"}]}""") }
        fun sam(refused: Set<String>, vararg more: Pair<String, (JsonArray) -> JsonElement>) = pages("sam", Rules("sam", on, refused = refused, data = stored), on, listed + mapOf(*more))
        val unread = mine(sam(setOf("settings"), changed))
        assertEquals(listOf(true, true), listOf(unread.unread != null, unread.value.runUnsure))
        assertEquals("never changed", false, mine(sam(setOf("settings"))).value.runUnsure)
        assertEquals("read", listOf(null, false), mine(sam(emptySet(), changed)).let { listOf(it.unread, it.value.runUnsure) })
    }

    /**
     * As above, with some of their sheets on this phone: they are listed, and the one that holds today may be missing. Fails
     * without the fix: any sheet at all counted as every sheet read, so the run was named and opened, and its days signed twice.
     * Never longer than the iPhone waits (`longestWaitForSheets`): nobody without a signal is kept from their timesheet.
     */
    @Test fun whichRunIsTheirsIsNotSaidFromTheSheetsThisPhoneKeeps() = switchOffAndOn { on ->
        val changed = listed + ("parseInvoicing" to { _: JsonArray -> json("""{"paymentRunHistory":[{"recordedAtDayKey":"2026-12-01"}]}""") })
        val kept = stored + ("settings" to listOf(sheet("sam", "2026-11-23", "2026-11-29", "exported")))
        fun card(load: PayLoad<MyTimesheets>?) = (load as PayLoad.Ready).let { listOf(it.unread, it.value.runUnsure, it.value.past.isNotEmpty()) }
        val open = mutableListOf<Job>()
        fun shown(pages: Pages): () -> PayLoad<MyTimesheets>? {
            var last: PayLoad<MyTimesheets>? = null
            open += backgroundScope.launch { pages.pay.myTimesheets.collect { last = it } }
            return { last }
        }
        val reads = Rules("sam", on, data = kept).apply { fromPhone.value = setOf("settings") }
        val page = shown(pages("sam", reads, on, changed))
        val never = shown(pages("sam", reads, on, listed))
        val refused = pages("sam", Rules("sam", on, data = kept).apply { failing.value = setOf("settings") }, on, changed)
        val failed = shown(refused)
        advanceTimeBy(9_000)
        assertEquals("no answer yet", listOf(null, true, true), card(page()))
        assertEquals("never changed", listOf(null, false, true), card(never()))
        assertEquals("not read", listOf(null, true, true), card(failed()))
        reads.fromPhone.value = emptySet()
        runCurrent()
        assertEquals("the server's", listOf(null, false, true), card(page()))
        // Read again, as when the list of people changes: what the server gave is on this phone.
        reads.fromPhone.value = setOf("settings")
        reads.people.value = reads.people.value.toList() + StoredDocument("new", json("""{"email":"new@example.test"}"""))
        runCurrent()
        assertEquals("read again", listOf(null, false, true), card(page()))
        advanceTimeBy(2_000)
        assertEquals("ten seconds without an answer", listOf(null, false, true), card(failed()))
        // A minute on an open timesheet: the list is not read meanwhile, and nobody waits again on the way back.
        open.forEach { it.cancel() }
        advanceTimeBy(60_000)
        val back = shown(refused)
        advanceTimeBy(1_000)
        assertEquals("back from a timesheet", listOf(null, false, true), card(back()))
    }

    /**
     * iOS fault 83 (`TimesheetSheetTarget`): a sheet an older build filed under another id is found by its first day, also from a
     * run that ends on another day: a past one and the one now. Fails without the fix: both opened empty, and signing there made
     * a second sheet.
     */
    @Test fun aSheetFiledUnderAnOlderIdOpensFromEveryRunThatStartsOnItsFirstDay() = switchOffAndOn { on ->
        fun older(id: String, start: String, end: String, state: String) = StoredDocument(id, sheet("sam", start, end, state).data)
        val sheets = listOf(
            older("timesheet_sam_older-blank", "2026-11-23", "2026-11-28", "unsigned"), older("timesheet_sam_1", "2026-11-23", "2026-11-29", "exported"),
            older("timesheet_sam_2", "2026-12-07", "2026-12-12", "awaiting"),
            // Another login's is not theirs to be found by the day alone.
            sheet("sam-old", "2026-11-16", "2026-11-21", "exported"),
        )
        val answers = listed + ("selectableTimesheetPaymentRunPeriods" to runs("2026-12-07" to "2026-12-13", "2026-11-23" to "2026-12-06", "2026-11-16" to "2026-11-22"))
        fun sam(rules: Map<String, (JsonArray) -> JsonElement> = answers) = pages("sam", Rules("sam", on, data = stored + ("settings" to sheets)), on, rules)
        val mine = mine(sam()).value
        assertEquals("the card", "timesheet_sam_2", mine.currentDocumentId)
        assertEquals("2026-12-07–2026-12-12 timesheet_sam_2 awaiting", mine.current?.line())
        assertEquals("the filled in one", "2026-11-23–2026-12-06 timesheet_sam_1 exported", mine.past.single { it.endDayKey == "2026-12-06" }.line())
        assertEquals("2026-11-16–2026-11-22 timesheet_sam_2026-11-16 unsigned", mine.past.single { it.endDayKey == "2026-11-22" }.line())
        for (missing in listOf("pickTimesheetRowForPeriod", "timesheetSheetHasActivity"))
            assertEquals(missing, PayLoad.RulesUnavailable, sam(answers - missing).pay.myTimesheets.first { it == PayLoad.RulesUnavailable || (it as? PayLoad.Ready)?.value?.ownPay == null && it is PayLoad.Ready })
    }

    /**
     * Two sheets of one's own for one pay run, which the empty second one left behind: today's id opens, else the one with something on
     * it, from the card, from Pending and from a past run, whichever was read last (iOS `loadTimesheetVersionChain`). Fails without
     * the fix: the last one read opened, a blank one too, and was signed.
     */
    @Test fun ofTwoOfTheirOwnSheetsForOnePayRunTodaysIdOpensElseTheFilledInOne() = switchOffAndOn { on ->
        fun older(id: String, start: String, end: String, state: String) = StoredDocument(id, sheet("sam", start, end, state).data)
        val sheets = listOf(
            older("timesheet_sam_blank", "2026-12-07", "2026-12-13", "unsigned"), older("timesheet_sam_1", "2026-12-07", "2026-12-13", "awaiting"),
            older("timesheet_sam_2", "2026-11-30", "2026-12-06", "awaiting"), sheet("sam", "2026-11-30", "2026-12-06", "awaiting"),
        )
        for (order in listOf(sheets, sheets.reversed())) {
            val mine = mine(pages("sam", Rules("sam", on, data = stored + ("settings" to order)), on, listed)).value
            assertEquals("the card", "timesheet_sam_1", mine.currentDocumentId)
            assertEquals("a past run", listOf("timesheet_sam_2026-11-30"), mine.past.filter { it.startDayKey == "2026-11-30" }.map { it.documentId })
            // The rulebook says which of two is listed, and so whether this pay run waits for somebody (#819).
            assertEquals("Pending", listOf("timesheet_sam_2026-11-30"), mine.pending.map { it.documentId } - "timesheet_sam_1")
        }
        // The blank one ends on this pay run's last day, the filled in one a day earlier.
        val shorter = listOf(older("timesheet_sam_1", "2026-12-07", "2026-12-12", "awaiting"), sheets[0])
        assertEquals("timesheet_sam_1", mine(pages("sam", Rules("sam", on, data = stored + ("settings" to shorter)), on, listed)).value.currentDocumentId)
    }

    /**
     * A pay run whose only sheet is under an older login keeps that one, though a sheet of the login they have now starts on the same
     * day and ends on another (iOS `aliasSheetIds`, by the run's first and last day). Fails when the first day alone decides: the
     * older login's could not be reached.
     */
    @Test fun anOlderLoginsSheetStillOpensBesideTheirOwnOfALongerRun() = runTest(UnconfinedTestDispatcher()) {
        val sheets = listOf(
            sheet("mia-old", "2026-12-07", "2026-12-13", "awaiting"), sheet("mia", "2026-12-07", "2026-12-20", "exported"),
            sheet("mia-old", "2026-11-23", "2026-11-29", "exported"), sheet("mia", "2026-11-23", "2026-12-06", "awaiting"),
        )
        for (order in listOf(sheets, sheets.reversed())) {
            val mine = mine(pages("mia", Rules("mia", true, data = stored + ("settings" to order)), true, listed, level = "manager")).value
            assertEquals("the card", sheets[0].id, mine.currentDocumentId)
            assertEquals(sheets[2].id, mine.past.single { it.endDayKey == "2026-11-29" }.documentId)
            assertEquals(sheets[3].id, mine.past.single { it.endDayKey == "2026-12-06" }.documentId)
        }
    }

    /** For a notice: what is filed under any id of theirs (1.201.0); refused is none; a read that failed, or a phone with nothing, is not known. */
    @Test fun theSheetsFiledUnderAnyOfTheirIdsAreReadForANotice() = runTest(UnconfinedTestDispatcher()) {
        val sheets = listOf(sheet("sam", "2026-11-23", "2026-11-29"), sheet("sam-old", "2026-11-16", "2026-11-22"))
        val data = stored + ("settings" to sheets)
        var whole = false
        suspend fun ids(reads: PlannedListener) = pages("mia", reads, true, listed, level = "manager").pay.sheetsFiledUnder("sam")?.let { filed -> whole = filed.whole; filed.sheets.map { it.documentId } }
        assertEquals("their earlier login's too", sheets.map { it.id }.toSet(), ids(Rules("mia", true, data = data))?.toSet())
        assertTrue("the server gave them all", whole)
        fun answering(rows: PlannedRows) = object : PlannedListener by Rules("mia", true, data = data) {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
                if ((queries.firstOrNull() as? PlannedQuery.Where)?.let { it.collection == "settings" && it.values == listOf("sam") } != true) Rules("mia", true, data = data).listen(organizationId, queries, dateFromMs)
                else { asked += queries.map { it as PlannedQuery.Where }; flow { emit(rows); kotlinx.coroutines.awaitCancellation() } }
        }
        assertEquals("refused", emptyList<String>(), ids(answering(PlannedRows(emptyList(), fromCache = false, failedSources = 0, skipped = listOf("sam")))))
        assertEquals("every id they go by, one read each", listOf(listOf("sam"), listOf("sam-old")), asked.map { it.values })
        assertTrue("a refusal is asked to be none", asked.all { it.skipRefused })
        assertNull("failed", ids(answering(PlannedRows(listOf(sheets[0]), fromCache = true, failedSources = 1))))
        assertNull("nothing on the phone", ids(answering(PlannedRows(emptyList(), fromCache = true, failedSources = 0))))
        assertEquals("the phone's own copy, once the server did not answer", listOf(sheets[0].id), ids(answering(PlannedRows(listOf(sheets[0]), fromCache = true, failedSources = 0))))
        assertFalse("which may miss one", whole)
    }
    private val asked = mutableListOf<PlannedQuery.Where>()

    /** Never a list with the runs left out, and never the phone's guess of them. */
    @Test fun withoutTheRulebooksPayRunsTheListSaysTheRulesCouldNotBeLoaded() = runTest(UnconfinedTestDispatcher()) {
        for (missing in listOf("selectableTimesheetPaymentRunPeriods", "showsMyTimesheets")) {
            val sam = pages("sam", Rules("sam", true), true, listed + ("selectableTimesheetPaymentRunPeriods" to runs("2026-11-30" to "2026-12-06")) - missing)
            assertEquals(missing, PayLoad.RulesUnavailable, sam.pay.myTimesheets.first { it == PayLoad.RulesUnavailable || (it as? PayLoad.Ready)?.value?.ownPay == null && it is PayLoad.Ready })
        }
    }

    /**
     * RULEBOOK §8 (1.11.0): a person sees My Timesheets for a run only when they were self-employed on a day of it. Sam was
     * PAYE until 2 December, with the pay type on the users row or, once private pay is on, on the pay profile: the runs
     * before that have no timesheet, the run of the change has one, and a sheet stored before it stays. Fails without the
     * fix: every run was listed.
     */
    @Test fun aRunThePersonWasPayeThroughoutIsNotListed() = switchOffAndOn { privatePay ->
        val answers = listed + privatePayRules + mapOf<String, (JsonArray) -> JsonElement>(
            "selectableTimesheetPaymentRunPeriods" to runs("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06", "2026-11-23" to "2026-11-29", "2026-11-16" to "2026-11-22"),
            "showsMyTimesheets" to { a -> JsonPrimitive(a[0].jsonObject.text("since")!! <= a[1].jsonObject.text("endDayKey")!!) },
        )
        val since = json("""{"since":"2026-12-02"}""")
        val data = stored + mapOf("settings" to listOf(sheet("sam", "2026-11-16", "2026-11-22")), "payProfiles" to listOf(StoredDocument("sam", since)))
        val sam = pages("sam", Rules("sam", true, data = data), true, answers, privatePay = privatePay, person = if (privatePay) json("{}") else since)
        assertEquals(listOf("2026-11-30–2026-12-06 timesheet_sam_2026-11-30 unsigned", "2026-11-16–2026-11-22 timesheet_sam_2026-11-16 unsigned"), mine(sam).value.past.map { it.line() })
    }

    /** iOS `ownPayReady`: which runs were theirs to sign is never decided from pay nobody has read; the page says so instead. */
    @Test fun theListWaitsForThePersonsOwnPay() = runTest(UnconfinedTestDispatcher()) {
        val data = stored + ("settings" to listOf(sheet("sam", "2026-11-23", "2026-11-29", "awaiting")))
        fun shown(refused: Set<String> = emptySet(), unanswered: Set<String> = emptySet()) =
            pages("sam", Rules("sam", true, refused, unanswered, data), true, listed + privatePayRules, privatePay = true).pay.myTimesheets
        val waits = settled(shown(unanswered = setOf("payProfiles"))).value
        assertEquals(OwnPayWait(failed = false, "Loading pay details…"), waits.ownPay)
        val failed = shown(refused = setOf("payProfiles")).first { (it as? PayLoad.Ready)?.value?.ownPay?.failed == true } as PayLoad.Ready
        assertEquals(listOf(0, 0), failed.value.let { listOf(it.pending.size, it.past.size) })
    }

    /**
     * iOS `pendingWeeks`, `pastSubtitle` and the yellow triangle (known issue #837). A signed sheet whose bookings moved
     * waits for the person, in the rulebook's words, and an exported one has an update to sign; late extras go back to the
     * line manager, a run before the last six too. Fails without the fix: each row kept its stored state.
     */
    @Test fun aSheetWhoseBookingsChangedSaysSoAndIsPending() = switchOffAndOn { on ->
        val person = """"moved":{"reopened":true,"changed":true,"waitingFor":"person"}"""
        val exported = """"moved":{"reopened":false,"changed":true,"exported":true,"waitingFor":null}"""
        val late = """"late":{"reopened":true,"changed":true,"waitingFor":"lineManager"}"""
        val sheets = listOf(
            sheet("sam", "2026-12-07", "2026-12-13", "awaiting", person), sheet("sam", "2026-11-30", "2026-12-06", "signed", person),
            sheet("sam", "2026-11-23", "2026-11-29", "exported", exported), sheet("sam", "2026-11-16", "2026-11-22", "signed", late),
            sheet("sam", "2026-11-09", "2026-11-15", "signed", person), sheet("sam", "2026-11-02", "2026-11-08"),
        )
        fun MyTimesheets.words() = listOf(current, *past.toTypedArray()).map { row -> row!!.let { listOf(it.startDayKey, it.bucket, it.change?.status) } }
        val asStored = listOf(
            listOf("2026-12-07", "awaiting", null), listOf("2026-11-30", "signed", null), listOf("2026-11-23", "exported", null),
            // Late extras are on the sheet, so they need no bookings (iOS `listChangeWithoutBookings`).
            listOf("2026-11-16", "awaiting", null), listOf("2026-11-09", "signed", null), listOf("2026-11-02", "unsigned", null),
        )

        changesAskedWith.clear()
        val reads = Rules("sam", on, data = stored + ("settings" to sheets)).apply { fromPhone.value = setOf("bookings") }
        val sam = pages("sam", reads, on, listed)
        val first = mine(sam)
        assertEquals("the rows show while the bookings are still to come", asStored, first.value.words())
        assertFalse(first.offline)
        assertEquals("no bookings are said to be loaded", setOf<JsonElement?>(JsonNull), changesAskedWith.map { it["bookingsLoadedFrom"] }.toSet())
        reads.fromPhone.value = emptySet()
        val mine = mine(sam) { it.current?.change != null }.value
        assertEquals(
            listOf(
                listOf("2026-12-07", "awaiting", "SIGNED_TIMESHEET_CHANGED_STATUS"), listOf("2026-11-30", "signed", "SIGNED_TIMESHEET_CHANGED_STATUS"),
                listOf("2026-11-23", "exported", "TIMESHEET_REVISION_DUE_STATUS"), asStored[3],
                // Before the last six pay runs nobody looks at the bookings: the same on every screen and both apps (RULEBOOK §8).
                asStored[4], asStored[5],
            ),
            mine.words(),
        )
        assertEquals(listOf("2026-12-07", "2026-11-30", "2026-11-23", "2026-11-16"), mine.pending.map { it.startDayKey })
        assertEquals(OwnSheetChange("TIMESHEET_REVISION_DUE_STATUS", "TIMESHEET_REVISION_DUE_NOTICE_TITLE", "TIMESHEET_REVISION_DUE_MESSAGE"), mine.past[1].change)
        assertEquals("SIGNED_TIMESHEET_CHANGED_LABEL" to "SIGNED_TIMESHEET_CHANGED_MESSAGE", mine.past[0].change?.let { it.label to it.message })
        val asked = changesAskedWith.last()
        assertEquals("every signed sheet in one question", 5, asked.getValue("sheets").jsonArray.size)
        assertEquals(JsonPrimitive("2026-11-23"), asked["bookingsLoadedFrom"])
        assertTrue(asked.getValue("bookings").jsonArray.map { it.id() }.contains("b-sam"))

        val refused = pages("sam", Rules("sam", on, refused = setOf("bookings"), data = stored + ("settings" to sheets)), on, listed).pay.myTimesheets
            .first { it is PayLoad.Ready && it.offline } as PayLoad.Ready
        assertEquals("bookings nobody could read change nothing", asStored, refused.value.words())
    }

    /** One read of the person's bookings for all the runs shown, and none when nobody signed a sheet of the last six runs. */
    @Test fun theBookingsAreReadOnceForAllTheSheets() = runTest(UnconfinedTestDispatcher()) {
        val runs = listOf("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06", "2026-11-23" to "2026-11-29")
        val moved = """"moved":{"reopened":true,"changed":true,"waitingFor":"person"}"""
        suspend fun reads(state: String, count: Int): Int {
            val reads = CountsReads(Rules("sam", true, data = stored + ("settings" to runs.take(count).map { (start, end) -> sheet("sam", start, end, state, moved) })), "bookings")
            mine(pages("sam", reads, true, listed)) { state == "unsigned" || it.current?.change != null }
            return reads.count
        }
        val one = reads("signed", 1)
        assertTrue("the bookings were read", one > 0)
        assertEquals("three sheets ask for no more than one does", one, reads("signed", 3))
        assertEquals(0, reads("unsigned", 3))
    }

    /** What the Timesheets landing asks besides; Mia's team has no sheet. */
    private val landingRules = mapOf<String, (JsonArray) -> JsonElement>(
        "canOpenUserTimesheets" to { a -> JsonPrimitive(a[0].jsonObject.getValue("viewer").id() == "mia") },
        "seesEveryUserTimesheet" to { JsonPrimitive(false) },
        "overtimeHubAccess" to { json("""{"showButton":false,"mine":false,"users":false}""") },
        "OVERTIME_HUB_LABEL" to { JsonPrimitive("Overtime") },
        "exportedTimesheetHistorySubjects" to { empty },
        "userTimesheetQueue" to { empty },
        "capitalizeTimesheetWeekday" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.replaceFirstChar(Char::uppercase)) },
    )

    /** The landing once My Timesheets is on it, and [ok]. */
    private suspend fun landing(p: Pages, ok: (TimesheetsLanding) -> Boolean = { true }): TimesheetsLanding =
        settled(p.pay.landing.filter { it !is PayLoad.Ready || it.value.showsMine && ok(it.value) }).value

    /**
     * iOS `ownSheetTriangleMessage` (parity A65): the landing's My Timesheets button says the change of the newest signed
     * sheet that has one, of the last six pay runs, from the list's own answer: opening the list reads nothing again. While
     * the bookings are still to come it says nothing. Fails without the fix: the button never said it.
     */
    @Test fun theLandingsButtonSaysTheNewestChange() = switchOffAndOn { on ->
        val again = """"moved":{"reopened":true,"changed":true,"waitingFor":"person"}"""
        val due = """"moved":{"reopened":false,"changed":true,"exported":true,"waitingFor":null}"""
        val old = """"late":{"reopened":true,"changed":true,"waitingFor":"person"}"""
        val sheets = listOf(sheet("sam", "2026-11-30", "2026-12-06", "exported", due), sheet("sam", "2026-11-23", "2026-11-29", "signed", again), sheet("sam", "2026-11-09", "2026-11-15", "signed", old))
        val rules = Rules("sam", on, data = stored + ("settings" to sheets)).apply { fromPhone.value = setOf("bookings") }
        val reads = CountsReads(rules, "bookings")
        val sam = pages("sam", reads, on, listed + landingRules)
        assertEquals("the bookings are still to come", listOf(null, null), listOf(landing(sam).mineChange, mine(sam).value.newestChange))
        rules.fromPhone.value = emptySet()
        assertEquals("TIMESHEET_REVISION_DUE_MESSAGE", landing(sam) { it.mineChange != null }.mineChange?.message)
        val read = reads.count
        assertEquals(3, mine(sam) { it.pending.size == 3 }.value.pending.size)
        assertEquals("the list is the same read", read, reads.count)

        val before = pages("sam", Rules("sam", on, data = stored + ("settings" to sheets.takeLast(1))), on, listed + landingRules)
        val older = mine(before) { it.pending.isNotEmpty() }.value
        assertEquals("the list says it of an older run, the button looks at the last six only", listOf("SIGNED_TIMESHEET_CHANGED_STATUS", null), listOf(older.pending.single().change?.status, older.newestChange))
        assertEquals("an exported sheet's words are the update's", emptyList<JsonObject>(), changeSaidOf)
    }

    /**
     * iOS `ownSheetTriangleMessage` (`reopened.message`): when only the pay changed, the landing says so; the list says the
     * bookings' sentence of every change, as the iPhone's. Fails without the fix: the landing said the bookings had changed.
     */
    @Test fun theLandingSaysThatOnlyThePayChanged() = switchOffAndOn { on ->
        fun pay(message: String) = """"moved":{"reopened":true,"changed":true,"waitingFor":"person","payChangeMarked":true,"message":$message}"""
        suspend fun said(message: String): List<String?> {
            val sheets = listOf(sheet("sam", "2026-11-30", "2026-12-06", "awaiting", pay(message)), sheet("sam", "2026-11-23", "2026-11-29", "signed", pay("null")))
            val sam = pages("sam", Rules("sam", on, data = stored + ("settings" to sheets)), on, listed + landingRules)
            val change = landing(sam) { it.mineChange != null }.mineChange
            return listOf(change?.label, change?.message) + mine(sam) { it.pending.size == 2 }.value.pending.map { it.change?.message }
        }
        changeSaidOf.clear()
        val list = List(2) { "SIGNED_TIMESHEET_CHANGED_MESSAGE" }
        assertEquals(listOf("SIGNED_TIMESHEET_CHANGED_LABEL", "Your pay changed.") + list, said("\"Your pay changed.\""))
        val asked = changeSaidOf.last()
        assertEquals("the newest sheet only, over its own pay run", setOf(json("""{"startDayKey":"2026-11-30","endDayKey":"2026-12-06"}""")), changeSaidOf.map { it["period"] }.toSet())
        assertEquals("a list compares no pay", listOf(JsonPrimitive(true), JsonPrimitive(false), JsonPrimitive(false)), listOf(asked["liveLoaded"], asked["payLoaded"], asked["selfSigned"]))
        assertEquals("sam" to listOf("b-sam", "b-sam-row"), asked.getValue("person").id() to asked.getValue("bookings").jsonArray.map { it.id() })
        assertEquals("a change without words of its own", listOf("SIGNED_TIMESHEET_CHANGED_LABEL", "SIGNED_TIMESHEET_CHANGED_MESSAGE") + list, said("null"))
    }

    /** A manager's landing holds the company's bookings already (iOS `BookingStore`): their own signed sheet is checked against those, from its first day. */
    @Test fun aManagersOwnSheetIsCheckedAgainstTheBookingsTheirPhoneHolds() = switchOffAndOn { on ->
        val again = """"moved":{"reopened":true,"changed":true,"waitingFor":"person"}"""
        val rules = Rules("mia", on, data = stored + ("settings" to listOf(sheet("mia", "2026-11-30", "2026-12-06", "signed", again))))
        val reads = CountsReads(rules, "bookings")
        val needed = mutableListOf<List<String>>()
        val mia = pages("mia", reads, on, listed + landingRules, level = "manager", needed = needed)
        assertEquals("SIGNED_TIMESHEET_CHANGED_MESSAGE" to true, landing(mia) { it.mineChange != null }.let { it.mineChange?.message to it.showsUsers })
        assertEquals("the whole collection, once, and nothing of her own", listOf("bookings all"), rules.asked.filter { it.startsWith("bookings ") })
        assertEquals(1, reads.count)
        assertEquals(listOf(listOf("2026-11-30")), needed)
        assertEquals("SIGNED_TIMESHEET_CHANGED_STATUS", mine(mia) { it.pending.isNotEmpty() }.value.pending.single().change?.status)
        assertEquals("the list is the same read", 1, reads.count)
    }

    /** [reads], where [slow] collections come from the server half a second after the phone's own empty copy. */
    private class SlowServer(private val reads: PlannedListener, private val slow: Set<String>) : PlannedListener by reads {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val rows = reads.listen(organizationId, queries, dateFromMs)
            return if (queries.none { it.collection in slow }) rows else flow { emit(PlannedRows(emptyList(), fromCache = true, failedSources = 0)); delay(500); emitAll(rows) }
        }
    }

    /**
     * Known issues #632 and #837: the people list changes while the list and the landing are open. They stand as they were
     * while everything is read again: never "Loading", the changed sheet stays under Pending and the button keeps its
     * triangle. Bookings that then fail, and no rulebook answer, are said, and nothing kept comes back over them. Fails
     * without the fix: the list said "Loading" and the row went back to "Signed off".
     */
    @Test fun whileTheListIsReadAgainItStandsAsItWas() = switchOffAndOn { on ->
        val sheets = listOf(sheet("sam", "2026-11-30", "2026-12-06", "signed", """"moved":{"reopened":true,"changed":true,"waitingFor":"person"}"""))
        val rules = Rules("sam", on, data = stored + ("settings" to sheets))
        val answers = (listed + landingRules).toMutableMap()
        val sam = pages("sam", SlowServer(rules, setOf("settings", "bookings")), on, answers)
        val lists = mutableListOf<PayLoad<MyTimesheets>>()
        val landings = mutableListOf<PayLoad<TimesheetsLanding>>()
        backgroundScope.launch { sam.pay.myTimesheets.collect { lists += it } }
        backgroundScope.launch { sam.pay.landing.collect { landings += it } }
        advanceTimeBy(60_000)
        fun changePeople(id: String) {
            lists.subList(0, lists.size - 1).clear()
            landings.subList(0, landings.size - 1).clear()
            rules.people.value += StoredDocument(id, json("""{"email":"$id@example.test","employmentType":"paye","formerUserIds":[]}"""))
            advanceTimeBy(60_000)
        }
        fun PayLoad<MyTimesheets>.pending() = (this as? PayLoad.Ready)?.value?.pending?.map { it.change?.status }

        val asked = changesAskedWith.size
        changePeople("ann")
        assertTrue("it was read again", changesAskedWith.size > asked)
        assertEquals(setOf(listOf("SIGNED_TIMESHEET_CHANGED_STATUS")), lists.map { it.pending() }.toSet())
        assertEquals(setOf("SIGNED_TIMESHEET_CHANGED_STATUS"), landings.map { (it as? PayLoad.Ready)?.value?.mineChange?.status }.toSet())

        rules.refused = setOf("bookings")
        changePeople("bob")
        assertFalse(lists.any { it is PayLoad.Loading })
        assertEquals("its stored state, and that it could not be read", emptyList<String>() to true, lists.last().pending() to (lists.last() as PayLoad.Ready).offline)
        rules.refused = emptySet()
        changePeople("cat")
        assertEquals(listOf("SIGNED_TIMESHEET_CHANGED_STATUS"), lists.last().pending())

        answers -= "timesheetListBucket"
        changePeople("dan")
        assertEquals(PayLoad.RulesUnavailable, lists.last())
        answers["timesheetListBucket"] = listed.getValue("timesheetListBucket")
        changePeople("eve")
        assertEquals("what was kept is not shown again after that", listOf(PayLoad.RulesUnavailable, PayLoad.Loading), lists.take(2))
        assertEquals(listOf("SIGNED_TIMESHEET_CHANGED_STATUS"), lists.last().pending())
    }

    /**
     * Sam closes the list, a booking changes, he signs the sheet again and opens the list while his bookings are slow to
     * come. The bookings kept from before are older than that signature, so his sheet is not checked against them, as on
     * first open; another sheet still as it was keeps its triangle. Fails without the fix: "Bookings changed — sign again".
     */
    @Test fun aSheetSignedSinceIsNotCheckedAgainstTheBookingsFromBefore() = switchOffAndOn { on ->
        // A sheet's `signed` and a booking's `now` stand for how the booking was when it was signed, and is.
        val answers = listed + landingRules + ("payrunSnapshotBookingChanges" to { a: JsonArray ->
            val input = a[0].jsonObject
            val now = input.getValue("bookings").jsonArray.firstNotNullOfOrNull { it.jsonObject["now"] }
            obj("unreadPersonIds" to empty, "unread" to empty, "sheets" to JsonArray(input.getValue("sheets").jsonArray.map { row ->
                val moved = input["bookingsLoadedFrom"] != JsonNull && row.jsonObject.getValue("sheet").jsonObject["signed"] != now
                JsonObject(row.jsonObject - "sheet" + if (moved) mapOf("bookingsChange" to json("""{"reopened":true,"changed":true,"waitingFor":"person"}""")) else emptyMap())
            }))
        })
        fun bookings(now: String) = stored.getValue("bookings").map { StoredDocument(it.id, JsonObject(it.data + ("now" to JsonPrimitive(now)))) }
        fun sheets(signed: String) = listOf(
            sheet("sam", "2026-11-30", "2026-12-06", "signed", """"signed":"$signed" """), sheet("sam", "2026-11-23", "2026-11-29", "signed", """"signed":"long ago" """),
        )
        val data = (stored + mapOf("bookings" to bookings("Monday"), "settings" to sheets("Monday"))).toMutableMap()
        val sam = pages("sam", SlowServer(Rules("sam", on, data = data), setOf("bookings")), on, answers)
        val seen = mutableListOf<List<String>>()
        fun open() = backgroundScope.launch {
            sam.pay.myTimesheets.collect { load -> (load as? PayLoad.Ready)?.value?.takeIf { it.ownPay == null }?.let { page -> seen += page.pending.map { it.startDayKey } } }
        }
        fun closeAndOpenWith(open: Job, change: Map<String, List<StoredDocument>>): Job {
            open.cancel()
            advanceTimeBy(60_000)
            data += change
            seen.clear()
            return open().also { advanceTimeBy(60_000) }
        }

        val list = open()
        advanceTimeBy(60_000)
        assertEquals(listOf("2026-11-23"), seen.last())
        val again = closeAndOpenWith(list, mapOf("bookings" to bookings("Tuesday"), "settings" to sheets("Tuesday")))
        assertEquals("only the sheet as it was keeps its triangle, all the time", setOf(listOf("2026-11-23")), seen.toSet())
        closeAndOpenWith(again, mapOf("bookings" to bookings("Wednesday")))
        assertEquals("a booking that changes after it says so once it is here", listOf(listOf("2026-11-23"), listOf("2026-11-30", "2026-11-23")), seen.distinct())
    }

    /** What was kept is of one pay type: once the pay profile says another, the runs it listed are not shown while the sheets are read. */
    @Test fun theListKeptIsNotShownForAnotherPayType() = runTest(UnconfinedTestDispatcher()) {
        val answers = listed + privatePayRules + mapOf<String, (JsonArray) -> JsonElement>(
            "selectableTimesheetPaymentRunPeriods" to runs("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06"),
            "showsMyTimesheets" to { a -> JsonPrimitive(a[0].jsonObject["employmentType"] != JsonPrimitive("paye")) },
        )
        fun profile(type: String) = listOf(StoredDocument("sam", json("""{"employmentType":"$type"}""")))
        val data = (stored + mapOf("settings" to emptyList(), "payProfiles" to profile("self_employed"))).toMutableMap()
        val rules = Rules("sam", true, data = data)
        val sam = pages("sam", SlowServer(rules, setOf("settings")), true, answers, privatePay = true)
        val seen = mutableListOf<PayLoad<MyTimesheets>>()
        backgroundScope.launch { sam.pay.myTimesheets.collect { seen += it } }
        advanceTimeBy(60_000)
        assertEquals(1, (seen.last() as PayLoad.Ready).value.past.size)
        assertFalse((seen.last() as PayLoad.Ready).value.noneThisRun)
        seen.clear()
        data["payProfiles"] = profile("paye")
        rules.people.value = users.take(2)
        advanceTimeBy(60_000)
        assertEquals("$seen", 0, seen.sumOf { (it as? PayLoad.Ready)?.value?.past?.size ?: 0 })
        // Nothing of theirs to sign in this pay run either: the page says so in the place of its card.
        assertTrue((seen.last() as PayLoad.Ready).value.noneThisRun)
    }

    /** The run now is the card at the top, which opens its one sheet, an older login's too (iOS `aliasSheetIds`); of two, the one under the login they have now. */
    @Test fun thisPayRunsSheetUnderAnOlderLoginOpensFromTheTopCard() = runTest(UnconfinedTestDispatcher()) {
        val old = sheet("mia-old", "2026-12-07", "2026-12-13")
        val own = sheet("mia", "2026-12-07", "2026-12-13")
        for ((sheets, top) in listOf(listOf(old) to old.id, listOf(old, own) to own.id)) {
            val mine = mine(pages("mia", Rules("mia", true, data = stored + ("settings" to sheets)), true, listed, level = "manager")).value
            assertEquals(top, mine.currentDocumentId)
            assertEquals("the other one is not under the card", emptyList<String>(), mine.past.map { it.documentId })
        }
    }

    /**
     * Known issue #819 (`ownTimesheetPerPeriod`, RULEBOOK §8, 1.179.0): of two sheets of one pay run, one under each login, only
     * the one under the login they have now is listed, and what happened to the other one's bookings is said nowhere. A run
     * with a sheet under the old login only keeps it. Fails without the fix: both were listed.
     */
    @Test fun ofTwoSheetsForOnePayRunOnlyTheOneUnderTheirPresentLoginIsListed() = runTest(UnconfinedTestDispatcher()) {
        val moved = """"moved":{"reopened":true,"changed":true,"waitingFor":"person"}"""
        val old = sheet("mia-old", "2026-11-30", "2026-12-06", "signed", moved)
        // An old build's own sheet: no `userId`, but the moment it was stored at.
        val own = StoredDocument("timesheet_mia_2026-11-30", json("""{"weekStart":{"seconds":${dayStart("2026-11-30") / 1000},"nanoseconds":0},"weekStartKey":"2026-11-30","weekEndKey":"2026-12-06","state":"awaiting"}"""))
        val alone = sheet("mia-old", "2026-11-23", "2026-11-29", "exported")
        for (sheets in listOf(listOf(old, own, alone), listOf(alone, own, old))) {
            val mia = pages("mia", Rules("mia", true, data = stored + ("settings" to sheets)), true, listed, level = "admin")
            var shown: PayLoad<MyTimesheets>? = null
            changesAskedWith.clear()
            backgroundScope.launch { mia.pay.myTimesheets.collect { shown = it } }
            advanceTimeBy(60_000)
            val mine = (shown as PayLoad.Ready).value
            assertNotEquals("the bookings are here, so a change would show", JsonNull, changesAskedWith.last()["bookingsLoadedFrom"])
            assertEquals(listOf(own.id to "awaiting", alone.id to "exported"), mine.past.map { it.documentId to it.bucket })
            assertEquals(listOf(own.id), mine.pending.map { it.documentId })
            assertNull("the old login's sheet puts no triangle on the landing", mine.newestChange)
            assertEquals(
                setOf(
                    listOf(old.id, "mia-old", "2026-11-30", "2026-12-06"), listOf(own.id, "mia", "2026-11-30", "2026-12-06"),
                    listOf(alone.id, "mia-old", "2026-11-23", "2026-11-29"),
                ),
                listedFrom.map { row -> listOf("documentId", "userId", "startDayKey", "endDayKey").map { row.text(it) } }.toSet(),
            )
            assertEquals("the stored moment, else the start of the first day", listedFrom.map { dayStart(it.text("startDayKey")!!) }, listedFrom.map { it.getValue("weekStart").jsonPrimitive.long })
        }
    }

    /**
     * Known issue #819: the sheet under the older login was stored an hour before the other one (another phone's time zone), so
     * the rulebook lists that one. What opens stays the one under the login they have now, as on web and the iPhone: from the
     * card, from Pending, from a past pay run, and from a run that starts on the same day. Fails without the fix: the older
     * login's opened, and the other one could not be reached.
     */
    @Test fun theSheetUnderTheirPresentLoginOpensAlsoWhereTheOlderOneIsListed() = runTest(UnconfinedTestDispatcher()) {
        fun anHourEarlier(start: String) = """"weekStart":{"seconds":${dayStart(start) / 1000 - 3600},"nanoseconds":0}"""
        val sheets = listOf("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06").flatMap { (start, end) ->
            listOf(sheet("mia-old", start, end, "awaiting", anHourEarlier(start)), sheet("mia", start, end, "exported"))
        }
        val answers = listed + ("selectableTimesheetPaymentRunPeriods" to runs("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06", "2026-11-30" to "2026-12-05"))
        for (order in listOf(sheets, sheets.reversed())) {
            val mine = mine(pages("mia", Rules("mia", true, data = stored + ("settings" to order)), true, answers, level = "manager")).value
            assertEquals("the card", "timesheet_mia_2026-12-07", mine.currentDocumentId)
            assertEquals("the state is the listed one's", "2026-12-07–2026-12-13 timesheet_mia_2026-12-07 awaiting", mine.current?.line())
            assertEquals(
                "this run is the card's only",
                listOf("2026-11-30–2026-12-06 timesheet_mia_2026-11-30 awaiting", "2026-11-30–2026-12-05 timesheet_mia_2026-11-30 exported"),
                mine.past.map { it.line() },
            )
            assertEquals(listOf("timesheet_mia_2026-12-07", "timesheet_mia_2026-11-30"), mine.pending.map { it.documentId })
        }
    }

    /**
     * Rulebook 1.190.0 (point 22, web `loadOwnTimesheetDraft`): the signed sheet of the login from before is the one listed, and the one
     * that opens, while the one under the new login is empty. Fails without the fix: the empty one was, asking to be signed again.
     */
    @Test fun aSignedSheetOfTheirOlderLoginGoesBeforeAnEmptyNewOne() = runTest(UnconfinedTestDispatcher()) {
        val sheets = listOf("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06").flatMap { (start, end) ->
            listOf(sheet("mia-old", start, end, "awaiting"), sheet("mia", start, end, "unsigned", """"empty":true"""))
        }
        for (order in listOf(sheets, sheets.reversed())) {
            val reads = Rules("mia", true, data = stored + ("settings" to order))
            val mine = mine(pages("mia", reads, true, listed, level = "manager")).value
            assertEquals("the card", "timesheet_mia-old_2026-12-07" to "awaiting", mine.currentDocumentId to mine.current?.bucket)
            assertEquals(listOf("2026-11-30–2026-12-06 timesheet_mia-old_2026-11-30 awaiting"), mine.past.map { it.line() })
            val none = pages("mia", reads, true, listed - "timesheetIsEmpty", level = "manager")
            assertEquals(PayLoad.RulesUnavailable, none.pay.myTimesheets.first { it == PayLoad.RulesUnavailable || (it as? PayLoad.Ready)?.value?.ownPay == null && it is PayLoad.Ready })
        }
    }

    /** Rulebook 1.190.0 (point 24): a pay run that ended before the organisation was made is not offered; one with a sheet always is. */
    @Test fun aPayRunFromBeforeTheOrganisationWasMadeIsNotListed() = switchOffAndOn { on ->
        val given = runs("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06", "2026-11-23" to "2026-11-29", "2026-11-16" to "2026-11-22")
        val answers = listed + mapOf<String, (JsonArray) -> JsonElement>("selectableTimesheetPaymentRunPeriods" to given, "payRunListStartDayKey" to { JsonPrimitive("2026-12-02") })
        val sheets = listOf(sheet("sam", "2026-11-16", "2026-11-22", "exported"))
        val sam = pages("sam", Rules("sam", on, data = stored + ("settings" to sheets)), on, answers)
        assertEquals(listOf("2026-11-30", "2026-11-16"), mine(sam).value.past.map { it.startDayKey })
    }

    /** Never both sheets again, and never the phone's own choice. */
    @Test fun withoutTheRulebooksChoiceOfSheetTheListSaysTheRulesCouldNotBeLoaded() = runTest(UnconfinedTestDispatcher()) {
        for (missing in listOf("ownTimesheetPerPeriod", "documentInstantMs")) {
            val sam = pages("sam", Rules("sam", true, data = stored + ("settings" to listOf(sheet("sam", "2026-11-30", "2026-12-06")))), true, listed - missing)
            assertEquals(missing, PayLoad.RulesUnavailable, sam.pay.myTimesheets.first { it == PayLoad.RulesUnavailable || (it as? PayLoad.Ready)?.value?.ownPay == null && it is PayLoad.Ready })
        }
    }

    /**
     * An old build's sheet has no `userId`: only its document id says whose it is, and the rules answer that question to an
     * admin only (web `listPersonTimesheetStates`, iOS the same). Nobody else's is ever listed. Fails without the fix.
     */
    @Test fun anAdminsOldSheetStoredWithoutTheirIdIsListed() = runTest(UnconfinedTestDispatcher()) {
        val sheets = listOf(
            StoredDocument("timesheet_mia_1", json("""{"userId":"mia","weekStartKey":"2026-12-07"}""")),
            StoredDocument("timesheet_mia_2", json("""{"weekStartKey":"2026-11-30"}""")),
            StoredDocument("timesheet_mia-old_3", json("""{"weekStartKey":"2026-11-23"}""")),
            // The id starts as hers does, but it names somebody else; and one filed under somebody else.
            StoredDocument("timesheet_mia_b_4", json("""{"weekStartKey":"2026-11-16"}""")),
            StoredDocument("timesheet_mia_5", json("""{"userId":"sam","weekStartKey":"2026-11-09"}""")),
        )
        for ((level, theirs) in listOf("admin" to listOf("timesheet_mia_1", "timesheet_mia_2", "timesheet_mia-old_3"), "manager" to listOf("timesheet_mia_1"))) {
            val reads = Rules("mia", enforced = true, data = stored + ("settings" to sheets))
            val mine = mine(pages("mia", reads, true, listed, level = level))
            assertEquals(level, theirs, (mine.value.pending + mine.value.past).map { it.documentId })
            assertEquals(level, level == "admin", reads.asked.any { PlannedQuery.DOCUMENT_ID in it })
            assertFalse(level, mine.offline)
        }
    }

    // MARK: - Overtime

    /** Fails without the fix, switch on or off: the requests were asked for under ids the rules refuse. */
    @Test fun anOperativesOwnOvertimeIsUpToDateWithTheSwitchOffAndOn() = switchOffAndOn { on ->
        val reads = Rules("pia", on)
        val pia = pages("pia", reads, on)
        assertFalse(settled(pia.pay.overtimeLines("pia", FROM, TO)).offline)
        assertEquals("every booking of theirs", listOf("b-pia", "b-pia-row"), bookingsGiven())
        val page = settled(pia.work.page("pia", FROM, TO))
        assertEquals(listOf(true, false), listOf(page.value.visible, page.offline))
        assertEquals(listOf("b-pia", "b-pia-row"), page.value.bookings.map { it.text("id") })
        assertEquals(listOf("r1"), page.value.requests.map { it.text("id") })
        assertEquals("under her logins only, and refused with the switch on, which is none", listOf("pia", "pia-old"), reads.askedFor("managerSiteBookings").sorted())
        for (collection in listOf("overtimeRequests", "overtimeReviews", "overtimeReports")) assertEquals(collection, listOf("pia"), reads.askedFor(collection))
    }

    /** RULEBOOK §25, 1.183.0: the days from when she was a manager are hers too. Refused is none; a read that failed otherwise is said. */
    @Test fun anOperativesOvertimeHasTheirManagerDays() = switchOffAndOn { on ->
        val before = stored + ("managerSiteBookings" to listOf(StoredDocument("before", json("""{"userId":"pia","locationId":"job-pia","dateMs":$TUESDAY}"""))))
        for (published in listOf(false, true)) {
            val what = "switch $on, new security rules $published"
            val pia = pages("pia", Rules("pia", on, data = before, published = published), on)
            val expected = listOf("b-pia", "b-pia-row") + if (published || !on) listOf("before") else emptyList()
            assertFalse(what, settled(pia.pay.overtimeLines("pia", FROM, TO)).offline)
            assertEquals(what, expected, bookingsGiven())
            val page = settled(pia.work.page("pia", FROM, TO))
            assertFalse(what, page.offline)
            assertEquals(what, expected, page.value.bookings.map { it.text("id") })
        }
        val failed = pages("pia", FailsUntilAsked(Rules("pia", on, data = before, published = true), "managerSiteBookings", ReadRetries()), on)
        assertTrue(settled(failed.work.page("pia", FROM, TO)).offline)
        assertTrue(settled(failed.pay.overtimeLines("pia", FROM, TO)).offline)
    }

    private fun bookingsGiven() = linesAskedWith!!.getValue("bookings").jsonArray.map { it.jsonObject.text("id") }

    /** The plan is the viewer's, the ids are the person's on the page. */
    @Test fun aManagerReadsTheOperativesSiteBookingsAndAColleagueReadsNothing() = switchOffAndOn { on ->
        val reads = Rules("mia", on)
        val mia = pages("mia", reads, on)
        assertEquals(listOf(true, false), settled(mia.work.page("pia", FROM, TO)).let { listOf(it.value.visible, it.offline) })
        assertFalse(settled(mia.pay.overtimeLines("pia", FROM, TO)).offline)
        assertTrue("${reads.asked}", reads.askedFor("managerSiteBookings").containsAll(listOf("pia", "pia-old", "pia-row")))
        assertEquals(listOf("pia"), reads.askedFor("overtimeRequests"))
        // Sam is an operative beside her: nobody at that level manages anyone (`lineManagerIds`), so the page is empty.
        val sam = Rules("sam", on)
        val colleague = pages("sam", sam, on)
        assertFalse(settled(colleague.work.page("pia", FROM, TO)).value.visible)
        assertFalse(settled(colleague.pay.overtimeLines("pia", FROM, TO)).value.visible)
        assertTrue("${sam.asked}", sam.asked.none { it.endsWith(" pia") })
    }

    // MARK: - Price work and expenses

    /** Fails without the fix: the older login's refused read and the Operatives row's marked the page as last updated. */
    @Test fun anOperativesOwnClaimsAreUpToDate() = switchOffAndOn { on ->
        val reads = Rules("pia", on)
        val claims = settled(pages("pia", reads, on).pay.claims("pia", "priceWork", FROM, TO))
        assertEquals(listOf("pw1"), claims.value.rows.map { it.id })
        assertFalse(claims.offline)
        assertEquals("as web and the iPhone, not the Operatives row", listOf("pia", "pia-old"), claims.value.personIds)
        assertEquals(listOf("pia", "pia-old"), reads.askedFor("priceWorkItems"))
        assertTrue("their own refused is said", settled(pages("pia", Rules("pia", on, refused = setOf("priceWorkItems")), on).pay.claims("pia", "priceWork", FROM, TO)).offline)
    }

    /**
     * RULEBOOK §26 (1.201.0): price work counts in the payrun its last day is in, so what ends later is not in the list. The line
     * under it is asked of every item she has: those of the range never end after it. Fails without the fix: it was just missing.
     */
    @Test fun priceWorkThatEndsAfterTheRangeIsNamedUnderTheList() = switchOffAndOn { on ->
        val none = "payeClaimsInRange" to { _: JsonArray -> JsonArray(emptyList()) }
        val asked = mutableListOf<JsonArray>()
        val later = "payeClaimsLaterText" to { a: JsonArray -> asked += a; JsonPrimitive("“Tiling” ends later") }
        val claims = settled(pages("pia", Rules("pia", on), on, rules + none + later).pay.claims("pia", "priceWork", FROM, TO)).value
        assertEquals(emptyList<String>() to "“Tiling” ends later", claims.rows.map { it.id } to claims.laterText)
        assertEquals(listOf("pw1"), asked.last()[0].jsonArray.map { it.id() })
        assertEquals(json("""{"start":"$FROM","end":"$TO"}"""), asked.last()[1])
        assertEquals("no answer: never left out", PayLoad.RulesUnavailable, pages("pia", Rules("pia", on), on, rules - "payeClaimsLaterText").pay.claims("pia", "priceWork", FROM, TO).first { it !is PayLoad.Loading })
    }

    /**
     * Row 1782. A read under another id of hers that broke off, or has not answered, was left out as a refused one is: the total
     * was too small and Generate made a report without those items. A refused one is still none.
     */
    @Test fun claimsThatMayMissSomeAreNotTheWholeList() = switchOffAndOn { on ->
        val old = "priceWorkItems userId pia-old"
        suspend fun page(viewer: String, reads: Rules.() -> Unit) = settled(pages(viewer, Rules(viewer, on).apply(reads), on).pay.claims("pia", "priceWork", FROM, TO))
        for (viewer in listOf("pia", "mia")) {
            assertNull("$viewer: refused is none", page(viewer) {}.value.missing)
            val failed = page(viewer) { broken = setOf(old) }
            assertEquals("$viewer: what was read shows", listOf("pw1"), failed.value.rows.map { it.id })
            assertEquals(viewer, NotRead.FAILED to true, failed.value.missing to failed.offline)
            assertEquals(viewer, NotRead.WAITING, page(viewer) { silent = setOf(old) }.value.missing)
        }
        assertEquals("the read by who they are now", NotRead.FAILED, page("mia") { broken = setOf("priceWorkItems personUserId pia") }.value.missing)
        assertNull("the reviews are not what is added up", page("pia") { broken = setOf("payeClaimReviews userId pia-old") }.value.missing)
    }

    /** The same of a self-employed person's timesheets: the page's total is of the ones that were read. */
    @Test fun timesheetClaimsThatMayMissSomeAreNotTheWholeList() = switchOffAndOn { on ->
        val latest = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "timesheetVersionsForPeriod" to { a -> a[0] }, "timesheetLatestVersion" to { a -> a[0] }, "parseTimesheetEntries" to { obj() },
        )
        suspend fun page(reads: Rules.() -> Unit) = settled(pages("mia", Rules("mia", on).apply(reads), on, latest).pay.claims("sam", "priceWork", FROM, TO))
        assertNull(page {}.value.missing)
        val failed = page { broken = setOf("settings userId sam-old") }
        assertEquals(NotRead.FAILED to true, failed.value.missing to failed.offline)
    }

    /** Row 1763: some of her bookings kept on this phone are not all of them, so an empty range is not "no overtime" yet. */
    @Test fun keptBookingsAreNotNoOvertimeBeforeTheServerAnswered() = switchOffAndOn { on ->
        val reads = Rules("pia", on).apply { fromPhone.value = setOf("bookings") }
        val waiting = settled(pages("pia", reads, on).pay.overtimeLines("pia", FROM, TO))
        assertEquals("her kept bookings", listOf("b-pia", "b-pia-row"), bookingsGiven())
        assertEquals(emptyList<Any>() to NotRead.WAITING, waiting.value.lines to waiting.unread)
        assertNull(settled(pages("pia", Rules("pia", on), on).pay.overtimeLines("pia", FROM, TO)).unread)
    }

    /** 1.190.0: overtime, price work and expenses of a range are not listed as if the odd one were not there. */
    @Test fun aStoredDateNoCalendarHasIsSaidOnTheOvertimeAndClaimsPages() = switchOffAndOn { on ->
        val data = stored + mapOf(
            "bookings" to stored.getValue("bookings") + booking("pia", "b-odd", at = ODD_DATE),
            "priceWorkItems" to listOf(StoredDocument("pw1", json("""{"userId":"pia"}""")), StoredDocument("pw2", json("""{"userId":"pia","date":$ODD_DATE}"""))),
            "settings" to listOf(StoredDocument("timesheet_sam_1", json("""{"userId":"sam","weekStart":$ODD_DATE}"""))),
        )
        val pia = pages("pia", Rules("pia", on, data = data), on)
        assertEquals(NotRead.FAILED, settled(pia.pay.overtimeLines("pia", FROM, TO)).unread)
        val claims = settled(pia.pay.claims("pia", "priceWork", FROM, TO))
        assertEquals(emptyList<Any>() to NotRead.FAILED, claims.value.rows to claims.unread)
        assertTrue(settled(pages("sam", Rules("sam", on, data = data), on).pay.claims("sam", "priceWork", FROM, TO)).value.timesheets!!.failed)
    }

    /** A line manager also asks by the person's users id (`personUserId`); the older login's own read may be refused. */
    @Test fun aLineManagersClaimsPageIsUpToDate() = switchOffAndOn { on ->
        val reads = Rules("mia", on)
        val claims = settled(pages("mia", reads, on).pay.claims("pia", "priceWork", FROM, TO))
        assertEquals(listOf("pw1"), claims.value.rows.map { it.id })
        assertFalse(claims.offline)
        assertTrue("${reads.asked}", "priceWorkItems personUserId pia" in reads.asked)
    }

    /**
     * A self-employed person has no items of their own: the page lists the entries on their timesheets, read under every id
     * they go by. The older login's refused read hides nothing; their own refused says the timesheets could not be loaded.
     */
    @Test fun aSelfEmployedPersonsClaimsComeFromTheirTimesheets() = switchOffAndOn { on ->
        val sheets = listOf("sam", "sam-old").map { StoredDocument("timesheet_${it}_1", json("""{"userId":"$it"}""")) } + StoredDocument("payroll", json("""{"userId":"sam"}"""))
        val latest = rules + mapOf<String, (JsonArray) -> JsonElement>(
            // As the packed rule: only a timesheet's own document is one.
            "timesheetVersionsForPeriod" to { a -> JsonArray(a[0].jsonArray.filter { it.jsonObject.text("documentId")!!.startsWith("timesheet_") }) },
            "timesheetLatestVersion" to { a -> a[0] },
            "parseTimesheetEntries" to { a -> obj("owners" to (a[2].jsonObject["ownerUserIds"] ?: JsonNull)) },
        )
        for (viewer in listOf("sam", "mia")) {
            val reads = Rules(viewer, on, data = stored + ("settings" to sheets))
            val load = settled(pages(viewer, reads, on, latest).pay.claims("sam", "priceWork", FROM, TO))
            val claims = load.value.timesheets!!
            assertFalse(load.offline)
            assertEquals(listOf("sam", "sam-old"), reads.askedFor("settings"))
            assertEquals(if (viewer == "mia") listOf("timesheet_sam_1|e1", "timesheet_sam-old_1|e1") else listOf("timesheet_sam_1|e1"), claims.rows.map { it.key })
            assertEquals("files uploaded under another login are still theirs", list(listOf("sam", "sam-old")), claimSheetsAskedWith!!.first().jsonObject.getValue("entries").jsonObject["owners"])
            assertEquals(listOf("Tiling", "£255.00", "2026-12-07", "—", true, "£255.00"), claims.rows.first().let { listOf(it.title, it.figure, it.dates, it.jobNumber, it.receiptOnlyNoted, claims.total) })
            assertTrue("nothing to add, tick or report", !load.value.paye && !load.value.writable && !load.value.reportReady)
        }
        val refused = settled(pages("sam", Rules("sam", on, refused = setOf("settings")), on, latest).pay.claims("sam", "priceWork", FROM, TO))
        assertTrue(refused.value.timesheets!!.failed)
    }

    private companion object {
        /** 8 December 2026, 10:00: in the pay run, and the clock's today. */
        const val TUESDAY = 1796724000000L
        const val FROM = "2026-11-26"
        const val TO = "2026-12-25"
        const val FAILED = "Could not load the bookings for this timesheet."
        const val LOADING = "Loading bookings…"
    }
}
