package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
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
            doc("c1", "name" to "Acme Homes", "phone" to "01234 567890", "address" to "1 High Street"),
            doc("c2", "name" to "Bolt Retail"),
        ),
        "projects" to listOf(
            doc("p1", "jobNumber" to "P1", "siteName" to "Mill", "client" to mapOf("id" to "c1", "name" to "Acme Homes"), "jobType" to "Fit out", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
            doc("p2", "jobNumber" to "P2", "siteName" to "Shop", "client" to mapOf("id" to "c2", "name" to "Bolt Retail"), "customJobType" to "Shopfit", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
        ),
        "smallWorks" to emptyList(),
        "subcontractors" to listOf(
            doc("s1", "name" to "Sparks Ltd", "subcontractorType" to "Electrical", "website" to "https://sparks.test", "contacts" to listOf(mapOf("name" to "Bob Bee", "tradeType" to "Electrician"))),
        ),
        "organizations/orgA/settings/jobTypes" to listOf(doc("jobTypes", "jobTypes" to listOf("Maintenance", "Loft conversion"))),
    )

    private class Listener(private val stored: Map<String, List<StoredDocument>>) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
    }

    private suspend fun data(docs: Map<String, List<StoredDocument>> = stored()): WorkCatalogueData {
        val raw = docs.getValue("users").first().data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive("admin-uid"), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session("admin-uid", null, "orgA", "Acme Build", zone, "admin", person, raw)
        val listener = Listener(docs)
        val scope = CoroutineScope(Dispatchers.Default)
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), scope, nowMs = now)
        return WorkCatalogueData(engine, org, listener, session, scope)
    }

    private fun <T> ready(state: CatalogueState<T>): T {
        assertTrue("got $state", state is CatalogueState.Ready)
        return (state as CatalogueState.Ready).value
    }

    @Test fun eachClientHasTheirVisibleWorks() = runTest(timeout = 120.seconds) {
        val data = data()
        val clients = ready(data.clients.first { it !is CatalogueState.Loading })
        assertEquals("in the rulebook's order", listOf("Acme Homes", "Bolt Retail"), clients.map { it.text("name") })
        val acme = ready(data.client("c1").first { it !is CatalogueState.Loading })!!
        assertEquals(listOf("p1"), acme.jobs.map { it.text("id") })
        assertEquals("01234 567890", acme.client.text("phone"))
        assertEquals("a client that is not there", null, ready(data.client("c9").first { it !is CatalogueState.Loading }))
    }

    /** Only a name that leaves the list when it is taken off it can be removed: not one on a job, nor a default (issue #633). */
    @Test fun aNameOnAJobOrADefaultHasNoRemove() = runTest(timeout = 120.seconds) {
        val list = ready(data().jobTypesList.first { it !is CatalogueState.Loading })
        assertEquals(setOf("Loft conversion"), list.removable)
        assertTrue("got ${list.names}", list.names.containsAll(listOf("Maintenance", "Fit out", "Shopfit")))
    }

    @Test fun jobTypesAreTheStoredListTheJobsAndTheDefaults() = runTest(timeout = 120.seconds) {
        val names = ready(data().jobTypes.first { it !is CatalogueState.Loading })
        assertTrue("got $names", names.containsAll(listOf("Maintenance", "Loft conversion", "Fit out", "Shopfit")))
        assertEquals(names, names.distinct())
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
