package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.PayrunSnapshotBuilder.Bookings
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PayrunPeriod
import us.projectplanner.android.rulebook.PayrunPeriods
import us.projectplanner.android.rulebook.PayrunSnapshotTexts
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/*
 * The Payrun Snapshot's inputs (wave 5 slice 1, A36) with a stand-in engine. Each canned answer is what the packed
 * canonical-business.js (1.122.2) answers for these inputs, checked with node: `rosterPeople` adds
 * `sameEmailUserIds`; `overlayPayProfile` lays the profile's fields over the row; `parseUserDocument` reads them back
 * (`employmentTypeEffectiveAtMs` 1796083200000 for 1 Dec 2026); `dayKeyInOrganizationZone` gives each booking's day;
 * `timesheetDocumentId('ollie', '2026-12-07', 'Europe/London')` is `timesheet_ollie_1796601600`. The real rulebook
 * answers every wrapper on the emulator (core/rulebook PayrunSnapshotRulesTest).
 */

private fun s(v: String) = JsonPrimitive(v)
private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())
private fun strs(vararg v: String) = JsonArray(v.map(::JsonPrimitive))

/** Answers by function name; a name it does not know gets no answer. Records each call's arguments. */
private class Canned(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
    val calls = mutableListOf<Pair<String, JsonArray>>()
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = one(function, args)
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { one(it.function, it.args) }
    private fun one(function: String, args: JsonArray): RuleAnswer {
        calls += function to args
        return answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned")
    }
    fun argsOf(function: String) = calls.last { it.first == function }.second
}

private val zone = "Europe/London"

/** `PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE`. */
private const val UNREAD_NOTE = "One timesheet could not be checked for booking changes, so its stored sign-off is shown."

private val ollie = obj(
    "id" to s("ollie"), "email" to s("ollie@x.test"), "firstName" to s("Ollie"), "surname" to s("Op"), "role" to s("operative"),
    "formerUserIds" to strs("inv-ollie"), "employmentType" to s("self_employed"), "employmentTypeTransitionFrom" to JsonNull,
    "employmentTypeEffectiveAtMs" to JsonNull,
)
private val pat = obj(
    "id" to s("pat"), "email" to s("pat@x.test"), "firstName" to s("Pat"), "surname" to s("Paye"), "role" to s("operative"),
    "formerUserIds" to strs(), "employmentType" to s("paye"), "employmentTypeTransitionFrom" to s("self_employed"),
    "employmentTypeEffectiveAtMs" to JsonPrimitive(1796083200000),
)
private val ada = obj("id" to s("ada"), "email" to s("ada@x.test"), "role" to s("admin"), "formerUserIds" to strs(), "employmentType" to s("paye"))

/** A pay profile filed under Ollie's former invite id (`parsePayProfileDocument`). */
private val ollieProfile = obj(
    "subjectId" to s("inv-ollie"),
    "fields" to obj("employmentType" to s("paye"), "employmentTypeTransitionFrom" to s("self_employed"), "employmentTypeEffectiveAt" to obj("seconds" to JsonPrimitive(1796083200), "nanoseconds" to JsonPrimitive(0))),
)

private fun link(kind: String, scope: String, person: String, start: String, end: String, doc: String? = null) = obj(
    *listOfNotNull(
        "kind" to s(kind), "scope" to s(scope), "personId" to s(person), "start" to s(start), "end" to s(end),
        doc?.let { "documentId" to s(it) },
    ).toTypedArray(),
)

private fun cell(state: String, label: String, tone: String, link: JsonElement = JsonNull) =
    obj("state" to s(state), "label" to s(label), "tone" to s(tone), "link" to link)

/** `payrunSnapshotRows` for Ollie (self-employed, no stored sheet for the run) and Pat (PAYE), as node answers. */
private fun snapshotRows(start: String, end: String) = JsonArray(listOf(
    obj(
        "personId" to s("ollie"), "name" to s("Ollie Op"), "level" to s("operative"), "levelLabel" to s("Operative"),
        "employment" to s("selfEmployed"), "employmentLabel" to s("Self-employed"), "employmentNote" to s(""), "active" to JsonPrimitive(true),
        "cells" to obj(
            "timesheet" to cell("notStarted", "Not started", "neutral", link("timesheet", "users", "ollie", start, end)),
            "overtime" to cell("notApplicable", "Self Employed", "blocked"),
            "expenses" to cell("notApplicable", "Self Employed", "blocked"),
            "priceWork" to cell("notApplicable", "Self Employed", "blocked"),
        ),
    ),
    obj(
        "personId" to s("pat"), "name" to s("Pat Paye"), "level" to s("operative"), "levelLabel" to s("Operative"),
        "employment" to s("paye"), "employmentLabel" to s("PAYE"), "employmentNote" to s("Self-employed at the start of the period"), "active" to JsonPrimitive(true),
        "cells" to obj(
            "timesheet" to cell("notApplicable", "PAYE", "blocked"),
            "overtime" to cell("notStarted", "Not started", "neutral", link("overtime", "users", "pat", start, end)),
            "expenses" to cell("noItems", "No items", "neutral", link("expenses", "users", "pat", start, end)),
            "priceWork" to cell("itemsNoReport", "1 item, no report", "warn", link("priceWork", "users", "pat", start, end)),
        ),
    ),
))

