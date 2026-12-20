package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Home's navy header and light sheet, read only (RULEBOOK §6 `homeHeaderDayLabel`, §21 `activeJobsCount`, §23
// `homeUpNextRows`, `homeUpNextBookerName`, `homePendingTasks`, §34 `homeTaskLimitBanner`, §11
// `isAdminOutsideOperativeMode`, `rosterPersonName`). Web `lib/canonical/englishText.ts`,
// `worksLists.ts`, `homeUpNext.ts`, `roles.ts`, `roster.ts`. Kotlin only passes inputs and returns answers. A null
// return means the engine had no answer: the screen says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()

/**
 * `homeHeaderDayLabel(atMs, timeZone)`: Home's date line, "Wednesday 9 Dec", in fixed English words on the
 * organisation's day. Web: `HomeScreen` through `lib/ios-parity/londonTime.ts`. iOS has no wrapper yet: `HomeView`
 * `todayWeekdayLine` formats `Date()` in Swift with the phone's zone (proposal: call this export instead).
 */
suspend fun RulebookEngine.homeHeaderDayLabel(atMs: Long, timeZone: String): String? =
    call("homeHeaderDayLabel", args(JsonPrimitive(atMs), JsonPrimitive(timeZone))).valueOrNull().str()

/**
 * `activeJobsCount(jobs, viewer, context, now, timeZone)`: Home's "N active projects": projects and small works
 * together that the viewer sees (`visibleJobs`) and that are active today in the organisation's zone, the same jobs
 * the lists show under Active. [viewer] is the read plans' `JobAccessViewer`; [context] the lists' visibility context
 * (`managers`, `operatives`, `bookings`, `managerSiteBookings`, `tasks`, `deadlineJobIds`); [now] an ISO-8601 moment.
 * iOS: `CanonicalBusinessEngine.activeJobsCount` (`WorkAccess.homeActiveProjectCount`).
 */
suspend fun RulebookEngine.activeJobsCount(
    jobs: List<JsonObject>,
    viewer: JsonObject,
    context: JsonObject,
    now: String,
    timeZone: String,
): Int? = call(
    "activeJobsCount",
    args(JsonArray(jobs), viewer, context, JsonPrimitive(now), JsonPrimitive(timeZone)),
).valueOrNull().int()

/** One `homeUpNextRows` row. iOS: `RulebookHomeUpNextRow`. */
data class UpNextRow(
    /** The booking's document id. */
    val id: String,
    /** `labour` (a `bookings` row) or `manager` (a `managerSiteBookings` row). */
    val kind: String,
    /** The organisation day, `YYYY-MM-DD`. */
    val dayKey: String,
    val startMinutes: Int,
    /** "07:30". */
    val startText: String,
    /** "07:30–16:00", or empty when the slot has no times that day. */
    val timeRange: String,
)

/** One day of `homeUpNextRows.days`. */
data class UpNextDay(val dayKey: String, val rows: List<UpNextRow>)

private fun JsonObject.upNextRow(): UpNextRow? = UpNextRow(
    id = this["id"].str() ?: return null,
    kind = this["kind"].str() ?: return null,
    dayKey = this["dayKey"].str() ?: return null,
    startMinutes = this["startMinutes"].int() ?: return null,
    startText = this["startText"].str() ?: return null,
    timeRange = this["timeRange"].str() ?: return null,
)

/**
 * `homeUpNextRows({ nowMs, timeZone, viewer, roster, operatives, bookings, managerSiteBookings, policy, limit,
 * minDistinctDays })` → its `days`: the signed-in person's labour and manager site bookings from today on (organisation
 * day), matched under every id they go by, in start order, grouped by the first `minDistinctDays` days. iOS:
 * `CanonicalBusinessEngine.homeUpNextRows` (`HomeUpNextSupport.upcomingDaySections`).
 */
