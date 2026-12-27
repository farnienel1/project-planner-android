package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.LeaveAdjustmentsCard
import us.projectplanner.android.rulebook.LeaveAdjustmentRow
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.time.Duration.Companion.seconds

/**
 * A Team person's leave calendar and the Annual leave report, from stored documents through the readers and the leave
 * rules (RULEBOOK §9). Today is Tuesday 8 December 2026 in London. Ollie (operative, joined 10 March 2025) reports to
 * Mia (manager); Ada is the admin; Ned is another manager with nobody reporting to him.
 *
 * The report's private-pay tests collect on [Dispatchers.Default] so the 5 s waits (shortened here) run in real time.
 */
@RunWith(AndroidJUnit4::class)
class PersonLeaveDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun day(key: String) = Timestamp(Instant.parse("${key}T12:00:00Z").epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))
    private fun leave(id: String, user: String, start: String, end: String, status: String, slot: String = "FULL DAY") =
        doc(id, "userId" to user, "startDate" to day(start), "endDate" to day(end), "status" to status, "timeSlot" to slot)

    private fun ollie(vararg extra: Pair<String, Any?>) = doc(
        "ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op",
        "passwordSet" to true, "assignedManagerUserIds" to listOf("mia"), "createdAt" to day("2025-03-10"), *extra,
    )

    private fun stored(ollie: StoredDocument = ollie(), org: StoredDocument = doc("orgA", "name" to "Acme Build", "countryCode" to "GB")) = mapOf(
        "organization" to listOf(org),
        "users" to listOf(
            doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
            doc("mia", "organizationId" to "orgA", "email" to "mia@example.test", "role" to "manager", "firstName" to "Mia", "surname" to "Manager", "passwordSet" to true),
            doc("ned", "organizationId" to "orgA", "email" to "ned@example.test", "role" to "manager", "firstName" to "Ned", "surname" to "Manager", "passwordSet" to true),
            ollie,
        ),
        "operatives" to emptyList(),
        "holidayBookings" to listOf(
            // Friday 11 to Tuesday 15 December: three working days (the weekend is not leave).
            leave("h-approved", "ollie", "2026-12-11", "2026-12-15", "Approved"),
            leave("h-pending", "ollie", "2026-12-18", "2026-12-18", "Pending", slot = "AM"),
            leave("h-rejected", "ollie", "2026-12-21", "2026-12-21", "Rejected"),
            leave("h-last-year", "ollie", "2025-06-02", "2025-06-02", "Approved", slot = "PM"),
            leave("h-mia", "mia", "2026-12-22", "2026-12-22", "Approved"),
        ),
    )

    private class Listener(
        private val stored: Map<String, List<StoredDocument>>,
        /** Documents answered by a given flow (to play a cache-only or late server answer). */
        private val documents: Map<String, Flow<PlannedRows>> = emptyMap(),
        /** Collections whose queries are refused (no rows, one failed source). */
        private val refused: Set<String> = emptySet(),
    ) : PlannedListener {
        /** Every collection queried and document path read, in order. */
        val asked = ConcurrentLinkedQueue<String>()
        /** Every query asked, in order. */
        val queries = ConcurrentLinkedQueue<PlannedQuery>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            queries.forEach { asked += it.collection }
            this.queries += queries
            if (queries.any { it.collection in refused }) return flowOf(PlannedRows(emptyList(), false, 1))
            return flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        }
        override fun listenUsers(organizationId: String) =
            flowOf(if ("users" in refused) PlannedRows(emptyList(), false, 1) else PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> {
            asked += path
            return documents[path] ?: flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
        }
    }

    private val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }

    /** The scopes this test hands to the data classes (their shared lists and timers run in them). */
    private val scopes = ConcurrentLinkedQueue<CoroutineScope>()

    /** A scope for one data class, cancelled when the test ends (see [cancelScopes]) so nothing of it outlives the test. */
    private fun testScope() = CoroutineScope(Dispatchers.Default).also { scopes += it }

    @After fun cancelScopes() {
        scopes.forEach { it.cancel() }
    }

    private suspend fun setUp(
        uid: String,
        docs: Map<String, List<StoredDocument>>,
        config: JsonObject = JsonObject(emptyMap()),
        documents: Map<String, Flow<PlannedRows>> = emptyMap(),
        refused: Set<String> = emptySet(),
    ): Triple<Session, OrganizationData, Listener> {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
        val listener = Listener(docs, documents, refused)
        val org = OrganizationData(engine, listener, session, MutableStateFlow<JsonObject?>(config), flowOf(emptyList()), testScope(), nowMs = now)
        return Triple(session, org, listener)
    }

    private suspend fun person(
        uid: String,
        personId: String,
        docs: Map<String, List<StoredDocument>> = stored(),
        monthOffset: Int = 0,
        nager: NagerDateSource = FakeNagerDate(),
        config: JsonObject = JsonObject(emptyMap()),
        refused: Set<String> = emptySet(),
        rulebook: RulebookEngine = engine,
        beyondTeam: Boolean = false,
        seen: (Listener) -> Unit = {},
    ): PersonLeaveState {
        val (session, org, listener) = setUp(uid, docs, config, refused = refused)
        val data = PersonLeaveData(
            rulebook, org, listener, session, BankHolidays(engine, nager), flowOf(PlatformConfigSnapshot(config, fromCache = false, failed = false)),
            testScope(), nowMs = now, beyondTeam = beyondTeam,
        )
        // Settled: the bank holidays of the month and the records, and the balance, have answered.
        return data.state(personId, monthOffset).first { settled(it) }.also { seen(listener) }
    }

    private fun settled(s: PersonLeaveState) = s !is PersonLeaveState.Loading &&
        (s !is PersonLeaveState.Ready || (s.bankHolidayStatus != HolidayStatus.Loading && s.balance != LeaveBalance.Loading))

    private suspend fun report(
        uid: String,
        userId: String,
        docs: Map<String, List<StoredDocument>> = stored(),
        year: String? = null,
        config: JsonObject = JsonObject(emptyMap()),
        nager: NagerDateSource = FakeNagerDate(),
        refused: Set<String> = emptySet(),
    ): LeaveReportState {
        val (session, org, listener) = setUp(uid, docs, config, refused = refused)
        val snapshot = PlatformConfigSnapshot(config, fromCache = false, failed = false)
        val data = LeaveReportData(engine, org, listener, session, flowOf(snapshot), BankHolidays(engine, nager), testScope(), nowMs = now)
        return data.state(userId, year).first { it !is LeaveReportState.Loading }
    }

    /** Ollie's report as Mia sees it, with `platformConfig/app` and the pay profile answered by the given flows. */
    private suspend fun timedReport(
        docs: Map<String, List<StoredDocument>>,
        config: Flow<PlatformConfigSnapshot>,
        payProfile: Flow<PlannedRows>? = null,
        waitMs: Long,
    ): Pair<LeaveReportState, Long> = withContext(Dispatchers.Default) {
        val (session, org, listener) = setUp("mia", docs, documents = payProfile?.let { mapOf(PAY_PATH to it) } ?: emptyMap())
        val data = LeaveReportData(
            engine, org, listener, session, config, BankHolidays(engine, FakeNagerDate()), testScope(), nowMs = now, switchWaitMs = waitMs,
        )
        val started = System.nanoTime()
        val state = data.state("ollie", null).first { it !is LeaveReportState.Loading }
        state to (System.nanoTime() - started) / 1_000_000
    }

    private fun ready(state: PersonLeaveState): PersonLeaveState.Ready {
        assertTrue("got $state", state is PersonLeaveState.Ready)
        return state as PersonLeaveState.Ready
    }

    private fun ready(state: LeaveReportState): LeaveReportState.Ready {
        assertTrue("got $state", state is LeaveReportState.Ready)
        return state as LeaveReportState.Ready
    }

    // MARK: Person leave calendar

    @Test fun aManagerSeesTheirPersonsLeave() = runTest(timeout = 120.seconds) {
        val s = ready(person("mia", "ollie"))
        assertEquals("ollie", s.person.text("id"))
        assertEquals(true, s.canOpenReport)
        assertEquals(listOf("h-approved", "h-pending", "h-rejected", "h-last-year"), s.records.map { it.record.text("id") })
        assertEquals(listOf(3.0, 0.5, 1.0, 0.5), s.records.map { it.days })
        assertEquals("2026-12", s.monthKey)
        assertEquals("approvedFull", s.dayKinds.getValue("2026-12-11").text("kind"))
        assertEquals("none", s.dayKinds.getValue("2026-12-12").text("kind"))
        assertEquals("pendingHalf", s.dayKinds.getValue("2026-12-18").text("kind"))
        assertEquals("none", s.dayKinds.getValue("2026-12-21").text("kind"))
        // Mia's own leave is not on Ollie's calendar.
        assertEquals("none", s.dayKinds.getValue("2026-12-22").text("kind"))
        // Cell shading (known issue #116): the rulebook's `isWeekendDayKey`, not Kotlin's.
        assertEquals(setOf("2026-12-05", "2026-12-06", "2026-12-12", "2026-12-13", "2026-12-19", "2026-12-20", "2026-12-26", "2026-12-27"), s.weekendDayKeys)
        // And each day's colour (`leaveCalendarDayColour`, 1.144.0): approved, a request, a weekend, a day with nothing.
        assertEquals(
            listOf("approvedFull", "pending", "weekend", "none"),
            listOf("2026-12-11", "2026-12-18", "2026-12-12", "2026-12-21").map { s.dayColours.getValue(it).plain },
        )
        // The page's lists are `leavePersonPageLists`' (1.152.0, P20): every approved record, latest first; what is asked
        // for; and the approved leave still to come. Declined leave is in none of them.
        assertEquals(listOf("h-approved", "h-last-year"), s.lists.booked.rows.map { it.id })
        assertEquals(listOf("Fri 18 Dec · AM" to "Pending approval"), s.lists.pending.rows.map { it.title to it.statusText })
        assertEquals("Upcoming booked annual leave" to listOf("Fri 11 Dec – Tue 15 Dec · 3 days"), s.lists.upcomingBooked.let { list -> list.title to list.rows.map { it.title } })
        // The header (`annualLeaveTeamPersonRow`).
        assertTrue("got ${s.row}", s.row!!.subtitle.startsWith("Operative · "))
        // Every record in the rulebook's words.
        assertEquals(s.records.map { it.record.text("id") }.toSet(), s.recordWords.keys)
        assertEquals(
            listOf(
                Triple("Full day", "3 days", "Approved"), Triple("AM", "0.5 days", "Awaiting approval"),
                Triple("Full day", "1 day", "Declined"), Triple("PM", "0.5 days", "Approved"),
            ),
            listOf("h-approved", "h-pending", "h-rejected", "h-last-year").map { id -> s.recordWords.getValue(id).let { Triple(it.slotText, it.daysText, it.status.text) } },
        )
    }

    @Test fun theMonthMovesFromTheOrganisationsToday() = runTest(timeout = 120.seconds) {
        val s = ready(person("mia", "ollie", monthOffset = -18))
        assertEquals("2025-06", s.monthKey)
        assertEquals("approvedHalf", s.dayKinds.getValue("2025-06-02").text("kind"))
    }

    /** Only people `annualLeaveTeamPeople` lists for the viewer may be opened. */
    @Test fun someoneOffTheTeamIsNotShown() = runTest(timeout = 120.seconds) {
        assertEquals(PersonLeaveState.NotOnTeam, person("ned", "ollie"))
        assertEquals(PersonLeaveState.NotOnTeam, person("ollie", "mia"))
        assertEquals(PersonLeaveState.NotOnTeam, person("mia", "ada"))
        assertTrue(person("ada", "mia") is PersonLeaveState.Ready)
    }

    /** Known issue #1410: with the people not read nobody knows whether they are on the team, so neither page says they are not. */
    @Test fun aPersonWhoWasNotReadIsNotCalledOffTheTeam() = runTest(timeout = 120.seconds) {
        assertEquals(PersonLeaveState.Unread(NotRead.FAILED), person("mia", "ollie", refused = setOf("users")))
        assertEquals(LeaveReportState.Unread(NotRead.FAILED), report("mia", "ollie", refused = setOf("users")))
    }

    /**
     * Edit user's "Remaining this leave year": somebody the Team list leaves out is counted when
     * `canViewAnnualLeaveAdjustments` lets the viewer (an admin for anybody, a person for themselves), and nobody else.
     */
    @Test fun editUserCountsWhoTheTeamListLeavesOut() = runTest(timeout = 120.seconds) {
        val docs = stored(ollie("employmentType" to "paye", "annualLeaveEnabled" to true, "annualLeaveDaysPerYear" to 25, "isActive" to false))
        assertEquals("an inactive person is not on the Team list", PersonLeaveState.NotOnTeam, person("ada", "ollie", docs))
        val inactive = ready(person("ada", "ollie", docs, beyondTeam = true))
        assertEquals(listOf("h-approved", "h-pending", "h-rejected", "h-last-year"), inactive.records.map { it.record.text("id") })
        assertTrue("got ${inactive.balance}", inactive.balance is LeaveBalance.Shown)
        // Their own page.
        assertEquals(PersonLeaveState.NotOnTeam, person("mia", "mia"))
        assertEquals(listOf("h-mia"), ready(person("mia", "mia", beyondTeam = true)).records.map { it.record.text("id") })
        // Not theirs to see: still nothing.
        assertEquals(PersonLeaveState.NotOnTeam, person("ned", "ollie", beyondTeam = true))
        assertEquals(PersonLeaveState.NotOnTeam, person("mia", "ada", beyondTeam = true))
    }

    @Test fun aCatalogueOperativeHasNoAccount() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + mapOf(
            "operatives" to listOf(doc("op-cat", "firstName" to "Cal", "lastName" to "Catalogue", "isActive" to true)),
            "holidayBookings" to base.getValue("holidayBookings") +
                doc("h-cat", "operativeId" to "op-cat", "startDate" to day("2026-12-09"), "endDate" to day("2026-12-09"), "status" to "Approved", "timeSlot" to "FULL DAY"),
        )
        val s = ready(person("ada", "op-cat", docs))
        // No account: no report (web shows one to admins; known issue #28).
        assertEquals(false, s.canOpenReport)
        assertEquals(listOf("h-cat"), s.records.map { it.record.text("id") })
        assertEquals("approvedFull", s.dayKinds.getValue("2026-12-09").text("kind"))
    }

    /**
     * RULEBOOK 1.137.0 (P410, P411): the line manager may remove each of the person's records (`canDecideLeave` on
     * `leaveDecisionRequester`), another manager none; leave booked for an account carries its catalogue row
     * (`leaveOperativeRowIdForAccount`, by email), and the manager is named from their own users row.
     */
    @Test fun whoMayRemoveAndTheOperativeRowAreTheRulebooks() = runTest(timeout = 120.seconds) {
        val docs = stored() + mapOf("operatives" to listOf(doc("op-ollie", "firstName" to "Ollie", "lastName" to "Op", "email" to " OLLIE@example.test ", "isActive" to true)))
        val mia = ready(person("mia", "ollie", docs)).book!!
        assertEquals(setOf("h-approved", "h-pending", "h-rejected", "h-last-year"), mia.removable)
        assertEquals("ollie", mia.userId)
        assertEquals("op-ollie", mia.operativeId)
        assertEquals("Mia", mia.actor?.text("firstName"))
        val ada = ready(person("ada", "ollie")).book!!
        assertEquals(setOf("h-approved", "h-pending", "h-rejected", "h-last-year"), ada.removable)
        // No catalogue row on their email: none.
        assertEquals(null, ada.operativeId)
    }

    @Test fun aCatalogueRowsOwnIdIsItsOperativeId() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + mapOf(
            "operatives" to listOf(doc("op-cat", "firstName" to "Cal", "lastName" to "Catalogue", "isActive" to true)),
            "holidayBookings" to base.getValue("holidayBookings") +
                doc("h-cat", "operativeId" to "op-cat", "startDate" to day("2026-12-09"), "endDate" to day("2026-12-09"), "status" to "Approved", "timeSlot" to "FULL DAY"),
        )
        val book = ready(person("ada", "op-cat", docs)).book!!
        assertEquals(null, book.userId)
        assertEquals("op-cat", book.operativeId)
        assertEquals(setOf("h-cat"), book.removable)
    }

    // MARK: The balance hero (parity A63, iOS `OperativeAnnualLeaveCalendarView` → `AnnualLeaveBalanceHero`)

    private fun shown(state: PersonLeaveState): LeaveBalance.Shown {
        val balance = ready(state).balance
        assertTrue("got $balance", balance is LeaveBalance.Shown)
        return balance as LeaveBalance.Shown
    }

    private fun LeaveBalance.Shown.n(key: String) = (balance[key] as JsonPrimitive).content.toDouble()

    private fun withOllie(vararg extra: Pair<String, Any?>, more: Map<String, List<StoredDocument>> = emptyMap()) = stored(ollie(*extra)) + more

    private val adjustment = doc("adj-1", "userId" to "ollie", "days" to 2, "reason" to "Long service", "yearKey" to "2026-01-01", "createdBy" to "ada")

    /**
     * RULEBOOK §4.4 "What each viewer sees": a line manager and an admin see the same figures (`annualLeaveBalance`);
     * only the notes name the employment type, for the admin (`canViewPersonPay` with `profile`), as iOS
     * `showsEmploymentType: userStore.canViewPay(of:context: .profile)`. Ollie has no employment type: self-employed,
     * no allowance, 3 days taken (11–15 Dec) and half a day waiting (18 Dec).
     */
    @Test fun aLineManagerAndAnAdminSeeTheSameFiguresWithDifferentNotes() = runTest(timeout = 120.seconds) {
        val mia = shown(person("mia", "ollie"))
        val ada = shown(person("ada", "ollie"))
        for (b in listOf(mia, ada)) {
            assertEquals(false, (b.balance["hasAllowance"] as JsonPrimitive).content.toBoolean())
            assertEquals(3.0, b.n("usedThisYear"), 0.0)
            assertEquals(3.0, b.n("shownTaken"), 0.0)
            assertEquals(0.5, b.n("shownPending"), 0.0)
            assertEquals("in the rulebook's words", listOf(null, "3", "3", "0.5"), listOf("remaining", "usedThisYear", "shownTaken", "shownPending").map { b.dayWords[it] })
            assertEquals("2026-01-01", b.balance.text("startDayKey"))
            assertEquals("2026-12-31", b.balance.text("endDayKey"))
            assertEquals(null, b.adjustmentLabel)
        }
        assertEquals("No paid allowance this leave year. The count resets at the end of the company leave year.", mia.notes.text("noAllowance"))
        assertEquals(
            "No paid allowance: self-employed, or the allowance is switched off. The count resets at the end of the company leave year.",
            ada.notes.text("noAllowance"),
        )
    }

    /** Both may see Ollie's adjustments (`canViewAnnualLeaveAdjustments`: his line manager, an admin): both balances count them. */
    @Test fun theAdjustmentsAreInTheBalanceForBoth() = runTest(timeout = 120.seconds) {
        val docs = withOllie("employmentType" to "paye", more = mapOf("annualLeaveAdjustments" to listOf(adjustment)))
        for (viewer in listOf("mia", "ada")) {
            var asked: List<String> = emptyList()
            val b = shown(person(viewer, "ollie", docs, seen = { asked = it.asked.toList() }))
            // 25 + 2 adjusted − 3 taken − 0.5 waiting.
            assertEquals(23.5, b.n("remaining"), 0.0)
            assertEquals(2.0, b.n("adjustmentDays"), 0.0)
            assertEquals("the 25 with the 2 in it", 27.0, b.n("allowance"), 0.0)
            assertEquals("+2 days", b.adjustmentLabel)
            assertTrue("$viewer read the adjustments", "annualLeaveAdjustments" in asked)
        }
    }

    /** Ollie's adjustments for the card: two this leave year (made by Mia, then Ada), one with no time, one last year. */
    private val cardAdjustments = listOf(
        // Made 30 June 23:30 UTC: 1 July in London (summer time), the organisation's day, never the phone's.
        doc("adj-late", "userId" to "ollie", "days" to 2, "reason" to "Long service", "yearKey" to "2026-01-01", "createdBy" to "ada",
            "createdAt" to Timestamp(Instant.parse("2026-06-30T23:30:00Z").epochSecond, 0)),
        doc("adj-early", "userId" to "ollie", "days" to -0.5, "reason" to "", "yearKey" to "2026-01-01", "createdBy" to "mia",
            "createdAt" to Timestamp(Instant.parse("2026-02-03T09:00:00Z").epochSecond, 0)),
        doc("adj-untimed", "userId" to "ollie", "days" to 1, "reason" to "Moved over", "yearKey" to "2026-01-01", "createdBy" to "gone"),
        doc("adj-last-year", "userId" to "ollie", "days" to 3, "reason" to "Last year", "yearKey" to "2025-01-01", "createdBy" to "ada",
            "createdAt" to Timestamp(Instant.parse("2025-05-01T09:00:00Z").epochSecond, 0)),
    )

    /**
     * The adjustments card (iOS `AnnualLeaveAdjustmentsCard(showAuthor: true)` on `OperativeAnnualLeaveCalendarView`) as
     * one rulebook answer, `annualLeaveAdjustmentsCard` (P50): exactly this leave year's adjustments, oldest first with
     * the untimed one last ("Saving…"), each with its amount, `negative` flag, reason ("No reason given" for none) and
     * caption (the organisation's day " · by " who made it; "Someone" when not on the roster). The line manager and the
     * admin see the same card.
     */
    @Test fun theAdjustmentsCardListsThisYearsWithWhoMadeThem() = runTest(timeout = 120.seconds) {
        val docs = withOllie("employmentType" to "paye", more = mapOf("annualLeaveAdjustments" to cardAdjustments))
        for (viewer in listOf("mia", "ada")) {
            val b = shown(person(viewer, "ollie", docs))
            assertEquals(
                LeaveAdjustmentsCard(
                    "Adjustments this leave year",
                    null,
                    listOf(
                        LeaveAdjustmentRow("adj-early", "−0.5 day", negative = true, reason = "No reason given", caption = "3 Feb 2026 · by Mia Manager"),
                        LeaveAdjustmentRow("adj-late", "+2 days", negative = false, reason = "Long service", caption = "1 Jul 2026 · by Ada Admin"),
                        LeaveAdjustmentRow("adj-untimed", "+1 day", negative = false, reason = "Moved over", caption = "Saving… · by Someone"),
                    ),
                ),
                b.adjustments,
            )
            // The balance counts the same three (2 − 0.5 + 1), not last year's.
            assertEquals(2.5, b.n("adjustmentDays"), 0.0)
        }
    }

    /** No adjustments, or a catalogue person with no account (none are read): no rows, so no card. */
    @Test fun noAdjustmentsNoCard() = runTest(timeout = 120.seconds) {
        assertEquals(null, shown(person("mia", "ollie", withOllie("employmentType" to "paye"))).adjustments)
        val base = stored()
        val docs = base + mapOf(
            "operatives" to listOf(doc("op-cat", "firstName" to "Cal", "lastName" to "Catalogue", "isActive" to true)),
            "annualLeaveAdjustments" to cardAdjustments,
        )
        assertEquals(null, shown(person("ada", "op-cat", docs)).adjustments)
    }

    /** No answer from a rule the card asks: "Couldn't load the rules — try again", never a half-made card. */
    @Test fun withoutAnAnswerForTheCardThePageSaysSo() = runTest(timeout = 120.seconds) {
        val docs = withOllie("employmentType" to "paye", more = mapOf("annualLeaveAdjustments" to cardAdjustments))
        for (fn in listOf("annualLeaveAdjustmentsCard")) {
            val state = withContext(Dispatchers.Default) { person("mia", "ollie", docs, rulebook = Recording(engine, silent = setOf(fn))) }
            assertEquals("silent $fn", PersonLeaveState.RulesUnavailable, state)
        }
    }

    /**
     * The card is one rulebook call per build (P50), not a rule per row: no row is worked out by the old per-row rules,
     * and the three rows come back in that one answer.
     */
    @Test fun theCardIsOneRulebookAnswer() = runTest(timeout = 120.seconds) {
        val docs = withOllie("employmentType" to "paye", more = mapOf("annualLeaveAdjustments" to cardAdjustments))
        val rulebook = Recording(engine)
        val b = withContext(Dispatchers.Default) { shown(person("mia", "ollie", docs, rulebook = rulebook)) }
        assertEquals(3, b.adjustments?.rows?.size)
        val cards = rulebook.trips.filter { trip -> "annualLeaveAdjustmentsCard" in trip }
        assertTrue("no card asked", cards.isNotEmpty())
        assertTrue("the card shares a trip: $cards", cards.all { it == listOf("annualLeaveAdjustmentsCard") })
        for (old in listOf("annualLeaveAdjustmentsForPerson", "annualLeaveAdjustmentDaysForYear")) {
            assertTrue("$old still asked", rulebook.argsOf(old).isEmpty())
        }
        // `annualLeaveAdjustmentAuthorName` is no longer asked for any row: the card's names are in its one answer. The
        // adjustment form (A63) still asks it once for the signed-in manager's own name (the admins' notice), with only
        // `{createdBy: viewer}`, never a stored row (whose `days`, `yearKey`, `reason` would be there). Mia is also a
        // row's author, so the check is on the whole argument, not on `createdBy` alone.
        val formOnly = JsonObject(mapOf("createdBy" to JsonPrimitive("mia")))
        val authorCalls = rulebook.argsOf("annualLeaveAdjustmentAuthorName")
        assertTrue("annualLeaveAdjustmentAuthorName still asked for a card row: $authorCalls", authorCalls.all { it.firstOrNull() == formOnly })
    }

    /**
     * Ollie went by another id before ("ollie-old", his `formerUserIds`). His adjustments are read under his id only, as
     * iOS (`listen(userIds: [subject.id])`) and web: a line manager may not read a former id's, so that query would be
     * refused. A row the read gives back filed under the former id (this test's listener gives every row) is still his:
     * listed and counted, as iOS keeps rows by `RulebookPeople.ownerIds` (`personIdSet`).
     */
    @Test fun anAdjustmentUnderAFormerIdIsListedAndCounted() = runTest(timeout = 120.seconds) {
        val docs = withOllie("employmentType" to "paye", "formerUserIds" to listOf("ollie-old"), more = mapOf("annualLeaveAdjustments" to listOf(
            doc("adj-old-id", "userId" to "ollie-old", "days" to 1.5, "reason" to "Before the move", "yearKey" to "2026-01-01", "createdBy" to "ada",
                "createdAt" to Timestamp(Instant.parse("2026-03-02T09:00:00Z").epochSecond, 0)),
            doc("adj-new-id", "userId" to "ollie", "days" to 1, "reason" to "Long service", "yearKey" to "2026-01-01", "createdBy" to "mia",
                "createdAt" to Timestamp(Instant.parse("2026-04-02T09:00:00Z").epochSecond, 0)),
        )))
        for (viewer in listOf("mia", "ada")) {
            var queries: List<PlannedQuery> = emptyList()
            val b = shown(person(viewer, "ollie", docs, seen = { queries = it.queries.toList() }))
            assertEquals(
                listOf(
                    LeaveAdjustmentRow("adj-old-id", "+1.5 days", negative = false, reason = "Before the move", caption = "2 Mar 2026 · by Ada Admin"),
                    LeaveAdjustmentRow("adj-new-id", "+1 day", negative = false, reason = "Long service", caption = "2 Apr 2026 · by Mia Manager"),
                ),
                b.adjustments?.rows,
            )
            assertEquals(27.5, b.n("allowance"), 0.0)
            // 25 + 2.5 adjusted − 3 taken − 0.5 waiting.
            assertEquals(2.5, b.n("adjustmentDays"), 0.0)
            assertEquals(24.0, b.n("remaining"), 0.0)
            assertEquals(
                "$viewer read under his id only",
                listOf(PlannedQuery.Where("annualLeaveAdjustments", "userId", "==", listOf("ollie"))),
                queries.filter { it.collection == "annualLeaveAdjustments" }.distinct(),
            )
        }
    }

    /** PAYE with nothing adjusted: the allowance, days left and no notes, the same for both. */
    @Test fun aPayePersonHasAnAllowance() = runTest(timeout = 120.seconds) {
        for (viewer in listOf("mia", "ada")) {
            val b = shown(person(viewer, "ollie", withOllie("employmentType" to "paye")))
            assertEquals(true, (b.balance["hasAllowance"] as JsonPrimitive).content.toBoolean())
            assertEquals(21.5, b.n("remaining"), 0.0)
            assertEquals(listOf("21.5", "25", "0"), listOf("remaining", "allowance", "carriedForward").map { b.dayWords[it] })
            assertEquals(25.0, b.n("allowanceBeforeAdjustments"), 0.0)
            assertEquals(null, b.notes.text("noAllowance"))
        }
    }

    /**
     * The adjustment form (parity A63, iOS `canAdjustLeave && summary.hasAllowance`): Ollie's line manager and an admin
     * may adjust a PAYE person's leave for the year shown (`canAdjustAnnualLeave`); with no paid allowance there is no
     * form. The writer's name is the roster's (`annualLeaveAdjustmentAuthorName`).
     */
    @Test fun theAdjustmentFormIsOfferedAsTheRulebookSays() = runTest(timeout = 120.seconds) {
        for (viewer in listOf("mia", "ada")) {
            val form = ready(person(viewer, "ollie", withOllie("employmentType" to "paye"))).adjust
            assertTrue("$viewer got no form", form != null)
            assertEquals("ollie", form!!.subjectUserId)
            assertEquals("2026-01-01", form.yearKey)
            assertEquals(viewer, form.uid)
            assertEquals(if (viewer == "mia") "Mia Manager" else "Ada Admin", form.actorName)
        }
        // Self-employed: no allowance, no form.
        assertEquals(null, ready(person("ada", "ollie")).adjust)
    }

    /** While `privatePay` is on, the employment type is the pay profile's (`annualLeaveEmploymentInput`), as iOS reads it. */
    @Test fun privatePayTakesTheTypeFromThePayProfile() = runTest(timeout = 120.seconds) {
        val on = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))
        val docs = stored() + (PAY_PATH to listOf(doc("ollie", "employmentType" to "paye")))
        var asked: List<String> = emptyList()
        val b = shown(person("mia", "ollie", docs, config = on, seen = { asked = it.asked.toList() }))
        assertTrue(PAY_PATH in asked)
        assertEquals(true, (b.balance["hasAllowance"] as JsonPrimitive).content.toBoolean())
        assertEquals(21.5, b.n("remaining"), 0.0)
    }

    /** A refused or failed adjustments read hides the balance (iOS `AnnualLeaveAdjustmentsModel.readError`), never a zero. */
    @Test fun aRefusedAdjustmentsReadHidesTheBalance() = runTest(timeout = 120.seconds) {
        val s = ready(person("mia", "ollie", withOllie("employmentType" to "paye"), refused = setOf("annualLeaveAdjustments")))
        assertEquals(LeaveBalance.AdjustmentsFailed, s.balance)
        // The rest of the page still shows.
        assertEquals(4, s.records.size)
    }

    /** Known issue #1227: leave that was not read is not "none taken", with the whole allowance left. */
    @Test fun leaveThatWasNotReadHasNoBalance() = runTest(timeout = 120.seconds) {
        val s = ready(person("mia", "ollie", withOllie("employmentType" to "paye"), refused = setOf("holidayBookings")))
        assertEquals(NotRead.FAILED, s.leaveUnread)
        assertEquals(LeaveBalance.LeaveNotRead, s.balance)
        assertEquals(null, ready(person("mia", "ollie", withOllie("employmentType" to "paye"))).leaveUnread)
    }

    /** Without the balance years' bank holidays no figure is shown (the page says why). */
    @Test fun withoutTheBankHolidaysTheBalanceIsHidden() = runTest(timeout = 120.seconds) {
        val s = ready(person("mia", "ollie", nager = FakeNagerDate(failing = true)))
        assertEquals(LeaveBalance.HolidaysMissing, s.balance)
    }

    /**
     * A catalogue person with no account (admins only): no pay record and no adjustments are read; with no employment
     * type the rulebook counts them as self-employed (iOS passes `self_employed`).
     */
    @Test fun aCataloguePersonsBalanceReadsNothingOfAnAccount() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + mapOf(
            "operatives" to listOf(doc("op-cat", "firstName" to "Cal", "lastName" to "Catalogue", "isActive" to true)),
            "holidayBookings" to base.getValue("holidayBookings") +
                doc("h-cat", "operativeId" to "op-cat", "startDate" to day("2026-12-09"), "endDate" to day("2026-12-09"), "status" to "Approved", "timeSlot" to "FULL DAY"),
        )
        var asked: List<String> = emptyList()
        val b = shown(person("ada", "op-cat", docs, config = JsonObject(mapOf("privatePay" to JsonPrimitive(true))), seen = { asked = it.asked.toList() }))
        assertEquals(false, (b.balance["hasAllowance"] as JsonPrimitive).content.toBoolean())
        assertEquals(1.0, b.n("usedThisYear"), 0.0)
        assertFalse("adjustments read for a catalogue person", "annualLeaveAdjustments" in asked)
        assertTrue("a pay profile was read: $asked", asked.none { it.contains("payProfiles") })
    }

    /** Someone the viewer may not open: nothing of theirs is read (no pay record, no adjustments). */
    @Test fun nothingIsReadForSomeoneOffTheTeam() = runTest(timeout = 120.seconds) {
        var asked: List<String> = emptyList()
        val docs = withOllie("employmentType" to "paye", more = mapOf("annualLeaveAdjustments" to listOf(adjustment)))
        assertEquals(PersonLeaveState.NotOnTeam, person("ned", "ollie", docs, config = JsonObject(mapOf("privatePay" to JsonPrimitive(true))), seen = { asked = it.asked.toList() }))
        assertFalse("annualLeaveAdjustments" in asked)
        assertTrue(asked.none { it.contains("payProfiles") })
    }

    /** No answer from a permission or balance rule: "Couldn't load the rules — try again", never a guessed figure. */
    @Test fun withoutAnAnswerThePageSaysSo() = runTest(timeout = 120.seconds) {
        for (fn in listOf("canViewPersonPay", "annualLeaveBalance", "annualLeaveBalanceNotes", "canViewAnnualLeaveAdjustments")) {
            val state = withContext(Dispatchers.Default) { person("mia", "ollie", rulebook = Recording(engine, silent = setOf(fn))) }
            assertEquals("silent $fn", PersonLeaveState.RulesUnavailable, state)
        }
    }

    // MARK: Annual leave report

    /** Known issue #1410: a report of leave that was not read said "0 days approved" and "No approved annual leave". */
    @Test fun aReportOfLeaveThatWasNotReadSaysSo() = runTest(timeout = 120.seconds) {
        assertEquals(NotRead.FAILED, ready(report("mia", "ollie", refused = setOf("holidayBookings"))).unread)
        assertEquals(null, ready(report("mia", "ollie")).unread)
    }

    @Test fun theReportCountsApprovedLeaveInTheLeaveYear() = runTest(timeout = 120.seconds) {
        val s = ready(report("mia", "ollie"))
        // Self-employed by default: the organisation's calendar year. Since 1.133.0 (P29 pt 3) the years run back to
        // `leaveReportFirstDayKey`: Ollie has no start date, so his oldest record (h-last-year, 2 June 2025) is the
        // first day, newest year first (iOS `HolidayReportView.availableYears`).
        assertEquals(listOf("2026-01-01", "2025-01-01"), s.years.map { it.text("startDayKey") })
        assertEquals("2026-01-01", s.selected?.text("startDayKey"))
        val rows = (s.report?.get("rows") as JsonArray).map { it as JsonObject }
        assertEquals(listOf("h-approved"), rows.map { it.text("id") })
        assertEquals("3", s.report.get("totalDays")?.let { (it as JsonPrimitive).content.removeSuffix(".0") })
        // In words (`leaveDaysText`, 1.144.0 P20): the total, and each row.
        assertEquals("3 days" to listOf("3 days"), s.totalText to s.rowDaysTexts)
    }

    /**
     * The rulebook now gives the first day (1.133.0, P29 pt 3 `leaveReportFirstDayKey`, which this test used to wait
     * for as "onlyTheCurrentYearUntilTheRulebookGivesAFirstDay"): the earlier of the start date and the oldest leave
     * record, as iOS `HolidayReportView.firstDayKey`. So the leave year of Ollie's June 2025 record can be chosen and
     * counts only that year's leave; a year before the first day is still not offered and falls back to the current one.
     */
    @Test fun anEarlierLeaveYearRunsBackToTheRulebooksFirstDay() = runTest(timeout = 120.seconds) {
        val earlier = ready(report("mia", "ollie", year = "2025-01-01"))
        assertEquals("2025-01-01", earlier.selected?.text("startDayKey"))
        val earlierRows = (earlier.report?.get("rows") as JsonArray).map { it as JsonObject }
        assertEquals(listOf("h-last-year"), earlierRows.map { it.text("id") })
        assertEquals("0.5 days" to listOf("0.5 days"), earlier.totalText to earlier.rowDaysTexts)

        val beforeTheFirstDay = ready(report("mia", "ollie", year = "2024-01-01"))
        assertEquals(listOf("2026-01-01", "2025-01-01"), beforeTheFirstDay.years.map { it.text("startDayKey") })
        assertEquals("2026-01-01", beforeTheFirstDay.selected?.text("startDayKey"))
        val rows = (beforeTheFirstDay.report?.get("rows") as JsonArray).map { it as JsonObject }
        assertTrue(rows.none { it.text("id") == "h-last-year" })
    }

    /** A start date before the oldest record is the first day (`leaveReportFirstDayKey`, iOS `employmentStartDate`). */
    @Test fun theStartDateBeforeTheOldestRecordIsTheFirstDay() = runTest(timeout = 120.seconds) {
        val s = ready(report("mia", "ollie", stored(ollie("employmentStartDate" to "2024-02-01"))))
        assertEquals(listOf("2026-01-01", "2025-01-01", "2024-01-01"), s.years.map { it.text("startDayKey") })
        assertEquals("2026-01-01", s.selected?.text("startDayKey"))
    }

    /**
     * Known issue #103: the report's leave year is the organisation document's top-level `annualLeaveDefaults` (April to
     * March here), as iOS and web read it; a map nested under `settings` is read by neither and is ignored.
     */
    @Test fun theReportsLeaveYearIsTheTopLevelLeaveDefaults() = runTest(timeout = 120.seconds) {
        val april = mapOf("daysPerYear" to 28, "startMonth" to 4, "endMonth" to 3)
        val topLevel = doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "annualLeaveDefaults" to april)
        // Back to the leave year of Ollie's oldest record (2 June 2025), `leaveReportFirstDayKey` (1.133.0).
        assertEquals(listOf("2026-04-01", "2025-04-01"), ready(report("mia", "ollie", stored(org = topLevel))).years.map { it.text("startDayKey") })
        val nested = doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "settings" to mapOf("annualLeaveDefaults" to april))
        assertEquals(listOf("2026-01-01", "2025-01-01"), ready(report("mia", "ollie", stored(org = nested))).years.map { it.text("startDayKey") })
    }

    /**
     * Known issue #119: a PAYE person with no leave months of their own, in an April–March organisation. The roster
     * reads them with the organisation's leave defaults (`parseUserDocument`, as iOS), so their row is April–March and
     * the report counts April–March. Read without the defaults the row was January–December, and
     * `annualLeaveReportYearMonths` gave 1–12 (node, 1.122.2).
     */
    @Test fun aPayePersonWithNoMonthsOfTheirOwnHasTheOrganisationsYear() = runTest(timeout = 120.seconds) {
        val april = mapOf("daysPerYear" to 28, "startMonth" to 4, "endMonth" to 3)
        val org = doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "annualLeaveDefaults" to april)
        val s = ready(report("mia", "ollie", stored(ollie("employmentType" to "paye"), org = org)))
        assertEquals(JsonPrimitive(4), s.user["annualLeaveYearStartMonth"])
        assertEquals(JsonPrimitive(3), s.user["annualLeaveYearEndMonth"])
        // April to March, back to the year of the oldest record (`leaveReportFirstDayKey`, 1.133.0).
        assertEquals(listOf("2026-04-01", "2025-04-01"), s.years.map { it.text("startDayKey") })
    }

    /** `annualLeaveReportYearMonths`: a PAYE person with an allowance counts their own leave year. */
    @Test fun aPayePersonsOwnLeaveYear() = runTest(timeout = 120.seconds) {
        val docs = stored(ollie("employmentType" to "paye", "annualLeaveYearStartMonth" to 4, "annualLeaveYearEndMonth" to 3))
        val s = ready(report("mia", "ollie", docs))
        // Their own April–March year, back to the year of the oldest record (`leaveReportFirstDayKey`, 1.133.0).
        assertEquals(listOf("2026-04-01", "2025-04-01"), s.years.map { it.text("startDayKey") })
    }

    /** With private pay on, the employment type comes from the pay profile (iOS `AnnualLeaveEmploymentModel`). */
    @Test fun privatePayReadsThePayProfile() = runTest(timeout = 120.seconds) {
        val docs = stored(ollie("annualLeaveYearStartMonth" to 4, "annualLeaveYearEndMonth" to 3)) +
            ("organizations/orgA/payProfiles/ollie" to listOf(doc("ollie", "employmentType" to "paye")))
        val on = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))
        assertEquals("2026-04-01", ready(report("mia", "ollie", docs, config = on)).years.first().text("startDayKey"))
        // Off: the users document says self-employed, so the organisation's year.
        assertEquals("2026-01-01", ready(report("mia", "ollie", docs)).years.first().text("startDayKey"))
    }

    /** `canViewAnnualLeaveAdjustments` gates the report, as web: the subject themself, an admin, or a line manager. */
    @Test fun theReportIsForWhoMaySeeTheLeaveHistory() = runTest(timeout = 120.seconds) {
        assertTrue(report("ada", "ollie") is LeaveReportState.Ready)
        assertTrue(report("mia", "ollie") is LeaveReportState.Ready)
        assertEquals(LeaveReportState.NotOnTeam, report("ned", "ollie"))
        // The rule lets a person see their own leave history.
        assertTrue(report("ollie", "ollie") is LeaveReportState.Ready)
        assertEquals(LeaveReportState.NotOnTeam, report("ollie", "mia"))
    }

    /** The calendar's report link follows the same rule; the calendar itself stays on the Team list. */
    @Test fun theReportLinkFollowsTheRule() = runTest(timeout = 120.seconds) {
        assertEquals(true, ready(person("ada", "ollie")).canOpenReport)
        assertEquals(true, ready(person("mia", "ollie")).canOpenReport)
        assertEquals(true, ready(person("ada", "mia")).canOpenReport)
    }

    // MARK: Bank holidays (known issue #95: the region's, not an empty list)

    /** Ollie's 24–29 December, over Christmas Day and Boxing Day (GB, England & Wales by default). */
    private fun christmas() = stored().let { base ->
        base + ("holidayBookings" to base.getValue("holidayBookings") + leave("h-xmas", "ollie", "2026-12-24", "2026-12-29", "Approved"))
    }

    @Test fun theCalendarCountsWithTheBankHolidays() = runTest(timeout = 120.seconds) {
        val nager = FakeNagerDate()
        val s = ready(person("mia", "ollie", christmas(), nager = nager))
        // 24, 29 December: Christmas Day and Boxing Day are not leave, nor the weekend.
        assertEquals(2.0, s.records.first { it.record.text("id") == "h-xmas" }.days, 0.0)
        assertEquals("none", s.dayKinds.getValue("2026-12-25").text("kind"))
        assertEquals("approvedFull", s.dayKinds.getValue("2026-12-29").text("kind"))
        assertEquals("Christmas Day", s.bankHolidays["2026-12-25"])
        assertEquals(HolidayStatus.Loaded, s.bankHolidayStatus)
        // The country is the rulebook's; the years are the month's and the records' (2025's June record too).
        assertTrue(nager.asked.all { it.second == "GB" })
        assertTrue(nager.asked.map { it.first }.containsAll(listOf(2025, 2026)))
    }

    @Test fun withoutTheBankHolidaysTheCalendarSaysSo() = runTest(timeout = 120.seconds) {
        val s = ready(person("mia", "ollie", christmas(), nager = FakeNagerDate(failing = true)))
        assertEquals(HolidayStatus.Missing, s.bankHolidayStatus)
        assertTrue(s.bankHolidays.isEmpty())
        // Counted without them (as iOS with none loaded), and the page shows a notice.
        assertEquals(4.0, s.records.first { it.record.text("id") == "h-xmas" }.days, 0.0)
    }

    /** As iOS, the calendar never waits for Nager.Date: it shows at once and is counted again when they arrive. */
    @Test fun theCalendarShowsWhileTheBankHolidaysLoad() = runTest(timeout = 120.seconds) {
        // Nager.Date answers only once the calendar has shown, however long the phone takes to build it (a fixed
        // 1.5 s delay raced the first build on a slow emulator).
        val held = CompletableDeferred<Unit>()
        val (session, org, listener) = setUp("mia", christmas())
        // Cancelled when the test ends, so its listeners and timers don't outlive it.
        val scope = CoroutineScope(Dispatchers.Default)
        val data = PersonLeaveData(
            engine, org, listener, session, BankHolidays(engine, FakeNagerDate(held = held)),
            flowOf(PlatformConfigSnapshot(JsonObject(emptyMap()), fromCache = false, failed = false)), scope, nowMs = now,
        )
        val states = try {
            withContext(Dispatchers.Default) {
                data.state("ollie", 0).transformWhile {
                    emit(it)
                    if (it is PersonLeaveState.Ready) held.complete(Unit)
                    (it as? PersonLeaveState.Ready)?.bankHolidayStatus != HolidayStatus.Loaded
                }.toList()
            }.filterIsInstance<PersonLeaveState.Ready>()
        } finally {
            scope.cancel()
        }
        assertEquals(HolidayStatus.Loading, states.first().bankHolidayStatus)
        assertEquals(2.0, states.last().records.first { it.record.text("id") == "h-xmas" }.days, 0.0)
    }

    @Test fun theReportCountsWithTheBankHolidays() = runTest(timeout = 120.seconds) {
        val nager = FakeNagerDate()
        val s = ready(report("mia", "ollie", christmas(), nager = nager))
        val rows = (s.report?.get("rows") as JsonArray).map { it as JsonObject }
        assertEquals(setOf("h-approved", "h-xmas"), rows.map { it.text("id") }.toSet())
        // 3 (11–15 Dec) + 2 (24–29 Dec without Christmas and Boxing Day).
        assertEquals(5.0, (s.report.get("totalDays") as JsonPrimitive).content.toDouble(), 0.0)
        assertEquals(false, s.holidaysMissing)
        assertTrue(nager.asked.all { it.second == "GB" && it.first == 2026 })
    }

    @Test fun withoutTheBankHolidaysTheReportSaysSo() = runTest(timeout = 120.seconds) {
        val s = ready(report("mia", "ollie", christmas(), nager = FakeNagerDate(failing = true)))
        assertEquals(true, s.holidaysMissing)
        assertEquals(7.0, (s.report?.get("totalDays") as JsonPrimitive).content.toDouble(), 0.0)
    }

    /** The report is only figures: it waits for the year's bank holidays rather than show a total that changes. */
    @Test fun theReportWaitsForTheBankHolidays() = runTest(timeout = 120.seconds) {
        val (session, org, listener) = setUp("mia", christmas())
        val data = LeaveReportData(
            engine, org, listener, session, flowOf(PlatformConfigSnapshot(JsonObject(emptyMap()), fromCache = false, failed = false)),
            BankHolidays(engine, FakeNagerDate(delayMs = 1_500)), testScope(), nowMs = now,
        )
        val states = withContext(Dispatchers.Default) {
            data.state("ollie", null).transformWhile { emit(it); it is LeaveReportState.Loading }.toList()
        }
        val readies = states.filterIsInstance<LeaveReportState.Ready>()
        assertEquals(1, readies.size)
        assertEquals(5.0, (readies.single().report?.get("totalDays") as JsonPrimitive).content.toDouble(), 0.0)
    }

    // MARK: Private pay is read from the server

    private val leaveYearFromApril get() = stored(ollie("annualLeaveYearStartMonth" to 4, "annualLeaveYearEndMonth" to 3))
    private val privatePayOn = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))
    private fun payRows(fromCache: Boolean, employmentType: String) =
        PlannedRows(listOf(doc("ollie", "employmentType" to employmentType)), fromCache = fromCache, failedSources = 0)

    /** A cache-only "no document" for `platformConfig/app` is not read as private pay off: the server's answer decides. */
    @Test fun aCacheOnlyMissingConfigIsNotReadAsOff() = runTest(timeout = 120.seconds) {
        val config = flow {
            emit(PlatformConfigSnapshot(null, fromCache = true, failed = false))
            delay(300)
            emit(PlatformConfigSnapshot(privatePayOn, fromCache = false, failed = false))
        }
        val docs = leaveYearFromApril + (PAY_PATH to listOf(doc("ollie", "employmentType" to "paye")))
        val (state, _) = timedReport(docs, config, waitMs = 10_000)
        // On, the pay profile says PAYE: Ollie's own April year. Read as off at once, the users document (no employment
        // type) would have given the organisation's January year.
        assertEquals("2026-04-01", ready(state).years.first().text("startDayKey"))
    }

    /** A failed config read waits for the fallback, then reads private pay as off. */
    @Test fun aFailedConfigReadWaitsThenReadsOff() = runTest(timeout = 120.seconds) {
        val docs = leaveYearFromApril + (PAY_PATH to listOf(doc("ollie", "employmentType" to "paye")))
        val (state, elapsed) = timedReport(docs, flowOf(PlatformConfigSnapshot(null, fromCache = true, failed = true)), waitMs = 400)
        assertTrue("answered after $elapsed ms", elapsed >= 400)
        // Off: the users document (no employment type), so the organisation's January year.
        assertEquals("2026-01-01", ready(state).years.first().text("startDayKey"))
    }

    /**
     * A pay profile only the phone's cache has answered is not read: wait for the server, then read it as not read
     * (`payProfileRead: false`, so the employment is unknown and the person's own leave year counts, as iOS).
     */
    @Test fun aCacheOnlyPayProfileIsNotRead() = runTest(timeout = 120.seconds) {
        val config = flowOf(PlatformConfigSnapshot(privatePayOn, fromCache = false, failed = false))
        val (state, elapsed) = timedReport(leaveYearFromApril, config, flowOf(payRows(fromCache = true, employmentType = "self_employed")), waitMs = 400)
        assertTrue("answered after $elapsed ms", elapsed >= 400)
        // Read, self-employed would give January; not read gives Ollie's own April year.
        assertEquals("2026-04-01", ready(state).years.first().text("startDayKey"))
    }

    /** The server's answer after the cache's is read at once; the cache's own answer is never used as read. */
    @Test fun thePayProfileIsReadWhenTheServerAnswers() = runTest(timeout = 120.seconds) {
        val config = flowOf(PlatformConfigSnapshot(privatePayOn, fromCache = false, failed = false))
        val pay = flow {
            emit(payRows(fromCache = true, employmentType = "paye"))
            delay(300)
            emit(payRows(fromCache = false, employmentType = "self_employed"))
        }
        val (state, elapsed) = timedReport(leaveYearFromApril, config, pay, waitMs = 10_000)
        assertTrue("answered after $elapsed ms", elapsed < 10_000)
        // The server's self-employed answer: January (the cached PAYE answer, taken as read, would have given April).
        assertEquals("2026-01-01", ready(state).years.first().text("startDayKey"))
    }

    // MARK: The pay profile goes through the rulebook's reader (known issue #111)

    /**
     * The real engine, recording what [LeaveReportData] asks; [silent] functions answer nothing (the rulebook "can't
     * answer"). The other data classes keep the plain engine.
     */
    private class Recording(
        private val real: RulebookEngine,
        private val silent: Set<String> = emptySet(),
        /** Single calls that answer nothing (one row of a list, say), besides the [silent] functions. */
        private val silentIf: (RuleCall) -> Boolean = { false },
    ) : RulebookEngine by real {
        val asked = ConcurrentLinkedQueue<Pair<String, JsonArray>>()
        /** The functions of each trip ([batch] call), in order. */
        val trips = ConcurrentLinkedQueue<List<String>>()
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            calls.forEach { asked += it.function to it.args }
            trips += calls.map { it.function }
            fun quiet(c: RuleCall) = c.function in silent || silentIf(c)
            if (calls.none(::quiet)) return real.batch(calls)
            return calls.map { if (quiet(it)) RuleAnswer.NoAnswer("test: ${it.function} silent") else real.batch(listOf(it)).single() }
        }
        fun argsOf(function: String): List<JsonArray> = asked.filter { it.first == function }.map { it.second }
    }

    private suspend fun recordedReport(rulebook: Recording, docs: Map<String, List<StoredDocument>>): LeaveReportState {
        val (session, org, listener) = setUp("mia", docs, privatePayOn)
        val data = LeaveReportData(
            rulebook, org, listener, session, flowOf(PlatformConfigSnapshot(privatePayOn, fromCache = false, failed = false)),
            BankHolidays(engine, FakeNagerDate()), testScope(), nowMs = now,
        )
        return data.state("ollie", null).first { it !is LeaveReportState.Loading }
    }

    /**
     * The report reads the pay profile with `parsePayProfileDocument(id, data)` and hands the reader's answer to
     * `annualLeaveEmploymentInput`, as Annual leave and My Profile do: a key the reader doesn't keep never reaches the rule.
     */
    @Test fun thePayProfileGoesThroughTheRulebooksReader() = runTest(timeout = 120.seconds) {
        val rulebook = Recording(engine)
        val docs = leaveYearFromApril + (PAY_PATH to listOf(doc("ollie", "employmentType" to "paye", "notAPayField" to "x")))
        val state = withContext(Dispatchers.Default) { recordedReport(rulebook, docs) }
        // The pay profile says PAYE: Ollie's own April year.
        assertEquals("2026-04-01", ready(state).years.first().text("startDayKey"))
        val readerArgs = rulebook.argsOf("parsePayProfileDocument")
        assertTrue("reader not asked", readerArgs.isNotEmpty())
        assertEquals(JsonPrimitive("ollie"), readerArgs.last()[0])
        val readerAnswer = (engine.call("parsePayProfileDocument", readerArgs.last()) as RuleAnswer.Value).json
        val payProfile: JsonElement? = (rulebook.argsOf("annualLeaveEmploymentInput").last()[0] as JsonObject)["payProfile"]
        assertEquals(readerAnswer, payProfile)
        val fields = (payProfile as JsonObject)["fields"] as JsonObject
        assertEquals(JsonPrimitive("paye"), fields["employmentType"])
        assertFalse("the raw document was passed", "notAPayField" in fields)
    }

    /** No answer from the pay-profile reader: "Couldn't load the rules", never the raw document or a guess. */
    @Test fun withoutAReaderAnswerTheReportSaysSo() = runTest(timeout = 120.seconds) {
        val rulebook = Recording(engine, silent = setOf("parsePayProfileDocument"))
        val docs = leaveYearFromApril + (PAY_PATH to listOf(doc("ollie", "employmentType" to "paye")))
        val state = withContext(Dispatchers.Default) { recordedReport(rulebook, docs) }
        assertEquals(LeaveReportState.RulesUnavailable, state)
        assertTrue("the rule ran without the reader", rulebook.argsOf("annualLeaveEmploymentInput").isEmpty())
    }

    private companion object {
        const val PAY_PATH = "organizations/orgA/payProfiles/ollie"
    }
}