private fun reader(kind: String): (JsonArray) -> JsonElement = { a -> JsonObject(a[1].jsonObject + mapOf("id" to a[0], "read" to s(kind))) }

private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
    *otherCompanyAnswers,
    "rosterPeople" to { a ->
        obj("people" to JsonArray((a[0] as JsonArray).map { JsonObject(it.jsonObject + ("sameEmailUserIds" to strs())) }))
    },
    "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + ((a[1] as? JsonObject)?.get("fields") as? JsonObject).orEmpty()) },
    "parseUserDocument" to { a ->
        val d = a[1].jsonObject
        val from = d["employmentTypeTransitionFrom"]
        obj(
            "id" to a[0], "employmentType" to (d["employmentType"] ?: JsonNull), "employmentTypeTransitionFrom" to (from ?: JsonNull),
            "employmentTypeEffectiveAtMs" to if (from is JsonPrimitive) JsonPrimitive(1796083200000) else JsonNull,
        )
    },
    "parsePayrunSnapshotSheet" to { a -> if (a[0].jsonPrimitive.content.startsWith("timesheet_")) obj("documentId" to a[0], "userId" to a[1].jsonObject["userId"]!!) else JsonNull },
    "parseOvertimeRequestDocument" to reader("request"),
    "parseOvertimeReviewDocument" to reader("review"),
    "parseOvertimeReportDocument" to reader("report"),
    "parsePayeClaimReportDocument" to reader("claimReport"),
    "parsePriceWorkDocument" to reader("priceWork"),
    "parseExpenseDocument" to reader("expense"),
    "dayKeyInOrganizationZone" to { _ -> s("2026-12-09") },
    "payrunSnapshotRows" to { a ->
        val period = a[0].jsonObject["period"]!!.jsonObject
        snapshotRows(period["start"]!!.jsonPrimitive.content, period["end"]!!.jsonPrimitive.content)
    },
    "timesheetDocumentId" to { a -> s("timesheet_${a[0].jsonPrimitive.content}_1796601600") },
    "parsePayrollTimePolicyState" to { _ -> obj("current" to obj("standardDayStart" to s("07:30")), "prior" to JsonNull) },
    // Ollie's bookings moved after he signed; the shape of the contract's "a booking moved after signing" answer.
    "payrunSnapshotBookingChanges" to { a ->
        obj(
            "sheets" to JsonArray((a[0].jsonObject["sheets"] as JsonArray).map { JsonObject(it.jsonObject - "sheet" + ("bookingsChange" to obj("changed" to JsonPrimitive(true), "waitingFor" to s("person")))) }),
            "unreadPersonIds" to strs("pat"), "unread" to JsonArray(listOf(obj("documentId" to s("timesheet_pat_1"), "message" to s("Payrun Snapshot: a timesheet has no readable pay run")))),
        )
    },
    "payrunSnapshotRowHasUnreadSheet" to { a -> JsonPrimitive(a[0].jsonObject["personId"] in (a[0].jsonObject["unreadPersonIds"] as JsonArray)) },
    "PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE" to { _ -> s(UNREAD_NOTE) },
    "payRunsOverlapping" to { _ -> JsonArray(listOf(obj("startDayKey" to s("2026-11-23"), "endDayKey" to s("2026-11-29")), obj("startDayKey" to s("2026-11-30"), "endDayKey" to s("2026-12-06")))) },
    // A stand-in: the creator only. The real rule (flag in the home organisation too) runs in PayrunSnapshotDataTest.
    "isOrganizationSuperAdmin" to { a -> JsonPrimitive(a[0].jsonObject["id"] == a[1].jsonObject["creatorUserId"]) },
)

class PayrunSnapshotBuilderTest {
    private fun doc(id: String, vararg pairs: Pair<String, JsonElement>) = StoredDocument(id, obj(*pairs))

    private val stored = PayrunSnapshotBuilder.Stored(
        sheets = listOf(doc("timesheet_ollie_1795996800", "userId" to s("ollie")), doc("timesheetSettings", "userId" to s("ollie"))),
        overtimeRequests = listOf(doc("rq1", "userId" to s("pat"))),
        overtimeReviews = listOf(doc("rv1", "userId" to s("pat"))),
        overtimeReports = listOf(doc("or1", "userId" to s("pat"))),
        payeClaimReports = listOf(doc("cr1", "userId" to s("pat"))),
        priceWork = listOf(doc("pw1", "userId" to s("pat"))),
        expenses = listOf(doc("ex1", "userId" to s("pat"))),
    )
    private val labour = listOf(obj(
        "id" to s("b1"), "operativeId" to s("pat"), "projectId" to s("JOB1"), "dateMs" to JsonPrimitive(1796817600000), "timeSlot" to s("full"),
        "workStartTime" to s("07:00"), "workEndTime" to s("19:00"), "status" to s("confirmed"),
    ))
    private val site = listOf(obj("id" to s("m1"), "userId" to s("ada"), "locationId" to s("job2"), "dateMs" to JsonPrimitive(1796817600000), "isBreakRemoved" to JsonPrimitive(true)))
    private val jobs = listOf(obj("id" to s("job1"), "jobNumber" to s("J-100"), "siteName" to s("High Street")))
    private val operatives = listOf(obj("id" to s("OP-1"), "email" to s("pat@x.test")))

