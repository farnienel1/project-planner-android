package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.HolidayDecisionNoticeKind
import us.projectplanner.android.rulebook.HolidayDecisionStatus
import us.projectplanner.android.rulebook.LeaveDecisionAction
import us.projectplanner.android.rulebook.LeaveDecisionState
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.holidayCancellationRefusalWriteFields
import us.projectplanner.android.rulebook.holidayDecisionNotice
import us.projectplanner.android.rulebook.holidayDecisionRecipients
import us.projectplanner.android.rulebook.holidayDecisionServerTimeFields
import us.projectplanner.android.rulebook.holidayDecisionWriteFields
import us.projectplanner.android.rulebook.leaveDecisionActions
import us.projectplanner.android.rulebook.leaveDecisionClosedMessage
import us.projectplanner.android.rulebook.leaveDecisionPeerNotices
import us.projectplanner.android.rulebook.leaveDecisionRequester
import us.projectplanner.android.rulebook.leaveDecisionState
import us.projectplanner.android.rulebook.leaveNoteHint
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseHolidays
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.text

/** What a manager decides on a waiting leave record (iOS `HolidayView.approveRequest` / `declineRequest`). */
sealed interface LeaveDecision {
    /** Approve a pending request ("Approve"). */
    data object Approve : LeaveDecision

    /** Decline a pending request ("Decline"), with the optional reason typed ([note]; blank clears it). */
    data class Decline(val note: String = "") : LeaveDecision

    /** Accept a request to cancel approved leave ("Approve Cancellation"): the record is removed (RULEBOOK §9). */
    data object ApproveCancellation : LeaveDecision

    /** Refuse a request to cancel approved leave ("Keep Booking"): the leave stays approved (`holidayCancellationRefusalWriteFields`). */
    data object KeepBooking : LeaveDecision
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
     * Read again from the server, somebody else decided, changed or withdrew it first (`leaveDecisionState` closed, 1.190.0,
     * point 34). Nothing was written. [message] is `LEAVE_DECISION_CLOSED_MESSAGE`.
     */
    data class Closed(val message: String) : LeaveDecisionResult

    /** The server refused it or it could not be sent; [message] is why in plain words. */
    data class Failed(val message: String) : LeaveDecisionResult
}

/**
 * Which pair of buttons a record offers, named from `leaveDecisionActions(viewer, record, roster)` (rulebook 1.131.0,
 * P274): `approve` / `decline` is a [REQUEST], `approveCancellation` / `keepBooking` a [CANCELLATION]. The rulebook picks
 * them (only for someone `canDecideLeave` allows); no Kotlin check of the record's fields.
 */
enum class LeaveDecisionKind {
    /** A pending request: Approve / Decline. */
    REQUEST,

    /** Approved leave its owner asked to cancel: Approve Cancellation / Keep Booking. */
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

    /** What stands under the Decline sheet's reason (`LEAVE_NOTE_HINT`); null without an answer. */
    suspend fun noteHint(): String? = null

    /** The viewer and roster [org] has loaded; null without an answer (or not within a few seconds). */
    suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis?

    /**
     * Which decisions this viewer may make on one parsed record ([LeaveDecisionKind]); `Answered(null)` when none (not
     * waiting, or not theirs to decide); null without an answer.
     */
    suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>?

    /** Makes [decision] on the stored record [recordId] ([LeaveDecider.decide]); [seen] is that record as the screen showed it. */
    suspend fun decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision, seen: JsonObject?): LeaveDecisionResult
}

