package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.activeJobsCount
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.homeHeaderDayLabel
import us.projectplanner.android.rulebook.homeUpNextBookerName
import us.projectplanner.android.rulebook.homeUpNextDayHeading
import us.projectplanner.android.rulebook.homeUpNextLabourRowText
import us.projectplanner.android.rulebook.homeUpNextManagerRowText
import us.projectplanner.android.rulebook.homeUpNextRows
import us.projectplanner.android.rulebook.isAdminOutsideOperativeMode
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.parseWarningsSortDirection
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** One Up next row as Home shows it (iOS `HomeUpNextRow`). */
data class HomeUpNextRow(
    /** The booking's document id. */
    val id: String,
    /** `labour` or `manager` (`homeUpNextRows`). */
    val kind: String,
    /** The organisation day, `YYYY-MM-DD` (the calendar stub's weekday and day number). */
    val dayKey: String,
    /**
     * The job's site name, or the manager booking's place (`homeUpNextLabourRowText`, `homeUpNextManagerRowText`).
     */
    val title: String,
    /** "07:30 · C123 · Booker" (labour) or "07:30 · 07:30–16:00" / "07:30 · Full day" (manager). */
    val subtitle: String,
)

/** One day of Up next (iOS `HomeUpNextDaySection`). */
data class HomeUpNextDay(
    val dayKey: String,
    /** "Monday 11th May" (`homeUpNextDayHeading`). */
    val heading: String,
    val rows: List<HomeUpNextRow>,
)

/** Home's overview figure and light sheet, read only. */
sealed interface HomeOverviewState {
    data object Loading : HomeOverviewState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : HomeOverviewState

    data class Ready(
        /**
         * `activeJobsCount`: "N active projects". Null while the tasks or deadline listeners haven't answered, or when the
         * engine had no answer for the count: the title then shows no count, and Up next and the cards still show.
         */
        val activeProjects: Int?,
        /** `homeUpNextRows`' days, with titles. Empty: "No upcoming bookings on your schedule." */
        val upNext: List<HomeUpNextDay>,
        /** The Site map card: `isAdminOutsideOperativeMode` (iOS `!isOperativeMode() && hasAdminAccess()`). */
        val siteMapCard: Boolean,
        /** The Maintenance teaser: not in operative mode (`taskViewerRole`; iOS `canViewProjects()` is always true). */
        val maintenanceTeaser: Boolean,
        val fromCache: Boolean,
        /** This phone holds no booking at all and none was read: with no [upNext] nobody can say there are none. */
        val upNextUnread: NotRead? = null,
    ) : HomeOverviewState
}

/** Everything one Home build reads, as the readers give it. */
class HomeOverviewInputs(
    val viewer: ReadViewer,
    val jobs: List<JsonObject>,
    val managers: List<JsonObject>,
    val operatives: List<JsonObject>,
    val bookings: List<JsonObject>,
    val managerBookings: List<JsonObject>,
    /** The tasks listener's rows; null until it has answered (only the active count waits for it). */
    val tasks: List<JsonObject>?,
    /**
     * An operative's deadline job ids (`operativeDeadlineJobIds`); none for anyone else. Null until known (only the
     * active count waits for it).
     */
    val deadlineJobIds: List<JsonElement>?,
    /** The roster's `users` rows (`parseUserDocument`). */
    val users: List<JsonObject>,
    /** The working hours today: `dailyOverviewSettings(...).payrollPolicyState`, else its `payrollPolicy`. */
    val policy: JsonElement,
    val nowMs: Long,
    val fromCache: Boolean = false,
    /** [bookings] and [managerBookings] are empty because they were not read. */
    val bookingsUnread: NotRead? = null,
)

/**
 * Builds Home's overview from plain inputs (RULEBOOK §21, §23). Every decision is the rulebook's; Kotlin only joins
 * each Up next row to its booking and job and hands them to the rulebook for the words (`homeUpNextBookerName`,
 * `homeUpNextLabourRowText`, `homeUpNextManagerRowText`, `homeUpNextDayHeading`; iOS `HomeUpNextSupport` in Swift).
 *
 * - "N active projects": `activeJobsCount` with the lists' visibility context (iOS `WorkAccess.homeActiveProjectCount`).
 * - Up next: `homeUpNextRows` (iOS `HomeUpNextSupport.upcomingDaySections`), first 2 days, 48 rows at most.
 * - Site map card: `isAdminOutsideOperativeMode`. Maintenance teaser: not `taskViewerRole.isOperativeMode`.
 */