    private suspend fun changes(engine: Canned, profiles: Map<String, JsonObject>? = null, loadedFrom: String? = "2026-11-23") =
        PayrunSnapshotBuilder(engine, zone).let { builder ->
            builder.bookingChanges(
                stored.sheets, builder.people(listOf(ollie, pat, ada), profiles, "orgA", "ada", null)!!, profiles, obj("payrollTimePolicy" to obj()), obj("paymentRunMode" to s("recurring_timeframe")),
                labour, site, jobs, operatives, todayKey = "2026-12-09", nowMs = 1796810400000, bookingsLoadedFrom = loadedFrom,
            )
        }

    /** RULEBOOK 1.154.0 §7 (P84, known issue #70 (1)): everything the rule takes, each sheet with its document exactly as stored. */
    @Test fun whetherASignedSheetsBookingsChangedIsAskedWithTheStoredSheets() = runTest {
        val engine = Canned(rules)
        val answer = changes(engine)!!
        assertEquals(listOf("pat"), answer.unreadPersonIds)
        assertEquals("timesheet_pat_1", answer.unread.single().documentId)
        assertEquals(s("person"), answer.sheets.single()["bookingsChange"]!!.jsonObject["waitingFor"])
        val asked = engine.argsOf("payrunSnapshotBookingChanges").single().jsonObject
        assertEquals(
            setOf(
                "sheets", "roster", "bookings", "managerSiteBookings", "operatives", "jobs", "payRateHistory", "policyState",
                "invoicing", "todayKey", "nowMs", "timeZone", "bookingsLoadedFrom",
            ),
            asked.keys,
        )
        val sheet = (asked["sheets"] as JsonArray).single().jsonObject
        assertEquals(s("timesheet_ollie_1795996800"), sheet["documentId"])
        assertEquals("the document as stored", stored.sheets[0].data, sheet["sheet"])
        // The readers' instants under the names the rule reads; each roster person says whether they sign for themselves.
        assertEquals(JsonPrimitive(1796817600000), (asked["bookings"] as JsonArray).single().jsonObject["date"])
        assertEquals(JsonPrimitive(1796817600000), (asked["managerSiteBookings"] as JsonArray).single().jsonObject["date"])
        assertEquals(listOf(false, false, true), (asked["roster"] as JsonArray).map { it.jsonObject["organizationSuperAdmin"]!!.jsonPrimitive.content.toBoolean() })
        assertEquals(obj("id" to s("job1"), "jobNumber" to s("J-100"), "siteName" to s("High Street")), (asked["jobs"] as JsonArray).single())
        assertEquals(JsonNull, asked["payRateHistory"])
        assertEquals(s("07:30"), asked["policyState"]!!.jsonObject["current"]!!.jsonObject["standardDayStart"])
        assertEquals(s("2026-12-09"), asked["todayKey"])
        assertEquals(JsonPrimitive(1796810400000), asked["nowMs"])
        assertEquals(s("2026-11-23"), asked["bookingsLoadedFrom"])
        // Bookings that are not the server's: said as not loaded, so nothing reads as changed.
        assertEquals(JsonNull, Canned(rules).also { changes(it, loadedFrom = null) }.argsOf("payrunSnapshotBookingChanges").single().jsonObject["bookingsLoadedFrom"])
        for (missing in listOf("payrunSnapshotBookingChanges", "parsePayrollTimePolicyState", "parsePayrunSnapshotSheet")) assertNull(missing, changes(Canned(rules - missing)))
    }

    /**
     * 1.201.0 (§7): what `parsePayrunSnapshotSheet` answers goes on whole, to `payrunSnapshotBookingChanges` and to
     * `payrunSnapshotRows`: without `emptyDraft` a sheet somebody only opened, all its days on signed ones, is waited for.
     */
    @Test fun aSheetsAnswerGoesOnWhole() = runTest {
        val read = obj("documentId" to s("timesheet_ollie_1795996800"), "userId" to s("ollie"), "signedOff" to JsonPrimitive(false), "emptyDraft" to JsonPrimitive(true), "later" to s("than this build"))
        val engine = Canned(rules + ("parsePayrunSnapshotSheet" to { a: JsonArray -> if (a[0] == read["documentId"]) read else JsonNull }))
        val answer = changes(engine)!!
        assertEquals(JsonObject(read + ("sheet" to stored.sheets[0].data)), (engine.argsOf("payrunSnapshotBookingChanges").single().jsonObject["sheets"] as JsonArray).single())
        val builder = PayrunSnapshotBuilder(engine, zone)
        val input = builder.input(obj(), listOf(ollie), null, emptyList(), answer.sheets, stored, labour, site, jobs, operatives, "orgA")!!
        builder.rows(input, PayrunPeriod("custom", "2026-11-30", "2026-12-06", "Custom"))!!
        val asked = (engine.argsOf("payrunSnapshotRows").single().jsonObject["sheets"] as JsonArray).single().jsonObject
        assertEquals(read, JsonObject(asked - "bookingsChange"))
    }

