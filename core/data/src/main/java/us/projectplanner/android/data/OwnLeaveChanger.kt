package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.QueuedLeave
import us.projectplanner.android.data.offline.QueuedLeaveAnswer
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.LeaveChangeFields
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.OwnLeaveChangeAction
import us.projectplanner.android.rulebook.OwnLeaveRemoveCopy
import us.projectplanner.android.rulebook.OwnLeaveRemoveOutcome
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.holidayCancellationRequestWriteFields
import us.projectplanner.android.rulebook.holidaySlotChangeWriteFields
import us.projectplanner.android.rulebook.leaveSlotIncreaseCheck
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.ownLeaveRemoveCopy
import us.projectplanner.android.rulebook.ownLeaveRemoveOutcomeText
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.text

/** What a change to the person's own leave did ([OwnLeaveChanger]). */
sealed interface LeaveChangeResult {
    /** Saved: [pendingSync] when Firestore still holds it past the wait (iOS `isPendingSync`). */
    data class Saved(val pendingSync: Boolean) : LeaveChangeResult

    /** The rulebook said there is nothing to write (the slot is the one stored). */
    data object NothingToChange : LeaveChangeResult

    /** The rulebook refused it ([message] its words, for example `leaveSlotIncreaseCheck`'s); nothing was written. */
    data class Refused(val message: String) : LeaveChangeResult

    /** Offline and the rulebook says this is online only (`OFFLINE_ONLINE_ONLY_MESSAGE`); nothing was written. */
    data class OnlineOnly(val message: String) : LeaveChangeResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : LeaveChangeResult

    /** The figures a longer day is checked with are still on their way ([SlotCheckBasis.Loading]). Nothing was written. */
    data object FiguresLoading : LeaveChangeResult

    /** The server refused it or it could not be sent; [message] for the error alert (null: the app's fallback). */
    data class Failed(val message: String?) : LeaveChangeResult
}

/**
 * Changes to the signed-in person's own leave (RULEBOOK §9 "Your own leave changes", web P57, rulebook 1.124.0; iOS
 * `HolidayView.requestCancellation` and `HalfDayHolidayBookingEditorSheet`). Kotlin decides nothing:
 *
 * - **Online only** as the rulebook says (`offlineAvailability('annual_leave.cancel_request')` /
 *   `('annual_leave.change_slot')`; both `onlineOnly` in 1.124.0, owner decision 14 Dec). Offline it is refused with
 *   `OFFLINE_ONLINE_ONLY_MESSAGE` and nothing is written. Were the rulebook to allow one offline, it is handed to
 *   Firestore's own queue (Pending sync), as [TaskEditor] does; no outbox entry exists for these yet.
 * - **Request cancellation**: `holidayCancellationRequestWriteFields({ requestedByUserId, requestedAtMs })`, a partial
 *   update of the stored record with the write metadata (`cancellationRequestedAt` a Timestamp of the moment asked).
 *   The approvers are told through S2's notices ([LeaveRequestNotices.leaveRequested] with `cancellation = true`:
 *   `holidayRequestRecipients` and `holidayRequestNotice`, "… requested annual leave cancellation …"), now, or once
 *   the server confirms a write Firestore held past its wait (iOS `notifyHolidayRequestSubmittedWhenSynced(…,
 *   cancellation: true)`).
 * - **Change a booked day's slot**: `leaveSlotIncreaseCheck` first (it refuses a longer day the leave year has no
 *   days for), then `holidaySlotChangeWriteFields` (`timeSlot` only; nothing when unchanged), a partial update with
 *   the write metadata. No notice: iOS sends none and the rulebook names none for it.
 *
 * - **Remove** (a self-booker, 1.133.0 P300): [removeOwn], a bare delete, allowed offline.
 *
 * Writes go to the open organisation only ([LeaveRequestBasis.organizationId]), at the record's own document id.
 */
