package us.projectplanner.android.data.offline

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * One change made while the phone was offline, saved on the phone until it is sent (parity A81). The twin of iOS
 * `OfflineOutboxEntry` (Core/OfflineOutboxStore.swift). Only actions the rulebook allows offline are queued
 * (`offlineAvailability(actionId) == allowedOffline`, RULEBOOK §2).
 *
 * @property actionId the rulebook's offline action id (`profile.own_fields`, `notifications.own_toggles`, …).
 * @property operation how it is replayed ([OutboxOperation]).
 * @property userId the account that queued it: it replays only for that account (iOS `mayReplay`).
 * @property entityId the document or record it changes, so a later change of the same one joins it.
 * @property payload the operation's data ([PartialUpdatePayload] for [OutboxOperation.PARTIAL_UPDATE]).
 * @property attemptCount failed replays so far; at [OutboxReplayer.MAX_ATTEMPTS] it waits for Retry or Discard.
 * @property handedOver saved before anything is sent: a leave request a pass has started to send ([OutboxStore.claim]), or a
 *   booking's create or edit about to be given to Firestore ([OutboxStore.handedOver]). The server may hold it, or Firestore
 *   may still send it from its own queue, although this phone never heard back (the app was closed in between). While false,
 *   nothing of it ever left the phone, or, for an edit, the server failed it. False for every other operation, whose replay
 *   reads the server first.
 * @property keptSinceMs when the app put it aside because its person was signed out without choosing to (RULEBOOK §2
 *   "Signed out by the app", 1.190.0, point 46); null once `waitingChangesPlan` sends it again.
 * @property kept it was put aside like that at least once: it is sent only when `keptChangeDecision` says it still may be.
 */
@Serializable
data class OutboxEntry(
    val id: String,
    val actionId: String,
    val operation: String,
    val organizationId: String,
    val userId: String,
    val entityId: String,
    val payload: JsonObject,
    val createdAtMs: Long,
    val attemptCount: Int = 0,
    val lastError: String? = null,
    val handedOver: Boolean = false,
    val keptSinceMs: Long? = null,
    val kept: Boolean = false,
)

/** How an entry is replayed. */
object OutboxOperation {
    /**
     * A partial update of one existing document, from a rulebook write builder (iOS `OfflinePartialUpdatePayload`
     * for `saveOwnProfileFields`, `saveOwnNotificationToggles`), the whole of one document when its payload says
     * [PartialUpdatePayload.replacesDocument], or a set-merge when it says [PartialUpdatePayload.mergesDocument].
     */
    const val PARTIAL_UPDATE = "partialUpdate"

    /**
     * A labour or manager schedule booking's create or edit ([BookingSavePayload]; iOS `saveBooking`,
     * `saveManagerSiteBooking`). A create is replayed through `FirestoreWriter.createDocument` (a manager schedule booking's
     * since 1.124.0, web P52, `managerSiteBookingCreateDocument`).
     */
    const val BOOKING_SAVE = "bookingSave"

    /** A booking delete with its tombstone ([BookingDeletePayload]; iOS `deleteBooking`, `deleteManagerSiteBooking`). */
    const val BOOKING_DELETE = "bookingDelete"

    /** A Replace: the new booking and each replaced booking's delete, one item ([BookingReplacePayload]; iOS `replaceBooking`). */
    const val BOOKING_REPLACE = "bookingReplace"

    /**
     * A new leave request document ([DocumentCreatePayload], a `holidayRequestCreateDocument` answer; iOS
     * `saveAnnualLeaveRequest` create), replayed through `FirestoreWriter.createDocument`.
     */
    const val LEAVE_CREATE = "leaveCreate"
}

/**
 * The fields of one queued partial update, as the rulebook's write builder gave them when the person made the change.
 *
 * @property withMetadata false only where the rulebook says the write carries no metadata (see [FirestoreWriter]).
 * @property replacesDocument true when [set] is the whole document, replayed as a `set` without merge
 *   ([FirestoreWriter.setDocument]); only `users/{uid}/private/taxIds` (`taxIdsDocumentFields`, "written whole"). iOS
 *   `OfflinePartialUpdatePayload.isCreate` (`enqueueOwnProfileFields(replacesDocument:)`); a refused replay is read as
 *   a create's (`replayRefusedIsFinal({ code, isCreate: true })`).
 * @property serverTimeFields fields written as the server time when the change is sent (iOS `.serverTimestamp`), for
 *   example the tax ids' `updatedAt`.
 * @property mergesDocument true when [set] is replayed as a `set` with merge ([FirestoreWriter.setMerge]): the document
 *   may not exist yet and the fields not named are kept. Only the ⚙ My list (`worksListPicks/{uid}`,
 *   `myWorksPicksWriteFields`, action `works.my_list`), which iOS and web write with `setData(merge: true)`. A set-merge
 *   never edits a missing document, so a refused replay is read as a create's (`replayRefusedIsFinal({ code,
 *   isCreate: true })`).
 * @property taxNumbersOnly true when [set] is only the VAT or UTR number that was typed (1.190.0, point 43): the change is
 *   made over the stored document in a transaction ([us.projectplanner.android.data.TaxIdsSave.change]). One queued by an
 *   older build is false and written whole.
 * @property before the stored values the phone had of the fields it changes (a field that was not there is null), for
 *   `keptChangeDecision` when the change was kept through a sign-out; null: not known.
 */
@Serializable
data class PartialUpdatePayload(
    val documentPath: String,
    val set: JsonObject,
    val remove: List<String> = emptyList(),
    val withMetadata: Boolean = true,
    val replacesDocument: Boolean = false,
    val serverTimeFields: List<String> = emptyList(),
    val mergesDocument: Boolean = false,
    val taxNumbersOnly: Boolean = false,
    val before: JsonObject? = null,
)
