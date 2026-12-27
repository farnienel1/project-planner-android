package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.DayTotalHours
import us.projectplanner.android.rulebook.ScheduleDayHoursInput
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.clashManagerIds
import us.projectplanner.android.rulebook.clashScanDays
import us.projectplanner.android.rulebook.coverageWindow
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.leaveDayKind
import us.projectplanner.android.rulebook.leaveHalfDayLabel
import us.projectplanner.android.rulebook.leaveRecordsForAccount
import us.projectplanner.android.rulebook.myScheduleClashMarkers
import us.projectplanner.android.rulebook.normalizeHolidayTimeSlot
import us.projectplanner.android.rulebook.organizationWarningDetection
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.scheduleDayHours
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.warningScopeFor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** The person's leave on one day: `leaveDayKind`'s record and its slot (`leaveHalfDayLabel`). */
data class ScheduleLeave(
    val record: JsonObject,
    val pending: Boolean,
    val slotLabel: String,
    /** "FULL DAY", "AM" or "PM" (`normalizeHolidayTimeSlot`): which part of the hours bar the leave fills. */
    val slot: String = "FULL DAY",
)

/** One day of My Schedule. */
data class ScheduleDay(
    val dayKey: String,
    val isToday: Boolean,
    val leave: ScheduleLeave?,
    /** Manager schedule bookings (`managerSiteBookings`): "Bookings" / "Your attendance". */
    val attendance: List<PricedBooking>,
    /** The person's own labour bookings (`bookings`): "Project / small works" / "On-site bookings". */
    val onSite: List<PricedBooking>,
    /** The "Total hours" card's figures ([scheduleDayHours]); null only in tests. */
    val hours: DayTotalHours? = null,
    /** The day's other leave bookings after [leave], in `leaveDayKind`'s order (iOS lists each one). */
    val moreLeave: List<ScheduleLeave> = emptyList(),
    /** What [hours] were worked out from: the bookings the server has, never one still waiting on this phone (RULEBOOK §2). */
    val hoursFrom: List<PricedBooking> = attendance + onSite,
)

sealed interface MyScheduleState {
    data object Loading : MyScheduleState
    data object RulesUnavailable : MyScheduleState
    data class Ready(
        val todayKey: String,
        /** `organizationWeekDayKeys`: Monday to Sunday holding the day asked for. */
        val weekStartKey: String,
        val weekEndKey: String,
        val days: List<ScheduleDay>,
        /** `myScheduleClashMarkers` by booking id. */
        val markers: Map<String, JsonObject>,
        /** The jobs and the place each booking is at ("P-104 Acme House", "Office"), by booking id. Display only. */
        val places: Map<String, String>,
        /**
         * Some of the rows are only this phone's saved ones. The jobs are not counted: an operative's are not up to date
         * until their tasks and deadlines have answered too, which says nothing of the week's bookings.
         */
        val fromCache: Boolean,
        /** The reads that failed, the jobs' left out as in [fromCache] (a task list or another job that could not be read). */
        val failedSources: Int,
        /**
         * What Edit booking opens from a manager-view row (iOS `operativeBookingEditTarget` / `managerBookingEditTarget`):
         * the person's stored labour and manager schedule bookings by document id, as rulebook JSON.
         */
        val labourDocuments: Map<String, JsonObject> = emptyMap(),
        val managerDocuments: Map<String, JsonObject> = emptyMap(),
        /** This phone holds no booking at all and none was read: a day without one is not "no bookings". */
        val bookingsUnread: NotRead? = null,
        /** The loaded job each booking is on ([jobsOfBookings]), by booking id: `canWriteBooking`'s job. */
        val bookingJobs: Map<String, JsonObject> = emptyMap(),
        /** The managers list rows (`canWriteBooking`). */
        val managers: List<JsonObject> = emptyList(),
        /** The viewer as the read plans take them (`JobAccessViewer`); null only in tests. */
        val viewer: JsonObject? = null,
        /** The organisation document (Edit booking's overtime rate); null only in tests. */
        val organization: JsonObject? = null,
        /** The working hours in effect on each day of the week (`dailyOverviewSettings(...).payrollPolicy`). */
        val policies: Map<String, JsonObject> = emptyMap(),
        /** The roster rows (Edit booking's header name, [MyScheduleData.personName]). */
        val users: List<JsonObject> = emptyList(),
        val operatives: List<JsonObject> = emptyList(),
        /**
         * The organisation's leave records as `parseHolidayDocuments` gave them (iOS `HolidayStore.bookings`), for Edit
         * booking's leave clash check (`bookingLeaveConflicts`, known issue #56).
         */
        val leave: List<JsonObject> = emptyList(),
        /** The jobs loaded and the working-hours state ("Add this week to Calendar", [weekCalendar]). */
        val jobs: List<JsonObject> = emptyList(),
        /** The small works whose id one of the [jobs] has too ([Live.Rows.twinSmallWorks]). */
        val twinSmallWorks: List<JsonObject> = emptyList(),
        val policyState: JsonElement = JsonNull,
        /** How much of the week's bookings has arrived. A calendar file is made only from [WeekBookings.Arrived] or [WeekBookings.MayBeMissing] rows ([weekCalendar]). */
        val bookings: WeekBookings = WeekBookings.Loading,
        /**
         * The week's bank holidays: still loading (the leave marks are worked out with those already loaded, then again
         * as each year arrives), loaded, or missing (worked out without them; the page says nothing of it, as the
         * website and iOS: Q149, known issue #23).
         */
        val bankHolidayStatus: HolidayStatus = HolidayStatus.Loaded,
    ) : MyScheduleState
}