    /** `roster`: "each with their own pay laid over while private pay is on". The date stays as the rules read it. */
    @Test fun aPersonsOwnPayIsLaidOverForTheQuestion() = runTest {
        val engine = Canned(rules)
        val profile = JsonObject(ollieProfile + ("fields" to JsonObject(ollieProfile["fields"]!!.jsonObject + ("payBasis" to s("hourly")))))
        changes(engine, mapOf("inv-ollie" to profile))
        val roster = (engine.argsOf("payrunSnapshotBookingChanges").single().jsonObject["roster"] as JsonArray).map { it.jsonObject }
        assertEquals(s("hourly"), roster[0]["payBasis"])
        assertEquals(s("paye"), roster[0]["employmentType"])
        assertEquals(s("2026-12-01T00:00:00Z"), roster[0]["employmentTypeEffectiveAt"])
        assertNull(roster[1]["payBasis"])
    }

    /** A sheet that could not be checked keeps its stored sign-off, and its person's row says so (`PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE`). */
    @Test fun aRowSaysWhenItsSheetCouldNotBeChecked() = runTest {
        val period = PayrunPeriod("custom", "2026-11-30", "2026-12-06", "Custom")
        val roster = obj("roster" to JsonArray(listOf(ollie, pat)))
        val engine = Canned(rules)
        assertEquals(listOf(null, UNREAD_NOTE), PayrunSnapshotBuilder(engine, zone).rows(roster, period, listOf("pat"))!!.map { it.unreadNote })
        assertEquals(roster["roster"], engine.argsOf("payrunSnapshotRowHasUnreadSheet").single().jsonObject["roster"])
        // Nobody to mark: nothing is asked.
        val none = Canned(rules)
        assertEquals(listOf(null, null), PayrunSnapshotBuilder(none, zone).rows(roster, period)!!.map { it.unreadNote })
        assertTrue(none.calls.none { it.first == "payrunSnapshotRowHasUnreadSheet" })
        for (missing in listOf("payrunSnapshotRowHasUnreadSheet", "PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE")) {
            assertNull(missing, PayrunSnapshotBuilder(Canned(rules - missing), zone).rows(roster, period, listOf("pat")))
        }
    }

    /** The first pay run that touches the period starts before it, so the bookings are needed from there. */
    @Test fun theRowsWaitForBookingsBackToTheFirstPayRun() = runTest {
        val builder = PayrunSnapshotBuilder(Canned(rules), zone)
        val period = PayrunPeriod("paye", "2026-11-26", "2026-12-25", "PAYE payrun")
        val invoicing = obj("organization" to obj("invoicing" to obj("paymentRunMode" to s("recurring_timeframe"))))
        assertEquals("2026-11-23", builder.bookingsNeededFrom(invoicing, period, "2026-12-09"))
        assertNull(PayrunSnapshotBuilder(Canned(rules - "payRunsOverlapping"), zone).bookingsNeededFrom(invoicing, period, "2026-12-09"))
        fun snapshot(from: String?, unanswered: Boolean = false, answered: Boolean = true) =
            PayrunSnapshot(noTexts, PayrunPeriods(null, null, null, null), "2026-12-09", obj(), bookingsFrom = from, downloadUnanswered = unanswered, bookingsAnswered = answered)
        assertEquals(Bookings.Coming, builder.bookings(snapshot("2026-12-09"), "2026-11-23"))
        assertEquals("no download yet", Bookings.Coming, builder.bookings(snapshot(null), "2026-11-23"))
        assertEquals(Bookings.Here, builder.bookings(snapshot("2026-11-23"), "2026-11-23"))
        assertEquals("every booking is loaded", Bookings.Here, builder.bookings(snapshot(""), "2026-11-23"))
        // The earlier bookings saved on this phone come first: they cannot say whether a signed sheet changed.
        assertEquals("only this phone's copy", Bookings.Coming, builder.bookings(snapshot("2026-11-23", answered = false), "2026-11-23"))
        // The rulebook cannot say where the download starts, so they will not come: the page says so, never "Signed".
        assertEquals(Bookings.RulesUnavailable, builder.bookings(snapshot("2026-12-09", unanswered = true), "2026-11-23"))
        assertEquals("the days are here all the same", Bookings.Here, builder.bookings(snapshot("2026-11-23", unanswered = true), "2026-11-23"))
    }

