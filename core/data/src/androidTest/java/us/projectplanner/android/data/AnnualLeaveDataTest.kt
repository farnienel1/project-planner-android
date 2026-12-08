package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Annual leave from stored documents, through the readers and the leave rules (RULEBOOK §9), as the app runs them.
 * Today is Tuesday 8 December 2026 in London. Ollie (operative) reports to Mia (manager); Ada is the admin.
 */
@RunWith(AndroidJUnit4::class)
class AnnualLeaveDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun day(key: String) = Timestamp(Instant.parse("${key}T12:00:00Z").epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))
    private fun leave(id: String, user: String, start: String, end: String, status: String, slot: String = "FULL DAY") =
        doc(id, "userId" to user, "startDate" to day(start), "endDate" to day(end), "status" to status, "timeSlot" to slot)

    private fun stored(org: StoredDocument = doc("orgA", "name" to "Acme Build", "countryCode" to "GB")) = mapOf(
        "organization" to listOf(org),
        "users" to listOf(
            doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
            doc("mia", "organizationId" to "orgA", "email" to "mia@example.test", "role" to "manager", "firstName" to "Mia", "surname" to "Manager", "passwordSet" to true),
            doc("ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true, "assignedManagerUserIds" to listOf("mia")),
        ),
        "operatives" to emptyList(),
        "holidayBookings" to listOf(
            // Friday 11 to Tuesday 15 December: three working days (the weekend is not leave).
            leave("h-approved", "ollie", "2026-12-11", "2026-12-15", "Approved"),
            leave("h-pending", "ollie", "2026-12-18", "2026-12-18", "Pending", slot = "AM"),
            leave("h-rejected", "ollie", "2026-12-21", "2026-12-21", "Rejected"),
            leave("h-mia", "mia", "2026-12-22", "2026-12-22", "Approved"),
        ),
    )

    private class Listener(private val stored: Map<String, List<StoredDocument>>) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
    }

    private suspend fun state(
        uid: String,
        docs: Map<String, List<StoredDocument>> = stored(),
        monthOffset: Int = 0,
        nager: NagerDateSource = FakeNagerDate(),
    ): AnnualLeaveState.Ready {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
        val listener = Listener(docs)
        val scope = CoroutineScope(Dispatchers.Default)
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        // The leave switch on for this organisation, so an operative's own leave is read (`operativeOwnLeaveEnabled`).
        val config = MutableStateFlow<JsonObject?>(FirestoreJson.document(mapOf("operativeOwnLeaveOrganizationIds" to listOf("orgA"))))
        val org = OrganizationData(engine, listener, session, config, flowOf(emptyList()), scope, nowMs = now)
        val data = AnnualLeaveData(engine, org, listener, session, BankHolidays(engine, nager), config, scope, nowMs = now)
        val result = data.state(monthOffset).first { it !is AnnualLeaveState.Loading }
        assertTrue("got $result", result is AnnualLeaveState.Ready)
        return result as AnnualLeaveState.Ready
    }

    private fun kind(state: AnnualLeaveState.Ready, key: String) = state.dayKinds.getValue(key).text("kind")

    @Test fun myLeaveIsMineWithItsDays() = runTest(timeout = 120.seconds) {
        val s = state("ollie")
        assertEquals("2026-12-08", s.todayKey)
        assertEquals(listOf("h-approved", "h-pending", "h-rejected"), s.mine.map { it.record.text("id") })
        assertEquals(listOf(3.0, 0.5, 1.0), s.mine.map { it.days })
        assertEquals(listOf("approved", "pending", "rejected"), s.mine.map { it.record.text("status") })
    }

    @Test fun theCalendarIsTheRulebooksDayKinds() = runTest(timeout = 120.seconds) {
        val s = state("ollie")
        assertEquals("2026-12", s.monthKey)
        assertEquals(31, s.dayKinds.size)
        assertEquals("approvedFull", kind(s, "2026-12-11"))
        assertEquals("none", kind(s, "2026-12-12"))
        assertEquals("approvedFull", kind(s, "2026-12-14"))
        assertEquals("pendingHalf", kind(s, "2026-12-18"))
        assertEquals("none", kind(s, "2026-12-21"))
        // Mia's leave is not on Ollie's calendar.
        assertEquals("none", kind(s, "2026-12-22"))
    }

    @Test fun theMonthMovesFromTheOrganisationsToday() = runTest(timeout = 120.seconds) {
        val s = state("ollie", monthOffset = 2)
        assertEquals("2027-02", s.monthKey)
        assertEquals(28, s.dayKinds.size)
    }

    @Test fun theLeaveYearIsTheOrganisations() = runTest(timeout = 120.seconds) {
        assertEquals("2026-01-01" to "2026-12-31", state("ollie").let { it.yearStartKey to it.yearEndKey })
        val april = doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "settings" to mapOf("annualLeaveDefaults" to mapOf("daysPerYear" to 28, "startMonth" to 4, "endMonth" to 3)))
        assertEquals("2026-04-01" to "2027-03-31", state("ollie", stored(april)).let { it.yearStartKey to it.yearEndKey })
    }

    @Test fun anOperativeHasNoTeam() = runTest(timeout = 120.seconds) {
        val s = state("ollie")
        assertEquals(false, s.teamVisible)
        assertEquals(emptyList<JsonObject>(), s.teamPeople)
    }

    @Test fun aManagerSeesTheirTeamAndWhatWaits() = runTest(timeout = 120.seconds) {
        val s = state("mia")
        assertEquals(true, s.teamVisible)
        assertEquals(listOf("ollie"), s.teamPeople.map { it.text("id") })
        assertEquals(listOf("h-pending"), s.waiting.map { it.text("id") })
        assertEquals(listOf("h-mia"), s.mine.map { it.record.text("id") })
        assertEquals("Nobody reports to you yet. People you line-manage appear here.", s.teamEmptyMessage)
    }

    /** Review fix: with no organisation document (missing, refused, offline) the defaults apply; never a spinner. */
    @Test fun noOrganisationDocumentGivesTheDefaults() = runTest(timeout = 120.seconds) {
        val s = state("ollie", stored() + ("organization" to emptyList()))
        assertEquals("2026-01-01" to "2026-12-31", s.yearStartKey to s.yearEndKey)
    }

    /** Review fix: an operative with no account is on an admin's Team (iOS `candidateRows`), not a manager's. */
    @Test fun catalogueOperativesAreOnAnAdminsTeam() = runTest(timeout = 120.seconds) {
        val docs = stored() + ("operatives" to listOf(doc("op-cat", "firstName" to "Cal", "lastName" to "Catalogue", "isActive" to true)))
        assertTrue(state("ada", docs).teamPeople.any { it.text("id") == "op-cat" })
        assertTrue(state("mia", docs).teamPeople.none { it.text("id") == "op-cat" })
    }

    /** Review fix: your own request, even one stored under your catalogue operative row, never waits for you. */
    @Test fun myOwnRequestNeverWaitsForMe() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + mapOf(
            "operatives" to listOf(doc("op-ada", "email" to "ada@example.test", "firstName" to "Ada", "lastName" to "Admin")),
            "holidayBookings" to base.getValue("holidayBookings") +
                doc("h-ada", "operativeId" to "op-ada", "startDate" to day("2026-12-29"), "endDate" to day("2026-12-29"), "status" to "Pending", "timeSlot" to "FULL DAY"),
        )
        val s = state("ada", docs)
        assertTrue("mine has it", s.mine.any { it.record.text("id") == "h-ada" })
        assertTrue("not waiting", s.waiting.none { it.text("id") == "h-ada" })
        assertTrue("Ollie's request still waits", s.waiting.any { it.text("id") == "h-pending" })
    }

    /** iOS `teamLeave(on:)`: each listed person's `leaveDayKind`, rejected never, weekends inside a range not leave. */
    @Test fun theTeamCalendarShowsWhoIsOff() = runTest(timeout = 120.seconds) {
        val s = state("mia")
        assertEquals("2026-12", s.teamMonthKey)
        fun off(day: String) = s.teamDays.getValue(day).map { it.person.text("id") to it.kind }
        assertEquals(listOf("ollie" to "approvedFull"), off("2026-12-11"))
        assertEquals(emptyList<Pair<String?, String>>(), off("2026-12-12"))
        assertEquals(listOf("ollie" to "pendingHalf"), off("2026-12-18"))
        assertEquals("AM", s.teamDays.getValue("2026-12-18").single().timeSlot)
        assertEquals(emptyList<Pair<String?, String>>(), off("2026-12-21"))
        assertEquals(0, s.awayToday)
    }

    /** Review fix: leave stored under a second account on the same email is that person's (iOS `sameEmailUserIds`). */
    @Test fun theTeamCalendarFindsLeaveUnderASameEmailAccount() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + mapOf(
            "users" to base.getValue("users") + doc("ollie2", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "assignedManagerUserIds" to listOf("mia")),
            "holidayBookings" to base.getValue("holidayBookings") + leave("h-ollie2", "ollie2", "2026-12-29", "2026-12-29", "Approved"),
        )
        val s = state("mia", docs)
        assertEquals(listOf("approvedFull"), s.teamDays.getValue("2026-12-29").map { it.kind })
    }

    @Test fun awayTodayCountsApprovedLeaveToday() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + ("holidayBookings" to base.getValue("holidayBookings") + leave("h-today", "ollie", "2026-12-08", "2026-12-08", "Approved"))
        assertEquals(1, state("mia", docs).awayToday)
    }

    @Test fun anAdminSeesEveryoneElse() = runTest(timeout = 120.seconds) {
        val s = state("ada")
        assertEquals(true, s.teamVisible)
        assertEquals(listOf("mia", "ollie"), s.teamPeople.map { it.text("id") })
        assertEquals("Nobody else is in the company yet. People you add appear here once they have signed in.", s.teamEmptyMessage)
    }

    // MARK: Bank holidays and the balance (known issues #9 and #15)

    /** Ollie, PAYE, with Christmas leave from Thursday 24 to Tuesday 29 December (two bank holidays inside it). */
    private fun christmas(org: StoredDocument = doc("orgA", "name" to "Acme Build", "countryCode" to "GB")): Map<String, List<StoredDocument>> {
        val base = stored(org)
        return base + mapOf(
            "users" to base.getValue("users").map { if (it.id == "ollie") StoredDocument("ollie", JsonObject(it.data + ("employmentType" to JsonPrimitive("paye")))) else it },
            "holidayBookings" to base.getValue("holidayBookings") + leave("h-xmas", "ollie", "2026-12-24", "2026-12-29", "Approved"),
        )
    }

    @Test fun bankHolidaysAreNotLeaveDays() = runTest(timeout = 120.seconds) {
        val s = state("ollie", christmas())
        assertEquals(2.0, s.mine.first { it.record.text("id") == "h-xmas" }.days, 0.0)
        assertEquals("approvedFull", kind(s, "2026-12-24"))
        assertEquals("none", kind(s, "2026-12-25"))
        assertEquals("Christmas Day", s.bankHolidays["2026-12-25"])
        // England & Wales by default: Scotland's own day is not one.
        assertEquals(null, s.bankHolidays["2026-11-30"])
        assertTrue(s.bankHolidaysLoaded)
    }

    @Test fun theBalanceCountsWithTheBankHolidays() = runTest(timeout = 120.seconds) {
        val nager = FakeNagerDate()
        val s = state("ollie", christmas(), nager = nager)
        val shown = s.balance as LeaveBalance.Shown
        fun n(key: String) = (shown.balance[key] as JsonPrimitive).content.toDouble()
        assertEquals(true, (shown.balance["hasAllowance"] as JsonPrimitive).content.toBoolean())
        // 3 days (11–15 Dec) + 2 days (24–29 Dec, Christmas and Boxing Day left out) taken; half a day waiting.
        assertEquals(5.0, n("allowanceTaken"))
        assertEquals(0.5, n("allowancePending"))
        assertEquals(19.5, n("remaining"))
        assertEquals(null, shown.adjustmentLabel)
        // The country asked for is the rulebook's (GB), for the years the balance and the month need.
        assertTrue(nager.asked.all { it.second == "GB" })
        assertTrue(nager.asked.any { it.first == 2026 })
    }

    @Test fun anAdjustmentIsInTheBalance() = runTest(timeout = 120.seconds) {
        val docs = christmas() + ("annualLeaveAdjustments" to listOf(
            doc("adj-1", "userId" to "ollie", "days" to 2, "reason" to "Long service", "yearKey" to "2026-01-01", "createdBy" to "ada"),
        ))
        val shown = state("ollie", docs).balance as LeaveBalance.Shown
        // 25 + 2 adjusted − 5 taken − 0.5 waiting.
        assertEquals(21.5, (shown.balance["remaining"] as JsonPrimitive).content.toDouble(), 0.0)
        assertEquals("+2 days", shown.adjustmentLabel)
    }

    @Test fun withoutTheBankHolidaysTheBalanceIsHidden() = runTest(timeout = 120.seconds) {
        val s = state("ollie", christmas(), nager = FakeNagerDate(failing = true))
        assertEquals(LeaveBalance.HolidaysMissing, s.balance)
        assertEquals(false, s.bankHolidaysLoaded)
        assertTrue(s.bankHolidays.isEmpty())
        // The page still shows the leave, worked out without them.
        assertEquals(4.0, s.mine.first { it.record.text("id") == "h-xmas" }.days, 0.0)
    }

    @Test fun theRegionDecidesWhichDaysAreHolidays() = runTest(timeout = 120.seconds) {
        val scotland = doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "bankHolidayRegionId" to "GB-SCT")
        val s = state("ollie", christmas(scotland))
        assertEquals("Saint Andrew's Day", s.bankHolidays["2026-11-30"])
        assertEquals(null, s.bankHolidays["2026-08-31"])
        assertEquals("Christmas Day", s.bankHolidays["2026-12-25"])
    }

    @Test fun theTeamCalendarKnowsTheBankHolidays() = runTest(timeout = 120.seconds) {
        val s = state("mia", christmas())
        assertEquals(emptyList<TeamDayEntry>(), s.teamDays.getValue("2026-12-25"))
        assertEquals(listOf("approvedFull"), s.teamDays.getValue("2026-12-29").map { it.kind })
    }
}
