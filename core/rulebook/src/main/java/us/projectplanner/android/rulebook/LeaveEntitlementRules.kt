package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

// The leave entitlement editor on Edit user (parity A64; RULEBOOK §4.4). Web lib/canonical/annualLeaveBalance.ts
// (`leaveYearEndMonth`, `leaveYearStartMonth`). iOS: `AnnualLeaveEntitlementEditor`. A null return is "no answer".

/** A leave year's first and last month (1–12). */
data class LeaveYearMonths(val start: Int, val end: Int)

private suspend fun RulebookEngine.month(function: String, month: Int): Int? =
    (call(function, JsonArray(listOf(JsonPrimitive(month)))).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

/** The 12-month leave year starting in [startMonth] (`leaveYearEndMonth`). iOS: `CanonicalBusinessEngine.leaveYearEndMonth(startMonth:)`. */
suspend fun RulebookEngine.leaveYearFrom(startMonth: Int): LeaveYearMonths? =
    month("leaveYearEndMonth", startMonth)?.let { LeaveYearMonths(startMonth, it) }

/** The 12-month leave year ending in [endMonth] (`leaveYearStartMonth`). iOS: `CanonicalBusinessEngine.leaveYearStartMonth(endingIn:)`. */
suspend fun RulebookEngine.leaveYearTo(endMonth: Int): LeaveYearMonths? =
    month("leaveYearStartMonth", endMonth)?.let { LeaveYearMonths(it, endMonth) }