    /** A sheet made under older pay run settings can start before the first pay run of today's: its whole run is needed too. */
    @Test fun aSheetFromOlderPayRunSettingsIsCheckedAgainstItsWholeRun() = runTest {
        val period = PayrunPeriod("paye", "2026-11-26", "2026-12-25", "PAYE payrun")
        fun sheet(start: String, end: String) = obj("documentId" to s("sheet-$start"), "startDayKey" to s(start), "endDayKey" to s(end))
        fun input(vararg sheets: JsonObject) = obj("organization" to obj("invoicing" to obj("paymentRunMode" to s("recurring_timeframe"))), "sheets" to JsonArray(sheets.toList()))
        // As `payrunSnapshotSheetRun` answers a stored start and end; an end before its start has no run.
        val withRuns = rules + ("payrunSnapshotSheetRun" to { a: JsonArray ->
            val asked = a[0].jsonObject["sheet"]!!.jsonObject
            if (asked["endDayKey"]!!.jsonPrimitive.content < asked["startDayKey"]!!.jsonPrimitive.content) JsonNull else asked
        })
        val engine = Canned(withRuns)
        val builder = PayrunSnapshotBuilder(engine, zone)
        suspend fun from(vararg sheets: JsonObject) = builder.bookingsNeededFrom(input(*sheets), period, "2026-12-09")
        assertEquals("2026-11-16", from(sheet("2026-11-16", "2026-11-29"), sheet("2026-12-07", "2026-12-13")))
        assertEquals("2026-12-09", engine.argsOf("payrunSnapshotSheetRun")[0].jsonObject["todayKey"]!!.jsonPrimitive.content)
        assertEquals("over before the period", "2026-11-23", from(sheet("2026-11-09", "2026-11-15")))
        assertEquals("days that cannot be read", "2026-11-23", from(sheet("2026-11-09", "2026-10-01")))
        assertNull(PayrunSnapshotBuilder(Canned(rules), zone).bookingsNeededFrom(input(sheet("2026-11-16", "2026-11-29")), period, "2026-12-09"))
    }

    private val noTexts = PayrunSnapshotTexts("", emptyList(), emptyMap(), "", "", "")

