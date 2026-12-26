package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Removing someone else's approved leave, and the notices a manager's book, change or removal sends the person
// (RULEBOOK 1.137.0 §9 "Annual leave → Team", §2 `annual_leave.remove_for_other`, §13; Android proposals P410, P411).
// Kotlin passes inputs and reads answers back; null is "no answer". The iPhone has no rulebook wrapper for these yet:
// it builds the words in Swift (`NotificationService.notifyAnnualLeaveBookingConfirmation`,
// `notifyAnnualLeaveCancelledByManager`, `AnnualLeaveRemoveBookingConfirm`), and the rulebook now holds them.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `OTHER_LEAVE_REMOVE_COPY` (1.137.0, P411): "Remove this annual leave day"; "Remove annual leave?" / "Are you sure you
 * want to remove this user's annual leave booking? It has already been approved and booked in.", Remove / Keep it; then
 * "Success" / "Annual leave deleted.". iOS: the words of `AnnualLeaveRemoveBookingConfirm` and `removeApprovedBooking`.
 */
data class OtherLeaveRemoveCopy(
    val buttonLabel: String,
    val confirmTitle: String,
    val confirmMessage: String,
    val confirmLabel: String,
    val keepLabel: String,
    val removed: String,
    val successTitle: String,
)

/** `OTHER_LEAVE_REMOVE_COPY`; null without an answer (or with any of its words missing). */
suspend fun RulebookEngine.otherLeaveRemoveCopy(): OtherLeaveRemoveCopy? {
    val obj = constant("OTHER_LEAVE_REMOVE_COPY").valueOrNull() as? JsonObject ?: return null
    return OtherLeaveRemoveCopy(
        buttonLabel = obj["buttonLabel"].textOrNull() ?: return null,
        confirmTitle = obj["confirmTitle"].textOrNull() ?: return null,
        confirmMessage = obj["confirmMessage"].textOrNull() ?: return null,
        confirmLabel = obj["confirmLabel"].textOrNull() ?: return null,
        keepLabel = obj["keepLabel"].textOrNull() ?: return null,
        removed = obj["removed"].textOrNull() ?: return null,
        successTitle = obj["successTitle"].textOrNull() ?: return null,
    )
}

/**
 * `canDecideLeave(viewer, requester, roster)`: [viewer] (`{ id, role }`) may decide — and so remove (1.137.0, P411) —
 * [requester]'s leave: an admin outside operative mode, or one of `leaveApproverIds(requester)`; never the requester
 * under any of their ids. [requester] is `leaveDecisionRequester(record, roster)`. Null without an answer. iOS twin:
 * `CanonicalBusinessEngine.canDecideLeave(viewer:requester:roster:)` (`Rulebook+AnnualLeave.swift`), asked by
 * `OperativeAnnualLeaveCalendarView.canDecide(_:)`.
 */
