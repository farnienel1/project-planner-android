package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The Annual leave report (RULEBOOK §9; web `lib/canonical/leaveReport.ts`, `annualLeaveBalance.ts`) and the person
// rows it is read for. iOS: `CanonicalBusinessEngine.leaveReportYears` / `leaveReportRows` (`Rulebook+Money.swift`),
// `annualLeaveReportYearMonths` (`Rulebook+TimesheetLateExtras.swift`), `annualLeaveEmploymentInput`
// (`Rulebook+AnnualLeaveTeam.swift`) and `GhostRulebook.dedupeKey` (`personDedupeKey`). Kotlin only passes inputs.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/** The answer of a rule that may answer JSON `null` on purpose (kept apart from "no answer"). */
sealed interface NullableAnswer {
    data object NoAnswer : NullableAnswer
    data class Value(val json: JsonObject?) : NullableAnswer
}

/**
 * `annualLeaveEmploymentInput({ person, payProfile: { fields } | null, privatePay, payProfileRead })`: the employment
 * input of the person's leave year. `Value(null)` when the pay profile could not be read (count the whole year), as
 * iOS `AnnualLeaveEmploymentModel`.
 */
suspend fun RulebookEngine.annualLeaveEmploymentInput(person: JsonObject, payProfileFields: JsonObject?, privatePay: Boolean, payProfileRead: Boolean): NullableAnswer {
    val input = JsonObject(mapOf(
        "person" to person,
        "payProfile" to (payProfileFields?.let { JsonObject(mapOf("fields" to it)) } ?: JsonNull),
        "privatePay" to JsonPrimitive(privatePay),
        "payProfileRead" to JsonPrimitive(payProfileRead),
    ))
    return when (val answer = call("annualLeaveEmploymentInput", args(input)).valueOrNull()) {
        null -> NullableAnswer.NoAnswer
        is JsonNull -> NullableAnswer.Value(null)
        is JsonObject -> NullableAnswer.Value(answer)
        else -> NullableAnswer.NoAnswer
    }
}

/**
 * `annualLeaveReportYearMonths({ annualLeaveEnabled, startMonth, endMonth, orgStartMonth, orgEndMonth, onDayKey,
 * timeZone, employment })`: `{ startMonth, endMonth }` of the leave year the report counts (the balance's).
 */
suspend fun RulebookEngine.annualLeaveReportYearMonths(input: JsonObject): JsonObject? =
    call("annualLeaveReportYearMonths", args(input)).valueOrNull() as? JsonObject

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

/** `personDedupeKey({ id, email })` for many people in one trip: the email, else `id:` and the id. Null if any is missing. */
suspend fun RulebookEngine.personDedupeKeys(people: List<JsonObject>): List<String>? {
    if (people.isEmpty()) return emptyList()
    return batch(people.map { RuleCall("personDedupeKey", args(it)) })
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