suspend fun RulebookEngine.homeUpNextRows(input: JsonObject): List<UpNextDay>? {
    val answer = call("homeUpNextRows", args(input)).valueOrNull() as? JsonObject ?: return null
    val days = answer["days"] as? JsonArray ?: return null
    return days.map { day ->
        val obj = day as? JsonObject ?: return null
        val rows = obj["rows"] as? JsonArray ?: return null
        UpNextDay(
            dayKey = obj["dayKey"].str() ?: return null,
            rows = rows.map { (it as? JsonObject)?.upNextRow() ?: return null },
        )
    }
}

/**
 * `isAdminOutsideOperativeMode(user)`: an admin or super admin (stored flags or role), never in operative mode. Home's
 * Site map card. iOS: `CanonicalBusinessEngine.overtimeDeciderIsAdmin` calls the same export; Home itself still checks
 * `!isOperativeMode() && hasAdminAccess()` in Swift (`UserStore`, proposal: call this export).
 */
suspend fun RulebookEngine.isAdminOutsideOperativeMode(user: JsonObject): Boolean? =
    call("isAdminOutsideOperativeMode", args(user)).valueOrNull().bool()

/**
 * `rosterPersonName(profile)`: "First Surname", else the stored name or display name (empty when none). Who wrote a
 * task (`TaskEditor`). Home's Up next booker is `homeUpNextBookerName` since 1.127.0 (P213).
 */
suspend fun RulebookEngine.rosterPersonName(profile: JsonObject): String? =
    call("rosterPersonName", args(profile)).valueOrNull().str()

// MARK: - Today's overview figures (RULEBOOK 1.124.0 §23, web `lib/canonical/homeOverview.ts`, `homeCards.ts`)

private val homeFigureKeys = listOf(
    "tasksDueToday", "tasksDueThisWeek", "tasksOverdue", "outstandingTasksAllUsers",
    "managersOnSiteToday", "peopleOnSiteToday", "operativesOnALToday", "managersOnALToday",
)

/**
 * `homeOverviewMetrics(input)`: Home's figures on the organisation day, each person once under every id they go by
 * (`{ dayKey, tasksDueToday, tasksDueThisWeek, tasksOverdue, outstandingTasksAllUsers, operativesOnSiteToday,
 * managersOnSiteToday, peopleOnSiteToday, operativesOnALToday, managersOnALToday }`). The answer is passed on as the
 * rulebook gave it (to `homeOverviewPills` and `homeOverviewMetricValue`); null when a figure is missing. iOS:
 * `CanonicalBusinessEngine.homeOverviewMetrics` (`HomeView.HomeOverviewMetrics.compute`).
 */
suspend fun RulebookEngine.homeOverviewMetrics(input: JsonObject): JsonObject? {
    val answer = call("homeOverviewMetrics", args(input)).valueOrNull() as? JsonObject ?: return null
    return answer.takeIf { figures -> homeFigureKeys.all { figures[it].int() != null } }
}

/** One of Home's three figures (`homeOverviewPills`). [value] null: no number yet (the warnings scan is running). */
data class HomeOverviewPill(val id: String, val title: String, val value: Int?)

private fun JsonElement?.pill(): HomeOverviewPill? {
    val row = this as? JsonObject ?: return null
    val value = row["value"]
    return HomeOverviewPill(
        id = row["id"].str() ?: return null,
        title = row["title"].str() ?: return null,
        value = if (value == null || value is JsonNull) null else value.int() ?: return null,
    )
}

private fun Int?.orJsonNull(): JsonElement = this?.let(::JsonPrimitive) ?: JsonNull

/**
 * `homeOverviewPills({ operative, admin, chosen, figures, warningsCount, assignedTasksCount })`: the three figures an
 * operative, an admin (their chosen metrics, `homeOverviewChosenMetrics`) or anyone else sees, with their titles.
 * [figures] is `homeOverviewMetrics`' answer; [warningsCount] null while the scan runs; [assignedTasksCount] is
 * `homePendingTasks`' count (P208), null while it has none. iOS: none yet (`HomeView.overviewMetricPillsRow` picks in Swift; iOS is
 * on 1.122.3).
 */
