package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Home's navy header and light sheet, read only (RULEBOOK §6 `homeHeaderDayLabel`, §21 `activeJobsCount`, §23
// `homeUpNextRows`, §11 `isAdminOutsideOperativeMode`, `rosterPersonName`). Web `lib/canonical/englishText.ts`,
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
 * `rosterPersonName(profile)`: "First Surname", else the stored name or display name (empty when none). Home's Up next
 * booker. iOS: none (`HomeUpNextSupport.displayName` joins the names in Swift and falls back to the email's first part).
 */
suspend fun RulebookEngine.rosterPersonName(profile: JsonObject): String? =
    call("rosterPersonName", args(profile)).valueOrNull().str()
