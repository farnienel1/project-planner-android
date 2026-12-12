package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The rulebook's `unbookedLabourRows` input (RULEBOOK §5, §9, §17) from answers Android already holds. Shape only, no
 * business meaning: every row, day, hour and word is the rulebook's. iOS twin: the payload of
 * `WarningsComputation.unbookedRows` (`CanonicalUnbookedLabourInput`); web twin: `unbookedLabourInputFromStores`
 * (`lib/warnings/unbookedLabourWarnings.ts`).
 *
 * Field by field, as iOS sends it:
 * - `timeZone`: the organisation's IANA zone (`organizationTimeZone`), never the phone's.
 * - `startDayKey` / `endDayKey`: `YYYY-MM-DD` from the scan window (`unbookedScanDays`' answer).
 * - `includeWeekends`, `excludedUserIds`, `weekendCoverage`: `parseWarningDetection`'s answer, as stored
 *   (`includeWeekendsForUnbookedLabour`, `excludedUserIdsFromUnbookedWarnings`, `weekendCoverage`).
 * - `standardPaidHours`: the rulebook's `weekdayPaidHours` for the policy; the day's clocks are the policy's own
 *   `standardDayStart`, `standardDayEnd`, `breakWindowStart`, `breakWindowEnd`; `payrollPolicy` is the whole
 *   working-hours state so each day uses the rules in effect on it.
 * - `people` and `operatives`: the rulebook's `LabourPerson` and `RosterOperative` rows, passed through untouched.
 *   They must come from the rulebook (`labourPersonFromUser`, `labourRosterOperative`); those two are not in the packed
 *   exports yet (proposal P166), so nothing builds this input for the Warnings page today (known issue #108). If web
 *   packs a rulebook version of `unbookedLabourInputFromStores` (also asked in P166), that replaces this builder.
 * - `bookings`: each labour booking reader row as `{ personId: operativeId, dayKey, kind: "operative", timeSlot,
 *   workStart: workStartTime, workEnd: workEndTime }` and each manager schedule row with `personId: userId` and
 *   `kind: "manager"`. The labour bookings passed in must be ONLY the rows the rulebook's `bookingOccupiesDay(status)`
 *   answers true for (web `unbookedLabourWarnings.ts` :88–92, iOS `isActiveStatus` in `WarningsComputation.unbookedRows`):
 *   the rule's `LabourBooking` has no status, so a cancelled booking passed in would hide the person. The caller asks
 *   the rulebook (as `WarningsData` does for clashes); this builder does not filter. Rows with no person or day are
 *   passed as given: the rule itself skips them.
 * - `holidays`: `labourHolidayInput`'s answer for each `parseHolidayDocument` record.
 * - `scope`: `warningScopeFor`'s answer; `bankHolidayDayKeys`: the region's bank holidays.
 *
 * Not sent: iOS's `saturdayCountsAsHours` / `sundayCountsAsHours`. The rule does not read them and web leaves them out;
 * iOS works them out in Swift.
 */
object UnbookedLabourInput {
    fun build(
        timeZone: String,
        startDayKey: String,
        endDayKey: String,
        /** `parseWarningDetection`'s answer. */
        detection: JsonObject,
        /** The working-hours policy for the organisation's today (`dailyOverviewSettings(...).payrollPolicy`). */
        policy: JsonObject,
        /** The working-hours state (`payrollPolicyState`), or JsonNull (the rule then reads the clocks above), as iOS. */
        policyState: JsonElement,
        /** `weekdayPaidHours(policy)`. */
        standardPaidHours: Double,
        people: List<JsonObject>,
        operatives: List<JsonObject>,
        /** Only the rows `bookingOccupiesDay(status)` keeps. */
        labourBookings: List<JsonObject>,
        managerBookings: List<JsonObject>,
        /** `labourHolidayInput`'s answers. */
        holidays: List<JsonObject>,
        /** `warningScopeFor`'s answer; null is everything. */
        scope: JsonObject?,
        bankHolidayDayKeys: List<String>,
    ): JsonObject = JsonObject(
        mapOf(
            "timeZone" to JsonPrimitive(timeZone),
            "startDayKey" to JsonPrimitive(startDayKey),
            "endDayKey" to JsonPrimitive(endDayKey),
            "includeWeekends" to (detection["includeWeekendsForUnbookedLabour"] ?: JsonPrimitive(false)),
            "excludedUserIds" to (detection["excludedUserIdsFromUnbookedWarnings"] ?: JsonArray(emptyList())),
            "standardPaidHours" to JsonPrimitive(standardPaidHours),
            "standardDayStart" to (policy["standardDayStart"] ?: JsonNull),
            "standardDayEnd" to (policy["standardDayEnd"] ?: JsonNull),
            "breakWindowStart" to (policy["breakWindowStart"] ?: JsonNull),
            "breakWindowEnd" to (policy["breakWindowEnd"] ?: JsonNull),
            "people" to JsonArray(people),
            "operatives" to JsonArray(operatives),
            "bookings" to JsonArray(labourBookings.map { booking(it, "operativeId", "operative") } + managerBookings.map { booking(it, "userId", "manager") }),
            "holidays" to JsonArray(holidays),
            "scope" to (scope ?: JsonNull),
            "payrollPolicy" to policyState,
            "weekendCoverage" to (detection["weekendCoverage"] ?: JsonNull),
            "bankHolidayDayKeys" to JsonArray(bankHolidayDayKeys.map(::JsonPrimitive)),
        ),
    )

    /** A booking reader row as the rule's `LabourBooking`: the person's id under `personId`, the kind, the slot and clocks. */
    internal fun booking(row: JsonObject, personField: String, kind: String): JsonObject = JsonObject(
        mapOf(
            "personId" to (row[personField] ?: JsonNull),
            "dayKey" to (row["dayKey"] ?: JsonNull),
            "kind" to JsonPrimitive(kind),
            "timeSlot" to (row["timeSlot"] ?: JsonNull),
            "workStart" to (row["workStartTime"] ?: JsonNull),
            "workEnd" to (row["workEndTime"] ?: JsonNull),
        ),
    )
}
