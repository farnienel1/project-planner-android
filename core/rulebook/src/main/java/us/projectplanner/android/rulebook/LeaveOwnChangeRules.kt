package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Your own leave changes (RULEBOOK §9 "Your own leave changes", 1.124.0, web P57; owner decision 14 Dec: online only).
 * Web lib/canonical/leaveOwnChanges.ts: `holidayCancellationRequestWriteFields`, `holidaySlotChangeWriteFields`,
 * `leaveSlotIncreaseCheck`, `leaveSlotIncreaseRefusalText`. The actions' offline answers are `offlineAvailability`'s
 * ([OwnLeaveChangeAction]).
 *
 * iOS twins: none yet (iOS hand-off v1.124.0). iOS still decides in Swift: `HolidayStore.requestCancellation` (the
 * fields), `HalfDayHolidayBookingEditorSheet` + `HolidayStore.saveBooking` (the slot), and
 * `AnnualLeavePolicy.validateTimeSlotIncreaseAgainstAllowance` (the check, counting every calendar day where the rulebook
 * counts leave days only).
 *
 * Kotlin passes the inputs and reads the answers back; null is "no answer" and nothing is written on a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The `OFFLINE_ACTIONS` ids of a person's own leave changes (both online only in 1.124.0; ask, never assume). */
object OwnLeaveChangeAction {
    const val CANCEL_REQUEST = "annual_leave.cancel_request"
    const val CHANGE_SLOT = "annual_leave.change_slot"

    /** Removing your own leave as a self-booker (1.133.0, P300): `allowedOffline` in 1.133.0, queued with Pending sync. */
    const val REMOVE_OWN = "annual_leave.remove_own"
}

/**
 * A partial update a leave-change builder answered: [set] (field → value), [timestampFields] the fields of [set] that
 * hold epoch milliseconds to be written as Firestore Timestamps, [withWriteMetadata] whether
 * `writeMetadataFields(uid, 'android')` is added. Plain data, the rulebook's values.
 */
data class LeaveChangeFields(val set: JsonObject, val timestampFields: List<String>, val withWriteMetadata: Boolean)

/**
 * Reads `{ set, timestampFields?, withWriteMetadata }`; null when it is not that shape. A missing `timestampFields` is
 * none (the slot change names none).
 */
internal fun readLeaveChangeFields(answer: JsonElement?): LeaveChangeFields? {
    val obj = answer as? JsonObject ?: return null
    val set = obj["set"] as? JsonObject ?: return null
    val timestamps = when (val t = obj["timestampFields"]) {
        null, JsonNull -> emptyList()
        is JsonArray -> t.map { it.asText() ?: return null }
        else -> return null
    }
    if (timestamps.any { it !in set }) return null
    val metadata = (obj["withWriteMetadata"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    return LeaveChangeFields(set, timestamps, metadata)
}

/** [readLeaveChangeFields], with JSON null read as `Answered(null)` (the builder said there is nothing to write). */
internal fun readOptionalLeaveChangeFields(answer: JsonElement?): Answered<LeaveChangeFields>? = when (answer) {
    null -> null
    JsonNull -> Answered(null)
    else -> readLeaveChangeFields(answer)?.let { Answered(it) }
}

/**
 * `holidayCancellationRequestWriteFields({ requestedByUserId, requestedAtMs })`: asking to cancel approved leave —
 * `cancellationRequestedAt` (a Timestamp of [requestedAtMs]) and `cancellationRequestedByUserId`, with write metadata.
 * `Answered(null)` when the rulebook refused the input (no user id, no moment); null without an answer. iOS twin: none
 * yet (`HolidayStore.requestCancellation`).
 */
suspend fun RulebookEngine.holidayCancellationRequestWriteFields(requestedByUserId: String, requestedAtMs: Long): Answered<LeaveChangeFields>? =
    readOptionalLeaveChangeFields(
        call(
            "holidayCancellationRequestWriteFields",
            args(JsonObject(mapOf("requestedByUserId" to JsonPrimitive(requestedByUserId), "requestedAtMs" to JsonPrimitive(requestedAtMs)))),
        ).valueOrNull(),
    )

/**
 * `holidaySlotChangeWriteFields({ newTimeSlot, storedTimeSlot })`: a booked record's new slot (`timeSlot` only), with
 * write metadata. `Answered(null)` when there is nothing to write (the slot is unchanged, or [newTimeSlot] is not
 * `FULL DAY` / `AM` / `PM`); null without an answer. [storedTimeSlot] is the record's slot as `parseHolidayDocument`
 * read it. iOS twin: none yet (`HalfDayHolidayBookingEditorSheet` → `HolidayStore.saveBooking`).
 */
suspend fun RulebookEngine.holidaySlotChangeWriteFields(newTimeSlot: String, storedTimeSlot: String?): Answered<LeaveChangeFields>? =
    readOptionalLeaveChangeFields(
        call(
            "holidaySlotChangeWriteFields",
            args(JsonObject(mapOf(
                "newTimeSlot" to JsonPrimitive(newTimeSlot),
                "storedTimeSlot" to (storedTimeSlot?.let(::JsonPrimitive) ?: JsonNull),
            ))),
        ).valueOrNull(),
    )

/**
 * `leaveSlotIncreaseCheck({ record, newTimeSlot, records, balance })`: asked before a change to a longer day. The
 * refusal's words ("In Jan 2026 – Dec 2026 you have 0 days of annual leave left; changing to FULL DAY would need 0.5
 * more days than you have available.", or "Could not determine your leave year for this booking.") when the leave year
 * has too few days left, `Answered(null)` when the change may be saved; null without an answer. [record] is the
 * person's record as `parseHolidayDocument` read it, [records] all their leave records (it among them, at its stored
 * slot), [balance] `annualLeaveBalance`'s input without `onDayKey` and `bookings` (as `leaveRequestCheck` takes it).
 * iOS twin: none yet (`AnnualLeavePolicy.validateTimeSlotIncreaseAgainstAllowance`).
 */
suspend fun RulebookEngine.leaveSlotIncreaseCheck(record: JsonObject, newTimeSlot: String, records: List<JsonObject>, balance: JsonObject): Answered<String>? =
    when (
        val answer = call(
            "leaveSlotIncreaseCheck",
            args(JsonObject(mapOf(
                "record" to record,
                "newTimeSlot" to JsonPrimitive(newTimeSlot),
                "records" to JsonArray(records),
                "balance" to balance,
            ))),
        ).valueOrNull()
    ) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.asText()?.let { Answered(it) }
    }

/**
 * `leaveSlotIncreaseRefusalText(yearLabel, remaining, extra, newTimeSlot)`: the refusal's words on their own. Null
 * without an answer. iOS twin: none yet (Swift words it in `validateTimeSlotIncreaseAgainstAllowance`).
 */
suspend fun RulebookEngine.leaveSlotIncreaseRefusalText(yearLabel: String, remaining: Double, extra: Double, newTimeSlot: String): String? =
    call(
        "leaveSlotIncreaseRefusalText",
        args(JsonPrimitive(yearLabel), JsonPrimitive(remaining), JsonPrimitive(extra), JsonPrimitive(newTimeSlot)),
        memo = true,
    ).valueOrNull().asText()