suspend fun RulebookEngine.homeOverviewPills(
    operative: Boolean,
    admin: Boolean,
    chosen: List<String>?,
    figures: JsonObject,
    warningsCount: Int?,
    assignedTasksCount: Int?,
): List<HomeOverviewPill>? {
    val input = JsonObject(mapOf(
        "operative" to JsonPrimitive(operative),
        "admin" to JsonPrimitive(admin),
        "chosen" to (chosen?.let { list -> JsonArray(list.map(::JsonPrimitive)) } ?: JsonNull),
        "figures" to figures,
        "warningsCount" to warningsCount.orJsonNull(),
        "assignedTasksCount" to assignedTasksCount.orJsonNull(),
    ))
    val rows = call("homeOverviewPills", args(input)).valueOrNull() as? JsonArray ?: return null
    return rows.map { it.pill() ?: return null }
}

/**
 * `homeTodayStatus(pills)`: "Heads up" when a shown figure that asks for attention is above 0, else "On track". iOS:
 * none yet (`HomeView.todayOverviewIsHeadsUp` decides in Swift).
 */
suspend fun RulebookEngine.homeTodayStatus(pills: List<HomeOverviewPill>): String? =
    call("homeTodayStatus", args(JsonArray(pills.map { pill ->
        JsonObject(mapOf("id" to JsonPrimitive(pill.id), "title" to JsonPrimitive(pill.title), "value" to pill.value.orJsonNull()))
    }))).valueOrNull().str()

/**
 * `homeWarningsStatusLabel(count)`: the Warnings chip's words, "Scanning…" while [count] is null, "All clear", else
 * "N active". iOS: none yet (`WarningsDisplayPhase.homePillValue` says "Checking…" in Swift).
 */
suspend fun RulebookEngine.homeWarningsStatusLabel(count: Int?): String? =
    call("homeWarningsStatusLabel", args(count.orJsonNull())).valueOrNull().str()

/**
 * `homeOverviewChosenMetrics(stored)`: an admin's figures from what this phone stored (known ids once each, at most
 * `HOME_OVERVIEW_METRICS_MAX`; none → `DEFAULT_ADMIN_OVERVIEW_METRICS`). iOS: none yet
 * (`HomeView.loadPersistedAdminOverviewMetricsIfNeeded` cleans the list in Swift).
 */
suspend fun RulebookEngine.homeOverviewChosenMetrics(stored: List<String>?): List<String>? {
    val list = stored?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull
    val answer = call("homeOverviewChosenMetrics", args(list)).valueOrNull() as? JsonArray ?: return null
    return answer.map { it.str() ?: return null }
}

/**
 * `homeOverviewMetricValue(id, figures, warningsCount)`: one metric's number for the customise sheet's "Current:" line.
 * The answer's value is null for warnings while the scan runs; the whole answer is null when the engine had none. iOS:
 * none yet (`HomeView.overviewMetricValueString`).
 */
suspend fun RulebookEngine.homeOverviewMetricValue(id: String, figures: JsonObject, warningsCount: Int?): Maybe<Int>? {
    val value = call("homeOverviewMetricValue", args(JsonPrimitive(id), figures, warningsCount.orJsonNull())).valueOrNull() ?: return null
    if (value is JsonNull) return Maybe(null)
    return Maybe(value.int() ?: return null)
}

/** One metric an admin may choose: its id, the picker's title and the figure's title. */
data class HomeOverviewMetricChoice(val id: String, val catalogTitle: String, val pillTitle: String)

/** The metric catalogue and how many may be shown, from the rulebook's constants. */
data class HomeOverviewCatalog(val metrics: List<HomeOverviewMetricChoice>, val max: Int)

/**
 * `HOME_OVERVIEW_METRIC_IDS` (in order) with `HOME_OVERVIEW_CATALOG_TITLES` and `HOME_OVERVIEW_PILL_TITLES`, and
 * `HOME_OVERVIEW_METRICS_MAX`: the "Dashboard metrics" sheet's rows. Null when any is missing. iOS: none yet
 * (`HomeOverviewMetricID.allCases`, `catalogTitle`, `compactPillTitle` and the 3 are Swift).
 */
