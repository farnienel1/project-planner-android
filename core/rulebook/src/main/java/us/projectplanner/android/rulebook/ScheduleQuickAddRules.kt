package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * Quick add on a job's week grid (RULEBOOK §21, 1.127.0, Android P201–P203; web lib/canonical/scheduleQuickAdd.ts):
 * where a quick-add booking is written (`scheduleQuickAddTarget`), the person's hours that day (`personDayHours`) and
 * what a screen reader says on an empty day (`scheduleEmptyDayLabel`); and the custom times check every booking screen
 * asks (`customHoursTimesError`, §37, 1.126.0 P206).
 *
 * iOS twins: none yet (iOS is on rulebook 1.124.0). The iOS hand-off for 1.127.0 replaces `ScheduleWeekGrid.saveTarget`
 * and `preferBookableAccount`, `ScheduleWeekGrid.paidHours` with the sheet's Existing / New / Total lines,
 * `SchedulingV2BookingCell`'s empty-day label, and the end-after-start check of `ScheduleQuickAddSheet` with these.
 *
 * Kotlin passes the input and reads the answer. Null: the engine gave no answer (the screen says "Couldn't load the
 * rules — try again"; nothing is booked on a guess).
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.num(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/**
 * `scheduleQuickAddTarget`'s answer (`ScheduleQuickAddTarget`): where a quick-add booking for the person is written.
 *
 * @property collection [BookingCollection.LABOUR] (`bookings`) or [BookingCollection.MANAGER_SCHEDULE]
 *   (`managerSiteBookings`).
 * @property personId the id the booking is filed under (a labour booking's `bookingPersonIdForWrite` when the input
 *   named the organisation; a manager booking's account id).
 * @property locationType a manager booking's `project` or `small_work`; null for a labour booking.
 * @property showNotes whether the sheet shows Notes (labour bookings only).
 * @property accountId the account that speaks for the person (`preferBookableAccount`), when they have one.
 */
data class ScheduleQuickAddTarget(
    val collection: String,
    val personId: String,
    val locationType: String?,
    val showNotes: Boolean,
    val accountId: String?,
)

internal fun readScheduleQuickAddTarget(answer: JsonElement?): Answered<ScheduleQuickAddTarget>? = when (answer) {
    null -> null
    JsonNull -> Answered(null)
    is JsonObject -> {
        fun optional(key: String): Answered<String>? = when (val v = answer[key]) {
            null, JsonNull -> Answered(null)
            else -> v.str()?.let { Answered(it) }
        }
        val target = run {
            ScheduleQuickAddTarget(
                collection = answer["collection"].str() ?: return@run null,
                personId = answer["personId"].str() ?: return@run null,
                locationType = (optional("locationType") ?: return@run null).value,
                showNotes = answer["showNotes"].bool() ?: return@run null,
                accountId = (optional("accountId") ?: return@run null).value,
            )
        }
        target?.let { Answered(it) }
    }
    else -> null
}

/**
 * `scheduleQuickAddTarget({ personIds, people?, operatives, users, organizationId, jobCollection })` (1.127.0, P201):
 * a tap on an empty day books the person as the Schedule booking wizard on the same job would. [Answered.value] null:
 * no quick add for them (not signed up, deactivated, deleted, unknown, a subcontractor, or no level and no Operatives
 * row). Outer null: no answer.
 */
suspend fun RulebookEngine.scheduleQuickAddTarget(input: JsonObject): Answered<ScheduleQuickAddTarget>? =
    readScheduleQuickAddTarget(call("scheduleQuickAddTarget", args(input)).valueOrNull())

/**
 * [scheduleQuickAddTarget] for each of [inputs], in order, in trips sized by the people every row of a grid carries
 * ([batchInTrips]). Null when any of them has no answer.
 */
suspend fun RulebookEngine.scheduleQuickAddTargets(inputs: List<JsonObject>): List<ScheduleQuickAddTarget?>? {
    if (inputs.isEmpty()) return emptyList()
    val answers = batchInTrips(inputs.map { RuleCall("scheduleQuickAddTarget", args(it)) }, TripSize.carryingLongestOf(inputs))
    if (answers.size != inputs.size) return null
    return answers.map { (readScheduleQuickAddTarget(it.valueOrNull()) ?: return null).value }
}

/** One line of `personDayHours` ("Existing booked", "New booking", "Total booked") with its value ("8h"). */
data class PersonDayHoursLine(val key: String, val label: String, val value: String)

/**
 * `personDayHours`' answer: the person's hours that day on every job, labour and manager bookings, at the pay rule's
 * paid hours, and `bookingShortfall` over the same bookings ([shortfall]: `{ label, value, … }`, null when nothing is
 * short).
 */
data class PersonDayHours(
    val existingHours: Double,
    val newHours: Double,
    val totalHours: Double,
    val lines: List<PersonDayHoursLine>,
    val shortfall: JsonObject?,
)

internal fun readPersonDayHours(answer: JsonElement?): PersonDayHours? {
    val o = answer as? JsonObject ?: return null
    val lines = (o["lines"] as? JsonArray ?: return null).map { item ->
        val line = item as? JsonObject ?: return null
        PersonDayHoursLine(line["key"].str() ?: return null, line["label"].str() ?: return null, line["value"].str() ?: return null)
    }
    val shortfall = when (val s = o["shortfall"]) {
        null, JsonNull -> null
        is JsonObject -> s
        else -> return null
    }
    return PersonDayHours(
        existingHours = o["existingHours"].num() ?: return null,
        newHours = o["newHours"].num() ?: return null,
        totalHours = o["totalHours"].num() ?: return null,
        lines = lines,
        shortfall = shortfall,
    )
}

/**
 * `personDayHours({ personIds, dayKey, bookings, policy, timeZone, newBooking?, ignoreBookingIds? })` (1.127.0, P202):
 * the Existing / New / Total booked lines under a quick-add booking and its shortfall. Null: no answer.
 */
suspend fun RulebookEngine.personDayHours(input: JsonObject): PersonDayHours? =
    readPersonDayHours(call("personDayHours", args(input)).valueOrNull())

/**
 * `scheduleEmptyDayLabel({ personName, dayKey, canQuickAdd })` for each of [inputs], in order, in trips ([batchInTrips];
 * 1.127.0, P203): "Pat Lee, Wednesday 16 December, not booked. Quick add a booking." Null when any has no answer.
 */
suspend fun RulebookEngine.scheduleEmptyDayLabels(inputs: List<JsonObject>): List<String>? {
    if (inputs.isEmpty()) return emptyList()
    val answers = batchInTrips(inputs.map { RuleCall("scheduleEmptyDayLabel", args(it)) })
    if (answers.size != inputs.size) return null
    return answers.map { it.valueOrNull().str() ?: return null }
}

/**
 * `customHoursTimesError(start, end, { allowOvernight })` (1.126.0, P206): why custom times cannot be booked
 * ("Choose a start and an end time.", "Choose an end time after the start time.") or [Answered.value] null when they
 * can. Every booking screen with a start and a finish asks it when a time is picked and before saving. Outer null: no
 * answer.
 */
suspend fun RulebookEngine.customHoursTimesError(start: String?, end: String?, allowOvernight: Boolean = false): Answered<String>? {
    val options = JsonObject(mapOf("allowOvernight" to JsonPrimitive(allowOvernight)))
    val answer = call("customHoursTimesError", args(start?.let(::JsonPrimitive) ?: JsonNull, end?.let(::JsonPrimitive) ?: JsonNull, options))
    return when (val v = answer.valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.str()?.let { Answered(it) }
    }
}