/**
 * A manager's leave decisions (parity A62 "decisions (wave 4)", A63 pending-day panel; RULEBOOK §9 "Who decides", §2).
 * iOS: `HolidayView.approveRequest` / `declineRequest` and `OperativeAnnualLeaveCalendarView.approvePending` /
 * `declinePending` → `HolidayStore.approveBooking` / `rejectBooking` / `deleteBooking` →
 * `FirebaseBackend.decideHolidayBooking` / `deleteHolidayBooking`. Every decision is the rulebook's:
 *
 * - **Offline**: `offlineAvailability('approvals.annual_leave')` (online only in the rulebook; iOS `.onlineOnly`).
 * - **Who and which**: [offers] — `leaveDecisionActions(viewer, record, roster)` (rulebook 1.131.0, P274: approve /
 *   decline for a pending request, approveCancellation / keepBooking for approved leave with a cancellation asked
 *   (`holidayCancellationRequested`), only when `canDecideLeave` allows) — for the buttons, and again at the write on
 *   the record read from the server in the transaction (`parseHolidayDocument`).
 * - **The first decision stands** (1.190.0, point 34; web `writeLeaveDecision`): in that transaction `leaveDecisionState`
 *   says whether the record still waits, on the days the screen showed. Closed: nothing is written and its message is said.
 *   Made: this same decision is stored already and only its answer was lost, so it is saved.
 * - **Approve / Decline**: one partial update, `holidayDecisionWriteFields({ status, approverUid, decisionNote })` with
 *   `HOLIDAY_DECISION_SERVER_TIME_FIELDS` (`approvedAt`) as the server time and `writeMetadataFields(uid, 'android')`
 *   (iOS `decideHolidayBooking`, web `decideBooking`).
 * - **Approve Cancellation**: the record is removed (RULEBOOK §9 "an approver accepts (the record is removed)"; iOS
 *   `deleteHolidayBooking`, web `deleteBooking`: a bare delete, no tombstone — `TOMBSTONED_BOOKING_COLLECTIONS` does not
 *   list `holidayBookings`). One delete in the same transaction.
 * - **Keep Booking**: `holidayCancellationRefusalWriteFields()` (P275: both request fields null, with write metadata
 *   when it says so; nothing else), one partial update (iOS `HolidayStore.refuseCancellation`).
 * - **The requester's notice** (P274, RULEBOOK §13): once the server has the decision, `holidayDecisionNotice` for each
 *   of `holidayDecisionRecipients(leaveDecisionRequester(record), decider, roster)`, written through [notices] as every
 *   other rulebook-worded row ([BookingLeaveNotices.companyActivity]: `notificationCreateDocument` at the rulebook's id).
 *   Best effort, as iOS: a notice that fails never undoes the decision.
 * - **The other line managers' notice** (P664, RULEBOOK §13): `leaveDecisionPeerNotices`, whole rows, sent on its own
 *   beside the requester's, best effort too.
 */
