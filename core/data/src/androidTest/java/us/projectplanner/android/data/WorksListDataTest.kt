package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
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
 * Projects and Small works from stored documents, through the readers and the list rules (RULEBOOK §17, §21), as the
 * app runs them. Today is Tuesday 8 December 2026 in London.
 */
@RunWith(AndroidJUnit4::class)
class WorksListDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun day(iso: String) = Timestamp(Instant.parse(iso).epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    private val picksPath = "organizations/orgA/worksListPicks/admin-uid"

    private val stored = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB")),
        "users" to listOf(
            doc("admin-uid", "organizationId" to "orgA", "email" to "boss@example.test", "role" to "admin", "firstName" to "Bo", "surname" to "Boss"),
        ),
        "operatives" to emptyList(),
        "managers" to listOf(doc("m-cat", "firstName" to "Cat", "lastName" to "Logue", "email" to "cat@example.test", "isActive" to true)),
        "subcontractors" to emptyList(),
        "bookings" to emptyList(),
        "managerSiteBookings" to emptyList(),
        "subcontractorBookings" to emptyList(),
        "holidayBookings" to emptyList(),
        "projects" to listOf(
            doc("p-now", "jobNumber" to "P1", "siteName" to "Now", "jobType" to "cat_b", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z"), "managerId" to "admin-uid"),
            doc("p-later", "jobNumber" to "P2", "siteName" to "Later", "customJobType" to "Maintenance", "managerId" to "m-cat", "startDate" to day("2027-01-05T09:00:00Z"), "endDate" to day("2027-02-01T09:00:00Z")),
            doc("p-done", "jobNumber" to "P3", "siteName" to "Done", "startDate" to day("2026-10-01T09:00:00Z"), "endDate" to day("2026-11-01T09:00:00Z")),
            doc("p-off", "jobNumber" to "P4", "siteName" to "Off", "isLive" to false, "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
        ),
        "smallWorks" to listOf(
            doc("s-now", "jobNumber" to "S1", "siteName" to "Small", "startDate" to day("2026-12-07T09:00:00Z"), "endDate" to day("2026-12-09T09:00:00Z")),
        ),
    )

    private class Listener(private val stored: Map<String, List<StoredDocument>>, private val picksFromCache: Boolean = false) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), picksFromCache, 0))
    }

    private suspend fun adminSession(): Session {
        val raw = stored.getValue("users").first().data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive("admin-uid"), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        return Session("admin-uid", "boss@example.test", "orgA", "Acme Build", zone, "admin", person, raw)
    }

    private suspend fun list(
        kind: String,
        docs: Map<String, List<StoredDocument>> = stored,
        picksFromCache: Boolean = false,
        picksWaitMs: Long = 60_000,
        neededDays: List<String> = emptyList(),
    ): WorksListState.Ready {
        val listener = Listener(docs, picksFromCache)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val session = adminSession()
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        // No screen asks for a day by default: the list must still load (bookings start from today).
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(neededDays), scope, nowMs = now)
        val data = WorksListData(engine, org, listener, session, kind, scope, nowMs = now, picksWaitMs = picksWaitMs)
        val state = data.list.first { it !is WorksListState.Loading }
        assertTrue("got $state", state is WorksListState.Ready)
        return state as WorksListState.Ready
    }

    private fun ids(jobs: List<JsonObject>?) = jobs?.map { it.text("id") }

    @Test fun anAdminsProjectsInTheirTabs() = runTest(timeout = 120.seconds) {
        val state = list("projects")
        assertEquals(listOf("p-now", "p-later", "p-done", "p-off"), ids(state.visible))
        assertEquals(mapOf("all" to 4, "active" to 1, "upcoming" to 1, "completed" to 2), state.counts)
        assertEquals(listOf("p-now"), ids(state.tabs["active"]))
        assertEquals(listOf("p-later"), ids(state.tabs["upcoming"]))
        assertEquals(listOf("p-done", "p-off"), ids(state.tabs["completed"]))
        assertEquals(mapOf("p-now" to "active", "p-later" to "upcoming", "p-done" to "completed", "p-off" to "inactive"), state.statuses)
        assertEquals(false, state.operativeMode)
        // Not an operative: never "Jobs couldn't be matched to you" (RULEBOOK 1.137.0, P330).
        assertNull(state.unmatched)
    }

    /** Known issue #12: every card's ring, days chip, type chip and manager line, from one batch (RULEBOOK §21). */
    @Test fun theCardsComeFromTheRulebook() = runTest(timeout = 120.seconds) {
        val cards = list("projects").cards
        assertEquals(setOf("p-now", "p-later", "p-done", "p-off"), cards.keys)
        assertEquals(
            us.projectplanner.android.rulebook.WorksCard("active", 37, "12 days left", "soon", "CAT B", "blue", "Bo Boss"),
            cards["p-now"],
        )
        assertEquals(
            us.projectplanner.android.rulebook.WorksCard("upcoming", 0, "55 days left", "ok", "Maintenance", "amber", "Cat Logue"),
            cards["p-later"],
        )
        assertEquals(
            us.projectplanner.android.rulebook.WorksCard("inactive", 100, "Inactive", "done", "", "slate", ""),
            cards["p-off"],
        )
        assertEquals("completed", cards["p-done"]?.status)
        assertEquals(100, cards["p-done"]?.progress)
    }

    /** The list, the My list and the job's own page show one address (iOS `displaySiteAddress`); a blank one has none. */
    @Test fun aStoredAddressShowsWithItsPostcodeTidied() = runTest(timeout = 120.seconds) {
        val docs = stored + ("projects" to listOf(
            doc("p-now", "jobNumber" to "P1", "siteName" to "Now", "siteAddress" to "1 High St, London sw1× 9hr", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z"), "managerId" to "admin-uid"),
            doc("p-done", "jobNumber" to "P3", "siteName" to "Done", "siteAddress" to " ", "startDate" to day("2026-10-01T09:00:00Z"), "endDate" to day("2026-11-01T09:00:00Z")),
        ))
        assertEquals(mapOf("p-now" to "1 High St, London SW1X 9HR"), list("projects", docs).addresses)
    }

    @Test fun smallWorksHoldOnlySmallWorks() = runTest(timeout = 120.seconds) {
        assertEquals(listOf("s-now"), ids(list("smallWorks").visible))
    }

    /** A job stored in both collections under one id is on both lists, each with its own document, as iOS and web show it. */
    @Test fun aSmallWorkWhoseIdAProjectHasIsOnBothLists() = runTest(timeout = 120.seconds) {
        val both = stored + ("smallWorks" to stored.getValue("smallWorks") +
            doc("p-now", "jobNumber" to "S9", "siteName" to "Now, small", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")))
        val projects = list("projects", both).visible
        assertEquals(listOf("p-now", "p-later", "p-done", "p-off"), ids(projects))
        assertEquals("P1", projects.first().text("jobNumber"))
        val smallWorks = list("smallWorks", both)
        assertEquals(setOf("S1", "S9"), smallWorks.visible.map { it.text("jobNumber") }.toSet())
        assertEquals("small works no project hides", 2, smallWorks.counts["active"])
    }

    @Test fun myProjectsAreTheJobsTheyManageUntilTheySave() = runTest(timeout = 120.seconds) {
        val state = list("projects")
        assertEquals("mine", state.defaultTab)
        assertEquals("My Projects", state.myTabLabel)
        assertEquals(listOf("p-now"), ids(state.mine))
    }

    @Test fun mySavedListWins() = runTest(timeout = 120.seconds) {
        val saved = stored + (picksPath to listOf(doc("admin-uid", "projects" to listOf("p-later", "p-done"))))
        assertEquals(listOf("p-later", "p-done"), ids(list("projects", saved).mine))
    }

    @Test fun myListIsUnknownWhileOnlyTheCacheAnswered() = runTest(timeout = 120.seconds) {
        assertNull(list("projects", picksFromCache = true).mine)
    }

    /** iOS `serverWaitSeconds`: offline with nothing cached, the pre-fill shows after the wait instead of spinning. */
    @Test fun myListShowsThePrefillAfterTheWait() = runTest(timeout = 120.seconds) {
        val listener = Listener(stored, picksFromCache = true)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val session = adminSession()
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
        val data = WorksListData(engine, org, listener, session, "projects", scope, nowMs = now, picksWaitMs = 300)
        val state = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(30_000) { data.list.first { it is WorksListState.Ready && it.mine != null } }
        } as WorksListState.Ready
        assertEquals(listOf("p-now"), ids(state.mine))
    }

    private suspend fun operativeList(docs: Map<String, List<StoredDocument>>, kind: String = "projects"): WorksListState.Ready {
        val raw = docs.getValue("users").last().data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive("op-uid"), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session("op-uid", "op@example.test", "orgA", "Acme Build", zone, "operative", person, raw)
        val listener = Listener(docs)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
        val state = WorksListData(engine, org, listener, session, kind, scope, nowMs = now).list.first { it !is WorksListState.Loading }
        assertTrue("got $state", state is WorksListState.Ready)
        return state as WorksListState.Ready
    }

    private val operativeUser = doc("op-uid", "organizationId" to "orgA", "email" to "op@example.test", "role" to "operative")

    /**
     * A booking of the operative's account: an operative reads only the jobs their bookings, tasks and deadlines name
     * (`jobQueryPlan` queries none without one), and there is no task or deadline here, so without this booking they hold no
     * job of either kind and are never "unmatched".
     */
    private val operativeBooking = doc("b1", "operativeId" to "op-uid", "projectId" to "p-later", "date" to day("2026-12-08T09:00:00Z"), "status" to "Confirmed", "timeSlot" to "FULL DAY")

    /** RULEBOOK 1.137.0 (P330): an operative no `operatives` row matches, while the organisation holds jobs of the kind. */
    @Test fun anOperativeWithNoRowOfTheirsIsUnmatched() = runTest(timeout = 120.seconds) {
        val state = operativeList(stored + mapOf("users" to stored.getValue("users") + operativeUser, "bookings" to listOf(operativeBooking)))
        // The job they read (their booking's): the predicate holds whenever such a job is held; the screen shows the
        // words only when the list is empty.
        assertEquals(listOf("p-later"), ids(state.visible))
        assertEquals("Jobs couldn\u2019t be matched to you", state.unmatched?.title)
        assertEquals("Retry", state.unmatched?.retryLabel)
        assertTrue(state.unmatched!!.message.startsWith("Your account isn\u2019t matched to an operative record yet"))
    }

    @Test fun anOperativeWithARowByEmailOrIdIsMatched() = runTest(timeout = 120.seconds) {
        val byEmail = stored + mapOf(
            "users" to stored.getValue("users") + operativeUser,
            "bookings" to listOf(operativeBooking),
            "operatives" to listOf(doc("op-row", "name" to "Op Erative", "email" to " OP@example.test ", "isActive" to false)),
        )
        assertNull(operativeList(byEmail).unmatched)
        val byId = stored + mapOf(
            "users" to stored.getValue("users") + operativeUser,
            "bookings" to listOf(operativeBooking),
            "operatives" to listOf(doc("op-uid", "name" to "Op Erative", "isActive" to true)),
        )
        assertNull(operativeList(byId).unmatched)
    }

    @Test fun noJobsOfTheKindIsNotUnmatched() = runTest(timeout = 120.seconds) {
        // Their booking's job is a project; no small works is held, so the Small works list is not "unmatched".
        val docs = stored + mapOf("users" to stored.getValue("users") + operativeUser, "bookings" to listOf(operativeBooking), "smallWorks" to emptyList())
        assertEquals("Jobs couldn\u2019t be matched to you", operativeList(docs).unmatched?.title)
        assertNull(operativeList(docs, "smallWorks").unmatched)
    }

    /** An operative has no My list and sees the jobs of their own bookings (`visibleJobs`), with no picks read. */
    @Test fun anOperativeSeesTheirBookedJobs() = runTest(timeout = 120.seconds) {
        val docs = stored + mapOf(
            "users" to stored.getValue("users") + operativeUser,
            "bookings" to listOf(doc("b1", "operativeId" to "op-uid", "projectId" to "p-later", "date" to day("2026-12-08T09:00:00Z"), "status" to "Confirmed", "timeSlot" to "FULL DAY")),
        )
        val raw = docs.getValue("users").last().data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive("op-uid"), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session("op-uid", "op@example.test", "orgA", "Acme Build", zone, "operative", person, raw)
        val listener = Listener(docs)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
        val state = WorksListData(engine, org, listener, session, "projects", scope, nowMs = now).list.first { it !is WorksListState.Loading }
        assertTrue("got $state", state is WorksListState.Ready)
        state as WorksListState.Ready
        assertEquals(listOf("p-later"), ids(state.visible))
        assertEquals(false, state.hasMine)
        assertEquals("active", state.defaultTab)
        assertEquals(emptyList<JsonObject>(), state.mine)
    }
}
