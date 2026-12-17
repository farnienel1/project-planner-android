package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A manager's leave decisions (RULEBOOK §9 "Who decides", §16; web `lib/canonical/leaveRequests.ts`,
// `annualLeaveTeam.ts`). iOS: the `CanonicalBusinessEngine` wrappers of the same names (`Rulebook+AnnualLeave.swift`,
// `Rulebook+AnnualLeaveTeam.swift`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `leaveDecisionRequester(request, roster)` (1.40.0, owner decision 13 Nov, item 17): the person a decision on [request]
 * is judged on — the users document its `userId` (else `operativeId`) names, else `{ id }` of the first stored id —
 * never the person a catalogue row's email points at. `Answered(null)`: the record stores no person. Null: no answer.
 * iOS: `CanonicalBusinessEngine.leaveDecisionRequester(userId:operativeId:roster:)` (`Rulebook+AnnualLeaveTeam.swift`).
 */
suspend fun RulebookEngine.leaveDecisionRequester(request: JsonObject, roster: List<JsonObject>): Answered<JsonObject>? =
    when (val answer = call("leaveDecisionRequester", args(request, JsonArray(roster))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(answer)
        else -> null
    }

/**
 * `canDecideLeave(viewer, requester, roster)`: may [viewer] (`{ id, role }`) approve or decline [requester]'s leave —
 * never their own under any of their ids; an admin outside operative mode any; anyone else only as one of the
 * requester's `leaveApproverIds`. Null without an answer. iOS: `CanonicalBusinessEngine.canDecideLeave(viewer:requester:roster:)`
 * (`Rulebook+AnnualLeave.swift`).
 */
suspend fun RulebookEngine.canDecideLeave(viewer: JsonObject, requester: JsonObject, roster: List<JsonObject>): Boolean? =
    (call("canDecideLeave", args(viewer, requester, JsonArray(roster))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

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