class HomeOverviewBuilder(private val engine: RulebookEngine, private val session: Session) {

    suspend fun build(inputs: HomeOverviewInputs): HomeOverviewState {
        val unavailable = HomeOverviewState.RulesUnavailable
        val who = inputs.viewer.viewer
        val upNext = upNext(inputs) ?: return unavailable
        val admin = engine.isAdminOutsideOperativeMode(session.userDocument) ?: return unavailable
        return HomeOverviewState.Ready(
            activeProjects = activeProjects(inputs),
            upNext = upNext,
            siteMapCard = admin,
            maintenanceTeaser = !operativeMode(who),
            fromCache = inputs.fromCache,
            upNextUnread = inputs.bookingsUnread,
        )
    }

    /**
     * `activeJobsCount` with the works lists' visibility context (iOS `WorkAccess.homeActiveProjectCount`). An operative's
     * deadline job ids are passed, as the lists pass them, so the count is the jobs the lists show under Active (iOS
     * Home passes none: known issue #43). Null until the tasks and deadline listeners have answered, or without an answer.
     */
    private suspend fun activeProjects(inputs: HomeOverviewInputs): Int? {
        val tasks = inputs.tasks ?: return null
        val deadlineJobIds = inputs.deadlineJobIds ?: return null
        val context = JsonObject(mapOf(
            "managers" to JsonArray(inputs.managers),
            "operatives" to JsonArray(inputs.operatives),
            "bookings" to JsonArray(inputs.bookings),
            "managerSiteBookings" to JsonArray(inputs.managerBookings),
            "tasks" to JsonArray(tasks),
            "deadlineJobIds" to JsonArray(deadlineJobIds),
        ))
        return engine.activeJobsCount(inputs.jobs, inputs.viewer.viewer, context, DailyOverviewInput.iso(inputs.nowMs), session.timeZone)
    }

