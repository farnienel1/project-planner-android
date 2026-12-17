package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.HolidayDecisionStatus
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canDecideLeave
import us.projectplanner.android.rulebook.holidayDecisionWriteFields
import us.projectplanner.android.rulebook.leaveDecisionQueue
import us.projectplanner.android.rulebook.leaveDecisionRequester
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseHolidays

/** What a manager decides on a waiting leave record (iOS `HolidayView.approveRequest` / `declineRequest`). */
sealed interface LeaveDecision {
    /** Approve a pending request ("Approve"). */
    data object Approve : LeaveDecision

    /** Decline a pending request ("Decline"), with the optional reason typed ([note]; blank clears it). */
    data class Decline(val note: String = "") : LeaveDecision

    /** Accept a request to cancel approved leave ("Approve Cancellation"): the record is removed (RULEBOOK §9). */
    data object ApproveCancellation : LeaveDecision
}

/** What one decision came to. The screen words each one; none is a guess. */
sealed interface LeaveDecisionResult {
    /** The server confirmed it. */
    data object Saved : LeaveDecisionResult

    /** Offline: `offlineAvailability('approvals.annual_leave')` is online only. [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. */
    data class OnlineOnly(val message: String) : LeaveDecisionResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : LeaveDecisionResult

    /**
     * Read again from the server, the record is no longer waiting for this person's decision (`leaveDecisionQueue`
     * leaves it out: decided, withdrawn or removed elsewhere), or it changed between a request and a cancellation
     * request. Nothing was written.
     */
    data object NoLongerWaiting : LeaveDecisionResult

    /** The server refused it or it could not be sent; [message] is Firestore's. */
    data class Failed(val message: String) : LeaveDecisionResult
}

/** Who decides and over which people: the viewer `{ id, role }` and the organisation's users (parsed), as the queue takes them. */
data class LeaveDecisionBasis(val viewer: JsonObject, val roster: List<JsonObject>)

/** The decision screens' view of [LeaveDecider], so their view models are tested with a fake. */
interface LeaveDeciding {
    /** The phone's connection: the buttons are asked again when it changes. */
    val connection: StateFlow<Boolean>

    /** Null when a decision may be made now; otherwise why not ([LeaveDecisionResult.OnlineOnly], or no answer). */
    suspend fun blocked(): LeaveDecisionResult?

    /** The viewer and roster [org] has loaded; null without an answer (or not within a few seconds). */
    suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis?

    /** `leaveDecisionRequester` then `canDecideLeave` for one parsed record; null without an answer. */
    suspend fun canDecide(basis: LeaveDecisionBasis, record: JsonObject): Boolean?

    /** Makes [decision] on the stored record [recordId] ([LeaveDecider.decide]). */
    suspend fun decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision): LeaveDecisionResult
}

/**
 * A manager's leave decisions (parity A62 "decisions (wave 4)", A63 pending-day panel; RULEBOOK §9 "Who decides", §2).
 * iOS: `HolidayView.approveRequest` / `declineRequest` and `OperativeAnnualLeaveCalendarView.approvePending` /
 * `declinePending` → `HolidayStore.approveBooking` / `rejectBooking` / `deleteBooking` →
 * `FirebaseBackend.decideHolidayBooking` / `deleteHolidayBooking`. Every decision is the rulebook's:
 *
 * - **Offline**: `offlineAvailability('approvals.annual_leave')` (online only in the rulebook; iOS `.onlineOnly`).
 * - **Who**: `leaveDecisionRequester` then `canDecideLeave` for the buttons; at the write, the record read again from
 *   the server in the transaction, `parseHolidayDocument`, and `leaveDecisionQueue(viewer, [record], roster)` — still
 *   pending or asked to be cancelled, and this viewer may decide it. iOS does not read it again (it writes from its
 *   copy); Firestore's rules (`hbCanDecide`) hold the same either way.
 * - **Approve / Decline**: one partial update, `holidayDecisionWriteFields({ status, approverUid, decisionNote })` with
 *   the server `approvedAt` and `writeMetadataFields(uid, 'android')` (iOS `decideHolidayBooking`, web
 *   `decideBooking`). Only for a record that is not a cancellation request.
 * - **Approve Cancellation**: the record is removed (RULEBOOK §9 "an approver accepts (the record is removed)"; iOS
 *   `deleteHolidayBooking`, web `deleteBooking`: a bare delete, no tombstone — `TOMBSTONED_BOOKING_COLLECTIONS` does not
 *   list `holidayBookings`). One delete in the same transaction. Only for a cancellation request.
 * - **Not here**: Keep Booking (refusing a cancellation: no rulebook write builder, iOS clears the two request fields in
 *   Swift; web proposal P275, known issue #185) and the notices of a decision (the words, ids and type are Swift-only
 *   on iOS; web proposal P274, known issue #184).
 */
