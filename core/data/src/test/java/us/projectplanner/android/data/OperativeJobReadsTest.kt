package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
import org.junit.Assert.assertFalse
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
 * the ones named so far at once, and never says a list is whole while one of the three, or the Operatives list, has not
 * answered. The rules are canned here; the real ones run in
 * `WorksListDeadlineWrappersTest` and `OrganizationDataTest`, and against web's security rules in `OperativeJobsRulesEmulatorTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OperativeJobReadsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun ids(vararg values: String) = JsonArray(values.map(::JsonPrimitive))
    private val sam = ids("sam")
    private val now = 1_796_800_000_000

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
        "formerLoginReadIds" to { JsonArray(emptyList()) },
        "bookingLoadStart" to { JsonObject(mapOf("startDayKey" to JsonNull, "reload" to JsonPrimitive(false))) },
        "bookingQueryPlan" to { json("""{"queries":[{"kind":"own","collection":"bookings","field":"operativeId","op":"in","values":["sam"]}]}""") },
        "parseOperativeDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "parseBookingDocument" to { a -> JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(a[1].jsonObject + ("id" to a[0])))) },
        "liveCollection" to { json("""{"path":"organizations/{orgId}/tasks"}""") },
        "parseTaskDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "DEADLINE_ASSIGNMENTS_DOCUMENT_ID" to { JsonPrimitive("deadlineAssignments") },
        // As the packed rule without job ids: the document's own keys, in capitals.
        "deadlineAssignedProjectIds" to { a ->
            assertEquals("no job is loaded yet", JsonNull, a[2])
            datedJobs(a)
        },
        // The job of every booking and day given, then those of the tasks and deadlines that name them.
        "jobReadIds" to { a ->
            val context = a[1].jsonObject
            // Sam's account, and any row of theirs on the Operatives list.
            val people = sam + context.getValue("operatives").jsonArray.map { it.jsonObject.getValue("id") }
            val tasks = context.getValue("tasks").jsonArray.map { it.jsonObject }.filter { task -> task.getValue("assignedOperativeIds").jsonArray.any { it in people } }
            val days = context.getValue("bookings").jsonArray.mapNotNull { it.jsonObject["projectId"] } +
                context.getValue("managerSiteBookings").jsonArray.mapNotNull { it.jsonObject["locationId"] }
            JsonArray((days + tasks.map { it.getValue("projectId") } + context.getValue("deadlineJobIds").jsonArray).distinct().sortedBy { (it as JsonPrimitive).content })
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

    /** The jobs whose deadlines name one of the person's ids. */
    private fun datedJobs(a: JsonArray): JsonElement {
        val people = a[1].jsonArray
        return JsonArray((a[0].jsonObject["projects"] as? JsonObject).orEmpty().filterValues { named -> named.jsonArray.any { it in people } }.keys.map(::JsonPrimitive))
    }

    /** What the Projects list and a job's Deadlines page ask as well; everybody sees every job read, and all are active. */
    private val pageRules = rules + mapOf<String, (JsonArray) -> JsonElement>(
        "liveCollection" to { a -> JsonObject(mapOf("path" to JsonPrimitive("organizations/{orgId}/" + if (a[0] == JsonPrimitive("deadlines")) "settings/{docId}" else "tasks"))) },
        "deadlinesDocumentId" to { JsonPrimitive("deadlines_of_the_job") },
        "deadlineAssignedProjectIds" to { a -> datedJobs(a) },
        "worksListMembership" to { a -> JsonArray(a[0].jsonArray.filter { it.jsonObject["collection"] == a[1] }) },
        "visibleJobs" to { a -> a[0] },
        "worksTabCounts" to { a -> a[0].jsonArray.size.let { json("""{"all":$it,"active":$it,"upcoming":0,"completed":0}""") } },
        "worksInTab" to { a -> if (a[1] == JsonPrimitive("active")) a[0] else JsonArray(emptyList()) },
        "defaultWorksListTab" to { JsonPrimitive("active") },
        "hasMyWorksList" to { JsonPrimitive(false) },
        "myWorksTabLabel" to { JsonPrimitive("My Projects") },
        "myWorksEmptyTitle" to { JsonPrimitive("No projects in your list yet") },
        "myWorksEmptyActionLabel" to { JsonPrimitive("Choose projects") },
        "canCreateJob" to { JsonPrimitive(false) },
        "worksListUnmatchedOperative" to { JsonPrimitive(false) },
        "worksCards" to { a ->
            JsonArray(a[0].jsonObject.getValue("jobs").jsonArray.map {
                json("""{"status":"active","progress":0,"deadline":{"label":"","tone":"ok"},"type":{"label":"","swatch":""},"managerName":""}""")
            })
        },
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

        /** What is given to a read of every booking ever, instead of [bookings]; null: it has not answered. */
        val wholeHistory = MutableStateFlow<PlannedRows?>(null)

        /** The bookings are read from a day on, until the whole history is asked for. */
        val bounded get() = bookingsFrom.any { it != null }

        /** The start of each read of the bookings. */
        val bookingsFrom = mutableListOf<Long?>()
        val tasks = MutableStateFlow(tasks)
        val deadlines = MutableStateFlow(deadlines)
        val operatives = MutableStateFlow(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        val managerDays = MutableStateFlow<PlannedRows?>(null)

        /** The jobs whose documents have said nothing yet. */
        val unread = MutableStateFlow(emptySet<String>())

        /** Every listener started, by collection. */
        val started = mutableListOf<String>()

        override val retryAsks: Flow<Unit> get() = retries.asked
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val query = queries.singleOrNull() ?: return none
            started += query.collection
            return when (query.collection) {
                "bookings" -> {
                    bookingsFrom += dateFromMs
                    // A read with no first day has the older bookings too, once a test says there are some.
                    if (dateFromMs == null && bounded) wholeHistory.filterNotNull() else bookings.filterNotNull()
                }
                "tasks" -> tasks.filterNotNull()
                "managerSiteBookings" -> managerDays.filterNotNull()
                "operatives" -> operatives
                "projects" -> if (query is PlannedQuery.Documents) unread.map { documents(query.ids, it) } else flowOf(PlannedRows(jobs, fromCache = false, failedSources = 0))
                else -> none
            }
        }

        /** One source for each id, as [FirestorePlannedListener] reads them: the list grows as each one answers. */
        private fun documents(ids: List<String>, unread: Set<String>): PlannedRows {
            val states = PlannedSourceStates(ids.size)
            ids.forEachIndexed { i, id -> if (id !in unread) states.snapshot(i, jobs.filter { it.id == id }, fromCache = false, pendingWrites = false) }
            return states.rows()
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
        rules: Map<String, (JsonArray) -> JsonElement> = this@OperativeJobReadsTest.rules, operatives: PlannedRows = server(),
        unread: Set<String> = emptySet(), config: Flow<JsonObject?> = flowOf(null), silent: () -> Boolean = { false },
    ) {
        val retries = ReadRetries()
        val listener = Listener(retries, bookings, tasks, deadlines).also {
            it.operatives.value = operatives
            it.unread.value = unread
        }
        private val canned = CannedEngine(rules)
        val engine: RulebookEngine = object : RulebookEngine by canned {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean) =
                if (function == "jobReadIds" && silent()) RuleAnswer.NoAnswer("turned off") else canned.call(function, args, memo)
        }
        val session = Session("sam", "sam@test.example", "org-1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val org = OrganizationData(engine, listener, session, config, flowOf(emptyList()), scope.backgroundScope, nowMs = { now })
        val seen = mutableListOf<Live?>()

        /** Reads the jobs until it is cancelled (the app was left). */
        val reading: Job = scope.backgroundScope.launch { org.jobs.collect { seen += it } }

        init {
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

    /** Known issue #733: the jobs of the days from when they were a manager had no name, on My Schedule and on the overtime report. */
    @Test fun theJobOfADayBookedAsAManagerIsReadToo() = runTest {
        val rig = Rig(this, booked, rules = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "bookingQueryPlan" to { json("""{"queries":[{"kind":"own","collection":"bookings","field":"operativeId","op":"in","values":["sam"]},
                {"kind":"own","collection":"managerSiteBookings","field":"managerId","op":"in","values":["sam"]}]}""") },
            "parseManagerSiteBookingDocument" to { a -> JsonObject(mapOf("ok" to JsonPrimitive(true), "booking" to JsonObject(a[1].jsonObject + ("id" to a[0])))) },
        ))
        assertEquals("shown at once, without waiting for those days", setOf("job-booked"), jobs(rig.last()))
        assertTrue("and more may come", rig.last().moreToCome)
        rig.listener.managerDays.value = server(
            StoredDocument("m1", json("""{"managerId":"sam","locationType":"project","locationId":"job-other"}""")),
            StoredDocument("m2", json("""{"managerId":"sam","locationType":"office"}""")),
        )
        runCurrent()
        assertEquals(setOf("job-booked", "job-other"), jobs(rig.last()))
        assertTrue("up to date", rig.whole().isNotEmpty())
    }

    /** The jobs named so far show at once, and say that more may come; without the bookings nothing is known yet. */
    @Test fun theJobsAreNeverCalledWholeBeforeAllThreeHaveAnswered() = runTest {
        val shown = mapOf("bookings" to null, "tasks" to setOf("job-booked", "job-dated"), "deadlines" to setOf("job-booked", "job-task"))
        for ((missing, named) in shown) {
            val rig = Rig(this, booked.takeIf { missing != "bookings" }, tasked.takeIf { missing != "tasks" }, dated.takeIf { missing != "deadlines" })
            assertEquals("$missing to come", named, (rig.seen.lastOrNull() as Live.Rows?)?.let { jobs(it) })
            assertEquals("$missing to come: never whole", emptyList<Set<String?>>(), rig.whole())
            assertTrue("$missing to come: said", rig.seen.filterNotNull().all { it is Live.Rows && it.moreToCome && it.fromCache })
            rig.listener.bookings.value = booked
            rig.listener.tasks.value = tasked
            rig.listener.deadlines.value = dated
            runCurrent()
            assertEquals(missing, listOf(setOf("job-booked", "job-task", "job-dated")), rig.whole().distinct())
            assertFalse("$missing: nothing more to come", rig.last().moreToCome)
        }
    }

    /** A task given to Sam's row on the Operatives list: the phone's own copy of that list may not have the row yet. */
    @Test fun anOperativesListFromThePhonesCopyIsNotAWholeAnswer() = runTest {
        val rig = Rig(this, bookings = booked, tasks = server(task("t1", "job-task", person = "sam-row")), operatives = phoneOnly)
        assertEquals(setOf("job-booked"), jobs(rig.last()))
        assertEquals("not up to date", emptyList<Set<String?>>(), rig.whole())
        rig.listener.operatives.value = server(StoredDocument("sam-row", json("""{"email":"sam@test.example"}""")))
        runCurrent()
        assertEquals(listOf(setOf("job-booked", "job-task")), rig.whole().distinct())
    }

    /** The pages that need the tasks say the rules did not load; the booked jobs still show, as one read short. */
    @Test fun aListWithoutARulebookAnswerCountsAsAReadThatFailed() = runTest {
        val rig = Rig(this, bookings = booked, tasks = tasked, rules = rules - "liveCollection")
        assertEquals(setOf("job-booked"), jobs(rig.last()))
        assertEquals(1, rig.last().failedSources)
        assertEquals(emptyList<Set<String?>>(), rig.whole())
        assertFalse("it has answered", rig.last().moreToCome)
    }

    /**
     * What a job's page says of a job that is not among them: loading while it may still come. It waits 10 seconds at most
     * for the server, and as long as it takes for a list that has said nothing at all.
     */
    @Test fun aJobStillToBeNamedIsNotSaidToBeMissing() = runTest {
        val rig = Rig(this, bookings = booked, tasks = null)
        fun page(online: Boolean, waited: Boolean) = JobDetailData.missing(rig.last(), online, waited)
        assertEquals("online", JobDetailState.Loading, page(online = true, waited = false))
        assertEquals("the phone's copy has said nothing yet", JobDetailState.Loading, page(online = false, waited = false))
        assertEquals("nor after the wait", JobDetailState.Loading, page(online = true, waited = true))
        rig.listener.tasks.value = phoneOnly
        runCurrent()
        assertEquals("the server has not answered", JobDetailState.Loading, page(online = true, waited = false))
        assertEquals("the wait is over", JobDetailState.Unread(NotRead.WAITING), page(online = true, waited = true))
        assertEquals("no signal", JobDetailState.Unread(NotRead.WAITING), page(online = false, waited = false))
        rig.listener.tasks.value = phoneOnly.copy(failedSources = 1)
        runCurrent()
        assertEquals("a read that failed", JobDetailState.Unread(NotRead.FAILED), page(online = true, waited = true))
        rig.listener.tasks.value = tasked
        runCurrent()
        assertEquals("every list has answered", JobDetailState.NotFound, page(online = true, waited = false))
    }

    /** A notice's job and a change sent later are looked up once: not before every list has named its jobs. */
    @Test fun aSingleLookUpWaitsForEveryJobToBeNamed() = runTest {
        val rig = Rig(this, bookings = booked, tasks = null)
        assertEquals(emptyList<Live>(), rig.seen.asFlow().everyJobNamed().toList())
        rig.listener.tasks.value = tasked
        runCurrent()
        assertEquals(setOf("job-booked", "job-task"), jobs(rig.seen.asFlow().everyJobNamed().first() as Live.Rows))
    }

    /**
     * A task names a job new to this phone (a push opens it): the documents of the jobs come one at a time, and the first is
     * not the whole list. Until the new one has answered no page may say there is no such job, and a single look-up waits.
     */
    @Test fun aJobNamedButNotReadYetIsStillToCome() = runTest {
        val rig = Rig(this, bookings = booked)
        assertFalse("the booked job is all there is", rig.last().moreToCome)
        rig.listener.unread.value = setOf("job-task")
        rig.listener.tasks.value = tasked
        runCurrent()
        assertEquals("the first document", setOf("job-booked"), jobs(rig.last()))
        assertTrue("another is on its way", rig.last().moreToCome && rig.last().fromCache)
        assertEquals("not looked up yet", emptyList<Live>(), flowOf(rig.last()).everyJobNamed().toList())
        assertEquals("the job's page", JobDetailState.Loading, JobDetailData.missing(rig.last(), online = false, waited = false))
        rig.listener.unread.value = emptySet()
        runCurrent()
        assertEquals(setOf("job-booked", "job-task"), jobs(rig.last()))
        assertFalse("nothing more to come", rig.last().moreToCome)
    }

    /**
     * Projects and Small works: with one of two jobs read the list would say "All 1" and grow, so it is still loading. A
     * list that was whole stays while one more job is read: no spinner again.
     */
    @Test fun aWorksListIsShownOnlyWhole() = runTest {
        val rig = Rig(this, bookings = booked, tasks = tasked, rules = pageRules, unread = setOf("job-task"))
        val shown = mutableListOf<WorksListState>()
        val works = WorksListData(rig.engine, rig.org, rig.listener, rig.session, "projects", backgroundScope, nowMs = { now })
        backgroundScope.launch { works.list.collect { shown += it } }
        runCurrent()
        assertEquals("one of the two is read", setOf("job-booked"), jobs(rig.last()))
        assertEquals(listOf<WorksListState>(WorksListState.Loading), shown)

        fun lists() = shown.filterIsInstance<WorksListState.Ready>().map { ready -> ready.visible.map { it.text("id") }.toSet() }.distinct()
        rig.listener.unread.value = emptySet()
        runCurrent()
        val two = setOf<String?>("job-booked", "job-task")
        assertEquals(listOf(two), lists())
        assertEquals(2, (shown.last() as WorksListState.Ready).counts["all"])

        rig.listener.unread.value = setOf("job-dated")
        rig.listener.deadlines.value = dated
        runCurrent()
        assertTrue("a third is on its way", rig.last().moreToCome)
        assertEquals("the two stay", listOf(two), lists())
        assertTrue("and are what is shown", shown.last() is WorksListState.Ready)
        rig.listener.unread.value = emptySet()
        runCurrent()
        assertEquals(listOf(two, two + "job-dated"), lists())
        assertEquals("one spinner, before the first list", 1, shown.count { it == WorksListState.Loading })
    }

    /** What the Projects list of [rig]'s person shows, in order. */
    private fun TestScope.projectsList(rig: Rig): List<WorksListState> {
        val shown = mutableListOf<WorksListState>()
        val works = WorksListData(rig.engine, rig.org, rig.listener, rig.session, "projects", backgroundScope, nowMs = { now })
        backgroundScope.launch { works.list.collect { shown += it } }
        runCurrent()
        return shown
    }

    private fun WorksListState.jobIds() = (this as WorksListState.Ready).visible.map { it.text("id") }.toSet()

    /**
     * As the phone starts: the bookings are downloaded from a day this week. `bookingLoadStart` as the packed rule: the whole
     * history (`fullHistory`) has no first day.
     */
    private fun boundedRules(from: Map<String, (JsonArray) -> JsonElement>, asked: MutableList<JsonElement?>, silent: () -> Boolean = { false }) =
        from + mapOf<String, (JsonArray) -> JsonElement>(
            "bookingLoadStart" to { a ->
                val whole = a.last() == JsonPrimitive(true) || (a.last() as? JsonObject)?.get("fullHistory") == JsonPrimitive(true)
                asked += a.last()
                if (whole && silent()) JsonNull
                else JsonObject(mapOf("startDayKey" to if (whole) JsonNull else JsonPrimitive("2026-12-09"), "reload" to JsonPrimitive(!whole)))
            },
        )

    /** Sam's only booking on job-booked is from before this week; job-task is his by a task. */
    private fun TestScope.lastWorkedLongAgo(rules: Map<String, (JsonArray) -> JsonElement>, tasks: PlannedRows = server()) =
        Rig(this, bookings = server(), tasks = tasks, rules = rules).also { it.listener.wholeHistory.value = booked }

    /**
     * Fails without the fix: the list read this week's bookings only, so a job last worked on before it was not on Projects.
     * Never "no projects" (or a shorter list) first: it is loading until the whole history is in.
     */
    @Test fun aJobLastWorkedOnBeforeThisWeekIsStillTheirs() = runTest {
        val rig = lastWorkedLongAgo(boundedRules(pageRules, mutableListOf()), tasks = tasked)
        assertEquals("the other pages need this week only", setOf("job-task"), jobs(rig.last()))
        val whole = rig.listener.wholeHistory.value
        rig.listener.wholeHistory.value = null
        val shown = projectsList(rig)
        assertEquals("the history is on its way", listOf<WorksListState>(WorksListState.Loading), shown)
        rig.listener.wholeHistory.value = whole
        runCurrent()
        assertEquals(listOf(setOf<String?>("job-booked", "job-task")), shown.filterIsInstance<WorksListState.Ready>().map { it.jobIds() }.distinct())
        assertTrue("nothing after it", shown.last() is WorksListState.Ready)
    }

    /** The same on Site audits: the jobs whose audits they may look at. */
    @Test fun aJobLastWorkedOnBeforeThisWeekIsInSiteAuditsToo() = runTest {
        val shown = siteAuditJobs(lastWorkedLongAgo(boundedRules(auditRules, mutableListOf())))
        val lists = shown.filterIsInstance<SiteState.Ready<SiteAuditBrowse>>().map { ready -> ready.value.jobs.map { it.id }.toSet() }.distinct()
        assertEquals(listOf(setOf("job-booked")), lists)
    }

    /** Staff list every job already: their bookings are everybody's, and no more of them are read than before. */
    @Test fun staffNeverReadTheWholeHistoryForTheList() = runTest {
        val asked = mutableListOf<JsonElement?>()
        val rig = Rig(this, bookings = booked, rules = boundedRules(pageRules + staffRules.filterKeys { it in setOf("taskViewerRole", "jobQueryPlan") }, asked))
        assertEquals(setOf<String?>("job-booked", "job-task", "job-dated", "job-other"), projectsList(rig).last().jobIds())
        assertEquals("the start of the download is asked for once", 1, asked.size)
        assertEquals(listOf<Long?>(1_796_774_400_000), rig.listener.bookingsFrom)
    }

    /** No rulebook answer for the whole history: said, never a list of this week's jobs; "Try again" asks again. */
    @Test fun withoutAnAnswerForTheHistoryTheListSaysSo() = runTest {
        var silent = true
        val rig = lastWorkedLongAgo(boundedRules(pageRules, mutableListOf()) { silent }, tasks = tasked)
        val shown = projectsList(rig)
        assertEquals(WorksListState.RulesUnavailable, shown.last())
        assertTrue(shown.none { it is WorksListState.Ready })
        silent = false
        rig.retries.askAndWait()
        runCurrent()
        assertEquals(setOf<String?>("job-booked", "job-task"), shown.last().jobIds())
    }

    /** The app left for a minute: the list still stands when it is back, never the spinner, and is read again (known issue #1171). */
    @Test fun theListStillStandsWhenTheAppIsBack() = runTest {
        val rig = Rig(this, bookings = booked, tasks = tasked, rules = pageRules)
        val works = WorksListData(rig.engine, rig.org, rig.listener, rig.session, "projects", backgroundScope, nowMs = { now })
        val before = mutableListOf<WorksListState>()
        val page = backgroundScope.launch { works.list.collect { before += it } }
        runCurrent()
        val two = setOf<String?>("job-booked", "job-task")
        assertEquals(two, before.last().jobIds())

        page.cancel()
        rig.reading.cancel()
        advanceTimeBy(60_000)
        rig.listener.started.clear()
        rig.listener.bookings.value = null
        val back = mutableListOf<WorksListState>()
        backgroundScope.launch { works.list.collect { back += it } }
        runCurrent()
        assertTrue("the bookings are read again", "bookings" in rig.listener.started)
        assertEquals("and have not answered yet", two, back.last().jobIds())
        rig.listener.bookings.value = booked
        runCurrent()
        assertEquals(two, back.last().jobIds())
        assertTrue("never the spinner", back.none { it == WorksListState.Loading })
    }

    /** A list kept while one more job is read is never one made for other ids than the person has now. */
    @Test fun aKeptListIsNotShownToAViewerWhoHasChanged() = runTest {
        var people = sam
        val rig = Rig(this, bookings = booked, tasks = tasked, rules = pageRules + ("personIdSet" to { _: JsonArray -> people }))
        val shown = projectsList(rig)
        val two = setOf<String?>("job-booked", "job-task")
        assertEquals(two, shown.last().jobIds())
        rig.listener.unread.value = setOf("job-dated")
        rig.listener.deadlines.value = dated
        runCurrent()
        assertTrue("one more is on its way", rig.last().moreToCome)
        assertEquals("the list stays", two, shown.last().jobIds())

        people = ids("sam", "sam-before")
        rig.listener.operatives.value = server(StoredDocument("sam-before", json("{}")))
        runCurrent()
        assertTrue("still on its way", rig.last().moreToCome)
        assertEquals("not for the ids they have now", WorksListState.Loading, shown.last())
        rig.listener.unread.value = emptySet()
        runCurrent()
        assertEquals(two + "job-dated", shown.last().jobIds())
    }

    /** Taken off a job: it goes at once, or, with another job still to be read, together with that one's arrival. */
    @Test fun aJobTheyWereTakenOffLeavesTheList() = runTest {
        val off = server(task("t2", "job-other", person = "kim"))
        val alone = Rig(this, bookings = booked, tasks = tasked, rules = pageRules)
        val shownAlone = projectsList(alone)
        assertEquals(setOf<String?>("job-booked", "job-task"), shownAlone.last().jobIds())
        alone.listener.tasks.value = off
        runCurrent()
        assertEquals("nothing else to read", setOf<String?>("job-booked"), shownAlone.last().jobIds())

        val another = Rig(this, bookings = booked, tasks = tasked, rules = pageRules)
        val shown = projectsList(another)
        another.listener.unread.value = setOf("job-dated")
        another.listener.deadlines.value = dated
        runCurrent()
        another.listener.tasks.value = off
        runCurrent()
        assertTrue("the other is on its way", another.last().moreToCome)
        another.listener.unread.value = emptySet()
        runCurrent()
        assertEquals(setOf<String?>("job-booked", "job-dated"), shown.last().jobIds())
    }

    /** [pageRules] and what Site audits asks of them: nobody wrote an audit. */
    private val auditRules = pageRules + mapOf<String, (JsonArray) -> JsonElement>(
        "siteAuditAuthoredJobIds" to { JsonArray(emptyList()) },
        "normalizeDocumentId" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.lowercase()) },
    )

    /** What Site audits' own list of jobs shows [rig]'s person, in order. */
    private fun TestScope.siteAuditJobs(rig: Rig): List<SiteState<SiteAuditBrowse>> {
        val shown = mutableListOf<SiteState<SiteAuditBrowse>>()
        val works = WorksListData(rig.engine, rig.org, rig.listener, rig.session, "projects", backgroundScope, nowMs = { now })
        val audits = SiteAuditJobsData(rig.engine, rig.org, rig.listener, rig.session, "projects", backgroundScope, works.list, nowMs = { now })
        backgroundScope.launch { audits.browse.collect { shown += it } }
        runCurrent()
        return shown
    }

    /** Both of Site audits' lists show the address `tidyUkPostcodesInText` gives (iOS `displaySiteAddress`), never the stored text; a blank one has none. */
    @Test fun theSiteAuditJobsShowTheirAddressTidied() = runTest {
        val rig = Rig(this, bookings = booked, tasks = tasked, rules = auditRules + mapOf<String, (JsonArray) -> JsonElement>(
            "canOpenSiteAudit" to { JsonPrimitive(true) },
            "parseJobDocument" to { a ->
                val address = if (a[0] == JsonPrimitive("job-task")) " " else "1 High St, London SW1X9HR"
                JsonObject(mapOf("id" to a[0], "collection" to a[2].jsonObject.getValue("kind"), "siteAddress" to JsonPrimitive(address)))
            },
            "tidyUkPostcodesInText" to { a ->
                assertEquals("a blank one is not asked about", JsonPrimitive("1 High St, London SW1X9HR"), a[0])
                JsonPrimitive("1 High St, London SW1X 9HR")
            },
        ))
        val works = WorksListData(rig.engine, rig.org, rig.listener, rig.session, "projects", backgroundScope, nowMs = { now })
        val audits = SiteAuditJobsData(rig.engine, rig.org, rig.listener, rig.session, "projects", backgroundScope, works.list, nowMs = { now })
        val lists = mutableMapOf<String, List<SiteAuditJob>>()
        backgroundScope.launch { audits.browse.collect { if (it is SiteState.Ready) lists["the hub"] = it.value.jobs } }
        backgroundScope.launch { audits.create.collect { if (it is SiteState.Ready) lists["a new audit"] = it.value.jobs } }
        runCurrent()
        val shown = mapOf("job-booked" to "1 High St, London SW1X 9HR", "job-task" to null)
        assertEquals(mapOf("the hub" to shown, "a new audit" to shown), lists.mapValues { (_, jobs) -> jobs.associate { it.id to it.address } })
    }

    /** As [aKeptListIsNotShownToAViewerWhoHasChanged], for Site audits' own list of jobs; and it stays when only a security switch has changed. */
    @Test fun theSiteAuditJobsAreNotShownToAViewerWhoHasChanged() = runTest {
        var people = sam
        val switches = MutableStateFlow<JsonObject?>(null)
        val changing = mapOf<String, (JsonArray) -> JsonElement>("personIdSet" to { people }, "securitySwitchOn" to { JsonPrimitive(switches.value != null) })
        val rig = Rig(this, bookings = booked, tasks = tasked, rules = auditRules + changing, config = switches)
        val shown = siteAuditJobs(rig)
        fun last() = (shown.last() as SiteState.Ready<SiteAuditBrowse>).value.jobs.map { it.id }.toSet()
        val two = setOf("job-booked", "job-task")
        assertEquals(two, last())
        rig.listener.unread.value = setOf("job-dated")
        rig.listener.deadlines.value = dated
        runCurrent()
        assertEquals("the list stays while one more is read", two, last())

        // The same person, a security switch turned on: nothing starts again.
        val soFar = shown.size
        switches.value = json("""{"enforcedReads":true}""")
        runCurrent()
        assertTrue("the switch is in", (rig.org.viewer.first() as ViewerState.Ready).viewer.enforcedReads)
        assertTrue("still on its way", rig.last().moreToCome)
        assertEquals("the list stays", emptyList<SiteState<SiteAuditBrowse>>(), shown.drop(soFar).filterNot { it is SiteState.Ready<*> })
        assertEquals(two, last())

        people = ids("sam", "sam-before")
        rig.listener.operatives.value = server(StoredDocument("sam-before", json("{}")))
        runCurrent()
        assertTrue("still on its way", rig.last().moreToCome)
        assertEquals("not for the ids they have now", SiteState.Loading, shown.last())
        rig.listener.unread.value = emptySet()
        runCurrent()
        assertEquals(two + "job-dated", last())
    }

    /** Site audits' own list of jobs neither shrinks nor grows back while the jobs are read again for one more. */
    @Test fun theSiteAuditJobsStayWhileOneMoreIsRead() = runTest {
        val rig = Rig(this, bookings = booked, tasks = tasked, rules = auditRules)
        val shown = siteAuditJobs(rig)
        fun lists() = shown.filterIsInstance<SiteState.Ready<SiteAuditBrowse>>().map { ready -> ready.value.jobs.map { it.id }.toSet() }.distinct()
        val two = setOf("job-booked", "job-task")
        assertEquals(listOf(two), lists())

        // The new read gives one job first, as Firestore does.
        rig.listener.unread.value = setOf("job-task", "job-dated")
        rig.listener.deadlines.value = dated
        runCurrent()
        assertEquals("half read", setOf("job-booked"), jobs(rig.last()))
        assertEquals("the two stay", listOf(two), lists())
        rig.listener.unread.value = emptySet()
        runCurrent()
        assertEquals(listOf(two, two + "job-dated"), lists())
        assertTrue("never a spinner in between", shown.dropWhile { it !is SiteState.Ready<*> }.all { it is SiteState.Ready<*> })
    }

    /** A job's Deadlines page: "not found" only once every job named has been read. */
    @Test fun aJobsDeadlinesWaitForEveryJobToBeRead() = runTest {
        val rig = Rig(this, bookings = booked, tasks = tasked, rules = pageRules, unread = setOf("job-task"))
        fun page(jobId: String): List<DeadlinesState> {
            val shown = mutableListOf<DeadlinesState>()
            val deadlines = DeadlinesData(rig.engine, rig.org, rig.listener, rig.session, jobId, "projects", backgroundScope, nowMs = { now })
            backgroundScope.launch { deadlines.state.collect { shown += it } }
            return shown
        }
        val named = page("job-task")
        val nobodys = page("job-none")
        runCurrent()
        assertEquals("its job is on its way", listOf<DeadlinesState>(DeadlinesState.Loading), named)
        assertEquals("it may still be", listOf<DeadlinesState>(DeadlinesState.Loading), nobodys)
        rig.listener.unread.value = emptySet()
        runCurrent()
        assertEquals("nobody names it", listOf(DeadlinesState.Loading, DeadlinesState.NotFound), nobodys)
        // Found: the page goes on to the deadlines' own rules, which are not canned here.
        assertEquals("never \"not found\"", listOf(DeadlinesState.Loading, DeadlinesState.RulesUnavailable), named)
    }

    /** The bookings are read by several queries when the person has many ids: the first one's jobs are not all of them. */
    @Test fun whileSomeBookingsAreStillToComeMoreJobsMayBeNamed() = runTest {
        val rig = Rig(this, bookings = booked.copy(fromCache = true, serverAnswered = false, everySourceSpoke = false))
        assertEquals(setOf("job-booked"), jobs(rig.last()))
        assertTrue(rig.last().moreToCome && rig.last().fromCache)
        rig.listener.bookings.value = booked
        runCurrent()
        assertFalse(rig.last().moreToCome)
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
