package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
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

    private class Listener(private val stored: Map<String, List<StoredDocument>>) : PlannedListener {
        val documentPaths: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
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
    private suspend fun cards(uid: String, docs: Map<String, List<StoredDocument>> = stored()): Pair<HomeCardsState, Listener> =
        withContext(Dispatchers.Default) {
            val listener = Listener(docs)
            val session = session(uid, docs)
            val scope = CoroutineScope(Dispatchers.Default)
            val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
            HomeCardsData(engine, org, listener, session, now).state.first { it !is HomeCardsState.Loading } to listener
        }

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
        val (state, _) = cards("ada", stored() - compliancePath)
        assertNull((state as HomeCardsState.Ready).insuranceReminder)
    }

    /**
     * The team count has no rulebook function (known issue #35, P35), so it is not passed: the rulebook's checklist is
     * then never ready and `onboardingCardVisible` keeps the card hidden, even for a brand-new company.
     */
    @Test fun gettingStartedStaysHiddenWhileTheTeamCountIsUnknown() = runTest(timeout = 120.seconds) {
        val (state, _) = cards("ada")
        assertNull((state as HomeCardsState.Ready).gettingStarted)
    }

    @Test fun anOperativeGetsNoCardsAndNoComplianceRead() = runTest(timeout = 120.seconds) {
        val (state, listener) = cards("ollie")
        state as HomeCardsState.Ready
        assertNull(state.gettingStarted)
        assertNull(state.insuranceReminder)
        assertFalse("the rules refuse others: never listened", compliancePath in listener.documentPaths)
    }

    private fun hub(dataHealth: Boolean) = SettingsHub(
        displayName = "Ada Admin", email = "ada@example.test", organizationName = "Acme Build", permissionLevel = "admin",
        photoUrl = null, companyWide = true, payeBanner = null, dataHealth = dataHealth, projectDocuments = 1, smallWorksDocuments = 0,
    )

    @Test fun dataHealthShowsTheRulebooksSummaryOnlyWhileThePanelIsOn() = runTest(timeout = 120.seconds) {
        val docs = stored()
        val session = session("ada", docs)
        val on = DataHealthData(engine, flowOf(AccountLoad.Ready(hub(dataHealth = true))), session).state.first { it !is AccountLoad.Loading }
        val health = (on as AccountLoad.Ready).value
        assertTrue(health.panelVisible)
        assertEquals("Data check has not run on this device yet.", health.summary?.title)
        assertEquals("none", health.summary?.tone)
        val off = DataHealthData(engine, flowOf(AccountLoad.Ready(hub(dataHealth = false))), session).state.first { it !is AccountLoad.Loading }
        assertFalse((off as AccountLoad.Ready).value.panelVisible)
        assertNull(off.value.summary)
        val none = DataHealthData(engine, flowOf(AccountLoad.RulesUnavailable), session).state.first()
        assertEquals(AccountLoad.RulesUnavailable, none)
    }
}
