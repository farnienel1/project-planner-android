package us.projectplanner.android.data

import com.google.firebase.Timestamp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.BookingSavePayload
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Book labour's data (slice S7) from made-up stored documents, through the readers and the rulebook as the app runs them:
 * who `dailyOverviewDay`'s "Half-day unbooked" rows offer, how each is booked, and the save plan's requests.
 *
 * Tuesday 8 December 2026 in Auckland: four people have AM annual leave and nothing booked in the afternoon —
 * - Ann, an operative with an Operatives catalogue row (same email): booked under the catalogue row;
 * - Ollie, an operative with no catalogue row: booked under the account;
 * - Mia, a manager: a manager schedule booking;
 * - Pat, whose account is pending: never offered (`schedulablePeople` leaves them out).
 */
@RunWith(AndroidJUnit4::class)
class BookLabourDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Pacific/Auckland"
    private val day = "2026-12-08"
    private val tuesday = Timestamp(Instant.parse("2026-12-07T19:00:00Z").epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))
    private fun user(id: String, first: String, role: String, vararg more: Pair<String, Any?>) = doc(
        id, "organizationId" to "orgA", "email" to "${first.lowercase()}@example.test", "role" to role, "firstName" to first, "surname" to "Test", *more,
    )
    private fun amLeave(id: String, userId: String) = doc(
        id, "userId" to userId, "status" to "Approved", "timeSlot" to "AM", "leaveType" to "annual", "startDate" to tuesday, "endDate" to tuesday,
    )

    private val stored = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "NZ")),
        "users" to listOf(
            user("admin-uid", "Bo", "admin"),
            user("ann-uid", "Ann", "operative"),
            user("ollie-uid", "Ollie", "operative", "tradeTypePreset" to "Plumber"),
            user("mia-uid", "Mia", "manager"),
            user("pat-uid", "Pat", "operative", "status" to "pending"),
        ),
        "operatives" to listOf(doc("OP-ANN", "email" to "ann@example.test", "firstName" to "Ann", "surname" to "Test", "tradeTypePreset" to "Electrician")),
        "managers" to emptyList(),
        "subcontractors" to emptyList(),
        "bookings" to emptyList(),
        "managerSiteBookings" to emptyList(),
        "subcontractorBookings" to emptyList(),
        "projects" to listOf(doc("job-1", "jobNumber" to "C1", "siteName" to "One")),
        "smallWorks" to emptyList(),
        "holidayBookings" to listOf(amLeave("h-ann", "ann-uid"), amLeave("h-ollie", "ollie-uid"), amLeave("h-mia", "mia-uid"), amLeave("h-pat", "pat-uid")),
    )

    /** [unanswered]: collections nothing is kept of, and the server has not answered for (no signal). */
    private class Listener(private val stored: Map<String, List<StoredDocument>>, private val unanswered: Set<String> = emptySet()) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, queries.any { it.collection in unanswered }, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), "users" in unanswered, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
    }

    /** Nothing is stored on the day, so the plan's context reads no existing booking and never asks the saver. */
    private object NoSaver : BookingSaving {
        override suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String?): BookingSavePlan? = error("not asked")
        override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): Answered<BookingSaveExisting>? =
            error("not asked")
        override suspend fun save(session: Session, read: suspend (kept: Set<String>) -> BookingSaveInput?): BookingSaveReport = error("not asked")
    }

    private suspend fun adminSession(): Session {
        val raw = stored.getValue("users").first().data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive("admin-uid"), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        return Session("admin-uid", "bo@example.test", "orgA", "Acme Build", zone, "admin", person, raw)
    }

    private suspend fun ready(
        session: Session,
        selfBooking: Boolean = false,
        days: List<String> = listOf(day),
        focused: List<String> = emptyList(),
        waiting: List<OutboxEntry> = emptyList(),
        unanswered: Set<String> = emptySet(),
        at: String = "2026-12-07T21:00:00Z",
    ): Pair<BookLabourData, BookLabourSnapshot> {
        val listener = Listener(stored - unanswered, unanswered)
        val scope = CoroutineScope(Dispatchers.Default)
        val now = { Instant.parse(at).toEpochMilli() }
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(listOf("2026-12-07", day, "2026-12-09")), scope)
        val sources = ScheduleSources(engine, org, listener, session, scope, now, queue = MutableStateFlow(waiting))
        val overview = DailyOverviewData(engine, org, listener, session, BankHolidays(engine, FakeNagerDate(emptyList())), scope, nowMs = now)
        val data = BookLabourData(engine, sources, overview, days.first(), selfBooking = selfBooking, bookDayKeys = days, focusedUserIds = focused)
        // Real time: the engine answers from another process.
        val state = withContext(Dispatchers.Default) { data.state().first { it != BookLabourState.Loading } }
        assertTrue("got $state", state is BookLabourState.Ready)
        return data to (state as BookLabourState.Ready).snapshot
    }

    /** Known issue #1410: with neither list read, the page said "Everyone is booked" and "No live projects". */
    @Test fun peopleAndJobsThatWereNotReadAreToldToThePage() = runTest(timeout = 120.seconds) {
        val (_, snap) = ready(adminSession(), unanswered = setOf("users", "projects", "smallWorks"))
        assertEquals(NotRead.WAITING, snap.peopleUnread)
        assertEquals(NotRead.WAITING, snap.jobsUnread)
        val (_, read) = ready(adminSession())
        assertNull(read.peopleUnread)
        assertNull(read.jobsUnread)
    }

    @Test fun theHalfDayRowsAreOfferedAndBookedAsTheRulebookSays() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        val (data, snap) = ready(session)
        val byId = snap.candidates.associateBy { it.userId }
        // `bookLabourCandidates` (1.146.0): everyone unbooked that day in the admin's scope. Pat's account is pending
        // (`isBookablePerson`), so never offered; Bo, the admin, has nothing booked and no leave.
        assertEquals(setOf("admin-uid", "ann-uid", "ollie-uid", "mia-uid"), byId.keys)
        assertNull(byId.getValue("admin-uid").leaveCover)
        // `personRoleChips`: an admin has both the Manager and the Admin chip (web's TypeScript run on the same row).
        assertEquals(listOf("Manager", "Admin"), byId.getValue("admin-uid").roleChips)

        val ann = byId.getValue("ann-uid")
        assertTrue(ann.labour)
        assertEquals("OP-ANN", ann.labourPersonId)
        assertEquals(listOf("Operative"), ann.roleChips)
        // The Operatives row's trade (`staffTradeLabel`), as the rulebook's row gives it.
        assertEquals("Electrician", ann.trade)
        // AM leave: "Half-day unbooked", the hours the rulebook says to book (`leaveCoverageRowsForDays`).
        val cover = ann.leaveCover
        assertNotNull(cover)
        assertTrue(cover!!.line.isNotBlank())
        assertNotNull(cover.start)
        assertNotNull(cover.end)
        assertTrue("OP-ANN" in ann.personIds && "ann-uid" in ann.personIds)

        // The clock page (P215): one operative on a job opens on the gap's hours, then on the hours set.
        val opening = withContext(Dispatchers.Default) { data.operativeDraft(snap, ann, null) }
        assertNotNull("no draft", opening)
        assertEquals(cover.start to cover.end, opening!!.start to opening.end)
        assertEquals(listOf("existing", "new", "total"), opening.hours.lines.map { it.key })
        val set = BookLabourDraftSet("13:00", "15:00", breakRemoved = false)
        val changed = withContext(Dispatchers.Default) { data.operativeDraft(snap, ann, set) }
        assertEquals("13:00" to "15:00", changed!!.start to changed.end)
        assertEquals("15:00", changed.choice.text("workEndTime"))

        val ollie = byId.getValue("ollie-uid")
        assertTrue(ollie.labour)
        assertEquals("ollie-uid", ollie.labourPersonId)
        assertEquals("Plumber", ollie.trade)

        val mia = byId.getValue("mia-uid")
        assertEquals(listOf("Manager"), mia.roleChips)
        assertTrue(!mia.labour)
        assertNull(mia.labourPersonId)
        // No trade anywhere: nothing shown (iOS `tradeDisplayString`).
        assertNull(mia.trade)

        val job = snap.jobs.first { it.text("id") == "job-1" }
        val place = BookLabourPlace("project", "C1 One", job, "projects")
        val people = listOf(ann, ollie, mia)
        val input = withContext(Dispatchers.Default) {
            data.input(snap, session, people, place, ScheduleHoursChoice("FULL DAY"), emptyMap(), NoSaver)
        }
        assertNotNull("no input", input)
        val requests = input!!.requests.associateBy { it.requestId }
        assertEquals(setOf("ann-uid|$day", "ollie-uid|$day", "mia-uid|$day"), requests.keys)
        requests.getValue("ann-uid|$day").let {
            assertEquals(BookingCollection.LABOUR, it.collection)
            assertEquals("OP-ANN", it.personId)
            assertEquals("job-1", it.locationId)
            assertNull(it.locationType)
        }
        requests.getValue("ollie-uid|$day").let {
            assertEquals(BookingCollection.LABOUR, it.collection)
            assertEquals("ollie-uid", it.personId)
        }
        requests.getValue("mia-uid|$day").let {
            assertEquals(BookingCollection.MANAGER_SCHEDULE, it.collection)
            assertEquals("mia-uid", it.personId)
            assertEquals("project", it.locationType)
            assertEquals("job-1", it.locationId)
            assertEquals("projects", it.jobCollection)
        }
        assertTrue(input.requests.all { it.dayKey == day && it.timeSlot == "FULL DAY" })
    }

    /** A booking made on this phone with no signal, as the queue keeps it: the day as a Timestamp field in milliseconds. */
    private fun waiting(id: String, collection: String, vararg fields: Pair<String, String>, uid: String = "admin-uid"): OutboxEntry {
        val payload = BookingSavePayload(
            collection = collection, documentId = id, isCreate = true,
            set = JsonObject(mapOf(*fields).mapValues { JsonPrimitive(it.value) } + mapOf(
                "id" to JsonPrimitive(id), "date" to JsonPrimitive(tuesday.seconds * 1000), "timeSlot" to JsonPrimitive("FULL DAY"), "isBreakRemoved" to JsonPrimitive(false),
            )),
            timeZone = zone, timestampFields = listOf("date"),
        )
        return OutboxEntry(
            id = "q-$id", actionId = "booking.create", operation = OutboxOperation.BOOKING_SAVE, organizationId = "orgA", userId = uid, entityId = id,
            payload = Json { encodeDefaults = true }.encodeToJsonElement(BookingSavePayload.serializer(), payload) as JsonObject, createdAtMs = 1L,
        )
    }

    /**
     * RULEBOOK §2 "Who is free, on the phone that made the change" (P689, known issue #144 (12)): somebody booked with no
     * signal is off the list at once, a manager's own booking too; another account's waiting booking changes nothing.
     */
    @Test fun somebodyBookedOfflineIsNotOfferedAgain() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        val bo = waiting("n-bo", "managerSiteBookings", "userId" to "admin-uid", "locationType" to "office")
        val ollie = waiting("n-ollie", "bookings", "operativeId" to "ollie-uid", "projectId" to "job-1", "status" to "Confirmed")
        val notMine = waiting("n-ann", "bookings", "operativeId" to "OP-ANN", "projectId" to "job-1", "status" to "Confirmed", uid = "somebody-else")
        val (_, snap) = ready(session, waiting = listOf(bo, ollie, notMine))
        assertEquals(setOf("ann-uid", "mia-uid"), snap.candidates.map { it.userId }.toSet())
        assertEquals(listOf("n-ollie"), snap.labour.items.map { it.text("id") })
        assertEquals(listOf("n-bo"), snap.schedule.items.map { it.text("id") })
    }

    /** Known issue #53, P152: Book yourself in asks about the booking you already made with no signal. */
    @Test fun bookYourselfInAsksAboutAWaitingBooking() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        val bo = waiting("n-bo", "managerSiteBookings", "userId" to "admin-uid", "locationType" to "office")
        val (data, snap) = ready(session, selfBooking = true, waiting = listOf(bo))
        val asked = mutableListOf<Pair<String, String>>()
        val saver = object : BookingSaving by NoSaver {
            override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): Answered<BookingSaveExisting>? {
                asked += collection to id
                assertEquals("office", stored.text("locationType"))
                return Answered(BookingSaveExisting(id, collection, "admin-uid", day, "FULL DAY", mayDelete = mayDelete))
            }
            // Asked for the whole list: [NoSaver] would answer it with its own [existing].
            override suspend fun existingEach(bookings: List<ExistingCandidate>, timeZone: String): List<Answered<BookingSaveExisting>>? =
                bookings.map { existing(it.collection, it.id, it.stored, it.mayDelete, timeZone) ?: return null }
        }
        val input = withContext(Dispatchers.Default) {
            data.input(snap, session, snap.candidates, BookLabourPlace("office", "Office"), ScheduleHoursChoice("FULL DAY"), emptyMap(), saver)
        }
        assertEquals(listOf("managerSiteBookings" to "n-bo"), asked)
        assertEquals(listOf("n-bo"), input!!.existing.map { it.id })
    }

    /** RULEBOOK §37, 1.199.0: the page books the day it was opened for, also once that day is over (here at ten the next morning). */
    @Test fun thePageKeepsItsDayAfterMidnight() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        val (data, snap) = ready(session, at = "2026-12-08T21:00:00Z")
        assertEquals(day, snap.dayKey)
        val mia = snap.candidates.single { it.userId == "mia-uid" }
        val input = withContext(Dispatchers.Default) {
            data.input(snap, session, listOf(mia), BookLabourPlace("office", "Office"), ScheduleHoursChoice("FULL DAY"), emptyMap(), NoSaver)
        }
        assertEquals(listOf(day), input!!.requests.map { it.dayKey })
    }

    /** From a warning ("Book labour for this day", iOS `focusedUserIds`): the people it names come first, under any id. */
    @Test fun thePeopleAWarningNamesAreListedFirst() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        val (_, plain) = ready(session)
        val (_, named) = ready(session, focused = listOf("OP-ANN", "mia-uid"))
        assertEquals(setOf("ann-uid", "mia-uid"), named.candidates.take(2).map { it.userId }.toSet())
        assertEquals(plain.candidates.map { it.userId }.toSet(), named.candidates.map { it.userId }.toSet())
    }

    /**
     * My Schedule's "Book yourself in": the viewer alone, named by `schedulablePeople`, filed under their account as a
     * manager schedule booking on any place; nobody else listed; `bookableJobs` for a manager site booking.
     */
    @Test fun bookYourselfListsTheViewerAloneAndBooksAManagerScheduleBooking() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        val (data, snap) = ready(session, selfBooking = true)
        assertEquals("the iPhone's day, with its year", "8 Dec 2026", snap.dayLine)
        val me = snap.candidates.single()
        assertEquals("admin-uid", me.userId)
        assertTrue(!me.labour)
        assertNull(me.labourPersonId)
        assertTrue("admin-uid" in me.personIds)
        // An admin may book themself onto every job; nobody manages job-1, so "My projects and small works" is empty.
        assertEquals(listOf("job-1"), snap.projects.map { it.text("id") })
        assertTrue(snap.managedJobs.isEmpty())

        // The first page's search gives the page's own rows back, and the company's places only to somebody who may book them.
        val found = withContext(Dispatchers.Default) { data.placeSearch(snap, places = true, query = "c1 ONE") }!!
        assertEquals(snap.projects, found.projects)
        assertEquals("1 active" to "0 active", found.projectsCountText to found.smallWorksCountText)
        assertTrue(found.locations.isEmpty() && found.ownProjects.isEmpty())
        assertNotNull(found.ownJobsMessage)
        val everything = withContext(Dispatchers.Default) { data.placeSearch(snap, places = true, query = "") }!!
        assertEquals(snap.locations, everything.locations)
        assertTrue(withContext(Dispatchers.Default) { data.placeSearch(snap, places = false, query = "") }!!.locations.isEmpty())
        // Mine as a project only: the small work with the same id is not.
        val twin = snap.copy(managedJobs = setOf(ManagedJob("projects", "job-1")), smallWorks = snap.projects)
        val own = withContext(Dispatchers.Default) { data.placeSearch(twin, places = true, query = "one") }!!
        assertEquals(snap.projects to emptyList<JsonObject>(), own.ownProjects to own.ownSmallWorks)
        assertNull(own.ownJobsMessage)

        val job = snap.projects.single()
        val input = withContext(Dispatchers.Default) {
            data.input(snap, session, listOf(me), BookLabourPlace("project", "C1 One", job, "projects"), ScheduleHoursChoice("FULL DAY"), emptyMap(), NoSaver)
        }
        val request = input!!.requests.single()
        assertEquals(BookingCollection.MANAGER_SCHEDULE, request.collection)
        assertEquals("admin-uid", request.personId)
        assertEquals("project", request.locationType)
        assertEquals("job-1", request.locationId)
        assertEquals("admin-uid|$day", request.requestId)
    }

    /**
     * "Book more than one day" (iOS `daysToBook` into `runBookingFlow`): one manager schedule request per day picked,
     * each day priced under its own working hours; the day line names every day (`timesheetChangeDayLabel`).
     */
    @Test fun bookYourselfOnSeveralDaysAsksOneRequestPerDay() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        val wednesday = "2026-12-09"
        val (data, snap) = ready(session, selfBooking = true, days = listOf(day, wednesday))
        assertEquals(listOf(day, wednesday), snap.dayKeys)
        assertEquals(setOf(day, wednesday), snap.daySettings.keys)
        val line = withContext(Dispatchers.Default) { listOf(day, wednesday).map { engine.timesheetChangeDayLabel(it)!! }.joinToString(", ") }
        assertEquals(line, snap.dayLine)

        val me = snap.candidates.single()
        val job = snap.projects.single()
        val input = withContext(Dispatchers.Default) {
            data.input(snap, session, listOf(me), BookLabourPlace("project", "C1 One", job, "projects"), ScheduleHoursChoice("FULL DAY"), emptyMap(), NoSaver)
        }
        assertNotNull("no input", input)
        assertEquals(listOf("admin-uid|$day", "admin-uid|$wednesday"), input!!.requests.map { it.requestId })
        assertEquals(listOf(day, wednesday), input.requests.map { it.dayKey })
        assertTrue(input.requests.all { it.collection == BookingCollection.MANAGER_SCHEDULE && it.personId == "admin-uid" && it.timeSlot == "FULL DAY" })
        assertEquals(listOf(day, wednesday), input.requests.map { it.summary?.dayKey })
    }

    /**
     * Review of PR #303: a weekday and a Saturday together. The slots are those the rulebook offers on every day (the
     * Saturday's), the days are said to mix, and no plan is made.
     */
    @Test fun bookYourselfOnAWeekdayAndASaturdayIsRefused() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        val saturday = "2026-12-12"
        val (data, snap) = ready(session, selfBooking = true, days = listOf(day, saturday))
        val slots = withContext(Dispatchers.Default) { data.slots(snap) }
        val saturdaySlots = withContext(Dispatchers.Default) { engine.allowedTimeSlotsOnDay(saturday, zone) }
        assertEquals(saturdaySlots, slots)
        assertEquals(true, withContext(Dispatchers.Default) { data.daysMixed(snap) })
        val input = withContext(Dispatchers.Default) {
            data.input(snap, session, snap.candidates, BookLabourPlace("office", "Office"), ScheduleHoursChoice("FULL DAY"), emptyMap(), NoSaver)
        }
        assertNull(input)
    }
}