/** How much of a week's bookings (or the site map's day's) this phone has. Data readiness, not a rule (as [WarningsData.waitForServer]). */
enum class WeekBookings {
    /** Still on their way: rows can be missing. The page waits. */
    Loading,

    /** The server has answered for every day asked for and the day before them. */
    Arrived,

    /** Offline, a failed read, or no server answer in time: only what this phone has, so rows may be missing. */
    MayBeMissing,

    /** The rulebook had no answer for where the download starts. */
    RulesUnavailable,
}

/** My Schedule's weeks as its page reads them: [MyScheduleData] in the app. */
interface MyScheduleWeeks {
    /**
     * The week holding [dayKey], live. [online] is the phone's connection
     * ([us.projectplanner.android.data.offline.Connectivity.isOnline]); it has no default, as [WarningsData.clashes].
     */
    fun week(dayKey: String, online: Flow<Boolean>): Flow<MyScheduleState>

    /** Edit booking's header name; null: no answer. */
    suspend fun personName(state: MyScheduleState.Ready, booking: JsonObject, labour: Boolean): Maybe<String>?

    /** Asks the rulebook again where the booking download starts ([OrganizationData.retryDownloadStart]). */
    fun retryDownload()
}

/**
 * My Schedule (RULEBOOK §6, §10): the signed-in person's own bookings and leave for a week, and what Edit booking opens
 * from. iOS: `MyScheduleView` (`ManagerScheduleContentView`, `OperativeScheduleContentView`).
 *
 * Whose bookings: labour bookings filed under one of the account's booking ids (`bookingIdsForAccount`, iOS
 * `WorkAccess.signedInOperativeIds`), and manager schedule bookings under one of its ids (`personIdSet`, iOS
 * `signedInAccountIds`), compared with `normalizeDocumentId`. Cancelled labour bookings are left out
 * (`bookingOccupiesDay`). Hours: `payrollHoursResult` under the working hours in effect that day
 * (`dailyOverviewSettings`), with `bookingHoursLabel` and `payrollMultipliedHours`. Leave: `leaveRecordsForAccount`
 * and `leaveDayKind`, with the organisation region's bank holidays as the non-working days ([bankHolidays]). Clash
 * markers: `myScheduleClashMarkers` with the Warnings inputs.
 *
 * Bank holidays (known issue #23): the region is `parseCompanyDetails(...).bankHolidayRegionId`, the country
 * `bankHolidayNagerCountry`, the days `bankHolidaysForRegion` ([BankHolidays.watch]), for the calendar years of the week
 * shown only. iOS `MyScheduleView` (`myHolidayBookings(on:)` and `holiday(on:)` → `LeaveRecordDays.covers` →
 * `leaveRecordDayKeys(..., OrganizationBankHolidays.dayKeys)`) counts with the holidays loaded so far and never waits;
 * so does this: the week shows at once and is worked out again as each year arrives. A year that could not be loaded
 * is left out and [MyScheduleState.Ready.bankHolidayStatus] says so; the page says nothing of it, as the
 * website and iOS (Q149).
 *
 * Not here (Swift-only on iPhone, so left out for a web proposal): the day's total hours and the week's "days booked"
 * count (iOS sums the bookings in Swift, `mergedDaySegments`), the timeline bar.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyScheduleData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    bankHolidays: BankHolidays,
    /** Where the page is worked out: away from the main thread in the app, where it is collected in the tests. */
    private val buildsOn: CoroutineContext = EmptyCoroutineContext,
) : MyScheduleWeeks {
    private val org = sources.org
    private val session = sources.session
    private val zone get() = sources.zone

    /** The calendar years of the weeks opened so far. */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /**
     * The region's bank holidays, loaded on their own (starts with nothing known), one watch for the page shared by
     * every day and week it shows (as `PersonLeaveData`), so a day tap or a new week keeps the years already loaded.
     * Only a read organisation document is passed on, so the region is never asked of an empty one while the document
     * is still loading.
     */
    private val holidays: StateFlow<BankHolidayYears> = bankHolidays.watch(
        sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }.filterNotNull(),
        holidayYears, asked = org.asked,
    ).stateIn(sources.scope, SharingStarted.WhileSubscribed(5_000), BankHolidayYears())

    /**
     * The week holding [dayKey], live. The caller asks [SessionDataViewModel.need] for the week and the day before.
     *
     * Its rows show as they come; [MyScheduleState.Ready.bookings] says how far they can be trusted to be the whole week:
     * [WeekBookings.Loading] until the server has answered, but, as Warnings, only while the phone is [online] and for
     * [WarningsData.WAIT_FOR_SERVER_MS] at most; then [WeekBookings.MayBeMissing].
     */
    override fun week(dayKey: String, online: Flow<Boolean>): Flow<MyScheduleState> {
        val inputs: List<Flow<Any?>> = listOf(
            org.viewer, sources.organizationDocument, org.users, org.operatives, org.bookings, org.managerBookings,
            org.leave, org.jobs, org.managers, sources.decisions, sources.midnight, holidays, org.downloadStartUnanswered,
            // The same two lists with this phone's waiting changes over them: the rows shown.
            sources.bookings, sources.managerBookings,
        )
        val built = combine(inputs) { it.toList() }
            .mapLatest { values -> build(dayKey, values) }
            .startedAgain(org.asked) { it == MyScheduleState.RulesUnavailable }
            .distinctUntilChanged()
            .flowOn(buildsOn)
        val waited = flow {
            emit(false)
            delay(WarningsData.WAIT_FOR_SERVER_MS)
            emit(true)
        }
        return combine(built, online.distinctUntilChanged(), waited) { state, isOnline, timedOut ->
            if (state is MyScheduleState.Ready && state.bookings == WeekBookings.Loading && (!isOnline || timedOut)) state.copy(bookings = WeekBookings.MayBeMissing) else state
        }.distinctUntilChanged()
    }

    override fun retryDownload() = org.retryDownloadStart()

    private suspend fun build(dayKey: String, values: List<Any?>): MyScheduleState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 9).map { it as Live? }
        val decisions = values[9] as DecisionsState
        val now = values[10] as Long
        val holidaysLoaded = values[11] as BankHolidayYears
        val unavailable = MyScheduleState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || decisions is DecisionsState.RulesUnavailable) return unavailable
        if (viewer !is ViewerState.Ready) return MyScheduleState.Loading
        val overlaid = values.subList(13, 15).map { it as Live? }
        if (overlaid.any { it is Live.RulesUnavailable }) return unavailable
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return MyScheduleState.Loading
        val (shownBookings, shownManagerBookings) = ScheduleSources.ready(*overlaid.toTypedArray()) ?: return MyScheduleState.Loading
        val (orgDoc, users, operatives, bookings, managerBookings, leave, jobs) = Seven(rows)
        val managers = rows[7]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else MyScheduleState.Loading
        // The region, its country or the filter had no rulebook answer (as the person calendar and the job grid).
        if (holidaysLoaded.rulesUnavailable) return unavailable
        val read = viewer.viewer

        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        val week = engine.organizationWeek(dayKey, zone) ?: return unavailable
        val weekStart = week.text("startDayKey") ?: return unavailable
        val weekEnd = week.text("endDayKey") ?: return unavailable
        val dayKeys = (week["dayKeys"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: return unavailable
        // The region's bank holidays for the week's calendar years (a week can cross the new year): asked for here.
        val years = holidayYearsOf(dayKeys) ?: return unavailable
        holidayYears.update { it + years }
        val nonWorking = holidaysLoaded.dayKeys
        // The day before too: an overnight booking runs into Monday morning (iOS passes the day before, review 11 Nov).
        val dayBefore = engine.addCalendarDayKeys(weekStart, -1) ?: return unavailable
        val settings = sources.settings(orgData, listOf(dayBefore) + dayKeys, now) ?: return unavailable

        // Mine: labour bookings under my booking ids, manager schedule bookings under my ids.
        val viewerIds = (read.viewer["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: return unavailable
        fun policyOn(key: String) = settings.getValue(key)["payrollPolicy"] ?: JsonNull
        suspend fun own(labour: Live.Rows, schedule: Live.Rows) = ownRows(labour.items, schedule.items, dayBefore..weekEnd, read, viewerIds, ::policyOn)
        // The rows shown have this phone's waiting changes in them. The day's hours and the clash marks are worked out from
        // what the server has only (RULEBOOK §2, 1.190.0: "still not worked out from them").
        val shown = own(shownBookings, shownManagerBookings) ?: return unavailable
        val synced = if (shownBookings == bookings && shownManagerBookings == managerBookings) shown else own(bookings, managerBookings) ?: return unavailable
        val mineLabour = (shown.labour + synced.labour).distinctBy { it.text("id") }
        val mineSchedule = (shown.schedule + synced.schedule).distinctBy { it.text("id") }

        // Where each booking is (display only): the job's number and site name, or the location's name.
        val places = HashMap<String, String>()
        // Who may change it goes by the job the booking itself names, as Daily Overview: the label keeps the project.
        val labourDocuments = storedOf(shownBookings, shown.labour)
        val managerDocuments = storedOf(shownManagerBookings, shown.schedule)
        val onJobs = ArrayList<Pair<String, Pair<JsonObject, String>>>()
        // Every booking's job is asked for at once: a job list of hundreds asked about one by one kept the page waiting.
        val labourJobIds = (sources.jobIdsOf(mineLabour, "bookings") ?: return unavailable).map { it.value }
        val scheduleJobIds = (sources.jobIdsOf(mineSchedule, "managerSiteBookings") ?: return unavailable).map { it.value }
        val jobsById = sources.rowsWithIds(jobs.items, (labourJobIds + scheduleJobIds).filterNotNull()) ?: return unavailable
        for ((b, jobId) in mineLabour.zip(labourJobIds)) {
            val id = b.text("id").orEmpty()
            val job = jobId?.let(jobsById::get)
            places[id] = job?.let(::jobLabel) ?: PROJECT_BOOKING
            val stored = labourDocuments[id]
            if (job != null && stored != null) onJobs += id to (stored to jobId)
        }
        for ((b, jobId) in mineSchedule.zip(scheduleJobIds)) {
            val id = b.text("id").orEmpty()
            val job = jobId?.let(jobsById::get)
            places[id] = job?.let(::jobLabel) ?: locationLabel(b)
            val stored = managerDocuments[id]
            if (job != null && stored != null) onJobs += id to (stored to jobId)
        }
        // The job lists are gone through once for the week, not once for each booking.
        val bookingJobs = HashMap<String, JsonObject>()
        val found = engine.jobsOfBookings(onJobs.map { it.second }, jobs.items, jobs.twinSmallWorks) ?: return unavailable
        onJobs.zip(found) { (id, _), job -> if (job != null) bookingJobs[id] = job }

        // Leave: my records (`leaveRecordsForAccount`), the day's kind and record (`leaveDayKind`).
        val account = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid),
            "email" to (read.email?.let(::JsonPrimitive) ?: JsonNull),
            "formerIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to JsonArray(viewerIds.map(::JsonPrimitive)),
        ))
        val operativeRows = operatives.items.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
        val myLeave = engine.leaveRecordsForAccount(leave.items, account, operativeRows) ?: return unavailable

        val plainDays = dayKeys.map { key ->
            // The region's bank holidays loaded so far are the non-working days (iOS `OrganizationBankHolidays.dayKeys`).
            val onLeave = leaveOn(myLeave, key, zone, nonWorking, policyOn(key)) ?: return unavailable
            ScheduleDay(
                dayKey = key,
                isToday = key == today,
                leave = onLeave.firstOrNull(),
                moreLeave = onLeave.drop(1),
                attendance = shown.pricedSchedule.filter { it.dayKey == key },
                onSite = shown.pricedLabour.filter { it.dayKey == key },
                hoursFrom = (synced.pricedSchedule + synced.pricedLabour).filter { it.dayKey == key },
            )
        }

        // "Total hours" for each day, asked for the whole week at once.
        val hours = engine.scheduleDayHours(dayKeys.map { hoursInput(it, synced, policyOn(it) as? JsonObject ?: return unavailable) }, zone) ?: return unavailable
        val days = plainDays.zip(hours) { day, h -> day.copy(hours = h) }

        val markers = markers(orgData, settings.getValue(weekStart), synced.labour, synced.schedule, places, users.items, operatives.items, jobs.items, managers.items, decisions, read, viewerIds, now)
            ?: return unavailable
        return MyScheduleState.Ready(
            todayKey = today,
            weekStartKey = weekStart,
            weekEndKey = weekEnd,
            days = days,
            markers = markers,
            places = places,
            fromCache = rows.any { it !== jobs && it.fromCache },
            failedSources = rows.filter { it !== jobs }.sumOf { it.failedSources },
            labourDocuments = labourDocuments,
            managerDocuments = managerDocuments,
            bookingJobs = bookingJobs,
            managers = managers.items,
            viewer = read.viewer,
            organization = orgData,
            policies = (listOf(dayBefore) + dayKeys).mapNotNull { key -> (policyOn(key) as? JsonObject)?.let { key to it } }.toMap(),
            users = users.items,
            operatives = operatives.items,
            leave = leave.items,
            jobs = jobs.items,
            twinSmallWorks = jobs.twinSmallWorks,
            policyState = settings.getValue(weekStart).policyState(),
            bookings = bookingsArrived(engine, listOf(bookings, managerBookings), dayKeys, values[12] as Boolean, zone),
            bookingsUnread = notReadAmong(bookings, managerBookings),
            bankHolidayStatus = holidaysLoaded.status(years),
        )
    }

    /**
     * Every leave booking of [records] on one day (iOS `myHolidayBookings(on:)`). Which one counts is the rulebook's:
     * `leaveDayKind` names one, then is asked again without it until it names none. Null without an answer.
     */
    private suspend fun leaveOn(records: List<JsonObject>, dayKey: String, zone: String, nonWorking: List<String>, policy: JsonElement): List<ScheduleLeave>? {
        val found = ArrayList<ScheduleLeave>()
        var left = records
        while (true) {
            val kind = engine.leaveDayKind(left, dayKey, zone, nonWorking) ?: return null
            val id = kind.text("recordId") ?: return found
            val record = left.firstOrNull { it.text("id") == id } ?: return found
            val slotLabel = engine.leaveHalfDayLabel(record.text("timeSlot").orEmpty(), policy) ?: return null
            val slot = engine.normalizeHolidayTimeSlot(record.text("timeSlot")) ?: return null
            found += ScheduleLeave(record, pending = kind.text("kind")?.startsWith("pending") == true, slotLabel = slotLabel, slot = slot)
            left = left.filter { it.text("id") != id }
        }
    }

    /** The person's own bookings of the days asked for, and what each is worth. */
    private class OwnRows(val labour: List<JsonObject>, val schedule: List<JsonObject>, val pricedLabour: List<PricedBooking>, val pricedSchedule: List<PricedBooking>)

    /** Mine of [labour] and [schedule] in [days]: labour bookings under my booking ids, manager schedule bookings under my ids. Null: no answer. */
    private suspend fun ownRows(
        labour: List<JsonObject>, schedule: List<JsonObject>, days: ClosedRange<String>, read: ReadViewer, viewerIds: List<String>, policyOn: (String) -> JsonElement,
    ): OwnRows? {
        val occupying = sources.occupying(sources.onDays(labour, days.start, days.endInclusive) ?: return null) ?: return null
        val mineLabour = sources.rowsOf(occupying, "operativeId", read.allOwnBookingIds) ?: return null
        val mineSchedule = sources.rowsOf(sources.onDays(schedule, days.start, days.endInclusive) ?: return null, "userId", viewerIds) ?: return null
        return OwnRows(
            mineLabour, mineSchedule,
            mineLabour.map { sources.price(it, it.text("dayKey")!!, policyOn(it.text("dayKey")!!)) ?: return null },
            mineSchedule.map { sources.price(it, it.text("dayKey")!!, policyOn(it.text("dayKey")!!)) ?: return null },
        )
    }

    /**
     * What [scheduleDayHours] is asked for [dayKey]: the bookings the server has on it, each under the id it is stored with
     * (the rulebook said they are the viewer's), and what the pay rule said of each, for the day's overtime line.
     */
    private fun hoursInput(dayKey: String, synced: OwnRows, policy: JsonObject): ScheduleDayHoursInput {
        val onSite = synced.pricedLabour.filter { it.dayKey == dayKey }
        val attendance = synced.pricedSchedule.filter { it.dayKey == dayKey }
        val rows = onSite.map { ScheduleQuickAddData.dayRow(it.booking, "operativeId", dayKey) } +
            attendance.map { ScheduleQuickAddData.dayRow(it.booking, "userId", dayKey) }
        return ScheduleDayHoursInput(
            dayKey = dayKey,
            personIds = rows.mapNotNull { it.text("personId") }.distinct(),
            bookings = rows,
            policy = policy,
            results = (onSite + attendance).map { it.result },
        )
    }

    /**
     * Edit booking's header name for one of the person's bookings (iOS `MyScheduleView`): a labour booking's operative
     * (`operativeId` in the Operatives list, else the account with that id, web Book labour #262); a manager schedule
     * booking's account (`userId`, else the signed-in person when it is theirs), its name, else its email. Null when none
     * is found (the screen then says "Booking"); ids compared with `normalizeDocumentId`. Display only.
     */
    override suspend fun personName(state: MyScheduleState.Ready, booking: JsonObject, labour: Boolean): Maybe<String>? {
        fun nameOf(row: JsonObject?, key: String): String? = row?.text(key)?.trim()?.ifEmpty { null }
        if (labour) {
            val id = booking.text("operativeId")
            val operative = state.operatives.firstOrNull { sources.sameId(it.text("id"), id) ?: return null }
            val account = if (operative == null) state.users.firstOrNull { sources.sameId(it.text("id"), id) ?: return null } else null
            return Maybe(nameOf(operative, "name") ?: nameOf(account, "displayName"))
        }
        val id = booking.text("userId")
        val account = state.users.firstOrNull { sources.sameId(it.text("id"), id) ?: return null }
            ?: session.user.takeIf { sources.sameId(session.uid, id) ?: return null }
        return Maybe(nameOf(account, "displayName") ?: nameOf(account, "email"))
    }

    /**
     * `myScheduleClashMarkers` exactly as iOS `myScheduleClashMarkerMap` asks it: the person's bookings, the roster and
     * catalogue, `clashManagerIds`, the working-hours state, the approvals (none while not loaded), the Warnings clash
     * days for today (`clashScanDays`), whether the viewer may open Warnings (`canViewStaffWarnings`) and their scope
     * (`warningScopeFor`).
     */
    private suspend fun markers(
        orgData: JsonObject,
        weekSettings: JsonObject,
        labour: List<JsonObject>,
        schedule: List<JsonObject>,
        places: Map<String, String>,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        jobs: List<JsonObject>,
        managers: List<JsonObject>,
        decisions: DecisionsState,
        read: ReadViewer,
        viewerIds: List<String>,
        now: Long,
    ): Map<String, JsonObject>? {
        if (labour.size + schedule.size < 2) return emptyMap()
        val people = sources.people(users, operatives) ?: return null
        val managerIds = engine.clashManagerIds(users) ?: return null
        val role = read.viewer["role"] as? JsonObject ?: return null
        val canOpen = engine.canViewStaffWarnings(role) ?: return null
        val scope = engine.warningScopeFor(scopeInputFor(read, users, people, jobs, managers)) ?: return null
        val bookedDayKeys = (labour + schedule).mapNotNull { it.text("dayKey") }.distinct().sorted()
        val scan = scanDays(orgData, bookedDayKeys, now) ?: return null
        val input = JsonObject(mapOf(
            "operativeBookings" to JsonArray(labour.map { b ->
                JsonObject(mapOf(
                    "id" to (b["id"] ?: JsonNull),
                    "operativeId" to (b["operativeId"] ?: JsonNull),
                    "dayKey" to (b["dayKey"] ?: JsonNull),
                    "timeSlot" to (b["timeSlot"] ?: JsonNull),
                    "workStartTime" to (b["workStartTime"] ?: JsonNull),
                    "workEndTime" to (b["workEndTime"] ?: JsonNull),
                    "status" to (b["status"] ?: JsonNull),
                    "placeLabel" to JsonPrimitive(places[b.text("id")].orEmpty()),
                    "projectId" to (b["projectId"] ?: JsonNull),
                ))
            }),
            "managerBookings" to JsonArray(schedule.zip(sources.jobIdsOf(schedule, "managerSiteBookings") ?: return null) { b, jobId ->
                JsonObject(mapOf(
                    "id" to (b["id"] ?: JsonNull),
                    "userId" to (b["userId"] ?: JsonNull),
                    "dayKey" to (b["dayKey"] ?: JsonNull),
                    "timeSlot" to (b["timeSlot"] ?: JsonNull),
                    "workStartTime" to (b["workStartTime"] ?: JsonNull),
                    "workEndTime" to (b["workEndTime"] ?: JsonNull),
                    "placeLabel" to JsonPrimitive(places[b.text("id")].orEmpty()),
                    "jobId" to (jobId.value?.let(::JsonPrimitive) ?: JsonNull),
                ))
            }),
            "people" to people,
            "managerIds" to JsonArray(managerIds.map(::JsonPrimitive)),
            "day" to weekSettings.policyState(),
            "decisions" to ((decisions as? DecisionsState.Ready)?.decisions ?: JsonNull),
            "scanDayKeys" to (scan["dayKeys"] ?: JsonArray(emptyList())),
            "canOpenWarnings" to JsonPrimitive(canOpen),
            "scope" to scope,
            "viewerIds" to JsonArray((viewerIds + read.allOwnBookingIds).distinct().map(::JsonPrimitive)),
            "viewerEmail" to (read.email?.let(::JsonPrimitive) ?: JsonNull),
        ))
        val markers = engine.myScheduleClashMarkers(input) ?: return null
        return markers.associateBy { it.text("bookingId").orEmpty() }
    }

    /** `clashScanDays` for today (iOS `warningScanWindow(...).clashDayKeys`). */
    private suspend fun scanDays(orgData: JsonObject, bookedDayKeys: List<String>, now: Long): JsonObject? =
        clashScanDaysFor(engine, orgData, bookedDayKeys, now, zone)

    /** The stored documents of [mine] (the reader's rows), by document id. */
    private fun storedOf(list: Live.Rows, mine: List<JsonObject>): Map<String, JsonObject> {
        val ids = mine.mapNotNull { it.text("id") }.toSet()
        return list.stored.filter { it.id in ids }.associate { it.id to it.data }
    }

    private class Seven(rows: List<Live.Rows>) {
        val a = rows[0]; val b = rows[1]; val c = rows[2]; val d = rows[3]; val e = rows[4]; val f = rows[5]; val g = rows[6]
        operator fun component1() = a
        operator fun component2() = b
        operator fun component3() = c
        operator fun component4() = d
        operator fun component5() = e
        operator fun component6() = f
        operator fun component7() = g
    }

    /** The working-hours state of a day's settings, or that day's one policy without it (iOS passes the same). */
    private fun JsonObject.policyState(): JsonElement = this["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: this["payrollPolicy"] ?: JsonNull

    companion object {
        const val PROJECT_BOOKING = "Project booking"

        /**
         * The calendar years whose bank holidays a week needs: the year part of each of its organisation-zone day keys
         * (`organizationWeek`'s `dayKeys`), so a week over the new year asks for both. Null when a key has no year
         * (then the rulebook's answer was not a day key). Plumbing only: which days are holidays is the rulebook's.
         */
        fun holidayYearsOf(dayKeys: List<String>): Set<Int>? =
            dayKeys.map { key -> key.takeIf { it.length >= 4 }?.take(4)?.toIntOrNull() ?: return null }.toSet()

        /** "P-104 Acme House" (iOS `"\(jobNumber) \(siteName)"`). Display only. */
        fun jobLabel(job: JsonObject): String = listOfNotNull(job.text("jobNumber"), job.text("siteName")).filter { it.isNotBlank() }.joinToString(" ")

        /** iOS `locationNameString`: the location's display name. Display only. */
        fun locationLabel(booking: JsonObject): String = when (booking.text("locationType")) {
            "office" -> "Office"
            "working_from_home" -> "Working From Home"
            "site_survey" -> "Site Survey"
            "custom" -> booking.text("customLocationName")?.trim()?.ifEmpty { null } ?: "Custom"
            else -> "Site"
        }
    }
}

