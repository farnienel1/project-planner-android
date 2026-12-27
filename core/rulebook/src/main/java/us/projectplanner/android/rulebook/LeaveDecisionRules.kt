package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A manager's leave decisions (RULEBOOK §9 "Who decides"; web `lib/canonical/leaveRequests.ts`). Who may decide is
// `leaveDecisionList` (`LeaveRules.kt`, which asks `leaveDecisionRequester` and `canDecideLeave` itself); this is the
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

// Rulebook 1.131.0 (Android P272, P274, P275; web `lib/canonical/leaveDecisions.ts`; RULEBOOK §9 "Who decides", §13).
// iOS twins: `ownLeaveRowAction`, `OWN_LEAVE_REMOVE_COPY` and `ownLeaveRemoveOutcomeText` are wrapped in
// `Rulebook+OwnLeave.swift` (iOS 1.133.0). iOS still decides these in Swift: `isCancellationRequest`, `HolidayStore.refuseCancellation`, `NotificationService.notifyHolidayRequestDecisionToUser`
// and `notifyAnnualLeaveCancellationRefused`.

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `holidayCancellationRequested(record)`: a cancellation has been asked for (`cancellationRequestedAt` set, or
 * `cancellationRequestedByUserId` set). Null without an answer.
 */
suspend fun RulebookEngine.holidayCancellationRequested(record: JsonObject): Boolean? =
    (call("holidayCancellationRequested", args(record)).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/** `ownLeaveRowAction`'s three answers. Names only; the rulebook picks one. */
object OwnLeaveRowAction {
    const val REMOVE = "remove"
    const val REQUEST_CANCELLATION = "requestCancellation"
    const val NONE = "none"
}

/**
 * `ownLeaveRowAction(record, { selfBooks, todayDayKey })` (1.131.0; 1.133.0 P300): what the person's own leave row
 * offers — [OwnLeaveRowAction.REMOVE] (a self-booker, on a record that is not rejected and whose `endDayKey` is not
 * before [todayDayKey]), [OwnLeaveRowAction.REQUEST_CANCELLATION] (approved, none asked yet) or
 * [OwnLeaveRowAction.NONE]. [record] is the reader's record (`parseHolidayDocument`), [selfBooks]
 * `canSelfBookAnnualLeave`, [todayDayKey] the organisation's today (`dayKeyInOrganizationZone`, never the phone's
 * zone). iOS twin: `CanonicalBusinessEngine.ownLeaveRowAction(status:endDayKey:cancellationRequested:selfBooks:todayDayKey:)`
 * (`Rulebook+OwnLeave.swift`). Null without an answer.
 */
suspend fun RulebookEngine.ownLeaveRowAction(record: JsonObject, selfBooks: Boolean, todayDayKey: String): String? =
    call(
        "ownLeaveRowAction",
        args(record, JsonObject(mapOf("selfBooks" to JsonPrimitive(selfBooks), "todayDayKey" to JsonPrimitive(todayDayKey)))),
    ).valueOrNull().textOrNull()

/**
 * `ownLeaveSlotChangeAllowed(record, { selfBooks, viewer })` (1.198.0, P956; RULEBOOK §9): whether the person may change
 * their own [record] between full day and half day, as the server allows it: a request still waiting always, approved leave
 * only with [selfBooks] (`canSelfBookAnnualLeave`), or stored under an older id of theirs only for an admin. [viewer] is the
 * signed-in person as `canDecideLeave` takes them. Null without an answer. iOS twin: not yet.
 */
suspend fun RulebookEngine.ownLeaveSlotChangeAllowed(record: JsonObject, selfBooks: Boolean, viewer: JsonObject): Boolean? =
    (call("ownLeaveSlotChangeAllowed", args(record, JsonObject(mapOf("selfBooks" to JsonPrimitive(selfBooks), "viewer" to viewer)))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/** `OWN_LEAVE_REMOVE_COPY` (1.133.0, P300): "Remove this booking?", Remove / Keep it, "Annual leave removed.". */
data class OwnLeaveRemoveCopy(val confirmTitle: String, val confirmLabel: String, val keepLabel: String, val removed: String)

/** `OWN_LEAVE_REMOVE_COPY`; null without an answer. iOS twin: `CanonicalBusinessEngine.ownLeaveRemoveCopy`. */
suspend fun RulebookEngine.ownLeaveRemoveCopy(): OwnLeaveRemoveCopy? {
    val obj = constant("OWN_LEAVE_REMOVE_COPY").valueOrNull() as? JsonObject ?: return null
    return OwnLeaveRemoveCopy(
        confirmTitle = obj["confirmTitle"].textOrNull() ?: return null,
        confirmLabel = obj["confirmLabel"].textOrNull() ?: return null,
        keepLabel = obj["keepLabel"].textOrNull() ?: return null,
        removed = obj["removed"].textOrNull() ?: return null,
    )
}

/** `ownLeaveRemoveOutcomeText`'s outcomes (iOS `RulebookOwnLeaveRemoveOutcome`). Names only. */
object OwnLeaveRemoveOutcome {
    const val REMOVED = "removed"
    const val PENDING_SYNC = "pendingSync"
    const val FAILED = "failed"
}

/**
 * `ownLeaveRemoveOutcomeText(outcome)` (1.133.0, P300): "Annual leave removed." only once the server confirmed it,
 * `PENDING_SYNC_MESSAGE` while Firestore holds it, `OWN_LEAVE_REMOVE_FAILED_MESSAGE` otherwise. iOS twin:
 * `CanonicalBusinessEngine.ownLeaveRemoveOutcomeText(_:)`. Null without an answer.
 */
suspend fun RulebookEngine.ownLeaveRemoveOutcomeText(outcome: String): String? =
    call("ownLeaveRemoveOutcomeText", args(JsonPrimitive(outcome))).valueOrNull().textOrNull()

/** `OWN_LEAVE_REMOVE_FAILED_MESSAGE` (1.133.0, P300); null without an answer. */
suspend fun RulebookEngine.ownLeaveRemoveFailedMessage(): String? =
    constant("OWN_LEAVE_REMOVE_FAILED_MESSAGE").valueOrNull().textOrNull()

/**
 * `leaveDecisionNoteText(note)` (1.133.0, P159): a decision note as every app shows it, "Manager note: Crew covered"
 * (`LEAVE_DECISION_NOTE_LABEL`), for any status; "" when the note is blank. iOS twin:
 * `CanonicalBusinessEngine.leaveDecisionNoteText(_:)` (`Rulebook+OwnLeave.swift`). Null without an answer.
 */
suspend fun RulebookEngine.leaveDecisionNoteText(note: String?): String? =
    call("leaveDecisionNoteText", args(note?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().textOrNull()

/** `LEAVE_DECISION_NOTE_LABEL` (1.133.0, P159): "Manager note". Null without an answer. */
suspend fun RulebookEngine.leaveDecisionNoteLabel(): String? = constant("LEAVE_DECISION_NOTE_LABEL").valueOrNull().textOrNull()

/** `leaveDecisionActions`' answers. Names only; the rulebook picks them. */
object LeaveDecisionAction {
    const val APPROVE = "approve"
    const val DECLINE = "decline"
    const val APPROVE_CANCELLATION = "approveCancellation"
    const val KEEP_BOOKING = "keepBooking"
}

/**
 * `leaveDecisionActions(viewer, record, roster)`: the buttons a decider gets on one record ([LeaveDecisionAction]) —
 * only when `canDecideLeave` allows it: pending → approve / decline; approved with a cancellation asked →
 * approveCancellation / keepBooking; otherwise none (an empty list). [viewer] is `{ id, role }`, [record] the reader's
 * record, [roster] the organisation's users (parsed). Null without an answer.
 */
suspend fun RulebookEngine.leaveDecisionActions(viewer: JsonObject, record: JsonObject, roster: List<JsonObject>): List<String>? =
    (call("leaveDecisionActions", args(viewer, record, JsonArray(roster))).valueOrNull() as? JsonArray)
        ?.map { it.textOrNull() ?: return null }

/**
 * `holidayCancellationRefusalWriteFields()` (Keep Booking): the partial update that refuses a request to cancel approved
 * leave — `{ set: { cancellationRequestedAt: null, cancellationRequestedByUserId: null }, withWriteMetadata: true }`, as
 * given. Null without an answer.
 */
suspend fun RulebookEngine.holidayCancellationRefusalWriteFields(): JsonObject? =
    call("holidayCancellationRefusalWriteFields", JsonArray(emptyList())).valueOrNull() as? JsonObject

/** `HOLIDAY_DECISION_SERVER_TIME_FIELDS` (`["approvedAt"]`): written as the server time with a decision. Null without an answer. */
suspend fun RulebookEngine.holidayDecisionServerTimeFields(): List<String>? =
    (constant("HOLIDAY_DECISION_SERVER_TIME_FIELDS").valueOrNull() as? JsonArray)?.map { it.textOrNull() ?: return null }

/** `holidayDecisionNotice`'s four kinds. Names only. */
object HolidayDecisionNoticeKind {
    const val APPROVED = "approved"
    const val DECLINED = "declined"
    const val CANCELLATION_APPROVED = "cancellationApproved"
    const val CANCELLATION_DECLINED = "cancellationDeclined"
}

/**
 * `holidayDecisionNotice({ kind, holidayId, recipientUserId, decidedBy, startDayKey, endDayKey, timeSlot, reason,
 * cancellationRequestedAtMs })`: the requester's inbox row `{ id, type, title, message, userId, relatedId }` in web's words ("Pat Lee approved your
 * annual leave request for 8 Dec 2026 (FULL DAY)."), its id the rulebook's of `holidayDecision|{id}|{user}|…`.
 * [decidedBy] is the decider's own record (P500): the rulebook names them (`noticePersonName`), "Manager" when it has
 * neither a name nor an email. [cancellationRequestedAtMs] (1.188.0, point 80) is the record's `cancellationRequestedAt` as
 * decided on, so the answer to each request to cancel is its own notice.
 * `Answered(null)`: the rulebook refused the input (no record, no recipient or an unknown kind). Null without an answer.
 */
suspend fun RulebookEngine.holidayDecisionNotice(
    kind: String,
    holidayId: String,
    recipientUserId: String,
    decidedBy: JsonObject?,
    startDayKey: String?,
    endDayKey: String?,
    timeSlot: String?,
    reason: String?,
    cancellationRequestedAtMs: Long? = null,
): Answered<JsonObject>? {
    val input = JsonObject(mapOf(
        "kind" to JsonPrimitive(kind),
        "holidayId" to JsonPrimitive(holidayId),
        "recipientUserId" to JsonPrimitive(recipientUserId),
        "decidedBy" to (decidedBy ?: JsonNull),
        "startDayKey" to (startDayKey?.let(::JsonPrimitive) ?: JsonNull),
        "endDayKey" to (endDayKey?.let(::JsonPrimitive) ?: JsonNull),
        "timeSlot" to (timeSlot?.let(::JsonPrimitive) ?: JsonNull),
        "reason" to (reason?.let(::JsonPrimitive) ?: JsonNull),
        "cancellationRequestedAtMs" to JsonPrimitive(cancellationRequestedAtMs),
    ))
    return when (val answer = call("holidayDecisionNotice", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(answer)
        else -> null
    }
}

/**
 * `holidayDecisionDateText({ startDayKey, endDayKey, timeSlot })`: "8 Dec 2026 (FULL DAY)" or "8 Dec 2026 – 10 Dec 2026
 * (AM)"; empty without a first day. Null without an answer.
 */
suspend fun RulebookEngine.holidayDecisionDateText(startDayKey: String, endDayKey: String?, timeSlot: String?): String? =
    call("holidayDecisionDateText", args(JsonObject(mapOf(
        "startDayKey" to JsonPrimitive(startDayKey),
        "endDayKey" to (endDayKey?.let(::JsonPrimitive) ?: JsonNull),
        "timeSlot" to (timeSlot?.let(::JsonPrimitive) ?: JsonNull),
    )))).valueOrNull().textOrNull()

/** `HOLIDAY_DECISION_NOTICE_TITLES`: kind → title ("Annual Leave Approved", …). Null without an answer. */
suspend fun RulebookEngine.holidayDecisionNoticeTitles(): Map<String, String>? =
    (constant("HOLIDAY_DECISION_NOTICE_TITLES").valueOrNull() as? JsonObject)?.mapValues { (_, v) -> v.textOrNull() ?: return null }

/**
 * `holidayDecisionRecipients(requester, decider, roster)`: who is told of a decision — the requester's account, never
 * the decider (RULEBOOK §13). Null without an answer. iOS: `CanonicalBusinessEngine.holidayDecisionRecipients`
 * (`NotificationService.notifyHolidayRequestDecisionToUser`).
 */
suspend fun RulebookEngine.holidayDecisionRecipients(requester: JsonObject, decider: JsonObject, roster: List<JsonObject>): List<String>? =
    (call("holidayDecisionRecipients", args(requester, decider, JsonArray(roster))).valueOrNull() as? JsonArray)
        ?.map { it.textOrNull() ?: return null }

/**
 * `leaveDecisionRequester(record, roster)`: whose leave [record] is — the roster row of its `userId`, else of its
 * `operativeId`, else `{ id }` of the first. `Answered(null)` when the record names nobody. Null without an answer.
 * iOS: `AnnualLeaveApproval.requester(for:users:operatives:)`.
 */
suspend fun RulebookEngine.leaveDecisionRequester(record: JsonObject, roster: List<JsonObject>): Answered<JsonObject>? =
    requesterOf(call("leaveDecisionRequester", args(record, JsonArray(roster))))

/**
 * [leaveDecisionRequester] for each of [records], in order: every call carries the whole roster, so as many go per trip as
 * [tripSizeCarrying] allows. Null when any had no answer.
 */
suspend fun RulebookEngine.leaveDecisionRequesterEach(records: List<JsonObject>, roster: List<JsonObject>): List<Answered<JsonObject>>? {
    if (records.isEmpty()) return emptyList()
    val all = JsonArray(roster)
    return batchInTrips(records.map { RuleCall("leaveDecisionRequester", args(it, all)) }, TripSize.carrying(all)).map { requesterOf(it) ?: return null }
}

private fun requesterOf(answer: RuleAnswer): Answered<JsonObject>? = when (val row = answer.valueOrNull()) {
    null -> null
    JsonNull -> Answered(null)
    is JsonObject -> Answered(row)
    else -> null
}

/**
 * `leaveDecisionPeerNotices(input)` (§13, P664): after a leave decision, the requester's other active line managers'
 * inbox rows, whole and ready to save (`line_manager_peer_update`: fixed id, title, message, userId, relatedId). Never
 * the decider or the person; an empty list is an answer (nobody to tell). [kind] is one of [HolidayDecisionNoticeKind];
 * both names are `personSignatureName`'s, as they are part of the row's id. [cancellationRequestedAtMs] as
 * [holidayDecisionNotice]. Null without an answer. iOS:
 * `notifyAnnualLeavePeerManagers` and `HolidayView.notifyPeerLineManagers`, in Swift.
 */
suspend fun RulebookEngine.leaveDecisionPeerNotices(
    kind: String,
    holidayId: String,
    subject: JsonObject,
    subjectName: String,
    decider: JsonObject,
    decidedByName: String,
    startDayKey: String?,
    endDayKey: String?,
    timeSlot: String?,
    roster: List<JsonObject>,
    cancellationRequestedAtMs: Long? = null,
): List<JsonObject>? {
    val input = JsonObject(
        mapOf(
            "kind" to JsonPrimitive(kind),
            "holidayId" to JsonPrimitive(holidayId),
            "subject" to subject,
            "subjectName" to JsonPrimitive(subjectName),
            "decider" to decider,
            "decidedByName" to JsonPrimitive(decidedByName),
            "startDayKey" to JsonPrimitive(startDayKey),
            "endDayKey" to JsonPrimitive(endDayKey),
            "timeSlot" to JsonPrimitive(timeSlot),
            "roster" to JsonArray(roster),
            "cancellationRequestedAtMs" to JsonPrimitive(cancellationRequestedAtMs),
        ),
    )
    val rows = call("leaveDecisionPeerNotices", args(input)).valueOrNull() as? JsonArray ?: return null
    return rows.map { it as? JsonObject ?: return null }
}