class LeaveDecider(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    /** The Firebase Auth uid signed in on this phone now; null: nobody. A notice is only ever sent as the person who decided. */
    private val signedInUid: () -> String?,
    /** Where the requester's notice is written ([BookingLeaveNotices]; a fake in tests). */
    private val notices: CompanyActivityNotices = CompanyActivityNotices { _, _ -> NoticeReport() },
    /** How long [basis] waits for the viewer and roster the open page has already loaded. */
    private val basisWaitMs: Long = 5_000,
    /** Where the notices are written once the decision is saved: not the screen's own, which may have gone. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : LeaveDeciding {
    override val connection: StateFlow<Boolean> get() = online

    override suspend fun blocked(): LeaveDecisionResult? {
        val availability = engine.offlineAvailability(ACTION) ?: return LeaveDecisionResult.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return LeaveDecisionResult.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return LeaveDecisionResult.RulesUnavailable)
    }

    override suspend fun noteHint(): String? = engine.leaveNoteHint()

    override suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis? = withTimeoutOrNull(basisWaitMs) {
        val viewer = org.viewer.first { it !is ViewerState.Loading } as? ViewerState.Ready ?: return@withTimeoutOrNull null
        val users = org.users.first() as? Live.Rows ?: return@withTimeoutOrNull null
        val role = viewer.viewer.viewer["role"] ?: return@withTimeoutOrNull null
        // The viewer as Annual leave's queue takes them (`AnnualLeaveData`): the signed-in id and the role.
        LeaveDecisionBasis(JsonObject(mapOf("id" to JsonPrimitive(session.uid), "role" to role)), users.items)
    }

    override suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>? {
        val actions = engine.leaveDecisionActions(basis.viewer, record, basis.roster) ?: return null
        // The pair the rulebook listed names the card's buttons; anything else offers none.
        return Answered(
            when {
                LeaveDecisionAction.APPROVE in actions && LeaveDecisionAction.DECLINE in actions -> LeaveDecisionKind.REQUEST
                LeaveDecisionAction.APPROVE_CANCELLATION in actions && LeaveDecisionAction.KEEP_BOOKING in actions -> LeaveDecisionKind.CANCELLATION
                else -> null
            },
        )
    }

    /**
     * Makes [decision] on `organizations/{org}/holidayBookings/{recordId}` in one transaction: the record is read from
     * the server, judged again ([LeaveDecider]'s "Who"), then updated or removed. Online only.
     */
    override suspend fun decide(
        session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision, seen: JsonObject?,
    ): LeaveDecisionResult {
        blocked()?.let { return it }
        val id = recordId.trim()
        val closed = LeaveDecisionResult.Closed(engine.leaveDecisionClosedMessage() ?: return LeaveDecisionResult.RulesUnavailable)
        if (id.isEmpty() || '/' in id) return closed
        // The decision's write is the rulebook's, worked out before the transaction (it depends on nothing stored).
        val write: DecisionWrite = when (decision) {
            LeaveDecision.ApproveCancellation -> DecisionWrite.Remove
            LeaveDecision.Approve -> decisionWrite(HolidayDecisionStatus.APPROVED, session.uid, null) ?: return LeaveDecisionResult.RulesUnavailable
            is LeaveDecision.Decline -> decisionWrite(HolidayDecisionStatus.REJECTED, session.uid, decision.note) ?: return LeaveDecisionResult.RulesUnavailable
            LeaveDecision.KeepBooking -> refusalWrite() ?: return LeaveDecisionResult.RulesUnavailable
        }
        val path = path(session, id)
        // The record this press already sent its decision on: Firestore runs the transaction again when the answer was lost.
        var sent: JsonObject? = null
        val result = writer.transaction<JsonObject?>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path)
            val parsed = stored?.let { engine.parseHolidays(listOf(StoredDocument(id, it)), session.timeZone) ?: noAnswer() }
            // The reader could not read the stored record (no days, say): the rulebook judges it as it is stored, as web.
            val record = parsed?.singleOrNull()
            when (engine.leaveDecisionState(actionOf(decision), session.uid, record ?: stored, sentBefore = sent != null, seen = seen) ?: noAnswer()) {
                LeaveDecisionState.CLOSED -> return@transaction null
                LeaveDecisionState.MADE -> return@transaction sent ?: record
                LeaveDecisionState.OPEN -> Unit
            }
            // Still theirs to decide on the record just read (`canDecideLeave`), as the buttons are offered.
            val actions = engine.leaveDecisionActions(basis.viewer, record ?: return@transaction null, basis.roster) ?: noAnswer()
            if (actionOf(decision) !in actions) return@transaction null
            when (write) {
                DecisionWrite.Remove -> delete(path)
                is DecisionWrite.Update -> update(path, write.fields, withMetadata = write.withMetadata, serverTimeFields = write.serverTimeFields)
            }
            sent = record
            record
        }
        return when (result) {
            is TransactionResult.Committed -> {
                val record = result.value ?: return closed
                // "Saved" is said at once, as the iPhone; the notices follow and nothing waits for them (known issue #203 (f)).
                scope.launch { tell(session, basis, record, decision) }
                LeaveDecisionResult.Saved
            }
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> LeaveDecisionResult.RulesUnavailable
            is TransactionResult.Failed -> LeaveDecisionResult.Failed(result.message)
        }
    }

    /** What a decision writes: a partial update ([Update]) or the record's removal ([Remove]). */
    private sealed interface DecisionWrite {
        data class Update(val fields: RulebookWrite, val withMetadata: Boolean, val serverTimeFields: List<String>) : DecisionWrite
        data object Remove : DecisionWrite
    }

    /** `holidayDecisionWriteFields` with `HOLIDAY_DECISION_SERVER_TIME_FIELDS`; null without an answer or when refused. */
    private suspend fun decisionWrite(status: String, approverUid: String, note: String?): DecisionWrite? {
        val fields = engine.holidayDecisionWriteFields(status, approverUid, note)?.value ?: return null
        val serverTime = engine.holidayDecisionServerTimeFields() ?: return null
        return DecisionWrite.Update(RulebookWrite(fields), withMetadata = true, serverTimeFields = serverTime)
    }

    /**
     * `holidayCancellationRefusalWriteFields()` (`{ set, withWriteMetadata }`), as given. Null without an answer, or when
     * `withWriteMetadata` is missing or not a boolean.
     */
    private suspend fun refusalWrite(): DecisionWrite? {
        val answer = engine.holidayCancellationRefusalWriteFields() ?: return null
        val fields = RulebookWrite.fromAnswer(answer) ?: return null
        // Missing or not a boolean: no answer, never "false" (review #270 Low 1).
        val withMetadata = (answer["withWriteMetadata"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
        return DecisionWrite.Update(fields, withMetadata, serverTimeFields = emptyList())
    }

    /**
     * Who hears of a decision the server has, whoever's leave [record] is (`leaveDecisionRequester`): the requester
     * ([requesterRows]) and their other line managers ([peerRows]), each sent on its own, so neither stops the other.
     * Best effort: nothing here undoes the decision, and no answer writes nothing.
     */
    private suspend fun tell(session: Session, basis: LeaveDecisionBasis, record: JsonObject, decision: LeaveDecision) {
        send(session) { requester(basis, record)?.let { requesterRows(session, basis, record, it, decision) }.orEmpty() }
        send(session) { requester(basis, record)?.let { peerRows(session, basis, record, it, decision) }.orEmpty() }
    }

    private suspend fun requester(basis: LeaveDecisionBasis, record: JsonObject): JsonObject? = engine.leaveDecisionRequester(record, basis.roster)?.value

    /**
     * Writes [rows] as made in this organisation by this decider. A failure is left there, as iOS: the decision is saved, its
     * notice is not retried. Nothing is written once the decider has signed out, or somebody else is signed in: it would go out
     * under that account. Asked last, before each row: a slow one may still be on its way as they sign out.
     */
    private suspend fun send(session: Session, rows: suspend () -> List<JsonObject>) {
        try {
            val made = mapOf("organizationId" to JsonPrimitive(session.organizationId), "actorUserId" to JsonPrimitive(session.uid))
            for (row in rows()) if (signedInUid() == session.uid) notices.companyActivity(listOf(JsonObject(row + made)), session.uid)
        } catch (_: TimeoutCancellationException) {
            // A write that ran out of time is a notice that failed, not this decision being stopped: the next one is still sent.
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /**
     * The requester's notice (iOS `notifyDecision` / `notifyAnnualLeaveCancellationRefused` →
     * `notifyHolidayRequestDecisionToUser`): one `holidayDecisionNotice` row for each of `holidayDecisionRecipients`, given
     * the decider's own record ([deciderRecord]) for the rulebook to name them (P500).
     */
    private suspend fun requesterRows(session: Session, basis: LeaveDecisionBasis, record: JsonObject, requester: JsonObject, decision: LeaveDecision): List<JsonObject> {
        val none = emptyList<JsonObject>()
        val holidayId = record.text("id") ?: return none
        val decider = JsonObject(mapOf("id" to JsonPrimitive(session.uid)))
        val recipients = engine.holidayDecisionRecipients(requester, decider, basis.roster) ?: return none
        if (recipients.isEmpty()) return none
        return recipients.mapNotNull { recipient ->
            engine.holidayDecisionNotice(
                kind = noticeKindOf(decision),
                holidayId = holidayId,
                recipientUserId = recipient,
                decidedBy = deciderRecord(session, basis),
                startDayKey = record.text("startDayKey"),
                endDayKey = record.text("endDayKey"),
                timeSlot = record.text("timeSlot"),
                reason = (decision as? LeaveDecision.Decline)?.note,
                cancellationRequestedAtMs = askedToCancelAt(record),
            )?.value
        }
    }

    /** The decider's roster row (ids without case), else the signed-in account. */
    private fun deciderRecord(session: Session, basis: LeaveDecisionBasis): JsonObject =
        basis.roster.firstOrNull { it.text("id").equals(session.uid, ignoreCase = true) } ?: session.user

    /**
     * The other line managers' rows (iOS `notifyPeerLineManagers` / `notifyAnnualLeavePeerManagers` →
     * `notifyLineManagerPeerAction`): `leaveDecisionPeerNotices` whole. Both names are `personSignatureName`, the
     * decider's from [deciderRecord].
     */
    private suspend fun peerRows(session: Session, basis: LeaveDecisionBasis, record: JsonObject, requester: JsonObject, decision: LeaveDecision): List<JsonObject> {
        val none = emptyList<JsonObject>()
        val holidayId = record.text("id") ?: return none
        return engine.leaveDecisionPeerNotices(
            kind = noticeKindOf(decision),
            holidayId = holidayId,
            subject = requester,
            subjectName = engine.personSignatureName(requester) ?: return none,
            decider = JsonObject(mapOf("id" to JsonPrimitive(session.uid))),
            decidedByName = engine.personSignatureName(deciderRecord(session, basis)) ?: return none,
            startDayKey = record.text("startDayKey"),
            endDayKey = record.text("endDayKey"),
            timeSlot = record.text("timeSlot"),
            roster = basis.roster,
            cancellationRequestedAtMs = askedToCancelAt(record),
        ) ?: none
    }

    /** When the record decided on was asked to be cancelled, so the answer to each request is told (1.188.0, point 80). */
    private fun askedToCancelAt(record: JsonObject): Long? = record.number("cancellationRequestedAt")?.toLong()

    companion object {
        /** `OFFLINE_ACTIONS`' id for deciding annual leave (online only). */
        const val ACTION = "approvals.annual_leave"

        /** The rulebook's name (`leaveDecisionActions`) of the button [decision] is. */
        internal fun actionOf(decision: LeaveDecision): String = when (decision) {
            LeaveDecision.Approve -> LeaveDecisionAction.APPROVE
            is LeaveDecision.Decline -> LeaveDecisionAction.DECLINE
            LeaveDecision.ApproveCancellation -> LeaveDecisionAction.APPROVE_CANCELLATION
            LeaveDecision.KeepBooking -> LeaveDecisionAction.KEEP_BOOKING
        }

        /** The `holidayDecisionNotice` kind of [decision]. */
        internal fun noticeKindOf(decision: LeaveDecision): String = when (decision) {
            LeaveDecision.Approve -> HolidayDecisionNoticeKind.APPROVED
            is LeaveDecision.Decline -> HolidayDecisionNoticeKind.DECLINED
            LeaveDecision.ApproveCancellation -> HolidayDecisionNoticeKind.CANCELLATION_APPROVED
            LeaveDecision.KeepBooking -> HolidayDecisionNoticeKind.CANCELLATION_DECLINED
        }

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/holidayBookings/$id"
    }
}
