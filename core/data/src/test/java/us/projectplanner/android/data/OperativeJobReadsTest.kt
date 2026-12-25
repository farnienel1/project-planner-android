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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * Known issue #11: [OrganizationData.jobs] for an operative reads the jobs of their bookings, their tasks and their deadlines,
 * and never says a list is whole while one of the three has not answered. The rules are canned here; the real ones run in
 * `WorksListDeadlineWrappersTest` and `OrganizationDataTest`, and against web's security rules in `OperativeJobsRulesEmulatorTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OperativeJobReadsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun ids(vararg values: String) = JsonArray(values.map(::JsonPrimitive))
    private val sam = ids("sam")

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        cannedWorkDocuments,
        "securitySwitchOn" to { JsonPrimitive(true) },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(true) },
        "MEMBER_NAMES_COLLECTION" to { JsonPrimitive("memberNames") },
        "MEMBER_LINE_MANAGERS_COLLECTION" to { JsonPrimitive("memberLineManagers") },
        "dayKeyInOrganizationZone" to { JsonPrimitive("2026-12-09") },
        "addCalendarDayKeys" to { JsonPrimitive("2026-12-10") },
        "organizationDayStartMs" to { JsonPrimitive(1_796_774_400_000) },
        "taskViewerRole" to { json("""{"isOperativeMode":true}""") },
        "effectivePermissions" to { json("{}") },
        "personIdSet" to { sam },
        "bookingIdsForAccount" to { sam },
        "ownReadIdsForAccount" to { sam },
        "bookingLoadStart" to { JsonObject(mapOf("startDayKey" to JsonNull, "reload" to JsonPrimitive(false))) },
        "bookingQueryPlan" to { json("""{"queries":[{"kind":"own","collection":"bookings","field":"operativeId","op":"in","values":["sam"]}]}""") },
        "parseBookingDocument" to { a -> JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(a[1].jsonObject + ("id" to a[0])))) },
        "liveCollection" to { json("""{"path":"organizations/{orgId}/tasks"}""") },
        "parseTaskDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "DEADLINE_ASSIGNMENTS_DOCUMENT_ID" to { JsonPrimitive("deadlineAssignments") },
        // As the packed rule without job ids: the document's own keys, in capitals.
        "deadlineAssignedProjectIds" to { a ->
            assertEquals("no job is loaded yet", JsonNull, a[2])
            val people = a[1].jsonArray
            JsonArray((a[0].jsonObject["projects"] as? JsonObject).orEmpty().filterValues { named -> named.jsonArray.any { it in people } }.keys.map(::JsonPrimitive))
        },
        "operativeJobIds" to { a ->
            val context = a[1].jsonObject
            val tasks = context.getValue("tasks").jsonArray.map { it.jsonObject }.filter { JsonPrimitive("sam") in it.getValue("assignedOperativeIds").jsonArray }
            JsonArray(tasks.map { it.getValue("projectId") } + context.getValue("deadlineJobIds").jsonArray)
        },
        // Each id also in small letters, as `jobIdQueryValues`; no id, no read.
        "jobQueryPlan" to { a ->
            val ids = JsonArray(a[1].jsonObject.getValue("documentIds").jsonArray.flatMap { listOf(it, JsonPrimitive((it as JsonPrimitive).content.lowercase())) }.distinct())
            json(if (ids.isEmpty()) """{"queries":[]}""" else """{"queries":[{"kind":"documents","collection":"projects","ids":$ids},{"kind":"documents","collection":"smallWorks","ids":$ids}]}""")
        },
        "parseJobDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0]) + ("collection" to a[2].jsonObject.getValue("kind"))) },
    )

    private val staffRules = rules + mapOf<String, (JsonArray) -> JsonElement>(
        "taskViewerRole" to { json("""{"isAdmin":true}""") },
        "jobQueryPlan" to { json("""{"queries":[{"kind":"all","collection":"projects"},{"kind":"all","collection":"smallWorks"}]}""") },
    )

    private fun server(vararg docs: StoredDocument) = PlannedRows(docs.toList(), fromCache = false, failedSources = 0)
    private val phoneOnly = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
    private val failed = PlannedRows(emptyList(), fromCache = true, failedSources = 1)

    private val booked = server(StoredDocument("b1", json("""{"operativeId":"sam","projectId":"job-booked"}""")))
    private fun task(id: String, job: String, person: String = "sam", title: String = "Paint") =
        StoredDocument(id, json("""{"title":"$title","projectId":"$job","assignedOperativeIds":["$person"]}"""))
    private val tasked = server(task("t1", "job-task"), task("t2", "job-other", person = "kim"))
    private val dated = server(StoredDocument("deadlineAssignments", json("""{"projects":{"JOB-DATED":["sam"],"JOB-OTHER":["kim"]}}""")))

    private class Listener(private val retries: ReadRetries, bookings: PlannedRows?, tasks: PlannedRows?, deadlines: PlannedRows?) : PlannedListener {
        private val none = flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        private val jobs = listOf("job-booked", "job-task", "job-dated", "job-other").map { StoredDocument(it, JsonObject(emptyMap())) }

        /** Null: has not answered yet. */
        val bookings = MutableStateFlow(bookings)
        val tasks = MutableStateFlow(tasks)
        val deadlines = MutableStateFlow(deadlines)

        /** Every listener started, by collection. */
        val started = mutableListOf<String>()

        override val retryAsks: Flow<Unit> get() = retries.asked
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val query = queries.singleOrNull() ?: return none
            started += query.collection
            return when (query.collection) {
                "bookings" -> bookings.filterNotNull()
                "tasks" -> tasks.filterNotNull()
                "projects" -> flowOf(PlannedRows(jobs.filter { query !is PlannedQuery.Documents || it.id in query.ids }, fromCache = false, failedSources = 0))
                else -> none
            }
        }
        override fun listenUsers(organizationId: String) = none
        override fun listenOrganization(organizationId: String) = none
        override fun listenDocument(path: String): Flow<PlannedRows> {
            if (path != "organizations/org-1/settings/deadlineAssignments") return none
            started += "deadlineAssignments"
            return deadlines.filterNotNull()
        }
    }

    private inner class Rig(
        scope: TestScope, bookings: PlannedRows? = server(), tasks: PlannedRows? = server(), deadlines: PlannedRows? = server(),
        rules: Map<String, (JsonArray) -> JsonElement> = this@OperativeJobReadsTest.rules, silent: () -> Boolean = { false },
    ) {
        val retries = ReadRetries()
        val listener = Listener(retries, bookings, tasks, deadlines)
        private val canned = CannedEngine(rules)
        private val engine = object : RulebookEngine by canned {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean) =
                if (function == "operativeJobIds" && silent()) RuleAnswer.NoAnswer("turned off") else canned.call(function, args, memo)
        }
        val seen = mutableListOf<Live?>()

        init {
            val session = Session("sam", "sam@test.example", "org-1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
            val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), scope.backgroundScope, nowMs = { 1_796_800_000_000 })
            scope.backgroundScope.launch { org.jobs.collect { seen += it } }
            scope.runCurrent()
        }

        fun last() = seen.last() as Live.Rows

        /** Every list shown as whole: up to date and nothing failed. */
        fun whole() = seen.filterIsInstance<Live.Rows>().filter { !it.fromCache && it.failedSources == 0 }.map { jobs(it) }
    }

    private fun jobs(live: Live.Rows) = live.items.map { it.text("id") }.toSet()

    @Test fun aJobOnlyATaskOrOnlyADeadlineNamesIsRead() = runTest {
        assertEquals(setOf("job-booked"), jobs(Rig(this, bookings = booked).last()))
        assertEquals("only a task", setOf("job-task"), jobs(Rig(this, tasks = tasked).last()))
        assertEquals("only a deadline", setOf("job-dated"), jobs(Rig(this, deadlines = dated).last()))
        val all = Rig(this, booked, tasked, dated)
        assertEquals(setOf("job-booked", "job-task", "job-dated"), jobs(all.last()))
        assertTrue("up to date", all.whole().isNotEmpty())
        assertEquals("nothing names them", emptySet<String>(), jobs(Rig(this).last()))
    }

    @Test fun nothingIsShownBeforeAllThreeHaveAnswered() = runTest {
        for (missing in listOf("bookings", "tasks", "deadlines")) {
            val rig = Rig(this, booked.takeIf { missing != "bookings" }, tasked.takeIf { missing != "tasks" }, dated.takeIf { missing != "deadlines" })
            assertEquals("$missing to come", emptyList<Live>(), rig.seen.filterNotNull())
            rig.listener.bookings.value = booked
            rig.listener.tasks.value = tasked
            rig.listener.deadlines.value = dated
            runCurrent()
            assertEquals(missing, listOf(setOf("job-booked", "job-task", "job-dated")), rig.whole().distinct())
        }
    }

    /** The phone's own copy first (empty on a new phone), then the server: the shorter list is never the whole one. */
    @Test fun aListFromThePhonesCopyIsNeverShownAsWhole() = runTest {
        for (late in listOf("bookings", "tasks", "deadlines")) {
            fun at(name: String, rows: PlannedRows) = if (late == name) phoneOnly else rows
            val rig = Rig(this, at("bookings", booked), at("tasks", tasked), at("deadlines", dated))
            assertEquals("$late: the jobs already named show", 2, rig.last().items.size)
            assertTrue("$late: and are not up to date", rig.last().fromCache && !rig.last().serverAnswered)
            rig.listener.bookings.value = booked
            rig.listener.tasks.value = tasked
            rig.listener.deadlines.value = dated
            runCurrent()
            assertEquals(late, listOf(setOf("job-booked", "job-task", "job-dated")), rig.whole().distinct())
        }
    }

    @Test fun aReadThatFailedIsSaid() = runTest {
        val rig = Rig(this, bookings = booked, tasks = failed)
        assertEquals(setOf("job-booked"), jobs(rig.last()))
        assertEquals(1, rig.last().failedSources)
        rig.listener.tasks.value = tasked
        runCurrent()
        assertEquals(0, rig.last().failedSources)
        assertEquals(listOf(setOf("job-booked", "job-task")), rig.whole().distinct())
    }

    @Test fun theJobsAreReadAgainOnlyWhenOtherJobsAreNamed() = runTest {
        val rig = Rig(this, tasks = tasked)
        fun reads() = rig.listener.started.count { it == "projects" }
        assertEquals(1, reads())
        rig.listener.tasks.value = server(task("t1", "job-task", title = "Paint the hall"), task("t2", "job-other", person = "kim"))
        runCurrent()
        assertEquals("the same jobs", 1, reads())
        rig.listener.tasks.value = server(task("t1", "job-task"), task("t2", "job-other"))
        runCurrent()
        assertEquals(2, reads())
        assertEquals(setOf("job-task", "job-other"), jobs(rig.last()))
        assertEquals("one listener each", listOf(1, 1), listOf("tasks", "deadlineAssignments").map { name -> rig.listener.started.count { it == name } })
    }

    @Test fun noAnswerIsCouldntLoadTheRulesUntilRetry() = runTest {
        var silent = true
        val rig = Rig(this, tasks = tasked) { silent }
        assertEquals(Live.RulesUnavailable, rig.seen.last())
        silent = false
        rig.retries.askAndWait()
        runCurrent()
        assertEquals(setOf("job-task"), jobs(rig.last()))
    }

    /** Staff list every job: neither the tasks nor the deadlines are read for it, and a task still to come holds nothing up. */
    @Test fun staffReadEveryJobAsBefore() = runTest {
        val rig = Rig(this, bookings = booked, tasks = null, deadlines = null, rules = staffRules)
        assertEquals(setOf("job-booked", "job-task", "job-dated", "job-other"), jobs(rig.last()))
        assertEquals(false, rig.last().fromCache)
        assertEquals(emptyList<String>(), rig.listener.started.filter { it == "tasks" || it == "deadlineAssignments" })
    }
}
