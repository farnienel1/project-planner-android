package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * The rules the Schedule booking wizard (slice S5; iOS `ScheduleOperativeView` and `SelectOperativesView`) asks that no
 * other wrapper asked yet:
 *
 * - the quick-select chips (`SCHEDULE_QUICK_SELECT_OPTIONS`, `scheduleQuickSelectDays`, web P54): the working days from
 *   today, weekends and the region's bank holidays skipped. iOS twin: none at 9ca3b11 (iOS still counts the chips in
 *   Swift, `ScheduleOperativeView.quickSelect`); this is the rulebook's answer, noted in the S5 PR.
 * - who can be picked (`listedCurrentLabourPeople`, `isBookablePerson`, `personSignUpPending`). iOS:
 *   `CanonicalBusinessEngine.listedCurrentLabourPeople`, `isBookablePerson(row:)`, `personSignUpPending(row:)`.
 * - a weekday and a weekend in one booking (`bookingDaysMixWeekdayAndWeekend`, `WEEKEND_WEEKDAY_MIX_MESSAGE`). iOS:
 *   `CanonicalBusinessEngine.bookingDaysMixWeekdayAndWeekend` / `weekendWeekdayMixMessage`.
 * - a write refused after its wait ran out (`LATE_REFUSAL_TITLE`, `LATE_REFUSAL_MESSAGE`). iOS:
 *   `SDKPendingWrites.lateRefusalMessage` (the app-wide "Change not saved" alert).
 *
 * Kotlin passes the input and reads the answer back. Null: the engine had no answer ("Couldn't load the rules — try
 * again"); never a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textValue(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.boolValue(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.textList(): List<String>? = (this as? JsonArray)?.map { it.textValue() ?: return null }

/** One quick-select chip (`SCHEDULE_QUICK_SELECT_OPTIONS`): "Today", "Next 3 working days", "Next 5 working days". */
data class ScheduleQuickSelectOption(val id: String, val days: Int, val label: String)

/** `SCHEDULE_QUICK_SELECT_OPTIONS`, in the rulebook's order. */
suspend fun RulebookEngine.scheduleQuickSelectOptions(): List<ScheduleQuickSelectOption>? =
    (constant("SCHEDULE_QUICK_SELECT_OPTIONS").valueOrNull() as? JsonArray)?.map { option ->
        val row = option as? JsonObject ?: return null
        ScheduleQuickSelectOption(
            id = row["id"].textValue() ?: return null,
            days = (row["days"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt() ?: return null,
            label = row["label"].textValue() ?: return null,
        )
    }

/**
 * `scheduleQuickSelectDays({ todayDayKey, count, bankHolidayDayKeys })`: the next [count] working days from
 * [todayDayKey] (organisation zone), weekends and [bankHolidayDayKeys] skipped.
 */
suspend fun RulebookEngine.scheduleQuickSelectDays(todayDayKey: String, count: Int, bankHolidayDayKeys: List<String>): List<String>? =
    call(
        "scheduleQuickSelectDays",
        args(JsonObject(mapOf(
            "todayDayKey" to JsonPrimitive(todayDayKey),
            "count" to JsonPrimitive(count),
            "bankHolidayDayKeys" to JsonArray(bankHolidayDayKeys.map(::JsonPrimitive)),
        ))),
    ).valueOrNull().textList()

/** `listedCurrentLabourPeople(people)`: the rows a people list shows (anonymised deleted profiles left out). */
suspend fun RulebookEngine.listedCurrentLabourPeople(people: List<JsonObject>): List<JsonObject>? =
    (call("listedCurrentLabourPeople", args(JsonArray(people))).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }

/** `isBookablePerson(person)` for each of [people], in order (one trip). */
suspend fun RulebookEngine.isBookablePeople(people: List<JsonObject>): List<Boolean>? = eachBool("isBookablePerson", people)

/** `personSignUpPending(person)` for each of [people], in order (one trip). */
suspend fun RulebookEngine.personSignUpPendingEach(people: List<JsonObject>): List<Boolean>? = eachBool("personSignUpPending", people)

private suspend fun RulebookEngine.eachBool(function: String, people: List<JsonObject>): List<Boolean>? {
    if (people.isEmpty()) return emptyList()
    val answers = batch(people.map { RuleCall(function, args(it)) })
    if (answers.size != people.size) return null
    return answers.map { it.valueOrNull().boolValue() ?: return null }
}

/** `bookingDaysMixWeekdayAndWeekend(dayKeys, timeZone)`: true when the days hold a weekday and a weekend day. */
suspend fun RulebookEngine.bookingDaysMixWeekdayAndWeekend(dayKeys: List<String>, timeZone: String): Boolean? =
    call("bookingDaysMixWeekdayAndWeekend", args(JsonArray(dayKeys.map(::JsonPrimitive)), JsonPrimitive(timeZone))).valueOrNull().boolValue()

/** `WEEKEND_WEEKDAY_MIX_MESSAGE`: why a weekday and a weekend day cannot be booked together. */
suspend fun RulebookEngine.weekendWeekdayMixMessage(): String? = constant("WEEKEND_WEEKDAY_MIX_MESSAGE").valueOrNull().textValue()

/** `LATE_REFUSAL_TITLE` ("Change not saved"): the alert when a write the server answered late was refused. */
suspend fun RulebookEngine.lateRefusalTitle(): String? = constant("LATE_REFUSAL_TITLE").valueOrNull().textValue()

/** `LATE_REFUSAL_MESSAGE`: that alert's words. */
suspend fun RulebookEngine.lateRefusalMessage(): String? = constant("LATE_REFUSAL_MESSAGE").valueOrNull().textValue()

/**
 * `labourBookingKind(person)` for each of [people], in order (one trip): "operative", "manager", or null when the
 * person is not bookable labour. Each person is `{ isActive, isOperativeMode, isManager, isAdmin, isSuperAdmin }`, as
 * iOS `ScheduleBookablePersonBuilder.labourKind` builds it. Null when the engine gave no answer for any of them.
 */
suspend fun RulebookEngine.labourBookingKinds(people: List<JsonObject>): List<String?>? {
    if (people.isEmpty()) return emptyList()
    val answers = batch(people.map { RuleCall("labourBookingKind", args(it)) })
    if (answers.size != people.size) return null
    return answers.map { answer ->
        when (val value = answer.valueOrNull() ?: return null) {
            JsonNull -> null
            is JsonPrimitive -> value.takeIf { it.isString }?.content ?: return null
            else -> return null
        }
    }
}
