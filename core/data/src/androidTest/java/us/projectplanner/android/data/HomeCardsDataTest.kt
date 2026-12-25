package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

/**
 * Home's admin cards and Settings › Data health from stored documents, through the rulebook, as the app runs them. Read
 * only. Today is Tuesday 8 December 2026 in London.
 */
@RunWith(AndroidJUnit4::class)
class HomeCardsDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
    private val compliancePath = "organizations/orgA/orgCompliance/documents"
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    private fun stored(vararg org: Pair<String, Any?>) = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "creatorUserId" to "ada", *org)),
        "users" to listOf(
            doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
            doc("ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true),
        ),
        "operatives" to emptyList(),
        "projects" to listOf(doc("p1", "organizationId" to "orgA", "name" to "Job one", "jobNumber" to "C1")),
        compliancePath to listOf(doc("documents", "documents" to mapOf(
            "insurance" to listOf(
                mapOf("docType" to "pl", "expiresOn" to "2026-12-20", "path" to "organizations/orgA/compliance/a.pdf"),
                mapOf("expiresOn" to "2026-01-01", "path" to "organizations/orgA/compliance/b.pdf"),
            ),
        ))),
    )

    private class Listener(
        private val stored: Map<String, List<StoredDocument>>,
        private val organization: Flow<PlannedRows>? = null,
        private val usersFromCache: Boolean = false,
    ) : PlannedListener {
        val documentPaths: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), usersFromCache, 0))
        override fun listenOrganization(organizationId: String) = organization ?: flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> {
            documentPaths += path
            return flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
        }
    }

    private suspend fun session(uid: String, docs: Map<String, List<StoredDocument>>): Session {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        return Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
    }

    /** Collected on a real-time dispatcher: the cards wait for the organisation's next midnight (see `AccountDataTest`). */
    private suspend fun cards(
        uid: String,
        docs: Map<String, List<StoredDocument>> = stored(),
        usersFromCache: Boolean = false,
        until: (HomeCardsState) -> Boolean = { it !is HomeCardsState.Loading },
        timeoutMs: Long = 30_000,
        engine: RulebookEngine = this.engine,
    ): Pair<HomeCardsState?, Listener> =
        withContext(Dispatchers.Default) {
            val listener = Listener(docs, usersFromCache = usersFromCache)
            val session = session(uid, docs)
            val scope = CoroutineScope(Dispatchers.Default)
            val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
            val data = HomeCardsData(engine, org, listener, session, now)
            // Null when no state matched [until] within [timeoutMs].
            withTimeoutOrNull(timeoutMs) { data.state.first(until) } to listener
        }

    private fun hasCard(state: HomeCardsState) = (state as? HomeCardsState.Ready)?.gettingStarted != null

    private fun compliance(vararg entries: Map<String, String>) =
        listOf(doc("documents", "documents" to mapOf("insurance" to entries.toList())))

    @Test fun anAdminSeesTheRulebooksInsuranceReminder() = runTest(timeout = 120.seconds) {
        val (state, listener) = cards("ada")
        assertTrue("got $state", state is HomeCardsState.Ready)
        val reminder = (state as HomeCardsState.Ready).insuranceReminder
        assertEquals("2 insurance or accreditation certificates need attention", reminder?.title)
        assertEquals("1 expired · 1 expiring within 30 days", reminder?.detail)
        assertEquals("Optional", state.optionalLabel)
        assertTrue("the compliance document is read at the rulebook's path", compliancePath in listener.documentPaths)
    }

    @Test fun noCertificatesNeedingAttentionMeansNoReminder() = runTest(timeout = 120.seconds) {
        // Every certificate is valid well past today (8 Dec 2026) and past the 30-day window.
        val docs = stored() + (compliancePath to compliance(
            mapOf("docType" to "pl", "expiresOn" to "2027-12-31", "path" to "organizations/orgA/compliance/a.pdf"),
            mapOf("docType" to "el", "expiresOn" to "2028-06-30", "path" to "organizations/orgA/compliance/b.pdf"),
        ))
        val (state, listener) = cards("ada", docs)
        assertTrue("got $state", state is HomeCardsState.Ready)
        assertNull((state as HomeCardsState.Ready).insuranceReminder)
        assertTrue("the compliance document was read", compliancePath in listener.documentPaths)
    }

    @Test fun noComplianceDocumentMeansNoReminder() = runTest(timeout = 120.seconds) {
        val (state, _) = cards("ada", stored() - compliancePath)
        assertNull((state as HomeCardsState.Ready).insuranceReminder)
    }

    /**
     * 1.141.0 (P35): the team count is `onboardingTeamCount` over the users' `rosterPeople`, without the stored creator.
     * Ada (the creator) and Ollie: one person besides the creator, so "Invite your team" is done.
     */
    @Test fun gettingStartedShowsWithTheRulebooksTeamCountAndTheStoredJobsAndCertificates() = runTest(timeout = 120.seconds) {
        // The jobs list answers after the first Ready (its card hidden while a count loads): wait for the card.
        val (state, _) = cards("ada", until = ::hasCard)
        val checklist = (state as HomeCardsState.Ready).gettingStarted
        assertNotNull("the card shows once every count is known", checklist)
        checklist!!
        assertEquals("Getting started", checklist.title)
        assertTrue(checklist.ready)
        val done = checklist.items.associate { it.key to it.done }
        assertEquals("one job document is stored", true, done["firstJob"])
        assertEquals("Ollie besides the creator", true, done["team"])
        assertEquals("two certificates are stored", true, done["accreditations"])
        assertEquals("Optional", state.optionalLabel)
    }

    @Test fun theCreatorAloneIsNoTeamEvenUnderAnotherIdOfTheirs() = runTest(timeout = 120.seconds) {
        // Ada's second account on the same email folds into her (`rosterPeople`): still nobody besides the creator.
        val docs = stored() + ("users" to listOf(
            doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
            doc("ada-2", "organizationId" to "orgA", "email" to "ADA@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
        ))
        val (state, _) = cards("ada", docs, until = ::hasCard)
        val done = (state as HomeCardsState.Ready).gettingStarted!!.items.associate { it.key to it.done }
        assertEquals(false, done["team"])
    }

    /** The real engine, except that [silent] functions give no answer. */
    private class Refusing(private val real: RulebookEngine, private val silent: Set<String>) : RulebookEngine by real {
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (function in silent) RuleAnswer.NoAnswer("test: $function") else real.call(function, args, memo)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
            if (calls.any { it.function in silent }) calls.map { c -> if (c.function in silent) RuleAnswer.NoAnswer("test") else real.call(c.function, c.args) }
            else real.batch(calls)
    }

    /**
     * No team count answer is the Getting started card's problem only: it says "Couldn't load the rules", and the
     * insurance reminder still shows (before, every card went, PR #351 review).
     */
    @Test fun noTeamCountAnswerTakesOnlyTheGettingStartedCard() = runTest(timeout = 120.seconds) {
        val (state, _) = cards(
            "ada",
            engine = Refusing(engine, setOf("onboardingTeamCount")),
            until = { it is HomeCardsState.Ready && it.gettingStartedRulesUnavailable || it is HomeCardsState.RulesUnavailable },
        )
        assertTrue("got $state", state is HomeCardsState.Ready)
        state as HomeCardsState.Ready
        assertTrue(state.gettingStartedRulesUnavailable)
        assertNull(state.gettingStarted)
        assertEquals("2 insurance or accreditation certificates need attention", state.insuranceReminder?.title)
    }

    @Test fun gettingStartedWaitsWhileTheRosterIsOnlyFromThePhonesCache() = runTest(timeout = 120.seconds) {
        // iOS `organizationUsersFinishedLoadOrganizationId`: no count until the server answered, so no card.
        val (state, _) = cards("ada", usersFromCache = true, until = ::hasCard, timeoutMs = 5_000)
        assertNull("got $state", state)
    }

    @Test fun gettingStartedCountsNoJobsWhenNoneAreStored() = runTest(timeout = 120.seconds) {
        val (state, _) = cards("ada", stored() - "projects" - compliancePath, until = ::hasCard)
        val done = (state as HomeCardsState.Ready).gettingStarted!!.items.associate { it.key to it.done }
        assertEquals(false, done["firstJob"])
        assertEquals(false, done["accreditations"])
    }

    @Test fun gettingStartedFollowsTheOrganisationDocumentsHide() = runTest(timeout = 120.seconds) {
        val docs = stored("onboardingDismissedAt" to "2026-12-01T09:00:00Z")
        // Every count is known, but the organisation document says hidden: the card never shows.
        val (state, _) = cards("ada", docs, until = ::hasCard, timeoutMs = 5_000)
        assertNull("got $state", state)
    }

    /**
     * Hide (iOS `dismissOnboardingChecklist`): the card goes at once on the phone, before the server answers, because the
     * rulebook reads the phone's time on this copy of the organisation; a refused write brings it back.
     */
    @Test fun hideTakesTheCardAwayAtOnceAndARefusalBringsItBack() = runTest(timeout = 120.seconds) {
        withContext(Dispatchers.Default) {
            val docs = stored()
            val listener = Listener(docs)
            val session = session("ada", docs)
            val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), CoroutineScope(Dispatchers.Default), nowMs = now)
            val hides = OnboardingHides()
            val data = HomeCardsData(engine, org, listener, session, now, hides)
            val shown = withTimeoutOrNull(30_000) { data.state.first(::hasCard) } as HomeCardsState.Ready?
            assertNotNull("the card shows first", shown)
            assertEquals("Hide", shown!!.hideLabel)
            assertEquals("Hide the Getting started card? You can still do every step from Settings.", shown.hideConfirm)
            data.hideLocally()
            val hidden = withTimeoutOrNull(30_000) { data.state.first { it is HomeCardsState.Ready && it.gettingStarted == null } }
            assertNotNull("hidden on the phone while the stored document still has no time", hidden)
            assertNotNull("the insurance reminder stays", (hidden as HomeCardsState.Ready).insuranceReminder)
            // Home built again before the server answers (offline, say): still hidden (known issue #35).
            val again = HomeCardsData(engine, org, listener, session, now, hides)
            val rebuilt = withTimeoutOrNull(30_000) { again.state.first { it is HomeCardsState.Ready && it.insuranceReminder != null } }
            assertNull("still hidden on the page built again", (rebuilt as HomeCardsState.Ready).gettingStarted)
            assertNull("and it does not come back", withTimeoutOrNull(3_000) { again.state.first(::hasCard) })
            data.undoHide()
            assertNotNull("back after a refusal", withTimeoutOrNull(30_000) { data.state.first(::hasCard) })
        }
    }

    @Test fun anOperativeGetsNoCardsAndNoComplianceRead() = runTest(timeout = 120.seconds) {
        val (state, listener) = cards("ollie")
        state as HomeCardsState.Ready
        assertNull(state.gettingStarted)
        assertNull(state.insuranceReminder)
        assertFalse("the rules refuse others: never listened", compliancePath in listener.documentPaths)
    }

    // MARK: Settings › Data health

    private val panelOn = FirestoreJson.document(mapOf("dataCheckPanel" to true))
    private fun server(config: JsonObject?) = PlatformConfigSnapshot(config, fromCache = false, failed = false)
    private val cacheNoDocument = PlatformConfigSnapshot(null, fromCache = true, failed = false)
    private val failedRead = PlatformConfigSnapshot(null, fromCache = true, failed = true)
    private val orgFromServer get() = PlannedRows(stored()["organization"].orEmpty(), fromCache = false, failedSources = 0)
    private val orgFromCache get() = PlannedRows(stored()["organization"].orEmpty(), fromCache = true, failedSources = 0)
    private val nothingCached = PlannedRows(emptyList(), fromCache = true, failedSources = 0)

    /** The first answer that isn't Loading, and how long it took (real time). */
    private suspend fun health(
        config: Flow<PlatformConfigSnapshot>,
        organization: Flow<PlannedRows>,
        uid: String = "ada",
        waitMs: Long = 5_000,
        latestEntry: JsonObject? = null,
        checking: Boolean = false,
    ): Pair<AccountLoad<DataHealth>, Long> = withContext(Dispatchers.Default) {
        val docs = stored()
        val session = session(uid, docs)
        val started = System.nanoTime()
        val state = DataHealthData(
            engine, Listener(docs, organization), config, session, waitMs,
            latestEntry = flowOf(latestEntry), checking = flowOf(checking),
        ).state.first { it !is AccountLoad.Loading }
        state to (System.nanoTime() - started) / 1_000_000
    }

    @Test fun dataHealthShowsTheRulebooksSummaryWhileThePanelIsOn() = runTest(timeout = 120.seconds) {
        val (state, _) = health(flowOf(server(panelOn)), flowOf(orgFromServer))
        val value = (state as AccountLoad.Ready).value
        assertTrue(value.panelVisible)
        assertEquals("Data check has not run on this device yet.", value.summary?.title)
        assertEquals("none", value.summary?.tone)
    }

    /** The panel shows this phone's last check (the newest log entry) in the organisation's zone, and "Checking…". */
    @Test fun dataHealthShowsTheLastCheck() = runTest(timeout = 120.seconds) {
        val entry = JsonObject(mapOf(
            "atMs" to JsonPrimitive(java.time.Instant.parse("2026-07-08T13:05:00Z").toEpochMilli()),
            "trigger" to JsonPrimitive("manual"),
            "ok" to JsonPrimitive(true),
            "checked" to JsonArray(listOf(JsonPrimitive("projects"))),
            "skipped" to JsonArray(emptyList()),
            "mismatches" to JsonArray(emptyList()),
        ))
        val (state, _) = health(flowOf(server(panelOn)), flowOf(orgFromServer), latestEntry = entry, checking = true)
        val value = (state as AccountLoad.Ready).value
        assertEquals("Data check: all lists match (checked 14:05)", value.summary?.title)
        assertTrue(value.checking)
    }

    @Test fun dataHealthIsEmptyWhenTheServerSaysThereIsNoConfig() = runTest(timeout = 120.seconds) {
        val (state, _) = health(flowOf(server(null)), flowOf(orgFromServer))
        assertFalse((state as AccountLoad.Ready).value.panelVisible)
        assertNull(state.value.summary)
    }

    @Test fun dataHealthShowsAdminsOnly() = runTest(timeout = 120.seconds) {
        val (state, _) = health(flowOf(server(panelOn)), flowOf(orgFromServer), uid = "ollie")
        assertFalse((state as AccountLoad.Ready).value.panelVisible)
    }

    /**
     * Cache first: the phone's cache says "no config" and has an old organisation document before the server answers.
     * Neither is final, so the page waits and the first thing shown is the server's answer (the panel), never "off".
     */
    @Test fun dataHealthWaitsForTheServerAfterACacheOnlyAnswer() = runTest(timeout = 120.seconds) {
        val config = flow { emit(cacheNoDocument); delay(300); emit(server(panelOn)) }
        val organization = flow { emit(orgFromCache); delay(300); emit(orgFromServer) }
        val (state, _) = health(config, organization)
        assertTrue("got $state", (state as AccountLoad.Ready).value.panelVisible)
    }

    /** A failed config read is an answer (the switch reads a missing config as off): no wait. */
    @Test fun dataHealthTakesAFailedConfigReadAsAnAnswer() = runTest(timeout = 120.seconds) {
        val (state, elapsed) = health(flowOf(failedRead), flowOf(orgFromServer), waitMs = 60_000)
        assertFalse((state as AccountLoad.Ready).value.panelVisible)
        assertTrue("answered without the wait ($elapsed ms)", elapsed < 30_000)
    }

    /** Offline with nothing saved: after the wait the page says "Couldn't load the rules — try again", never a blank page. */
    @Test fun dataHealthOfflineWithNothingSavedSaysSoAfterTheWait() = runTest(timeout = 120.seconds) {
        val config = flow { emit(cacheNoDocument); awaitCancellation() }
        val organization = flow { emit(nothingCached); awaitCancellation() }
        val (state, elapsed) = health(config, organization, waitMs = 400)
        assertEquals(AccountLoad.RulesUnavailable, state)
        assertTrue("waited first ($elapsed ms)", elapsed >= 400)
    }

    /** Offline with the config and organisation document saved on the phone: after the wait the saved answer shows. */
    @Test fun dataHealthOfflineUsesWhatIsSavedAfterTheWait() = runTest(timeout = 120.seconds) {
        val config = flow { emit(PlatformConfigSnapshot(panelOn, fromCache = true, failed = false)); awaitCancellation() }
        val organization = flow { emit(orgFromCache); awaitCancellation() }
        val (state, elapsed) = health(config, organization, waitMs = 400)
        state as AccountLoad.Ready
        assertTrue(state.value.panelVisible)
        assertTrue("shown as last updated", state.offline)
        assertTrue("waited for the server first ($elapsed ms)", elapsed >= 400)
    }
}
