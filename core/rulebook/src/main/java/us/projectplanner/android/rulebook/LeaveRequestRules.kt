package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * Booking your own time off (RULEBOOK §9 "Self-booking", "Checking a leave request" 1.123.0 P56; §2 offline). Web
 * lib/canonical/leaveRequestCheck.ts (`leaveRequestCheck`, `leaveAllowanceWarningText`, `leaveYearLabel`,
 * `leaveAllowanceDaysText`, `LEAVE_REQUEST_DAY_TAKEN_MESSAGE`) and leaveRequests.ts (`holidayRequestRanges`,
 * `canSelfBookAnnualLeave`, `leaveSubmitLabel`, `lineManagerRequiredError`, `leaveDaysInRange`). The new leave record
 * itself is `holidayRequestCreateDocument` (CreateDocumentRules.kt).
 *
 * iOS twins: `CanonicalBusinessEngine.holidayRequestRanges`, `canSelfBookAnnualLeave`, `lineManagerRequiredError`
 * (Core/Rulebook+AnnualLeave.swift), `CanonicalBusinessEngine.leaveSubmitLabel`. The check has no iOS wrapper yet (iOS hand-off
 * v1.123.0): iOS still checks in Swift (`HolidayView.hasExistingHoliday`, `AnnualLeavePolicy.validateProposedDaySlots`).
 *
 * Kotlin passes the inputs and reads the answers back; a null return is "no answer" and nothing is sent on a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asNumber(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/**
 * One day the person picked (`LeaveRequestPick` / `HolidayRequestPick`): an organisation day key (`YYYY-MM-DD`) and its
 * slot as the rulebook spells it (`FULL DAY`, `AM`, `PM`).
 */
data class LeavePick(val dayKey: String, val timeSlot: String) {
    fun json(): JsonObject = JsonObject(mapOf("dayKey" to JsonPrimitive(dayKey), "timeSlot" to JsonPrimitive(timeSlot)))
}

/** The slots `holidayRequestRanges` and `holidayRequestCreateDocument` take (`HolidayTimeSlotValue`). Names only. */
object HolidayTimeSlot {
    const val FULL_DAY = "FULL DAY"
    const val AM = "AM"
    const val PM = "PM"
}

/**
 * `leaveRequestCheck`'s answer: [refusal] when a picked day is already one of the person's leave days on a record that
 * is not rejected (`LEAVE_REQUEST_DAY_TAKEN_MESSAGE`: nothing is sent); [warning] when a leave year's picked days are
 * more than its days left (`leaveAllowanceWarningText`: the request can still be sent). Both null: nothing to say.
 */
data class LeaveRequestCheck(val refusal: String?, val warning: String?)

/** One range of `holidayRequestRanges`: one leave record (`HolidayRequestRange`). */
data class HolidayRequestRange(val startDayKey: String, val endDayKey: String, val timeSlot: String)

/** Reads `{ refusal, warning }`; null when it is not that shape (a missing key, or a value that is not text or null). */
internal fun readLeaveRequestCheck(answer: JsonElement?): LeaveRequestCheck? {
    val obj = answer as? JsonObject ?: return null
    fun part(key: String): Answered<String>? = when (val v = obj[key]) {
        JsonNull -> Answered(null)
        is JsonPrimitive -> if (v.isString) Answered(v.content) else null
        else -> null
    }
    val refusal = part("refusal") ?: return null
    val warning = part("warning") ?: return null
    return LeaveRequestCheck(refusal.value, warning.value)
}

/** Reads `holidayRequestRanges`' list; null when any range is not `{ startDayKey, endDayKey, timeSlot }` texts. */
internal fun readHolidayRequestRanges(answer: JsonElement?): List<HolidayRequestRange>? =
    (answer as? JsonArray)?.map { item ->
        val range = item as? JsonObject ?: return null
        HolidayRequestRange(
            startDayKey = range["startDayKey"].asText() ?: return null,
            endDayKey = range["endDayKey"].asText() ?: return null,
            timeSlot = range["timeSlot"].asText() ?: return null,
        )
    }

/**
 * `leaveRequestCheck({ picks, records, balance })` (RULEBOOK §9 1.123.0, P56): asked before a person sends leave for
 * the days they pick, and again when a phone replays a request it queued offline (the queued record left out of
 * [records]). [records] are the person's leave records (`leaveRecordsForAccount` over `parseHolidayDocument` rows);
 * [balance] is the person's `annualLeaveBalance` input without `onDayKey` and `bookings` (at least `timeZone`, the
 * organisation's IANA zone, and `nonWorkingDayKeys`, the region's bank holidays). Null without an answer. iOS twin: not
 * yet (iOS hand-off v1.123.0; Swift `hasExistingHoliday` + `AnnualLeavePolicy.validateProposedDaySlots`).
 */
suspend fun RulebookEngine.leaveRequestCheck(picks: List<LeavePick>, records: List<JsonObject>, balance: JsonObject): LeaveRequestCheck? =
    readLeaveRequestCheck(call("leaveRequestCheck", args(JsonObject(mapOf(
        "picks" to JsonArray(picks.map(LeavePick::json)),
        "records" to JsonArray(records),
        "balance" to balance,
    )))).valueOrNull())

/**
 * `leaveAllowanceWarningText(yearLabel, remaining, requested)`: the allowance warning's words. Null without an answer.
 * iOS twin: not yet (Swift `AnnualLeavePolicy.validateProposedDaySlots` words it).
 */
suspend fun RulebookEngine.leaveAllowanceWarningText(yearLabel: String, remaining: Double, requested: Double): String? =
    call("leaveAllowanceWarningText", args(JsonPrimitive(yearLabel), JsonPrimitive(remaining), JsonPrimitive(requested)), memo = true)
        .valueOrNull().asText()

/** `leaveYearLabel(startDayKey, endDayKey)`: "Jan 2026 – Dec 2026". Null without an answer. iOS twin: not yet. */
suspend fun RulebookEngine.leaveYearLabel(startDayKey: String, endDayKey: String): String? =
    call("leaveYearLabel", args(JsonPrimitive(startDayKey), JsonPrimitive(endDayKey)), memo = true).valueOrNull().asText()

/**
 * `leaveAllowanceDaysText(days)`: "3", "2.5" (iOS `AnnualLeavePolicy.formatAllowanceDays`, the same words). Null
 * without an answer.
 */
suspend fun RulebookEngine.leaveAllowanceDaysText(days: Double): String? =
    call("leaveAllowanceDaysText", args(JsonPrimitive(days)), memo = true).valueOrNull().asText()

/** `LEAVE_REQUEST_DAY_TAKEN_MESSAGE`: "One or more selected days already have an annual leave booking or request." */
suspend fun RulebookEngine.leaveRequestDayTakenMessage(): String? = textConstant("LEAVE_REQUEST_DAY_TAKEN_MESSAGE")

/** `LEAVE_NOTE_HINT` (RULEBOOK §9, 1.192.0): stands by every field where somebody writes a note on annual leave. */
suspend fun RulebookEngine.leaveNoteHint(): String? = textConstant("LEAVE_NOTE_HINT")?.ifBlank { null }

/**
 * `holidayRequestRanges(picks, timeZone)`: the picked days as one range per leave record (calendar-consecutive days with
 * the same slot join). [timeZone] is the organisation's IANA zone. Null without an answer. iOS twin:
 * `CanonicalBusinessEngine.holidayRequestRanges(picks:)` (Rulebook+AnnualLeave.swift).
 */
suspend fun RulebookEngine.holidayRequestRanges(picks: List<LeavePick>, timeZone: String): List<HolidayRequestRange>? =
    readHolidayRequestRanges(call("holidayRequestRanges", args(JsonArray(picks.map(LeavePick::json)), JsonPrimitive(timeZone))).valueOrNull())

/**
 * `canSelfBookAnnualLeave(user, roster)`: the person's own leave saves approved (Annual Leave Management outside
 * operative mode, or the Super Admin); otherwise it is a pending request. [user] and [roster] are `parseUserDocument`
 * rows. Null without an answer. iOS twin: `CanonicalBusinessEngine.canSelfBookAnnualLeave` (via
 * `AnnualLeaveSelfBookPolicy.canSelfBookAnnualLeave`).
 */
suspend fun RulebookEngine.canSelfBookAnnualLeave(user: JsonObject, roster: List<JsonObject>): Boolean? =
    call("canSelfBookAnnualLeave", args(user, JsonArray(roster))).valueOrNull().asBool()

/**
 * `leaveSubmitLabel(user, roster)`: "Submit" when the leave saves approved, else "Submit request". Null without an
 * answer. iOS twin: `CanonicalBusinessEngine.leaveSubmitLabel` (Rulebook+NotificationRecipients.swift; `HolidayView.leaveSubmitButtonTitle`).
 */
suspend fun RulebookEngine.leaveSubmitLabel(user: JsonObject, roster: List<JsonObject>): String? =
    call("leaveSubmitLabel", args(user, JsonArray(roster))).valueOrNull().asText()

/**
 * `lineManagerRequiredError(user, roster)`: the message when this person needs a current line manager and has none,
 * `Answered(null)` when not. Book time off shows iOS's notice ("Your requests go to the company admins until a line
 * manager is set.") when there is one. Null without an answer. iOS twin: `CanonicalBusinessEngine.lineManagerRequiredError`
 * (via `AnnualLeaveApproval.showsNoLineManagerNotice`).
 */
suspend fun RulebookEngine.lineManagerRequiredError(user: JsonObject, roster: List<JsonObject>): Answered<String>? =
    when (val answer = call("lineManagerRequiredError", args(user, JsonArray(roster))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonPrimitive -> if (answer.isString) Answered(answer.content) else null
        else -> null
    }

/**
 * [leaveDaysInRange] for each of [records] over its own days (`startDayKey`–`endDayKey`), in order and in trips of
 * [READ_EACH_PER_TRIP]: Book time off's day count of each picked day (a full day 1, AM / PM 0.5). Null when any had no
 * answer. iOS twin: none (iOS adds `HolidayTimeSlot.dayValue` in Swift).
 */
suspend fun RulebookEngine.leaveDaysOfRecords(records: List<JsonObject>, timeZone: String, nonWorkingDayKeys: List<String>): List<Double>? {
    if (records.isEmpty()) return emptyList()
    val zone = JsonPrimitive(timeZone)
    val nonWorking = JsonArray(nonWorkingDayKeys.map(::JsonPrimitive))
    val calls = records.map { record ->
        val range = JsonObject(mapOf("startDayKey" to (record["startDayKey"] ?: JsonNull), "endDayKey" to (record["endDayKey"] ?: JsonNull)))
        RuleCall("leaveDaysInRange", args(record, range, zone, nonWorking))
    }
    val answers = batchInTrips(calls, READ_EACH_PER_TRIP)
    if (answers.size != calls.size) return null
    return answers.map { it.valueOrNull().asNumber() ?: return null }
}

/**
 * `leaveRecordDayKeys(record, timeZone, nonWorkingDayKeys)`: the organisation days [record] covers (`startDayKey` to
 * `endDayKey`, the non-working days left out). A queued leave request's days when it is checked again before it is sent.
 * Null when the engine had no answer. iOS twin: `CanonicalBusinessEngine.leaveRecordDayKeys` (Rulebook+AnnualLeave.swift; iOS checks no queued request again).
 */
suspend fun RulebookEngine.leaveRecordDayKeys(record: JsonObject, timeZone: String, nonWorkingDayKeys: List<String>): List<String>? {
    val answer = call(
        "leaveRecordDayKeys",
        args(record, JsonPrimitive(timeZone), JsonArray(nonWorkingDayKeys.map(::JsonPrimitive))),
    ).valueOrNull() as? JsonArray ?: return null
    return answer.map { it.asText() ?: return null }
}

/**
 * `leavePicksSummary`'s answer (1.125.0, Android P199): [totalText] the days picked ("2.5"), [oneDay] when its `unit`
 * is "day", [remainingAfterText] the days left after the picks (null without an allowance) and [over] when the picks are
 * more than the days left (shown red; the request can still be sent).
 */
data class LeavePicksSummary(val totalText: String, val oneDay: Boolean, val remainingAfterText: String?, val over: Boolean)

/** Reads `{ totalText, unit, remainingAfterText, over }`; null when it is not that shape. */
internal fun readLeavePicksSummary(answer: JsonElement?): LeavePicksSummary? {
    val obj = answer as? JsonObject ?: return null
    val unit = obj["unit"].asText() ?: return null
    if (unit != "day" && unit != "days") return null
    val remaining = when (val v = obj["remainingAfterText"]) {
        JsonNull -> Answered(null)
        else -> Answered(v.asText() ?: return null)
    }
    return LeavePicksSummary(
        totalText = obj["totalText"].asText() ?: return null,
        oneDay = unit == "day",
        remainingAfterText = remaining.value,
        over = obj["over"].asBool() ?: return null,
    )
}

/**
 * `leavePicksSummary({ picks, remaining })` (1.125.0, Android P199): the line under the picked days, "2.5 days
 * selected", "Remaining after 7.5". [remaining] is `annualLeaveBalance(...).remaining` before the picks, null when the
 * person has no allowance (or it is still loading). Book time off takes only the days picked from it: the figure after
 * them is [leavePicksAfter] (1.201.0). Null when the engine had no answer. iOS twin: not yet (iOS hand-off v1.125.0;
 * `HolidayView.submitButton` until it syncs).
 */
suspend fun RulebookEngine.leavePicksSummary(picks: List<LeavePick>, remaining: Double?): LeavePicksSummary? =
    readLeavePicksSummary(
        call(
            "leavePicksSummary",
            args(JsonObject(mapOf(
                "picks" to JsonArray(picks.map { it.json() }),
                "remaining" to (remaining?.let(::JsonPrimitive) ?: JsonNull),
            ))),
        ).valueOrNull(),
    )

/**
 * `leavePicksAfter`'s answer (1.201.0): [text] the figure after the picked days, "7.5", or each leave year by name where a
 * picked day is not in today's ("0.5 in Jan 2026 – Dec 2026, 23 in Jan 2027 – Dec 2027"); null while nothing is picked.
 * With [hasAllowance] it is what is left, else what is taken; [over] when the picks are more than the days left.
 */
data class LeavePicksAfter(val hasAllowance: Boolean, val text: String?, val over: Boolean)

/** Reads `{ hasAllowance, text, over }`; null when it is not that shape. */
internal fun readLeavePicksAfter(answer: JsonElement?): LeavePicksAfter? {
    val obj = answer as? JsonObject ?: return null
    return LeavePicksAfter(
        hasAllowance = obj["hasAllowance"].asBool() ?: return null,
        text = if (obj["text"] == JsonNull) null else obj["text"].asText() ?: return null,
        over = obj["over"].asBool() ?: return null,
    )
}

/**
 * `leavePicksAfter({ picks, records, balance, todayKey })` (RULEBOOK §9, 1.201.0): the figure after "Remaining after" under
 * the days a person picks, by the leave year the days are in, as `leaveRequestCheck` warns. [picks], [records] and
 * [balance] exactly as [leaveRequestCheck] takes them; [todayKey] the organisation's today. Null without an answer. iOS
 * twin: not yet (hand-off v1.201.0, point 7; `HolidayView.submitButton`).
 */
suspend fun RulebookEngine.leavePicksAfter(picks: List<LeavePick>, records: List<JsonObject>, balance: JsonObject, todayKey: String): LeavePicksAfter? =
    readLeavePicksAfter(call("leavePicksAfter", args(JsonObject(mapOf(
        "picks" to JsonArray(picks.map(LeavePick::json)),
        "records" to JsonArray(records),
        "balance" to balance,
        "todayKey" to JsonPrimitive(todayKey),
    )))).valueOrNull())
