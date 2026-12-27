package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dailyOverviewDay
import us.projectplanner.android.rulebook.dailyOverviewMayPublish
import us.projectplanner.android.rulebook.dailyOverviewSettings
import us.projectplanner.android.rulebook.rosterPeople
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Daily Overview for one day. */
sealed interface DailyOverviewState {
    /** A list has not answered yet, or no booking of either kind has come so far. */
    data object Loading : DailyOverviewState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : DailyOverviewState

    data class Ready(
        val dayKey: String,
        /** `dailyOverviewDay`'s answer, as the rulebook gave it. */
        val day: JsonObject,
        /** `dailyOverviewSettings`' answer for the day (the working hours in effect, for the screen's labels). */
        val settings: JsonObject,
        /** The rows the day was built from that the screen names people from (leave records and the roster). */
        val holidays: List<JsonObject>,
        val users: List<JsonObject>,
        val operatives: List<JsonObject>,
        /** The region's bank holiday day keys passed to `dailyOverviewDay` (the day's calendar year). */
        val bankHolidayDayKeys: List<String>,
        /**
         * The day's bank holidays: loading (the day is built without them meanwhile), loaded, or missing (built
         * without them; the page says nothing of it, as the website and iOS).
         */
        val bankHolidayStatus: HolidayStatus,
        /** Not every source has answered from the server yet. */
        val fromCache: Boolean,
        /** Sources that failed and are retrying: the offline "Last updated" state. */
        val failedSources: Int,
        /**
         * What Edit booking opens from a row (iOS `RowDocuments`): the stored labour and manager schedule bookings by
         * document id (the rows' `bookingId`), as rulebook JSON.
         */
        val labourDocuments: Map<String, JsonObject> = emptyMap(),
        val managerDocuments: Map<String, JsonObject> = emptyMap(),
        /** The same labour and manager schedule bookings as their readers give them (a moved booking's clash check). */
        val labourRows: List<JsonObject> = emptyList(),
        val managerRows: List<JsonObject> = emptyList(),
        /** The stored subcontractor bookings by document id (a `sub-{id}` row's booking, iOS DailyOverviewView). */
        val subcontractorDocuments: Map<String, JsonObject> = emptyMap(),
        /** The firms as `parseSubcontractorDocument` reads them (a subcontractor booking editor's firm name). */
        val subcontractors: List<JsonObject> = emptyList(),
        /** The jobs as their reader gives them (a row's job for `canWriteBooking`). */
        val jobs: List<JsonObject> = emptyList(),
        /** The small works whose id one of the [jobs] has too ([Live.Rows.twinSmallWorks]), for a booking on one of them ([jobOfBooking]). */
        val twinSmallWorks: List<JsonObject> = emptyList(),
        /** The managers list rows (`canWriteBooking`). */
        val managers: List<JsonObject> = emptyList(),
        /** The viewer as the read plans take them (`JobAccessViewer`); null only in tests. */
        val viewer: JsonObject? = null,
        /** The organisation document (Edit booking's overtime rate); null only in tests. */
        val organization: JsonObject? = null,
        /**
         * The labour and manager booking lists the day was built from, without their rows: which download they came from
         * and whether the server has answered ([bookingsArrived]; the site map's card).
         */
        val bookingReads: List<Live.Rows> = emptyList(),
        /** The subcontractor bookings have nothing in them and were not read: none of a firm that day is then not "none". The day never waits for them. */
        val subcontractorBookingsUnread: NotRead? = null,
        /** The people list has nothing in it and was not read ([NotRead]): nobody unbooked is then not "Everyone is booked". */
        val usersUnread: NotRead? = null,
        /** As [usersUnread], of [jobs]: none is then not "No live projects". */
        val jobsUnread: NotRead? = null,
        /** `dailyOverviewMayPublish`'s answer for the labour and manager bookings the day was built from. */
        val mayPublish: Boolean = true,
    ) : DailyOverviewState {
        /**
         * Who is unbooked may be said (RULEBOOK §6): [mayPublish], and the day's bank holidays have come (or could not be
         * loaded). Until then nobody is named unbooked, the figure is "…" and the leave-cover card waits.
         */
        val unbookedKnown: Boolean get() = mayPublish && bankHolidayStatus != HolidayStatus.Loading

        /** Every stored job, a job in both collections as both ([Live.Rows.everyJob]): Book labour's two lists of jobs. */
        val everyJob: List<JsonObject> get() = jobs + twinSmallWorks
    }
}

