package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.SandboxRulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.bookingLoadStart
import us.projectplanner.android.rulebook.normalizeEmploymentType
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Which reads the organisation's data runs, and how each document is read, with the real packed rulebook and made-up
 * documents (no Firebase). Every plan and every reader under test is the rulebook's; the fake only answers queries.
 */
@RunWith(AndroidJUnit4::class)
class OrganizationDataTest {
    private val zone = "Pacific/Auckland"

    /** Answers each planned query from [stored] by collection, and records what was asked. */
    private class FakeListener(private val stored: Map<String, List<StoredDocument>>) : PlannedListener {
        val asked = mutableListOf<Pair<List<PlannedQuery>, Long?>>()

        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            synchronized(asked) { asked += queries to dateFromMs }
            val docs = queries.flatMap { q ->
                val all = stored[q.collection].orEmpty()
                when (q) {
                    is PlannedQuery.All -> all
                    is PlannedQuery.Documents -> all.filter { it.id in q.ids }
                    is PlannedQuery.Where -> all.filter { it.data.text(q.field) in q.values }
                    is PlannedQuery.AnyOf -> all.filter { d -> q.parts.any { (f, v) -> d.data.text(f) in v } }
                }
            }.distinctBy { it.id }
            return flowOf(PlannedRows(docs, fromCache = false, failedSources = 0))
        }

        override fun listenUsers(organizationId: String): Flow<PlannedRows> =
            flowOf(PlannedRows(stored["users"].orEmpty(), fromCache = false, failedSources = 0))

        override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
            flowOf(PlannedRows(stored["organization"].orEmpty(), fromCache = false, failedSources = 0))

        override fun listenDocument(path: String): Flow<PlannedRows> =
            flowOf(PlannedRows(stored[path].orEmpty(), fromCache = false, failedSources = 0))