    @Test fun everyInputIosPassesGoesIn() = runTest {
        val engine = Canned(rules)
        val builder = PayrunSnapshotBuilder(engine, zone)
        val people = builder.people(listOf(ollie, pat, ada), null, "orgA", "ada", null)!!
        val organization = obj("invoicing" to obj("paymentRunMode" to s("recurring_timeframe")))
        val input = builder.input(organization, people, people[2], listOf("ollie", "pat"), changes(engine)!!.sheets, stored, labour, site, jobs, operatives, "orgA")!!
        assertEquals(
            setOf(
                "roster", "organization", "timeZone", "sheets", "overtimeRequests", "overtimeReviews", "overtimeReports",
                "payeClaimReports", "priceWork", "expenses", "bookings", "operatives", "viewer", "timesheetSubjectIds",
            ),
            input.keys,
        )
        assertEquals(s(zone), input["timeZone"])
        assertEquals(organization, input["organization"])
        assertEquals(people[2], input["viewer"])
        assertEquals(strs("ollie", "pat"), input["timesheetSubjectIds"])
        assertEquals(JsonArray(operatives), input["operatives"])
        // Only the timesheet documents the reader accepts, each with what its bookings did since it was signed.
        val sheets = input["sheets"] as JsonArray
        assertEquals(listOf("timesheet_ollie_1795996800"), sheets.map { it.jsonObject["documentId"]!!.jsonPrimitive.content })
        assertTrue(sheets.all { "bookingsChange" in it.jsonObject && "sheet" !in it.jsonObject })
        // Each list through its own reader.
        for ((key, kind) in listOf("overtimeRequests" to "request", "overtimeReviews" to "review", "overtimeReports" to "report", "payeClaimReports" to "claimReport", "priceWork" to "priceWork", "expenses" to "expense")) {
            assertEquals(key, kind, (input[key] as JsonArray).single().jsonObject["read"]!!.jsonPrimitive.content)
        }
        // Labour and manager schedule bookings as `OvertimeBookingInput`, with the job's number and name (any case).
        val bookings = (input["bookings"] as JsonArray).map { it.jsonObject }
        assertEquals(listOf("bookings", "managerSiteBookings"), bookings.map { it["collection"]!!.jsonPrimitive.content })
        assertEquals(listOf("pat", "ada"), bookings.map { it["personId"]!!.jsonPrimitive.content })
        assertEquals(listOf("2026-12-09", "2026-12-09"), bookings.map { it["dayKey"]!!.jsonPrimitive.content })
        assertEquals("J-100", bookings[0]["jobNumber"]!!.jsonPrimitive.content)
        assertEquals("High Street", bookings[0]["jobName"]!!.jsonPrimitive.content)
        assertEquals("", bookings[1]["jobNumber"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, bookings[1]["status"])
        assertEquals(JsonPrimitive(true), bookings[1]["isBreakRemoved"])
        // The day key came from the organisation's zone, never the phone's.
        assertTrue(engine.calls.filter { it.first == "dayKeyInOrganizationZone" }.all { it.second[1] == s(zone) })
        assertFalse("period" in input)
        // Each roster row carries the open organisation's `isOrganizationSuperAdmin` answer (iOS `RulebookPeople.person`).
        assertEquals(listOf(false, false, true), people.map { it["organizationSuperAdmin"]!!.jsonPrimitive.content.toBoolean() })
        val asked = engine.calls.filter { it.first == "isOrganizationSuperAdmin" }.map { it.second[1].jsonObject }
        assertTrue(asked.all { it == obj("id" to s("orgA"), "creatorUserId" to s("ada")) })
    }

    @Test fun theRosterCarriesEmploymentAsIosPassesIt() = runTest {
        val people = PayrunSnapshotBuilder(Canned(rules), zone).people(listOf(ollie, pat), null, "orgA", "ada", null)!!
        // `privatePay` off: the users rows as read, with `sameEmailUserIds` and the effective date as ISO-8601 UTC.
        assertEquals(strs(), people[0]["sameEmailUserIds"])
        assertEquals(s("self_employed"), people[0]["employmentType"])
        assertEquals(JsonNull, people[0]["employmentTypeEffectiveAt"])
        assertEquals(s("paye"), people[1]["employmentType"])
        assertEquals(s("self_employed"), people[1]["employmentTypeTransitionFrom"])
        assertEquals(s("2026-12-01T00:00:00Z"), people[1]["employmentTypeEffectiveAt"])
        assertEquals(s("Pat"), people[1]["firstName"])
    }

    @Test fun whilePrivatePayIsOnAPayProfileUnderAFormerIdIsLaidOver() = runTest {
        val engine = Canned(rules)
        val april = obj("daysPerYear" to JsonPrimitive(28), "startMonth" to JsonPrimitive(4), "endMonth" to JsonPrimitive(3))
        val people = PayrunSnapshotBuilder(engine, zone).people(listOf(ollie, pat), mapOf("inv-ollie" to ollieProfile), "orgA", "ada", april)!!
        assertEquals(s("paye"), people[0]["employmentType"])
        assertEquals(s("self_employed"), people[0]["employmentTypeTransitionFrom"])
        assertEquals(s("2026-12-01T00:00:00Z"), people[0]["employmentTypeEffectiveAt"])
        // The profile went over the users row's own pay fields, in the stored shape.
        assertEquals(
            obj("employmentType" to s("self_employed"), "employmentTypeTransitionFrom" to JsonNull, "employmentTypeEffectiveAt" to JsonNull),
            engine.argsOf("overlayPayProfile")[0],
        )
        // The laid-over row is read back with the organisation's leave defaults, as iOS (known issue #119).
        assertEquals(obj("timeZone" to s(zone), "annualLeaveDefaults" to april), engine.argsOf("parseUserDocument")[2])
        // Pat has no profile: his users row stands.
        assertEquals(s("paye"), people[1]["employmentType"])
        assertEquals(1, engine.calls.count { it.first == "overlayPayProfile" })
    }

    @Test fun rowsAskForThePeriodAndNameTheSheetEachTimesheetCellOpens() = runTest {
        val engine = Canned(rules)
        val builder = PayrunSnapshotBuilder(engine, zone)
        val input = obj("roster" to JsonArray(emptyList()))
        val rows = builder.rows(input, PayrunPeriod("paymentRun", "2026-12-07", "2026-12-13", "Payment run: Mon 7 Dec – Sun 13 Dec"))!!
        assertEquals(obj("start" to s("2026-12-07"), "end" to s("2026-12-13")), engine.argsOf("payrunSnapshotRows")[0].jsonObject["period"])
        assertEquals(listOf("Ollie Op", "Pat Paye"), rows.map { it.row.name })
        // No stored sheet named: the pay run's sheet id (`timesheetDocumentId` of the link's person and start).
        assertEquals("timesheet_ollie_1796601600", rows[0].timesheetDocumentId)
        assertEquals(JsonArray(listOf(s("ollie"), s("2026-12-07"), s(zone))), engine.argsOf("timesheetDocumentId"))
        // A red cell has no link and opens nothing.
        assertNull(rows[1].row.timesheet.link)
        assertNull(rows[1].timesheetDocumentId)
        assertEquals("Self-employed at the start of the period", rows[1].row.employmentNote)
        assertEquals("warn", rows[1].row.priceWork.tone)
    }

    @Test fun aStoredSheetTheCellNamesIsOpenedAsNamed() = runTest {
        val named = rules + ("payrunSnapshotRows" to { _ ->
            JsonArray(listOf(snapshotRows("2026-11-30", "2026-12-06")[0].jsonObject.let { row ->
                val cells = row["cells"]!!.jsonObject
                JsonObject(row + ("cells" to JsonObject(cells + ("timesheet" to cell("signed", "Signed", "good", link("timesheet", "mine", "ada", "2026-11-30", "2026-12-06", "timesheet_ollie_1795996800_rev1"))))))
            }))
        })
        val engine = Canned(named)
        val rows = PayrunSnapshotBuilder(engine, zone).rows(obj(), PayrunPeriod("custom", "2026-11-30", "2026-12-06", "Custom"))!!
        assertEquals("timesheet_ollie_1795996800_rev1", rows.single().timesheetDocumentId)
        assertTrue(rows.single().row.timesheet.link!!.opensOwnPage)
        assertTrue(engine.calls.none { it.first == "timesheetDocumentId" })
    }

    /** Known issue #1494: the cell names no sheet that ends on another day than the pay run; an older build's is still the one to open. */
    @Test fun aSheetAnOlderBuildFiledUnderAnotherIdIsOpenedNotANewOne() = runTest {
        val finds = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "timesheetVersionsForPeriod" to { a -> JsonArray((a[0] as JsonArray).map { JsonArray(listOf(it)) }) },
            "timesheetLatestVersion" to { a -> a[0].jsonArray[0].jsonObject.let { obj("documentId" to it["documentId"]!!, "baseDocumentId" to it["documentId"]!!, "data" to it["data"]!!) } },
            "timesheetSheetHasActivity" to { a -> JsonPrimitive("operativeSignedAt" in a[0].jsonObject) },
            "pickTimesheetRowForPeriod" to { a -> JsonPrimitive((a[0] as JsonArray).indexOfFirst { it.jsonObject["hasActivity"] == JsonPrimitive(true) }) },
        )
        fun sheet(id: String, person: String = "ollie", start: String = "2026-12-07") = obj("documentId" to s(id), "userId" to s(person), "startDayKey" to s(start), "endDayKey" to s("2026-12-20"))
        val signed = "operativeSignedAt" to JsonPrimitive(1)
        val held = listOf(doc("timesheet_old_empty"), doc("timesheet_old", signed), doc("timesheet_pat", signed), doc("timesheet_before", signed))
        val input = obj(
            "roster" to JsonArray(emptyList()),
            "sheets" to JsonArray(listOf(sheet("timesheet_old_empty"), sheet("timesheet_old"), sheet("timesheet_pat", person = "pat"), sheet("timesheet_before", start = "2026-11-30"))),
        )
        val period = PayrunPeriod("paymentRun", "2026-12-07", "2026-12-13", "Payment run")
        suspend fun opens(rules: Map<String, (JsonArray) -> JsonElement>, held: List<StoredDocument>, from: JsonObject = input) =
            PayrunSnapshotBuilder(Canned(rules), zone).rows(from, period, held = held)?.first()?.timesheetDocumentId
        assertEquals("timesheet_old", opens(finds, held))
        val todays = "timesheet_ollie_1796601600"
        assertEquals("nothing of theirs from that day", todays, opens(finds, held.takeLast(2)))
        assertEquals("today's id goes first", todays, opens(finds, held + doc(todays), obj("roster" to JsonArray(emptyList()), "sheets" to JsonArray(input["sheets"]!!.jsonArray + sheet(todays)))))
        for (missing in listOf("timesheetVersionsForPeriod", "timesheetSheetHasActivity", "pickTimesheetRowForPeriod")) assertNull(missing, opens(finds - missing, held))
    }

