package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Annual leave (RULEBOOK §9; web `lib/canonical/leaveCalendar.ts`, `leaveRequests.ts`, `annualLeaveTeam.ts`,
// `annualLeaveBalance.ts`, `bookingPerson.ts`). iOS: the `CanonicalBusinessEngine` wrappers of the same names
// (`Rulebook+AnnualLeave.swift`, `Rulebook+AnnualLeaveTeam.swift`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

/** `parseAnnualLeaveDefaults(settings.annualLeaveDefaults)`: the organisation's `{ daysPerYear, startMonth, endMonth, … }`. */
suspend fun RulebookEngine.parseAnnualLeaveDefaults(data: JsonObject?): JsonObject? =
    call("parseAnnualLeaveDefaults", args(data ?: JsonNull)).valueOrNull() as? JsonObject

/** `leaveYearBounds({ startMonth, endMonth, onDayKey })`: `{ startDayKey, endDayKey, yearKey }` of the leave year. */
suspend fun RulebookEngine.leaveYearBounds(startMonth: JsonElement, endMonth: JsonElement, onDayKey: String): JsonObject? =
    call("leaveYearBounds", args(JsonObject(mapOf("startMonth" to startMonth, "endMonth" to endMonth, "onDayKey" to JsonPrimitive(onDayKey)))))
        .valueOrNull() as? JsonObject

/**
 * `leaveRecordsForAccount(records, account, operatives)`: the leave records that are this account's (its ids, former and
 * same-email ids, its catalogue rows and its email). [account] is `{ id, email, formerIds, aliasIds }`.
 */
suspend fun RulebookEngine.leaveRecordsForAccount(records: List<JsonObject>, account: JsonObject, operatives: List<JsonObject>): List<JsonObject>? =
    call("leaveRecordsForAccount", args(JsonArray(records), account, JsonArray(operatives))).valueOrNull().objects()

/** `leaveDayKind(records, dayKey, timeZone, nonWorkingDayKeys)`: `{ kind, recordId, isLocked }` for one calendar day. */
suspend fun RulebookEngine.leaveDayKind(records: List<JsonObject>, dayKey: String, timeZone: String, nonWorkingDayKeys: List<String>): JsonObject? =
    call("leaveDayKind", args(JsonArray(records), JsonPrimitive(dayKey), JsonPrimitive(timeZone), strings(nonWorkingDayKeys))).valueOrNull() as? JsonObject

/** `leaveDaysInRange(record, { startDayKey, endDayKey }, timeZone, nonWorkingDayKeys)`: the leave days of [record] in the range. */
suspend fun RulebookEngine.leaveDaysInRange(record: JsonObject, startDayKey: String, endDayKey: String, timeZone: String, nonWorkingDayKeys: List<String>): Double? =
    (call(
        "leaveDaysInRange",
        args(record, JsonObject(mapOf("startDayKey" to JsonPrimitive(startDayKey), "endDayKey" to JsonPrimitive(endDayKey))), JsonPrimitive(timeZone), strings(nonWorkingDayKeys)),
    ).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

/** `annualLeaveTeamPeople({ viewer, people, roster })`: the people on this viewer's Team list, in input order. */
suspend fun RulebookEngine.annualLeaveTeamPeople(input: JsonObject): List<JsonObject>? =
    call("annualLeaveTeamPeople", args(input)).valueOrNull().objects()

/** `annualLeaveTeamTabVisible({ viewer, people, roster })`: admins, and anyone whose Team list is not empty. */
suspend fun RulebookEngine.annualLeaveTeamTabVisible(input: JsonObject): Boolean? =
    (call("annualLeaveTeamTabVisible", args(input)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/** `annualLeaveTeamEmptyMessage(viewer)`: the Team list's empty-state line for this viewer. */
suspend fun RulebookEngine.annualLeaveTeamEmptyMessage(viewer: JsonObject): String? =
    (call("annualLeaveTeamEmptyMessage", args(viewer)).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/** `leaveDecisionQueue(viewer, requests, roster)`: the requests waiting for this viewer's decision. */
suspend fun RulebookEngine.leaveDecisionQueue(viewer: JsonObject, requests: List<JsonObject>, roster: List<JsonObject>): List<JsonObject>? =
    call("leaveDecisionQueue", args(viewer, JsonArray(requests), JsonArray(roster))).valueOrNull().objects()

/**
 * `catalogueOperativePaySubjects(operatives, roster)`: the catalogue `operatives` rows with no account, as
 * `{ id, email, catalogueOperative: true }`. iOS adds the same rows to the Team candidates
 * (`AnnualLeavePersonBuilder.candidateRows`); `annualLeaveTeamPeople` lists them for admins.
 */
suspend fun RulebookEngine.catalogueOperativeSubjects(operatives: List<JsonObject>, roster: List<JsonObject>): List<JsonObject>? =
    call("catalogueOperativePaySubjects", args(JsonArray(operatives), JsonArray(roster))).valueOrNull().objects()

/** `rosterPeople(users).people`: the roster's people with their same-email ids (`sameEmailUserIds`). */
suspend fun RulebookEngine.rosterPeopleRows(users: List<JsonObject>): List<JsonObject>? =
    ((call("rosterPeople", args(JsonArray(users))).valueOrNull() as? JsonObject)?.get("people")).objects()

/**
 * [leaveRecordsForAccount] for many accounts in one trip to the engine (the Team calendar: iOS `teamLeaveRecords`).
 * Null if any answer is missing.
 */
suspend fun RulebookEngine.leaveRecordsForAccounts(records: List<JsonObject>, accounts: List<JsonObject>, operatives: List<JsonObject>): List<List<JsonObject>>? {
    if (accounts.isEmpty()) return emptyList()
    val recordsJson = JsonArray(records)
    val operativesJson = JsonArray(operatives)
    return batch(accounts.map { RuleCall("leaveRecordsForAccount", args(recordsJson, it, operativesJson)) })
        .map { answer -> answer.valueOrNull().objects() ?: return null }
}

/** [leaveDayKind] for many (records, day) pairs in one trip to the engine. Null if any answer is missing. */
suspend fun RulebookEngine.leaveDayKinds(asks: List<Pair<List<JsonObject>, String>>, timeZone: String, nonWorkingDayKeys: List<String>): List<JsonObject>? {
    if (asks.isEmpty()) return emptyList()
    val zone = JsonPrimitive(timeZone)
    val nonWorking = strings(nonWorkingDayKeys)
    return batch(asks.map { (records, day) -> RuleCall("leaveDayKind", args(JsonArray(records), JsonPrimitive(day), zone, nonWorking)) })
        .map { answer -> answer.valueOrNull() as? JsonObject ?: return null }
}
