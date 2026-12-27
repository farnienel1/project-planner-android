package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Warnings' unbooked-labour and annual-leave rows (RULEBOOK §5, §9, §17; parity A34). Web lib/canonical/warningRows.ts,
// leaveCoverage.ts, warningScan (`unbookedScanDays`), holidayDocuments (`labourHolidayInput`). Each wrapper names the iOS
// wrapper it mirrors. Kotlin only passes inputs and returns answers; a null return means the engine had no answer
// ("Couldn't load the rules — try again").

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/**
 * `unbookedLabourRows(input)`: one row per person short of their working day, each `{ id, operativeId, operativeName,
 * userId, personKey, dayKey, missingHours, message }`, sorted by day then name. The input is the script's
 * `UnbookedLabourInput` (`timeZone`, `startDayKey`, `endDayKey`, `includeWeekends`, `excludedUserIds`, the working-day
 * clocks, `payrollPolicy`, `weekendCoverage`, `people`, `operatives`, `bookings`, `holidays`, `scope`,
 * `bankHolidayDayKeys`). iOS: the typed wrapper `CanonicalBusinessEngine.unbookedLabourRows`
 * (`CanonicalBusinessEngine.swift` :1217); the Warnings scan calls the same export as
 * `CanonicalBusinessEngine.objectRows(function: "unbookedLabourRows", …)` in `WarningsComputation.unbookedRows`
 * (`WarningsComputation.swift` :1324).
 */
suspend fun RulebookEngine.unbookedLabourRows(input: JsonObject): List<JsonObject>? =
    call("unbookedLabourRows", args(input)).valueOrNull().objects()

/**
 * `unbookedLabourInputFromRecords(input)` (1.143.0, web `lib/canonical/unbookedLabourInput.ts`): the
 * `unbookedLabourRows` input from the records an app holds. The rulebook builds the people (`labourPersonFromUser`, with
 * the roster fold's `userIdAliases`), the roster rows (`labourRosterOperative`), the leave (`holidayRecordLabourInput`),
 * keeps only bookings that take the day (`bookingOccupiesDay`) inside `startDayKey`…`endDayKey` (organisation days), and
 * reads the working day from `payrollPolicy` / `payrollPolicyState` and `warningDetection`. In: `bookings` (labour
 * reader rows with `date` an instant: epoch ms or ISO-8601), `managerSiteBookings` (the same), `operatives`, `users`
 * (the roster as `rosterPeople` folds it), `holidays` (`parseHolidayDocument` records), `warningDetection`
 * (`parseWarningDetection`), `payrollPolicy`, `payrollPolicyState`, `startDayKey`, `endDayKey`, `timeZone`, `scope`
 * (`warningScopeFor`), `userIdAliases`, `bankHolidayDayKeys`. iOS twin: none at iOS 2fd7027 (1.133.0): iOS builds the
 * same input in Swift (`WarningsComputation.unbookedRows`).
 */
suspend fun RulebookEngine.unbookedLabourInputFromRecords(input: JsonObject): JsonObject? =
    call("unbookedLabourInputFromRecords", args(input)).valueOrNull() as? JsonObject

/**
 * `isWarningActive(row, decisions)` for each of [rows], in trips of [tripSizeCarrying] (every call carries [decisions]), so a
 * large organisation's hundreds of unbooked rows are asked in a few engine trips rather than one each. In order; null when any answer is missing. iOS:
 * `WarningResolutionStore` / `isWarningActive` per row (`WarningsService.activeWarnings`).
 */
