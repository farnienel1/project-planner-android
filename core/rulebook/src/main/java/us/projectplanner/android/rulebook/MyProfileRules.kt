package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// RULEBOOK 1.35.0 §12 "Personal figures" (web `lib/canonical/myProfileSummary.ts`): the My Profile "Your figures" card.
// iOS: `Core/Rulebook+MyProfile.swift` (`CanonicalBusinessEngine.myProfileSummary`, `myProfileBankHolidayRange`,
// `parseMyProfileSummary`) and `CanonicalBusinessEngine.formatOverviewHours`. Kotlin only passes inputs and reads the
// answers back. A null return means the engine had no answer: the card says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asNumber(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.asInt(): Int? = asNumber()?.toInt()

/** The answer of `myProfileSummary`, as the card shows it. iOS: `RulebookMyProfileSummary`. */
data class MyProfileSummary(
    /** The organisation day the figures are for. */
    val dayKey: String,
    val leave: Leave,
    /** The Monday–Sunday organisation week (`organizationWeekDayKeys`). */
    val weekStartDayKey: String,
    val weekEndDayKey: String,
    /** Worked hours booked this week, unpaid breaks taken off (two decimals). */
    val hoursThisWeek: Double,
    val openTasks: Int,
    val overdueTasks: Int,
    val tasksDueThisWeek: Int,
    val qualificationsExpired: Int,
    val qualificationsExpiringSoon: Int,
    val qualificationsTotal: Int,
    /** `lineManagerSummary(...).label`: "No line manager" / "Not set" when [lineManagers] is empty. */
    val lineManagerLabel: String,
    /** Every line manager by name (owner Q5: never "First +N more"). */
    val lineManagers: List<LineManager>,
) {
    /** `annualLeaveBalance`'s answer, the fields the card reads. iOS: `RulebookMyProfileSummary.Leave`. */
    data class Leave(
        val hasAllowance: Boolean,
        /** Days left after pending requests; null when the person has no allowance. */
        val remaining: Double?,
        val taken: Double,
        val pending: Double,
        val usedThisYear: Double,
        val startDayKey: String,
        val endDayKey: String,
    )

    /** One `lineManagerSummary` id. iOS: `RulebookMyProfileSummary.LineManager`. */
    data class LineManager(val id: String, val name: String, val resolved: Boolean)
}

/** `myProfileBankHolidayRange`'s answer: the bank-holiday days and calendar years a leave balance needs. iOS: `RulebookBankHolidayRange`. */
data class MyProfileBankHolidayRange(val startDayKey: String, val endDayKey: String, val years: List<Int>)

/**
 * RULEBOOK 1.35.0 §12 `myProfileSummary(input)`: the five figures of My Profile's "Your figures" card. [input] is the
 * shape iOS `MyProfileSummaryInput.build` passes (`nowMs`, `timeZone`, `viewer`, `user`, `roster`, `operatives`,
 * `managers`, `leaveDefaults`, `holidays`, `nonWorkingDayKeys`, `leaveAdjustments`, `leaveEmployment`, `tasks`,
 * `bookings`, `managerSiteBookings`, `policyState`). Null when the engine had no answer or the answer could not be
 * read. iOS: `CanonicalBusinessEngine.myProfileSummary`.
 */
suspend fun RulebookEngine.myProfileSummary(input: JsonObject): MyProfileSummary? =
    (call("myProfileSummary", args(input)).valueOrNull() as? JsonObject)?.let(::parseMyProfileSummary)

/**
 * Reads `myProfileSummary`'s answer (a data mapping, not a rule). iOS `parseMyProfileSummary` fills a missing field
 * with 0 or ""; Android reads a missing or mistyped figure as no answer instead, so the card never shows a made-up 0.
 */
fun parseMyProfileSummary(row: JsonObject): MyProfileSummary? {
    val leave = row["leave"] as? JsonObject ?: return null
    val hours = row["hoursThisWeek"] as? JsonObject ?: return null
    val tasks = row["tasks"] as? JsonObject ?: return null
    val qualifications = row["qualifications"] as? JsonObject ?: return null
    val manager = row["lineManager"] as? JsonObject ?: return null
    val remaining = leave["remaining"]
    return MyProfileSummary(
        dayKey = row["dayKey"].asText() ?: return null,
        leave = MyProfileSummary.Leave(
            hasAllowance = leave["hasAllowance"].asBool() ?: return null,
            remaining = if (remaining == null || remaining is JsonNull) null else remaining.asNumber() ?: return null,
            taken = leave["taken"].asNumber() ?: return null,
            pending = leave["pending"].asNumber() ?: return null,
            usedThisYear = leave["usedThisYear"].asNumber() ?: return null,
            startDayKey = leave["startDayKey"].asText() ?: return null,
            endDayKey = leave["endDayKey"].asText() ?: return null,
        ),
        weekStartDayKey = hours["startDayKey"].asText() ?: return null,
        weekEndDayKey = hours["endDayKey"].asText() ?: return null,
        hoursThisWeek = hours["hours"].asNumber() ?: return null,
        openTasks = tasks["open"].asInt() ?: return null,
        overdueTasks = tasks["overdue"].asInt() ?: return null,
        tasksDueThisWeek = tasks["dueThisWeek"].asInt() ?: return null,
        qualificationsExpired = qualifications["expired"].asInt() ?: return null,
        qualificationsExpiringSoon = qualifications["expiringSoon"].asInt() ?: return null,
        qualificationsTotal = qualifications["total"].asInt() ?: return null,
        lineManagerLabel = manager["label"].asText() ?: return null,
        lineManagers = (manager["ids"] as? JsonArray ?: return null).map { item ->
            val entry = item as? JsonObject ?: return null
            MyProfileSummary.LineManager(
                id = entry["id"].asText() ?: return null,
                name = entry["name"].asText() ?: return null,
                resolved = entry["resolved"].asBool() ?: return null,
            )
        },
    )
}

/**
 * RULEBOOK 1.35.0 `myProfileBankHolidayRange({ nowMs, timeZone, user, leaveDefaults })`: the bank-holiday days and
 * calendar years `myProfileSummary`'s leave figure needs today (the previous leave year too, for carry-over). Takes the
 * same `user` and `leaveDefaults` rows as [myProfileSummary]; iOS passes no `leaveEmployment` here
 * (`leaveBalanceBankHolidayYears`), and neither does Android. Null when the engine had no answer. iOS:
 * `CanonicalBusinessEngine.myProfileBankHolidayRange`.
 */
suspend fun RulebookEngine.myProfileBankHolidayRange(input: JsonObject): MyProfileBankHolidayRange? {
    val row = call("myProfileBankHolidayRange", args(input), memo = true).valueOrNull() as? JsonObject ?: return null
    return MyProfileBankHolidayRange(
        startDayKey = row["startDayKey"].asText() ?: return null,
        endDayKey = row["endDayKey"].asText() ?: return null,
        years = (row["years"] as? JsonArray ?: return null).map { it.asInt() ?: return null },
    )
}

/**
 * RULEBOOK 1.121.3 §6 `formatOverviewHours(hours)`: hours as Daily Overview prints them, no unit ("8", "7.5", "7.33").
 * Null when the engine had no answer. iOS: `CanonicalBusinessEngine.formatOverviewHours`.
 */
suspend fun RulebookEngine.formatOverviewHours(hours: Double): String? =
    call("formatOverviewHours", args(JsonPrimitive(hours)), memo = true).valueOrNull().asText()

/**
 * [formatOverviewHours] for many figures in one engine trip, in the order given (the same JSON per figure as the single
 * call). Null when any answer is missing or not text: never a partial list. No figures, no trip. iOS has no batch form:
 * it calls `CanonicalBusinessEngine.formatOverviewHours` once per figure.
 */
suspend fun RulebookEngine.formatOverviewHoursEach(hours: List<Double>): List<String>? {
    if (hours.isEmpty()) return emptyList()
    val answers = batch(hours.map { RuleCall("formatOverviewHours", args(JsonPrimitive(it))) })
    if (answers.size != hours.size) return null
    return answers.map { it.valueOrNull().asText() ?: return null }
}
