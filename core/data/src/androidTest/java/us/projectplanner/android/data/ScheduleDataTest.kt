package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.BookingDeletePayload
import us.projectplanner.android.data.offline.BookingSavePayload
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.organizationTimeZone
import us.projectplanner.android.rulebook.payrollHoursResult
import us.projectplanner.android.rulebook.text
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * My Schedule, the job grid, Warnings (clashes) and the Weekly report ranges from stored documents, through the
 * readers and the rulebook, as the app runs them. Today is Tuesday 8 December 2026 in London. Ollie (operative) is
 * booked on two jobs on Tuesday (a clash); Mia (manager) is in the office on Wednesday; Ada is the admin.
 */
@RunWith(AndroidJUnit4::class)
class ScheduleDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
    private fun day(key: String) = Timestamp(Instant.parse("${key}T00:00:00Z").epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    /** The rulebook's own row a [NoticeRow] carries: its card and Dismiss are made from it ([WarningCards]). */
    private fun ruleRow(text: String) = Json.parseToJsonElement(text).jsonObject

    private val stored = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB")),
        "users" to listOf(
            doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
            doc("mia", "organizationId" to "orgA", "email" to "mia@example.test", "role" to "manager", "firstName" to "Mia", "surname" to "Manager", "passwordSet" to true),
            doc("ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true, "assignedManagerUserIds" to listOf("mia")),
        ),
        "operatives" to emptyList(),
        "managers" to emptyList(),
        "subcontractors" to emptyList(),
        "bookings" to listOf(
            doc("b1", "operativeId" to "ollie", "projectId" to "job-1", "date" to day("2026-12-08"), "status" to "Confirmed", "timeSlot" to "FULL DAY"),
            doc("b2", "operativeId" to "ollie", "projectId" to "job-2", "date" to day("2026-12-08"), "status" to "Confirmed", "timeSlot" to "FULL DAY"),
            doc("b3", "operativeId" to "ollie", "projectId" to "job-1", "date" to day("2026-12-10"), "status" to "Cancelled", "timeSlot" to "FULL DAY"),
        ),
        "managerSiteBookings" to listOf(
            doc("m1", "userId" to "mia", "date" to day("2026-12-09"), "locationType" to "office", "timeSlot" to "FULL DAY"),
        ),
        "subcontractorBookings" to emptyList(),
        "projects" to listOf(doc("job-1", "jobNumber" to "C1", "siteName" to "One"), doc("job-2", "jobNumber" to "C2", "siteName" to "Two")),
        "smallWorks" to emptyList(),
        "holidayBookings" to emptyList(),
        "warningResolutions" to emptyList(),
        "acceptedBookingClashes" to emptyList(),
    )

    /** Stored documents; each collection named in [failing] (or "organization") answers as a refused read, retrying. */
    private class Listener(private val stored: Map<String, List<StoredDocument>>, private val failing: Set<String> = emptySet()) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (queries.any { it.collection in failing }) flowOf(PlannedRows(emptyList(), true, 1))
            else flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) =
            if ("organization" in failing) flowOf(PlannedRows(emptyList(), true, 1)) else flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
    }

    private suspend fun sources(
        uid: String,
        docs: Map<String, List<StoredDocument>> = stored,
        failing: Set<String> = emptySet(),
        nowIso: String = "2026-12-08T10:00:00Z",
        /** The days the screens ask the booking download for; null: the test's weeks. */
        needed: Flow<List<String>>? = null,
        /** This phone's queue, as a job's Scheduling is given it; null: a page that shows what is synced. */
        waiting: List<OutboxEntry>? = null,
        /** The company's time zone, as signing in works it out from its country. */
        zone: String = this.zone,
    ): ScheduleSources {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
        val listener = Listener(docs, failing)
        val scope = CoroutineScope(Dispatchers.Default)
        val now = { Instant.parse(nowIso).toEpochMilli() }
        val days = listOf("2026-12-06") + week + (14..31).map { "2026-12-%02d".format(it) }
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), needed ?: flowOf(days), scope, nowMs = now)
        return ScheduleSources(engine, org, listener, session, scope, now, queue = waiting?.let { flowOf(it) })
    }

    /**
     * Warnings over [sources]. [holidays] is the bank holiday source; the default can't load any year, so the unbooked
     * family is left out and named ("unbooked labour") and these clash, qualification and material cases list only
     * their own rows. The unbooked rows have their own cases below.
     */
    /** The first answer with every family run: not loading, and no check still waiting for its own inputs. */
    private suspend fun Flow<WarningsState>.settled(): WarningsState =
        first { it !is WarningsState.Loading && (it as? WarningsState.Ready)?.waiting?.isEmpty() != false }

    private fun warnings(sources: ScheduleSources, holidays: BankHolidays = BankHolidays(engine, FakeNagerDate(failing = true))) =
        WarningsData(engine, sources) { organization, years -> holidays.watch(organization, years) }

    @Test fun anOperativesWeekIsTheirOwnBookings() = runTest(timeout = 120.seconds) {
        val state = MyScheduleData(engine, sources("ollie"), BankHolidays(engine, FakeNagerDate())).week("2026-12-08", flowOf(true)).first { it !is MyScheduleState.Loading }
        assertTrue("got $state", state is MyScheduleState.Ready)
        val ready = state as MyScheduleState.Ready
        assertEquals("2026-12-08", ready.todayKey)
        assertEquals("2026-12-07" to "2026-12-13", ready.weekStartKey to ready.weekEndKey)
        assertEquals(week, ready.days.map { it.dayKey })
        val tuesday = ready.days.first { it.dayKey == "2026-12-08" }
        assertTrue(tuesday.isToday)
        assertEquals(setOf("b1", "b2"), tuesday.onSite.map { it.booking.text("id") }.toSet())
        // A cancelled booking takes no day (`bookingOccupiesDay`).
        assertTrue(ready.days.first { it.dayKey == "2026-12-10" }.onSite.isEmpty())
        // Mia's office day is not Ollie's.
        assertTrue(ready.days.all { it.attendance.isEmpty() })
        // Every booking has the rulebook's hours text and a place.
        assertTrue(tuesday.onSite.all { it.hoursLabel.isNotBlank() && !ready.places[it.booking.text("id")].isNullOrBlank() })
        // "Total hours" (`personDayHours`): his two full days of 8 on Tuesday, none on the cancelled Thursday.
        assertEquals("16", tuesday.hours?.totalText)
        assertEquals("0", ready.days.first { it.dayKey == "2026-12-10" }.hours?.totalText)
    }

    @Test fun aManagersOfficeDayIsTheirAttendance() = runTest(timeout = 120.seconds) {
        val state = MyScheduleData(engine, sources("mia"), BankHolidays(engine, FakeNagerDate())).week("2026-12-09", flowOf(true)).first { it !is MyScheduleState.Loading }
        val ready = state as MyScheduleState.Ready
        val wednesday = ready.days.first { it.dayKey == "2026-12-09" }
        assertEquals(listOf("m1"), wednesday.attendance.map { it.booking.text("id") })
        assertEquals("Office", ready.places["m1"])
    }

    /** "Add this week to Calendar" (parity A27, P430): the week shown, through the real rulebook, to the file's text. */
    @Test fun aWeekGoesIntoACalendarFile() = runTest(timeout = 120.seconds) {
        val nowMs = Instant.parse("2026-12-08T10:00:00Z").toEpochMilli()
        // The organisation's own hours, not the rulebook's usual ones: the file must use them.
        val docs = stored + mapOf("organization" to listOf(
            doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "payrollTimePolicy" to mapOf("standardDayStart" to "06:00", "standardDayEnd" to "14:30")),
        ))
        suspend fun file(uid: String): WeekCalendar.File {
            val shown = MyScheduleData(engine, sources(uid, docs), BankHolidays(engine, FakeNagerDate())).week("2026-12-08", flowOf(true))
            // On the real clock: the week waits up to ten seconds for the server, which `runTest`'s clock skips.
            val state = withContext(Dispatchers.Default) {
                shown.first { it !is MyScheduleState.Loading && (it as? MyScheduleState.Ready)?.bookings != WeekBookings.Loading }
            }
            val file = weekCalendar(engine, state as MyScheduleState.Ready, "Acme Build", zone, nowMs) as WeekCalendar.File
            assertEquals("every booking had arrived", false, file.mayBeMissing)
            return file
        }
        val ollie = file("ollie")
        assertEquals("my-schedule-2026-12-07.ics", ollie.name)
        assertEquals("", ollie.leftOutMessage)
        // Tuesday's two jobs; Thursday's booking is cancelled.
        assertEquals(setOf("SUMMARY:C1 One – FULL DAY", "SUMMARY:C2 Two – FULL DAY"), ollie.text.lines().filter { it.startsWith("SUMMARY:") }.toSet())
        assertTrue(ollie.text, "DTSTART:20261208T060000Z" in ollie.text && "DTEND:20261208T143000Z" in ollie.text && "X-WR-CALNAME:Acme Build – My Schedule" in ollie.text)
        // Mia's office day is a manager schedule booking.
        assertEquals(listOf("SUMMARY:Office – FULL DAY"), file("mia").text.lines().filter { it.startsWith("SUMMARY:") })
    }

    /** On a Thursday the download starts at Thursday: no file, and no "No bookings", until it reaches the whole week. */
    @Test fun noCalendarFileUntilTheDownloadReachesTheWeek() = runTest(timeout = 120.seconds) {
        val nowIso = "2026-12-10T10:00:00Z"
        val nowMs = Instant.parse(nowIso).toEpochMilli()
        val needed = MutableStateFlow(listOf("2026-12-10"))
        val shown = MyScheduleData(engine, sources("ollie", nowIso = nowIso, needed = needed), BankHolidays(engine, FakeNagerDate())).week("2026-12-10", flowOf(true))

        // On the real clock: the week waits up to ten seconds for the server, which `runTest`'s clock skips.
        val early = withContext(Dispatchers.Default) { shown.first { it !is MyScheduleState.Loading } } as MyScheduleState.Ready
        assertEquals(WeekBookings.Loading, early.bookings)
        assertEquals(null, weekCalendar(engine, early, "Acme Build", zone, nowMs))

        needed.value = listOf("2026-12-06") + week
        val whole = withContext(Dispatchers.Default) {
            shown.first { (it as? MyScheduleState.Ready)?.bookings == WeekBookings.Arrived }
        } as MyScheduleState.Ready
        assertTrue(weekCalendar(engine, whole, "Acme Build", zone, nowMs) is WeekCalendar.File)
    }

    /** One id as a project and as a small work: each one's Schedule page is its own (iOS opens the document it was given). */
    @Test fun aSmallWorkStoredAsAProjectTooHasItsOwnSchedulePage() = runTest(timeout = 120.seconds) {
        val docs = stored + ("smallWorks" to listOf(doc("job-1", "jobNumber" to "S1", "siteName" to "One, small")))
        suspend fun number(collection: String?): String? {
            val state = JobScheduleData(engine, sources("ada", docs), BankHolidays(engine, FakeNagerDate())).week("job-1", "2026-12-08", collection).first { it !is JobScheduleState.Loading }
            assertTrue("got $state", state is JobScheduleState.Ready)
            return (state as JobScheduleState.Ready).job.text("jobNumber")
        }
        assertEquals("S1", number("smallWorks"))
        assertEquals("C1", number("projects"))
        assertEquals("C1", number(null))
    }

    @Test fun theJobGridHasOneRowPerPerson() = runTest(timeout = 120.seconds) {
        val state = JobScheduleData(engine, sources("ada"), BankHolidays(engine, FakeNagerDate())).week("job-1", "2026-12-08").first { it !is JobScheduleState.Loading }
        assertTrue("got $state", state is JobScheduleState.Ready)
        val ready = state as JobScheduleState.Ready
        assertEquals(week, ready.dayKeys)
        val row = ready.people.single()
        assertEquals("Ollie Op", row.name)
        assertEquals("operatives", row.listKind)
        val tuesday = row.cells.first { it.dayKey == "2026-12-08" }
        assertNotNull(tuesday.cell)
        // The tile keeps its booking and the stored document Edit booking opens (slice 3C2).
        assertEquals(listOf("bookings" to "b1"), tuesday.bookings.map { it.booking.collection to it.booking.id })
        // The day list (A29, P157) names the same booking, under the rulebook's words for the day.
        assertEquals(week, ready.dayList.map { it.dayKey })
        val listed = ready.dayList.first { it.dayKey == "2026-12-08" }
        assertEquals(listOf("Tue · 8 Dec · Today", "1 booked", null), listOf(listed.title, listed.countText, listed.overtimeText))
        assertEquals(listOf("bookings" to "b1"), listed.rows.map { it.collection to it.bookingId })
        assertEquals("No bookings", ready.dayList.first { it.dayKey == "2026-12-10" }.countText)
        // The cancelled Thursday booking is not on the grid.
        assertEquals(null, row.cells.first { it.dayKey == "2026-12-10" }.cell)
        assertTrue(ready.legend.isNotEmpty())
        // Tile shading (known issue #116): the rulebook's `isWeekendDayKey` for each day of the week, not Kotlin's.
        assertEquals(setOf("2026-12-12", "2026-12-13"), ready.weekendDayKeys)
    }

    /**
     * The day list (RULEBOOK §21, 1.149.0): labour bookings made together stand under one header, a firm has no hours, and
     * every row is on the grid (its name and its tap come from there).
     */
    @Test fun theDayListShowsBookingsMadeTogether() = runTest(timeout = 120.seconds) {
        fun labour(id: String, person: String, vararg more: Pair<String, Any?>) =
            doc(id, "operativeId" to person, "projectId" to "job-1", "date" to day("2026-12-08"), "status" to "Confirmed", "timeSlot" to "FULL DAY", *more)
        val docs = stored + mapOf(
            "bookings" to listOf(
                labour("g1", "ollie", "bookingGroupId" to "G-1"), labour("g2", "mia", "bookingGroupId" to "G-1"), labour("alone", "ada", "bookingGroupId" to "G-2"),
            ),
            "subcontractors" to listOf(doc("f1", "name" to "Steele Roofing", "subcontractorType" to "Roofing")),
            "subcontractorBookings" to listOf(doc("s1", "subcontractorId" to "f1", "projectId" to "job-1", "date" to day("2026-12-08"), "status" to "Confirmed", "timeSlot" to "FULL DAY")),
        )
        val state = JobScheduleData(engine, sources("ada", docs), BankHolidays(engine, FakeNagerDate())).week("job-1", "2026-12-08").first { it !is JobScheduleState.Loading }
        assertTrue("got $state", state is JobScheduleState.Ready)
        val ready = state as JobScheduleState.Ready
        val tuesday = ready.dayList.first { it.dayKey == "2026-12-08" }
        assertEquals("4 booked", tuesday.countText)
        assertEquals(setOf("g1", "g2"), tuesday.rows.take(2).map { it.bookingId }.toSet())
        assertEquals(listOf("Group booking · 2 people", "Group booking · 2 people", null, null), tuesday.rows.map { it.group?.headerText })
        assertEquals(listOf(true, false, false, false), tuesday.rows.map { it.startsGroup })
        assertEquals("subcontractorBookings" to null, tuesday.rows.last().let { it.collection to it.hoursText })
        val onRows = (ready.people + ready.subcontractors).flatMap { it.listed }.toSet()
        assertEquals(onRows, tuesday.rows.map { it.collection to it.bookingId }.toSet())
    }

    // MARK: Changes waiting on this phone (RULEBOOK §2 "Who is free, on the phone that made the change", P152 / P689)

    private fun queued(operation: String, id: String, payload: JsonObject, uid: String = "ada") = OutboxEntry(
        id = "q-$id", actionId = "booking", operation = operation, organizationId = "orgA", userId = uid, entityId = id, payload = payload, createdAtMs = 1L,
    )

    private val queueJson = Json { encodeDefaults = true }

    /** Mia booked onto job-1 on Thursday with no signal, as the queue keeps it. */
    private val waitingCreate = queued(OutboxOperation.BOOKING_SAVE, "n1", queueJson.encodeToJsonElement(BookingSavePayload.serializer(), BookingSavePayload(
        collection = "managerSiteBookings", documentId = "n1", isCreate = true,
        set = JsonObject(mapOf(
            "id" to JsonPrimitive("n1"), "userId" to JsonPrimitive("mia"), "locationType" to JsonPrimitive("project"), "locationId" to JsonPrimitive("job-1"),
            "jobCollection" to JsonPrimitive("projects"), "date" to JsonPrimitive(day("2026-12-10").seconds * 1000), "timeSlot" to JsonPrimitive("FULL DAY"),
        )),
        timeZone = zone, timestampFields = listOf("date"),
    )) as JsonObject)

    private val waitingDelete = queued(OutboxOperation.BOOKING_DELETE, "b1", queueJson.encodeToJsonElement(
        BookingDeletePayload.serializer(), BookingDeletePayload("bookings", "b1", "fp", zone),
    ) as JsonObject)

    /** Ollie's Tuesday on job-1 changed to the morning. */
    private val waitingEdit = queued(OutboxOperation.BOOKING_SAVE, "b1", queueJson.encodeToJsonElement(BookingSavePayload.serializer(), BookingSavePayload(
        collection = "bookings", documentId = "b1", isCreate = false, set = JsonObject(mapOf("timeSlot" to JsonPrimitive("AM"))), timeZone = zone,
    )) as JsonObject)

    private suspend fun jobWeek(waiting: List<OutboxEntry>): JobScheduleState.Ready {
        val state = JobScheduleData(engine, sources("ada", waiting = waiting), BankHolidays(engine, FakeNagerDate())).week("job-1", "2026-12-08").first { it !is JobScheduleState.Loading }
        assertTrue("got $state", state is JobScheduleState.Ready)
        return state as JobScheduleState.Ready
    }

    private fun JobScheduleState.Ready.listed(dayKey: String) = dayList.first { it.dayKey == dayKey }.rows.map { it.bookingId }

    @Test fun theJobGridShowsABookingWaitingToBeSent() = runTest(timeout = 120.seconds) {
        val ready = jobWeek(listOf(waitingCreate, waitingEdit))
        assertEquals(setOf("Mia Manager", "Ollie Op"), ready.people.map { it.name }.toSet())
        assertEquals(listOf("n1"), ready.listed("2026-12-10"))
        // The tile opens the booking as it will be, dates as stored.
        val tile = ready.people.first { it.name == "Mia Manager" }.cells.first { it.dayKey == "2026-12-10" }.bookings.single().booking
        assertEquals("managerSiteBookings" to "n1", tile.collection to tile.id)
        assertEquals(JsonObject(mapOf("seconds" to JsonPrimitive(day("2026-12-10").seconds), "nanoseconds" to JsonPrimitive(0))), tile.stored["date"])
        // The edit is counted once, with its new slot.
        assertEquals(listOf("b1"), ready.listed("2026-12-08"))
        assertEquals("AM", ready.people.first { it.name == "Ollie Op" }.cells.first { it.dayKey == "2026-12-08" }.bookings.single().booking.stored.text("timeSlot"))
    }

    @Test fun aBookingWaitingToBeDeletedLeavesTheGrid() = runTest(timeout = 120.seconds) {
        val ready = jobWeek(listOf(waitingDelete))
        assertEquals(emptyList<String>(), ready.dayList.flatMap { it.rows }.map { it.bookingId })
        assertTrue("${ready.people.map { it.name }}", ready.people.none { row -> row.cells.any { it.bookings.isNotEmpty() } })
        // Another account's waiting delete on this phone takes nothing out.
        assertEquals(listOf("b1"), jobWeek(listOf(waitingDelete.copy(userId = "mia"))).listed("2026-12-08"))
    }

    /**
     * RULEBOOK §2 (1.190.0, point 45): My Schedule shows the person's own bookings that wait on this phone, laid over the last
     * synced ones; the day's hours stay those of what the server has. Another account's waiting change moves nothing.
     */
    @Test fun myScheduleShowsMyOwnWaitingChanges() = runTest(timeout = 120.seconds) {
        suspend fun week(vararg waiting: OutboxEntry) = MyScheduleData(engine, sources("ollie", waiting = waiting.toList()), BankHolidays(engine, FakeNagerDate()))
            .week("2026-12-08", flowOf(true)).first { it !is MyScheduleState.Loading } as MyScheduleState.Ready
        fun MyScheduleState.Ready.on(dayKey: String) = days.first { it.dayKey == dayKey }
        val synced = week()
        assertEquals(setOf("b1", "b2"), synced.on("2026-12-08").onSite.map { it.booking.text("id") }.toSet())
        val mine = week(waitingEdit.copy(userId = "ollie"), waitingCreate.copy(userId = "ollie", payload = queueJson.encodeToJsonElement(BookingSavePayload.serializer(), BookingSavePayload(
            collection = "bookings", documentId = "n2", isCreate = true,
            set = JsonObject(mapOf(
                "id" to JsonPrimitive("n2"), "operativeId" to JsonPrimitive("ollie"), "projectId" to JsonPrimitive("job-1"), "status" to JsonPrimitive("Confirmed"),
                "date" to JsonPrimitive(day("2026-12-10").seconds * 1000), "timeSlot" to JsonPrimitive("FULL DAY"),
            )),
            timeZone = zone, timestampFields = listOf("date"),
        )) as JsonObject))
        assertEquals("AM", mine.on("2026-12-08").onSite.first { it.booking.text("id") == "b1" }.booking.text("timeSlot"))
        assertEquals(listOf("n2"), mine.on("2026-12-10").onSite.map { it.booking.text("id") })
        for (key in listOf("2026-12-08", "2026-12-10")) assertEquals(key, synced.on(key).hours, mine.on(key).hours)
        assertEquals(setOf("b2"), week(waitingDelete.copy(userId = "ollie")).on("2026-12-08").onSite.map { it.booking.text("id") }.toSet())
        assertEquals("somebody else's", synced.on("2026-12-08").onSite, week(waitingDelete.copy(userId = "mia")).on("2026-12-08").onSite)
    }

    /** A firm's row (RULEBOOK §37 P75): who from the firm each booking names, and the firm itself for Edit booking. */
    @Test fun aFirmsBookingNamesItsPeople() = runTest(timeout = 120.seconds) {
        val docs = stored + mapOf(
            "subcontractors" to listOf(doc("f1", "name" to "Steele Roofing", "subcontractorType" to "Roofing", "contacts" to listOf(mapOf("id" to "C1", "name" to "Sam Steele"), mapOf("id" to "c2", "name" to "Ann Steele")))),
            "subcontractorBookings" to listOf(
                // Its stored names show first; ids alone are looked up on the firm, without letter case.
                doc("s1", "subcontractorId" to "f1", "projectId" to "job-1", "date" to day("2026-12-08"), "status" to "Confirmed", "timeSlot" to "FULL DAY", "bookedContactIds" to listOf("C1"), "bookedOperativeNames" to listOf("Samuel Steele")),
                doc("s2", "subcontractorId" to "f1", "projectId" to "job-1", "date" to day("2026-12-09"), "status" to "Confirmed", "timeSlot" to "FULL DAY", "bookedContactIds" to listOf("C2")),
                doc("s3", "subcontractorId" to "f1", "projectId" to "job-1", "date" to day("2026-12-10"), "status" to "Confirmed", "timeSlot" to "FULL DAY"),
            ),
        )
        val state = JobScheduleData(engine, sources("ada", docs), BankHolidays(engine, FakeNagerDate())).week("job-1", "2026-12-08").first { it !is JobScheduleState.Loading }
        val row = (state as JobScheduleState.Ready).subcontractors.single()
        assertEquals("Steele Roofing", row.name)
        assertEquals("Steele Roofing", row.firm?.text("name"))
        fun named(dayKey: String) = row.cells.first { it.dayKey == dayKey }.bookings.single().people
        assertEquals(listOf("Samuel Steele"), named("2026-12-08"))
        assertEquals(listOf("Ann Steele"), named("2026-12-09"))
        // Firm-wide: nobody is named.
        assertEquals(emptyList<String>(), named("2026-12-10"))
    }

    /** Known issue #9: a bank holiday inside leave is no leave mark on the job grid (`jobScheduleLeaveMarks`). */
    @Test fun theJobGridLeavesBankHolidaysOutOfLeave() = runTest(timeout = 120.seconds) {
        val docs = stored + ("holidayBookings" to listOf(
            doc("h1", "userId" to "ollie", "startDate" to day("2026-12-09"), "endDate" to day("2026-12-11"), "status" to "Approved", "timeSlot" to "FULL DAY"),
        ))
        fun onLeave(state: JobScheduleState, dayKey: String) = (state as JobScheduleState.Ready).people.single().cells.first { it.dayKey == dayKey }.leave != null
        val holiday = FakeNagerDate(listOf(FakeNagerDate.row("2026-12-10", "Test Day")))
        fun settled(s: JobScheduleState) = s !is JobScheduleState.Loading && (s as? JobScheduleState.Ready)?.bankHolidayStatus != HolidayStatus.Loading
        val withHoliday = JobScheduleData(engine, sources("ada", docs), BankHolidays(engine, holiday)).week("job-1", "2026-12-08").first(::settled)
        assertEquals(HolidayStatus.Loaded, (withHoliday as JobScheduleState.Ready).bankHolidayStatus)
        assertEquals(false, onLeave(withHoliday, "2026-12-10"))
        assertEquals(true, onLeave(withHoliday, "2026-12-11"))
        val failed = JobScheduleData(engine, sources("ada", docs), BankHolidays(engine, FakeNagerDate(failing = true))).week("job-1", "2026-12-08").first(::settled)
        assertEquals(HolidayStatus.Missing, (failed as JobScheduleState.Ready).bankHolidayStatus)
        assertEquals(true, onLeave(failed, "2026-12-10"))
    }

    /**
     * Known issue #23: a bank holiday inside Ollie's leave is not marked as leave on My Schedule (`leaveDayKind` with
     * the region's `bankHolidaysForRegion` days as non-working days, as iOS `LeaveRecordDays.covers`). Without them
     * (Nager.Date unreachable, nothing saved) the day counts as leave and the page still shows, as iOS.
     */
    @Test fun myScheduleLeavesBankHolidaysOutOfLeave() = runTest(timeout = 120.seconds) {
        val docs = stored + ("holidayBookings" to listOf(
            doc("h1", "userId" to "ollie", "startDate" to day("2026-12-09"), "endDate" to day("2026-12-11"), "status" to "Approved", "timeSlot" to "FULL DAY"),
        ))
        fun leaveOn(state: MyScheduleState, dayKey: String) = (state as MyScheduleState.Ready).days.first { it.dayKey == dayKey }.leave
        fun settled(s: MyScheduleState) = s !is MyScheduleState.Loading && (s as? MyScheduleState.Ready)?.bankHolidayStatus != HolidayStatus.Loading
        val nager = FakeNagerDate(listOf(FakeNagerDate.row("2026-12-10", "Test Day")))
        val withHoliday = MyScheduleData(engine, sources("ollie", docs), BankHolidays(engine, nager)).week("2026-12-08", flowOf(true)).first(::settled)
        assertTrue("got $withHoliday", withHoliday is MyScheduleState.Ready)
        assertEquals(HolidayStatus.Loaded, (withHoliday as MyScheduleState.Ready).bankHolidayStatus)
        assertNotNull(leaveOn(withHoliday, "2026-12-09"))
        assertEquals(null, leaveOn(withHoliday, "2026-12-10"))
        assertNotNull(leaveOn(withHoliday, "2026-12-11"))
        // Only the week's year is asked for, in the region's country.
        assertEquals(setOf(2026 to "GB"), synchronized(nager.asked) { nager.asked.toSet() })

        val failed = MyScheduleData(engine, sources("ollie", docs), BankHolidays(engine, FakeNagerDate(failing = true))).week("2026-12-08", flowOf(true)).first(::settled)
        assertEquals(HolidayStatus.Missing, (failed as MyScheduleState.Ready).bankHolidayStatus)
        assertNotNull(leaveOn(failed, "2026-12-10"))
    }

    /** iOS `myHolidayBookings(on:)`: every leave booking of the day but a refused one, in `leaveDayKind`'s order (pending before approved). */
    @Test fun myScheduleListsEachLeaveBookingOfADay() = runTest(timeout = 120.seconds) {
        fun leave(id: String, slot: String, status: String) =
            doc(id, "userId" to "ollie", "startDate" to day("2026-12-09"), "endDate" to day("2026-12-09"), "status" to status, "timeSlot" to slot)
        val docs = stored + ("holidayBookings" to listOf(leave("h2", "PM", "Pending"), leave("h1", "AM", "Approved"), leave("h3", "FULL DAY", "Rejected")))
        fun settled(s: MyScheduleState) = s !is MyScheduleState.Loading && (s as? MyScheduleState.Ready)?.bankHolidayStatus != HolidayStatus.Loading
        val answer = MyScheduleData(engine, sources("ollie", docs), BankHolidays(engine, FakeNagerDate(listOf(FakeNagerDate.row("2026-12-10", "Test Day"))))).week("2026-12-08", flowOf(true)).first(::settled)
        assertTrue("expected Ready, got $answer", answer is MyScheduleState.Ready)
        val days = (answer as MyScheduleState.Ready).days
        val both = days.first { it.dayKey == "2026-12-09" }
        assertEquals(listOf("PM" to true, "AM" to false), (listOfNotNull(both.leave) + both.moreLeave).map { it.slot to it.pending })
        val none = days.first { it.dayKey == "2026-12-10" }
        assertEquals(null, none.leave)
        assertEquals(emptyList<ScheduleLeave>(), none.moreLeave)
    }

    /** A week over the new year asks for both years' bank holidays, and a holiday in either is no leave day. */
    @Test fun myScheduleOverTheNewYearAsksForBothYears() = runTest(timeout = 120.seconds) {
        val docs = stored + ("holidayBookings" to listOf(
            doc("h1", "userId" to "ollie", "startDate" to day("2026-12-31"), "endDate" to day("2027-01-01"), "status" to "Approved", "timeSlot" to "FULL DAY"),
        ))
        val nager = FakeNagerDate(listOf(FakeNagerDate.row("2027-01-01", "New Year's Day")))
        fun settled(s: MyScheduleState) = s !is MyScheduleState.Loading && (s as? MyScheduleState.Ready)?.bankHolidayStatus != HolidayStatus.Loading
        val answer = MyScheduleData(engine, sources("ollie", docs), BankHolidays(engine, nager)).week("2026-12-31", flowOf(true)).first(::settled)
        assertTrue("expected Ready, got $answer", answer is MyScheduleState.Ready)
        val state = answer as MyScheduleState.Ready
        assertEquals("2026-12-28" to "2027-01-03", state.weekStartKey to state.weekEndKey)
        assertEquals(setOf(2026, 2027), synchronized(nager.asked) { nager.asked.map { it.first }.toSet() })
        assertNotNull(state.days.first { it.dayKey == "2026-12-31" }.leave)
        assertEquals(null, state.days.first { it.dayKey == "2027-01-01" }.leave)
    }

    /**
     * As iOS, My Schedule never waits for Nager.Date: the week first comes with the bank holidays still loading (the
     * 10th counted as leave), then again once they have loaded (the 10th no longer leave).
     */
    @Test fun myScheduleShowsWhileTheBankHolidaysLoad() = runTest(timeout = 120.seconds) {
        val docs = stored + ("holidayBookings" to listOf(
            doc("h1", "userId" to "ollie", "startDate" to day("2026-12-09"), "endDate" to day("2026-12-11"), "status" to "Approved", "timeSlot" to "FULL DAY"),
        ))
        val nager = FakeNagerDate(listOf(FakeNagerDate.row("2026-12-10", "Test Day")), delayMs = 1_500)
        val data = MyScheduleData(engine, sources("ollie", docs), BankHolidays(engine, nager))
        val states = withContext(Dispatchers.Default) {
            data.week("2026-12-08", flowOf(true)).transformWhile { emit(it); (it as? MyScheduleState.Ready)?.bankHolidayStatus != HolidayStatus.Loaded }.toList()
        }
        val readies = states.filterIsInstance<MyScheduleState.Ready>()
        assertTrue("expected Ready states, got $states", readies.isNotEmpty())
        assertEquals(HolidayStatus.Loading, readies.first().bankHolidayStatus)
        assertNotNull(readies.first().days.first { it.dayKey == "2026-12-10" }.leave)
        assertEquals(HolidayStatus.Loaded, readies.last().bankHolidayStatus)
        assertEquals(null, readies.last().days.first { it.dayKey == "2026-12-10" }.leave)
    }

    /** The rulebook gives no bank holiday answer (`bankHolidaysForRegion`): "Couldn't load the rules", never a guess. */
    @Test fun myScheduleWithoutABankHolidayRuleAnswerIsRulesUnavailable() = runTest(timeout = 120.seconds) {
        val real = engine
        val noHolidayRule = object : RulebookEngine by real {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
                if (function == "bankHolidaysForRegion") RuleAnswer.NoAnswer("test") else real.call(function, args, memo)
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
                if (calls.any { it.function == "bankHolidaysForRegion" }) calls.map { RuleAnswer.NoAnswer("test") } else real.batch(calls)
        }
        val state = MyScheduleData(engine, sources("ollie"), BankHolidays(noHolidayRule, FakeNagerDate()))
            .week("2026-12-08", flowOf(true)).first { it is MyScheduleState.RulesUnavailable }
        assertEquals(MyScheduleState.RulesUnavailable, state)
    }

    @Test fun aJobNobodyCanReadIsNotFound() = runTest(timeout = 120.seconds) {
        assertEquals(JobScheduleState.NotFound, JobScheduleData(engine, sources("ada"), BankHolidays(engine, FakeNagerDate())).week("job-9", "2026-12-08").first { it !is JobScheduleState.Loading })
    }

    @Test fun twoJobsOnOneDayAreAClash() = runTest(timeout = 120.seconds) {
        val state = warnings(sources("ada")).clashes("oldest", flowOf(true)).settled()
        assertTrue("got $state", state is WarningsState.Ready)
        val card = (state as WarningsState.Ready).active.single() as ClashCard
        assertEquals("2026-12-08", card.dayKey)
        assertEquals("Ollie Op", card.personName)
        assertEquals(setOf("b1", "b2"), card.bookings.map { it.id }.toSet())
        // P380: an operative booking clash is High (`operativeClashGroups`' `severity`).
        assertEquals("high", card.severity)
        assertTrue(state.approved.isEmpty())
        // P544 (1.159.0): the card's words and its Dismiss are the rulebook's (`operativeClashCards`).
        assertEquals("Operative booking clash", card.title)
        assertEquals("Ollie Op is booked in two places on Tue 8 Dec.", card.sentence.joinToString("") { it.text })
        assertEquals("Tue 8 Dec", card.dayText)
        assertEquals(ClashOverlap("8.5h overlap", "07:30–16:00", null), card.overlap)
        assertEquals("Approve if it's intentional and it'll be noted on the weekly report.", card.note)
        assertEquals(
            setOf(ClashBooking("b1", "C1", "One", "All day", "8.5h clashing"), ClashBooking("b2", "C2", "Two", "All day", "8.5h clashing")),
            card.bookings.toSet(),
        )
        val ask = card.dismiss!!
        assertEquals(listOf("b1|b2"), ask.keys)
        assertEquals("Operative booking clash", ask.title)
        assertTrue(ask.detail, ask.detail.startsWith("Ollie Op on Tue 8 Dec 2026: Operative booking clash.") && ask.detail.endsWith("8.5h overlap."))
    }

    /**
     * An admin with two logins on one email, the plain one written last, and one booking under each: one admin's card
     * (Medium), as on web and iOS, never none (review of #396). The overlap is on the organisation's own working day.
     */
    @Test fun anAdminWithTwoLoginsKeepsTheirClash() = runTest(timeout = 120.seconds) {
        val docs = stored + mapOf(
            "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "payrollTimePolicy" to mapOf("standardDayStart" to "08:00", "standardDayEnd" to "17:00"))),
            "users" to stored.getValue("users") + listOf(
                doc("amy", "organizationId" to "orgA", "email" to "amy@example.test", "role" to "admin", "firstName" to "Amy", "surname" to "Two", "passwordSet" to true, "updatedAt" to day("2026-01-01")),
                doc("amy2", "organizationId" to "orgA", "email" to "amy@example.test", "role" to "operative", "firstName" to "Amy", "surname" to "Two", "passwordSet" to true, "updatedAt" to day("2026-12-01")),
            ),
            "bookings" to listOf(
                doc("b1", "operativeId" to "amy", "projectId" to "job-1", "date" to day("2026-12-08"), "status" to "Confirmed", "timeSlot" to "FULL DAY"),
                doc("b2", "operativeId" to "amy2", "projectId" to "job-2", "date" to day("2026-12-08"), "status" to "Confirmed", "timeSlot" to "FULL DAY"),
            ),
        )
        val state = warnings(sources("ada", docs)).clashes("oldest", flowOf(true)).settled()
        assertTrue("got $state", state is WarningsState.Ready)
        val card = (state as WarningsState.Ready).active.single() as ClashCard
        assertEquals("manager" to "medium", card.kind to card.severity)
        assertEquals("Admin booking clash", card.title)
        assertEquals("Amy Two is booked in two places on Tue 8 Dec.", card.sentence.joinToString("") { it.text })
        assertEquals(setOf("b1", "b2"), card.bookings.map { it.id }.toSet())
        assertEquals(ClashOverlap("9h overlap", "08:00–17:00", null), card.overlap)
    }

    /** A dismissed double booking is on neither list (`isClashGroupApproved` over every resolved key). */
    @Test fun aDismissedClashIsGone() = runTest(timeout = 120.seconds) {
        val ask = ((warnings(sources("ada")).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready).active.single() as ClashCard).dismiss!!
        val docs = stored + ("warningResolutions" to ask.keys.map { doc(it, "resolutionKey" to it, "status" to "dismissed") })
        val state = warnings(sources("ada", docs)).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready
        assertTrue("got $state", state.active.isEmpty())
        assertTrue(state.approved.isEmpty())
    }

    @Test fun anApprovedClashMovesToApproved() = runTest(timeout = 120.seconds) {
        val first = (warnings(sources("ada")).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready).active.single() as ClashCard
        // The pair's stored key is the rulebook's (`clashResolutionKey`), as the approve button writes it on iOS.
        val pairKey = ((engine.call("clashResolutionKey", JsonArray(listOf(JsonObject(mapOf(
            "bookingAId" to JsonPrimitive("b1"), "bookingBId" to JsonPrimitive("b2"),
        ))))) as RuleAnswer.Value).json as JsonPrimitive).content
        val docs = stored + ("warningResolutions" to listOf(doc("r1", "resolutionKey" to pairKey, "status" to "approved")))
        val state = warnings(sources("ada", docs)).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready
        assertTrue("got $state", state.active.isEmpty())
        assertEquals(listOf(first.key), state.approved.map { it.key })
    }

    /**
     * Wave 4 slice 2: an operative's qualification rows come from the rulebook (`assignedQualificationExpiries`,
     * `qualificationExpiryRows`), sorted with the clash; an expired one dismissed in `dismissedWarnings` is gone
     * (`withoutDismissedQualificationRows`), and one resolved in `warningResolutions` is gone (`isWarningActive`).
     */
    @Test fun qualificationRowsAreListedFromTheRulebook() = runTest(timeout = 120.seconds) {
        val sam = doc("op1", "firstName" to "Sam", "lastName" to "Hill",
            "qualifications" to listOf(mapOf("id" to "cscs", "name" to "CSCS"), mapOf("id" to "ipaf", "name" to "IPAF")),
            "qualificationExpiryDates" to mapOf("cscs" to day("2026-12-05"), "ipaf" to day("2026-12-20")))
        val docs = stored + ("operatives" to listOf(sam))
        fun notices(state: WarningsState) = (state as WarningsState.Ready).active.filterIsInstance<NoticeRow>()
        val all = warnings(sources("ada", docs)).clashes("oldest", flowOf(true)).settled()
        assertTrue("got $all", all is WarningsState.Ready)
        assertEquals(listOf(
            NoticeRow("qual-op1-cscs", NoticeRow.QUALIFICATION, "2026-12-05", "Qualification expired", "Sam Hill's CSCS expired 3 days ago", severity = "low",
                rule = ruleRow("""{"id":"qual-op1-cscs","operativeId":"op1","operativeName":"Sam Hill","qualificationId":"cscs","qualificationName":"CSCS","dayKey":"2026-12-05","daysUntilExpiry":-3,"severity":"low","title":"Qualification expired","message":"Sam Hill's CSCS expired 3 days ago","dismissKey":"qual|op1|cscs|2026-12-05"}""")),
            NoticeRow("qual-op1-ipaf", NoticeRow.QUALIFICATION, "2026-12-20", "Qualification expiry", "Sam Hill's IPAF expires in 12 days", severity = "low",
                rule = ruleRow("""{"id":"qual-op1-ipaf","operativeId":"op1","operativeName":"Sam Hill","qualificationId":"ipaf","qualificationName":"IPAF","dayKey":"2026-12-20","daysUntilExpiry":12,"severity":"low","title":"Qualification expiry","message":"Sam Hill's IPAF expires in 12 days","dismissKey":"qual|op1|ipaf|2026-12-20"}""")),
        ), notices(all))
        // Oldest first: the expired row, then the clash on the 8th, then the expiry on the 20th.
        assertEquals(listOf("qual-op1-cscs", "b1|b2", "qual-op1-ipaf"), (all as WarningsState.Ready).active.map { it.key })
        // P380: the hero's figures are the rulebook's (`warningSeverityCounts`): the clash High, both expiries Low.
        assertEquals(us.projectplanner.android.rulebook.WarningSeverityCounts(high = 1, medium = 0, low = 2, total = 3), all.counts)
        assertEquals("No active warnings", all.words?.emptyTitle)

        val dismissed = docs + ("dismissedWarnings" to listOf(doc("qual|op1|cscs|2026-12-05", "operativeId" to "op1")))
        val afterDismiss = warnings(sources("ada", dismissed)).clashes("oldest", flowOf(true)).settled()
        assertEquals(listOf("qual-op1-ipaf"), notices(afterDismiss).map { it.key })

        val resolved = docs + ("warningResolutions" to listOf(doc("qual-op1-ipaf", "resolutionKey" to "qual-op1-ipaf", "status" to "dismissed")))
        val afterResolve = warnings(sources("ada", resolved)).clashes("oldest", flowOf(true)).settled()
        assertEquals(listOf("qual-op1-cscs"), notices(afterResolve).map { it.key })
    }

    /** The operative clash card carries its pairs with the rulebook's keys (`clashResolutionKey`), for Approve. */
    @Test fun aClashCardCarriesItsPairs() = runTest(timeout = 120.seconds) {
        val card = (warnings(sources("ada")).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready).active.single() as ClashCard
        assertEquals(1, card.pairs.size)
        assertEquals(setOf("b1", "b2"), setOf(card.pairs.single().bookingAId, card.pairs.single().bookingBId))
        assertEquals(null, card.ownKey)
    }

    @Test fun theReportRangesAreTheOrganisationsWeeks() = runTest(timeout = 120.seconds) {
        val state = WeeklyReportData(engine, sources("ada")).ranges().first { it !is WeeklyReportState.Loading }
        assertTrue("got $state", state is WeeklyReportState.Ready)
        val ready = state as WeeklyReportState.Ready
        assertEquals("2026-12-07" to "2026-12-13", ready.thisWeek.startDayKey to ready.thisWeek.endDayKey)
        assertEquals("2026-11-30" to "2026-12-06", ready.lastWeek.startDayKey to ready.lastWeek.endDayKey)
        assertTrue(ready.thisWeek.text.isNotBlank())
        assertTrue(ready.invoicingPeriod.startDayKey <= "2026-12-08" && ready.invoicingPeriod.endDayKey >= "2026-12-08")
        // Nothing stored: the rulebook's two default runs, in its words (`paymentRunScheduleRows`).
        assertEquals(listOf("Period 1" to "1st – 15th of each month", "Period 2" to "16th – 31st of each month"), ready.paymentRuns.map { it.label to it.text })
    }

    /** A payment run over the year end is one run, before and after midnight on 31 December, by the company's day: London, and New York five hours behind. */
    @Test fun aPaymentRunCrossesTheYearEnd() = runTest(timeout = 120.seconds) {
        suspend fun period(nowIso: String, invoicing: Map<String, Any?>, country: String = "GB"): ReportRange {
            val docs = stored + ("organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to country, "invoicing" to invoicing)))
            // Signing in gives the session the zone of its company's country (`organizationTimeZone`, as SessionRepository).
            val companyZone = checkNotNull(engine.organizationTimeZone(country)) { "no zone for $country" }
            val state = WeeklyReportData(engine, sources("ada", docs, nowIso = nowIso, zone = companyZone)).ranges().first { it !is WeeklyReportState.Loading }
            assertTrue("got $state", state is WeeklyReportState.Ready)
            return (state as WeeklyReportState.Ready).invoicingPeriod
        }
        // The 5th to the 20th, then the 21st to the 4th of the following month.
        val dates = mapOf(
            "paymentRunMode" to "date_ranges",
            "paymentRunDateRanges" to listOf(mapOf("startDay" to 5, "endDay" to 20), mapOf("startDay" to 21, "endDay" to 4)),
        )
        val overNewYear = ReportRange("2026-12-21", "2027-01-04", "21 Dec 2026 – 4 Jan 2027")
        for (now in listOf("2026-12-21T00:00:00Z", "2026-12-31T23:59:00Z", "2027-01-01T00:00:00Z", "2027-01-04T23:59:00Z")) assertEquals(now, overNewYear, period(now, dates))
        assertEquals(ReportRange("2026-12-05", "2026-12-20", "5–20 Dec"), period("2026-12-20T23:59:00Z", dates))
        assertEquals(ReportRange("2027-01-05", "2027-01-20", "5–20 Jan"), period("2027-01-05T00:00:00Z", dates))
        // New York is still on the day before until 05:00 UTC.
        for (now in listOf("2026-12-21T05:00:00Z", "2027-01-05T04:59:00Z")) assertEquals(now, overNewYear.startDayKey to overNewYear.endDayKey, period(now, dates, "US").let { it.startDayKey to it.endDayKey })
        assertEquals("2026-12-05" to "2026-12-20", period("2026-12-21T04:59:00Z", dates, "US").let { it.startDayKey to it.endDayKey })
        assertEquals("2027-01-05" to "2027-01-20", period("2027-01-05T05:00:00Z", dates, "US").let { it.startDayKey to it.endDayKey })

        val weekly = mapOf("paymentRunMode" to "recurring_timeframe", "recurringRunStartDay" to "monday", "recurringRunEndDay" to "sunday")
        val lastWeekOfTheYear = ReportRange("2026-12-28", "2027-01-03", "28 Dec 2026 – 3 Jan 2027")
        for (now in listOf("2026-12-28T00:00:00Z", "2027-01-01T00:00:00Z", "2027-01-03T23:59:00Z")) assertEquals(now, lastWeekOfTheYear, period(now, weekly))
    }

    @Test fun aSavedNumberOfDaysThatCantBeUsedSaysSo() = runTest(timeout = 120.seconds) {
        // "Set number of days" with no number saved: the scan uses 7 days and the page says why
        // (`parseWarningDetection(...).clashLookaheadDaysFallback`, as iOS `warningScanWindow`).
        val docs = stored + ("organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB",
            "warningDetection" to mapOf("clashLookaheadMode" to "numberOfDays"))))
        val state = warnings(sources("ada", docs)).clashes("oldest", flowOf(true)).settled()
        assertTrue("got $state", state is WarningsState.Ready)
        assertTrue("no notice", !(state as WarningsState.Ready).fallbackNotice.isNullOrBlank())
    }

    @Test fun aSlotWithNoTimesThatDayIsPricedWithoutATimeRange() = runTest(timeout = 120.seconds) {
        // A day that ends at 21:00 leaves no overtime window: `slotInterval` answers null, which is not "no answer".
        val policy = JsonObject(mapOf("standardDayStart" to JsonPrimitive("08:00"), "standardDayEnd" to JsonPrimitive("21:00")))
        val booking = JsonObject(mapOf("id" to JsonPrimitive("b9"), "timeSlot" to JsonPrimitive("OVERTIME")))
        val priced = sources("ada").price(booking, "2026-12-08", policy)
        assertNotNull("no engine answer", priced)
        assertEquals(null to null, priced!!.start to priced.end)
        assertTrue(priced.hoursLabel.isNotBlank())
    }

    /** A Saturday with its own window: My Schedule said 07:30 to 16:00, and Daily overview 07:30 to 13:00. Paid as before. */
    @Test fun aFullDayOnASaturdayShowsThatDaysOwnHours() = runTest(timeout = 120.seconds) {
        val policy = Json.parseToJsonElement(
            """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}""",
        ) as JsonObject
        val booking = JsonObject(mapOf("id" to JsonPrimitive("b9"), "timeSlot" to JsonPrimitive("FULL DAY")))
        val friday = sources("ada").price(booking, "2026-12-11", policy)!!
        assertEquals("07:30" to "16:00", friday.start to friday.end)
        val saturday = sources("ada").price(booking, "2026-12-12", policy)!!
        assertEquals("07:30" to "13:00", saturday.start to saturday.end)
        val asked = JsonObject(mapOf("timeSlot" to JsonPrimitive("FULL DAY"), "isBreakRemoved" to JsonPrimitive(false)))
        assertEquals(engine.payrollHoursResult(asked, "2026-12-12", policy, zone), saturday.result)
    }

    @Test fun noOrganisationDocumentIsNotAnEndlessSpinner() = runTest(timeout = 120.seconds) {
        val failed = sources("ollie", failing = setOf("organization"))
        assertEquals(MyScheduleState.RulesUnavailable, MyScheduleData(engine, failed, BankHolidays(engine, FakeNagerDate())).week("2026-12-08", flowOf(true)).first { it !is MyScheduleState.Loading })
        assertEquals(JobScheduleState.RulesUnavailable, JobScheduleData(engine, sources("ada", failing = setOf("organization")), BankHolidays(engine, FakeNagerDate())).week("job-1", "2026-12-08").first { it !is JobScheduleState.Loading })
        // The page names what failed ("Details: organisation document").
        assertEquals(WarningsState.RulesUnavailable("organisation document"), warnings(sources("ada", failing = setOf("organization"))).clashes("oldest", flowOf(true)).settled())
    }

    /** Known issue #360: nobody is "unbooked" because the bookings could not be read. Nothing is listed, and why is said. */
    @Test fun bookingsThatCantBeReadMakeNoWarnings() = runTest(timeout = 120.seconds) {
        for ((collection, why) in listOf("bookings" to WarningsNotChecked.Bookings, "managerSiteBookings" to WarningsNotChecked.ManagerSchedules)) {
            val state = warnings(sources("ada", failing = setOf(collection)), BankHolidays(engine, FakeNagerDate())).clashes("oldest", flowOf(true)).settled()
            assertTrue("got $state", state is WarningsState.Ready)
            state as WarningsState.Ready
            assertEquals(why, state.notChecked)
            assertEquals(emptyList<WarningRow>() to emptyList<ClashCard>(), state.active to state.approved)
        }
    }

    @Test fun approvalsThatCantBeReadAreNotAnEndlessSpinner() = runTest(timeout = 120.seconds) {
        val state = warnings(sources("ada", failing = setOf("warningResolutions"))).clashes("oldest", flowOf(true)).settled()
        assertEquals(WarningsState.RulesUnavailable("approvals (warningResolutions / acceptedBookingClashes read)"), state)
    }

    /**
     * Wave 8: an operative-mode account with no password a week after it was made is listed (`unverifiedOperativeRows`
     * over the readers' rows, as iOS `WarningsComputation.unverifiedRows`), undated, after the dated rows.
     */
    @Test fun anUnverifiedAccountIsListedFromTheRulebook() = runTest(timeout = 120.seconds) {
        val docs = stored +
            ("users" to stored.getValue("users") + doc("uma", "organizationId" to "orgA", "email" to "uma@example.test", "role" to "operative",
                "firstName" to "Uma", "surname" to "Un", "passwordSet" to false, "createdAt" to day("2026-12-01"))) +
            ("operatives" to listOf(doc("op-uma", "firstName" to "Uma", "lastName" to "Un", "email" to "uma@example.test", "isActive" to true)))
        val state = warnings(sources("ada", docs)).clashes("oldest", flowOf(true)).settled()
        assertTrue("got $state", state is WarningsState.Ready)
        val active = (state as WarningsState.Ready).active
        assertEquals(listOf("b1|b2", "unverified-op-uma"), active.map { it.key })
        assertEquals(
            NoticeRow("unverified-op-uma", NoticeRow.UNVERIFIED, "", "Unverified operative", "Uma Un has not verified their account", severity = "low",
                rule = ruleRow("""{"id":"unverified-op-uma","operativeId":"op-uma","operativeName":"Uma Un","email":"uma@example.test","title":"Unverified operative","message":"Uma Un has not verified their account","severity":"low"}""")),
            active.last(),
        )
    }

    /**
     * Wave 8: after the 16:00 cut-off, a job booked tomorrow with no material lines warns (`materialCutOffWarningRows`
     * over the job's lines and send records, as iOS `WarningsComputation.materialCutOffRows`). When its lines can't be
     * read the job gets no row, the page still loads (iOS `loadedProjectIds`), and the check is named as not run.
     */
    @Test fun aJobBookedTomorrowWithNoMaterialsWarnsAfterTheCutOff() = runTest(timeout = 120.seconds) {
        val docs = stored + ("bookings" to stored.getValue("bookings") +
            doc("b4", "operativeId" to "ollie", "projectId" to "job-1", "date" to day("2026-12-09"), "status" to "Confirmed", "timeSlot" to "FULL DAY"))
        val after = warnings(sources("ada", docs, nowIso = "2026-12-08T17:00:00Z")).clashes("oldest", flowOf(true)).settled()
        assertTrue("got $after", after is WarningsState.Ready)
        val row = (after as WarningsState.Ready).active.filterIsInstance<NoticeRow>().single()
        assertEquals(
            NoticeRow("materials-job-1-2026-12-09", NoticeRow.MATERIALS, "2026-12-09", "Material order not placed",
                "No materials have been ordered for C1 tomorrow's work (cut-off 16:00).", "C1 One", severity = "low",
                rule = ruleRow("""{"id":"materials-job-1-2026-12-09","resolutionKey":"materials-job-1-2026-12-09","type":"missed_material_order","severity":"low","title":"Material order not placed","projectId":"job-1","jobNumber":"C1","projectLabel":"C1 One","dayKey":"2026-12-09","unorderedCount":0,"cutOffLabel":"16:00","message":"No materials have been ordered for C1 tomorrow's work (cut-off 16:00)."}""")),
            row,
        )
        assertEquals(listOf("b1|b2", "materials-job-1-2026-12-09"), after.active.map { it.key })
        assertFalse("got $after", WarningsData.CHECK_MATERIALS in after.skipped)

        val before = warnings(sources("ada", docs)).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready
        assertTrue("got $before", before.active.none { it is NoticeRow })

        val unread = warnings(sources("ada", docs, failing = setOf("materials"), nowIso = "2026-12-08T17:00:00Z"))
            .clashes("oldest", flowOf(true)).settled()
        assertTrue("got $unread", unread is WarningsState.Ready)
        assertTrue("got $unread", (unread as WarningsState.Ready).active.none { it is NoticeRow })
        assertEquals(1, unread.skipped.count { it == WarningsData.CHECK_MATERIALS })
    }

    /**
     * Rulebook 1.143.0 (known issue #108): the unbooked-labour rows from the stored documents, through the readers,
     * `unbookedScanDays`, `rosterPeople`, `unbookedLabourInputFromRecords` and `unbookedLabourRows`. The expected keys
     * are what node answered from the packed 1.143.0 and 1.148.0 scripts (the same) for the same people, bookings and window (Tuesday 8 to
     * Monday 14 December, weekends off): Ollie is booked on Tuesday, his cancelled Thursday booking takes no day, and Mia
     * is in the office on Wednesday.
     */
    @Test fun unbookedPeopleAreListedFromTheRulebook() = runTest(timeout = 120.seconds) {
        val state = warnings(sources("ada"), BankHolidays(engine, FakeNagerDate())).clashes("oldest", flowOf(true)).settled()
        assertTrue("got $state", state is WarningsState.Ready)
        val ready = state as WarningsState.Ready
        assertTrue("skipped ${ready.skipped}", WarningsData.CHECK_UNBOOKED !in ready.skipped)
        val unbooked = ready.active.filterIsInstance<NoticeRow>().filter { it.kind == NoticeRow.UNBOOKED }
        assertEquals(
            listOf(
                "unbooked-2026-12-08-ada", "unbooked-2026-12-08-mia", "unbooked-2026-12-09-ada", "unbooked-2026-12-09-ollie",
                "unbooked-2026-12-10-ada", "unbooked-2026-12-10-mia", "unbooked-2026-12-10-ollie", "unbooked-2026-12-11-ada",
                "unbooked-2026-12-11-mia", "unbooked-2026-12-11-ollie", "unbooked-2026-12-14-ada", "unbooked-2026-12-14-mia",
                "unbooked-2026-12-14-ollie",
            ).sorted(),
            unbooked.map { it.key }.sorted(),
        )
        // Each row is the rulebook's: its words, its day and High.
        assertTrue(unbooked.all { it.message.isNotBlank() && it.title.isEmpty() && it.severity == "high" && it.key.startsWith("unbooked-${it.dayKey}-") })
        // The clash is still there, and the figures count every row (`warningSeverityCounts`).
        assertTrue(ready.active.any { it is ClashCard })
        // Annual leave ran too (no leave in this world: no rows, never skipped).
        assertTrue("skipped ${ready.skipped}", WarningsData.CHECK_ANNUAL_LEAVE !in ready.skipped)
        // A dismissed row is gone (`isWarningActive`).
        val docs = stored + ("warningResolutions" to listOf(doc("r1", "resolutionKey" to "unbooked-2026-12-09-ollie", "status" to "dismissed")))
        val after = warnings(sources("ada", docs), BankHolidays(engine, FakeNagerDate())).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready
        assertTrue(after.active.none { it.key == "unbooked-2026-12-09-ollie" })
        assertTrue(after.active.any { it.key == "unbooked-2026-12-10-ollie" })
    }

    /** The page's cards with the real rulebook: each unbooked day is one card that dismisses everyone on it (P63 / P64). */
    @Test fun theCardsAndTheirDismissAreTheRulebooks() = runTest(timeout = 120.seconds) {
        val ready = warnings(sources("ada"), BankHolidays(engine, FakeNagerDate())).clashes("oldest", flowOf(true), cards = true).settled() as WarningsState.Ready
        val rows = ready.active.filterIsInstance<NoticeRow>()
        assertTrue("no rows", rows.any { it.kind == NoticeRow.UNBOOKED })
        // Every row but a clash has its card; a clash brings its own.
        assertEquals(rows.map { it.key }.toSet(), ready.cards.byRow.keys)
        assertEquals(listOf("b1|b2"), ready.active.filterIsInstance<ClashCard>().single().dismiss!!.keys)
        assertEquals("Dismiss", ready.cards.copy!!.button)
        val wednesday = rows.filter { it.kind == NoticeRow.UNBOOKED && it.dayKey == "2026-12-10" }.map { it.key }.toSet()
        val card = ready.cards.byRow.getValue(wednesday.first())
        assertEquals("Unbooked labour", card.title)
        assertEquals("high", card.severity)
        assertEquals("${wednesday.size} people are not booked on 10 December 2026.", card.sentence.joinToString("") { it.text })
        assertEquals(wednesday.size, card.people.size)
        assertEquals(wednesday, (card.dismiss as NoticeDismiss.Ask).keys.toSet())
        assertEquals(wednesday, card.rowKeys.toSet())
        // Home only counts: it does not ask for the cards.
        val counted = warnings(sources("ada"), BankHolidays(engine, FakeNagerDate())).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready
        assertEquals(NoticeCards(), counted.cards)
    }

    /** Without the bank holidays or the leave the check can't run: it is named, never an empty list or a 0. */
    @Test fun unbookedLabourThatCantBeCheckedIsNamedNeverNone() = runTest(timeout = 120.seconds) {
        val noHolidays = warnings(sources("ada")).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready
        assertTrue("skipped ${noHolidays.skipped}", WarningsData.CHECK_UNBOOKED in noHolidays.skipped)
        assertTrue("skipped ${noHolidays.skipped}", WarningsData.CHECK_ANNUAL_LEAVE in noHolidays.skipped)
        assertTrue(noHolidays.active.none { it is NoticeRow && it.kind == NoticeRow.UNBOOKED })
        val noLeave = warnings(sources("ada", failing = setOf("holidayBookings")), BankHolidays(engine, FakeNagerDate()))
            .clashes("oldest", flowOf(true)).settled() as WarningsState.Ready
        assertTrue("skipped ${noLeave.skipped}", WarningsData.CHECK_UNBOOKED in noLeave.skipped)
        assertTrue("skipped ${noLeave.skipped}", WarningsData.CHECK_ANNUAL_LEAVE in noLeave.skipped)
        assertTrue(noLeave.active.none { it is NoticeRow && (it.kind == NoticeRow.UNBOOKED || it.kind == NoticeRow.LEAVE) })
        // The other families still stand.
        assertTrue(noLeave.active.any { it is ClashCard })
    }

    /**
     * Known issues #108 / #394 (1.148.0 `leaveCoverageRowsForDays`, P166): Ollie is booked on two jobs during full-day
     * leave, and Mia is at the office on AM leave stored under her second login (same email). With the roster folded
     * (`rosterPeople`) Mia's leave is hers: "Booked during annual leave". Without the fold node gives
     * `leave-cover-2026-12-09-mia-2-h2`, a false "Half-day unbooked", and no clash for Mia.
     */
    /**
     * Review of #382, M1: in "Full week" mode the leave rows cover Monday to Friday (`coverageWindow`, as web and the
     * iPhone). Ollie is booked on Saturday 12 December while on leave; node lists that clash over the clash window
     * without booked days (to Sunday 13th) and not over the coverage window.
     */
    @Test fun inFullWeekModeLeaveOnABookedSaturdayIsNotListed() = runTest(timeout = 120.seconds) {
        val docs = stored + ("organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB",
            "warningDetection" to mapOf("clashLookaheadMode" to "endOfWorkingWeek")))) +
            ("bookings" to stored.getValue("bookings") + doc("b4", "operativeId" to "ollie", "projectId" to "job-1", "date" to day("2026-12-12"), "status" to "Confirmed", "timeSlot" to "FULL DAY")) +
            ("holidayBookings" to listOf(
                doc("h1", "userId" to "ollie", "status" to "Approved", "timeSlot" to "FULL DAY", "startDate" to day("2026-12-08"), "endDate" to day("2026-12-08")),
                doc("h3", "userId" to "ollie", "status" to "Approved", "timeSlot" to "FULL DAY", "startDate" to day("2026-12-12"), "endDate" to day("2026-12-12")),
            ))
        val ready = warnings(sources("ada", docs), BankHolidays(engine, FakeNagerDate())).clashes("oldest", flowOf(true)).settled() as WarningsState.Ready
        assertTrue("skipped ${ready.skipped}", WarningsData.CHECK_ANNUAL_LEAVE !in ready.skipped)
        val onLeave = ready.active.filterIsInstance<NoticeRow>().filter { it.kind == NoticeRow.LEAVE }.map { it.key }
        assertEquals(listOf("leave-clash-2026-12-08-ollie-h1"), onLeave)
    }

    @Test fun annualLeaveRowsAreTheRulebooksWithTheRosterFolded() = runTest(timeout = 120.seconds) {
        val docs = stored + ("users" to stored.getValue("users") + doc("mia-2", "organizationId" to "orgA", "email" to "Mia@example.test", "role" to "manager",
            "firstName" to "Mia", "surname" to "Manager", "passwordSet" to true)) + ("holidayBookings" to listOf(
            doc("h1", "userId" to "ollie", "status" to "Approved", "timeSlot" to "FULL DAY", "startDate" to day("2026-12-08"), "endDate" to day("2026-12-08")),
            doc("h2", "userId" to "mia-2", "status" to "Approved", "timeSlot" to "AM", "startDate" to day("2026-12-09"), "endDate" to day("2026-12-09")),
        ))
        val ready = warnings(sources("ada", docs), BankHolidays(engine, FakeNagerDate())).clashes("oldest", flowOf(true))
            .settled() as WarningsState.Ready
        assertTrue("skipped ${ready.skipped}", WarningsData.CHECK_ANNUAL_LEAVE !in ready.skipped)
        val onLeave = ready.active.filterIsInstance<NoticeRow>().filter { it.kind == NoticeRow.LEAVE }
        assertEquals(listOf("leave-clash-2026-12-08-ollie-h1", "leave-clash-2026-12-09-mia-h2"), onLeave.map { it.key }.sorted())
        val mia = onLeave.single { it.key == "leave-clash-2026-12-09-mia-h2" }
        assertEquals("Booked during annual leave", mia.title)
        assertEquals("Mia Manager is booked Office 07:30–16:00 on Wednesday 9 December while on AM annual leave (07:30–11:45).", mia.message)
        assertEquals("high", mia.severity)
        // A dismissed row is gone (`isWarningActive`).
        val dismissedDocs = docs + ("warningResolutions" to listOf(doc("r1", "resolutionKey" to "leave-clash-2026-12-08-ollie-h1", "status" to "dismissed")))
        val after = warnings(sources("ada", dismissedDocs), BankHolidays(engine, FakeNagerDate())).clashes("oldest", flowOf(true))
            .settled() as WarningsState.Ready
        assertTrue(after.active.none { it.key == "leave-clash-2026-12-08-ollie-h1" })
        assertTrue(after.active.any { it.key == "leave-clash-2026-12-09-mia-h2" })
    }
}
