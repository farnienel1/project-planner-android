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
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
 * Insurance & accreditations and a job's View page from stored documents, through the rulebook, as the app runs them.
 * Read only. Today is Tuesday 8 December 2026 in London.
 */
@RunWith(AndroidJUnit4::class)
class ComplianceDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
    private fun at(iso: String) = Timestamp(Instant.parse(iso).epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))
    private fun file(name: String) = "organizations/orgA/compliance/$name"
    private val compliancePath = "organizations/orgA/orgCompliance/documents"

    private fun stored(creator: String? = null) = mapOf(
        "organization" to listOf(doc("orgA", *listOfNotNull("name" to "Acme Build", "countryCode" to "GB", creator?.let { "creatorUserId" to it }).toTypedArray())),
        "users" to listOf(
            doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
            doc("max", "organizationId" to "orgA", "email" to "max@example.test", "role" to "manager", "firstName" to "Max", "surname" to "Manager", "passwordSet" to true),
            doc("ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "operativeMode" to true,
                "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true, "isActive" to true),
            doc("olga", "organizationId" to "orgA", "email" to "olga@example.test", "role" to "operative", "operativeMode" to true,
                "firstName" to "Olga", "surname" to "Gone", "passwordSet" to true, "isActive" to false),
            doc("pip", "organizationId" to "orgA", "email" to "pip@example.test", "role" to "operative", "operativeMode" to true,
                "firstName" to "Pip", "surname" to "Pending", "passwordSet" to false),
        ),
        "operatives" to emptyList(),
        "managers" to emptyList(),
        "projects" to listOf(
            doc("p1", "jobNumber" to "P1", "siteName" to "High Street", "hiddenOperativeUserIds" to listOf("OLLIE"),
                "startDate" to at("2026-12-01T09:00:00Z"), "endDate" to at("2026-12-20T09:00:00Z")),
        ),
        "smallWorks" to emptyList(),
        compliancePath to listOf(
            doc("documents", "documents" to mapOf(
                "insurance" to listOf(
                    mapOf("id" to "pl", "path" to file("u_1.pdf"), "title" to "Public liability", "docType" to "public_liability",
                        "issuer" to "Aviva", "reference" to "P-1", "coverAmount" to 10_000_000, "expiresOn" to "2027-03-31", "contentType" to "application/pdf"),
                    mapOf("id" to "el", "path" to file("u_2.jpg"), "title" to "Employer's liability", "docType" to "employers_liability",
                        "expiresOn" to "2026-12-20", "contentType" to "image/jpeg"),
                    mapOf("id" to "old", "path" to file("u_3.pdf"), "title" to "Old PI", "docType" to "professional_indemnity", "expiresOn" to "2026-11-01"),
                    // Another organisation's file is never listed.
                    mapOf("id" to "x", "path" to "organizations/orgB/compliance/u_9.pdf", "title" to "Not ours"),
                ),
            )),
        ),
    )

    /**
     * [cacheOnly] names the documents ("organization" or a path) that are missing offline: the listener gives only an
     * empty cache snapshot for them and never fails, as Firestore does offline with nothing cached.
     */
    private class Listener(private val stored: Map<String, List<StoredDocument>>, private val cacheOnly: Set<String> = emptySet()) : PlannedListener {
        val documentPaths = mutableListOf<String>()
        private fun rows(key: String) =
            if (key in cacheOnly) PlannedRows(emptyList(), true, 0) else PlannedRows(stored[key].orEmpty(), false, 0)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(rows("organization"))
        override fun listenDocument(path: String): Flow<PlannedRows> {
            synchronized(documentPaths) { documentPaths += path }
            return flowOf(rows(path))
        }
    }

    private suspend fun session(uid: String, docs: Map<String, List<StoredDocument>>): Session {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        return Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role").orEmpty(), person, raw)
    }

    /** Collected on a real-time dispatcher: the page waits for the organisation's next midnight. */
    private suspend fun compliance(uid: String, docs: Map<String, List<StoredDocument>> = stored()): Pair<SiteState<CompliancePage>, Listener> {
        val listener = Listener(docs)
        val data = ComplianceData(engine, listener, session(uid, docs), CoroutineScope(Dispatchers.Default), now)
        return withContext(Dispatchers.Default) { data.page.first { it !is SiteState.Loading } } to listener
    }

    /** Every state up to the first that is not Loading, with a short offline wait. */
    private suspend fun offlineStates(uid: String, cacheOnly: Set<String>, docs: Map<String, List<StoredDocument>> = stored()): List<SiteState<CompliancePage>> {
        val listener = Listener(docs, cacheOnly)
        val data = ComplianceData(engine, listener, session(uid, docs), CoroutineScope(Dispatchers.Default), now, offlineWaitMs = 300)
        val seen = mutableListOf<SiteState<CompliancePage>>()
        withContext(Dispatchers.Default) { data.page.first { seen += it; it !is SiteState.Loading } }
        return seen
    }

    private fun <T> ready(state: SiteState<T>): T {
        assertTrue("got $state", state is SiteState.Ready)
        return (state as SiteState.Ready).value
    }

    @Test fun anAdminSeesEachSectionInTheRulebooksOrderWithStatusesAndCounts() = runTest(timeout = 120.seconds) {
        val (state, listener) = compliance("ada")
        val page = ready(state)
        assertTrue(page.allowed)
        assertEquals("Insurance & accreditations", page.title)
        assertEquals("Compliance", page.hubGroup)
        assertEquals("View", page.viewLabel)
        assertEquals(listOf(compliancePath), listener.documentPaths)
        assertEquals(listOf("insurance", "trade", "quality"), page.sections.map { it.key })
        val insurance = page.sections.first()
        // Expired first, then expiring soon, then valid (`orgComplianceSortedEntries`); another organisation's file dropped.
        assertEquals(listOf("old", "el", "pl"), insurance.entries.map { it.id })
        assertEquals(listOf("red", "amber", "green"), insurance.entries.map { it.tone })
        assertEquals("Valid to 31 Mar 2027", insurance.entries.last().statusLabel)
        assertEquals("12 days left · 20 Dec 2026", insurance.entries[1].statusLabel)
        val pl = insurance.entries.last()
        assertEquals("Aviva", pl.issuer)
        assertTrue("cover ${pl.cover}", pl.cover?.startsWith("£") == true)
        assertTrue(pl.isPdf)
        assertFalse(insurance.entries[1].isPdf)
        assertEquals(null, insurance.entries[1].cover)
        assertEquals(ComplianceCounts(total = 3, expiringSoon = 1, expired = 1, attention = 2), page.counts)
        assertEquals("3 documents · 2 need attention", page.hubSubtitle)
        assertTrue(page.sections[1].entries.isEmpty())
        assertEquals("No trade accreditations yet", page.sections[1].emptyTitle)
        // What a share link is made of: the documents as the rulebook read them, and how long it works.
        assertEquals(7, page.shareLinkDays)
        assertEquals("Share link (works for 7 days, read only)", page.shareCard.heading)
        assertEquals(3, (page.documents["insurance"] as kotlinx.serialization.json.JsonArray).size)
    }

    @Test fun aManagerMayNotOpenItAndNothingIsRead() = runTest(timeout = 120.seconds) {
        val (state, listener) = compliance("max")
        val page = ready(state)
        assertFalse(page.allowed)
        assertEquals("Only an admin can open insurance & accreditations.", page.noAccess)
        assertTrue(page.sections.isEmpty())
        assertTrue("no document read", listener.documentPaths.isEmpty())
    }

    /**
     * The subject carries `organizationSuperAdmin` as iOS `permissionSubject` does, but `canManageOrganizationCompliance`
     * reads the stored level (`permissionLevelOf`): a creator stored as a manager stays out, as on iPhone.
     */
    @Test fun theCreatorStoredAsAManagerStaysOutAsOnIphone() = runTest(timeout = 120.seconds) {
        val (state, listener) = compliance("max", stored(creator = "max"))
        assertFalse(ready(state).allowed)
        assertTrue(listener.documentPaths.isEmpty())
    }

    @Test fun noStoredDocumentIsEmptySections() = runTest(timeout = 120.seconds) {
        val state = compliance("ada", stored() - compliancePath).first
        assertNull("the server says there are none", (state as SiteState.Ready).unread)
        val page = ready(state)
        assertEquals(0, page.counts.total)
        assertEquals("PI, PL, trade and ISO certificates", page.hubSubtitle)
        assertTrue(page.sections.all { it.entries.isEmpty() })
    }

    @Test fun offlineWithNoStoredDocumentCachedSaysItWasNotReadAfterTheWait() = runTest(timeout = 120.seconds) {
        val states = offlineStates("ada", cacheOnly = setOf(compliancePath))
        assertTrue("spinner first: $states", states.first() is SiteState.Loading)
        val last = states.last()
        assertTrue("offline: $last", last is SiteState.Ready && last.offline)
        assertEquals("not \"no documents\"", NotRead.WAITING, (last as SiteState.Ready).unread)
        val page = ready(last)
        assertTrue(page.allowed)
        assertEquals(0, page.counts.total)
        assertTrue(page.sections.all { it.entries.isEmpty() })
    }

    @Test fun offlineWithNoOrganisationCachedGoesOnWithoutItAfterTheWait() = runTest(timeout = 120.seconds) {
        // The organisation and the stored document are both missing offline: the page still opens, offline, so the
        // Organisation settings row is not hidden for ever.
        val states = offlineStates("ada", cacheOnly = setOf("organization", compliancePath))
        assertTrue("spinner first: $states", states.first() is SiteState.Loading)
        val last = states.last()
        assertTrue("offline: $last", last is SiteState.Ready && last.offline)
        assertTrue(ready(last).allowed)
    }

    @Test fun offlineWithNoOrganisationCachedAndAStoredCoverSaysCouldNotLoadTheRules() = runTest(timeout = 120.seconds) {
        // The currency comes from the organisation document: without it a cover amount cannot be written.
        val states = offlineStates("ada", cacheOnly = setOf("organization"))
        assertEquals(SiteState.RulesUnavailable, states.last())
    }

    // MARK: A job's View page

    private suspend fun visibility(uid: String, jobId: String = "p1", claimed: List<String>? = null): SiteState<JobVisibilityPage> {
        val docs = stored()
        val listener = Listener(docs)
        val scope = CoroutineScope(Dispatchers.Default)
        val session = session(uid, docs)
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
        return withContext(Dispatchers.Default) { JobVisibilityData(engine, org, jobId, "projects", scope, flowOf(claimed)).page.first { it !is SiteState.Loading } }
    }

    @Test fun theViewPageListsOperativesWithTheirSegmentAndTheHideList() = runTest(timeout = 120.seconds) {
        val page = ready(visibility("ada"))
        assertTrue(page.allowed)
        assertTrue(page.found)
        assertEquals("P1", page.job.jobNumber)
        assertEquals(listOf("Olga Gone", "Ollie Op", "Pip Pending"), page.people.map { it.name })
        assertEquals(listOf("inactive", "active", "pending"), page.people.map { it.segment })
        // `hiddenOperativeUserIds` holds "OLLIE": the rulebook matches it to ollie.
        assertEquals(listOf(true, false, true), page.people.map { it.canSee })
        // Every id each goes by (`personIdSet`), what `jobHiddenFromPerson` and a tick get (1.132.0, P31).
        assertEquals(listOf(listOf("olga"), listOf("ollie"), listOf("pip")), page.people.map { it.ids })
    }

    /** iOS `GhostRulebook.listed(claimedEmails:)`: an invite's row whose email the organisation no longer holds is a leftover. */
    @Test fun anInviteNoLongerHeldIsNotListed() = runTest(timeout = 120.seconds) {
        assertEquals(listOf("Olga Gone", "Ollie Op", "Pip Pending"), ready(visibility("ada", claimed = listOf("pip@example.test"))).people.map { it.name })
        assertEquals(listOf("Olga Gone", "Ollie Op"), ready(visibility("ada", claimed = listOf("ollie@example.test"))).people.map { it.name })
    }

    @Test fun aJobThatIsNotThereIsNotFound() = runTest(timeout = 120.seconds) {
        val page = ready(visibility("ada", jobId = "gone"))
        assertFalse(page.found)
        assertTrue(page.people.isEmpty())
    }

    @Test fun theViewPageIsOnlyForWhoeverMayManageJobs() = runTest(timeout = 120.seconds) {
        val page = ready(visibility("ollie"))
        assertFalse(page.allowed)
        assertTrue(page.people.isEmpty())
    }
}