    /**
     * 1.201.0: the person's own row, whose cell names no sheet: the one filed under an earlier login opens, never an empty one to
     * sign. Fails without the fix: only the id they use now was looked under.
     */
    @Test fun theirOwnRowOpensTheSheetFiledUnderAnEarlierLogin() = runTest {
        val roster = JsonArray(listOf(obj("id" to s("ada"), "formerUserIds" to JsonArray(listOf(s("inv-ada")))), obj("id" to s("pat"))))
        val finds = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "payrunSnapshotRows" to { _ ->
                JsonArray(listOf(snapshotRows("2026-12-07", "2026-12-13")[0].jsonObject.let { row ->
                    JsonObject(row + mapOf("personId" to s("ada"), "cells" to JsonObject(row["cells"]!!.jsonObject + ("timesheet" to cell("notStarted", "Not signed", "warn", link("timesheet", "mine", "ada", "2026-12-07", "2026-12-13"))))))
                }))
            },
            "personIdSet" to { a -> JsonArray(listOf(a[0].jsonObject["id"]!!) + (a[0].jsonObject["formerUserIds"] as? JsonArray).orEmpty()) },
            "timesheetVersionsForPeriod" to { a -> JsonArray((a[0] as JsonArray).map { JsonArray(listOf(it)) }) },
            "timesheetLatestVersion" to { a -> a[0].jsonArray[0].jsonObject.let { obj("documentId" to it["documentId"]!!, "baseDocumentId" to it["documentId"]!!, "data" to it["data"]!!) } },
            "timesheetSheetHasActivity" to { a -> JsonPrimitive("operativeSignedAt" in a[0].jsonObject) },
            "pickTimesheetRowForPeriod" to { JsonPrimitive(0) },
        )
        fun sheet(id: String, person: String) = obj("documentId" to s(id), "userId" to s(person), "startDayKey" to s("2026-12-07"), "endDayKey" to s("2026-12-20"))
        val held = listOf(doc("timesheet_inv-ada", "operativeSignedAt" to JsonPrimitive(1)), doc("timesheet_gone", "operativeSignedAt" to JsonPrimitive(1)), doc("timesheet_pat"))
        suspend fun opens(rules: Map<String, (JsonArray) -> JsonElement>, vararg sheets: JsonObject): Pair<String?, Int> {
            val engine = Canned(rules)
            val rows = PayrunSnapshotBuilder(engine, zone).rows(obj("roster" to roster, "sheets" to JsonArray(sheets.toList())), PayrunPeriod("paymentRun", "2026-12-07", "2026-12-13", "Payment run"), held = held)
            assertTrue(rows == null || rows.single().row.timesheet.link!!.opensOwnPage)
            return rows?.single()?.timesheetDocumentId to engine.calls.count { it.first == "personIdSet" }
        }
        assertEquals("timesheet_inv-ada" to 1, opens(finds, sheet("timesheet_inv-ada", "inv-ada"), sheet("timesheet_pat", "pat")))
        assertEquals("somebody else's never", "timesheet_ada_1796601600" to 1, opens(finds, sheet("timesheet_gone", "gone")))
        assertEquals("nothing of that day: nobody's ids are asked for", "timesheet_ada_1796601600" to 0, opens(finds))
        assertNull("no answer is never an empty sheet", opens(finds - "personIdSet", sheet("timesheet_inv-ada", "inv-ada")).first)
    }

    @Test fun theOrganisationIsReadWithItsParsedInvoicingAndPayePayday() {
        val builder = PayrunSnapshotBuilder(Canned(rules), zone)
        val stored = obj(
            "name" to s("Acme"), "overtime" to obj("multiplier" to JsonPrimitive(1.5)),
            "invoicing" to obj("paymentRunMode" to s("recurring_timeframe"), "payePayday" to JsonPrimitive(25), "payePaydayHistory" to JsonArray(emptyList()), "noteToUsers" to s("x")),
        )
        val parsed = obj("paymentRunMode" to s("recurring_timeframe"), "recurringRunStartDay" to s("monday"))
        val org = builder.organization(stored, parsed)
        assertEquals(s("Acme"), org["name"])
        assertEquals(stored["overtime"], org["overtime"])
        assertEquals(
            obj("paymentRunMode" to s("recurring_timeframe"), "recurringRunStartDay" to s("monday"), "payePayday" to JsonPrimitive(25), "payePaydayHistory" to JsonArray(emptyList())),
            org["invoicing"],
        )
    }

    @Test fun withoutARulebookAnswerThereIsNoSnapshot() = runTest {
        val period = PayrunPeriod("paye", "2026-11-26", "2026-12-25", "PAYE payrun")
        assertNull(PayrunSnapshotBuilder(Canned(rules - "rosterPeople"), zone).people(listOf(ollie), null, "orgA", "ada", null))
        assertNull(PayrunSnapshotBuilder(Canned(rules - "isOrganizationSuperAdmin"), zone).people(listOf(ollie), null, "orgA", "ada", null))
        assertNull(PayrunSnapshotBuilder(Canned(rules - "overlayPayProfile"), zone).people(listOf(ollie), mapOf("ollie" to ollieProfile), "orgA", "ada", null))
        assertNull(PayrunSnapshotBuilder(Canned(rules - "payrunSnapshotRows"), zone).rows(obj(), period))
        assertNull(PayrunSnapshotBuilder(Canned(rules - "timesheetDocumentId"), zone).rows(obj(), period))
        val people = PayrunSnapshotBuilder(Canned(rules), zone).people(listOf(ollie), null, "orgA", "ada", null)!!
        for (missing in listOf("parseOvertimeReportDocument", "parsePayeClaimReportDocument", "dayKeyInOrganizationZone")) {
            assertNull(missing, PayrunSnapshotBuilder(Canned(rules - missing), zone).input(obj(), people, null, emptyList(), emptyList(), stored, labour, site, jobs, operatives, "orgA"))
        }
    }

    @Test fun noViewerGivesNoLinksAsNull() = runTest {
        val builder = PayrunSnapshotBuilder(Canned(rules), zone)
        val people = builder.people(listOf(ollie), null, "orgA", "ada", null)!!
        val input = builder.input(obj(), people, null, emptyList(), emptyList(), stored, emptyList(), emptyList(), emptyList(), emptyList(), "orgA")!!
        assertEquals(JsonNull, input["viewer"])
        assertEquals(JsonArray(emptyList()), input["bookings"])
    }
}
