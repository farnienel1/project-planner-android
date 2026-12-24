package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * `weekendCountsAsHours(weekend, policy)` (RULEBOOK 1.49.0 §4.3): the hours a weekend day's window counts as: the
 * weekday paid day of [policy] with "Same as Monday–Friday", else the stored number, else the rulebook's default. iOS:
 * `CanonicalBusinessEngine.weekendCountsAsHours(_:policy:)`. Null: no answer.
 */
suspend fun RulebookEngine.weekendCountsAsHours(weekend: JsonObject, policy: JsonObject): Double? =
    (call("weekendCountsAsHours", JsonArray(listOf(weekend, policy))).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/**
 * `weekendBreakFor(policy, weekend)` (RULEBOOK 1.19.0 §4.3): `{ paid, minutes, start, end }`, that weekend day's lunch
 * break with the weekday one for whatever it does not store. iOS: `CanonicalBusinessEngine.weekendBreakFor`.
 */
suspend fun RulebookEngine.weekendBreakFor(policy: JsonObject, weekend: JsonObject): JsonObject? =
    call("weekendBreakFor", JsonArray(listOf(policy, weekend))).valueOrNull() as? JsonObject

/**
 * `weekendDayRateNote(policy, "saturday" | "sunday")` (RULEBOOK 1.49.0): what a day rate pays for the window; null when the
 * day has no window. iOS: `CanonicalBusinessEngine.weekendDayRateNote`.
 */
suspend fun RulebookEngine.weekendDayRateNote(policy: JsonObject, weekday: String): String? =
    (call("weekendDayRateNote", JsonArray(listOf(policy, JsonPrimitive(weekday)))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `weekendCountsAsCopy("saturday" | "sunday")` (RULEBOOK 1.49.0 §4.3): `{ label, sameAsWeekdayLabel, dayName }`, the words
 * of the "Counts as" box and its "Same as Monday–Friday" switch. iOS: `CanonicalBusinessEngine.weekendCountsAsCopy`.
 */
suspend fun RulebookEngine.weekendCountsAsCopy(weekday: String): JsonObject? =
    call("weekendCountsAsCopy", JsonArray(listOf(JsonPrimitive(weekday)))).valueOrNull() as? JsonObject

/**
 * `weekendCountsAsMax(policy)`: the most a window may count as, on the half-hour grid; "Same as Monday–Friday" turned off
 * starts there. The number as the script gave it, to be stored. iOS: `CanonicalBusinessEngine.weekendCountsAsMax`.
 */
suspend fun RulebookEngine.weekendCountsAsMax(policy: JsonObject): JsonPrimitive? =
    call("weekendCountsAsMax", JsonArray(listOf(policy))).valueOrNull().number()

/**
 * `weekendCountsAsStep(current, direction, policy)`: the number after one press of + ([up]) or − (a stored 7.25 goes to 7.5
 * or 7), inside the rulebook's limits. iOS: `CanonicalBusinessEngine.weekendCountsAsStep`.
 */
suspend fun RulebookEngine.weekendCountsAsStep(current: Double, up: Boolean, policy: JsonObject): JsonPrimitive? =
    call("weekendCountsAsStep", JsonArray(listOf(JsonPrimitive(current), JsonPrimitive(if (up) 1 else -1), policy))).valueOrNull().number()

/** What the working-hours boxes offer: the two steps in minutes and the shortest and longest lunch break. */
data class WorkingHoursSteps(val dayMinutes: Int, val breakMinutes: Int, val breakLeast: Int, val breakMost: Int)

/**
 * `PAYROLL_POLICY_TIME_STEP_MINUTES` (30, a day's start and finish), `PAYROLL_BREAK_TIME_STEP_MINUTES` (15, lunch times
 * and length) and `PAYROLL_POLICY_LIMITS.breakMinutes` (RULEBOOK 1.20.3 §4.3). iOS: `payrollPolicyTimeStepMinutes`,
 * `payrollBreakTimeStepMinutes`, `payrollPolicyLimits`. Null without every one of them.
 */
suspend fun RulebookEngine.workingHoursSteps(): WorkingHoursSteps? {
    val limits = (constant("PAYROLL_POLICY_LIMITS").valueOrNull() as? JsonObject)?.get("breakMinutes") as? JsonObject ?: return null
    fun JsonElement?.minutes(): Int? = number()?.intOrNull
    return WorkingHoursSteps(
        dayMinutes = constant("PAYROLL_POLICY_TIME_STEP_MINUTES").valueOrNull().minutes()?.takeIf { it > 0 } ?: return null,
        breakMinutes = constant("PAYROLL_BREAK_TIME_STEP_MINUTES").valueOrNull().minutes()?.takeIf { it > 0 } ?: return null,
        breakLeast = limits["min"].minutes() ?: return null,
        breakMost = limits["max"].minutes() ?: return null,
    )
}

/** `payrollPolicyTimeOnStep(clock)`: a day's start or finish on its 30-minute step. iOS: the same name. */
suspend fun RulebookEngine.payrollPolicyTimeOnStep(clock: String): Boolean? = onStep("payrollPolicyTimeOnStep", JsonPrimitive(clock))

/** `payrollBreakTimeOnStep(clock)`: a lunch start or end on its 15-minute step. iOS: the same name. */
suspend fun RulebookEngine.payrollBreakTimeOnStep(clock: String): Boolean? = onStep("payrollBreakTimeOnStep", JsonPrimitive(clock))

/** `payrollBreakMinutesOnStep(minutes)`: a lunch length on its 15-minute step. iOS: the same name. */
suspend fun RulebookEngine.payrollBreakMinutesOnStep(minutes: JsonPrimitive): Boolean? = onStep("payrollBreakMinutesOnStep", minutes)

private suspend fun RulebookEngine.onStep(function: String, value: JsonPrimitive): Boolean? =
    (call(function, JsonArray(listOf(value))).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.number(): JsonPrimitive? = (this as? JsonPrimitive)?.takeIf { !it.isString && it.doubleOrNull != null }