    /** `homeUpNextRows` with each row's words. Null when the engine had no answer. */
    private suspend fun upNext(inputs: HomeOverviewInputs): List<HomeUpNextDay>? {
        val roster = engine.rosterPeople(inputs.users)?.people ?: return null
        val me = roster.firstOrNull { it.text("id") == session.uid }
        val email = inputs.viewer.email ?: session.email
        val viewer = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid),
            "email" to (email?.let(::JsonPrimitive) ?: JsonNull),
            "formerUserIds" to (me?.get("formerUserIds") ?: session.user["formerUserIds"] ?: JsonArray(emptyList())),
            "sameEmailUserIds" to (me?.get("sameEmailUserIds") ?: JsonArray(emptyList())),
        ))
        val input = JsonObject(mapOf(
            "nowMs" to JsonPrimitive(inputs.nowMs),
            "timeZone" to JsonPrimitive(session.timeZone),
            "viewer" to viewer,
            "roster" to JsonArray(roster),
            "operatives" to JsonArray(inputs.operatives.map { row ->
                JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
            }),
            "bookings" to JsonArray(inputs.bookings.map { upNextBooking(it, "operativeId", withStatus = true) }),
            "managerSiteBookings" to JsonArray(inputs.managerBookings.map { upNextBooking(it, "userId", withStatus = false) }),
            "policy" to inputs.policy,
            "limit" to JsonPrimitive(UP_NEXT_ROW_LIMIT),
            "minDistinctDays" to JsonPrimitive(UP_NEXT_DAYS),
        ))
        val days = engine.homeUpNextRows(input) ?: return null
        // The jobs' ids are normalised once per build, only when there is a row to join.
        val jobsById: Map<String, JsonObject> = when {
            days.none { it.rows.isNotEmpty() } -> emptyMap()
            else -> jobsByKey(inputs.jobs) ?: return null
        }
        val labourById = inputs.bookings.associateBy { it.text("id").orEmpty() }
        val managerById = inputs.managerBookings.associateBy { it.text("id").orEmpty() }
        return days.map { day ->
            val rows = day.rows.mapNotNull { row ->
                if (row.kind == "manager") {
                    val booking = managerById[row.id] ?: return@mapNotNull null
                    val job = jobFor(booking, "managerSiteBookings", jobsById) ?: return null
                    // The place and the slot words are the rulebook's (`homeUpNextManagerRowText`); Kotlin only hands
                    // it the site name of the job `bookingJobId` found, under the booking's own location id.
                    val siteNames = buildMap {
                        val locationId = booking.text("locationId")
                        val siteName = job.value?.text("siteName")
                        if (locationId != null && siteName != null) put(locationId, siteName)
                    }
                    val place = JsonObject(buildMap {
                        for (key in listOf("locationType", "locationId", "customLocationName", "timeSlot")) put(key, booking[key] ?: JsonNull)
                    })
                    val text = engine.homeUpNextManagerRowText(place, siteNames, row.startText, row.timeRange) ?: return null
                    HomeUpNextRow(row.id, row.kind, row.dayKey, text.title, text.subtitle)
                } else {
                    val booking = labourById[row.id] ?: return@mapNotNull null
                    val job = jobFor(booking, "bookings", jobsById) ?: return null
                    // P213: the stored name or email, or a users id's name with the email fallback (`homeUpNextBookerName`).
                    val booker = engine.homeUpNextBookerName(booking.text("bookedBy"), inputs.users) ?: return null
                    val words = job.value?.let { found ->
                        JsonObject(mapOf("siteName" to (found["siteName"] ?: JsonNull), "jobNumber" to (found["jobNumber"] ?: JsonNull)))
                    }
                    val text = engine.homeUpNextLabourRowText(words, row.startText, booker) ?: return null
                    HomeUpNextRow(row.id, row.kind, row.dayKey, text.title, text.subtitle)
                }
            }
            HomeUpNextDay(day.dayKey, engine.homeUpNextDayHeading(day.dayKey) ?: return null, rows)
        }
    }

    /** A booking as `homeUpNextRows` reads it: the reader's stored moment goes in as `date` (the rulebook finds its day). */
    private fun upNextBooking(booking: JsonObject, personField: String, withStatus: Boolean) = JsonObject(buildMap {
        put("id", booking["id"] ?: JsonNull)
        put("personId", booking[personField] ?: JsonNull)
        put("date", booking["dateMs"] ?: JsonNull)
        if (withStatus) put("status", booking["status"] ?: JsonNull)
        put("timeSlot", booking["timeSlot"] ?: JsonNull)
        booking["workStartTime"]?.takeUnless { it is JsonNull }?.let { put("workStartTime", it) }
        booking["workEndTime"]?.takeUnless { it is JsonNull }?.let { put("workEndTime", it) }
    })

    /**
     * The loaded jobs by id as the rulebook compares ids (`normalizeDocumentId`, one trip for all of them). The first job
     * wins when two share a key. Null: no answer.
     */
    private suspend fun jobsByKey(jobs: List<JsonObject>): Map<String, JsonObject>? {
        val withIds = jobs.mapNotNull { job -> job.text("id")?.takeIf { it.isNotBlank() }?.let { it to job } }
        val keys = engine.normalizeDocumentIds(withIds.map { it.first }) ?: return null
        val byKey = LinkedHashMap<String, JsonObject>()
        keys.forEachIndexed { index, key -> if (key.isNotEmpty() && key !in byKey) byKey[key] = withIds[index].second }
        return byKey
    }

    /** The loaded job a booking is for (`bookingJobId`, ids compared with `normalizeDocumentId`). Null: no answer. */
    private suspend fun jobFor(booking: JsonObject, collection: String, jobsById: Map<String, JsonObject>): Found? {
        val id = engine.bookingJobId(JsonObject(booking + ("collection" to JsonPrimitive(collection)))) ?: return null
        val wanted = id.value?.takeIf { it.isNotBlank() } ?: return Found(null)
        val key = engine.normalizeDocumentId(wanted) ?: return null
        if (key.isEmpty()) return Found(null)
        return Found(jobsById[key])
    }

    private class Found(val value: JsonObject?)

    private companion object {
        /** iOS `mergeRowLimit` and `minDistinctDays` (`HomeView.refreshHomeDerivedData`). */
        const val UP_NEXT_ROW_LIMIT = 48
        const val UP_NEXT_DAYS = 2
    }
}

