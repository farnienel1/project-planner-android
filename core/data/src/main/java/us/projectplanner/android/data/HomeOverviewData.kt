package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.homeHeaderDayLabel
import us.projectplanner.android.rulebook.homeUpNextRows
import us.projectplanner.android.rulebook.isAdminOutsideOperativeMode
import us.projectplanner.android.rulebook.monthDayOrdinal
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.rosterPeopleRows
import us.projectplanner.android.rulebook.rosterPersonName
import us.projectplanner.android.rulebook.text
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One Up next row as Home shows it (iOS `HomeUpNextRow`). */
data class HomeUpNextRow(
    /** The booking's document id. */
    val id: String,
    /** `labour` or `manager` (`homeUpNextRows`). */
    val kind: String,
    /** The organisation day, `YYYY-MM-DD` (the calendar stub's weekday and day number). */
    val dayKey: String,
    /**
     * The job's site name, or the manager booking's place. Null for a labour booking whose job isn't loaded: the screen
     * shows "Scheduled work", as iOS.
     */
    val title: String?,
    /** "07:30 · C123 · Booker" (labour) or "07:30 · 07:30–16:00" (manager). */
    val subtitle: String,
)

/** One day of Up next (iOS `HomeUpNextDaySection`). */
data class HomeUpNextDay(
    val dayKey: String,
    /** "Monday 11th May": the day's weekday and month, with `monthDayOrdinal`. */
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
)

/**
 * Builds Home's overview from plain inputs (RULEBOOK §21, §23). Every decision is the rulebook's; Kotlin only joins
 * each Up next row to its booking, job and booker for the words, as iOS `HomeUpNextSupport` does in Swift.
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
        val roster = engine.rosterPeopleRows(inputs.users) ?: return null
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
                    // iOS `managerLocationTitle`: the job's site name, else the place's name.
                    val title = job.value?.text("siteName") ?: MyScheduleData.locationLabel(booking)
                    // With no time range, iOS adds the slot's display name; the rulebook has no export for it yet
                    // (proposal P24 (e)), so Android shows the start time alone rather than map the stored code here.
                    HomeUpNextRow(row.id, row.kind, row.dayKey, title, listOf(row.startText, row.timeRange).filter { it.isNotEmpty() }.joinToString(" · "))
                } else {
                    val booking = labourById[row.id] ?: return@mapNotNull null
                    val job = jobFor(booking, "bookings", jobsById) ?: return null
                    val booker = bookerName(booking.text("bookedBy"), inputs.users) ?: return null
                    val parts = listOf(row.startText, job.value?.text("jobNumber").orEmpty(), booker).filter { it.isNotEmpty() }
                    HomeUpNextRow(row.id, row.kind, row.dayKey, job.value?.text("siteName"), parts.joinToString(" · "))
                }
            }
            HomeUpNextDay(day.dayKey, dayHeading(day.dayKey) ?: return null, rows)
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

    /**
     * Who booked it (iOS `HomeUpNextSupport.displayName`: the `users` row with that id): `rosterPersonName`. Empty when
     * nobody matches. iOS falls back to the email's first part in Swift; Android leaves the name out then.
     */
    private suspend fun bookerName(userId: String?, users: List<JsonObject>): String? {
        if (userId.isNullOrBlank()) return ""
        val user = users.firstOrNull { it.text("id") == userId } ?: return ""
        return engine.rosterPersonName(user)
    }

    /** "Monday 11th May" (iOS `dayHeadingWithOrdinal`): calendar words of the organisation day key, no zone involved. */
    private suspend fun dayHeading(dayKey: String): String? {
        val date = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: return dayKey
        val ordinal = engine.monthDayOrdinal(JsonPrimitive(date.dayOfMonth)) ?: return null
        return "${date.format(WEEKDAY)} $ordinal ${date.format(MONTH)}"
    }

    private companion object {
        /** iOS `mergeRowLimit` and `minDistinctDays` (`HomeView.refreshHomeDerivedData`). */
        const val UP_NEXT_ROW_LIMIT = 48
        const val UP_NEXT_DAYS = 2
        val WEEKDAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE", Locale.UK)
        val MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.UK)
    }
}

/**
 * Home's overview, live: the header's date line, "N active projects", Up next and the admin cards' gates. iOS:
 * `HomeView` (`homeNavyHeader`, `upNextSection`, `siteMapHomeCard`, `maintenanceTeaserCompact`). Shares the session's
 * [OrganizationData] listeners; the tasks listener is Home's own (known issue #18), as the lists have theirs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeOverviewData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    taskSource: Flow<Live?> = organizationTasks(engine, listener, session, org.parity),
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)
    private val sources = ScheduleSources(engine, org, listener, session, scope, nowMs)
    private val builder = HomeOverviewBuilder(engine, session)
    // Each starts with null ("not yet"): `combine` waits for a first value from every flow, and Up next and the cards
    // must not wait for these two. Only the active count does.
    private val tasks: Flow<Live?> = taskSource.shareIn(scope, sharing, 1).onStart { emit(null) }
    private val deadlineJobs: Flow<Live?> = operativeDeadlineJobIds(engine, listener, session, org.viewer, org.jobs)
        .shareIn(scope, sharing, 1).onStart { emit(null) }

    /** Bumped by [retry]: the rulebook is asked again. */
    private val attempts = MutableStateFlow(0)

    fun retry() {
        attempts.update { it + 1 }
    }

    /** "Wednesday 9 Dec" (`homeHeaderDayLabel`), again at each organisation midnight. Null without an answer. */
    val dayLabel: Flow<String?> = combine(sources.midnight, attempts) { now, _ -> now }
        .mapLatest { engine.homeHeaderDayLabel(it, session.timeZone) }
        .distinctUntilChanged()

    /**
     * Up next and the cards wait only for the lists they read; the tasks and deadline listeners feed the active count
     * alone, so until they answer (or when they can't) the title shows no count.
     */
    val state: Flow<HomeOverviewState> = combine(
        listOf<Flow<Any?>>(
            org.viewer, sources.organizationDocument, org.jobs, org.managers, org.operatives, org.bookings,
            org.managerBookings, org.users, tasks, deadlineJobs, sources.midnight, attempts,
        ),
    ) { it.toList() }
        .mapLatest { build(it) }
        .distinctUntilChanged()

    private suspend fun build(values: List<Any?>): HomeOverviewState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 8).map { it as Live? }
        // Only the active count reads these: not loaded yet, or no answer, leaves the count out.
        val taskRows = values[8] as? Live.Rows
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
        ))
    }
}