suspend fun RulebookEngine.canDecideLeave(viewer: JsonObject, requester: JsonObject, roster: List<JsonObject>): Boolean? =
    (call("canDecideLeave", args(viewer, requester, JsonArray(roster))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull

/** The leave a notice is about: its record id, recipient and days, as `holidayDecisionDateText` reads them. */
data class LeaveNoticeSubject(
    val holidayId: String,
    val recipientUserId: String?,
    val startDayKey: String?,
    val endDayKey: String?,
    val timeSlot: String?,
    /** The person whose leave it is (a ghost gets no notice), or null. */
    val person: JsonObject?,
)

private fun LeaveNoticeSubject.input(managerKey: String, manager: JsonObject?) = JsonObject(mapOf(
    "holidayId" to JsonPrimitive(holidayId),
    "recipientUserId" to text(recipientUserId),
    managerKey to (manager ?: JsonNull),
    "startDayKey" to text(startDayKey),
    "endDayKey" to text(endDayKey),
    "timeSlot" to text(timeSlot),
    "person" to (person ?: JsonNull),
))

private fun noticeAnswer(answer: JsonElement?): Answered<JsonObject>? = when (answer) {
    null -> null
    JsonNull -> Answered(null)
    is JsonObject -> Answered(answer)
    else -> null
}

/**
 * `holidayBookedForYouNotice({ holidayId, recipientUserId, bookedBy, startDayKey, endDayKey, timeSlot, person })`
 * (1.137.0, P410): the person's inbox row `{ id, type, title, message, userId, relatedId }` when a manager books or
 * changes their leave — "Pat Lee booked your annual leave for 8 Dec 2026 (FULL DAY). Tap to view your annual leave.",
 * [bookedBy] named by the rulebook from their own record (P500, `noticePersonName`), "Your manager" when it has neither
 * a name nor an email. [changedAtMs] (1.198.0): the moment of a CHANGE of the leave, so each change is a notice of its
 * own; null when the leave is booked. `Answered(null)`: no record, no recipient, or a ghost. Null without an answer. iOS:
 * `NotificationService.notifyAnnualLeaveBookingConfirmation` (words in Swift; no rulebook wrapper yet).
 */
suspend fun RulebookEngine.holidayBookedForYouNotice(subject: LeaveNoticeSubject, bookedBy: JsonObject?, changedAtMs: Long? = null): Answered<JsonObject>? {
    val input = subject.input("bookedBy", bookedBy)
    val asked = if (changedAtMs == null) input else JsonObject(input + ("changedAtMs" to JsonPrimitive(changedAtMs)))
    return noticeAnswer(call("holidayBookedForYouNotice", args(asked)).valueOrNull())
}

/**
 * `holidayCancelledByManagerNotice({ …, manager })` (1.137.0, P410): the person's inbox row when a manager removes
 * their approved leave — "Pat Lee has cancelled your annual leave request for 8 Dec 2026 (FULL DAY).", [manager]
 * named as above (P500), "Manager" when their record has neither a name nor an email. `Answered(null)`: no record, no
 * recipient, or a ghost. Null without an answer. iOS:
 * `NotificationService.notifyAnnualLeaveCancelledByManager` (words in Swift; no rulebook wrapper yet).
 */
suspend fun RulebookEngine.holidayCancelledByManagerNotice(subject: LeaveNoticeSubject, manager: JsonObject?): Answered<JsonObject>? =
    noticeAnswer(call("holidayCancelledByManagerNotice", args(subject.input("manager", manager))).valueOrNull())

/** `HOLIDAY_BOOKED_FOR_YOU_NOTICE_TITLE` ("Annual Leave Booking Confirmation"); null without an answer. */
suspend fun RulebookEngine.holidayBookedForYouNoticeTitle(): String? =
    constant("HOLIDAY_BOOKED_FOR_YOU_NOTICE_TITLE").valueOrNull().textOrNull()

/** `HOLIDAY_CANCELLED_BY_MANAGER_NOTICE_TITLE` ("Annual Leave Cancelled"); null without an answer. */
suspend fun RulebookEngine.holidayCancelledByManagerNoticeTitle(): String? =
    constant("HOLIDAY_CANCELLED_BY_MANAGER_NOTICE_TITLE").valueOrNull().textOrNull()

/**
 * `leaveOperativeRowIdForAccount({ account, operatives })` (1.137.0, P410): the `operativeId` leave booked for [account]
 * carries — the first `operatives` row (placeholders skipped) on the account's email (trimmed, any case), else for an
 * account with no email the row whose id is the account's id; the row id as stored. `Answered(null)`: no such row. Null
 * without an answer. iOS: `HolidayStore.createRequests(…, operativeId: person.operativeId)` (matched in Swift).
 */
suspend fun RulebookEngine.leaveOperativeRowIdForAccount(account: JsonObject, operatives: List<JsonObject>): Answered<String>? =
    when (val answer = call(
        "leaveOperativeRowIdForAccount",
        args(JsonObject(mapOf("account" to account, "operatives" to JsonArray(operatives)))),
    ).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.textOrNull()?.let { Answered(it) }
    }

/**
 * `noticePersonName(person)`: how a notice names [person] — first name and surname, else display name, name or email,
 * else "Someone". Null without an answer. iOS: `AppUser.fullName ?? email` where the notices are sent.
 */
suspend fun RulebookEngine.noticePersonName(person: JsonObject): String? =
    call("noticePersonName", args(person)).valueOrNull().textOrNull()

/**
 * `personSignatureName(user)` (§8, P79 (a)): the name stored beside a signature or on a saved report — first name and
 * surname, else the email; empty when the person has neither. Null without an answer. A name inside a notice is
 * [noticePersonName] instead (§13). iOS: `AppUser.fullName`, else `email`, in Swift.
 */
suspend fun RulebookEngine.personSignatureName(user: JsonObject): String? =
    call("personSignatureName", args(user)).valueOrNull().textOrNull()
