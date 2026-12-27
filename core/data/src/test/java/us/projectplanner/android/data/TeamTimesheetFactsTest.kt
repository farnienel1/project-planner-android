package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * What [TeamTimesheetFacts] asks the rulebook for the rows of User timesheets, and when it asks nothing. The rules answer
 * here from their input; the real ones are asked in `PayDataTest` and `TeamTimesheetRulesTest` on the emulator.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TeamTimesheetFactsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun s(text: String) = JsonPrimitive(text)
    private fun JsonElement.word(name: String) = jsonObject[name]?.jsonPrimitive?.content

    private val asked = mutableListOf<Pair<String, JsonObject>>()
    private fun seen(name: String, answer: (JsonObject) -> JsonElement): Pair<String, (JsonArray) -> JsonElement> =
        name to { a -> asked += name to a[0].jsonObject; answer(a[0].jsonObject) }

    private val rules: Map<String, (JsonArray) -> JsonElement> = figureDateAnswers + mapOf<String, (JsonArray) -> JsonElement>(
        *otherCompanyAnswers,
        "TIMESHEET_CHANGE_SCAN_RUNS" to { JsonPrimitive(2) },
        "timesheetPaymentRunPeriodsFromWindow" to { a ->
            assertEquals("the run before the current one", 1, a[0].jsonObject.getValue("lookbackCount").jsonPrimitive.content.toInt())
            Json.parseToJsonElement("""[{"startDayKey":"2026-12-07","endDayKey":"2026-12-13"},{"startDayKey":"2026-11-30","endDayKey":"2026-12-06"}]""")
        },
        "dayKeyInOrganizationZone" to { a -> s(a[0].jsonPrimitive.content.take(10)) },
        "rosterPeople" to { a -> JsonObject(mapOf("people" to a[0], "userIdAliases" to json("{}"))) },
        "isOrganizationSuperAdmin" to { JsonPrimitive(false) },
        "parseUserDocument" to { a -> JsonObject(mapOf("id" to a[0]) + readEmploymentChange(a[1].jsonObject)) },
        "overlayPayProfile" to { a -> if (a[1] is JsonNull) a[0] else JsonObject(a[0].jsonObject + a[1].jsonObject.getValue("fields").jsonObject) },
        "parsePayrollTimePolicyState" to { json("""{"policy":1}""") },
        "parsePayrunSnapshotSheet" to { a -> JsonObject(mapOf("documentId" to a[0], "userId" to (a[1].jsonObject["userId"] ?: JsonNull))) },
        seen("payrunSnapshotBookingChanges") { input ->
            JsonObject(mapOf(
                "sheets" to JsonArray(input.getValue("sheets").jsonArray.map { sheet ->
                    if (sheet.word("documentId") == "same") sheet else JsonObject(sheet.jsonObject + ("bookingsChange" to json("""{"changed":true}""")))
                }),
                "unreadPersonIds" to JsonArray(emptyList()), "unread" to JsonArray(emptyList()),
            ))
        },
        "overtimePersonIds" to { a -> val id = a[0].jsonObject.getValue("person").word("id")!!; JsonArray(listOf(s(id), s("op-$id"))) },
        seen("timesheetPayrollLines") { input ->
            if (input.getValue("person").word("id") == "bad") json("""{"lines":[],"calculationFailed":true}""")
            else JsonObject(mapOf("lines" to input.getValue("bookings"), "calculationFailed" to JsonPrimitive(false)))
        },
        "timesheetLoadedSheet" to { a -> JsonObject(a[0].jsonObject + ("read" to a[1].jsonObject.getValue("includeSignatures"))) },
        "timesheetEntryFingerprintMap" to { a -> JsonObject(a[0].jsonArray.associate { it.word("id")!! to s("fp") }) },
        "timesheetDaysForPerson" to { a -> JsonArray(listOf(a[1].jsonObject.getValue("startDayKey"))) },
        seen("timesheetTotals") { input -> JsonObject(mapOf("hours" to JsonPrimitive(8 * input.getValue("payrollLines").jsonArray.size))) },
        "timesheetRowFigures" to { a -> JsonObject(mapOf("lineText" to s("Hrs ${a[0].word("hours")} in ${a[1].word("currency")}"))) },
    )

    private val users = listOf(json("""{"id":"ollie","email":"ollie@example.test","employmentType":"self_employed"}"""), json("""{"id":"bad","email":"bad@example.test"}"""))
    private val base = PayData.Base(
        nowIso = "2026-12-08T10:00:00Z", today = "2026-12-08", organization = json("{}"), organizationLoaded = true, currency = "GBP", invoicing = json("{}"),
        run = PayRun("2026-12-07", "2026-12-13", "7 – 13 Dec"), role = json("{}"), timesheetViewer = json("{}"), users = users, members = users,
        operatives = emptyList(), bookingPlan = emptyList(), offline = false,
    )
    private val labour = listOf(
        json("""{"id":"b1","operativeId":"OLLIE","projectId":"job-1","dateMs":1}"""),
        json("""{"id":"b2","operativeId":" op-ollie ","projectId":"job-1"}"""),
        json("""{"id":"b3","operativeId":"somebody","projectId":"job-2"}"""),
    )
    private val live = TeamBookings.Ready(
        labour, emptyList(), listOf(json("""{"id":"job-1","jobNumber":"J-1"}"""), json("""{"id":"job-2"}""")), users, profiles = null, from = "2026-11-30", answered = true,
    )
    private fun sheet(id: String, start: String, person: String = "ollie") =
        TeamSheet(id, json("""{"userId":"$person","expenseEntries":[{"id":"e1"}],"operativeSignatureImageBase64":"x"}"""), start, start, person)

    private class Nothing : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = flowOf(PlannedRows(emptyList(), false, 0))
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(emptyList(), false, 0))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(emptyList(), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(PlannedRows(emptyList(), false, 0))
    }

    private val session = Session("mia", "mia@example.test", "orgA", "Acme", "Europe/London", "manager", json("""{"id":"mia"}"""), json("{}"))
    private fun TestScope.facts(rules: Map<String, (JsonArray) -> JsonElement> = this@TeamTimesheetFactsTest.rules, pay: PlannedListener = Nothing()): TeamTimesheetFacts =
        facts(CannedEngine(rules), pay)
    private fun TestScope.facts(engine: CannedEngine, pay: PlannedListener = Nothing()): TeamTimesheetFacts {
        return TeamTimesheetFacts(engine, OrganizationData(engine, Nothing(), session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1796724000000L }), session, pay)
    }

    @Test fun onlyTheRecentPayRunsAreCheckedForBookingChanges() = runTest(UnconfinedTestDispatcher()) {
        val facts = facts()
        val from = facts.scanFrom(base)!!
        assertEquals("2026-11-30", from)
        val changes = facts.changes(base, live.copy(from = ""), listOf(sheet("moved", "2026-12-07"), sheet("same", "2026-11-30"), sheet("old", "2026-11-23")), from)
        assertEquals(setOf("moved"), changes!!.keys)
        val input = asked.single().second
        assertEquals("the older run is not asked about", listOf("moved", "same"), input.getValue("sheets").jsonArray.map { it.word("documentId") })
        assertEquals("the same six runs on every screen, however much is loaded", "2026-11-30", input.word("bookingsLoadedFrom"))
        assertEquals("a list compares no pay", JsonNull, input["payRateHistory"])
        facts.changes(base, live.copy(from = "2026-12-05"), listOf(sheet("moved", "2026-12-07")), from)
        assertEquals("only what is loaded can say so", "2026-12-05", asked.last().second.word("bookingsLoadedFrom"))
    }

    @Test fun thePhonesOwnCopyOfTheBookingsSaysNothingChanged() = runTest(UnconfinedTestDispatcher()) {
        assertEquals(emptyMap<String, JsonObject>(), facts().changes(base, live.copy(answered = false), listOf(sheet("moved", "2026-12-07")), "2026-11-30"))
        assertTrue(asked.isEmpty())
    }

    /** Offline, or before the server answers, the phone may hold only some of the bookings: no figure, never "Hrs 0". */
    @Test fun noFiguresFromThePhonesOwnCopyOfTheBookings() = runTest(UnconfinedTestDispatcher()) {
        assertEquals(emptyMap<String, String>(), facts().figures(base, live.copy(labour = emptyList(), answered = false), listOf(sheet("a", "2026-11-30")), "GBP"))
        assertTrue("nothing is worked out from it", asked.isEmpty())
    }

    @Test fun aRowsFiguresAreItsPersonsBookingsDecided() = runTest(UnconfinedTestDispatcher()) {
        val sheets = listOf(sheet("a", "2026-11-30"), sheet("not-loaded", "2026-11-23"), sheet("gone", "2026-12-07", "nobody"), sheet("failed", "2026-12-07", "bad"))
        assertEquals("a run the bookings do not reach, somebody unknown and a failed sum have none", mapOf("a" to "Hrs 16 in GBP"), facts().figures(base, live, sheets, "GBP"))
        val lines = asked.first { it.first == "timesheetPayrollLines" }.second
        assertEquals("under every id they go by, in any letter case", listOf("b1", "b2"), lines.getValue("bookings").jsonArray.map { it.word("id") })
        assertEquals("1", lines.getValue("bookings").jsonArray[0].word("date"))
        assertEquals(listOf("job-1"), lines.getValue("jobs").jsonArray.map { it.word("id") })
        val totals = asked.single { it.first == "timesheetTotals" }.second
        assertEquals("decided", totals.word("extrasMode"))
        assertEquals("""["2026-11-30"]""", totals["timesheetDays"].toString())
        assertEquals("""{"e1":"fp"}""", totals["entryFingerprints"].toString())
        assertEquals("a list needs no signature pictures", "false", totals.getValue("sheet").word("read"))
    }

    /** Known issue #1761. Failed before: every person was asked about by themselves, each time with the whole roster and all operatives. */
    @Test fun everybodysIdsAreAskedForInOneTrip() = runTest(UnconfinedTestDispatcher()) {
        val people = List(5) { json("""{"id":"p$it","email":"p$it@example.test"}""") }
        val everybody = live.copy(people = people, labour = people.map { json("""{"id":"b-${it.word("id")}","operativeId":"op-${it.word("id")}"}""") })
        val sheets = people.map { sheet("s-${it.word("id")}", "2026-12-07", it.word("id")!!) } + sheet("s-again", "2026-11-30", "p0")
        val engine = CannedEngine(rules)
        assertEquals("each their own booking, under the id it is filed under", sheets.associate { it.documentId to "Hrs 8 in GBP" }, facts(engine).figures(base, everybody, sheets, "GBP"))
        assertEquals(listOf(List(5) { "overtimePersonIds" }), engine.trips.filter { "overtimePersonIds" in it })
        val silent = CannedEngine(rules) { asked, args -> asked == "overtimePersonIds" && args[0].jsonObject.getValue("person").word("id") == "p3" }
        assertNull("one person without an answer: no figures, as before", facts(silent).figures(base, everybody, sheets, "GBP"))
    }

    /** 1.190.0: a sheet with a day no calendar has, and somebody whose pay type is not known, have no figures; nor is their change asked about. */
    @Test fun whatHasNoReadableDayHasNoFigures() = runTest(UnconfinedTestDispatcher()) {
        val odd = facts(rules + ("timesheetLoadedSheet" to { a: JsonArray -> JsonObject(a[0].jsonObject + ("datesUnread" to JsonPrimitive(true))) }))
        assertEquals(emptyMap<String, String>(), odd.figures(base, live, listOf(sheet("a", "2026-11-30")), "GBP"))
        val unread = live.copy(payUnread = setOf("ollie"))
        asked.clear()
        assertEquals(emptyMap<String, String>(), facts().figures(base, unread, listOf(sheet("a", "2026-11-30")), "GBP"))
        assertEquals(emptyMap<String, JsonObject>(), facts().changes(base, unread, listOf(sheet("moved", "2026-12-07")), "2026-11-30"))
        assertTrue("nothing is worked out from it", asked.isEmpty())
    }

    /** Whoever this viewer was given no pay for: nothing is asked about their sheets, and everybody else's are as always. */
    @Test fun nothingIsWorkedOutForSomebodyWhosePayWasNotGiven() = runTest(UnconfinedTestDispatcher()) {
        val sheets = listOf(sheet("a", "2026-12-07"), sheet("b", "2026-12-07", "pat"))
        val pat = json("""{"id":"pat","email":"pat@example.test"}""")
        val unread = live.copy(people = users + pat, payUnread = setOf("ollie"))
        assertEquals(setOf("b"), facts().changes(base, unread, sheets, "2026-11-30")!!.keys)
        assertEquals(setOf("b"), facts().figures(base, unread, sheets, "GBP")!!.keys)
        assertEquals(listOf("b"), asked.first { it.first == "payrunSnapshotBookingChanges" }.second.getValue("sheets").jsonArray.map { it.word("documentId") })
        assertEquals(listOf("pat"), asked.filter { it.first == "timesheetPayrollLines" }.map { it.second.getValue("person").word("id") })
    }

    @Test fun noAnswerIsNeverAnEmptyList() = runTest(UnconfinedTestDispatcher()) {
        assertNull(facts(rules - "timesheetRowFigures").figures(base, live, listOf(sheet("a", "2026-11-30")), "GBP"))
        assertNull(facts(rules - "payrunSnapshotBookingChanges").changes(base, live, listOf(sheet("a", "2026-11-30")), "2026-11-30"))
        assertNull(facts(rules - "TIMESHEET_CHANGE_SCAN_RUNS").scanFrom(base))
    }

    /** With private pay on the users row holds no pay type: the queue is asked with the profile's, or a PAYE person is listed. */
    @Test fun thePayProfileSaysWhoIsPaye() = runTest(UnconfinedTestDispatcher()) {
        val members = listOf(json("""{"id":"ollie","timesheetSelfSigned":false}"""), json("""{"id":"new"}"""))
        assertEquals("private pay off: as they are", members, live.withEmployment(members))
        val on = live.copy(people = listOf(json("""{"id":"ollie","employmentType":"paye","employmentTypeTransitionFrom":null,"email":"x"}""")), profiles = emptyMap())
        assertEquals(listOf(json("""{"id":"ollie","timesheetSelfSigned":false,"employmentType":"paye","employmentTypeTransitionFrom":null}"""), members[1]), on.withEmployment(members))
    }

    @Test fun unreadPayOrBookingsWaitAndAreNeverReadAsNone() = runTest(UnconfinedTestDispatcher()) {
        val facts = facts(rules + mapOf(
            "bookingLoadStart" to { json("""{"startDayKey":null,"reload":false}""") },
            "bookingQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"bookings"}]}""") },
        ))
        assertEquals(TeamBookings.Waiting(failed = false), facts.reads(base, MutableStateFlow(RosterPayProfiles.Loading)).first())
    }

    /** What the company's bookings and jobs, none of them here, ask on their way in. */
    private val listRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        cannedWorkDocuments,
        "securitySwitchOn" to { JsonPrimitive(false) },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "MEMBER_NAMES_COLLECTION" to { s("memberNames") },
        "MEMBER_LINE_MANAGERS_COLLECTION" to { s("memberLineManagers") },
        "addCalendarDayKeys" to { s("2026-12-10") },
        "organizationDayStartMs" to { JsonPrimitive(1_796_774_400_000) },
        "taskViewerRole" to { json("{}") },
        "effectivePermissions" to { json("{}") },
        "personIdSet" to { strings("mia") },
        "bookingIdsForAccount" to { strings("mia") },
        "ownReadIdsForAccount" to { strings("mia") },
        "formerLoginReadIds" to { JsonArray(emptyList()) },
        "bookingLoadStart" to { json("""{"startDayKey":null,"reload":false}""") },
        "bookingQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"bookings"}]}""") },
        "jobQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"projects"},{"kind":"all","collection":"smallWorks"}]}""") },
        "personPayProfileIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id"))) },
        "personPayProfile" to { a -> a[1].jsonArray.firstOrNull { it.word("subjectId") == a[0].word("id") } ?: JsonNull },
        "payProfilePath" to { a -> s("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        "parsePayProfileDocument" to { a -> JsonObject(mapOf("subjectId" to a[0], "fields" to a[1])) },
    )

    /** Web `payProfilesStatusFor`: while the pay is still coming, and when that whole read failed, nothing is worked out for anybody. */
    @Test fun nobodyHasFiguresUntilThePayIsRead() = runTest(UnconfinedTestDispatcher()) {
        val listener = object : PlannedListener by Nothing() {}
        val pay = MutableStateFlow<RosterPayProfiles>(RosterPayProfiles.SwitchLoading)
        val seen = mutableListOf<TeamBookings>()
        backgroundScope.launch { facts(rules + listRules, listener).reads(base, pay).collect { seen += it } }
        assertEquals("before anything is read", TeamBookings.Waiting(failed = false), seen.first())
        val states = listOf(
            RosterPayProfiles.Off to true, RosterPayProfiles.SwitchLoading to false, RosterPayProfiles.Loading to false, RosterPayProfiles.Read(emptyMap()) to true,
            RosterPayProfiles.Unavailable(offline = true) to false, RosterPayProfiles.RulesUnavailable to false,
        )
        for ((state, known) in states) {
            pay.value = state
            runCurrent()
            assertEquals("$state", known, seen.last() is TeamBookings.Ready)
        }
    }

    /**
     * Private pay is off and Vi's own company is another one, so theirs is the only pay asked for (`kept`), and the read of it
     * failed among the others'. Failed before: nobody asked again, and their rows had no figures until the page was opened anew.
     */
    @Test fun aVisitorsFailedPayIsAskedForByItself() = runTest(UnconfinedTestDispatcher()) {
        val answer = MutableStateFlow(PlannedRows(emptyList(), fromCache = true, failedSources = 1))
        val paths = mutableListOf<String>()
        val listener = object : PlannedListener by Nothing() {
            override fun listenDocument(path: String): Flow<PlannedRows> = answer.also { paths += path }
        }
        val b = base.copy(users = users + json("""{"id":"vi","email":"vi@example.test"}"""))
        fun read(kept: Set<String>?, planned: Set<String> = emptySet()) = mutableListOf<TeamBookings>().also { seen ->
            backgroundScope.launch { facts(rules + listRules, listener).reads(b, MutableStateFlow(RosterPayProfiles.Read(emptyMap(), answered = emptySet(), kept = kept, planned = planned))).collect { seen += it } }
            runCurrent()
        }
        val seen = read(kept = setOf("vi"), planned = setOf("vi"))
        assertEquals(setOf("vi"), (seen.last() as TeamBookings.Ready).payUnread)
        answer.value = PlannedRows(listOf(StoredDocument("vi", json("""{"dayRate":150}"""))), fromCache = false, failedSources = 0)
        runCurrent()
        val ready = seen.last() as TeamBookings.Ready
        assertEquals(emptySet<String>(), ready.payUnread)
        assertEquals(setOf("vi"), ready.profiles!!.keys)
        assertEquals("nobody else is asked for", listOf("organizations/orgA/payProfiles/vi"), paths)

        paths.clear()
        assertEquals("private pay on: whom this viewer was not given", setOf("ollie", "bad", "vi"), (read(kept = null).last() as TeamBookings.Ready).payUnread)
        assertTrue(paths.isEmpty())
        // Vi is on nobody's plan here (somebody else is their line manager): their pay is not this viewer's to ask for.
        assertEquals(setOf("vi"), (read(kept = setOf("vi")).last() as TeamBookings.Ready).payUnread)
        assertTrue(paths.isEmpty())
    }
}
