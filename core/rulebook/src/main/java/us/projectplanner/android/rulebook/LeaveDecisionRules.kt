package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A manager's leave decisions (RULEBOOK §9 "Who decides"; web `lib/canonical/leaveRequests.ts`). Who may decide is
// `leaveDecisionQueue` (`LeaveRules.kt`, which asks `leaveDecisionRequester` and `canDecideLeave` itself); this is the
// write. iOS: the `CanonicalBusinessEngine` wrapper of the same name (`Rulebook+AnnualLeave.swift`). Kotlin only passes
// inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `holidayDecisionWriteFields({ status, approverUid, decisionNote })`: the partial update of a decision —
 * `{ status, approvedByUserId, decisionNote }` (the note trimmed, null when blank). [status] is `approved` or
 * `rejected`. `Answered(null)`: the rulebook refused the decision (an unknown status or no approver). Null: no answer.
 * The app adds the server `approvedAt` (RULEBOOK §9 "A decision writes `status`, `approvedByUserId`, `approvedAt` …";
 * iOS `FirebaseBackend.decideHolidayBooking`, web `holidayStore.decideBooking`) and the write metadata. iOS:
 * `CanonicalBusinessEngine.holidayDecisionWriteFields(status:approverUid:decisionNote:)`.
 */
suspend fun RulebookEngine.holidayDecisionWriteFields(status: String, approverUid: String, decisionNote: String?): Answered<JsonObject>? {
    val input = JsonObject(mapOf(
        "status" to JsonPrimitive(status),
        "approverUid" to JsonPrimitive(approverUid),
        "decisionNote" to (decisionNote?.let(::JsonPrimitive) ?: JsonNull),
    ))
    return when (val answer = call("holidayDecisionWriteFields", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(answer)
        else -> null
    }
}

/** The two decision words `holidayDecisionWriteFields` takes (its `status`). Names only; the rulebook writes them. */
object HolidayDecisionStatus {
    const val APPROVED = "approved"
    const val REJECTED = "rejected"
}
