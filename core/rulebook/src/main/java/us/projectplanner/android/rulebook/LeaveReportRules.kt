package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The Annual leave report (RULEBOOK §9; web `lib/canonical/leaveReport.ts`, `annualLeaveBalance.ts`) and the person
// rows it is read for. iOS: `CanonicalBusinessEngine.leaveReportYears` / `leaveReportRows` (`Rulebook+Money.swift`),
// `annualLeaveReportYearMonths` (`Rulebook+TimesheetLateExtras.swift`) and `GhostRulebook.dedupeKey`
// (`personDedupeKey`). Kotlin only passes inputs.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

// `annualLeaveEmploymentInput` is in LeaveRules.kt (known issue #110: one wrapper per rule).

/**
 * `annualLeaveReportYearMonths({ annualLeaveEnabled, startMonth, endMonth, orgStartMonth, orgEndMonth, onDayKey,
 * timeZone, employment })`: `{ startMonth, endMonth }` of the leave year the report counts (the balance's).
 */
suspend fun RulebookEngine.annualLeaveReportYearMonths(input: JsonObject): JsonObject? =
    call("annualLeaveReportYearMonths", args(input)).valueOrNull() as? JsonObject

/**
 * `leaveReportFirstDayKey({ employmentStartDayKey, records, todayDayKey })` (1.133.0, P29 pt 3, web's rule moved to
 * `lib/canonical/leaveReport.ts`): the report's earliest day, the earlier of the person's start date and their oldest
 * leave record's `startDayKey`, else [todayDayKey]. [recordStartDayKeys] are the person's records' first days
 * (`leaveRecordsForAccount`). iOS twin: `CanonicalBusinessEngine.leaveReportFirstDayKey(employmentStartDayKey:
 * recordStartDayKeys:todayDayKey:)` (`Rulebook+OwnLeave.swift`). Null without an answer.
 */
suspend fun RulebookEngine.leaveReportFirstDayKey(employmentStartDayKey: String?, recordStartDayKeys: List<String>, todayDayKey: String): String? =
    (call("leaveReportFirstDayKey", args(JsonObject(mapOf(
        "employmentStartDayKey" to (employmentStartDayKey?.let(::JsonPrimitive) ?: JsonNull),
        "records" to JsonArray(recordStartDayKeys.map { JsonObject(mapOf("startDayKey" to JsonPrimitive(it))) }),
        "todayDayKey" to JsonPrimitive(todayDayKey),
    )))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/** `leaveReportYears({ firstDayKey, todayDayKey, startMonth })`: the leave years the report offers, newest first. */
suspend fun RulebookEngine.leaveReportYears(firstDayKey: String?, todayDayKey: String, startMonth: JsonElement): List<JsonObject>? =
    call("leaveReportYears", args(JsonObject(mapOf(
        "firstDayKey" to (firstDayKey?.let(::JsonPrimitive) ?: JsonNull),
        "todayDayKey" to JsonPrimitive(todayDayKey),
        "startMonth" to startMonth,
    )))).valueOrNull().objects()

/**
 * `leaveReportRows({ records, personIds, onDayKey, startMonth, timeZone, nonWorkingDayKeys })`: the approved leave of
 * the leave year holding [onDayKey], `{ startDayKey, endDayKey, yearKey, rows: [{ id, startDayKey, endDayKey, timeSlot,
 * status, days }], totalDays }`.
 */
suspend fun RulebookEngine.leaveReportRows(
    records: List<JsonObject>,
    personIds: List<String>,
    onDayKey: String,
    startMonth: JsonElement,
    timeZone: String,
    nonWorkingDayKeys: List<String>,
): JsonObject? =
    call("leaveReportRows", args(JsonObject(mapOf(
        "records" to JsonArray(records),
        "personIds" to JsonArray(personIds.map(::JsonPrimitive)),
        "onDayKey" to JsonPrimitive(onDayKey),
        "startMonth" to startMonth,
        "timeZone" to JsonPrimitive(timeZone),
        "nonWorkingDayKeys" to JsonArray(nonWorkingDayKeys.map(::JsonPrimitive)),
    )))).valueOrNull() as? JsonObject

/** `personDedupeKey({ id, email })` for many people, in trips of [READ_EACH_PER_TRIP]: the email, else `id:` and the id. Null if any is missing. */
suspend fun RulebookEngine.personDedupeKeys(people: List<JsonObject>): List<String>? {
    if (people.isEmpty()) return emptyList()
    return batchInTrips(people.map { RuleCall("personDedupeKey", args(it)) })
        .map { answer -> (answer.valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
}

/**
 * `canViewAnnualLeaveAdjustments(viewer, subject, roster)`: whether [viewer] may see [subject]'s leave history (the
 * subject themself, an admin, or one of the subject's line managers). Gates the Annual leave report, as web
 * `OperativeAnnualLeaveCalendar` does. iOS: `CanonicalBusinessEngine.canViewAnnualLeaveAdjustments`
 * (`Rulebook+AnnualLeaveTeam.swift`). [viewer] is `{ id, email, formerUserIds, sameEmailUserIds, role }` (the leave
 * Team's viewer), [subject] a users row, [roster] the organisation's users rows. Null with no answer.
 */
suspend fun RulebookEngine.canViewAnnualLeaveAdjustments(viewer: JsonObject, subject: JsonObject, roster: List<JsonObject>): Boolean? =
    (call("canViewAnnualLeaveAdjustments", args(viewer, subject, JsonArray(roster))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()
