package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * The Schedule booking wizard's rules (RULEBOOK §37, 1.125.0, Android P193–P196; web lib/canonical/bookingWizard.ts):
 * who can be picked (`schedulablePeople`, `schedulablePersonKind`), whether Full day may be booked
 * (`canBookStandardDayWindow`), the fields of a custom-hours booking (`customHoursBookingFields`,
 * `CUSTOM_HOURS_MISSING_MESSAGE`, `CUSTOM_HOURS_ORDER_MESSAGE`) and the hours figures (`scheduleBookingHoursTotals`);
 * since 1.127.0 (P210–P212) a person's hours line (`bookingPersonHoursText`), the time on site (`bookingOnSiteHours`)
 * and what the quarter-hour wheels open on (`bookingWheelTimes`).
 *
 * iOS twins: none yet. iOS hand-off v1.125.0 replaces `ScheduleBookablePersonBuilder` (`operativesForScheduling`,
 * `build`, `labourKind`), `ScheduleOperativeView.canBookStandardDayWindow` (~100), the custom-hours checks of
 * `ScheduleQuickAddSheet` / `BookingHoursEditSheet` / `MyScheduleView`, and `ScheduleOperativeView.totalPlannedHours`
 * / `paidHoursPerDay` with these exports; hand-off v1.127.0 replaces `operativeHoursSubtitle` / `operativeLineForChoice`,
 * `BookingHoursEditSheet.onSiteHours` and `BookingHMTimePickerSupport.clampToQuarterHour` (iOS 9ca3b11 still has them).
 *
 * Kotlin passes the input and reads the answer. Null: the engine gave no answer (the screen says "Couldn't load the
 * rules — try again"; nothing is booked on a guess).
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.num(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun clockArg(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

/**
 * One person `schedulablePeople` offers (`SchedulablePerson`, 1.125.0 P193).
 *
 * @property id the id to book: their Operatives row's id, else their account's (filed with `bookingPersonIdForWrite`).
 * @property userId their account id, when they have one.
 * @property kind "operative" or "manager".
 * @property badge "Admin", "Manager" or "Operative", shown beside the name.
 * @property ghostBadge "No app login" for a ghost operative, else null.
 * @property trade `staffTradeLabel` ("—" when none).
 * @property bookingIds every id a booking of theirs may be filed under.
 * @property hasBookingOnJob they already have a booking on this job.
 */
data class SchedulablePersonRow(
    val id: String,
    val userId: String?,
    val kind: String,
    val name: String,
    val email: String,
    val badge: String,
    val ghostBadge: String?,
    val trade: String,
    val bookingIds: List<String>,
    val hasBookingOnJob: Boolean,
)

internal fun readSchedulablePerson(item: JsonElement?): SchedulablePersonRow? {
    val o = item as? JsonObject ?: return null
    fun optional(key: String): Answered<String>? = when (val v = o[key]) {
        null, JsonNull -> Answered(null)
        else -> v.str()?.let { Answered(it) }
    }
    return SchedulablePersonRow(
        id = o["id"].str() ?: return null,
        userId = (optional("userId") ?: return null).value,
        kind = o["kind"].str() ?: return null,
        name = o["name"].str() ?: return null,
        email = o["email"].str() ?: return null,
        badge = o["badge"].str() ?: return null,
        ghostBadge = (optional("ghostBadge") ?: return null).value,
        trade = o["trade"].str() ?: return null,
        bookingIds = (o["bookingIds"] as? JsonArray ?: return null).map { it.str() ?: return null },
        hasBookingOnJob = o["hasBookingOnJob"].bool() ?: return null,
    )
}

/**
 * `schedulablePeople({ operatives, users, jobId, bookings, managerSiteBookings })` (1.125.0, P193): the people who may be
 * picked for a new booking on [jobId], one per person, by name. [operatives] and [users] are the organisation's documents
 * as stored (each with its `id`), [bookings] the loaded labour bookings (`operativeId`, `projectId`, `status`) and
 * [managerSiteBookings] managers' and admins' own as stored (1.168.0, P713), both for `hasBookingOnJob`. Null without an
 * answer. iOS: `ScheduleBookablePersonBuilder` until it syncs 1.125.0.
 */
suspend fun RulebookEngine.schedulablePeople(
    operatives: List<JsonObject>,
    users: List<JsonObject>,
    jobId: String?,
    bookings: List<JsonObject>,
    managerSiteBookings: List<JsonObject>? = null,
): List<SchedulablePersonRow>? {
    val input = LinkedHashMap<String, JsonElement>()
    input["operatives"] = JsonArray(operatives)
    input["users"] = JsonArray(users)
    input["jobId"] = jobId?.let(::JsonPrimitive) ?: JsonNull
    input["bookings"] = JsonArray(bookings)
    if (managerSiteBookings != null) input["managerSiteBookings"] = JsonArray(managerSiteBookings)
    val answer = call("schedulablePeople", args(JsonObject(input))).valueOrNull() as? JsonArray ?: return null
    return answer.map { readSchedulablePerson(it) ?: return null }
}

/**
 * `schedulablePersonKind(user)` (1.125.0, P193): "operative", "manager", or a null value (not offered from their
 * account until they are given a level). Outer null: no answer. iOS: `ScheduleBookablePersonBuilder.labourKind` until
 * it syncs 1.125.0.
 */
suspend fun RulebookEngine.schedulablePersonKind(user: JsonObject): Answered<String>? =
    when (val v = call("schedulablePersonKind", args(user)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.str()?.let { Answered(it) }
    }

/**
 * `canBookStandardDayWindow(policyOrState, dayKeys, timeZone)` (1.125.0, P195): whether "Full day" may be booked on
 * every one of [dayKeys] (Monday–Friday, and a working day whose finish is after its start under the working hours in
 * effect that day). [policy] is the organisation's `OrgPayrollTimePolicy` or `PayrollTimePolicyState`. Null without an
 * answer. iOS: `ScheduleOperativeView.canBookStandardDayWindow` until it syncs 1.125.0.
 */
suspend fun RulebookEngine.canBookStandardDayWindow(policy: JsonElement?, dayKeys: List<String>, timeZone: String): Boolean? =
    call(
        "canBookStandardDayWindow",
        args(policy ?: JsonNull, JsonArray(dayKeys.map(::JsonPrimitive)), JsonPrimitive(timeZone)),
    ).valueOrNull().bool()

/** `customHoursBookingFields`' answer: the fields to book, or why they cannot be booked. */
sealed interface CustomHoursFields {
    /** `{ timeSlot: 'CUSTOM_HOURS', workStartTime, workEndTime, isBreakRemoved, otMultiplierOverride? }`. */
    data class Ok(val fields: JsonObject) : CustomHoursFields {
        val timeSlot: String? get() = fields["timeSlot"].str()
        val workStartTime: String? get() = fields["workStartTime"].str()
        val workEndTime: String? get() = fields["workEndTime"].str()
        val isBreakRemoved: Boolean get() = fields["isBreakRemoved"].bool() == true

        /** The rate stored, only when it differs from the organisation's; null otherwise. */
        val otMultiplierOverride: Double? get() = fields["otMultiplierOverride"].num()
    }

    /** `CUSTOM_HOURS_MISSING_MESSAGE`, `CUSTOM_HOURS_ORDER_MESSAGE` or `OVERTIME_MULTIPLIER_MESSAGE`. */
    data class Refused(val message: String) : CustomHoursFields
}

internal fun readCustomHoursFields(answer: JsonElement?): CustomHoursFields? {
    val o = answer as? JsonObject ?: return null
    return when (o["ok"].bool()) {
        true -> CustomHoursFields.Ok(o["fields"] as? JsonObject ?: return null)
        false -> CustomHoursFields.Refused(o["message"].str() ?: return null)
        null -> null
    }
}

/**
 * `customHoursBookingFields({ startTime, endTime, isBreakRemoved, chosenMultiplier, organizationMultiplier })` (1.125.0,
 * P196): the fields of a custom-hours booking, or the reason it cannot be booked (a time missing, an end not after the
 * start, a rate of their own that is not 1–3 in 0.25 steps). [organizationMultiplier] is that day's
 * (`overtimeRateCreateControl`). Null without an answer. iOS: the checks in `ScheduleQuickAddSheet`,
 * `BookingHoursEditSheet` and `MyScheduleView` until it syncs 1.125.0.
 */
suspend fun RulebookEngine.customHoursBookingFields(
    startTime: String?,
    endTime: String?,
    isBreakRemoved: Boolean,
    chosenMultiplier: Double?,
    organizationMultiplier: Double?,
): CustomHoursFields? = readCustomHoursFields(
    call(
        "customHoursBookingFields",
        args(JsonObject(mapOf(
            "startTime" to (startTime?.let(::JsonPrimitive) ?: JsonNull),
            "endTime" to (endTime?.let(::JsonPrimitive) ?: JsonNull),
            "isBreakRemoved" to JsonPrimitive(isBreakRemoved),
            "chosenMultiplier" to (chosenMultiplier?.let(::JsonPrimitive) ?: JsonNull),
            "organizationMultiplier" to (organizationMultiplier?.let(::JsonPrimitive) ?: JsonNull),
        ))),
    ).valueOrNull(),
)

/** `CUSTOM_HOURS_MISSING_MESSAGE` ("Choose a start and an end time."). */
suspend fun RulebookEngine.customHoursMissingMessage(): String? = textConstant("CUSTOM_HOURS_MISSING_MESSAGE")

/** `CUSTOM_HOURS_ORDER_MESSAGE` ("Choose an end time after the start time."). */
suspend fun RulebookEngine.customHoursOrderMessage(): String? = textConstant("CUSTOM_HOURS_ORDER_MESSAGE")

/** One person's figures in [ScheduleHoursTotals]. */
data class ScheduleHoursPersonTotal(val personId: String, val paidHours: Double, val hoursText: String, val shifts: Int)

/**
 * `scheduleBookingHoursTotals`' answer (1.125.0, P194).
 *
 * @property paidHoursPerDay one figure when every day books the same paid hours and nobody has their own; else null.
 * @property paidHoursPerDayText "8", "Mixed / custom", or "–" with no day chosen.
 */
data class ScheduleHoursTotals(
    val totalPaidHours: Double,
    val totalText: String,
    val shifts: Int,
    val shiftsText: String,
    val paidHoursPerDay: Double?,
    val paidHoursPerDayText: String,
    val people: List<ScheduleHoursPersonTotal>,
)

internal fun readScheduleHoursTotals(answer: JsonElement?): ScheduleHoursTotals? {
    val o = answer as? JsonObject ?: return null
    val perDay = when (val v = o["paidHoursPerDay"]) {
        null, JsonNull -> null
        else -> v.num() ?: return null
    }
    return ScheduleHoursTotals(
        totalPaidHours = o["totalPaidHours"].num() ?: return null,
        totalText = o["totalText"].str() ?: return null,
        shifts = o["shifts"].num()?.toInt() ?: return null,
        shiftsText = o["shiftsText"].str() ?: return null,
        paidHoursPerDay = perDay,
        paidHoursPerDayText = o["paidHoursPerDayText"].str() ?: return null,
        people = (o["people"] as? JsonArray ?: return null).map { p ->
            val q = p as? JsonObject ?: return null
            ScheduleHoursPersonTotal(
                personId = q["personId"].str() ?: return null,
                paidHours = q["paidHours"].num() ?: return null,
                hoursText = q["hoursText"].str() ?: return null,
                shifts = q["shifts"].num()?.toInt() ?: return null,
            )
        },
    )
}

/**
 * `scheduleBookingHoursTotals({ dayKeys, choice, choiceByDay, people, policy, timeZone })` (1.125.0, P194): paid hours
 * per person and in all, the shifts, and the per-day figure, each day under the working hours in effect on it.
 * [input] is built by the caller: `choice` everyone's hours (`{ timeSlot, workStartTime?, workEndTime?, isBreakRemoved,
 * otMultiplierOverride? }`), `people` `[{ personId, dayKeys?, choiceByDay? }]` (a person's own hours by day; `dayKeys`
 * the days left after ✕), `policy` the `PayrollTimePolicyState`. Null without an answer. iOS:
 * `ScheduleOperativeView.totalPlannedHours` / `paidHoursPerDay` until it syncs 1.125.0.
 */
suspend fun RulebookEngine.scheduleBookingHoursTotals(input: JsonObject): ScheduleHoursTotals? =
    readScheduleHoursTotals(call("scheduleBookingHoursTotals", args(input)).valueOrNull())

// MARK: - One person's line, on site, wheels (RULEBOOK §37, 1.127.0, Android P210–P212)

/** One chosen day and the hours booked on it, for [bookingPersonHoursText]. */
data class BookingPersonHoursDay(
    val dayKey: String,
    /** `{ timeSlot, workStartTime?, workEndTime?, isBreakRemoved, otMultiplierOverride? }` (`ScheduleBookingChoice`). */
    val choice: JsonObject,
)

/**
 * `bookingPersonHoursText({ days, policy, timeZone })` (1.127.0, P210): the hours line under a person in the Schedule
 * booking wizard: "FULL DAY · 07:30–16:00", "AM", "PM", or their own times with " · no break" (only on a day that takes
 * an unpaid break off) and " · OT 2×"; days that read differently give `BOOKING_PERSON_HOURS_VARY_TEXT` ("Varies by day ·
 * tap to edit"); "" with no day, or custom hours still missing a time. [policy] is the `OrgPayrollTimePolicy` or
 * `PayrollTimePolicyState` (each day's working hours are read from it). Null without an answer. iOS:
 * `ScheduleOperativeView.operativeHoursSubtitle` / `operativeLineForChoice` until it syncs 1.127.0.
 */
suspend fun RulebookEngine.bookingPersonHoursText(days: List<BookingPersonHoursDay>, policy: JsonElement?, timeZone: String): String? =
    call(
        "bookingPersonHoursText",
        args(JsonObject(mapOf(
            "days" to JsonArray(days.map { JsonObject(mapOf("dayKey" to JsonPrimitive(it.dayKey), "choice" to it.choice)) }),
            "policy" to (policy ?: JsonNull),
            "timeZone" to JsonPrimitive(timeZone),
        ))),
    ).valueOrNull().str()

/** `bookingOnSiteHours`' answer: the hours on site and their line ("9h on site"). */
data class BookingOnSiteHours(val hours: Double, val text: String)

internal fun readBookingOnSiteHours(answer: JsonElement?): Answered<BookingOnSiteHours>? {
    if (answer == null) return null
    if (answer is JsonNull) return Answered(null)
    val o = answer as? JsonObject ?: return null
    return Answered(BookingOnSiteHours(hours = o["hours"].num() ?: return null, text = o["text"].str() ?: return null))
}

/**
 * `bookingOnSiteHours(start, end, { allowOvernight })` (1.127.0, P211): time on site, finish minus start with breaks
 * included ("9h on site"). The value is null without two times or when the finish is not after the start (the line is
 * left out); [allowOvernight] (a reviewed timesheet line) reads an earlier finish as the next day. Outer null: no answer.
 * iOS: `BookingHoursEditSheet.onSiteHours` and `ScheduleOperativeView.bulkHoursConfirmationText` until it syncs 1.127.0.
 */
suspend fun RulebookEngine.bookingOnSiteHours(start: String?, end: String?, allowOvernight: Boolean = false): Answered<BookingOnSiteHours>? {
    val values = if (allowOvernight) {
        args(clockArg(start), clockArg(end), JsonObject(mapOf("allowOvernight" to JsonPrimitive(true))))
    } else args(clockArg(start), clockArg(end))
    return readBookingOnSiteHours(call("bookingOnSiteHours", values).valueOrNull())
}

/**
 * `bookingWheelTimes`' answer: what the quarter-hour wheels open on ("HH:mm"), and whether each is moved off the time
 * given ([startMoved], [endMoved]: that time is not on a quarter hour). A wheel that opened moved and is not touched
 * keeps the time given when saved. [midnightFinish] (1.166.0, owner 24 Dec): the finish given is exactly 24:00, so the
 * finish wheel has 24:00 as one more choice at its end and opens on it. No other booking is offered midnight.
 */
data class BookingWheelTimes(
    val start: String,
    val end: String,
    val startMoved: Boolean,
    val endMoved: Boolean,
    val midnightFinish: Boolean,
)

internal fun readBookingWheelTimes(answer: JsonElement?): BookingWheelTimes? {
    val o = answer as? JsonObject ?: return null
    return BookingWheelTimes(
        start = o["start"].str() ?: return null,
        end = o["end"].str() ?: return null,
        startMoved = o["startMoved"].bool() ?: return null,
        endMoved = o["endMoved"].bool() ?: return null,
        midnightFinish = o["midnightFinish"].bool() ?: return null,
    )
}

/**
 * `BOOKING_TIME_STEP_MINUTES` (§37, P583): the minutes from one time to the next in every start and finish picker. Null
 * without an answer. iOS: none yet (its Quick Add menus go in half hours).
 */
suspend fun RulebookEngine.bookingTimeStepMinutes(): Int? =
    (constant("BOOKING_TIME_STEP_MINUTES").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }

/**
 * `bookingWheelTimes(start, end)` (1.127.0, P212): the quarter-hour wheels open on the nearest quarter hour to each time
 * (07:20 → 07:15; never past 23:45, but see [BookingWheelTimes.midnightFinish]), and on `BOOKING_WHEEL_FALLBACK`
 * (08:00 / 16:30) only for a missing or unreadable time. Null without an answer. iOS: `BookingHMTimePickerSupport.clampToQuarterHour` and its callers in
 * `BookingHoursEditSheet.swift` until it syncs 1.127.0.
 */
suspend fun RulebookEngine.bookingWheelTimes(start: String?, end: String?): BookingWheelTimes? =
    readBookingWheelTimes(call("bookingWheelTimes", args(clockArg(start), clockArg(end))).valueOrNull())