        fun askedFor(collection: String) = synchronized(asked) { asked.filter { (q, _) -> q.any { it.collection == collection } } }
    }

    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    private val day = Timestamp(Instant.parse("2026-12-07T19:00:00Z").epochSecond, 0) // Tue 8 Dec in Auckland
    private val stored = mapOf(
        "users" to listOf(
            doc("admin-uid", "organizationId" to "orgA", "email" to "boss@example.test", "role" to "admin", "displayName" to "Boss"),
            doc("op-uid", "organizationId" to "orgA", "email" to "op@example.test", "role" to "operative", "displayName" to "Op"),
        ),
        "operatives" to listOf(doc("row-1", "name" to "Op", "email" to "op@example.test")),
        "managers" to emptyList(),
        "subcontractors" to emptyList(),
        "bookings" to listOf(
            doc("b1", "operativeId" to "op-uid", "projectId" to "job-1", "date" to day, "status" to "Confirmed", "timeSlot" to "FULL DAY"),
            doc("b2", "operativeId" to "someone-else", "projectId" to "job-2", "date" to day, "status" to "Confirmed", "timeSlot" to "FULL DAY"),
            doc("bad", "operativeId" to "op-uid", "date" to day, "status" to "Confirmed"),
        ),
        "managerSiteBookings" to emptyList(),
        "subcontractorBookings" to emptyList(),
        "projects" to listOf(doc("job-1", "jobNumber" to "C1", "siteName" to "One"), doc("job-2", "jobNumber" to "C2", "siteName" to "Two")),
        "smallWorks" to emptyList(),
        "holidayBookings" to emptyList(),
    )

    private suspend fun sessionFor(uid: String, raw: JsonObject): Session {
        val person = requireNotNull(engine.call("parseUserDocument", kotlinx.serialization.json.JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))).let { (it as us.projectplanner.android.rulebook.RuleAnswer.Value).json as JsonObject })
        return Session(uid, raw.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "", person, raw)
    }

    private fun data(session: Session, listener: FakeListener, config: JsonObject? = null) = OrganizationData(
        engine = engine,
        listener = listener,
        session = session,
        platformConfig = MutableStateFlow(config),
        neededDayKeys = flowOf(listOf("2026-12-07")),
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default),
    )

    private fun raw(id: String) = stored.getValue("users").single { it.id == id }.data

    /** Known issue #594: a member whose users document names another company is on the roster, at their level here. */
    @Test fun somebodyWhoOpenedTheirOtherCompanyLastIsOnTheRoster() = runTest(timeout = 120.seconds) {
        val visitor = doc("visitor-uid", "organizationId" to "orgB", "email" to "vi@example.test", "role" to "admin", "firstName" to "Vi", "assignedManagerUserIds" to listOf("boss-b"),
            "payBasis" to "day", "dayRate" to 999, "employmentType" to "paye")
        val listener = FakeListener(stored + mapOf(
            "organization" to listOf(doc("orgA", "creatorUserId" to "admin-uid", "members" to mapOf("admin-uid" to "admin", "op-uid" to "operative", "visitor-uid" to "operative", "gone-uid" to "manager"))),
            "users/visitor-uid" to listOf(visitor),
            "memberLineManagers" to listOf(doc("visitor-uid", "assignedManagerUserIds" to listOf("admin-uid"))),
        ))
        val org = data(sessionFor("admin-uid", raw("admin-uid")), listener)
        val roster = org.users.first { live -> (live as? Live.Rows)?.items?.any { it.text("id") == "visitor-uid" && "admin-uid" in it["assignedManagerUserIds"].toString() } == true } as Live.Rows
        assertEquals(listOf("admin-uid", "op-uid", "visitor-uid"), roster.items.map { it.text("id") })
        val row = roster.items.last()
        assertEquals("Vi", row.text("firstName"))
        // Owner, 26 Dec 2026: what the other company pays them, and how, is never used here (`organizationPayPerson`).
        assertTrue(row["dayRate"].toString(), (row["dayRate"] ?: JsonNull) == JsonNull)
        assertEquals("self_employed", engine.normalizeEmploymentType(row.text("employmentType")))
        // An admin of their own company, an operative in this one.
        val role = engine.taskViewerRole(row)!!
        assertEquals(listOf(true, false, false), listOf("isOperativeMode", "isManager", "isAdmin").map { role[it].toString() == "true" })
    }

    /** RULEBOOK §11 "Names per organisation": the roster shows this company's own name, else the users document's. */
    @Test fun theRosterShowsThisCompanysOwnNames() = runTest(timeout = 120.seconds) {
        val listener = FakeListener(stored + ("memberNames" to listOf(doc("OP-UID", "firstName" to "Oliver", "surname" to "Oakes"), doc("admin-uid", "firstName" to " "))))
        val org = data(sessionFor("admin-uid", raw("admin-uid")), listener)
        val named = org.users.first { live -> (live as? Live.Rows)?.items?.any { it.text("firstName") == "Oliver" } == true } as Live.Rows
        assertEquals("Oakes", named.items.single { it.text("id") == "op-uid" }.text("surname"))
        assertEquals("a blank entry names nobody", "Boss", named.items.single { it.text("id") == "admin-uid" }.text("firstName"))
    }

    @Test fun anAdminReadsEveryCollectionWholeFromTheOrganisationsMonday() = runTest(timeout = 120.seconds) {
        val listener = FakeListener(stored)
        val org = data(sessionFor("admin-uid", raw("admin-uid")), listener)

        val bookings = org.bookings.filterNotNull().first() as Live.Rows
        assertEquals("the unreadable booking is left out", listOf("b1", "b2"), bookings.items.map { it.text("id") })

        val (queries, fromMs) = listener.askedFor("bookings").single()
        assertEquals(listOf(PlannedQuery.All("bookings")), queries)
        // bookingLoadStart from the needed day, as the organisation's midnight (Auckland is UTC+13 in December).
        assertEquals(Instant.parse("2026-12-06T11:00:00Z").toEpochMilli(), fromMs)

        val jobs = org.jobs.filterNotNull().first() as Live.Rows
        assertEquals(setOf("job-1", "job-2"), jobs.items.map { it.text("id") }.toSet())
        assertTrue(listener.askedFor("projects").single().first.single() is PlannedQuery.All)

        org.managerBookings.filterNotNull().first()
        assertEquals(listOf(PlannedQuery.All("managerSiteBookings")), listener.askedFor("managerSiteBookings").single().first)

        val leave = org.leave.filterNotNull().first()
        assertTrue(leave is Live.Rows)
        assertEquals(listOf(PlannedQuery.All("holidayBookings")), listener.askedFor("holidayBookings").single().first)
    }

    /**
     * Older builds stored a small works job in `projects` too, under the same id: the project stands for the job (iOS
     * `ProjectWorksMerge.uniqueWorks`), and Small works still has its document (`smallWorksList`).
     */
    @Test fun aJobStoredInBothCollectionsIsTheProjectAndStaysOnSmallWorks() = runTest(timeout = 120.seconds) {
        val both = stored + ("smallWorks" to listOf(doc("job-1", "jobNumber" to "S1", "siteName" to "One, small"), doc("initial-placeholder"), doc("small-2", "jobNumber" to "S2", "siteName" to "Two, small")))
        val jobs = data(sessionFor("admin-uid", raw("admin-uid")), FakeListener(both)).jobs.filterNotNull().first() as Live.Rows
        fun told(rows: List<JsonObject>) = rows.map { listOf(it.text("id"), it.text("collection"), it.text("siteName")) }
        val project = listOf("job-1", "projects", "One")
        val twin = listOf("job-1", "smallWorks", "One, small")
        assertEquals(listOf(project, listOf("job-2", "projects", "Two"), listOf("small-2", "smallWorks", "Two, small")), told(jobs.items))
        assertEquals(listOf(twin), told(jobs.twinSmallWorks))
        assertEquals(listOf(project, listOf("job-2", "projects", "Two")), told(jobs.jobsOfKind("projects")))
        assertEquals(setOf(twin, listOf("small-2", "smallWorks", "Two, small")), told(jobs.jobsOfKind("smallWorks")).toSet())
        assertEquals("the job types still named on either copy", 5, jobs.stored.size)
    }

    @Test fun anOperativeReadsOnlyTheirOwnBookingsAndThoseJobs() = runTest(timeout = 120.seconds) {
        val listener = FakeListener(stored)
        val org = data(sessionFor("op-uid", raw("op-uid")), listener)

        val bookings = org.bookings.filterNotNull().first() as Live.Rows
        assertEquals(listOf("b1"), bookings.items.map { it.text("id") })
        val query = listener.askedFor("bookings").single().first.single() as PlannedQuery.Where
        assertEquals("operativeId", query.field)
        assertTrue("their own uid", "op-uid" in query.values)
        assertTrue("their operatives row on the same email (bookingIdsForAccount)", "row-1" in query.values)

        // Rulebook 1.183.0: only their own days from when they were a manager, and a refusal is none.
        val managerBookings = org.managerBookings.filterNotNull().first() as Live.Rows
        assertTrue("they have none", managerBookings.items.isEmpty())
        val managerQuery = listener.askedFor("managerSiteBookings").single().first.single() as PlannedQuery.Where
        assertEquals("userId", managerQuery.field)
        assertTrue("their own uid", "op-uid" in managerQuery.values)
        assertFalse("never their operatives row", "row-1" in managerQuery.values)
        assertTrue(managerQuery.skipRefused)

        // The first answer is already right: jobs wait for the bookings, so there is no false "no jobs" first. (Their tasks
        // and deadlines, which name none here, may still be to come.)
        val jobs = org.jobs.filterNotNull().first() as Live.Rows
        assertEquals(listOf("job-1"), jobs.items.map { it.text("id") })
        val jobQuery = listener.askedFor("projects").last().first.single() as PlannedQuery.Documents
        assertTrue("job-1" in jobQuery.ids)
    }

    /** Known issue #11: a job only a task names, and one only a deadline names (its key is the job's id in capitals). */
    @Test fun anOperativeAlsoReadsTheJobsOfTheirTasksAndDeadlines() = runTest(timeout = 120.seconds) {
        val listener = FakeListener(stored + mapOf(
            "bookings" to emptyList(),
            "projects" to listOf("job-1", "job-2", "job-3").map { doc(it, "jobNumber" to it, "siteName" to it) },
            "smallWorks" to listOf(doc("sw-1", "jobNumber" to "S1", "siteName" to "Small")),
            "tasks" to listOf(
                doc("t1", "title" to "Paint", "projectId" to "job-2", "status" to "To Do", "assignedOperativeIds" to listOf("row-1")),
                doc("t2", "title" to "Not theirs", "projectId" to "job-3", "status" to "To Do", "assignedOperativeIds" to listOf("row-9")),
            ),
            "organizations/orgA/settings/deadlineAssignments" to listOf(
                doc("deadlineAssignments", "projects" to mapOf("SW-1" to listOf("op-uid"), "JOB-3" to listOf("someone-else"))),
            ),
        ))
        val org = data(sessionFor("op-uid", raw("op-uid")), listener)
        // The jobs named so far come first and say so; the first list called whole has the tasks' and the deadlines' too.
        val jobs = org.jobs.first { it is Live.Rows && !it.fromCache && it.failedSources == 0 } as Live.Rows
        assertEquals(listOf("job-2", "sw-1"), jobs.items.map { it.text("id") })
        assertFalse("nothing more to come", jobs.moreToCome)
        assertTrue("never the whole collection", listener.askedFor("projects").all { (queries, _) -> queries.all { it is PlannedQuery.Documents } })
    }

    @Test fun anOperativeReadsOnlyTheirOwnLeaveOnceTheSwitchIsOn() = runTest(timeout = 120.seconds) {
        val off = FakeListener(stored)
        data(sessionFor("op-uid", raw("op-uid")), off).leave.filterNotNull().first()
        assertEquals("switch unread: whole collection", listOf(PlannedQuery.All("holidayBookings")), off.askedFor("holidayBookings").single().first)

        val on = FakeListener(stored)
        // Switched on for this organisation only (`operativeOwnLeaveOrganizationIds`).
        val config = FirestoreJson.document(mapOf("operativeOwnLeaveOrganizationIds" to listOf("orgA")))
        data(sessionFor("op-uid", raw("op-uid")), on, config).leave.filterNotNull().first()
        val own = on.askedFor("holidayBookings").single().first.single() as PlannedQuery.AnyOf
        val userIds = own.parts.single { it.first == "userId" }.second
        val operativeIds = own.parts.single { it.first == "operativeId" }.second
        assertTrue("their uid", "op-uid" in userIds && "op-uid" in operativeIds)
        assertTrue("older iOS stored the email as userId", "op@example.test" in userIds)
        assertTrue("an email is never an operativeId", operativeIds.none { "@" in it })
    }

    @Test fun nothingIsPlannedBeforeThePeopleListsLoad() = runBlocking {
        val never = object : PlannedListener {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?) = kotlinx.coroutines.flow.emptyFlow<PlannedRows>()
            override fun listenUsers(organizationId: String) = kotlinx.coroutines.flow.emptyFlow<PlannedRows>()
            override fun listenOrganization(organizationId: String) = kotlinx.coroutines.flow.emptyFlow<PlannedRows>()
            override fun listenDocument(path: String) = kotlinx.coroutines.flow.emptyFlow<PlannedRows>()
        }
        val org = OrganizationData(engine, never, sessionFor("admin-uid", raw("admin-uid")), flowOf(null), flowOf(listOf("2026-12-07")),
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default))
        assertEquals(ViewerState.Loading, org.viewer.first())
        // Real time (runBlocking, not runTest): two seconds pass with the viewer still loading and no booking read.
        assertNull(kotlinx.coroutines.withTimeoutOrNull(2_000) { org.viewer.first { it !is ViewerState.Loading } })
        assertNull(kotlinx.coroutines.withTimeoutOrNull(500) { org.bookings.filterNotNull().first() })
    }

    /**
     * With no screen asking for a day (Projects opened first, or an operative with no Daily Overview), the bookings
     * still load, from today's `bookingLoadStart`: never unbounded, never waiting forever.
     */
    @Test fun withNoScreenDaysTheBookingsLoadFromToday() = runBlocking {
        val listener = FakeListener(stored)
        val now = java.time.Instant.parse("2026-12-08T10:00:00Z").toEpochMilli()
        val org = OrganizationData(engine, listener, sessionFor("admin-uid", raw("admin-uid")), flowOf(null), flowOf(emptyList()),
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), nowMs = { now })
        org.bookings.filterNotNull().first()
        val asked = listener.askedFor("bookings")
        assertTrue("a booking query ran", asked.isNotEmpty())
        assertTrue("bounded by a start day", asked.all { it.second != null })
        val start = engine.bookingLoadStart(null, listOf("2026-12-08"))!!.startDayKey!!
        assertEquals(engine.organizationDayStartMs(start, zone), asked.first().second)
    }

    /**
     * A second users document on the same email that is not linked to theirs is one of the ids they go by, so rows filed
     * under it are matched, but it is never asked for: the security rules refuse it, and with it every id beside it.
     */
    @Test fun anUnlinkedSecondUsersDocumentIsMatchedButNeverAskedFor() = runTest(timeout = 120.seconds) {
        val twin = doc("op-old-uid", "organizationId" to "orgA", "email" to "OP@example.test", "role" to "operative")
        val (viewer, bookingIds, leaveIds) = ownReads(raw("op-uid"), twin)
        assertTrue("same email, other case: personIdSet counts it as them", "op-old-uid" in viewer.allOwnBookingIds)
        assertEquals(setOf("op-uid", "row-1"), bookingIds)
        assertEquals(setOf("op-uid", "row-1", "op@example.test"), leaveIds)
    }

    /** A login they had before and a second login linked to theirs are stored on their own document: both are asked for. */
    @Test fun aFormerLoginAndALinkedSecondLoginAreAskedFor() = runTest(timeout = 120.seconds) {
        val own = JsonObject(raw("op-uid") + FirestoreJson.document(mapOf("formerUserIds" to listOf("invite-1"), "sameEmailUserIds" to listOf("op-old-uid"))))
        val (viewer, bookingIds, leaveIds) = ownReads(own)
        val expected = setOf("op-uid", "invite-1", "op-old-uid", "row-1")
        assertEquals(expected, bookingIds)
        assertEquals(expected + "op@example.test", leaveIds)
        assertTrue("and rows filed under them are matched", viewer.allOwnBookingIds.containsAll(expected))
    }

    /** The viewer, the ids the booking query asks for and the `userId`s the leave query asks for, both switches on. */
    private suspend fun ownReads(own: JsonObject, vararg others: StoredDocument): Triple<ReadViewer, Set<String>, Set<String>> {
        val listener = FakeListener(stored + ("users" to listOf(StoredDocument("op-uid", own)) + others))
        val config = FirestoreJson.document(mapOf("enforcedReadsOrganizationIds" to listOf("orgA"), "operativeOwnLeaveOrganizationIds" to listOf("orgA")))
        val org = data(sessionFor("op-uid", own), listener, config)
        val viewer = (org.viewer.first { it !is ViewerState.Loading } as ViewerState.Ready).viewer
        org.bookings.filterNotNull().first()
        org.leave.filterNotNull().first()
        val bookings = listener.askedFor("bookings").single().first.single() as PlannedQuery.Where
        val leave = listener.askedFor("holidayBookings").single().first.single() as PlannedQuery.AnyOf
        return Triple(viewer, bookings.values.toSet(), leave.parts.single { it.first == "userId" }.second.toSet())
    }

    private val engine get() = TestEngine.engine
}