/**
 * Home's overview, live: the header's date line, "N active projects", Up next and the admin cards' gates. iOS:
 * `HomeView` (`homeNavyHeader`, `upNextSection`, `siteMapHomeCard`, `maintenanceTeaserCompact`). Shares the session's
 * [OrganizationData] listeners, the tasks listener included ([OrganizationData.tasks], known issue #18).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeOverviewData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    taskSource: Flow<Live?> = org.tasks,
    /**
     * [BankHolidays.watch]: the region's bank holidays for the organisation document and the years asked. No default:
     * one that never loads would leave the unbooked and leave checks waiting for ever (review of #373, L2).
     */
    private val watchHolidays: (Flow<JsonObject?>, Flow<Set<Int>>) -> Flow<BankHolidayYears>,
    /** What this phone stored for an admin's chosen figures; an admin's figures wait while it is [HomeStoredChoice.Loading]. */
    chosenMetrics: Flow<HomeStoredChoice> = flowOf(HomeStoredChoice.Loaded(null)),
    /** Asks the session's booking download for the days the warnings scan reads (`SessionDataViewModel.need`). */
    private val need: (List<String>) -> Unit = {},
    /**
     * The phone's connection: online, the Warnings chip waits for the server's answer ([WarningsData.untilServerAnswers]).
     * No default: a caller that left it out would be treated as always online.
     */
    private val online: Flow<Boolean>,
    /** Where Up next and the figures are worked out: away from the main thread in the app, where they are collected in the tests. */
    private val buildsOn: CoroutineContext = EmptyCoroutineContext,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)
    private val sources = ScheduleSources(engine, org, listener, session, scope, nowMs)
    private val builder = HomeOverviewBuilder(engine, session)
    // Each starts with null ("not yet"): `combine` waits for a first value from every flow, and Up next and the cards
    // must not wait for these two. Only the active count does.
    internal val tasks: Flow<Live?> = taskSource.onStart { emit(null) }
    private val deadlineJobs: Flow<Live?> = operativeDeadlineJobIds(engine, listener, session, org.viewer, org.jobs)
        .shareIn(scope, sharing, 1).onStart { emit(null) }

    /** Bumped by [retry]: the rulebook is asked again. */
    private val attempts = MutableStateFlow(0)

    fun retry() {
        attempts.update { it + 1 }
    }

    private val figuresBuilder = HomeFiguresBuilder(engine, session)

    /** The organisation document's data, for the bank holidays' region. */
    private val organizationData: Flow<JsonObject?> = sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }

    /** This organisation year's bank holidays (as iOS passes what `OrganizationBankHolidays` has loaded). */
    private val holidays: Flow<BankHolidayYears> = watchHolidays(
        organizationData,
        sources.midnight.mapLatest { now ->
            engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), session.timeZone)?.let { MyScheduleData.holidayYearsOf(listOf(it)) } ?: emptySet()
        }.distinctUntilChanged(),
    ).onStart { emit(BankHolidayYears()) }

    /**
     * The warnings count for the Warnings chip and an admin's Warnings figure: the Warnings page's own scan
     * ([WarningsData], active rows), only for people who may open Warnings (`canViewStaffWarnings`). While it runs,
     * the days it reads are asked for ([need]). iOS reads the scan the app keeps (`WarningsService.warningCount`).
     * A scan that gave no number is started again by Home's refresh and Try again ([PlannedListener.retryAsks]).
     */
    private val warnings: Flow<HomeWarningsCount> = combine(org.viewer, attempts) { viewer, _ -> viewer }
        .mapLatest { viewer ->
            val role = ((viewer as? ViewerState.Ready)?.viewer?.viewer?.get("role") as? JsonObject) ?: return@mapLatest null
            when (engine.canViewStaffWarnings(role)) {
                null -> HomeWarningsCount.Unavailable
                false -> HomeWarningsCount.NotStaff
                true -> HomeWarningsCount.Scanning
            }
        }
        .distinctUntilChanged()
        .flatMapLatest { gate ->
            if (gate != HomeWarningsCount.Scanning) return@flatMapLatest flowOf(gate ?: HomeWarningsCount.Scanning)
            val direction = engine.parseWarningsSortDirection(null) ?: return@flatMapLatest flowOf(HomeWarningsCount.Unavailable)
            val scan = WarningsData(engine, sources, watchHolidays)
            merge(
                scan.clashes(direction, online).map(::homeWarningsCountOf),
                scan.scanWindow().transform<List<String>?, HomeWarningsCount> { days -> days?.let(need) },
            )
        }
        .onStart { emit(HomeWarningsCount.Scanning) }
        .startedAgain(listener.retryAsks) { it == HomeWarningsCount.Unavailable }
        .distinctUntilChanged()

    /**
     * Home's "Today's overview" figures, the Heads up / On track pill, the admin's ⚙ sheet and the chips
     * ([HomeFiguresBuilder]). Separate from [state], so Up next never waits for the tasks, the leave or the scan.
     */
    private val header: Flow<HomeHeader> = combine(
        listOf<Flow<Any?>>(
            org.viewer, org.users, org.operatives, org.managers, org.bookings, org.managerBookings, taskSource, org.jobs,
            org.leave, holidays, chosenMetrics.onStart { emit(HomeStoredChoice.Loading) }.distinctUntilChanged(), warnings, sources.midnight, attempts,
        ),
    ) { it.toList() }
        .mapLatest { buildHeader(it) }
        .figuresStand()
        .distinctUntilChanged()
        .flowOn(buildsOn)
        .shareIn(scope, sharing, 1)

    val figures: Flow<HomeFiguresState> = header.map { it.figures }.distinctUntilChanged()

    /**
     * The Warnings and Tasks chips, each on its own (iOS `homeSecondaryStatusRow` draws both whatever the figures do):
     * shown while the figures load or when they had no answer, with "–" where a chip has no number.
     */
    val chips: Flow<HomeChips> = header.map { it.chips }.distinctUntilChanged()

    private suspend fun buildHeader(values: List<Any?>): HomeHeader {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 9).map { it as Live? }
        val years = values[9] as BankHolidayYears
        val chosen = values[10] as HomeStoredChoice
        val warningCount = values[11] as HomeWarningsCount
        val now = values[12] as Long
        val early = (viewer as? ViewerState.Ready)?.let { figuresBuilder.chips(it.viewer, warningCount) } ?: HomeChips()
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return HomeHeader(HomeFiguresState.RulesUnavailable, early)
        if (viewer !is ViewerState.Ready) return HomeHeader(HomeFiguresState.Loading, early)
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return HomeHeader(HomeFiguresState.Loading, early)
        return figuresBuilder.header(HomeFiguresInputs(
            viewer = viewer.viewer,
            users = rows[0].items,
            operatives = rows[1].items,
            managers = rows[2].items,
            bookings = rows[3].items,
            managerBookings = rows[4].items,
            tasks = rows[5].items,
            // Both documents of a job stored in both collections, as iOS and web pass them; the rules sort them out.
            jobs = rows[6].everyJob,
            leave = rows[7].items,
            nonWorkingDayKeys = years.dayKeys,
            chosen = chosen,
            warnings = warningCount,
            nowMs = now,
            fromCache = rows.any { it.fromCache },
        ))
    }

    /** "Wednesday 9 Dec" (`homeHeaderDayLabel`), again at each organisation midnight. Null without an answer. */
    val dayLabel: Flow<String?> = combine(sources.midnight, attempts) { now, _ -> now }
        .mapLatest { engine.homeHeaderDayLabel(it, session.timeZone) }
        .distinctUntilChanged()

    /**
     * Up next and the cards wait only for the lists they read; the tasks and deadline listeners feed the active count
     * alone, so until they answer (or when they can't) the title shows no count. An operative's jobs ([OrganizationData.jobs])
     * come from those two as well, and do not wait for them either: the jobs of their bookings are there first.
     */
    val state: Flow<HomeOverviewState> = combine(
        listOf<Flow<Any?>>(
            org.viewer, sources.organizationDocument, org.jobs, org.managers, org.operatives, org.bookings,
            org.managerBookings, org.users, tasks, deadlineJobs, sources.midnight, attempts,
        ),
    ) { it.toList() }
        .mapLatest { build(it) }
        .distinctUntilChanged()
        .flowOn(buildsOn)

    private suspend fun build(values: List<Any?>): HomeOverviewState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 8).map { it as Live? }
        // Only the active count reads these: not loaded yet, or no answer, leaves the count out. So does an operative's job
        // still to be named or read: Up next has the jobs of its bookings, and the count would be too low.
        val taskRows = (values[8] as? Live.Rows).takeUnless { (lists[1] as? Live.Rows)?.moreToCome == true }
        val deadlineRows = values[9] as? Live.Rows
        val now = values[10] as Long
        val unavailable = HomeOverviewState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return unavailable
        if (viewer !is ViewerState.Ready) return HomeOverviewState.Loading
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return HomeOverviewState.Loading
        val orgDoc = rows[0]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else HomeOverviewState.Loading
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), session.timeZone) ?: return unavailable
        val settings = sources.settings(orgData, listOf(today), now) ?: return unavailable
        val day = settings.getValue(today)
        val policy = day["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: day["payrollPolicy"] ?: JsonNull
        return builder.build(HomeOverviewInputs(
            viewer = viewer.viewer,
            jobs = rows[1].items,
            managers = rows[2].items,
            operatives = rows[3].items,
            bookings = rows[4].items,
            managerBookings = rows[5].items,
            tasks = taskRows?.items,
            deadlineJobIds = deadlineRows?.items?.mapNotNull { it["id"] },
            users = rows[6].items,
            policy = policy,
            nowMs = now,
            fromCache = rows.any { it.fromCache } || taskRows?.fromCache == true || deadlineRows?.fromCache == true,
            bookingsUnread = notReadAmong(rows[4], rows[5]),
        ))
    }
}