suspend fun RulebookEngine.homeOverviewCatalog(): HomeOverviewCatalog? {
    val answers = batch(listOf("HOME_OVERVIEW_METRIC_IDS", "HOME_OVERVIEW_CATALOG_TITLES", "HOME_OVERVIEW_PILL_TITLES", "HOME_OVERVIEW_METRICS_MAX")
        .map { RuleCall(it, JsonArray(emptyList()), constant = true) })
    val ids = answers[0].valueOrNull() as? JsonArray ?: return null
    val catalog = answers[1].valueOrNull() as? JsonObject ?: return null
    val pills = answers[2].valueOrNull() as? JsonObject ?: return null
    val max = answers[3].valueOrNull().int() ?: return null
    val metrics = ids.map { raw ->
        val id = raw.str() ?: return null
        HomeOverviewMetricChoice(id, catalog[id].str() ?: return null, pills[id].str() ?: return null)
    }
    return HomeOverviewCatalog(metrics, max)
}

/**
 * `homeOverviewMetricsStorageKey(uid)`: where this phone keeps an admin's chosen figures, `homeOverviewMetrics.v1.{uid}`
 * (the key iOS uses in `UserDefaults`; iOS builds it in Swift, `HomeView.adminOverviewStorageKey`).
 */
suspend fun RulebookEngine.homeOverviewMetricsStorageKey(uid: String): String? =
    call("homeOverviewMetricsStorageKey", args(JsonPrimitive(uid))).valueOrNull().str()

/**
 * `dailyOverviewScopeFor({ viewer, roster, people, operatives, enforced })`: whose rows the viewer's Daily Overview (and
 * so Home's on-site and on-leave figures) count: `{ kind: 'all' }` or their team. iOS:
 * `CanonicalBusinessEngine.dailyOverviewScopeFor` (`DailyOverviewScopeSupport.scope`).
 */
suspend fun RulebookEngine.dailyOverviewScopeFor(input: JsonObject): JsonObject? =
    call("dailyOverviewScopeFor", args(input)).valueOrNull() as? JsonObject

// MARK: - Up next words (RULEBOOK 1.124.0 §23)

/** An Up next row's two lines. */
data class HomeUpNextText(val title: String, val subtitle: String)

private fun JsonElement?.rowText(): HomeUpNextText? {
    val row = this as? JsonObject ?: return null
    return HomeUpNextText(row["title"].str() ?: return null, row["subtitle"].str() ?: return null)
}

/**
 * `homeUpNextDayHeading(dayKey)`: "Monday 11th May" in fixed English words; empty for a bad key. iOS: none yet
 * (`HomeUpNextSupport.dayHeadingWithOrdinal` formats in Swift).
 */
suspend fun RulebookEngine.homeUpNextDayHeading(dayKey: String): String? =
    call("homeUpNextDayHeading", args(JsonPrimitive(dayKey))).valueOrNull().str()

/**
 * `homeUpNextManagerRowText({ booking, siteNameByJobId, startText, timeRange })`: a manager schedule row's place
 * ("Office", "Working from home", the job's site name…) and "{start} · {time range or slot}". iOS: none yet
 * (`HomeUpNextSupport.managerLocationTitle` in Swift).
 */
suspend fun RulebookEngine.homeUpNextManagerRowText(
    booking: JsonObject,
    siteNameByJobId: Map<String, String>,
    startText: String,
    timeRange: String,
): HomeUpNextText? = call("homeUpNextManagerRowText", args(JsonObject(mapOf(
    "booking" to booking,
    "siteNameByJobId" to JsonObject(siteNameByJobId.mapValues { JsonPrimitive(it.value) }),
    "startText" to JsonPrimitive(startText),
    "timeRange" to JsonPrimitive(timeRange),
)))).valueOrNull().rowText()

/**
 * `homeUpNextLabourRowText({ job, startText, bookedByName })`: a labour row's job ("Scheduled work" for a job with no
 * name, `bookingJobLabel` for a missing one) and "{start} · {job number} · {booked by}". [job] null: the job isn't
 * loaded. iOS: none yet (`HomeUpNextSupport` joins the words in Swift).
 */