class OwnLeaveChanger(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val notices: LeaveRequestNotices,
    /** Where a late confirmation is passed on; it outlives the screen. */
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * A change the server refused after its wait ran out (it already said Pending sync): the app-wide "Change not saved"
     * alert, with whose leave it was and its days ([LateBookingRefusals.refused], as booking writes; iOS
     * `SDKPendingWrites.lateRefusalNotification`).
     */
    private val lateRefused: (LateLeave) -> Unit = {},
    /** This phone's queue, so a request made without a signal can be taken back before it is sent (known issue #382). */
    private val queued: QueuedLeave = QueuedLeave.None,
) {
    /**
     * Asks to cancel [record] (the person's own leave, as `parseHolidayDocument` read it): iOS
     * `HolidayStore.requestCancellation(booking, by: uid)`.
     */
    suspend fun requestCancellation(basis: LeaveRequestBasis, record: JsonObject): LeaveChangeResult {
        blocked(OwnLeaveChangeAction.CANCEL_REQUEST)?.let { return it }
        val path = path(basis, record) ?: return LeaveChangeResult.RulesUnavailable
        val fields = engine.holidayCancellationRequestWriteFields(basis.uid, now())?.value ?: return LeaveChangeResult.RulesUnavailable
        val notice = notice(basis, record, fields) ?: return LeaveChangeResult.RulesUnavailable
        val org = basis.organizationId.trim()
        val id = path.substringAfterLast('/')
        // A late answer waits until the notice has been handed over (held or sent), so it can always release it.
        val handedOver = CompletableDeferred<Unit>()
        val result = try {
            val written = write(basis, path, fields) { error ->
                if (error != null) lateRefused(lateLeave(basis, record))
                scope.launch {
                    handedOver.await()
                    notices.settled(id, org, confirmed = error == null)
                }
            }
            if (written == WriteResult.Saved || written == WriteResult.PendingSync) {
                tellApprovers(notice, pendingSync = written == WriteResult.PendingSync)
            }
            written
        } finally {
            handedOver.complete(Unit)
        }
        return outcome(result)
    }

    /**
     * Changes [record]'s slot to [newTimeSlot] (`FULL DAY`, `AM`, `PM`): iOS `HalfDayHolidayBookingEditorSheet`'s Save.
     * The check has the person's figures ([LeaveRequestBasis.slotCheck]). While they load nothing is written
     * ([LeaveChangeResult.FiguresLoading]), however long that takes; one that the server refused, or whose read failed, is not
     * waited for, as on the website and the iPhone: without the adjustments the rulebook is asked with what is known, and
     * without the person's leave settings nothing says what fits, so it is not asked.
     */
    suspend fun changeSlot(basis: LeaveRequestBasis, record: JsonObject, newTimeSlot: String): LeaveChangeResult {
        blocked(OwnLeaveChangeAction.CHANGE_SLOT)?.let { return it }
        val path = path(basis, record) ?: return LeaveChangeResult.RulesUnavailable
        when (val figures = basis.slotCheck) {
            SlotCheckBasis.Loading -> return LeaveChangeResult.FiguresLoading
            SlotCheckBasis.RulesUnavailable -> return LeaveChangeResult.RulesUnavailable
            SlotCheckBasis.SettingsNotRead -> Unit
            is SlotCheckBasis.Known -> {
                val check = engine.leaveSlotIncreaseCheck(record, newTimeSlot, basis.records, figures.balance) ?: return LeaveChangeResult.RulesUnavailable
                check.value?.let { return LeaveChangeResult.Refused(it) }
            }
        }
        val answer = engine.holidaySlotChangeWriteFields(newTimeSlot, record.text("timeSlot")) ?: return LeaveChangeResult.RulesUnavailable
        val fields = answer.value ?: return LeaveChangeResult.NothingToChange
        return outcome(write(basis, path, fields) { error -> if (error != null) lateRefused(lateLeave(basis, record)) })
    }

    /**
     * Removes [record] (the person's own leave, offered `remove` by `ownLeaveRowAction`): iOS `HolidayView.removeOwnLeave`
     * → `HolidayStore.deleteBooking` → `FirebaseBackend.deleteHolidayBooking` (RULEBOOK 1.133.0 §2 / §9, P300). A bare
     * delete of `holidayBookings/{id}` (not tombstoned: `TOMBSTONED_BOOKING_COLLECTIONS`), no notice. Allowed offline
     * as the rulebook says (`offlineAvailability('annual_leave.remove_own')`): Firestore holds it and the answer is
     * `Saved(pendingSync = true)` until the server confirms it; a late refusal raises the app's "Change not saved".
     *
     * A request made without a signal and still in this phone's queue is taken out of it unsent ([QueuedLeave.takeBack]):
     * nothing is written, and it is removed. If a pass had started to send it and the server cannot be asked whether it
     * arrived, nothing changes and the removal has failed (`ownLeaveRemoveOutcomeText('failed')`), never "removed" while
     * the request may be with the approver.
     */
    suspend fun removeOwn(basis: LeaveRequestBasis, record: JsonObject): LeaveChangeResult {
        blocked(OwnLeaveChangeAction.REMOVE_OWN)?.let { return it }
        val path = path(basis, record) ?: return LeaveChangeResult.RulesUnavailable
        when (queued.takeBack(basis.organizationId.trim(), basis.uid, path.substringAfterLast('/'), path)) {
            QueuedLeaveAnswer.TAKEN_BACK -> return LeaveChangeResult.Saved(pendingSync = false)
            QueuedLeaveAnswer.CANNOT_TELL -> return LeaveChangeResult.Failed(NOT_KNOWN)
            QueuedLeaveAnswer.NOT_QUEUED, QueuedLeaveAnswer.STORED -> Unit
        }
        val result = try {
            writer.batch(
                ops = listOf(BatchWrite.DeleteDocument(path)),
                uid = basis.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                wait = FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS,
                onSettledAfterTimeout = { error -> if (error != null) lateRefused(lateLeave(basis, record)) },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            engine.writeThrew(e)
        }
        return outcome(result)
    }

    /** `OWN_LEAVE_REMOVE_COPY` for "Remove this booking?" (iOS `CanonicalBusinessEngine.ownLeaveRemoveCopy`); null without an answer. */
    suspend fun removeCopy(): OwnLeaveRemoveCopy? = engine.ownLeaveRemoveCopy()

    /**
     * What a removal says (iOS `removeOwnLeave`: `ownLeaveRemoveOutcomeText`): `removed` once the server confirmed it,
     * `pendingSync` while Firestore holds it, `failed` when it was refused or could not be sent. Null for an answer that
     * is not a removal's outcome (offline and online only, no rulebook answer): the caller shows those itself.
     */
    suspend fun removeOutcomeText(result: LeaveChangeResult): String? {
        val outcome = when (result) {
            is LeaveChangeResult.Saved -> if (result.pendingSync) OwnLeaveRemoveOutcome.PENDING_SYNC else OwnLeaveRemoveOutcome.REMOVED
            is LeaveChangeResult.Refused, is LeaveChangeResult.Failed -> OwnLeaveRemoveOutcome.FAILED
            LeaveChangeResult.NothingToChange, is LeaveChangeResult.OnlineOnly, LeaveChangeResult.RulesUnavailable, LeaveChangeResult.FiguresLoading -> return null
        }
        return engine.ownLeaveRemoveOutcomeText(outcome)
    }

    /** Null when the action may go ahead now; else why not (iOS `.onlineOnly(isOnline:)`). */
    private suspend fun blocked(action: String): LeaveChangeResult? {
        val availability = engine.offlineAvailability(action) ?: return LeaveChangeResult.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return engine.offlineOnlineOnlyMessage()?.let { LeaveChangeResult.OnlineOnly(it) } ?: LeaveChangeResult.RulesUnavailable
    }

    private fun lateLeave(basis: LeaveRequestBasis, record: JsonObject) = LateLeave(basis.uid, basis.organizationId, basis.requesterName, record)

    /** `organizations/{org}/holidayBookings/{record id}`; null when either part is missing or holds a slash. */
    private fun path(basis: LeaveRequestBasis, record: JsonObject): String? {
        val org = basis.organizationId.trim()
        val id = record.text("id")?.trim().orEmpty()
        if (org.isEmpty() || id.isEmpty() || '/' in org || '/' in id) return null
        return "organizations/$org/$HOLIDAY_BOOKINGS/$id"
    }

    /**
     * The builder's answer as one partial update. Each `timestampFields` value (epoch milliseconds) goes in as a token
     * the writer swaps for a Firestore Timestamp ([FirestoreWriter.timestamp]); null when one is not a whole number.
     */
    private suspend fun write(
        basis: LeaveRequestBasis,
        path: String,
        fields: LeaveChangeFields,
        onLate: ((Throwable?) -> Unit)?,
    ): WriteResult {
        val tokens = mutableMapOf<String, Any?>()
        val set = LinkedHashMap(fields.set)
        for (key in fields.timestampFields) {
            val ms = (fields.set[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return WriteResult.RulesUnavailable
            val token = TIMESTAMP_TOKEN + key
            tokens[token] = writer.timestamp(ms)
            set[key] = JsonPrimitive(token)
        }
        return try {
            writer.update(
                path = path,
                write = RulebookWrite(JsonObject(set)),
                uid = basis.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = fields.withWriteMetadata,
                tokens = tokens,
                wait = FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS,
                onSettledAfterTimeout = onLate,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            engine.writeThrew(e)
        }
    }

    private suspend fun outcome(result: WriteResult): LeaveChangeResult = when (result) {
        WriteResult.Saved -> LeaveChangeResult.Saved(pendingSync = false)
        WriteResult.PendingSync -> LeaveChangeResult.Saved(pendingSync = true)
        WriteResult.NothingToWrite -> LeaveChangeResult.NothingToChange
        is WriteResult.Refused -> LeaveChangeResult.Refused(result.message)
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> LeaveChangeResult.RulesUnavailable
        is WriteResult.Failed -> LeaveChangeResult.Failed(engine.failureWords(NotSaved.LEAVE_CHANGE, result))
    }

    /**
     * The approvers' cancellation notice (iOS `leaveNotice(for:requesterUserId:requesterName:cancellation: true)`): the
     * record's own days, the requester's name from `leaveRequesterName` ([LeaveRequestBasis.requesterName]). Null when
     * the record has no first day.
     */
    private fun notice(basis: LeaveRequestBasis, record: JsonObject, fields: LeaveChangeFields): DeferredLeaveNotice? {
        val start = record.text("startDayKey") ?: return null
        return DeferredLeaveNotice(
            holidayId = record.text("id")?.trim() ?: return null,
            organizationId = basis.organizationId.trim(),
            actorUid = basis.uid,
            requesterUserId = basis.uid,
            assignedManagerUserId = basis.person.text("assignedManagerUserId"),
            requesterName = basis.requesterName,
            startDayKey = start,
            endDayKey = record.text("endDayKey"),
            cancellation = true,
            cancellationRequestedAtMs = fields.set.number("cancellationRequestedAt")?.toLong(),
        )
    }

    /** Notices are best effort: one that fails never undoes the save (iOS `try?`). */
    private suspend fun tellApprovers(notice: DeferredLeaveNotice, pendingSync: Boolean) {
        try {
            notices.leaveRequested(notice, pendingSync)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // As iOS: the cancellation request is saved; its notice is not retried.
        }
    }

    companion object {
        private const val HOLIDAY_BOOKINGS = "holidayBookings"

        /** For the log: the person reads the rulebook's `failed` words ([removeOutcomeText]). */
        private const val NOT_KNOWN = "the queued request may already be stored"

        /** Token texts the writer swaps for Timestamps (`FirestoreValues` tokens), one per field. */
        private const val TIMESTAMP_TOKEN = "__ANDROID_LEAVE_CHANGE_TIMESTAMP__:"
    }
}