/**
 * Home's warnings count from the Warnings page's scan. While the scan waits for the server it is "Scanning…"
 * ([WarningsData.untilServerAnswers] gives [WarningsState.Loading]). When nothing is active and some checks could not
 * run (unbooked labour or annual leave whose leave records or bank holidays couldn't be read included), a list the scan
 * needs (bookings, people, jobs) could not be read in full ([WarningsState.Ready.failedSources]), or (offline) the list
 * is only this phone's cache ([WarningsState.Ready.cacheOnly]), the count is unknown ("–"), never "All clear"
 * or 0 on a guess (owner report 21 Dec: "the warnings count said 0 when there are many"). Every family is listed since
 * rulebook 1.148.0 (annual leave, P166), so with every check run the figure is the real one, 0 included. While a
 * family still loads its own inputs ([WarningsState.Ready.waiting]) it is "Scanning…", no figure. With rows active
 * and a check that could not run, the figure counts the rows that did load and leaves that family out (known issue
 * #465).
 * Bookings that can't be read ([WarningsState.Ready.notChecked]) make no list, so the count is unknown too.
 * With rows active, the count is `warningSeverityCounts`' total ([WarningsState.Ready.counts]: a repeated key once, as
 * iOS `WarningsService.warningCount` over `uniqueActive`), the same figure as the page's hero.
 */
internal fun homeWarningsCountOf(state: WarningsState): HomeWarningsCount = when (state) {
    WarningsState.Loading -> HomeWarningsCount.Scanning
    is WarningsState.RulesUnavailable -> HomeWarningsCount.Unavailable
    is WarningsState.Ready -> {
        val total = state.counts?.total ?: state.active.size
        if (state.waiting.isNotEmpty()) HomeWarningsCount.Scanning
        else if (total == 0 && (state.skipped.isNotEmpty() || state.cacheOnly || state.failedSources > 0 || state.notChecked != null)) HomeWarningsCount.Unavailable
        else HomeWarningsCount.Count(total)
    }
}
