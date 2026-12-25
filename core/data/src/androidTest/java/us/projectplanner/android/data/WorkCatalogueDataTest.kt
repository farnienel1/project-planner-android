package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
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
import us.projectplanner.android.rulebook.jobTypeDisplay
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.worksCardDeadline
import us.projectplanner.android.rulebook.worksCardProgress
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/** Clients, Job types and Sub contractors from stored documents, through the readers and the rules (RULEBOOK §1, §30). */
@RunWith(AndroidJUnit4::class)
class WorkCatalogueDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun day(iso: String) = Timestamp(Instant.parse(iso).epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    private fun stored() = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB")),
        "users" to listOf(doc("admin-uid", "organizationId" to "orgA", "role" to "admin", "adminAccess" to true, "firstName" to "Bo", "surname" to "Boss", "passwordSet" to true)),
        "clients" to listOf(
            doc("c1", "name" to "Acme Homes", "phone" to "01234 567890", "address" to " 1 High Street, London sw1x9hr"),
            doc("c2", "name" to "Bolt Retail"),
        ),
        "projects" to listOf(
            doc("p1", "jobNumber" to "P1", "siteName" to "Mill", "siteAddress" to "2 Mill Lane, Leeds ls12ab", "client" to mapOf("id" to "c1", "name" to "Acme Homes"), "jobType" to "Fit out", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
            doc("p2", "jobNumber" to "P2", "siteName" to "Shop", "client" to mapOf("id" to "c2", "name" to "Bolt Retail"), "customJobType" to "Shopfit", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
        ),
        "smallWorks" to emptyList(),
        "subcontractors" to listOf(
            doc("s1", "name" to "Sparks Ltd", "subcontractorType" to "Electrical", "website" to "https://sparks.test", "contacts" to listOf(mapOf("name" to "Bob Bee", "tradeType" to "Electrician"))),
        ),
        "organizations/orgA/settings/jobTypes" to listOf(doc("jobTypes", "jobTypes" to listOf("Maintenance", "Loft conversion"))),
    )

    private class Listener(private val stored: Map<String, List<StoredDocument>>, private val unanswered: Set<String> = emptySet()) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), fromCache = path in unanswered, failedSources = 0))
    }

    /** [unanswered]: documents the server has said nothing of (no signal). */
    private suspend fun data(docs: Map<String, List<StoredDocument>> = stored(), unanswered: Set<String> = emptySet()): WorkCatalogueData {
        val raw = docs.getValue("users").first().data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive("admin-uid"), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session("admin-uid", null, "orgA", "Acme Build", zone, "admin", person, raw)
        val listener = Listener(docs, unanswered)
        val scope = CoroutineScope(Dispatchers.Default)
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), scope, nowMs = now)
        return WorkCatalogueData(engine, org, listener, session, scope, waitMs = 200, nowMs = now)
    }

    /**
     * One client's page once it is read, on real time. In `runTest`'s own time nobody waits for midnight: it comes again and
     * again, and each one starts the page's work anew, so a page with as much to ask as its clock would never be ready.
     */
    private suspend fun WorkCatalogueData.read(id: String): ClientEntry? =
        ready(client(id).flowOn(Dispatchers.Default).first { it !is CatalogueState.Loading })

    private fun <T> ready(state: CatalogueState<T>): T {
        assertTrue("got $state", state is CatalogueState.Ready)
        return (state as CatalogueState.Ready).value
    }

    @Test fun eachClientHasTheirVisibleWorks() = runTest(timeout = 120.seconds) {
        val data = data()
        val clients = ready(data.clients.first { it !is CatalogueState.Loading })
        assertEquals("in the rulebook's order", listOf("Acme Homes", "Bolt Retail"), clients.map { it.client.text("name") })
        assertEquals("the address as iOS and web show it", listOf("1 High Street, London SW1X 9HR", null), clients.map { it.address })
        val acme = data.read("c1")!!
        assertEquals(clients.first(), acme.client)
        assertEquals("01234 567890", acme.client.client.text("phone"))
        assertEquals("Edit starts from the stored address", true, acme.client.client.text("address")!!.contains("sw1x9hr"))
        assertEquals("a client that is not there", null, data.read("c9"))
    }

    /**
     * RULEBOOK §21 (P561): "their projects, then their small works". One id stored as a project and as a small work is both,
     * each under its own client.
     */
    @Test fun aJobStoredAsAProjectAndASmallWorkIsInBothOfAClientsLists() = runTest(timeout = 120.seconds) {
        suspend fun jobs(smallWorkOf: String, client: String): List<String> {
            val docs = stored() + ("smallWorks" to listOf(doc("p1", "jobNumber" to "S1", "siteName" to "Mill, small", "client" to mapOf("id" to smallWorkOf, "name" to "x"))))
            return data(docs).read(client)!!.jobs.map { "${it.job.text("collection")}/${it.job.text("id")} ${it.job.text("jobNumber")}" }
        }
        assertEquals(listOf("projects/p1 P1", "smallWorks/p1 S1"), jobs(smallWorkOf = "c1", client = "c1"))
        assertEquals(listOf("projects/p2 P2"), jobs(smallWorkOf = "c1", client = "c2"))
        assertEquals(listOf("projects/p1 P1"), jobs(smallWorkOf = "c2", client = "c1"))
        assertEquals(listOf("projects/p2 P2", "smallWorks/p1 S1"), jobs(smallWorkOf = "c2", client = "c2"))
    }

    /** A client's job is the Projects list's card, each answer the rulebook's own for that job on the organisation's day. */
    @Test fun aClientsJobHasItsCard() = runTest(timeout = 120.seconds) {
        val job = data().read("c1")!!.jobs.single()
        assertEquals("p1", job.job.text("id"))
        assertEquals("2 Mill Lane, Leeds LS1 2AB", job.address)
        val now = "2026-12-08T10:00:00.000Z"
        assertEquals("active", job.card.status)
        assertEquals(engine.worksCardProgress(job.job, now, zone), job.card.progress)
        val type = engine.jobTypeDisplay(job.job)!!
        assertEquals(listOf(type.text("label"), type.text("swatch")), listOf(job.card.typeLabel, job.card.typeSwatch))
        assertEquals(engine.worksCardDeadline(job.job, now, zone)!!.text("label"), job.card.deadlineLabel)
    }

    /** RULEBOOK §1 (P566): a name taken off the stored list goes, unless a job still holds it or it is a default. */
    @Test fun aRemovedNameShowsAgainWhileAJobHoldsIt() = runTest(timeout = 120.seconds) {
        val removed = stored() + ("organizations/orgA/settings/jobTypes" to listOf(doc("jobTypes", "jobTypes" to emptyList<String>())))
        val names = ready(data(removed).jobTypes.first { it !is CatalogueState.Loading })
        assertTrue("got $names", "Loft conversion" !in names && names.containsAll(listOf("Maintenance", "Shopfit")))
    }

    @Test fun jobTypesAreTheStoredListTheJobsAndTheDefaults() = runTest(timeout = 120.seconds) {
        val names = ready(data().jobTypes.first { it !is CatalogueState.Loading })
        assertTrue("got $names", names.containsAll(listOf("Maintenance", "Loft conversion", "Fit out", "Shopfit")))
        assertEquals(names, names.distinct())
    }

    /** Known issue #1410: the rulebook's defaults stood there as the company's whole list. */
    @Test fun jobTypesThatWereNotReadAreToldToThePage() = runTest(timeout = 120.seconds) {
        val path = "organizations/orgA/settings/jobTypes"
        suspend fun unread(data: WorkCatalogueData) = (data.jobTypes.first { it !is CatalogueState.Loading } as CatalogueState.Ready).unread
        assertEquals("no signal, none kept", NotRead.WAITING, unread(data(stored() - path, unanswered = setOf(path))))
        assertEquals("this phone's copy", null, unread(data(unanswered = setOf(path))))
        assertEquals("the server says there is none", null, unread(data(stored() - path)))
    }

    @Test fun noJobTypesDocumentStillGivesTheRulebooksList() = runTest(timeout = 120.seconds) {
        val names = ready(data(stored() - "organizations/orgA/settings/jobTypes").jobTypes.first { it !is CatalogueState.Loading })
        assertTrue("got $names", names.containsAll(listOf("Fit out", "Shopfit")))
    }

    @Test fun firmsAndWhoManagesThem() = runTest(timeout = 120.seconds) {
        val page = ready(data().subcontractors.first { it !is CatalogueState.Loading })
        assertEquals(true, page.canManage)
        assertEquals(listOf("Sparks Ltd"), page.firms.map { it.text("name") })
        assertEquals(1, (page.firms.first()["contacts"] as JsonArray).size)
    }
}
