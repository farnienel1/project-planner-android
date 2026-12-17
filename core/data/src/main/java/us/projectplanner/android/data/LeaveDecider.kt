package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.HolidayDecisionStatus
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.holidayDecisionWriteFields
import us.projectplanner.android.rulebook.leaveDecisionQueue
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

/**
 * Which decisions a waiting record offers, from rulebook answers only: `leaveDecisionQueue` keeps a record that is
 * `pending`, or `approved` with a cancellation request, and this viewer may decide (`leaveDecisionRequester` +
 * `canDecideLeave`); the reader's `status` (`parseHolidayDocument`) then says which of the two it is. No Kotlin check of
 * the record's fields. A rulebook export that names the actions itself is asked for in web proposal P274.
 */
enum class LeaveDecisionKind {
    /** A pending request: Approve / Decline. */
    REQUEST,

    /** Approved leave its owner asked to cancel: Approve Cancellation (Keep Booking waits on P275). */
    CANCELLATION,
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

    /**
     * Which decisions this viewer may make on one parsed record ([LeaveDecisionKind]); `Answered(null)` when none (not
     * waiting, or not theirs to decide); null without an answer.
     */
    suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>?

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
 * - **Who and which**: [offers] — `leaveDecisionQueue(viewer, [record], roster)` (pending, or approved with a
 *   cancellation request, and this viewer may decide it: `leaveDecisionRequester` + `canDecideLeave` inside it) and the
 *   reader's `status` — for the buttons, and again at the write on the record read from the server in the transaction
 *   (`parseHolidayDocument`). iOS does not read it again (it writes from its copy); Firestore's rules (`hbCanDecide`)
 *   hold the same either way.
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

    override suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>? {
        val waiting = engine.leaveDecisionQueue(basis.viewer, listOf(record), basis.roster) ?: return null
        if (waiting.isEmpty()) return Answered(null)
        // The queue keeps only `pending`, and `approved` with a cancellation request (its own rule); the reader's status
        // names which. Any other answer offers nothing.
        return Answered(
            when ((record["status"] as? JsonPrimitive)?.takeIf { it.isString }?.content) {
                STATUS_PENDING -> LeaveDecisionKind.REQUEST
                STATUS_APPROVED -> LeaveDecisionKind.CANCELLATION
                else -> null
            },
        )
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
            val parsed = engine.parseHolidays(listOf(StoredDocument(id, stored)), session.timeZone) ?: noAnswer()
            // The reader could not read the stored record (no days, say): it is not waiting for anyone. Left alone.
            val record = parsed.singleOrNull() ?: return@transaction false
            // Still waiting for this viewer, and still the kind the button was for ([offers]); otherwise left alone.
            val kind = offers(basis, record) ?: noAnswer()
            val wanted = if (decision == LeaveDecision.ApproveCancellation) LeaveDecisionKind.CANCELLATION else LeaveDecisionKind.REQUEST
            if (kind.value != wanted) return@transaction false
            // A removal also needs the reader's own word that a cancellation was asked for on the record just read, so
            // approved leave with no request is never deleted, whatever the queue says (web proposal P274 asks for one
            // export naming the action).
            if (fields == null && !readerSaysCancellationRequested(record)) return@transaction false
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

    /**
     * The reader's (`parseHolidayDocument`) answer on a cancellation request: its `cancellationRequested` flag, or its
     * `cancellationRequestedByUserId`. Only the reader's fields, never the stored document's.
     */
    private fun readerSaysCancellationRequested(record: JsonObject): Boolean {
        val flag = (record["cancellationRequested"] as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true"
        val by = (record["cancellationRequestedByUserId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return flag || !by.isNullOrBlank()
    }

    /** `holidayDecisionWriteFields`' answer; null without one, or when the rulebook refused the decision. */
    private suspend fun decisionFields(status: String, approverUid: String, note: String?): JsonObject? =
        engine.holidayDecisionWriteFields(status, approverUid, note)?.value

    companion object {
        /** `OFFLINE_ACTIONS`' id for deciding annual leave (online only). */
        const val ACTION = "approvals.annual_leave"
        /** Written as the server time beside the decision (RULEBOOK §9; iOS and web add it to the builder's answer). */
        private const val APPROVED_AT = "approvedAt"

        /** The reader's status words (`normalizeHolidayStatus`), as the queue keeps them. */
        private const val STATUS_PENDING = "pending"
        private const val STATUS_APPROVED = "approved"

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/holidayBookings/$id"
    }
}