suspend fun RulebookEngine.homeUpNextLabourRowText(job: JsonObject?, startText: String, bookedByName: String): HomeUpNextText? =
    call("homeUpNextLabourRowText", args(JsonObject(mapOf(
        "job" to (job ?: JsonNull),
        "startText" to JsonPrimitive(startText),
        "bookedByName" to JsonPrimitive(bookedByName),
    )))).valueOrNull().rowText()

// MARK: - Up next booker, Tasks count and task limit (RULEBOOK 1.126.0–1.127.0 §23, §34; P208, P209, P213)

/**
 * `homeUpNextBookerName(bookedBy, users)`: who booked an Up next row: the stored name or email as stored; for an older
 * booking that stores a users id, that person's name (`rosterPersonName`), else the part of their email before "@";
 * empty for an id nobody has. [users] are the users rows as read (their ids and `formerUserIds`). iOS: none yet
 * (`HomeUpNextSupport.displayName` in Swift).
 */
suspend fun RulebookEngine.homeUpNextBookerName(bookedBy: String?, users: List<JsonObject>): String? =
    call("homeUpNextBookerName", args(bookedBy?.let(::JsonPrimitive) ?: JsonNull, JsonArray(users))).valueOrNull().str()

/** `homePendingTasks`' answer: the Tasks chip's words ("5 pending") and the count behind them. */
data class HomePendingTasks(val count: Int, val label: String)

/**
 * `homePendingTasks({ user, viewer, roster, operatives, managers, tasks, leave, qualifications })`: the person's own
 * open tasks, plus an operative's qualifications expired or expiring within a month, or everyone else's leave requests
 * they may decide. iOS: none yet (`HomeView.assignedTasksCount` adds the same three in Swift).
 */
suspend fun RulebookEngine.homePendingTasks(input: JsonObject): HomePendingTasks? {
    val answer = call("homePendingTasks", args(input)).valueOrNull() as? JsonObject ?: return null
    return HomePendingTasks(answer["count"].int() ?: return null, answer["label"].str() ?: return null)
}

/** One full job on the task-limit banner: its id and the rulebook's line ("C123: Delete first 50 completed tasks…"). */
data class HomeTaskLimitRow(val jobId: String, val text: String)

/** `homeTaskLimitBanner`'s banner: its title, at most three rows, and "And 2 more projects..." when there are more. */
data class HomeTaskLimitBanner(val title: String, val rows: List<HomeTaskLimitRow>, val moreText: String?)

/**
 * `homeTaskLimitBanner({ user, jobs, tasks })`: Home's banner for admins and super admins when a project or small works
 * holds `JOB_TASK_LIMIT` tasks. [tasks] is every task of the organisation (the session's tasks listener), never only the
 * visible ones. The answer's value is null when there is no banner; the whole answer is null when the engine had none.
 * iOS: none yet (`HomeView.taskLimitWarningBanner` counts projects only, in Swift).
 */
suspend fun RulebookEngine.homeTaskLimitBanner(user: JsonObject, jobs: List<JsonObject>, tasks: List<JsonObject>): Maybe<HomeTaskLimitBanner>? {
    val input = JsonObject(mapOf("user" to user, "jobs" to JsonArray(jobs), "tasks" to JsonArray(tasks)))
    val answer = call("homeTaskLimitBanner", args(input)).valueOrNull() ?: return null
    if (answer is JsonNull) return Maybe(null)
    val banner = answer as? JsonObject ?: return null
    val rows = banner["rows"] as? JsonArray ?: return null
    val more = banner["moreText"]
    return Maybe(HomeTaskLimitBanner(
        title = banner["title"].str() ?: return null,
        rows = rows.map { raw ->
            val row = raw as? JsonObject ?: return null
            HomeTaskLimitRow(row["jobId"].str() ?: return null, row["text"].str() ?: return null)
        },
        moreText = if (more == null || more is JsonNull) null else more.str() ?: return null,
    ))
}
