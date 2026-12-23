package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The input of the rulebook's `unbookedLabourInputFromRecords` (RULEBOOK §5, 1.143.0; web
 * `lib/canonical/unbookedLabourInput.ts` `UnbookedRecordsInput`) from the records Android already holds, passed as they
 * are. Shape only: the rulebook builds the people, the roster rows and the leave, keeps only the bookings that take the
 * day (`bookingOccupiesDay`) inside the window, and reads the working day itself; then `unbookedLabourRows` decides who
 * is unbooked. Before 1.143.0 Android had its own field-by-field builder of `unbookedLabourRows`' input here (known
 * issue #108, P166); it is gone, so there is one path.
 *
 * The one change to a record: each booking reader row (`parseBookingDocument`, `parseManagerSiteBookingDocument`) gives
 * its stored instant as `dateMs`; the rule reads it as `date` (an instant, epoch ms accepted), so `date` is added with
 * the same value. Nothing else is read, renamed or left out.
 */
object UnbookedLabourInput {
    fun records(
        timeZone: String,
        /** The scan's first and last organisation day (`unbookedScanDays`' `startDayKey` / `endDayKey`). */
        startDayKey: String,
        endDayKey: String,
        /** Labour bookings as their reader gives them. */
        bookings: List<JsonObject>,
        /** Manager site bookings as their reader gives them. */
        managerSiteBookings: List<JsonObject>,
        /** `operatives` rows as their reader gives them. */
        operatives: List<JsonObject>,
        /** The roster as `rosterPeople(users).people` folds it (one per email). */
        users: List<JsonObject>,
        /** `rosterPeople(users).userIdAliases`. */
        userIdAliases: JsonObject,
        /** `parseHolidayDocument` records. */
        holidays: List<JsonObject>,
        /** `parseWarningDetection`'s answer. */
        warningDetection: JsonObject,
        /** Today's working hours (`dailyOverviewSettings(...).payrollPolicy`). */
        payrollPolicy: JsonElement,
        /** The working-hours state (`dailyOverviewSettings(...).payrollPolicyState`), or JsonNull. */
        payrollPolicyState: JsonElement,
        /** `warningScopeFor`'s answer. */
        scope: JsonObject?,
        /** The region's bank holidays. */
        bankHolidayDayKeys: List<String>,
    ): JsonObject = JsonObject(
        mapOf(
            "timeZone" to JsonPrimitive(timeZone),
            "startDayKey" to JsonPrimitive(startDayKey),
            "endDayKey" to JsonPrimitive(endDayKey),
            "bookings" to JsonArray(bookings.map(::withDate)),
            "managerSiteBookings" to JsonArray(managerSiteBookings.map(::withDate)),
            "operatives" to JsonArray(operatives),
            "users" to JsonArray(users),
            "userIdAliases" to userIdAliases,
            "holidays" to JsonArray(holidays),
            "warningDetection" to warningDetection,
            "payrollPolicy" to payrollPolicy,
            "payrollPolicyState" to payrollPolicyState,
            "scope" to (scope ?: JsonNull),
            "bankHolidayDayKeys" to JsonArray(bankHolidayDayKeys.map(::JsonPrimitive)),
        ),
    )

    /** A reader row with its stored instant also under `date` (the rule's name for it). */
    internal fun withDate(row: JsonObject): JsonObject = JsonObject(row + ("date" to (row["dateMs"] ?: JsonNull)))
}
