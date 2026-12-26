package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * [OrganizationData.jobs] with a job stored in both `projects` and `smallWorks` under one id (older builds did that): the
 * project stands for the job, its small works document is kept apart, and the rule (`workDocuments`, canned here; the
 * real one in `OrganizationDataTest` on the emulator) runs once per change of either list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganizationJobsOnceTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val empty = JsonArray(emptyList())
    private val session = Session("ann", "ann@test.example", "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        cannedWorkDocuments,
        "securitySwitchOn" to { JsonPrimitive(false) },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "MEMBER_NAMES_COLLECTION" to { JsonPrimitive("memberNames") },
        "MEMBER_LINE_MANAGERS_COLLECTION" to { JsonPrimitive("memberLineManagers") },
        "dayKeyInOrganizationZone" to { JsonPrimitive("2026-12-09") },
        "addCalendarDayKeys" to { JsonPrimitive("2026-12-10") },
        "organizationDayStartMs" to { JsonPrimitive(1_796_774_400_000) },
        "taskViewerRole" to { json("{}") },
        "effectivePermissions" to { json("{}") },
        "personIdSet" to { JsonArray(listOf(JsonPrimitive("ann"))) },
        "bookingIdsForAccount" to { JsonArray(listOf(JsonPrimitive("ann"))) },
        "ownReadIdsForAccount" to { JsonArray(listOf(JsonPrimitive("ann"))) },
        "formerLoginReadIds" to { JsonArray(emptyList()) },
        "bookingLoadStart" to { JsonObject(mapOf("startDayKey" to JsonNull, "reload" to JsonPrimitive(false))) },
        "bookingQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"bookings"}]}""") },
        "jobQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"projects"},{"kind":"all","collection":"smallWorks"}]}""") },
        "parseJobDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0]) + ("collection" to a[2].jsonObject.getValue("kind"))) },
    )

    private fun job(id: String, name: String) = StoredDocument(id, json("""{"siteName":"$name"}"""))
    private fun rows(vararg docs: StoredDocument, fromCache: Boolean = false) = PlannedRows(docs.toList(), fromCache, failedSources = 0)

    private class Listener(private val retries: ReadRetries, val projects: MutableStateFlow<PlannedRows?>, val smallWorks: MutableStateFlow<PlannedRows?>) : PlannedListener {
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        override val retryAsks: Flow<Unit> get() = retries.asked
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = when (queries.single().collection) {
            // Null: this list has not answered yet.
            "projects" -> projects.filterNotNull()
            "smallWorks" -> smallWorks.filterNotNull()
            else -> none
        }
        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String) = none
    }

    private val storedProjects = rows(job("job-1", "One"), job("job-2", "Two"))
    private val storedSmallWorks = rows(job("job-1", "One, small"), job("small-2", "Two, small"))
    private val refused = PlannedRows(emptyList(), fromCache = true, failedSources = 1)

    private inner class Rig(scope: TestScope, projects: PlannedRows? = storedProjects, smallWorks: PlannedRows? = storedSmallWorks, silent: () -> Boolean = { false }) {
        val retries = ReadRetries()
        val listener = Listener(retries, MutableStateFlow(projects), MutableStateFlow(smallWorks))
        val engine = CannedEngine(rules)
        private val asked = object : us.projectplanner.android.rulebook.RulebookEngine by engine {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean) =
                if (function == "workDocuments" && silent()) us.projectplanner.android.rulebook.RuleAnswer.NoAnswer("turned off") else engine.call(function, args, memo)
        }
        val seen = mutableListOf<Live?>()
        val asks get() = engine.calls.count { it == "workDocuments" }

        init {
            val org = OrganizationData(asked, listener, session, flowOf(null), flowOf(emptyList()), scope.backgroundScope, nowMs = { 1_796_800_000_000 })
            scope.backgroundScope.launch { org.jobs.collect { seen += it } }
            scope.runCurrent()
        }

        fun last() = seen.last() as Live.Rows
    }

    private fun told(rows: List<JsonObject>) = rows.map { "${it.text("collection")}/${it.text("id")} ${it.text("siteName")}" }

    @Test fun aJobStoredInBothCollectionsIsTheProjectAndItsSmallWorkIsKeptApart() = runTest {
        val live = Rig(this).last()
        assertEquals(listOf("projects/job-1 One", "projects/job-2 Two", "smallWorks/small-2 Two, small"), told(live.items))
        assertEquals(listOf("smallWorks/job-1 One, small"), told(live.twinSmallWorks))
        assertEquals(listOf("projects/job-1 One", "projects/job-2 Two"), told(live.jobsOfKind("projects")))
        assertEquals(listOf("smallWorks/small-2 Two, small", "smallWorks/job-1 One, small"), told(live.jobsOfKind("smallWorks")))
        assertEquals("One, small", live.jobsKindFirst("smallWorks").first { it.text("id") == "job-1" }.text("siteName"))
        assertEquals("One", live.jobsKindFirst(null).first { it.text("id") == "job-1" }.text("siteName"))
        assertEquals("One", live.items.associateBy { it.text("id") }.getValue("job-1").text("siteName"))
        assertEquals("both documents, for the job types still named on them", 4, live.stored.size)
    }

    @Test fun theRuleIsAskedOnlyWhenAListChanges() = runTest {
        val rig = Rig(this)
        assertEquals("the lists, then the small works on their own", 2, rig.asks)
        rig.listener.projects.value = rows(job("job-1", "One"), job("job-2", "Two"), fromCache = true)
        runCurrent()
        assertEquals(true, rig.last().fromCache)
        assertEquals("the same jobs from the phone's copy ask nothing", 2, rig.asks)
        rig.listener.smallWorks.value = rows(job("small-2", "Two, small"))
        runCurrent()
        assertEquals(emptyList<JsonObject>(), rig.last().twinSmallWorks)
        assertEquals("none left out: one question", 3, rig.asks)
        // The project deleted, its small work is the job (iOS `smallWorksBesideProjects`).
        rig.listener.smallWorks.value = rows(job("job-1", "One, small"))
        rig.listener.projects.value = rows()
        runCurrent()
        assertEquals(listOf("smallWorks/job-1 One, small"), told(rig.last().items))
    }

    @Test fun noAnswerIsCouldntLoadTheRulesUntilRetry() = runTest {
        var silent = true
        val rig = Rig(this) { silent }
        assertEquals(Live.RulesUnavailable, rig.seen.last())
        silent = false
        rig.retries.askAndWait()
        runCurrent()
        assertEquals(3, rig.last().items.size)
    }

    /** Whichever list answers first: nothing is shown on half the jobs, and no moment has a job twice. */
    @Test fun oneListBeforeTheOtherShowsNothingUntilBothAreIn() = runTest {
        for (projectsFirst in listOf(true, false)) {
            val rig = Rig(this, projects = storedProjects.takeIf { projectsFirst }, smallWorks = storedSmallWorks.takeIf { !projectsFirst })
            assertEquals("projects first: $projectsFirst", emptyList<Live>(), rig.seen.filterIsInstance<Live.Rows>())
            assertEquals("not a rules problem either", false, Live.RulesUnavailable in rig.seen)
            if (projectsFirst) rig.listener.smallWorks.value = storedSmallWorks else rig.listener.projects.value = storedProjects
            runCurrent()
            val shown = rig.seen.filterIsInstance<Live.Rows>()
            assertEquals(listOf("projects/job-1 One", "projects/job-2 Two", "smallWorks/small-2 Two, small"), told(rig.last().items))
            assertTrue(shown.all { live -> live.items.map { it.text("id") }.let { it == it.distinct() } })
        }
    }

    /** A list that cannot be read is counted as failed and the other's jobs stay; back again, a job stored twice is still one. */
    @Test fun oneListFailingKeepsTheOthersJobsAndSaysSo() = runTest {
        val noProjects = Rig(this, projects = refused)
        assertEquals(1, noProjects.last().failedSources)
        assertEquals("the small work stands for the job meanwhile", listOf("smallWorks/job-1 One, small", "smallWorks/small-2 Two, small"), told(noProjects.last().items))
        assertEquals(emptyList<JsonObject>(), noProjects.last().twinSmallWorks)
        noProjects.listener.projects.value = storedProjects
        runCurrent()
        assertEquals(0, noProjects.last().failedSources)
        assertEquals(listOf("projects/job-1 One", "projects/job-2 Two", "smallWorks/small-2 Two, small"), told(noProjects.last().items))

        val noSmallWorks = Rig(this, smallWorks = refused)
        assertEquals(1, noSmallWorks.last().failedSources)
        assertEquals(listOf("projects/job-1 One", "projects/job-2 Two"), told(noSmallWorks.last().items))
    }
}