/**
 * `warningScopeFor`'s input for the signed-in viewer, as iOS `WarningScopeSupport.scope` passes it: the jobs with their
 * manager fields, the `managers` rows, the roster, the accounts (former and same-email ids together, as iOS sends
 * `formerIds`), the catalogue and the `enforcedReads` switch.
 */
internal fun scopeInputFor(read: ReadViewer, users: List<JsonObject>, people: JsonObject, jobs: List<JsonObject>, managers: List<JsonObject>) =
    JsonObject(mapOf(
        "viewer" to read.viewer,
        "jobs" to JsonArray(jobs),
        "managers" to JsonArray(managers),
        "roster" to JsonArray(users),
        "people" to JsonArray(((people["accounts"] as? JsonArray) ?: JsonArray(emptyList())).map { account ->
            account as JsonObject
            val former = (account["formerIds"] as? JsonArray).orEmpty() + (account["aliasIds"] as? JsonArray).orEmpty()
            JsonObject(mapOf("id" to (account["id"] ?: JsonNull), "email" to (account["email"] ?: JsonNull), "formerIds" to JsonArray(former)))
        }),
        "operatives" to (people["operatives"] ?: JsonArray(emptyList())),
        "enforced" to JsonPrimitive(read.enforcedReads),
    ))

/**
 * `clashScanDays` for the organisation's settings today (iOS `CanonicalBusinessEngine.warningScanWindow`): the warning
 * detection (`parseWarningDetection`) and invoicing (`parseInvoicing`) settings from the organisation document.
 * An organisation that keeps its warning settings in the older place is read as web and iOS do ([organizationWarningDetection]).
 */