/**
 * The open organisation's Daily Overview (RULEBOOK §6): the live lists of [OrganizationData] and the organisation
 * document, handed to `dailyOverviewSettings` and `dailyOverviewDay`. iOS: `DailyOverviewView` through
 * `CanonicalBusinessEngine.dailyOverviewDay` (web P16 hand-off). Kotlin decides nothing about the day.
 *
 * The caller puts the day shown, with the day before and after, into [OrganizationData]'s `neededDayKeys`, so its
 * bookings are downloaded (`bookingLoadStart`); otherwise a day before the download start would look unbooked.
 *
 * The day is asked for one person per email, `rosterPeople`'s, as web (`dedupeUsersByEmail`): somebody with two profiles on one
 * email has their hours under the kept one, so the other would be counted as missing hours.
 *
 * @param bankHolidays the organisation region's bank holidays (`bankHolidaysForRegion`, RULEBOOK 1.121.0), passed as
 *   `settings.bankHolidayDayKeys` (known issue #9). When they cannot be loaded the day is built without them and
 *   [DailyOverviewState.Ready.bankHolidayStatus] says so.
 *   They load on their own ([BankHolidays.watch]): the day never waits for Nager.Date.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DailyOverviewData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    bankHolidays: BankHolidays,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Where the page is worked out: away from the main thread in the app, where it is collected in the tests. */
    private val buildsOn: CoroutineContext = EmptyCoroutineContext,
) {
    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .mapLatest { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The calendar years of the days opened so far. */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** The region's bank holidays, loaded on their own. */
    private val holidays: StateFlow<BankHolidayYears> = bankHolidays
        .watch(organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears, asked = org.asked)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), BankHolidayYears())

    /** The day [dayKey] (`YYYY-MM-DD`, an organisation day), live. */
    fun day(dayKey: String): Flow<DailyOverviewState> {
        val sources: List<Flow<Any?>> = listOf(
            org.viewer, organizationDocument, org.users, org.operatives, org.subcontractors, org.jobs,
            org.bookings, org.managerBookings, org.subcontractorBookings, org.leave, midnight, holidays, org.managers,
        )
        // The day's calendar year (only the day shown is asked about); a malformed key is the rules' to refuse below.
        dayKey.take(4).toIntOrNull()?.let { year -> holidayYears.update { it + year } }
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(dayKey, values) }
            .startedAgain(org.asked) { it == DailyOverviewState.RulesUnavailable }
            .distinctUntilChanged()
            .flowOn(buildsOn)
    }

    private suspend fun build(dayKey: String, values: List<Any?>): DailyOverviewState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 10).map { it as Live? }
        val now = values[10] as Long
        val holidays = values[11] as BankHolidayYears
        // The managers list only decides who may edit a booking (`canWriteBooking`). Like every source here, `combine` waits
        // for its listener's first answer before the day is built. Without the rules' answer for it a manager's own rows would
        // stay shut without a word, and with no "Try again": so it counts as the other lists, as on a job's Scheduling tab.
        val managers = (values[12] as? Live.Rows)?.items.orEmpty()
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || values[12] is Live.RulesUnavailable || holidays.rulesUnavailable) {
            return DailyOverviewState.RulesUnavailable
        }
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return DailyOverviewState.Loading
        val rows = lists.map { it as Live.Rows }
        val (orgDoc, users, operatives, subcontractors, jobs) = rows
        val (bookings, managerBookings, subcontractorBookings, leave) = rows.drop(5)
        // The organisation document has not arrived yet (it exists: the session gates read it; an error retries).
        val orgData = orgDoc.items.firstOrNull() ?: return DailyOverviewState.Loading
        // Unbooked people are "nobody in either booking list": the rulebook says when the lists have come far enough.
        val mayPublish = engine.dailyOverviewMayPublish(bookings.fromCache, bookings.items.size, managerBookings.fromCache, managerBookings.items.size)
            ?: return DailyOverviewState.RulesUnavailable
        // Nothing to draw yet: no booking of either kind has come.
        if (!mayPublish && bookings.items.isEmpty() && managerBookings.items.isEmpty()) return DailyOverviewState.Loading

        val settings = engine.dailyOverviewSettings(JsonObject(mapOf(
            "organizationId" to JsonPrimitive(session.organizationId),
            "liveOrganizationId" to JsonPrimitive(session.organizationId),
            "data" to orgData,
            "dayKey" to JsonPrimitive(dayKey),
            "timeZone" to JsonPrimitive(session.timeZone),
            "now" to JsonPrimitive(DailyOverviewInput.iso(now)),
        ))) ?: return DailyOverviewState.RulesUnavailable
        val roster = engine.rosterPeople(users.items) ?: return DailyOverviewState.RulesUnavailable
        val people = roster.people ?: return DailyOverviewState.RulesUnavailable
        val aliases = roster.userIdAliases ?: return DailyOverviewState.RulesUnavailable
        val year = dayKey.take(4).toIntOrNull() ?: return DailyOverviewState.RulesUnavailable

        val input = DailyOverviewInput.build(
            dayKey = dayKey,
            nowMs = now,
            timeZone = session.timeZone,
            jobs = jobs.items,
            bookings = bookings.items,
            managerSiteBookings = managerBookings.items,
            holidays = leave.items,
            users = people,
            userIdAliases = aliases,
            operatives = operatives.items,
            subcontractorBookings = subcontractorBookings.items,
            subcontractors = subcontractors.items,
            settings = settings,
            bankHolidayDayKeys = holidays.dayKeys,
            viewer = viewer.viewer.viewer,
            enforcedReads = viewer.viewer.enforcedReads,
        )
        val day = engine.dailyOverviewDay(input) ?: return DailyOverviewState.RulesUnavailable
        return DailyOverviewState.Ready(
            dayKey = dayKey,
            day = day,
            settings = settings,
            holidays = leave.items,
            users = users.items,
            operatives = operatives.items,
            bankHolidayDayKeys = holidays.dayKeys,
            bankHolidayStatus = holidays.status(listOf(year)),
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
            labourDocuments = bookings.stored.associate { it.id to it.data },
            managerDocuments = managerBookings.stored.associate { it.id to it.data },
            labourRows = bookings.items,
            managerRows = managerBookings.items,
            subcontractorDocuments = subcontractorBookings.stored.associate { it.id to it.data },
            subcontractors = subcontractors.items,
            jobs = jobs.items,
            twinSmallWorks = jobs.twinSmallWorks,
            managers = managers,
            viewer = viewer.viewer.viewer,
            organization = orgData,
            bookingReads = listOf(bookings, managerBookings).map { it.copy(items = emptyList(), stored = emptyList()) },
            subcontractorBookingsUnread = subcontractorBookings.notRead(),
            usersUnread = users.notRead(),
            jobsUnread = jobs.notRead(),
            mayPublish = mayPublish,
        )
    }
}
