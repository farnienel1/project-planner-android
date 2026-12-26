package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * What both lists of saved overtime reports, Past PAYE payruns and the range's page, read before they ask `overtimeReportCheck`
 * (RULEBOOK §25, 1.194.2). The check itself is a stand-in here that says how far the lists had come ([OvertimeCanned.howFarRead]);
 * what makes a report out of date is asked of the packed rulebook in `OvertimeSendReturnReportWrappersTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SavedReportCheckTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** What [rules] were asked about, by function. */
    private val asked = mutableMapOf<String, MutableList<JsonArray>>()
    private fun last(function: String) = asked.getValue(function).last()

    private val report = """{"rangeStart":"$START","rangeEnd":"$END"}"""
    private val rules = OwnPayTypeTest().rules + mapOf<String, (JsonArray) -> JsonElement>(
        "parseOvertimeReportDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "bookingQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"bookings"},{"kind":"all","collection":"managerSiteBookings"}]}""") },
        "parseBookingDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "overtimePersonIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("person").jsonObject.getValue("id"), JsonPrimitive("old-row"))) },
        "overtimeReportCheck" to { a -> asked.getOrPut("overtimeReportCheck", ::mutableListOf) += a; OvertimeCanned.howFarRead(a) },
        "overtimeReportRows" to { a -> asked.getOrPut("overtimeReportRows", ::mutableListOf) += a; json("""{"rows":[],"totalValue":"2.5h","generated":"8 Dec 2026, 10:00 by Pia"}""") },
    )

    /** Every list answered by the server at once, until a test says otherwise; null: nothing answers. */
    private inner class Lists : PlannedListener {
        val queries = mutableListOf<PlannedQuery>()
        private val flows = mutableMapOf<String, MutableStateFlow<PlannedRows?>>()
        fun list(name: String) = flows.getOrPut(name) { MutableStateFlow(server()) }
        /** The lists asked for, but for the operatives rows every page reads. */
        val asked get() = queries.map { it.collection }.toSet() - "operatives"
        val organization = MutableStateFlow<PlannedRows?>(server("orgA" to """{"name":"Acme"}"""))
        val users = MutableStateFlow<PlannedRows?>(server(*listOf("mia", "pia", "sam").map { it to """{"email":"$it@example.test","employmentType":"paye"}""" }.toTypedArray()))

        init { list("overtimeReports").value = server("r1" to report) }

        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            this.queries += queries
            return list(queries.first().collection).filterNotNull()
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = users.filterNotNull()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = organization.filterNotNull()
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(server())
    }

    private fun server(vararg docs: Pair<String, String>) = PlannedRows(docs.map { (id, text) -> StoredDocument(id, json(text)) }, fromCache = false, failedSources = 0)
    private fun phonesCopy(vararg docs: Pair<String, String>) = PlannedRows(server(*docs).documents, fromCache = true, failedSources = 0)
    private val refused = PlannedRows(emptyList(), fromCache = true, failedSources = 1)

    /** What the two pages of [person] say of their saved reports, as they stand. */
    private class Seen {
        var past: PayLoad<SavedReports<OvertimeReportItem>> = PayLoad.Loading
        var range: PayLoad<OvertimePage> = PayLoad.Loading
        val everPast = mutableSetOf<OvertimeReportCheck>()
        val pastChecks get() = (past as? PayLoad.Ready)?.value?.items?.map { it.check }
        val rangeChecks get() = (range as? PayLoad.Ready)?.value?.reports?.map { it.check }
        val both get() = listOf(pastChecks, rangeChecks)
    }

    private fun TestScope.open(uid: String, person: String, lists: Lists, rules: Map<String, (JsonArray) -> JsonElement> = this@SavedReportCheckTest.rules, past: Boolean = true, range: Boolean = true): Seen {
        val engine = CannedEngine(rules)
        val raw = json("""{"email":"$uid@example.test","employmentType":"paye"}""")
        val session = Session(uid, "$uid@example.test", "orgA", "Acme", "Europe/London", "operative", JsonObject(raw + ("id" to JsonPrimitive(uid))), raw)
        val now = { 1796724000000L }
        val org = OrganizationData(engine, lists, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = now)
        val config = flowOf(PlatformConfigSnapshot(json("""{"privatePay":false}"""), fromCache = false, failed = false))
        val pay = PayData(engine, org, lists, session, backgroundScope, nowMs = now, platformConfig = config)
        val seen = Seen()
        if (past) backgroundScope.launch { pay.overtimeReports(person).collect { seen.past = it; seen.everPast += seen.pastChecks.orEmpty() } }
        if (range) backgroundScope.launch { OvertimeWork(engine, pay, org, lists, session, now).page(person, START, END).collect { seen.range = it } }
        // The range's page waits five seconds for a list the phone has nothing of, as every page does.
        advanceTimeBy(6_000)
        return seen
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { body() }
    private fun both(check: OvertimeReportCheck) = listOf(listOf(check), listOf(check))

    // MARK: - How far each list has come

    /** Every list the check is made of: nothing is said until the server has answered, the phone's own copy is no answer, and a list that fails leaves it unread. */
    @Test fun nothingIsSaidUntilTheServerHasAnsweredEveryList() = test {
        for (name in listOf("bookings", "managerSiteBookings", "overtimeRequests", "overtimeReviews")) {
            val lists = Lists().apply { list(name).value = phonesCopy() }
            val seen = open("pia", "pia", lists)
            assertEquals("$name: the phone's copy", both(OvertimeReportCheck.Checking), seen.both)
            lists.list(name).value = server()
            advanceTimeBy(100)
            assertEquals("$name: answered", both(OvertimeReportCheck.UpToDate), seen.both)
            lists.list(name).value = refused
            advanceTimeBy(100)
            assertEquals("$name: not read", both(OvertimeReportCheck.Unread), seen.both)
        }
    }

    /** The people tell the ids a person goes by, and the company document the working hours: their stored copies are no answer either. */
    @Test fun thePeopleAndTheWorkingHoursMustBeTheServersToo() = test {
        val people = Lists()
        val everybody = people.users.value!!
        people.users.value = PlannedRows(everybody.documents, fromCache = true, failedSources = 0)
        val first = open("pia", "pia", people)
        assertEquals(both(OvertimeReportCheck.Checking), first.both)
        people.users.value = everybody
        advanceTimeBy(100)
        assertEquals(both(OvertimeReportCheck.UpToDate), first.both)

        val company = Lists().apply { organization.value = phonesCopy("orgA" to """{"name":"Acme"}""") }
        val second = open("pia", "pia", company)
        assertEquals(both(OvertimeReportCheck.Checking), second.both)
        company.organization.value = server("orgA" to """{"name":"Acme"}""")
        advanceTimeBy(100)
        assertEquals(both(OvertimeReportCheck.UpToDate), second.both)
    }

    /** 10 seconds in all, whatever is asked for again meanwhile; an answer after that still counts. */
    @Test fun afterTenSecondsWhatHasNotAnsweredWasNotRead() = test {
        val lists = Lists().apply { list("overtimeReviews").value = phonesCopy() }
        val seen = open("pia", "pia", lists)
        // The company's settings change: the lists are asked for again, the ten seconds are not.
        lists.organization.value = server("orgA" to """{"name":"Acme","note":"changed"}""")
        advanceTimeBy(3_900)
        assertEquals("9.9 seconds", both(OvertimeReportCheck.Checking), seen.both)
        advanceTimeBy(200)
        assertEquals("10.1 seconds", both(OvertimeReportCheck.Unread), seen.both)
        lists.list("overtimeReviews").value = server()
        advanceTimeBy(100)
        assertEquals(both(OvertimeReportCheck.UpToDate), seen.both)
    }

    /** A page that was answered long ago reads the same lists again when the people change: no "not checked" comes and goes. */
    @Test fun readAgainTheServersLastAnswerStands() = test {
        val lists = Lists()
        val seen = open("pia", "pia", lists)
        advanceTimeBy(20_000)
        val before = seen.everPast.toSet()
        listOf("bookings", "overtimeReviews").forEach { lists.list(it).value = null }
        lists.users.value = server(*listOf("mia", "pia").map { it to """{"email":"$it@example.test","employmentType":"paye"}""" }.toTypedArray())
        advanceTimeBy(1_000)
        assertEquals(both(OvertimeReportCheck.UpToDate), seen.both)
        assertEquals(before, seen.everPast)
    }

    /** 1.190.0: a booking on a day no calendar has may belong to the report or not. */
    @Test fun aBookingOnNoCalendarDayMeansTheyWereNotRead() = test {
        val lists = Lists().apply { list("bookings").value = server("odd" to """{"operativeId":"pia","date":$ODD_DATE}""") }
        assertEquals(both(OvertimeReportCheck.Unread), open("pia", "pia", lists).both)
    }

    /** Somebody at operative level reads nobody else's site days: an operative has none; a manager's were not read. */
    @Test fun siteDaysThatMayNotBeReadCountOnlyAsNoneForAnOperative() = test {
        for ((operative, check) in listOf(true to OvertimeReportCheck.UpToDate, false to OvertimeReportCheck.Unread)) {
            val given = rules + mapOf<String, (JsonArray) -> JsonElement>(
                "bookingQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"bookings"}]}""") },
                "taskViewerRole" to { json("""{"isOperativeMode":$operative}""") },
            )
            val lists = Lists()
            assertEquals(both(check), open("mia", "pia", lists, given).both)
            assertFalse(lists.queries.any { it.collection == "managerSiteBookings" })
        }
    }

    // MARK: - What the check and the PDF are given

    @Test fun theCheckIsAskedAboutThatReportAndItsPerson() = test {
        for (past in listOf(true, false)) {
            asked.clear()
            val lists = Lists()
            open("pia", "pia", lists, past = past, range = !past)
            val input = last("overtimeReportCheck")[0].jsonObject
            assertEquals("r1", input.getValue("report").jsonObject.getValue("id").jsonPrimitive.content)
            assertEquals(listOf("pia", "old-row"), input.getValue("personIds").jsonArray.map { it.jsonPrimitive.content })
            assertEquals(json("""{"name":"Acme"}"""), input["organization"])
            assertEquals(JsonPrimitive("Europe/London"), input["timeZone"])
            // One query per id the person goes by.
            for ((name, field) in listOf("bookings" to "operativeId", "managerSiteBookings" to "userId")) {
                val values = lists.queries.filterIsInstance<PlannedQuery.Where>().filter { it.collection == name && it.field == field }.map { it.values }
                assertEquals("$name past=$past", listOf(listOf("pia"), listOf("old-row")), values)
            }
            val options = last("overtimeReportRows")[1].jsonObject
            assertEquals("the times are the working hours' that were read", json("""{"name":"Acme"}"""), options["organization"])
            assertFalse("up to date: no note", "outOfDate" in options)
        }
    }

    @Test fun anOutOfDateReportSaysSoOnItsPdf() = test {
        val seen = open("pia", "pia", Lists(), rules + ("overtimeReportCheck" to { JsonPrimitive("outOfDate") }))
        assertEquals(both(OvertimeReportCheck.OutOfDate), seen.both)
        assertEquals("Out of date", (seen.past as PayLoad.Ready).value.items.single().outOfDateLabel)
        assertTrue(asked.getValue("overtimeReportRows").all { it[1].jsonObject["outOfDate"] == JsonPrimitive(true) })
    }

    /** While the company document has not come there are no working hours, and an empty map would stand for the default ones. */
    @Test fun withoutTheWorkingHoursNoneAreGiven() = test {
        val lists = Lists().apply { organization.value = phonesCopy() }
        val seen = open("pia", "pia", lists)
        advanceTimeBy(20_000)
        assertEquals(listOf(OvertimeReportCheck.Unread), seen.pastChecks)
        assertEquals("the range's page shows no lines without them", PayLoad.RulesUnavailable, seen.range)
        assertEquals(setOf<JsonElement?>(JsonNull), asked.getValue("overtimeReportCheck").map { it[0].jsonObject["organization"] }.toSet())
        assertTrue(asked.getValue("overtimeReportRows").none { "organization" in it[1].jsonObject })
    }

    @Test fun noAnswerIsNoList() = test {
        for (answer in listOf<Map<String, (JsonArray) -> JsonElement>>(rules - "overtimeReportCheck", rules + ("overtimeReportCheck" to { JsonPrimitive("perhaps") }))) {
            val seen = open("pia", "pia", Lists(), answer)
            assertEquals(listOf(PayLoad.RulesUnavailable, PayLoad.RulesUnavailable), listOf(seen.past, seen.range))
        }
    }

    // MARK: - What is not read

    /** Past PAYE payruns has none of these lists of its own: with no saved report it asks for nothing more. */
    @Test fun withoutASavedReportNothingIsReadToCheckOne() = test {
        val lists = Lists().apply { list("overtimeReports").value = server() }
        val seen = open("pia", "pia", lists, range = false)
        assertEquals(emptyList<OvertimeReportCheck>(), seen.pastChecks)
        assertEquals(setOf("overtimeReports"), lists.asked)
        // One is made: now it is checked.
        lists.list("overtimeReports").value = server("r1" to report)
        advanceTimeBy(100)
        assertEquals(listOf(OvertimeReportCheck.UpToDate), seen.pastChecks)
    }

    /** Somebody the page does not show it to: no report, booking, request or mark of theirs is asked for. */
    @Test fun nothingIsReadForSomebodyWhoMayNotSeeIt() = test {
        val lists = Lists()
        val seen = open("sam", "pia", lists)
        assertEquals(emptyList<OvertimeReportCheck>(), seen.pastChecks)
        assertFalse((seen.range as PayLoad.Ready).value.visible)
        assertEquals(emptySet<String>(), lists.asked)
    }

    private companion object {
        const val START = "2026-10-26"
        const val END = "2026-11-25"
    }
}
