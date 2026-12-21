package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Annual leave on the day being booked (RULEBOOK 1.16.0 §5, §9; 1.101.0 §11; 1.104.0). Web
 * lib/canonical/bookingLeaveConflicts.ts and bookingPerson.ts. iOS: `Rulebook+BookingLeaveConflicts.swift`
 * (`CanonicalBusinessEngine.bookingLeaveConflicts`, `bookingConflictsHeading`) and `CanonicalBusinessEngine.swift`
 * (`resolveBookingPerson`, `bookingIdsForPerson`). Kotlin only passes inputs and returns answers: which leave clashes,
 * its slot, status and label, and who the booked person is are the rulebook's. A null return means the engine had no
 * answer: nothing is saved and the screen says "Couldn't load the rules — try again".
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** One `bookingLeaveConflicts` row (iOS `BookingLeaveConflict`). */
data class BookingLeaveConflict(
    /** The person id as given in `people` (the booking's stored `operativeId`, or a manager's users id). */
    val personId: String,
    val dayKey: String,
    val leaveId: String,
    /** `FULL DAY`, `AM` or `PM`. */
    val leaveSlot: String,
    /** `approved` or `pending`. */
    val status: String,
    /** `ANNUAL_LEAVE_BOOKED_LABEL` or `ANNUAL_LEAVE_REQUESTED_LABEL`, as the rulebook gave it. */
    val label: String,
) {
    /** Pending leave is shown softer (iOS `isPending`). */
    val isPending: Boolean get() = status == PENDING

    companion object {
        /** The rulebook's `status` word for leave not yet decided (`BookingLeaveConflict.status`). */
        const val PENDING = "pending"

        /** The rulebook's `leaveSlot` word for a whole day. */
        const val FULL_DAY = "FULL DAY"
    }
}

/**
 * `bookingLeaveConflicts({ people, dayKeys, holidays, timeZone, timeSlot, workStartTime, workEndTime, day, roster })`:
 * every (person, day) of the booking that falls on that person's approved or pending leave whose window overlaps the
 * booking. [input] is passed as built (see `BookingLeaveCheck` in core/data). Rows with no `personId` or `dayKey` are
 * skipped, as iOS does; the other fields keep iOS's defaults when missing. Null when the engine had no answer. iOS:
 * `CanonicalBusinessEngine.bookingLeaveConflicts`.
 */
suspend fun RulebookEngine.bookingLeaveConflicts(input: JsonObject): List<BookingLeaveConflict>? {
    val rows = call("bookingLeaveConflicts", args(input)).valueOrNull() as? JsonArray ?: return null
    return rows.mapNotNull(::readBookingLeaveConflict)
}

/**
 * One `bookingLeaveConflicts` row ([BookingLeaveConflict]); null without a `personId` or `dayKey` (skipped, as iOS does).
 * The other fields keep iOS's defaults when missing. Also the save plan's `leave` rows (BookingSavePlanRules.kt).
 */
internal fun readBookingLeaveConflict(item: JsonElement?): BookingLeaveConflict? {
    val row = item as? JsonObject ?: return null
    return BookingLeaveConflict(
        personId = row["personId"].asText() ?: return null,
        dayKey = row["dayKey"].asText() ?: return null,
        leaveId = row["leaveId"].asText().orEmpty(),
        leaveSlot = row["leaveSlot"].asText() ?: BookingLeaveConflict.FULL_DAY,
        status = row["status"].asText() ?: "approved",
        label = row["label"].asText().orEmpty(),
    )
}

/**
 * `BOOKING_CONFLICTS_HEADING`: "Some selected days clash. Tick to confirm, or ✕ to drop that day." Null when the engine
 * had no answer (iOS falls back to its own copy of the words; Android does not keep one). iOS:
 * `CanonicalBusinessEngine.bookingConflictsHeading`.
 */
suspend fun RulebookEngine.bookingConflictsHeading(): String? = constant("BOOKING_CONFLICTS_HEADING").valueOrNull().asText()

/**
 * `resolveBookingPerson(operativeId, input)`: `{ accountId, operativeId, email, managerId?, former? }`, who a stored
 * booking person id belongs to. [people] is `BookingPersonInput` (`{ accounts, operatives, managers? }`). Null when the
 * engine had no answer. iOS: `CanonicalBusinessEngine.resolveBookingPerson`.
 */
suspend fun RulebookEngine.resolveBookingPerson(operativeId: String, people: JsonObject): JsonObject? =
    call("resolveBookingPerson", args(JsonPrimitive(operativeId), people)).valueOrNull() as? JsonObject

/**
 * `bookingIdsForPerson(operativeId, input)`: every id the person behind a stored booking person id goes by (the stored
 * id first). Null when the engine had no answer. iOS: `CanonicalBusinessEngine.bookingIdsForPerson`.
 */
suspend fun RulebookEngine.bookingIdsForPerson(operativeId: String, people: JsonObject): List<String>? =
    (call("bookingIdsForPerson", args(JsonPrimitive(operativeId), people)).valueOrNull() as? JsonArray)
        ?.map { it.asText() ?: return null }

/** `leaveCheckPersonForBooking`'s answer: the person a booking's leave check reads (iOS's tuple of the same fields). */
data class LeaveCheckPerson(val id: String, val userId: String?, val operativeIds: List<String>, val email: String?)

/**
 * `leaveCheckPersonForBooking(storedId, { accounts, operatives })` (1.133.0, P76, owner decision 20 Dec): the person a
 * booking's leave check reads — `bookingIdsForPerson` of [storedId], plus the account an `operatives` row they go by
 * links to (`linkedUserId`, else `userId`, else `uid`) and every row linked to their account, a link counting only
 * when no other account has the row's email. [input] is [leaveCheckPersonInput]'s `{ accounts, operatives }`. Null when
 * the engine had no answer. iOS twin: `CanonicalBusinessEngine.leaveCheckPersonForBooking(_:accounts:operatives:)`
 * (`Rulebook+BookingLeaveConflicts.swift`).
 */
suspend fun RulebookEngine.leaveCheckPersonForBooking(storedId: String, input: JsonObject): LeaveCheckPerson? {
    val row = call("leaveCheckPersonForBooking", args(JsonPrimitive(storedId), input)).valueOrNull() as? JsonObject ?: return null
    val ids = when (val raw = row["operativeIds"]) {
        is JsonArray -> raw.map { it.asText() ?: return null }
        else -> return null
    }
    return LeaveCheckPerson(
        id = row["id"].asText() ?: return null,
        userId = row["userId"].asText()?.takeIf { it.isNotEmpty() },
        operativeIds = ids,
        email = row["email"].asText()?.takeIf { it.isNotEmpty() },
    )
}

/** One `people` entry for [bookingLeaveConflicts] (iOS `BookingLeaveConflictInputs.Person.payload`, web `LeaveConflictPerson`). */
fun bookingLeavePerson(id: String, userId: String?, operativeIds: List<String>, email: String?): JsonObject {
    val row = LinkedHashMap<String, JsonElement>()
    row["id"] = JsonPrimitive(id)
    row["operativeIds"] = JsonArray(operativeIds.map(::JsonPrimitive))
    row["userId"] = userId?.takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull
    row["email"] = email?.takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull
    return JsonObject(row)
}