suspend fun RulebookEngine.isWarningActiveEach(rows: List<JsonObject>, decisions: JsonObject): List<Boolean>? {
    if (rows.isEmpty()) return emptyList()
    val answers = batchInTrips(rows.map { RuleCall("isWarningActive", args(it, decisions)) }, TripSize.carrying(decisions))
    return answers.map { answer -> ((answer.valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull) ?: return null }
}

/**
 * `unbookedScanDays(input)`: the days the unbooked scan covers, `{ startDayKey, endDayKey, dayKeys, fallbackReason? }`
 * (Full week with include-weekends runs to Sunday; bank holidays and switched-off weekend days are left out of
 * `dayKeys`). iOS: `CanonicalBusinessEngine.unbookedScanDays` (`Rulebook+Warnings.swift`).
 */
suspend fun RulebookEngine.unbookedScanDays(input: JsonObject): JsonObject? =
    call("unbookedScanDays", args(input)).valueOrNull() as? JsonObject

/**
 * `labourHolidayInput(record)`: a `parseHolidayDocument` record as the unbooked scan's `LabourHoliday` (`id`, `userId`,
 * `operativeId`, the day keys, `timeSlot`, `approved`). iOS builds the same row in Swift from `HolidaySnapshot`
 * (`WarningsComputation.unbookedRows`); web calls this export (`holidayBookingLabourInput`).
 */
suspend fun RulebookEngine.labourHolidayInput(record: JsonObject): JsonObject? =
    call("labourHolidayInput", args(record)).valueOrNull() as? JsonObject

/**
 * `leaveCoverageRows(input)`: `leave_clash` ("Booked during annual leave") and `leave_cover` ("Half-day unbooked") rows
 * for approved leave inside the window, each with the rulebook's own `title`, `message` and `severity`. The input is the
 * script's `LeaveCoverageInput` (`timeZone`, the window, `day`, `includeWeekends`, `excludedUserIds`, `people`, `leave`,
 * `bookings`, `bankHolidayDayKeys`). iOS: `CanonicalBusinessEngine.leaveCoverageRows` (Warnings:
 * `WarningsComputation.leaveRows`; Daily Overview and Book labour: `Rulebook+PeopleHome.swift`).
 */
suspend fun RulebookEngine.leaveCoverageRows(input: JsonObject): List<JsonObject>? =
    call("leaveCoverageRows", args(input)).valueOrNull().objects()

/**
 * `leaveCoverageRowsForDays(input)` (1.148.0, P166): the `leave_clash` ("Booked during annual leave") and `leave_cover`
 * ("Half-day unbooked") rows of a range of organisation days, each with the rulebook's own `title`, `message` and
 * `severity`. The rulebook builds the people (`leavePeopleFrom`), keeps the bookings that take the day
 * (`bookingOccupiesDay`) inside the range and labels them (`bookingJobLabel`, `managerSiteBookingDisplayTitle`). The
 * input is `LeaveCoverageRowsForDaysInput`: `bookings` and `managerSiteBookings` with their organisation-zone `dayKey`,
 * `operatives`, `users` (the folded roster, `rosterPeople`), `userIdAliases`, `projects` (`id`, `jobNumber`,
 * `siteName`), `leave` (`labourHolidayInput` rows), `includeWeekends`, `excludedUserIds`, `payrollPolicy`,
 * `payrollPolicyState`, `startDayKey`, `endDayKey`, `timeZone`, `bankHolidayDayKeys`. iOS main cd9b924 builds the people
 * and bookings in Swift and calls `leaveCoverageRows` (`WarningsComputation.leaveRows`); the 1.148.0 hand-off moves it to
 * this export. Web: `leaveCoverageWarningsForDays`.
 */
suspend fun RulebookEngine.leaveCoverageRowsForDays(input: JsonObject): List<JsonObject>? =
    call("leaveCoverageRowsForDays", args(input)).valueOrNull().objects()

/** [labourHolidayInput] for each record, in trips ([batchInTrips]), in order. Null when any answer is missing. */
suspend fun RulebookEngine.labourHolidayInputs(records: List<JsonObject>): List<JsonObject>? {
    if (records.isEmpty()) return emptyList()
    return batchInTrips(records.map { RuleCall("labourHolidayInput", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/**
 * `isWarningRowInScope(scope, row)` for each of [rows] (`{ jobIds, personIds, email? }`), in trips of [tripSizeCarrying] (every
 * call carries [scope]), in order. Null when any answer is missing. iOS: `CanonicalBusinessEngine.isWarningRowInScope` per row
 * (`WarningsComputation.leaveRows`).
 */
suspend fun RulebookEngine.isWarningRowInScopeEach(scope: JsonObject, rows: List<JsonObject>): List<Boolean>? {
    if (rows.isEmpty()) return emptyList()
    val answers = batchInTrips(rows.map { RuleCall("isWarningRowInScope", args(scope, it)) }, TripSize.carrying(scope))
    return answers.map { answer -> ((answer.valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull) ?: return null }
}
