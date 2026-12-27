package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.nameInitials
import us.projectplanner.android.rulebook.taskPersonOf
import us.projectplanner.android.rulebook.text
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Tasks, a job's page and its deadlines from stored documents, through the readers and the §21, §23 and §34 rules,
 * as the app runs them. Today is Tuesday 8 December 2026 in London.
 */
@RunWith(AndroidJUnit4::class)
class TasksDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val nowMs = Instant.parse("2026-12-08T10:00:00Z").toEpochMilli()
    private val now = { nowMs }
    private fun day(iso: String) = Timestamp(Instant.parse(iso).epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    private val stored = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB")),
        "users" to listOf(
            doc("admin-uid", "organizationId" to "orgA", "email" to "boss@example.test", "role" to "admin", "firstName" to "Bo", "surname" to "Boss"),
            doc("op-uid", "organizationId" to "orgA", "email" to "op@example.test", "role" to "operative", "firstName" to "Al", "surname" to "Op",
                "formerUserIds" to listOf("invite-op")),
        ),
        "operatives" to listOf(doc("op-row", "firstName" to "Al", "lastName" to "Op", "email" to "op@example.test", "isActive" to true)),
        "managers" to listOf(doc("m-row", "firstName" to "Mo", "lastName" to "Manager", "email" to "mo@example.test")),
        "subcontractors" to emptyList(),
        "bookings" to listOf(
            doc("b1", "operativeId" to "op-row", "projectId" to "p-booked", "date" to day("2026-12-08T09:00:00Z"), "status" to "Tentative", "timeSlot" to "FULL DAY"),
        ),
        "managerSiteBookings" to emptyList(),
        "subcontractorBookings" to emptyList(),
        "holidayBookings" to emptyList(),
        "projects" to listOf(
            doc("p-booked", "jobNumber" to "P1", "siteName" to "Booked", "siteAddress" to "1 High Street", "description" to "Fit-out",
                "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z"), "managerIds" to listOf("m-row"), "client" to mapOf("name" to "Acme")),
            doc("p-task", "jobNumber" to "P2", "siteName" to "Tasked", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
            doc("p-deadline", "jobNumber" to "P3", "siteName" to "Dated", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
            doc("p-other", "jobNumber" to "P4", "siteName" to "Other", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
        ),
        "smallWorks" to emptyList(),
        "tasks" to listOf(
            doc("t-late", "title" to "Fix fuse board", "projectId" to "p-booked", "status" to "To Do", "priority" to "High",
                "dueDate" to day("2026-12-01T10:00:00Z"), "assignedOperativeIds" to listOf("op-row"), "createdBy" to "Bo Boss",
                "createdByUserId" to "admin-uid", "createdAt" to day("2026-11-20T10:00:00Z"),
                "items" to listOf(mapOf("id" to "i1", "title" to "Isolate"), mapOf("id" to "i2", "title" to "Replace")), "completedItemIds" to listOf("i1")),
            doc("t-soon", "title" to "Paint hall", "projectId" to "p-booked", "status" to "In Progress", "priority" to "Normal",
                "dueDate" to day("2026-12-09T10:00:00Z"), "assignedManagerIds" to listOf("m-row")),
            doc("t-done", "title" to "Survey", "projectId" to "p-booked", "status" to "Completed", "completedAt" to day("2026-12-05T10:00:00Z"),
                "completionImages" to listOf("https://files.example.test/proof.jpg", "http://files.example.test/plain.jpg"),
                "completionFiles" to listOf("https://files.example.test/cert.pdf")),
            doc("t-elsewhere", "title" to "Snag list", "projectId" to "p-task", "status" to "To Do", "assignedOperativeIds" to listOf("op-row")),
        ),
        "organizations/orgA/settings/deadlines_projects_P-BOOKED" to listOf(doc("deadlines_projects_P-BOOKED", "items" to listOf(
            mapOf("id" to "d1", "title" to "1st fix", "due" to day("2026-12-10T12:00:00Z"), "start" to day("2026-11-01T00:00:00Z"),
                "status" to "inProgress", "progress" to 20, "location" to "Ground Floor", "trade" to "Electrical", "assignees" to listOf("Al Op"),
                "fileURL" to "https://files.example.test/drawings.pdf", "fileName" to "drawings.pdf", "siteAuditId" to "a1", "siteAuditTitle" to "Pre-start walk"),
            mapOf("id" to "d2", "title" to "Handover", "due" to day("2026-12-01T12:00:00Z"), "status" to "complete", "completedAt" to day("2026-11-30T10:00:00Z"),
                "fileURL" to "http://files.example.test/handover.pdf"),
        ))),
        // P-TASK's deadlines: one assigned to the operative, one under their former invite id (stored upper case), one not.
        "organizations/orgA/settings/deadlines_projects_P-TASK" to listOf(doc("deadlines_projects_P-TASK", "items" to listOf(
            mapOf("id" to "d3", "title" to "Pull cables", "due" to day("2026-12-18T12:00:00Z"), "status" to "inProgress", "progress" to 10,
                "assigneeUserIds" to listOf("op-uid"), "history" to listOf(mapOf("id" to "h1", "type" to "created", "at" to day("2026-11-18T09:00:00Z"), "author" to "Bo Boss"))),
            mapOf("id" to "d4", "title" to "Test circuits", "due" to day("2026-12-16T12:00:00Z"), "start" to day("2026-12-01T00:00:00Z"),
                "status" to "notStarted", "progress" to 0, "assigneeUserIds" to listOf("INVITE-OP")),
            mapOf("id" to "d5", "title" to "Sign off", "due" to day("2026-12-19T12:00:00Z"), "status" to "notStarted", "progress" to 0,
                "assigneeUserIds" to listOf("admin-uid")),
        ))),
        "organizations/orgA/settings/deadlineAssignments" to listOf(doc("deadlineAssignments", "projects" to mapOf("P-DEADLINE" to listOf("op-uid")))),
    )

    /**
     * [tasksSilent]: the tasks and the jobs' deadlines have said nothing yet, as online on a phone that has never read them.
     * [deadlinesSilent]: the deadlines only. [arriving]: documents that answer when the test says, by path.
     */
    private class Listener(
        private val stored: Map<String, List<StoredDocument>>, private val tasksSilent: Boolean, private val deadlinesSilent: Boolean,
        private val arriving: Map<String, Flow<PlannedRows>>,
    ) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (tasksSilent && queries.any { it.collection == "tasks" }) flow { awaitCancellation() } else flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> =
            arriving[path] ?: if (deadlinesSilent && path.endsWith("/deadlineAssignments")) flow { awaitCancellation() } else flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
    }

    private suspend fun session(uid: String, level: String, stored: Map<String, List<StoredDocument>>): Session {
        val raw = stored.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        return Session(uid, raw.text("email"), "orgA", "Acme Build", zone, level, person, raw)
    }

    private class World(val session: Session, val listener: PlannedListener, val org: OrganizationData, val scope: CoroutineScope)

    private suspend fun world(
        uid: String, level: String, stored: Map<String, List<StoredDocument>> = this.stored, tasksSilent: Boolean = false, deadlinesSilent: Boolean = tasksSilent,
        arriving: Map<String, Flow<PlannedRows>> = emptyMap(),
    ): World {
        val listener = Listener(stored, tasksSilent, deadlinesSilent, arriving)
        val scope = CoroutineScope(Dispatchers.Default)
        val session = session(uid, level, stored)
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
        return World(session, listener, org, scope)
    }

    private fun tasks(w: World) = TasksData(engine, w.org, w.session, w.scope, nowMs = now)

    private fun ids(rows: List<JsonObject>?) = rows?.map { it.text("id") }

    @Test fun anAdminSeesEveryTaskInItsTabs() = runTest(timeout = 120.seconds) {
        val hub = tasks(world("admin-uid", "admin")).hub(flowOf(null)).first { it !is TaskHubState.Loading }
        assertTrue("got $hub", hub is TaskHubState.Ready)
        hub as TaskHubState.Ready
        assertEquals("everyone", hub.scope)
        assertEquals(mapOf("active" to 3, "overdue" to 1, "completed" to 1), hub.slice.counts)
        // sortTasksForTab: overdue first, then by due day.
        assertEquals("t-late", ids(hub.slice.tabs["active"])?.first())
        assertEquals(listOf("t-late"), ids(hub.slice.tabs["overdue"]))
        assertEquals(listOf("t-done"), ids(hub.slice.tabs["completed"]))
        val late = hub.board.words.getValue("t-late")
        assertEquals("7 days overdue", late.dueLabel)
        assertEquals("To do", late.statusLabel)
        assertEquals("High", late.priorityLabel)
        assertEquals(2, late.checklistTotal)
        assertEquals(1, late.checklistDone)
        assertEquals(listOf("Al Op"), hub.board.people.getValue("t-late").operatives)
        assertEquals(listOf("Mo Manager"), hub.board.people.getValue("t-soon").managers)
    }

    /**
     * Known issue #1830: a person's Operatives row may be on an older email and tied to their account by its stored link alone
     * (`linkedUserId`). They are one person on the task card and in the picker (`taskPersonKeys`), as with one email.
     */
    @Test fun aRowTiedByItsStoredLinkIsTheSamePerson() = runTest(timeout = 120.seconds) {
        val docs = stored + mapOf(
            "users" to stored.getValue("users") + doc("mo-uid", "organizationId" to "orgA", "email" to "mo@example.test", "role" to "manager", "firstName" to "Mo", "surname" to "Manager"),
            "operatives" to stored.getValue("operatives") + doc("mo-op", "firstName" to "Mo", "lastName" to "Manager", "email" to "mo.old@example.test", "linkedUserId" to "mo-uid", "isActive" to true),
            "tasks" to listOf(
                doc("t-both", "title" to "Snag list", "projectId" to "p-booked", "status" to "To Do", "assignedManagerIds" to listOf("m-row"), "assignedOperativeIds" to listOf("mo-op", "op-row")),
            ),
        )
        val board = (tasks(world("admin-uid", "admin", docs)).hub(flowOf(null)).first { it !is TaskHubState.Loading } as TaskHubState.Ready).board
        assertEquals("account:mo-uid", board.personKeys.taskPersonOf("m-row"))
        assertEquals("account:mo-uid", board.personKeys.taskPersonOf("mo-op"))
        assertEquals("account:op-uid", board.personKeys.taskPersonOf("op-row"))
        assertEquals(listOf("Mo Manager" to false, "Al Op" to false), board.people.getValue("t-both").assignees)
    }

    /** iOS `assigneeEntries`: managers first, everybody once, and whoever was removed still there and marked. */
    @Test fun aTasksPeopleAreEverybodyOnceWithWhoWasRemoved() = runTest(timeout = 120.seconds) {
        val docs = stored + ("tasks" to listOf(
            doc("t-people", "title" to "Snag list", "projectId" to "p-booked", "status" to "To Do", "assignedManagerIds" to listOf("m-row"),
                "assignedManagerId" to "m-row", "assignedOperativeIds" to listOf("gone-row", "op-row"), "assignedOperativeId" to "op-row"),
        ))
        val hub = tasks(world("admin-uid", "admin", docs)).hub(flowOf(null)).first { it !is TaskHubState.Loading } as TaskHubState.Ready
        val people = hub.board.people.getValue("t-people")
        assertEquals(listOf("Mo Manager" to false, "Removed user" to true, "Al Op" to false), people.assignees)
        assertTrue(people.anyRemoved)
        // What the circles draw: "?" for the one removed, asked for with no name.
        assertEquals(mapOf("Mo Manager" to "MM", "" to "?", "Al Op" to "AO"), engine.nameInitials(people.assignees.map { (name, removed) -> if (removed) "" else name }))
    }

    @Test fun anOperativeSeesOnlyTheirOwnTasks() = runTest(timeout = 120.seconds) {
        val hub = tasks(world("op-uid", "operative")).hub(flowOf("everyone")).first { it !is TaskHubState.Loading }
        hub as TaskHubState.Ready
        // taskScopeFor: an operative never gets Everyone.
        assertEquals("mine", hub.scope)
        assertEquals(setOf("t-late", "t-elsewhere"), hub.board.visible.map { it.text("id") }.toSet())
    }

    /** RULEBOOK 1.179.0 §34 (P791): every `operatives` row of their account, one under a former id too, and nobody else's. */
    @Test fun anOperativesOwnQualificationsAreAboveTheirTasks() = runTest(timeout = 120.seconds) {
        fun held(id: String, email: String, name: String, expires: String) = doc(id, "firstName" to "Al", "lastName" to "Op", "email" to email, "isActive" to true,
            "qualifications" to listOf(mapOf("id" to "q-$id", "name" to name)), "qualificationExpiryDates" to mapOf("q-$id" to day(expires)))
        val docs = stored + ("operatives" to listOf(
            held("op-row", "op@example.test", "IPAF", "2026-12-20T12:00:00Z"),
            held("invite-op", "old@example.test", "CSCS card", "2026-12-05T12:00:00Z"),
            held("pat-row", "pat@example.test", "First aid", "2026-12-09T12:00:00Z"),
        ))
        suspend fun shown(uid: String, level: String) = world(uid, level, docs).let { w ->
            OwnQualificationRemindersData.build(engine, zone, w.org.viewer.first { it is ViewerState.Ready }, w.org.operatives.first(), nowMs)
        }
        val own = shown("op-uid", "operative")
        assertTrue("got $own", own is OwnQualificationReminders.Shown)
        own as OwnQualificationReminders.Shown
        assertEquals("Qualification reminders", own.heading)
        assertEquals(listOf(
            "Qualification expired: CSCS card" to "Expired 3 days ago. Tell your manager when you have renewed it.",
            "Qualification expiry: IPAF" to "12 days remaining. Tell your manager when you have renewed it.",
        ), own.rows.map { it.title to it.text })
        assertEquals("an admin has none here", OwnQualificationReminders.None, shown("admin-uid", "admin"))
    }

    /** P154: a remembered filter may only be dropped once the server has answered for every list, the jobs a deadline names too. */
    @Test fun theListsHaveLoadedOnceTheServerAnsweredForAll() = runTest(timeout = 120.seconds) {
        val loaded = tasks(world("op-uid", "operative")).board.first { it is TaskBoardState.Ready && it.listsLoaded } as TaskBoardState.Ready
        assertTrue(!loaded.moreJobsToCome)
        val waiting = tasks(world("op-uid", "operative", deadlinesSilent = true)).board
            .first { it is TaskBoardState.Ready && it.moreJobsToCome } as TaskBoardState.Ready
        assertTrue("a job may still come", !waiting.listsLoaded)
    }

    /**
     * Nor while somebody of this company whose own users document names another one is still to be read: their name and key come
     * with it, and an "Assigned by" remembered for them would be lost for good.
     */
    @Test fun theListsHaveNotLoadedWhileSomebodyVisitingIsStillToBeRead() = runTest(timeout = 120.seconds) {
        val docs = stored + ("organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB",
            "members" to mapOf("admin-uid" to "admin", "op-uid" to "operative", "visitor-uid" to "operative"))))
        val visitor = MutableStateFlow<PlannedRows?>(null)
        val board = tasks(world("admin-uid", "admin", docs, arriving = mapOf("users/visitor-uid" to visitor.filterNotNull()))).board
        // On the real clock, as the lists are: everything else has long answered.
        val early = withContext(Dispatchers.Default) {
            board.first { it is TaskBoardState.Ready }
            withTimeoutOrNull(5.seconds) { board.first { it is TaskBoardState.Ready && it.listsLoaded } }
        }
        assertNull("the visitor's document has said nothing", early)

        visitor.value = PlannedRows(
            listOf(doc("visitor-uid", "organizationId" to "orgB", "email" to "vi@example.test", "role" to "admin", "firstName" to "Vi", "surname" to "Sitor")), false, 0,
        )
        val loaded = board.first { it is TaskBoardState.Ready && it.listsLoaded } as TaskBoardState.Ready
        assertEquals(listOf("admin-uid", "op-uid", "visitor-uid"), ids(loaded.roster))
    }

    @Test fun aJobsTasksAreItsOwn() = runTest(timeout = 120.seconds) {
        val job = tasks(world("admin-uid", "admin")).job("p-booked").first { it !is JobTasksState.Loading }
        job as JobTasksState.Ready
        assertEquals(mapOf("active" to 2, "overdue" to 1, "completed" to 1), job.slice.counts)
        assertEquals(emptyList<String>(), ids(job.mine))
    }

    /** A small work whose id a project has too, written alike or in other capitals: its Tasks page has the job's tasks, as the project's. */
    @Test fun aSmallWorkStoredAsAProjectTooHasItsTasks() = runTest(timeout = 120.seconds) {
        for (id in listOf("p-booked", "P-BOOKED")) {
            val docs = stored + ("smallWorks" to listOf(doc(id, "jobNumber" to "S1", "siteName" to "Booked, small")))
            val job = tasks(world("admin-uid", "admin", docs)).job(id, "smallWorks").first { it !is JobTasksState.Loading }
            assertTrue("$id: got $job", job is JobTasksState.Ready)
            job as JobTasksState.Ready
            assertEquals(id, mapOf("active" to 2, "overdue" to 1, "completed" to 1), job.slice.counts)
            assertEquals("S1", job.board.job(id, "smallWorks")?.text("jobNumber"))
            assertEquals("P1", job.board.job("p-booked", "projects")?.text("jobNumber"))
        }
    }

    @Test fun aTaskPage() = runTest(timeout = 120.seconds) {
        val task = tasks(world("admin-uid", "admin")).task("t-late").first { it !is TaskDetailState.Loading }
        task as TaskDetailState.Ready
        assertEquals("20 Nov", task.createdDay)
        assertEquals("20 Nov 2026, 10:00", task.createdAt)
        assertEquals("not completed", null, task.completedAt)
        val done = tasks(world("admin-uid", "admin")).task("t-done").first { it !is TaskDetailState.Loading } as TaskDetailState.Ready
        assertEquals("on the organisation's clock", "5 Dec 2026, 10:00", done.completedAt)
        assertEquals("no date stored", null, done.createdAt)
        assertEquals(listOf(true, false), task.ticked)
        assertEquals(TaskDetailState.NotFound, tasks(world("op-uid", "operative")).task("t-soon").first { it !is TaskDetailState.Loading })
    }

    @Test fun anAdminsJobPage() = runTest(timeout = 120.seconds) {
        val w = world("admin-uid", "admin")
        val state = JobDetailData(engine, w.org, tasks(w), w.session, "p-booked", "projects", w.scope, nowMs = now).state.first { it !is JobDetailState.Loading }
        assertTrue("got $state", state is JobDetailState.Ready)
        state as JobDetailState.Ready
        assertEquals("active", state.status)
        assertEquals(
            listOf(JobTile.Scheduling, JobTile.Visibility, JobTile.Tasks, JobTile.Materials, JobTile.HealthSafety, JobTile.Deadlines, JobTile.SiteAudit, JobTile.Variations, JobTile.ActiveUsers),
            state.tiles,
        )
        assertEquals(1, state.badges["tentativeBookings"])
        assertEquals(1, state.badges["activeUsers"])
        assertEquals(2, state.badges["openTasks"])
        // `jobManagerDisplayNames` over the managers catalogue and the users (the job cards' roster).
        assertEquals(listOf("Mo Manager"), state.managerNames)
        // P19: 1–20 Dec, today 8 Dec in London → 7 of 19 days, and 12 days left.
        assertEquals(37, state.progress)
        assertEquals("remaining", state.deadline.text("kind"))
        assertEquals("12 days left", state.deadline.text("label"))
        // P49 `openMapsForProject`: no pin used, so the stored address searched on Google Maps.
        assertEquals("https://www.google.com/maps/search/?api=1&query=1%20High%20Street", state.mapsUrl)
    }

    /** The two pages of a job stored in both collections: each its own document, one set of tasks (web, iOS `ProjectDetailView`). */
    @Test fun aSmallWorkWhoseIdAProjectHasOpensItsOwnPage() = runTest(timeout = 120.seconds) {
        val w = world("admin-uid", "admin", stored + ("smallWorks" to listOf(
            doc("p-booked", "jobNumber" to "S9", "siteName" to "Booked, small", "startDate" to day("2026-12-01T09:00:00Z"), "endDate" to day("2026-12-20T09:00:00Z")),
        )))
        suspend fun page(kind: String) =
            JobDetailData(engine, w.org, tasks(w), w.session, "p-booked", kind, w.scope, nowMs = now).state.first { it !is JobDetailState.Loading } as JobDetailState.Ready
        assertEquals("S9", page("smallWorks").job.text("jobNumber"))
        val project = page("projects")
        assertEquals("projects", project.job.text("collection"))
        assertEquals(2, project.badges["openTasks"])
        val job = tasks(w).job("p-booked").first { it !is JobTasksState.Loading } as JobTasksState.Ready
        assertEquals("the job's Tasks list is not emptied by the second document", mapOf("active" to 2, "overdue" to 1, "completed" to 1), job.slice.counts)
        val deadlines = DeadlinesData(engine, w.org, w.listener, w.session, "p-booked", "smallWorks", w.scope, nowMs = now).state.first { it !is DeadlinesState.Loading }
        assertEquals("S9", (deadlines as DeadlinesState.Ready).job.text("jobNumber"))
        assertTrue("the project's deadlines are not the small work's", deadlines.rows.isEmpty())
    }

    /** A job an operative's deadlines may still name is loading, not "unavailable"; one that nothing names is not theirs. */
    @Test fun anOperativesJobTasksPageWaitsWhileTheJobMayStillCome() = runTest(timeout = 120.seconds) {
        suspend fun page(deadlinesSilent: Boolean): JobTasksState {
            val data = tasks(world("op-uid", "operative", deadlinesSilent = deadlinesSilent))
            data.board.first { it is TaskBoardState.Ready && it.moreJobsToCome == deadlinesSilent }
            return data.job("p-gone").first()
        }
        assertEquals(JobTasksState.Loading, page(deadlinesSilent = true))
        assertEquals(JobTasksState.NotFound, page(deadlinesSilent = false))
    }

    /** Up next needs the jobs of the bookings only: it never waits for the tasks or the deadlines (known issue #11). */
    @Test fun anOperativesUpNextShowsWhileTheirTasksAreSilent() = runTest(timeout = 120.seconds) {
        val booked = doc("b1", "operativeId" to "op-row", "projectId" to "p-booked", "date" to day("2026-12-09T09:00:00Z"), "status" to "Confirmed", "timeSlot" to "FULL DAY")
        val w = world("op-uid", "operative", stored + ("bookings" to listOf(booked)), tasksSilent = true)
        val home = HomeOverviewData(
            engine, w.org, w.listener, w.session, w.scope, nowMs = now, watchHolidays = { _, _ -> flowOf(BankHolidayYears()) }, online = flowOf(true),
        )
        val state = home.state.first { it !is HomeOverviewState.Loading }
        assertTrue("got $state", state is HomeOverviewState.Ready)
        state as HomeOverviewState.Ready
        assertEquals(listOf("b1" to "Booked"), state.upNext.flatMap { it.rows }.map { it.id to it.title })
        assertNull("the count waits for the tasks", state.activeProjects)
    }

    @Test fun anOperativesJobPageHasTheirTiles() = runTest(timeout = 120.seconds) {
        suspend fun page(w: World) =
            JobDetailData(engine, w.org, tasks(w), w.session, "p-booked", "projects", w.scope, nowMs = now).state.first { it !is JobDetailState.Loading } as JobDetailState.Ready
        val state = page(world("op-uid", "operative"))
        assertEquals(JobTile.Tasks, state.tiles.first())
        assertTrue(JobTile.Scheduling !in state.tiles)
        assertTrue(JobTile.ActiveUsers !in state.tiles)
        assertTrue(JobTile.Deadlines in state.tiles)
        // `canOpenSiteAudit` (iOS `canViewSiteAudit()`): the Site audit toggle, on until it is stored off.
        assertTrue(JobTile.SiteAudit in state.tiles)
        val off = stored.getValue("users").map { if (it.id == "op-uid") StoredDocument(it.id, JsonObject(it.data + ("siteAudit" to JsonPrimitive(false)))) else it }
        val without = page(world("op-uid", "operative", stored + ("users" to off)))
        assertEquals(state.tiles - JobTile.SiteAudit, without.tiles)
    }

    /** P32: the tile's page from the stored documents, over the whole booking history (`bookingLoadStart` with `fullHistory`). */
    @Test fun aJobsActiveUsers() = runTest(timeout = 120.seconds) {
        val w = world("admin-uid", "admin")
        val sources = ScheduleSources(engine, w.org, w.listener, w.session, w.scope, now)
        val page = JobActiveUsersData(engine, sources, "p-booked", "projects").page.first { it !is SiteState.Loading }
        assertTrue("got $page", page is SiteState.Ready)
        val users = (page as SiteState.Ready).value.users!!
        val al = users.people.single()
        // 1.160.0: the row is named after their account (`personId`), not the Operatives row their booking is stored under.
        assertEquals(listOf("op-op-uid", "operative", "Al Op", "Operative", "AO"), listOf(al.id, al.kind, al.name, al.subtitle, al.initials))
        assertEquals(1, al.days)
        assertEquals("2026-12-08", al.firstDayKey)
        assertEquals(listOf("b1" to "2026-12-08"), al.dayRows.map { it.bookingId to it.dayKey })

        val o = world("op-uid", "operative")
        val refused = JobActiveUsersData(engine, ScheduleSources(engine, o.org, o.listener, o.session, o.scope, now), "p-booked", "projects")
            .page.first { it !is SiteState.Loading }
        assertEquals(false, (refused as SiteState.Ready).value.allowed)
        assertEquals(null, refused.value.users)
    }

    private fun deadlines(w: World, jobId: String) = DeadlinesData(engine, w.org, w.listener, w.session, jobId, "projects", w.scope, nowMs = now)
    private suspend fun DeadlinesData.ready() = state.first { it !is DeadlinesState.Loading }.also { assertTrue("got $it", it is DeadlinesState.Ready) } as DeadlinesState.Ready
    private fun JsonObject.rows(name: String) = (getValue(name) as JsonArray).map { it as JsonObject }
    private fun JsonObject.counts() = rows("tabs").associate { it.text("key") to it.getValue("count").toString().toDouble().toInt() }
    private fun JsonObject.listed() = rows("groups").flatMap { it.rows("rows") }.map { it.text("id") }

    /** The rows are held in stored order; `deadlineList` puts them in theirs. */
    @Test fun aJobsDeadlines() = runTest(timeout = 120.seconds) {
        val data = deadlines(world("admin-uid", "admin"), "p-booked")
        val state = data.ready()
        assertEquals(listOf("d1", "d2"), state.rows.map { it.item.text("id") })
        assertEquals("Behind pace", state.rows[0].display.text("statusLabel"))
        assertEquals("Thu 10 Dec 2026", state.rows[0].dueDay)
        val list = data.list(state, state.words.noFilters)!!
        assertEquals(mapOf("all" to 2, "overdue" to 0, "thisWeek" to 1, "behindPace" to 1, "completed" to 1), list.counts())
        assertEquals("1 of 2 complete · 1 on time · Next: 1st fix, Thu 10 Dec", list.text("summary"))
        assertEquals(setOf("d1", "d2"), list.listed().toSet())
        assertEquals(listOf("d1"), data.list(state, state.words.noFilters.copy(tab = "thisWeek"))!!.listed())
    }

    /** What the New deadline form offers: the people, those on the job first (1.181.0, P631, P632). */
    @Test fun theDeadlineFormsChoices() = runTest(timeout = 120.seconds) {
        // On the clock: the form waits so long for its lists, and a test's own time would run out before the rules answer.
        suspend fun DeadlinesData.choices(state: DeadlinesState.Ready) = withContext(Dispatchers.Default) { formChoices(state) }
        val data = deadlines(world("admin-uid", "admin"), "p-booked")
        val state = data.ready()
        val choices = data.choices(state)!!
        // Al has a booking and a task here under his Operatives row.
        assertEquals(listOf(DeadlinePerson("op-uid", "Al Op", "On this job", isLive = true), DeadlinePerson("admin-uid", "Bo Boss", "Staff")), choices.people)
        // Their trade when they have one.
        val trained = state.copy(roster = state.roster.map { if (it.text("id") == "op-uid") JsonObject(it + ("tradeTypeCustom" to JsonPrimitive("Asbestos survey"))) else it })
        assertEquals(listOf("On this job · Asbestos survey", "Staff"), data.choices(trained)!!.people.map { it.line })
        // Nobody is on a job nobody is booked or tasked on: everybody by name.
        val empty = deadlines(world("admin-uid", "admin"), "p-other")
        assertEquals(listOf("op-uid" to false, "admin-uid" to false), empty.choices(empty.ready())!!.people.map { it.id to it.isLive })
    }

    /** The company's tasks have not come: that is no answer, never "nobody on this job". */
    @Test fun aListThatHasNotComeIsNoAnswer() = runTest(timeout = 120.seconds) {
        val w = world("admin-uid", "admin", tasksSilent = true)
        val data = DeadlinesData(engine, w.org, w.listener, w.session, "p-booked", "projects", w.scope, nowMs = now, listsWaitMs = 500)
        val state = data.ready()
        assertNull(withContext(Dispatchers.Default) { data.formChoices(state) })
    }

    /**
     * A completed task's proof (`parseTaskDocument` `completionImages`, `completionFiles`) with `safeExternalUrl`'s answer
     * for each: an https link opens, a plain http link is refused (no link), in the reader's order (known issue #64 (7)).
     */
    @Test fun aCompletedTasksProofLinks() = runTest(timeout = 120.seconds) {
        val task = tasks(world("admin-uid", "admin")).task("t-done").first { it !is TaskDetailState.Loading }
        task as TaskDetailState.Ready
        assertEquals(
            listOf(
                StoredLink("https://files.example.test/proof.jpg", "https://files.example.test/proof.jpg"),
                StoredLink("http://files.example.test/plain.jpg", null),
            ),
            task.completionImages,
        )
        assertEquals(listOf(StoredLink("https://files.example.test/cert.pdf", "https://files.example.test/cert.pdf")), task.completionFiles)
        // A task with no proof has none.
        val late = tasks(world("admin-uid", "admin")).task("t-late").first { it !is TaskDetailState.Loading } as TaskDetailState.Ready
        assertTrue(late.completionImages.isEmpty() && late.completionFiles.isEmpty())
    }

    /**
     * A deadline's attachment as `parseDeadlineItem` reads it (`fileURL`, `fileName`, `siteAuditId`, `siteAuditTitle`)
     * and the link the viewer may open (`openableStoredFileRefs`: `storedFileTarget`): an https link
     * opens; a plain http link is refused; no file gives no link.
     */
    @Test fun aDeadlinesAttachment() = runTest(timeout = 120.seconds) {
        val w = world("admin-uid", "admin")
        val state = DeadlinesData(engine, w.org, w.listener, w.session, "p-booked", "projects", w.scope, nowMs = now).state.first { it !is DeadlinesState.Loading }
        state as DeadlinesState.Ready
        val byId = state.rows.associateBy { it.item.text("id") }
        val d1 = byId.getValue("d1")
        assertEquals("https://files.example.test/drawings.pdf", d1.fileLink)
        assertEquals("drawings.pdf", d1.item.text("fileName"))
        assertEquals("a1", d1.item.text("siteAuditId"))
        assertEquals("Pre-start walk", d1.item.text("siteAuditTitle"))
        val d2 = byId.getValue("d2")
        assertEquals("http://files.example.test/handover.pdf", d2.item.text("fileURL"))
        assertEquals(null, d2.fileLink)
    }

    /**
     * Known issue #17 (P21, 1.148.0 `scopedDeadlines`): an operative sees only the deadlines assigned to them, under any id
     * they go by (here their former invite id, stored in another case), and the counts and summary are of those. Before,
     * Android showed operatives no list ("Your deadlines aren't on Android yet").
     */
    @Test fun anOperativeSeesTheDeadlinesAssignedToThem() = runTest(timeout = 120.seconds) {
        val data = deadlines(world("op-uid", "operative"), "p-task")
        val state = data.ready()
        val list = data.list(state, state.words.noFilters)!!
        assertEquals(listOf("d4", "d3"), list.listed())
        assertEquals("the reminder lines are everybody's", listOf("d3", "d4", "d5"), state.everyItem.map { it.text("id") })
        assertEquals(mapOf("all" to 2, "overdue" to 0, "thisWeek" to 0, "behindPace" to 2, "completed" to 0), list.counts())
        assertEquals("0 of 2 complete · 0 on time · Next: Test circuits, Wed 16 Dec", list.text("summary"))
    }

    /** Staff see every deadline of the job, whoever it is assigned to (`scopedDeadlines`). */
    @Test fun anAdminSeesEveryDeadlineOfTheJob() = runTest(timeout = 120.seconds) {
        val data = deadlines(world("admin-uid", "admin"), "p-task")
        val state = data.ready()
        assertEquals(listOf("d3", "d4", "d5"), state.rows.map { it.item.text("id") })
        assertEquals(listOf("d4", "d3", "d5"), data.list(state, state.words.noFilters)!!.listed())
    }

    /**
     * Known issue #17 (P26, 1.148.0 `deadlineCreatedAt`): a deadline with no start date paces from its "created" history
     * entry, so at 10% with two thirds of the time gone it is "Behind pace". Without `createdAt` it read "On track".
     */
    @Test fun aDeadlineWithNoStartPacesFromWhenItWasAdded() = runTest(timeout = 120.seconds) {
        val data = deadlines(world("admin-uid", "admin"), "p-task")
        val state = data.ready()
        val d3 = state.rows.single { it.item.text("id") == "d3" }
        assertEquals("Behind pace", d3.display.text("statusLabel"))
        assertEquals("On track", state.rows.single { it.item.text("id") == "d5" }.display.text("statusLabel"))
        assertEquals(2, data.list(state, state.words.noFilters)!!.counts()["behindPace"])
    }

    /** Known issue #11: an operative's list holds the jobs of their bookings, tasks and deadlines (`visibleJobs`). */
    @Test fun anOperativesListHoldsTheirTaskAndDeadlineJobs() = runTest(timeout = 120.seconds) {
        val w = world("op-uid", "operative")
        val state = WorksListData(engine, w.org, w.listener, w.session, "projects", w.scope, nowMs = now).list.first { it !is WorksListState.Loading }
        assertTrue("got $state", state is WorksListState.Ready)
        state as WorksListState.Ready
        assertEquals(setOf("p-booked", "p-task", "p-deadline"), ids(state.visible)?.toSet())
    }
}