internal suspend fun clashScanDaysFor(engine: RulebookEngine, orgData: JsonObject, bookedDayKeys: List<String>?, now: Long, zone: String): JsonObject? =
    engine.clashScanDays(windowInput(engine, orgData, bookedDayKeys, now, zone) ?: return null)

/**
 * The rulebook's `coverageWindow` for the organisation now: the days Warnings' annual-leave rows cover (iOS
 * `CanonicalBusinessEngine.coverageWindow`, web `computeWarningCoverageWindow`). Null without an answer.
 */
internal suspend fun coverageWindowFor(engine: RulebookEngine, orgData: JsonObject, now: Long, zone: String): JsonObject? =
    engine.coverageWindow(windowInput(engine, orgData, null, now, zone) ?: return null)

/** The stored detection and invoicing settings, through their readers, as `clashScanDays` / `coverageWindow` take them. */
private suspend fun windowInput(engine: RulebookEngine, orgData: JsonObject, bookedDayKeys: List<String>?, now: Long, zone: String): JsonObject? {
    val detection = engine.organizationWarningDetection(orgData) ?: return null
    val invoicing = engine.parseInvoicing(orgData["invoicing"] as? JsonObject) ?: return null
    return JsonObject(buildMap {
        put("referenceIso", JsonPrimitive(DailyOverviewInput.iso(now)))
        put("timeZone", JsonPrimitive(zone))
        put("clashLookaheadMode", detection["clashLookaheadMode"] ?: JsonNull)
        put("clashLookaheadDays", detection["clashLookaheadDays"] ?: JsonNull)
        put("paymentRunMode", invoicing["paymentRunMode"] ?: JsonNull)
        put("ranges", invoicing["paymentRunDateRanges"] ?: JsonArray(emptyList()))
        put("recurringRunStartDay", invoicing["recurringRunStartDay"] ?: JsonNull)
        put("recurringRunEndDay", invoicing["recurringRunEndDay"] ?: JsonNull)
        if (bookedDayKeys != null) put("bookedDayKeys", JsonArray(bookedDayKeys.map(::JsonPrimitive)))
    })
}