class LeaveDecider(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    /** How long [basis] waits for the viewer and roster the open page has already loaded. */
    private val basisWaitMs: Long = 5_000,
) : LeaveDeciding {
    override val connection: StateFlow<Boolean> get() = online

    override suspend fun blocked(): LeaveDecisionResult? {
        val availability = engine.offlineAvailability(ACTION) ?: return LeaveDecisionResult.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return LeaveDecisionResult.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return LeaveDecisionResult.RulesUnavailable)
    }

    override suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis? = withTimeoutOrNull(basisWaitMs) {
        val viewer = org.viewer.first { it !is ViewerState.Loading } as? ViewerState.Ready ?: return@withTimeoutOrNull null
        val users = org.users.first() as? Live.Rows ?: return@withTimeoutOrNull null
        val role = viewer.viewer.viewer["role"] ?: return@withTimeoutOrNull null
        // The viewer as Annual leave's queue takes them (`AnnualLeaveData`): the signed-in id and the role.
        LeaveDecisionBasis(JsonObject(mapOf("id" to JsonPrimitive(session.uid), "role" to role)), users.items)
    }

    override suspend fun canDecide(basis: LeaveDecisionBasis, record: JsonObject): Boolean? {
        val requester = engine.leaveDecisionRequester(record, basis.roster) ?: return null
        // A record that stores no person is decided by nobody (`leaveDecisionQueue` leaves it out the same way).
        val person = requester.value ?: return false
        return engine.canDecideLeave(basis.viewer, person, basis.roster)
    }

    /**
     * Makes [decision] on `organizations/{org}/holidayBookings/{recordId}` in one transaction: the record is read from
     * the server, judged again ([LeaveDecider]'s "Who"), then updated or removed. Online only.
     */
    override suspend fun decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision): LeaveDecisionResult {
        blocked()?.let { return it }
        val id = recordId.trim()
        if (id.isEmpty() || '/' in id) return LeaveDecisionResult.NoLongerWaiting
        // The decision's fields are the rulebook's, worked out before the transaction (they depend on nothing stored).
        val fields: JsonObject? = when (decision) {
            LeaveDecision.ApproveCancellation -> null
            LeaveDecision.Approve -> decisionFields(HolidayDecisionStatus.APPROVED, session.uid, null) ?: return LeaveDecisionResult.RulesUnavailable
            is LeaveDecision.Decline -> decisionFields(HolidayDecisionStatus.REJECTED, session.uid, decision.note) ?: return LeaveDecisionResult.RulesUnavailable
        }
        val path = path(session, id)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction false
            val record = engine.parseHolidays(listOf(StoredDocument(id, stored)), session.timeZone)?.singleOrNull() ?: noAnswer()
            val waiting = engine.leaveDecisionQueue(basis.viewer, listOf(record), basis.roster) ?: noAnswer()
            if (waiting.isEmpty()) return@transaction false
            // The reader's answer: a cancellation request is decided by Approve Cancellation, a pending request by Approve
            // or Decline. A record that changed from one to the other since the card was drawn is left alone.
            val cancellation = (record["cancellationRequested"] as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true"
            if (cancellation != (decision == LeaveDecision.ApproveCancellation)) return@transaction false
            if (fields == null) delete(path)
            else update(path, RulebookWrite(fields), withMetadata = true, serverTimeFields = listOf(APPROVED_AT))
            true
        }
        return when (result) {
            is TransactionResult.Committed -> if (result.value) LeaveDecisionResult.Saved else LeaveDecisionResult.NoLongerWaiting
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> LeaveDecisionResult.RulesUnavailable
            is TransactionResult.Failed -> LeaveDecisionResult.Failed(result.message)
        }
    }

    /** `holidayDecisionWriteFields`' answer; null without one, or when the rulebook refused the decision. */
    private suspend fun decisionFields(status: String, approverUid: String, note: String?): JsonObject? =
        engine.holidayDecisionWriteFields(status, approverUid, note)?.value

    companion object {
        /** `OFFLINE_ACTIONS`' id for deciding annual leave (online only). */
        const val ACTION = "approvals.annual_leave"
        /** Written as the server time beside the decision (RULEBOOK §9; iOS and web add it to the builder's answer). */
        private const val APPROVED_AT = "approvedAt"

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/holidayBookings/$id"
    }
}
