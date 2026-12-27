package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * My Schedule while the booking download is still moving back to the week shown (reviews of #398): the download starts at
 * today, so on a Thursday the week holds Thursday to Sunday only until the server answers the new one, whose first rows
 * are the ones this phone has saved. No calendar file, and no "No bookings this week to add.", is made from them.
 *
 * Plumbing only: [Listener] gives what each test says a download has answered so far, and the rulebook's answers are
 * stand-ins in the shapes the packed rulebook gives. The canned zone is UTC. The real rulebook runs the midweek case on
 * the emulator (`ScheduleDataTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyScheduleBookingsCoverTest {
    /** Thursday. */
    private val now = Instant.parse("2026-12-24T09:00:00Z").toEpochMilli()
    private val session = Session("u1", "ann@example.test", "org-1", "TEST", "UTC", "operative", obj("id" to "u1"), obj("role" to "operative"))

    private val monday = StoredDocument("mon", obj("operativeId" to "u1", "date" to "2026-12-21", "projectId" to "job-1"))
    private val friday = StoredDocument("fri", obj("operativeId" to "u1", "date" to "2026-12-25", "projectId" to "job-1"))

    private class Engine : RulebookEngine {
        val missing = mutableSetOf<String>()
        /** The person reads only the jobs somebody names, as an operative; otherwise every job. */
        var namedJobs = false
        /** The pay rule's answers given to each `dayOvertimeIncludedText` call, one call a day. */
        val overtimeAsked = mutableListOf<List<JsonElement>>()
        /** Every trip to the engine: the functions it carried. */
        val trips = mutableListOf<List<String>>()
        /** What one test needs beside the answers below, or in their place. */
        val extra = mutableMapOf<String, (JsonArray) -> JsonElement>()
        fun tripsWith(function: String) = synchronized(trips) { trips.count { function in it } }
        /** Where each function was asked from: the dispatcher of whoever asked. */
        val askedOn = mutableMapOf<String, MutableSet<ContinuationInterceptor?>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.also { asked ->
            val on = currentCoroutineContext()[ContinuationInterceptor]
            // Home's scan asks from a thread of its own.
            synchronized(trips) {
                trips += asked.map(RuleCall::function)
                asked.forEach { askedOn.getOrPut(it.function) { mutableSetOf() } += on }
            }
        }.map { c ->
            if (c.function in missing) RuleAnswer.NoAnswer("turned off: ${c.function}")
            else (extra[c.function]?.invoke(c.args) ?: answer(c.function, c.args))?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: ${c.function}").also { println(it) }
        }

        private fun day(e: JsonElement) = LocalDate.parse((e as JsonPrimitive).content)

        fun week(a: JsonArray): JsonElement = answer("organizationWeekDayKeys", a)!!

        private fun answer(function: String, a: JsonArray): JsonElement? = when (function) {
            // Days, in UTC.
            "dayKeyInOrganizationZone" -> JsonPrimitive((a[0] as JsonPrimitive).content.take(10))
            "addCalendarDayKeys" -> JsonPrimitive(day(a[0]).plusDays((a[1] as JsonPrimitive).content.toLong()).toString())
            "organizationDayStartMs" -> JsonPrimitive(startMs(day(a[0]).toString()))
            "organizationWeekDayKeys" -> {
                val first = day(a[0]).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val keys = (0L..6L).map { first.plusDays(it).toString() }
                obj("startDayKey" to keys.first(), "endDayKey" to keys.last(), "dayKeys" to keys)
            }
            // The packed rule's shape: restart earlier when a needed day is before what is loaded.
            "bookingLoadStart" -> {
                val ask = a[0].jsonObject
                val loaded = ask.text("loadedFromDayKey")
                val earliest = ask.getValue("neededDayKeys").jsonArray.minOf { (it as JsonPrimitive).content }
                val reload = loaded != null && earliest < loaded
                obj("startDayKey" to if (loaded == null || reload) earliest else loaded, "reload" to reload)
            }
            // The person and what they may read.
            "parseUserDocument", "parseOperativeDocument", "parseManagerDocument" -> JsonObject(a[1].jsonObject + ("id" to a[0]))
            "taskViewerRole" -> obj("isOperativeMode" to true)
            "effectivePermissions" -> obj("projects" to true, "smallWorks" to true)
            "personIdSet", "bookingIdsForAccount", "ownReadIdsForAccount" -> json(listOf("u1"))
            "formerLoginReadIds" -> JsonArray(emptyList())
            "securitySwitchOn", "operativeOwnLeaveEnabled", "isLegacyPlaceholderDocumentId" -> JsonPrimitive(false)
            "bookingQueryPlan" -> obj("queries" to listOf(obj("collection" to "bookings", "kind" to "all"), obj("collection" to "managerSiteBookings", "kind" to "all")))
            "jobQueryPlan" -> if (namedJobs) a[1].jsonObject.getValue("documentIds").jsonArray.let { ids ->
                obj("queries" to if (ids.isEmpty()) emptyList<Any>() else listOf("projects", "smallWorks").map { obj("collection" to it, "kind" to "documents", "ids" to ids) })
            } else obj("queries" to listOf(obj("collection" to "projects", "kind" to "all"), obj("collection" to "smallWorks", "kind" to "all")))
            "jobReadIds" -> a[1].jsonObject.let { held ->
                json((held.getValue("bookings").jsonArray.mapNotNull { it.jsonObject.text("projectId") } + held.getValue("managerSiteBookings").jsonArray.mapNotNull { it.jsonObject.text("locationId") })
                    .distinct().sorted())
            }
            "liveCollection" -> obj("path" to "organizations/{orgId}/tasks")
            "DEADLINE_ASSIGNMENTS_DOCUMENT_ID" -> JsonPrimitive("deadlineAssignments")
            "deadlineAssignedProjectIds" -> json(emptyList<Any>())
            "leaveQueryPlan" -> obj("readsEveryLeave" to true, "queries" to listOf(obj("collection" to "holidayBookings", "kind" to "all")))
            "parseBookingDocument" -> {
                val data = a[1].jsonObject
                obj("ok" to true, "booking" to JsonObject(data.filterKeys { it == "workStartTime" } + obj(
                    "id" to a[0], "operativeId" to data["operativeId"], "projectId" to data["projectId"], "dateMs" to startMs(data.text("date")!!),
                    "timeSlot" to "FULL DAY", "status" to "Confirmed",
                )))
            }
            "parseManagerSiteBookingDocument" -> {
                val data = a[1].jsonObject
                // As the packed reader: a job's booking that names no collection is given its place's.
                val kind = data.text("jobCollection") ?: if (data.text("locationType") == "small_work") "smallWorks" else "projects"
                obj("ok" to true, "booking" to JsonObject(data + obj("id" to a[0], "dateMs" to startMs(data.text("date")!!), "timeSlot" to "FULL DAY", "jobCollection" to kind)))
            }
            "parseJobDocument" -> JsonObject(a[1].jsonObject + obj("id" to a[0], "collection" to a[2].jsonObject["kind"]))
            "workDocuments" -> cannedWorkDocuments.second(a)
            "parseHolidayDocuments", "leaveRecordsForAccount" -> json(emptyList<Any>())
            "warningResolutionRecords", "resolvedWarningKeys", "approvedWarningKeys" -> json(emptyList<Any>())
            // The week's rows.
            "dailyOverviewSettings" -> obj("payrollPolicy" to obj("standardDayStart" to "07:30"), "payrollPolicyState" to obj("current" to obj("standardDayStart" to "07:30")))
            "bookingOccupiesDay" -> JsonPrimitive(true)
            "normalizeDocumentId" -> a[0]
            "bookingJobId" -> a[0].jsonObject.let { b -> json(b.text(if (b.text("collection") == "managerSiteBookings") "locationId" else "projectId")) }
            "payrollMultipliedHours", "slotInterval" -> JsonNull
            "bookingStandardDayOn" -> a[0]
            // Carries its booking's start, so a test can tell whose answer goes where.
            "payrollHoursResult" -> obj("totalPaidHours" to 8, "from" to a[0].jsonObject.getValue("booking").jsonObject["workStartTime"])
            "bookingHoursLabel" -> obj("label" to "8h")
            "leaveDayKind" -> obj("kind" to "none", "recordId" to null)
            // "Total hours".
            "personDayHours" -> obj("existingHours" to 8)
            "customHoursPrefillForDays" -> obj("kind" to "weekday", "start" to "07:30", "end" to "16:00")
            "weekdayPaidHours" -> JsonPrimitive(8)
            "unpaidBreakAppliesOnDay" -> JsonPrimitive(false)
            "payrollBreakOnDay" -> JsonNull
            // Which bookings it was given, in place of the words.
            "dayOvertimeIncludedText" -> {
                overtimeAsked.add(a[0].jsonArray)
                JsonPrimitive(a[0].jsonArray.map { it.jsonObject.text("from") ?: "no times stored" }.sorted().joinToString())
            }
            "formatOverviewHours", "formatClockMinutes" -> JsonPrimitive("8")
            "parseCompanyDetails" -> obj("bankHolidayRegionId" to "GB")
            "bankHolidayNagerCountry" -> JsonPrimitive("GB")
            "bankHolidaysForRegion" -> json(emptyList<Any>())
            // Clash markers (two bookings): none here.
            "rosterPeople" -> obj("people" to emptyList<Any>(), "userIdAliases" to obj())
            "warningScopeFor" -> obj("kind" to "all")
            "canViewStaffWarnings" -> JsonPrimitive(false)
            "parseWarningDetection", "parseInvoicing" -> obj()
            "clashScanDays" -> obj("dayKeys" to emptyList<Any>())
            "clashManagerIds", "myScheduleClashMarkers" -> json(emptyList<Any>())
            // The calendar: stand-ins that say which bookings they were given.
            "scheduleCalendarEvents" -> obj("events" to a[0].jsonObject.getValue("labour").jsonArray.map { obj("id" to it.jsonObject["id"]) }, "leftOutMessage" to "")
            "scheduleCalendarName" -> JsonPrimitive("My Schedule")
            "scheduleCalendarIcs" -> JsonPrimitive(a[0].jsonObject.getValue("events").jsonArray.joinToString(",") { it.jsonObject.text("id")!! })
            "scheduleCalendarFileName" -> JsonPrimitive("week.ics")
            "SCHEDULE_CALENDAR_COPY" -> obj("button" to "Add this week to Calendar", "noBookings" to "No bookings this week to add.")
            else -> null
        }
    }

    /** What each booking download, by the day it starts at, has answered so far. Nothing yet: no rows. */
    private inner class Listener : PlannedListener {
        override val retryAsks = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val labour = MutableStateFlow(mapOf("2026-12-24" to server(friday)))
        val managers = MutableStateFlow<Map<String, PlannedRows>?>(null)
        val firms = MutableStateFlow(server())
        /** The jobs stored in `projects` and in `smallWorks`. */
        val jobs = MutableStateFlow(emptyMap<String, List<StoredDocument>>())
        /** Only an operative's jobs ask for these. Null: they have said nothing yet. */
        val tasks = MutableStateFlow<PlannedRows?>(null)
        val deadlines = MutableStateFlow<PlannedRows?>(null)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val from = dateFromMs?.let { Instant.ofEpochMilli(it).toString().take(10) }
            // No query: a collection the person's plan does not read.
            return when (queries.singleOrNull()?.collection) {
                "tasks" -> tasks.filterNotNull()
                "bookings" -> labour.map { it[from] }.filterNotNull()
                "managerSiteBookings" -> managers.map { all -> if (all == null) server() else all[from] }.filterNotNull()
                "subcontractorBookings" -> firms
                "projects", "smallWorks" -> jobs.map { server(*it[queries.single().collection].orEmpty().toTypedArray()) }
                else -> flowOf(server())
            }
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(listOf(StoredDocument("u1", obj("role" to "operative"))), false, 0))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(PlannedRows(listOf(StoredDocument("org-1", obj("name" to "TEST"))), false, 0))
        override fun listenDocument(path: String): Flow<PlannedRows> =
            if (path.endsWith("/deadlineAssignments")) deadlines.filterNotNull() else flowOf(PlannedRows(emptyList(), false, 0))
    }

    private inner class Rig(private val test: TestScope, buildsOn: CoroutineContext = EmptyCoroutineContext) {
        val engine = Engine()
        val listener = Listener()
        val needed = MutableStateFlow<List<String>>(emptyList())
        private val org = OrganizationData(engine, listener, session, flowOf(null), needed, test.backgroundScope, nowMs = { now })
        private val sources = ScheduleSources(engine, org, listener, session, test.backgroundScope, nowMs = { now })
        val schedule = MyScheduleData(engine, sources, BankHolidays(engine, NoHolidays), buildsOn)
        /** A job's Scheduling page. */
        val jobSchedule = JobScheduleData(engine, sources, BankHolidays(engine, NoHolidays), buildsOn)
        val home = HomeOverviewData(engine, org, listener, session, test.backgroundScope, { now }, watchHolidays = { _, _ -> flowOf(BankHolidayYears()) }, online = flowOf(true), buildsOn = buildsOn)
        var shown: MyScheduleState = MyScheduleState.Loading

        val online = MutableStateFlow(true)

        fun show(dayKey: String) {
            test.backgroundScope.launch { schedule.week(dayKey, online).collect { shown = it } }
            test.runCurrent()
        }

        val ready get() = shown as MyScheduleState.Ready
        val bookings get() = ready.days.flatMap { it.onSite }.map { it.booking.text("id") }
        suspend fun file() = weekCalendar(engine, ready, "TEST", "UTC", now)
    }

    private object NoHolidays : NagerDateSource {
        override suspend fun publicHolidays(year: Int, country: String): JsonArray? = JsonArray(emptyList())
    }

    /** The week of Thursday 24 December, whose download now starts on Sunday 20th; [first] is what that has given so far. */
    private fun TestScope.midweek(first: PlannedRows? = null) = Rig(this).apply {
        show("2026-12-24")
        needed.value = listOf("2026-12-20", "2026-12-21")
        first?.let { listener.labour.value += "2026-12-20" to it }
        runCurrent()
    }

    private fun TestScope.answer(rig: Rig, rows: PlannedRows, from: String = "2026-12-20") {
        rig.listener.labour.value += from to rows
        runCurrent()
    }

    /** Known issue #1602: a manager reads everybody's bookings, and My Schedule still holds their own alone, note and all. */
    @Test fun somebodyElsesNoteIsNeverOnAManagersOwnSchedule() = runTest {
        val rig = Rig(this)
        rig.engine.extra["taskViewerRole"] = { obj("isManager" to true) }
        rig.engine.extra["parseBookingDocument"] = { a ->
            val data = a[1].jsonObject
            obj("ok" to true, "booking" to obj("id" to a[0], "operativeId" to data["operativeId"], "projectId" to data["projectId"], "dateMs" to startMs(data.text("date")!!),
                "timeSlot" to "FULL DAY", "status" to "Confirmed", "notes" to data["notes"]))
        }
        fun note(id: String, person: String, words: String) = StoredDocument(id, obj("operativeId" to person, "date" to "2026-12-25", "projectId" to "job-1", "notes" to words))
        rig.listener.labour.value = mapOf("2026-12-24" to server(note("mine", "u1", "Bring keys"), note("theirs", "u2", "Ring Pat")))
        rig.show("2026-12-24")
        assertEquals(listOf("mine" to "Bring keys"), rig.ready.days.flatMap { it.onSite }.map { it.booking.text("id") to it.booking.text("notes") })
    }

    @Test fun aDownloadThatStartsMidweekMakesNoFileUntilTheWholeWeekHasArrived() = runTest {
        val rig = Rig(this)
        rig.show("2026-12-24")
        // The page is up with what the download from Thursday holds: Monday's booking is missing.
        assertEquals(listOf("fri"), rig.bookings)
        assertEquals(WeekBookings.Loading, rig.ready.bookings)
        assertNull("no file without Monday", rig.file())

        // My Schedule asks for its week and the day before it; nothing has come back yet.
        rig.needed.value = listOf("2026-12-20", "2026-12-21")
        runCurrent()
        assertEquals(WeekBookings.Loading, rig.ready.bookings)

        answer(rig, server(monday, friday))
        assertEquals(listOf("mon", "fri"), rig.bookings)
        assertEquals(WeekBookings.Arrived, rig.ready.bookings)
        assertEquals(WeekCalendar.File("week.ics", "mon,fri", "", mayBeMissing = false), rig.file())
    }

    /** An operative's week needs the jobs of its bookings only: it never waits for the tasks or the deadlines (known issue #11). */
    @Test fun anOperativesWeekShowsWhileTheirTasksAreSilent() = runTest {
        val rig = Rig(this)
        rig.engine.namedJobs = true
        rig.listener.jobs.value = mapOf("projects" to listOf(job("job-1", "project")))
        rig.show("2026-12-24")
        assertEquals(listOf("fri"), rig.bookings)
        assertEquals("with its job", setOf("Kept by project"), rig.ready.places.values.toSet())
        assertEquals("its bookings are the server's: not \"Last updated\"", false, rig.ready.fromCache)
    }

    /** A task list that could not be read says nothing of the week's bookings either; a booking list that failed does. */
    @Test fun aTaskListThatFailedDoesNotMakeTheWeekOutOfDate() = runTest {
        val rig = Rig(this)
        rig.engine.namedJobs = true
        rig.listener.tasks.value = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        rig.listener.deadlines.value = server()
        rig.show("2026-12-24")
        assertEquals(listOf("fri"), rig.bookings)
        assertEquals("not \"offline\"", 0, rig.ready.failedSources)
        assertEquals(false, rig.ready.fromCache)
        answer(rig, PlannedRows(listOf(friday), fromCache = true, failedSources = 1), from = "2026-12-24")
        assertEquals("the bookings", 1, rig.ready.failedSources)
    }

    /** A job's Scheduling: "not found" only once the tasks and the deadlines, which may name the job, have answered. */
    @Test fun aJobsScheduleWaitsForTheListsThatNameAnOperativesJobs() = runTest {
        val rig = Rig(this)
        rig.engine.namedJobs = true
        val shown = mutableListOf<JobScheduleState>()
        backgroundScope.launch { rig.jobSchedule.week("job-2", "2026-12-24", "projects").collect { shown += it } }
        runCurrent()
        assertEquals("neither has answered", listOf<JobScheduleState>(JobScheduleState.Loading), shown)
        rig.listener.tasks.value = server()
        runCurrent()
        assertEquals("the deadlines have not", listOf<JobScheduleState>(JobScheduleState.Loading), shown)
        rig.listener.deadlines.value = server()
        runCurrent()
        assertEquals("nobody names it", listOf(JobScheduleState.Loading, JobScheduleState.NotFound), shown)
    }

    /** Row 1784. The firms' bookings failed: the week shows, and says so in place of "no firm". Before, they were just not there. */
    @Test fun aJobsScheduleSaysThatTheFirmsBookingsWereNotRead() = runTest {
        val rig = Rig(this)
        rig.engine.extra += mapOf<String, (JsonArray) -> JsonElement>(
            "bookingQueryPlan" to { obj("queries" to listOf("bookings", "managerSiteBookings", "subcontractorBookings").map { obj("collection" to it, "kind" to "all") }) },
            "organizationWeek" to { a -> rig.engine.week(a) },
            "jobScheduleDayList" to { json(emptyList<Any>()) }, "JOB_SCHEDULE_LEGEND" to { json(emptyList<Any>()) }, "isWeekendDayKey" to { JsonPrimitive(false) },
        )
        rig.listener.labour.value = mapOf("2026-12-24" to server())
        rig.listener.jobs.value = mapOf("projects" to listOf(job("job-1", "project")))
        var shown: JobScheduleState = JobScheduleState.Loading
        backgroundScope.launch { rig.jobSchedule.week("job-1", "2026-12-24", "projects").collect { shown = it } }
        fun said(): NotRead? { runCurrent(); return (shown as JobScheduleState.Ready).subcontractorsUnread }
        assertNull("the server says there are none", said())
        rig.listener.firms.value = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        assertEquals(NotRead.FAILED, said())
        assertNull("the people's were read", (shown as JobScheduleState.Ready).peopleUnread)
        rig.listener.firms.value = saved()
        assertEquals(NotRead.WAITING, said())
    }

    /** The deadlines could not be read, so the job may be one of theirs: not "not found". */
    @Test fun aJobsScheduleIsNotMissingWhenAListThatMayNameItFailed() = runTest {
        val rig = Rig(this)
        rig.engine.namedJobs = true
        val shown = mutableListOf<JobScheduleState>()
        backgroundScope.launch { rig.jobSchedule.week("job-2", "2026-12-24", "projects").collect { shown += it } }
        rig.listener.tasks.value = server()
        rig.listener.deadlines.value = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        runCurrent()
        assertEquals(listOf(JobScheduleState.Loading, JobScheduleState.Unread(NotRead.FAILED)), shown)
    }

    /** Known issue #1678: "No bookings for this day." of bookings nobody had read. */
    @Test fun bookingsThatWereNotReadAreNamed() = runTest {
        val rig = midweek(first = saved())
        assertEquals(NotRead.WAITING, rig.ready.bookingsUnread)
        answer(rig, server())
        assertNull("the server says there are none", rig.ready.bookingsUnread)
    }

    /** Firestore gives the phone's saved rows first, even online: the new download is there, Monday is not. */
    @Test fun thePhonesSavedRowsAreNotTheServersAnswer() = runTest {
        val rig = midweek(first = saved(friday))
        assertEquals(listOf("fri"), rig.bookings)
        assertEquals(WeekBookings.Loading, rig.ready.bookings)
        assertNull("no part week", rig.file())

        answer(rig, server(monday, friday))
        assertEquals("mon,fri", (rig.file() as WeekCalendar.File).text)
    }

    @Test fun anEmptySavedAnswerIsNotAnEmptyWeek() = runTest {
        val rig = Rig(this)
        rig.show("2026-12-16")
        rig.needed.value = listOf("2026-12-13")
        answer(rig, saved(), from = "2026-12-13")
        assertEquals(emptyList<String>(), rig.bookings)
        assertEquals(WeekBookings.Loading, rig.ready.bookings)
        assertNull("not \"No bookings this week to add.\" yet", rig.file())

        answer(rig, server(), from = "2026-12-13")
        assertEquals(WeekCalendar.Empty("No bookings this week to add."), rig.file())
    }

    /** Both lists: a manager's own schedule bookings are in the file too. */
    @Test fun theManagerScheduleHasToAnswerAsWell() = runTest {
        val rig = midweek(first = server(monday, friday))
        rig.listener.managers.value = mapOf("2026-12-20" to saved())
        runCurrent()
        assertEquals(WeekBookings.Loading, rig.ready.bookings)
        rig.listener.managers.value = mapOf("2026-12-20" to server())
        runCurrent()
        assertEquals(WeekBookings.Arrived, rig.ready.bookings)
    }

    @Test fun offlineItDoesNotWaitAndSaysSomeMayBeMissing() = runTest {
        val rig = midweek(first = saved(friday))
        rig.online.value = false
        runCurrent()
        assertEquals(WeekBookings.MayBeMissing, rig.ready.bookings)
        assertEquals(WeekCalendar.File("week.ics", "fri", "", mayBeMissing = true), rig.file())

        answer(rig, saved())
        assertEquals("never \"No bookings\"", WeekCalendar.NoneYet(""), rig.file())

        rig.online.value = true
        answer(rig, server(monday, friday))
        assertEquals(WeekBookings.Arrived, rig.ready.bookings)
    }

    @Test fun afterTenSecondsItStopsWaiting() = runTest {
        val rig = midweek(first = saved(friday))
        advanceTimeBy(WarningsData.WAIT_FOR_SERVER_MS - 1)
        runCurrent()
        assertEquals(WeekBookings.Loading, rig.ready.bookings)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(WeekBookings.MayBeMissing, rig.ready.bookings)
        assertEquals(true, (rig.file() as WeekCalendar.File).mayBeMissing)

        answer(rig, server(monday, friday))
        assertEquals("a late answer still counts", WeekBookings.Arrived, rig.ready.bookings)
    }

    /** Not even a saved answer: the button comes back all the same. */
    @Test fun afterTenSecondsWithNothingAtAllItStopsWaitingToo() = runTest {
        val rig = midweek()
        advanceTimeBy(WarningsData.WAIT_FOR_SERVER_MS)
        runCurrent()
        assertEquals(WeekBookings.MayBeMissing, rig.ready.bookings)
    }

    @Test fun aFailedReadWithNoRowsIsNotAnEmptyWeek() = runTest {
        val rig = midweek(first = PlannedRows(emptyList(), fromCache = true, failedSources = 1, serverAnswered = true))
        assertEquals("it has failed: no waiting", WeekBookings.MayBeMissing, rig.ready.bookings)
        assertEquals(WeekCalendar.NoneYet(""), rig.file())
    }

    /** This phone's own unsent change marks the rows as saved ones, but the server has answered. */
    @Test fun anUnsentChangeOfOnesOwnDoesNotHoldTheWeekBack() = runTest {
        val rig = midweek(first = PlannedRows(listOf(monday, friday), fromCache = true, failedSources = 0, pendingWrites = true, serverAnswered = true))
        assertEquals(WeekBookings.Arrived, rig.ready.bookings)
    }

    /** No answer for moving the download back: nothing is made, and asking again works. */
    @Test fun noAnswerForTheEarlierDownloadIsNoFileUntilAskedAgain() = runTest {
        val rig = Rig(this)
        rig.show("2026-12-24")
        rig.listener.labour.value += "2026-12-20" to server(monday, friday)
        rig.engine.missing += "bookingLoadStart"
        rig.needed.value = listOf("2026-12-20")
        runCurrent()
        assertEquals(WeekBookings.RulesUnavailable, rig.ready.bookings)
        assertNull(rig.file())

        rig.engine.missing.clear()
        rig.schedule.retryDownload()
        runCurrent()
        assertEquals("mon,fri", (rig.file() as WeekCalendar.File).text)
    }

    /** Offline Firestore answers from the phone with no failed read: the page says "Last updated" from this. */
    @Test fun rowsFromThePhoneAloneAreMarked() = runTest {
        val rig = Rig(this)
        rig.listener.labour.value = mapOf("2026-12-24" to saved(friday))
        rig.show("2026-12-24")
        assertEquals(true, rig.ready.fromCache)
        assertEquals(0, rig.ready.failedSources)
    }

    // MARK: - Who may change a booking on a job stored in both lists (known issue #842)

    private fun job(id: String, manager: String) = StoredDocument(id, obj("jobNumber" to "", "siteName" to "Kept by $manager", "managerIds" to listOf(manager)))
    private fun labour(id: String, jobId: String, jobCollection: String?) = StoredDocument(id, JsonObject(
        obj("operativeId" to "u1", "date" to "2026-12-24", "projectId" to jobId) + (jobCollection?.let { obj("jobCollection" to it) } ?: obj()),
    ))
    private fun schedule(id: String, jobId: String, locationType: String, jobCollection: String?) = StoredDocument(id, JsonObject(
        obj("userId" to "u1", "date" to "2026-12-24", "locationType" to locationType, "locationId" to jobId) + (jobCollection?.let { obj("jobCollection" to it) } ?: obj()),
    ))

    /** The managers Edit booking and the trash go by, for each booking of the week. */
    private fun Rig.askedOf() = ready.bookingJobs.mapValues { (_, job) -> job.getValue("managerIds").jsonArray.joinToString { (it as JsonPrimitive).content } }

    /**
     * A job stored in both lists: a booking that names the small work is judged by the small work's managers, as Daily
     * Overview and the security rules do; one that names the project, or none (even with a small work's place, which the
     * booking reader turns into a collection), by the project's. The row's place stays the project's.
     */
    @Test fun aBookingIsJudgedByTheJobItNames() = runTest {
        val rig = Rig(this)
        rig.listener.jobs.value = mapOf("projects" to listOf(job("job-1", "project")), "smallWorks" to listOf(job("job-1", "small")))
        rig.listener.labour.value = mapOf("2026-12-24" to server(labour("l-small", "job-1", "smallWorks"), labour("l-project", "job-1", "projects"), labour("l-none", "job-1", null)))
        rig.listener.managers.value = mapOf("2026-12-24" to server(schedule("m-small", "job-1", "small_work", "smallWorks"), schedule("m-project", "job-1", "project", "projects"), schedule("m-none", "job-1", "small_work", null)))
        rig.show("2026-12-24")
        assertEquals(
            mapOf("l-small" to "small", "l-project" to "project", "l-none" to "project", "m-small" to "small", "m-project" to "project", "m-none" to "project"),
            rig.askedOf(),
        )
        assertEquals("the place is the project's, as the iPhone", setOf("Kept by project"), rig.ready.places.values.toSet())
    }

    /** A job stored once, in either list: its own managers, whichever collection the booking names. */
    @Test fun aBookingOnAJobStoredOnceGoesByThatJob() = runTest {
        val rig = Rig(this)
        rig.listener.jobs.value = mapOf("projects" to listOf(job("job-1", "project")), "smallWorks" to listOf(job("job-2", "small")))
        rig.listener.labour.value = mapOf("2026-12-24" to server(labour("p", "job-1", "projects"), labour("p-wrong", "job-1", "smallWorks"), labour("s", "job-2", "smallWorks"), labour("s-none", "job-2", null), labour("gone", "job-9", "smallWorks")))
        rig.show("2026-12-24")
        assertEquals(mapOf("p" to "project", "p-wrong" to "project", "s" to "small", "s-none" to "small"), rig.askedOf())
    }

    /** "Total hours" words the overtime of all the day's bookings, labour and manager schedule alike (P688, known issue #678 (1)). */
    @Test fun theDaysOvertimeLineIsAskedWithEveryBookingsAnswer() = runTest {
        val rig = Rig(this)
        fun StoredDocument.from(start: String) = copy(data = JsonObject(data + obj("workStartTime" to start)))
        rig.listener.jobs.value = mapOf("projects" to listOf(job("job-1", "project")))
        rig.listener.labour.value = mapOf("2026-12-24" to server(labour("early", "job-1", "projects").from("05:30"), labour("late", "job-1", "projects").from("16:00"), friday))
        rig.listener.managers.value = mapOf("2026-12-24" to server(schedule("mine", "job-1", "project", "projects").from("07:30")))
        rig.show("2026-12-24")
        val lines = rig.ready.days.associate { it.dayKey to it.hours?.overtimeText }
        assertEquals("05:30, 07:30, 16:00", lines["2026-12-24"])
        assertEquals("no times stored", lines["2026-12-25"])
        assertNull("nothing booked, no line", lines["2026-12-26"])
        val asked = rig.engine.overtimeAsked.first { it.size == 3 }
        assertEquals("each answer whole, as the pay rule gave it", listOf(setOf("totalPaidHours", "from")), asked.map { it.jsonObject.keys }.distinct())
    }

    // MARK: - Where the pages are worked out

    /**
     * My Schedule, a job's Scheduling and Home are worked out where the app says (away from the main thread) and shown where
     * they are collected. The rules named are asked by nothing but the page itself.
     */
    @Test fun thePagesAreWorkedOutWhereTheAppSays() = runTest {
        val elsewhere = StandardTestDispatcher(testScheduler, name = "pages")
        val rig = Rig(this, buildsOn = elsewhere)
        rig.listener.jobs.value = mapOf("projects" to listOf(job("job-1", "project")))
        rig.show("2026-12-24")
        assertEquals(listOf("fri"), rig.bookings)
        assertEquals("My Schedule", setOf<ContinuationInterceptor?>(elsewhere), rig.engine.askedOn["organizationWeekDayKeys"])

        rig.engine.askedOn.clear()
        var shownOn: ContinuationInterceptor? = null
        backgroundScope.launch { rig.jobSchedule.week("job-1", "2026-12-24", "projects").collect { shownOn = currentCoroutineContext()[ContinuationInterceptor] } }
        runCurrent()
        assertEquals("a job's Scheduling", setOf<ContinuationInterceptor?>(elsewhere), rig.engine.askedOn["organizationWeekDayKeys"])
        assertEquals("shown where it is collected", coroutineContext[ContinuationInterceptor], shownOn)

        rig.engine.askedOn.clear()
        backgroundScope.launch { rig.home.state.collect { } }
        runCurrent()
        assertEquals("Home's Up next", setOf<ContinuationInterceptor?>(elsewhere), rig.engine.askedOn["dailyOverviewSettings"])
        rig.engine.askedOn.clear()
        rig.listener.tasks.value = server()
        backgroundScope.launch { rig.home.figures.collect { } }
        runCurrent()
        assertEquals("Home's figures", setOf<ContinuationInterceptor?>(elsewhere), rig.engine.askedOn["rosterPeople"])
    }

    // MARK: - Each booking's job is asked for all at once

    /** As the packed rule compares ids: trimmed, whatever the case. */
    private fun Rig.idsWithoutCase() {
        engine.extra["normalizeDocumentId"] = { a -> JsonPrimitive((a[0] as JsonPrimitive).content.trim().lowercase()) }
    }

    /** 60 jobs, five bookings on the last five: one trip for the bookings' jobs, one for the ids, and none for the jobs again. */
    @Test fun theWeeksJobsAreFoundInOneTrip() = runTest {
        val rig = Rig(this)
        rig.idsWithoutCase()
        rig.listener.jobs.value = mapOf("projects" to (1..60).map { job("job-$it", "$it") })
        val week = (56..60).map { labour("b$it", "job-$it", "projects") }.toTypedArray()
        rig.listener.labour.value = mapOf("2026-12-24" to server(*week))
        rig.show("2026-12-24")
        assertEquals((56..60).associate { "b$it" to "Kept by $it" }, rig.ready.places)

        rig.engine.trips.clear()
        rig.listener.labour.value = mapOf("2026-12-24" to server(*week, labour("more", "JOB-1 ", "projects")))
        runCurrent()
        assertEquals("Kept by 1", rig.ready.places["more"])
        assertEquals("the bookings' jobs", 1, rig.engine.tripsWith("bookingJobId"))
        // The new booking's own way of writing its job: once for its place, once for who may change it.
        assertEquals("the ids", 2, rig.engine.tripsWith("normalizeDocumentId"))
    }

    /**
     * Bookings that write their jobs otherwise than the jobs do: the lists are asked about once for the week. Failed before: once for each booking.
     * One without an answer is a page without its rules, as when each was asked about by itself.
     */
    @Test fun whoMayChangeTheWeeksBookingsIsAskedOnce() = runTest {
        suspend fun week(each: Int, missing: Boolean = false) = Rig(this).apply {
            idsWithoutCase()
            listener.jobs.value = mapOf("projects" to (1..5).map { job("job-$it", "project $it") }, "smallWorks" to listOf(job("job-1", "small 1")))
            listener.labour.value = mapOf("2026-12-24" to server(*(1..each).map { labour("l$it", "JOB-$it", if (it == 1) "smallWorks" else "projects") }.toTypedArray()))
            listener.managers.value = mapOf("2026-12-24" to server(*(1..each).map { schedule("m$it", "Job-$it", "project", "projects") }.toTypedArray()))
            // The first ask is where the booking is; every later one, who may change it.
            var asks = 0
            if (missing) engine.extra["normalizeDocumentId"] = { a -> (a[0] as JsonPrimitive).content.let { if (it == "JOB-2" && ++asks > 1) JsonNull else JsonPrimitive(it.lowercase()) } }
            show("2026-12-24")
        }
        val five = week(each = 5)
        assertEquals((1..5).associate { "l$it" to if (it == 1) "small 1" else "project $it" } + (1..5).associate { "m$it" to "project $it" }, five.askedOf())
        assertEquals("ten bookings, no more trips than four", week(each = 2).engine.tripsWith("normalizeDocumentId"), five.engine.tripsWith("normalizeDocumentId"))
        assertEquals(MyScheduleState.RulesUnavailable, week(each = 5, missing = true).shown)
    }

    /** Two jobs whose ids differ in case only: a booking is on the first of them, however it writes the id. */
    @Test fun ofTwoJobsWithOneIdTheFirstIsTheBookings() = runTest {
        val rig = Rig(this)
        rig.idsWithoutCase()
        // `workDocuments` would leave the second out; the page takes the first even if it did not.
        rig.engine.extra["workDocuments"] = { a -> JsonArray(a.flatMap { it.jsonArray }) }
        rig.listener.jobs.value = mapOf("projects" to listOf(job("other", "other"), job("Job-7", "first"), job("job-7", "second")))
        rig.listener.labour.value = mapOf("2026-12-24" to server(labour("a", "job-7", "projects"), labour("b", "JOB-7", null), labour("gone", "job-8", null)))
        rig.listener.managers.value = mapOf("2026-12-24" to server(schedule("c", "job-7", "project", "projects")))
        rig.show("2026-12-24")
        assertEquals("Kept by first", rig.ready.places["a"])
        assertEquals("Kept by first", rig.ready.places["b"])
        assertEquals("Kept by first", rig.ready.places["c"])
        assertEquals(MyScheduleData.PROJECT_BOOKING, rig.ready.places["gone"])
    }

    @Test fun withoutAnAnswerForTheJobsThePageSaysTheRulesDidNotLoad() = runTest {
        for (rule in listOf("bookingJobId", "normalizeDocumentId", "bookingOccupiesDay")) {
            val rig = Rig(this)
            rig.listener.jobs.value = mapOf("projects" to listOf(job("job-1", "project")))
            rig.engine.missing += rule
            rig.show("2026-12-24")
            assertEquals(rule, MyScheduleState.RulesUnavailable, rig.shown)
        }
    }

    /** What a job's Scheduling asks beside My Schedule's rules, in the packed rules' shapes. */
    private fun Rig.answersForTheGrid() {
        idsWithoutCase()
        engine.extra["parseBookingDocument"] = { a ->
            val data = a[1].jsonObject
            obj("ok" to true, "booking" to JsonObject(data + obj("id" to a[0], "dateMs" to startMs(data.text("date")!!), "timeSlot" to "FULL DAY", "status" to (data.text("status") ?: "Confirmed"))))
        }
        engine.extra["bookingOccupiesDay"] = { a -> JsonPrimitive((a[0] as JsonPrimitive).content != "Cancelled") }
        engine.extra["scheduleRowPerson"] = { a -> obj("key" to a[0], "label" to a[0], "unresolved" to true) }
        engine.extra["scheduleCellHours"] = { obj("overtimeHours" to 0) }
        engine.extra["scheduleDayCell"] = { a -> obj("count" to a[0].jsonObject.getValue("bookings").jsonArray.size) }
        engine.extra["jobScheduleLeaveMarks"] = { json(emptyList<Any>()) }
        engine.extra["jobScheduleDayList"] = { json(emptyList<Any>()) }
        engine.extra["UNRESOLVED_BOOKING_PERSON_CHIP"] = { JsonPrimitive("Not found") }
        engine.extra["JOB_SCHEDULE_LEGEND"] = { json(listOf("legend")) }
        engine.extra["isWeekendDayKey"] = { JsonPrimitive(false) }
    }

    private fun booked(id: String, person: String, jobId: String, status: String = "Confirmed") =
        StoredDocument(id, obj("operativeId" to person, "date" to "2026-12-24", "projectId" to jobId, "status" to status))

    /** A company's week of 40 bookings, ten on the job by two people: the questions go once for the week, not once a booking. */
    @Test fun aJobsWeekAsksAboutTheCompanysBookingsAllAtOnce() = runTest {
        val rig = Rig(this)
        rig.answersForTheGrid()
        rig.listener.jobs.value = mapOf("projects" to (1..60).map { job("job-$it", "$it") })
        val elsewhere = (1..30).map { booked("e$it", "p$it", "job-$it") }
        val here = (1..10).map { booked("h$it", "p${it % 2}", if (it == 1) "JOB-60" else "job-60") }
        rig.listener.labour.value = mapOf("2026-12-24" to server(*(elsewhere + here + booked("off", "p1", "job-60", "Cancelled")).toTypedArray()))
        rig.listener.managers.value = mapOf("2026-12-24" to server(schedule("m", "job-60", "project", "projects"), schedule("m2", "job-1", "project", "projects")))
        var shown: JobScheduleState? = null
        backgroundScope.launch { rig.jobSchedule.week("job-60", "2026-12-24", "projects").collect { shown = it } }
        runCurrent()
        val grid = shown as JobScheduleState.Ready
        assertEquals("Kept by 60", grid.job.text("siteName"))
        val listed = grid.people.associate { row -> row.key to row.listed.map { it.second }.toSet() }
        assertEquals(mapOf("p0" to setOf("h2", "h4", "h6", "h8", "h10"), "p1" to setOf("h1", "h3", "h5", "h7", "h9"), "u1" to setOf("m")), listed)

        // One more booking somewhere in the company: the week is worked out once more.
        rig.engine.trips.clear()
        rig.listener.managers.value = mapOf("2026-12-24" to server(schedule("m", "job-60", "project", "projects"), schedule("m3", "job-2", "project", "projects")))
        runCurrent()
        assertEquals(
            "labour and manager schedule once each; the ids are known; each person once",
            mapOf("bookingJobId" to 2, "bookingOccupiesDay" to 1, "normalizeDocumentId" to 1, "scheduleRowPerson" to 3),
            listOf("bookingJobId", "bookingOccupiesDay", "normalizeDocumentId", "scheduleRowPerson").associateWith(rig.engine::tripsWith),
        )
    }

    @Test fun aJobsWeekWithoutAnAnswerSaysTheRulesDidNotLoad() = runTest {
        for (rule in listOf("bookingJobId", "normalizeDocumentId", "bookingOccupiesDay", "scheduleRowPerson")) {
            val rig = Rig(this)
            rig.answersForTheGrid()
            rig.listener.jobs.value = mapOf("projects" to listOf(job("job-1", "project")))
            rig.engine.missing += rule
            var shown: JobScheduleState? = null
            backgroundScope.launch { rig.jobSchedule.week("job-1", "2026-12-24", "projects").collect { shown = it } }
            runCurrent()
            assertEquals(rule, JobScheduleState.RulesUnavailable, shown)
        }
    }

    /**
     * Known issues #1731 and #1732: the bank holidays and the clash approvals are kept behind the page, so "Try again" and a pull
     * showed the same missing answer again. Fails without the fix.
     */
    @Test fun tryAgainAsksForWhatThePageKeepsBehindIt() = runTest {
        for (rule in listOf("parseCompanyDetails", "bankHolidayNagerCountry", "bankHolidaysForRegion", "warningResolutionRecords", "resolvedWarningKeys")) {
            val rig = Rig(this)
            rig.engine.missing += rule
            rig.show("2026-12-24")
            assertEquals(rule, MyScheduleState.RulesUnavailable, rig.shown)
            val before = rig.engine.tripsWith(rule)
            advanceTimeBy(600_000)
            assertEquals("$rule: never by itself", before, rig.engine.tripsWith(rule))

            rig.engine.missing.clear()
            rig.listener.retryAsks.tryEmit(Unit)
            runCurrent()
            assertEquals(rule, listOf("fri"), rig.bookings)
        }
    }

    /** Home's Warnings chip: a scan that gave no number is started again when Home is pulled down. Fails without the fix. */
    @Test fun homesWarningsAreScannedAgain() = runTest {
        for (rule in listOf("canViewStaffWarnings", "parseWarningsSortDirection")) {
            val rig = Rig(this)
            rig.engine.extra["canViewStaffWarnings"] = { JsonPrimitive(true) }
            rig.engine.extra["parseWarningsSortDirection"] = { JsonPrimitive("asc") }
            rig.engine.missing += rule
            backgroundScope.launch { rig.home.figures.collect { } }
            runCurrent()
            val before = rig.engine.tripsWith(rule)
            advanceTimeBy(600_000)
            assertEquals("$rule: never by itself", before, rig.engine.tripsWith(rule))
            assertEquals(rule, 0, rig.engine.tripsWith("parseWarningDetection"))

            rig.engine.missing.clear()
            rig.listener.retryAsks.tryEmit(Unit)
            runCurrent()
            assertTrue("$rule: the scan runs", rig.engine.tripsWith("parseWarningDetection") > 0)
        }
    }

    @Test fun withoutTheOvertimeRuleThePageSaysTheRulesDidNotLoad() = runTest {
        val rig = Rig(this)
        rig.engine.missing += "dayOvertimeIncludedText"
        rig.show("2026-12-24")
        assertEquals(MyScheduleState.RulesUnavailable, rig.shown)
    }

    private companion object {
        /** The server's answer, and what this phone had saved (no server answer yet). */
        fun server(vararg rows: StoredDocument) = PlannedRows(rows.toList(), fromCache = false, failedSources = 0, serverAnswered = true)
        fun saved(vararg rows: StoredDocument) = PlannedRows(rows.toList(), fromCache = true, failedSources = 0, serverAnswered = false)

        fun startMs(dayKey: String) = LocalDate.parse(dayKey).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        fun json(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is JsonElement -> value
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is List<*> -> JsonArray(value.map(::json))
            else -> error("unsupported $value")
        }

        fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })
    }
}
