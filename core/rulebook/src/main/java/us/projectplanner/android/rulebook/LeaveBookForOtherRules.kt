package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Booking or changing leave for someone else from their leave calendar (RULEBOOK §9 "Self-booking" and "Annual leave →
// Team": "iOS offers 'book leave for someone' only when `canDecideLeave` allows it (`canBookLeaveFor`)"; §2
// `annual_leave.book_for_other`, online only). The write itself is `holidayRequestCreateDocument` (approved, by the
// viewer) or `holidaySlotChangeWriteFields`. Kotlin passes inputs and reads answers back; null is "no answer".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/** The `OFFLINE_ACTIONS` id of booking (or changing) leave for another person (online only since 1.125.0, P188). */
object LeaveBookForOtherAction {
    const val BOOK_FOR_OTHER = "annual_leave.book_for_other"

    /** Removing someone else's approved leave (online only since 1.137.0, P411; the iPhone queued it offline). */
    const val REMOVE_FOR_OTHER = "annual_leave.remove_for_other"
}

/**
 * `canBookLeaveFor(viewer, person, roster)`: the viewer may book approved leave for [person] (= `canDecideLeave`: the
 * person's line manager or an admin, never another manager; a catalogue row with no account, admins only). [person] is
 * the person's users row, or `{ id, email }` of a catalogue row with no account, as iOS passes the requester. Null
 * without an answer. iOS twin: `CanonicalBusinessEngine.canBookLeaveFor(viewer:person:roster:)` (Rulebook+Ghosts.swift);
 * `OperativeAnnualLeaveCalendarView.canBookForPerson` asks `canDecideLeave`, the same answer.
 */
suspend fun RulebookEngine.canBookLeaveFor(viewer: JsonObject, person: JsonObject, roster: List<JsonObject>): Boolean? =
    (call("canBookLeaveFor", args(viewer, person, JsonArray(roster))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull
