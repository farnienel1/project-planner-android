package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.TeamLeaveSoon
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.LeaveAdjustmentsCard
import us.projectplanner.android.rulebook.LeaveAdjustmentRow
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Annual leave from stored documents, through the readers and the leave rules (RULEBOOK §9), as the app runs them.
 * Today is Tuesday 8 December 2026 in London. Ollie (operative) reports to Mia (manager); Ada is the admin.
 */
@RunWith(AndroidJUnit4::class)
class AnnualLeaveDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    /** Every scope [data] makes, cancelled after each test so no listener or timer outlives it. */
    private val scopes = ConcurrentLinkedQueue<CoroutineScope>()

    @After fun cancelScopes() {
        scopes.forEach { it.cancel() }
        scopes.clear()
    }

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

    /**
     * The stored documents as listeners. For the [cacheFirst] keys (a collection, or a document path) the phone's cache
     * answers first with nothing; the server's rows follow after [serverDelayMs], or never when [offline].
     */
    private class Listener(
        private val stored: Map<String, List<StoredDocument>>,
        private val cacheFirst: Set<String> = emptySet(),
        private val serverDelayMs: Long = 0,
        private val offline: Boolean = false,
        /** Collections whose read failed: what the phone holds, counted as failed. */
        private val failing: Set<String> = emptySet(),
    ) : PlannedListener {
        private fun answer(keys: List<String>, rows: List<StoredDocument>): Flow<PlannedRows> =
            if (keys.none { it in cacheFirst }) flowOf(PlannedRows(rows, false, 0))
            else flow {
                emit(PlannedRows(emptyList(), fromCache = true, failedSources = 0))
                if (offline) awaitCancellation()
                delay(serverDelayMs)
                emit(PlannedRows(rows, fromCache = false, failedSources = 0))
            }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (queries.any { it.collection in failing }) flowOf(PlannedRows(emptyList(), fromCache = true, failedSources = 1))
            else answer(queries.map { it.collection }, queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id })
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = answer(listOf(path), stored[path].orEmpty())
    }

    /** Settled: the page, the bank holidays of the months shown and the balance have all answered. */
    private fun settled(s: AnnualLeaveState) = s !is AnnualLeaveState.Loading &&
        (s !is AnnualLeaveState.Ready || (s.bankHolidayStatus != HolidayStatus.Loading && s.balance != LeaveBalance.Loading))

    private val leaveSwitch = mapOf("operativeOwnLeaveOrganizationIds" to listOf("orgA"))
    private val privatePayOn = FirestoreJson.document(leaveSwitch + ("privatePayOrganizationIds" to listOf("orgA")))
    private val payPath = "organizations/orgA/payProfiles/ollie"

    private suspend fun state(
        uid: String,
        docs: Map<String, List<StoredDocument>> = stored(),
        monthOffset: Int = 0,
        nager: NagerDateSource = FakeNagerDate(),
        now: String = "2026-12-08T10:00:00Z",
    ): AnnualLeaveState.Ready {
        val result = data(uid, docs, nager = nager, nowIso = now).state(monthOffset).first(::settled)
        assertTrue("got $result", result is AnnualLeaveState.Ready)
        return result as AnnualLeaveState.Ready
    }

    /** Every state until (and with) the first that [last] accepts. */
    private suspend fun statesUntil(data: AnnualLeaveData, last: (AnnualLeaveState) -> Boolean): List<AnnualLeaveState> =
        data.state(0).transformWhile { emit(it); !last(it) }.toList()

    private suspend fun data(
        uid: String,
        docs: Map<String, List<StoredDocument>> = stored(),
        listener: PlannedListener = Listener(docs),
        nager: NagerDateSource = FakeNagerDate(),
        /** `platformConfig/app` as the balance reads it; by default the server's copy with the leave switch on. */
        config: Flow<PlatformConfigSnapshot> = flowOf(PlatformConfigSnapshot(FirestoreJson.document(leaveSwitch), fromCache = false, failed = false)),
        waitMs: Long = 5_000,
        nowIso: String = "2026-12-08T10:00:00Z",
    ): AnnualLeaveData {
        val now = { Instant.parse(nowIso).toEpochMilli() }
        val (session, org, scope) = world(uid, docs, listener, now)
        return AnnualLeaveData(engine, org, listener, session, BankHolidays(engine, nager), config, scope, nowMs = now, waitMs = waitMs)
    }

    private suspend fun world(uid: String, docs: Map<String, List<StoredDocument>>, listener: PlannedListener, now: () -> Long): Triple<Session, OrganizationData, CoroutineScope> {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
        val scope = CoroutineScope(Dispatchers.Default).also { scopes += it }
        // The leave switch on for this organisation, so an operative's own leave is read (`operativeOwnLeaveEnabled`).
        val orgConfig = MutableStateFlow<JsonObject?>(FirestoreJson.document(leaveSwitch))
        return Triple(session, OrganizationData(engine, listener, session, orgConfig, flowOf(emptyList()), scope, nowMs = now), scope)
    }

    /** iOS `holidayStore.errorMessage`: only the leave's own read says so, and the page still shows. */
    @Test fun aLeaveReadThatFailsSaysSo() = runTest(timeout = 120.seconds) {
        suspend fun ready(listener: Listener) = data("ollie", listener = listener).state(0).first(::settled) as AnnualLeaveState.Ready
        assertTrue(ready(Listener(stored(), failing = setOf("holidayBookings"))).leaveFailed)
        val other = ready(Listener(stored(), failing = setOf("operatives")))
        assertTrue(!other.leaveFailed && other.failedSources > 0)
        assertEquals(false, ready(Listener(stored())).leaveFailed)
    }

    /** Known issue #1227: leave this phone never read was "nothing upcoming" and a whole allowance left. */
    @Test fun leaveThatWasNotReadIsNotNoLeave() = runTest(timeout = 120.seconds) {
        val noSignal = Listener(stored(), cacheFirst = setOf("holidayBookings"), offline = true)
        for ((listener, said) in listOf(noSignal to NotRead.WAITING, Listener(stored(), failing = setOf("holidayBookings")) to NotRead.FAILED, Listener(stored()) to null)) {
            val s = data("ollie", listener = listener).state(0).first(::settled) as AnnualLeaveState.Ready
            assertEquals(said, s.leaveUnread)
            assertEquals("$said", said != null, s.balance == LeaveBalance.LeaveNotRead)
            assertEquals(said, s.request!!.leaveUnread)
            if (said != null) assertEquals("the form has no balance to say what is left of", null, s.request!!.balance)
        }
    }

    private fun kind(state: AnnualLeaveState.Ready, key: String) = state.dayKinds.getValue(key).text("kind")

    @Test fun myLeaveIsMineWithItsDays() = runTest(timeout = 120.seconds) {
        val s = state("ollie")
        assertEquals("2026-12-08", s.todayKey)
        assertEquals(listOf("h-approved", "h-pending", "h-rejected"), s.mine.map { it.record.text("id") })
        assertEquals(listOf(3.0, 0.5, 1.0), s.mine.map { it.days })
        assertEquals(listOf("approved", "pending", "rejected"), s.mine.map { it.record.text("status") })
    }

    /**
     * Parity A61: "Upcoming leave" and "Your requests" are `leavePhoneLists`' over the stored documents, from the
     * organisation's today, with its headings, words and buttons. Finished leave is in neither.
     */
    @Test fun myListsAreTheRulebooks() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + ("holidayBookings" to base.getValue("holidayBookings") + leave("h-over", "ollie", "2026-12-07", "2026-12-07", "Approved"))
        val s = state("ollie", docs)
        val upcoming = s.lists.upcoming
        assertEquals("Upcoming leave", upcoming.title)
        assertEquals(listOf("h-approved", "h-pending"), upcoming.rows.map { it.id })
        assertEquals(listOf("Fri 11 Dec – Tue 15 Dec · 3 days", "Fri 18 Dec · AM"), upcoming.rows.map { it.title })
        assertEquals(listOf("Full day" to "Approved", "AM" to "Pending approval"), upcoming.rows.map { it.slotText to it.statusText })
        assertEquals("Your requests", s.lists.requests.title)
        assertEquals("latest first", listOf("h-rejected" to "Rejected", "h-pending" to "Pending approval"), s.lists.requests.rows.map { it.id to it.statusText })
        assertTrue("no buttons there", s.lists.requests.rows.all { it.action == "none" })
        assertTrue("the finished record is still read", s.mine.any { it.record.text("id") == "h-over" })
    }

    /** Each day's colour is `leaveCalendarDayColour`'s: leave, a request, a weekend, a bank holiday, and a picked day. */
    @Test fun theCalendarsColoursAreTheRulebooks() = runTest(timeout = 120.seconds) {
        val s = state("ollie", christmas())
        fun plain(day: String) = s.dayColours.getValue(day).plain
        assertEquals(s.dayKinds.keys, s.dayColours.keys)
        assertEquals("approvedFull", plain("2026-12-11"))
        assertEquals("pending", plain("2026-12-18"))
        assertEquals("weekend", plain("2026-12-12"))
        assertEquals("bankHoliday", plain("2026-12-25"))
        assertEquals("none", plain("2026-12-21"))
        assertTrue("a picked day", s.dayColours.values.all { it.picked == "selected" })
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
        // Cell shading for both months (known issue #116): the rulebook's `isWeekendDayKey`, not Kotlin's.
        assertEquals(setOf("2026-12-05", "2026-12-06", "2026-12-12", "2026-12-13", "2026-12-19", "2026-12-20", "2026-12-26", "2026-12-27"), s.weekendDayKeys)
    }

    /** 1.198.0 (P956): Ollie asks for leave, so an approved half day of theirs is fixed and a waiting one is not. */
    @Test fun anApprovedHalfDayOfSomebodyWhoAsksIsFixed() = runTest(timeout = 120.seconds) {
        val docs = stored() + ("holidayBookings" to stored().getValue("holidayBookings") + leave("h-half", "ollie", "2026-12-16", "2026-12-16", "Approved", slot = "PM"))
        val s = state("ollie", docs)
        assertEquals("approvedHalf" to "pendingHalf", kind(s, "2026-12-16") to kind(s, "2026-12-18"))
        assertEquals(setOf("h-half"), s.fixedSlotRecordIds)
    }

    @Test fun theMonthMovesFromTheOrganisationsToday() = runTest(timeout = 120.seconds) {
        val s = state("ollie", monthOffset = 2)
        assertEquals("2027-02", s.monthKey)
        assertEquals(28, s.dayKinds.size)
    }

    @Test fun theLeaveYearIsTheOrganisations() = runTest(timeout = 120.seconds) {
        assertEquals("2026-01-01" to "2026-12-31", state("ollie").let { it.yearStartKey to it.yearEndKey })
        // The organisation document's top-level `annualLeaveDefaults`, as iOS and web read it (known issue #103).
        val april = doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "annualLeaveDefaults" to mapOf("daysPerYear" to 28, "startMonth" to 4, "endMonth" to 3))
        assertEquals("2026-04-01" to "2027-03-31", state("ollie", stored(april)).let { it.yearStartKey to it.yearEndKey })
    }

    /** Known issue #103: a map under `settings` is read by neither iOS nor web, so the leave year stays the default. */
    @Test fun nestedSettingsLeaveDefaultsAreNotRead() = runTest(timeout = 120.seconds) {
        val nested = doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "settings" to mapOf("annualLeaveDefaults" to mapOf("daysPerYear" to 28, "startMonth" to 4, "endMonth" to 3)))
        assertEquals("2026-01-01" to "2026-12-31", state("ollie", stored(nested)).let { it.yearStartKey to it.yearEndKey })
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
        // The "Waiting for you" card in the rulebook's words (1.144.0, P20): its day, `leaveDaysInRange` over it (a morning), nobody else off.
        assertEquals(
            mapOf("h-pending" to LeaveRecordWords("Fri 18 Dec", "0.5 days", "AM", LeaveRowStatusAnswer("pending", "Awaiting approval", "amber"), 0.5)),
            s.waitingWords,
        )
        assertEquals(mapOf("h-pending" to ""), s.alsoOff)
        assertEquals("Jan 2026 – Dec 2026", s.yearLabel)
        assertEquals(listOf("h-mia"), s.mine.map { it.record.text("id") })
        assertEquals("Nobody reports to you yet. People you line-manage appear here.", s.teamEmptyMessage)
    }

    /** Bob, who reports to Mia too: off on Ollie's day (approved), and asking for one of Ollie's own days. */
    private fun withBob(): Map<String, List<StoredDocument>> {
        val base = stored()
        return base + mapOf(
            "users" to base.getValue("users") + doc("bob", "organizationId" to "orgA", "email" to "bob@example.test", "role" to "operative", "firstName" to "Bob", "surname" to "Fox", "passwordSet" to true, "assignedManagerUserIds" to listOf("mia")),
            "holidayBookings" to base.getValue("holidayBookings") + listOf(
                leave("h-bob", "bob", "2026-12-18", "2026-12-18", "Approved"),
                leave("h-bob2", "bob", "2026-12-11", "2026-12-11", "Pending"),
            ),
        )
    }

    /** Parity A62, `leaveAlsoOff`: the others with the same line manager who are off that day, approved leave only. */
    @Test fun aRequestNamesWhoElseIsOff() = runTest(timeout = 120.seconds) {
        val s = state("mia", withBob())
        assertEquals(mapOf("h-pending" to "Also off: Bob Fox", "h-bob2" to "Also off: Ollie Op"), s.alsoOff)
        // Mia is off on the 22nd, but she is Ollie's manager, not a colleague with the same one.
        val base = stored()
        val onMiasDay = base + ("holidayBookings" to base.getValue("holidayBookings") + leave("h-22", "ollie", "2026-12-22", "2026-12-22", "Pending"))
        assertEquals("", state("mia", onMiasDay).alsoOff.getValue("h-22"))
    }

    /**
     * A colleague with two accounts on one email is named once, whichever of them the leave is under, and is asked about as
     * the roster's person (`rosterPeople`: the signed-in account). The old invite, read first, reports to someone else.
     */
    @Test fun whoElseIsOffNamesAPersonOnce() = runTest(timeout = 120.seconds) {
        val base = withBob()
        val docs = base + mapOf(
            "users" to listOf(doc("old-ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to false, "assignedManagerUserIds" to listOf("ada"))) + base.getValue("users"),
            "holidayBookings" to base.getValue("holidayBookings") + leave("h-old", "old-ollie", "2026-12-29", "2026-12-29", "Approved") +
                leave("h-bob3", "bob", "2026-12-29", "2026-12-29", "Pending"),
        )
        val s = state("mia", docs)
        assertEquals("Also off: Ollie Op", s.alsoOff.getValue("h-bob3"))
        assertEquals("Also off: Ollie Op", s.alsoOff.getValue("h-bob2"))
    }

    /** "Also off" finds leave filed under the colleague's catalogue operative row (`bookingIdsForAccount`). */
    @Test fun whoElseIsOffIncludesLeaveUnderAnOperativeRow() = runTest(timeout = 120.seconds) {
        val base = withBob()
        val docs = base + mapOf(
            "operatives" to listOf(doc("op-bob", "email" to "bob@example.test", "firstName" to "Bob", "lastName" to "Fox")),
            "holidayBookings" to stored().getValue("holidayBookings") +
                doc("h-op", "operativeId" to "op-bob", "startDate" to day("2026-12-18"), "endDate" to day("2026-12-18"), "status" to "Approved", "timeSlot" to "FULL DAY"),
        )
        val s = state("mia", docs)
        assertEquals("Also off: Bob Fox", s.alsoOff.getValue("h-pending"))
        assertEquals(setOf("ollie", "bob"), s.teamSoon.soonIds.toSet())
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

    /** Parity A42: the Tasks hub's "Annual leave approvals" is the Team page's queue, for whoever the rulebook lets decide. */
    @Test fun theTasksHubListsTheSameRequestsAsTheTeamPage() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + ("holidayBookings" to base.getValue("holidayBookings") + leave("h-mia-asks", "mia", "2026-12-23", "2026-12-23", "Pending"))
        suspend fun hub(uid: String): LeaveApprovalsState.Ready {
            val (session, org) = world(uid, docs, Listener(docs)) { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
            return LeaveApprovalsData(engine, org, session).state.first { it != LeaveApprovalsState.Loading } as LeaveApprovalsState.Ready
        }
        for (uid in listOf("ada", "mia", "ollie")) assertEquals(uid, state(uid, docs).waiting, hub(uid).waiting)
        assertEquals("an admin decides everybody's", setOf("h-pending", "h-mia-asks"), hub("ada").waiting.map { it.text("id") }.toSet())
        assertEquals("their line manager theirs, never her own", listOf("h-pending"), hub("mia").waiting.map { it.text("id") })
        assertTrue("an operative nobody's", hub("ollie").waiting.isEmpty())
        assertEquals("Fri 18 Dec", hub("mia").words.getValue("h-pending").spanText)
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
        // Each day's colour (`leaveCalendarDayColour`) and words (`englishDayKeyText`).
        assertEquals(s.teamDays.keys, s.teamDayColours.keys)
        assertEquals(
            listOf("teamOne", "weekend", "teamOnePending", "none"),
            listOf("2026-12-11", "2026-12-12", "2026-12-18", "2026-12-21").map(s.teamDayColours::getValue),
        )
        assertEquals("Tue 8 Dec", s.teamDayTitles.getValue("2026-12-08"))
        // Nobody today; Ollie's approved days start within the rulebook's two weeks.
        assertEquals(TeamLeaveSoon(emptyList(), listOf("ollie"), 0, 1, "1 soon"), s.teamSoon)
    }

    /** Two or more on a day: blue, and blue with a request in it when any of them is still waiting. */
    @Test fun aDayWithTwoAwayHasItsOwnColour() = runTest(timeout = 120.seconds) {
        val s = state("mia", withBob())
        assertEquals(listOf("teamManyPending", "teamManyPending"), listOf("2026-12-11", "2026-12-18").map(s.teamDayColours::getValue))
        val base = stored()
        val both = withBob() + ("holidayBookings" to base.getValue("holidayBookings") + leave("h-bob", "bob", "2026-12-14", "2026-12-14", "Approved"))
        assertEquals("teamMany", state("mia", both).teamDayColours.getValue("2026-12-14"))
        assertEquals("2 soon", s.teamSoon.soonText)
    }

    /** A bank holiday on the Team calendar is the rulebook's colour too. */
    @Test fun aBankHolidayOnTheTeamCalendar() = runTest(timeout = 120.seconds) {
        assertEquals("bankHoliday", state("mia", christmas()).teamDayColours.getValue("2026-12-25"))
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
        val soon = state("mia", docs).teamSoon
        assertEquals(1, soon.awayTodayCount)
        // Away today and again on Friday: one person.
        assertEquals("1 soon", soon.soonText)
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

    private val withNewYear = FakeNagerDate(rows = FakeNagerDate.GB_2026 + FakeNagerDate.row("2027-01-01", "New Year's Day"))

    /**
     * Leave running into next year is counted with next year's bank holidays, on My leave and on "Waiting for you": Thursday
     * 31 December to Monday 4 January is two days, not three (Friday 1 January is a bank holiday).
     */
    @Test fun leaveAcrossNewYearLeavesOutNextYearsBankHoliday() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + ("holidayBookings" to base.getValue("holidayBookings") + leave("h-ny", "ollie", "2026-12-31", "2027-01-04", "Pending"))
        val mine = state("ollie", docs, nager = withNewYear)
        assertEquals(HolidayStatus.Loaded, mine.bankHolidayStatus)
        assertEquals(2.0, mine.mine.first { it.record.text("id") == "h-ny" }.days, 0.0)
        assertEquals("Thu 31 Dec – Mon 4 Jan · 2 days", mine.lists.upcoming.rows.first { it.id == "h-ny" }.title)
        assertEquals("2 days", state("mia", docs, nager = withNewYear).waitingWords.getValue("h-ny").daysText)
        // Next year's could not be had: the page says so, never a quiet count without them.
        assertEquals(HolidayStatus.Missing, state("mia", docs, nager = FakeNagerDate(failingYears = setOf(2027))).bankHolidayStatus)
    }

    /**
     * Hand-off 1.201.0, point 8: "Remaining after" is of the leave year the request's first day is in. Ollie, PAYE with 25
     * days: this year 3 are taken and half a day waits (21.5 left); of next year only the request itself is off, Monday 4
     * January, as Friday 1 January is a bank holiday (24 left). His own balance on the list stays today's.
     */
    @Test fun whatIsLeftAfterARequestIsOfItsOwnLeaveYear() = runTest(timeout = 120.seconds) {
        val base = christmas()
        val docs = base + ("holidayBookings" to stored().getValue("holidayBookings") + leave("h-ny", "ollie", "2027-01-01", "2027-01-04", "Pending"))
        val data = data("mia", docs, nager = withNewYear)
        val basis = (data.state(0).first(::settled) as AnnualLeaveState.Ready).team
        val shown = data.teamFigures(flowOf(basis)).first { it is TeamFigures.Ready && it.remainingAfter.size == 2 } as TeamFigures.Ready
        assertEquals(mapOf("h-pending" to "Remaining after: 21.5 of 25", "h-ny" to "Remaining after: 24 of 25"), shown.remainingAfter)
        assertEquals("21.5", shown.balances.getValue("ollie").figureText)
    }

    /** The two weeks `teamLeaveSoon` looks ahead can reach next year: on 18 December, leave from Friday 1 January (a bank holiday) starts on the 4th. */
    @Test fun awaySoonKnowsNextYearsBankHoliday() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + ("holidayBookings" to base.getValue("holidayBookings") + leave("h-ny", "ollie", "2027-01-01", "2027-01-04", "Approved"))
        assertEquals("0 soon", state("mia", docs, nager = withNewYear, now = "2026-12-18T10:00:00Z").teamSoon.soonText)
    }

    @Test fun bankHolidaysAreNotLeaveDays() = runTest(timeout = 120.seconds) {
        val s = state("ollie", christmas())
        assertEquals(2.0, s.mine.first { it.record.text("id") == "h-xmas" }.days, 0.0)
        assertEquals("approvedFull", kind(s, "2026-12-24"))
        assertEquals("none", kind(s, "2026-12-25"))
        assertEquals("Christmas Day", s.bankHolidays["2026-12-25"])
        // England & Wales by default: Scotland's own day is not one.
        assertEquals(null, s.bankHolidays["2026-11-30"])
        assertEquals(HolidayStatus.Loaded, s.bankHolidayStatus)
    }

    /**
     * Parity A61: the manager's decision note, as `parseHolidayDecisionNote` reads it and, since 1.133.0 (P159),
     * `leaveDecisionNoteText` words it: "Manager note: …" on any status, nothing for a blank note. iOS `HolidayRowView`
     * shows `leaveDecisionNoteText(parseHolidayDecisionNote(booking.decisionNote))` as it is, so the row carries the
     * rulebook's whole text (with the label) and the screen adds nothing.
     */
    @Test fun myRecordsCarryTheDecisionNote() = runTest(timeout = 120.seconds) {
        val base = stored()
        val docs = base + ("holidayBookings" to base.getValue("holidayBookings").map { stored ->
            when (stored.id) {
                "h-rejected" -> StoredDocument(stored.id, JsonObject(stored.data + ("decisionNote" to JsonPrimitive("  Too many off that week  "))))
                // The reader also takes a `note` field; a blank one is no note.
                "h-approved" -> StoredDocument(stored.id, JsonObject(stored.data + ("note" to JsonPrimitive("   "))))
                // A pending request's note is passed through too: the data layer adds no status check.
                "h-pending" -> StoredDocument(stored.id, JsonObject(stored.data + ("decisionNote" to JsonPrimitive("Asked again"))))
                else -> stored
            }
        })
        val s = state("ollie", docs)
        val notes = (s.lists.upcoming.rows + s.lists.requests.rows).associate { it.id to it.noteText }
        assertEquals("Manager note: Too many off that week", notes["h-rejected"])
        assertEquals("", notes["h-approved"])
        assertEquals("Manager note: Asked again", notes["h-pending"])
    }

    @Test fun theBalanceCountsWithTheBankHolidays() = runTest(timeout = 120.seconds) {
        val nager = FakeNagerDate()
        val s = state("ollie", christmas(), nager = nager)
        val shown = s.balance as LeaveBalance.Shown
        fun n(key: String) = (shown.balance[key] as JsonPrimitive).content.toDouble()
        assertEquals(true, (shown.balance["hasAllowance"] as JsonPrimitive).content.toBoolean())
        // 3 days (11–15 Dec) + 2 days (24–29 Dec, Christmas and Boxing Day left out) taken; half a day waiting.
        assertEquals(5.0, n("allowanceTaken"), 0.0001)
        assertEquals(0.5, n("allowancePending"), 0.0001)
        assertEquals(19.5, n("remaining"), 0.0001)
        assertEquals(null, shown.adjustmentLabel)
        // The country asked for is the rulebook's (GB), for the years the balance and the month need.
        assertTrue(nager.asked.all { it.second == "GB" })
        assertTrue(nager.asked.any { it.first == 2026 })
    }

    /**
     * Known issue #103: the allowance is the organisation document's top-level `annualLeaveDefaults.daysPerYear` (30),
     * not a stray `settings.annualLeaveDefaults` (99). Ollie stores no allowance of his own.
     */
    @Test fun theAllowanceIsTheTopLevelLeaveDefaults() = runTest(timeout = 120.seconds) {
        val org = doc("orgA", "name" to "Acme Build", "countryCode" to "GB",
            "annualLeaveDefaults" to mapOf("daysPerYear" to 30, "startMonth" to 1, "endMonth" to 12),
            "settings" to mapOf("annualLeaveDefaults" to mapOf("daysPerYear" to 99, "startMonth" to 1, "endMonth" to 12)))
        val shown = state("ollie", christmas(org)).balance as LeaveBalance.Shown
        // 30 − 5 taken − 0.5 waiting.
        assertEquals(24.5, (shown.balance["remaining"] as JsonPrimitive).content.toDouble(), 0.0001)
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

    /**
     * The read rule lets a person read only adjustments filed under their own id: a query under any other id is refused
     * (no rows, one failed source). Records every adjustments query.
     */
    private class OwnIdOnly(private val inner: PlannedListener, private val uid: String) : PlannedListener by inner {
        val adjustmentQueries = ConcurrentLinkedQueue<PlannedQuery>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val mine = queries.filter { it.collection == "annualLeaveAdjustments" }
            adjustmentQueries += mine
            if (mine.any { it !is PlannedQuery.Where || it.values != listOf(uid) }) return flowOf(PlannedRows(emptyList(), false, 1))
            return inner.listen(organizationId, queries, dateFromMs)
        }
    }

    /**
     * Ollie went by "ollie-old" before (`formerUserIds`). My leave reads his adjustments under his own id only, as iOS
     * `HolidayView` and web `PersonalLeave`: a query under the former id would be refused and hide his balance. The
     * balance shows, with his adjustment.
     */
    @Test fun myAdjustmentsAreReadUnderMyOwnIdOnly() = runTest(timeout = 120.seconds) {
        val base = christmas()
        val docs = base + mapOf(
            "users" to base.getValue("users").map { if (it.id == "ollie") StoredDocument("ollie", JsonObject(it.data + ("formerUserIds" to JsonArray(listOf(JsonPrimitive("ollie-old")))))) else it },
            "annualLeaveAdjustments" to listOf(
                doc("adj-1", "userId" to "ollie", "days" to 2, "reason" to "Long service", "yearKey" to "2026-01-01", "createdBy" to "ada"),
            ),
        )
        val listener = OwnIdOnly(Listener(docs), "ollie")
        val result = data("ollie", docs, listener = listener).state(0).first(::settled)
        val shown = (result as AnnualLeaveState.Ready).balance
        assertTrue("got $shown", shown is LeaveBalance.Shown)
        assertEquals("+2 days", (shown as LeaveBalance.Shown).adjustmentLabel)
        assertEquals(listOf("adj-1"), shown.adjustments?.rows?.map { it.id })
        assertEquals(setOf(PlannedQuery.Where("annualLeaveAdjustments", "userId", "==", listOf("ollie"))), listener.adjustmentQueries.toSet())
    }

    /**
     * My leave's adjustments card (iOS `HolidayView` → `AnnualLeaveAdjustmentsCard(showAuthor: false)`): the person sees
     * this leave year's adjustments (amount, reason, the organisation's day), oldest first, never who made them; last
     * year's are left out.
     */
    @Test fun myAdjustmentsCardHasNoAuthor() = runTest(timeout = 120.seconds) {
        val docs = christmas() + ("annualLeaveAdjustments" to listOf(
            doc("adj-2", "userId" to "ollie", "days" to -1, "reason" to "Correction", "yearKey" to "2026-01-01", "createdBy" to "ada",
                "createdAt" to Timestamp(Instant.parse("2026-10-05T08:00:00Z").epochSecond, 0)),
            doc("adj-1", "userId" to "ollie", "days" to 2, "reason" to "Long service", "yearKey" to "2026-01-01", "createdBy" to "ada",
                "createdAt" to Timestamp(Instant.parse("2026-09-01T08:00:00Z").epochSecond, 0)),
            doc("adj-old", "userId" to "ollie", "days" to 3, "reason" to "Last year", "yearKey" to "2025-01-01", "createdBy" to "ada"),
        ))
        val shown = state("ollie", docs).balance as LeaveBalance.Shown
        // One rulebook answer, `annualLeaveAdjustmentsCard` (P50): exactly this leave year, oldest first, no author.
        assertEquals("Adjustments this leave year", shown.adjustments?.title)
        assertEquals(
            listOf(
                LeaveAdjustmentRow("adj-1", "+2 days", negative = false, reason = "Long service", caption = "1 Sept 2026"),
                LeaveAdjustmentRow("adj-2", "−1 day", negative = true, reason = "Correction", caption = "5 Oct 2026"),
            ),
            shown.adjustments?.rows,
        )
    }

    @Test fun withoutTheBankHolidaysTheBalanceIsHidden() = runTest(timeout = 120.seconds) {
        val s = state("ollie", christmas(), nager = FakeNagerDate(failing = true))
        assertEquals(LeaveBalance.HolidaysMissing, s.balance)
        assertEquals(HolidayStatus.Missing, s.bankHolidayStatus)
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

    // MARK: Slow and cache-only sources (review fixes): the page never waits for the balance's own reads

    private fun ready(s: AnnualLeaveState) = s as? AnnualLeaveState.Ready

    /** A balance wait no test lasts long enough to reach (an hour). */
    private val NEVER_MS = 3_600_000L

    /**
     * Offline with no saved pay record: the page shows at once; only the balance waits, then counts the whole year as the
     * website and the iPhone do (`payProfileRead` false, known issue #30), never the stripped users document.
     *
     * Two parts, because the balance's wait runs on the clock while the page's first build takes as long as the engine
     * does: with a 1 s wait, a slow first build (a cold engine on a busy emulator) can finish after the wait is over,
     * so its first page already has the figure. That is right (the page still never waited), so the first part
     * proves "never held" with a wait that can't end during the test, and the second checks where a short wait ends.
     */
    @Test fun anOfflinePayRecordNeverHoldsThePage() = runTest(timeout = 120.seconds) {
        // The users document holds no employment type, as while `privatePay` is on: read as it is, there would be no allowance.
        val docs = christmas() + ("users" to stored().getValue("users")) + (payPath to listOf(doc("ollie", "employmentType" to "paye")))
        val switchesOn = flowOf(PlatformConfigSnapshot(privatePayOn, fromCache = false, failed = false))
        val offline = Listener(docs, cacheFirst = setOf(payPath), offline = true)

        // The pay record never answers and its wait can't run out: the page shows anyway, with the leave and the
        // balance waiting. Had the page waited for the pay record, no Ready would come and the test would time out.
        val waiting = data("ollie", docs, offline, config = switchesOn, waitMs = NEVER_MS)
        val shown = waiting.state(0).first { it is AnnualLeaveState.Ready } as AnnualLeaveState.Ready
        assertEquals(LeaveBalance.Loading, shown.balance)
        assertTrue("the leave shows while the balance waits", shown.mine.any { it.record.text("id") == "h-xmas" })

        // After a short wait the pay record counts as not read: the rulebook's balance over the whole year.
        val states = statesUntil(data("ollie", docs, offline, config = switchesOn, waitMs = 1_000)) { ready(it)?.balance is LeaveBalance.Shown }
        assertTrue("the leave still shows", ready(states.last())!!.mine.any { it.record.text("id") == "h-xmas" })
        val balance = (ready(states.last())!!.balance as LeaveBalance.Shown).balance
        assertEquals(JsonPrimitive(true), balance["hasAllowance"])
        assertEquals(19.5, (balance["remaining"] as JsonPrimitive).content.toDouble(), 0.0001)
    }

    /** The pay record only in the phone's cache at first: the balance waits for the server, never "no pay record". */
    @Test fun aCachedPayRecordWaitsForTheServer() = runTest(timeout = 120.seconds) {
        val docs = christmas() + (payPath to listOf(doc("ollie", "employmentType" to "paye")))
        val data = data("ollie", docs, Listener(docs, cacheFirst = setOf(payPath), serverDelayMs = 300),
            config = flowOf(PlatformConfigSnapshot(privatePayOn, fromCache = false, failed = false)))
        val states = statesUntil(data) { ready(it)?.balance is LeaveBalance.Shown }
        assertEquals(19.5, ((ready(states.last())!!.balance as LeaveBalance.Shown).balance["remaining"] as JsonPrimitive).content.toDouble(), 0.0001)
    }

    /** A cache miss on `platformConfig/app` is not "privatePay off": the balance waits until the server answers. */
    @Test fun aCacheMissOnTheSwitchesIsNotOff() = runTest(timeout = 120.seconds) {
        val docs = christmas() + (payPath to listOf(doc("ollie", "employmentType" to "paye")))
        val config = MutableStateFlow(PlatformConfigSnapshot(null, fromCache = true, failed = false))
        // A wait that can't run out here, so the first page's balance can only be "waiting", however slow the build.
        val data = data("ollie", docs, config = config, waitMs = NEVER_MS)
        val first = data.state(0).first { it is AnnualLeaveState.Ready } as AnnualLeaveState.Ready
        assertEquals(LeaveBalance.Loading, first.balance)
        config.value = PlatformConfigSnapshot(privatePayOn, fromCache = false, failed = false)
        assertTrue(data.state(0).first { ready(it)?.balance is LeaveBalance.Shown } is AnnualLeaveState.Ready)
    }

    /** No answer on the switches within the wait: the users document's own fields, as the website and the iPhone (#30). */
    @Test fun switchesThatNeverAnswerReadTheUsersDocument() = runTest(timeout = 120.seconds) {
        val data = data("ollie", christmas(), config = flowOf(PlatformConfigSnapshot(null, fromCache = true, failed = false)), waitMs = 1_000)
        val states = statesUntil(data) { ready(it)?.balance is LeaveBalance.Shown }
        assertEquals(19.5, ((ready(states.last())!!.balance as LeaveBalance.Shown).balance["remaining"] as JsonPrimitive).content.toDouble(), 0.0001)
    }

    private val adjusted = christmas() + ("annualLeaveAdjustments" to listOf(
        doc("adj-1", "userId" to "ollie", "days" to 2, "reason" to "Long service", "yearKey" to "2026-01-01", "createdBy" to "ada"),
    ))

    /** Adjustments the phone's cache has none of are unknown, not "none": no balance until the server answers. */
    @Test fun cacheEmptyAdjustmentsAreNotFinal() = runTest(timeout = 120.seconds) {
        val data = data("ollie", adjusted, Listener(adjusted, cacheFirst = setOf("annualLeaveAdjustments"), serverDelayMs = 300))
        val states = statesUntil(data) { ready(it)?.balance is LeaveBalance.Shown }
        val shown = ready(states.last())!!.balance as LeaveBalance.Shown
        assertEquals("+2 days", shown.adjustmentLabel)
        assertEquals(21.5, (shown.balance["remaining"] as JsonPrimitive).content.toDouble(), 0.0001)
    }

    /**
     * Known issue #1241: after some seconds away the lists are read again, and the balance stands meanwhile. Here the second
     * read of the adjustments never answers and the wait can't run out: without the last answer the balance would end "waiting".
     */
    @Test fun theBalanceStandsWhileItIsReadAgain() = runTest(timeout = 120.seconds) {
        val stored = Listener(adjusted)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val once = object : PlannedListener by stored {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
                if (queries.any { it.collection == "annualLeaveAdjustments" } && reads.incrementAndGet() > 1) kotlinx.coroutines.flow.flow { awaitCancellation() }
                else stored.listen(organizationId, queries, dateFromMs)
        }
        val data = data("ollie", adjusted, once, waitMs = NEVER_MS)
        val before = ready(data.state(0).first { ready(it)?.balance is LeaveBalance.Shown })!!.balance
        withContext(Dispatchers.Default) {
            delay(6_000)
            // What was last shown is there first; what the second read leaves on the page is what counts.
            val shown = mutableListOf<LeaveBalance?>()
            withTimeoutOrNull(15_000) { data.state(0).collect { state -> ready(state)?.let { shown += it.balance } } }
            assertEquals(before, shown.last())
        }
        assertTrue("read again", reads.get() > 1)
    }

    @Test fun adjustmentsOnlyFromAnEmptyCacheAreSaidToHaveFailed() = runTest(timeout = 120.seconds) {
        val data = data("ollie", adjusted, Listener(adjusted, cacheFirst = setOf("annualLeaveAdjustments"), offline = true), waitMs = 1_000)
        val states = statesUntil(data) { ready(it)?.balance == LeaveBalance.AdjustmentsFailed }
        assertTrue(states.none { ready(it)?.balance is LeaveBalance.Shown })
    }

    /** A slow Nager.Date: the page shows first (holidays loading), the balance follows when they arrive. */
    @Test fun slowBankHolidaysNeverHoldThePage() = runTest(timeout = 120.seconds) {
        // Nager.Date answers only once the page has shown (not after a fixed 4 s, which a slow first build could outlast).
        val held = CompletableDeferred<Unit>()
        val data = data("ollie", christmas(), nager = FakeNagerDate(held = held))
        val first = data.state(0).first { it is AnnualLeaveState.Ready } as AnnualLeaveState.Ready
        assertEquals(HolidayStatus.Loading, first.bankHolidayStatus)
        assertEquals(LeaveBalance.Loading, first.balance)
        held.complete(Unit)
        val later = data.state(0).first(::settled) as AnnualLeaveState.Ready
        assertEquals(HolidayStatus.Loaded, later.bankHolidayStatus)
        assertEquals(2.0, later.mine.first { it.record.text("id") == "h-xmas" }.days, 0.0)
        assertEquals(19.5, ((later.balance as LeaveBalance.Shown).balance["remaining"] as JsonPrimitive).content.toDouble(), 0.0001)
    }

    /**
     * Known issue #29: a country the bank holiday service has no list for (404) has no bank holidays, so the balance is
     * shown. It was hidden, as if the list had not loaded.
     */
    @Test fun aCountryWithNoBankHolidayListHasABalance() = runTest(timeout = 120.seconds) {
        val asked = ConcurrentLinkedQueue<String>()
        val service = HttpNagerDateSource(engine, cacheDir = null, http = HttpClient { url, _, _ -> asked += url; HttpAnswer(404, emptyMap(), ByteArray(0)) })
        val org = doc("orgA", "name" to "Acme Build", "countryCode" to "AE", "bankHolidayRegionId" to "AE",
            "annualLeaveDefaults" to mapOf("daysPerYear" to 25, "startMonth" to 1, "endMonth" to 12))
        val s = state("ollie", christmas(org), nager = service)
        assertTrue("$asked", asked.isNotEmpty() && asked.all { it.endsWith("/AE") })
        assertEquals(HolidayStatus.Loaded, s.bankHolidayStatus)
        assertTrue(s.bankHolidays.isEmpty())
        // Thu 24 to Tue 29 December is four working days there: 25 − (3 + 4) taken − 0.5 waiting.
        assertEquals(4.0, s.mine.first { it.record.text("id") == "h-xmas" }.days, 0.0)
        assertEquals(17.5, ((s.balance as LeaveBalance.Shown).balance["remaining"] as JsonPrimitive).content.toDouble(), 0.0001)
    }

    /** Browsing to a year whose holidays can't be had hides them there, never the balance of this leave year. */
    @Test fun anUncachedYearElsewhereKeepsTheBalance() = runTest(timeout = 120.seconds) {
        val s = state("ollie", christmas(), monthOffset = 14, nager = FakeNagerDate(failingYears = setOf(2028)))
        assertEquals("2028-02", s.monthKey)
        assertEquals(HolidayStatus.Missing, s.bankHolidayStatus)
        assertTrue(s.balance is LeaveBalance.Shown)
    }

    /** Pull to refresh (iOS `reloadBankHolidays(forceRefresh: true)`): years that could not be had are asked for again. */
    @Test fun aPullAsksForMissingBankHolidaysAgain() = runTest(timeout = 120.seconds) {
        val nager = object : NagerDateSource {
            @Volatile var down = true
            private val real = FakeNagerDate()
            override suspend fun publicHolidays(year: Int, country: String): JsonArray? =
                if (down) null else real.publicHolidays(year, country)
        }
        val data = data("ollie", christmas(), nager = nager)
        val before = data.state(0).first(::settled) as AnnualLeaveState.Ready
        assertEquals(HolidayStatus.Missing, before.bankHolidayStatus)
        nager.down = false
        data.askBankHolidaysAgain()
        val after = data.state(0).first { it is AnnualLeaveState.Ready && it.bankHolidayStatus == HolidayStatus.Loaded } as AnnualLeaveState.Ready
        assertEquals("Christmas Day", after.bankHolidays["2026-12-25"])
    }
}
