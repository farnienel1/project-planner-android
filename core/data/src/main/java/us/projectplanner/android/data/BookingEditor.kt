package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import us.projectplanner.android.data.offline.BookingDeletePayload
import us.projectplanner.android.data.offline.BookingEnqueueResult
import us.projectplanner.android.data.offline.BookingReplay
import us.projectplanner.android.data.offline.BookingSavePayload
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.OfflineRefusalDecision
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingDeleteFingerprint
import us.projectplanner.android.rulebook.bookingDeleteOfflineAction
import us.projectplanner.android.rulebook.bookingDeleteSignedTimesheetWarning
import us.projectplanner.android.rulebook.bookingRemoveAction
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.bookingTombstoneWriteFields
import us.projectplanner.android.rulebook.bookingUpdateWriteFields
import us.projectplanner.android.rulebook.canDeleteBooking
import us.projectplanner.android.rulebook.canWriteBooking
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.isPayeAccount
import us.projectplanner.android.rulebook.managerSiteBookingUpdateWriteFields
import us.projectplanner.android.rulebook.notificationCreateFields
import us.projectplanner.android.rulebook.notificationRecipientAccountId
import us.projectplanner.android.rulebook.notificationRelatedId
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineDeleteRefusalDecision
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.overtimeLineReopened
import us.projectplanner.android.rulebook.overtimeMultiplierWriteFields
import us.projectplanner.android.rulebook.overtimeReopenedMessage
import us.projectplanner.android.rulebook.overtimeReopenedRecipients
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parseSubcontractorBookings
import us.projectplanner.android.rulebook.subcontractorBookingWriteFields
import java.util.UUID

/**
 * A booking the editor changes: its collection ([BookingCollection]) and the document as stored, as rulebook JSON
 * (`FirestoreJson.document`: Timestamps as `{ seconds, nanoseconds }`), as the screen's live listener last read it.
 * The editor reads its business fields only through the rulebook's document readers.
 */
data class EditableBooking(val collection: String, val id: String, val stored: JsonObject)

/**
 * Who is asking, as iOS `JobAccessContext.bookingWriteRefusal` passes it to `canWriteBooking` / `canDeleteBooking`.
 *
 * @property viewer the read plans' `JobAccessViewer` ([ReadViewer.viewer]).
 * @property job the stored job the booking names (its `projectId`, or a manager booking's job `locationId`), as the
 *   rulebook reads it; null when it names none or it is not loaded (then only admins may, the rulebook's answer).
 * @property managers the managers list rows.
 * @property movedToJob the job an edit moves the booking to, when its `next` changes the job; the edit must be allowed
 *   on both, as iOS checks the booking before and after (`BookingStore.updateBookingReturningResult`).
 */
data class BookingAccess(
    val viewer: JsonObject,
    val job: JsonObject?,
    val managers: List<JsonObject>,
    val movedToJob: JsonObject? = null,
)

/** Edit Booking's overtime rate (`overtimeRateControl`): [multiplier] null is the organisation's rate. */
data class OvertimeRateChoice(val multiplier: Double?)

/** The booked person's overtime reviews and requests, when the editor may read them. */
data class OvertimeRecords(val reviews: List<JsonObject>, val requests: List<JsonObject>)

/**
 * What the overtime reopen notice reads (RULEBOOK §25 reopen; iOS `NotificationService.notifyOvertimeLineReopened`).
 * Every value is the open organisation's, as iOS reads it.
 *
 * @property organization the organisation document as the rulebook reads it.
 * @property roster the organisation's people (iOS `recipientRoster`).
 * @property operatives the Operatives rows `{ id, email }` (iOS `operativeStore.allOperatives`).
 * @property jobNumber the booking's job number for the notice (iOS `OvertimeBookingInputs.withJobs`), null without one.
 * @property jobName the booking's job name, null without one.
 * @property personName the booked account's display name (iOS: full name, else email), by account id.
 * @property overtimeRecords that account's overtime reviews and requests, or null when the editor may not read them
 *   (only admins, the person and their line manager may; iOS `readOvertimeRecords`).
 */
class OvertimeNoticeInputs(
    val organization: JsonObject,
    val roster: List<JsonObject>,
    val operatives: List<JsonObject>,
    val jobNumber: String?,
    val jobName: String?,
    val personName: (accountId: String) -> String?,
    val overtimeRecords: suspend (accountId: String) -> OvertimeRecords?,
)

/** What one booking edit or delete came to. The screen words each one; none of them is a guess. */
sealed interface BookingEditResult {
    /** The server confirmed it. */
    data object Confirmed : BookingEditResult

    /** Nothing had changed: nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToSave : BookingEditResult

    /** Firestore holds it and sends it when it can: "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`). */
    data object PendingSync : BookingEditResult

    /** Kept in the phone's queue (the sync list, with Undo for a delete) and sent when it can (RULEBOOK §2). */
    data object Queued : BookingEditResult

    /** The booking was created offline and deleted before it was sent: nothing is sent (RULEBOOK §2 `dropLocal`). */
    data object DroppedLocal : BookingEditResult

    /** `canWriteBooking` / `canDeleteBooking` said no: nothing was written or queued. */
    data object NotAllowed : BookingEditResult

    /** Offline and the rulebook says this is online only: nothing was written. [message] is the rulebook's. */
    data class OnlineOnly(val message: String) : BookingEditResult

    /**
     * Android cannot write this edit correctly yet and wrote nothing: a date-like field as an instant (web P51,
     * known issue #49), or a manager schedule booking field outside times and break (web P52).
     */
    data class WaitsForUpdate(val message: String) : BookingEditResult

    /** The rulebook refused it; [message] is the rulebook's (for example `EDIT_OF_MISSING_DOCUMENT_MESSAGE`). */
    data class Refused(val message: String) : BookingEditResult

    /** The stored booking does not read as a booking (its reader rejected it): nothing was written. */
    data object Unreadable : BookingEditResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : BookingEditResult

    /** The server refused it, or it could not be sent. [message] is Firestore's; [code] its error code text. */
    data class Failed(val message: String, val code: String? = null) : BookingEditResult
}

/**
 * Edits and deletes existing labour (`bookings`), manager schedule (`managerSiteBookings`, times and break only until
 * web P52) and subcontractor (`subcontractorBookings`) bookings (wave 3 slice 3B; parity A26 edit sheets, A29 cell
 * edit, A32, A33 edit). The data layer the part C screens call; no screen here.
 *
 * Every decision is the rulebook's (BookingEditRules.kt, BookingOfflineRules.kt, NotificationCreateRules.kt); this
 * class only reads the booking through its document reader, asks, and routes the answer:
 *
 * - **Who may**: `canWriteBooking` / `canDeleteBooking` / `bookingRemoveAction` with the viewer, the booking's job and
 *   the managers, as iOS `JobAccessContext.bookingWriteRefusal` / `bookingRemoveAction` build them. Refused → nothing
 *   is written or queued ([BookingEditResult.NotAllowed]).
 * - **Edit**: the partial update `bookingUpdateWriteFields` / `managerSiteBookingUpdateWriteFields` /
 *   `subcontractorBookingWriteFields` gives from the stored booking and only the changed fields, plus the rate's
 *   `overtimeMultiplierWriteFields`; online through [FirestoreWriter.update] with `writeMetadataFields(uid,
 *   'android')`, offline as a queued `bookingSave` (RULEBOOK §2). iOS: `BookingStore.updateBookingReturningResult` →
 *   `FirebaseBackend.saveBooking`, `ManagerScheduleStore.saveBookingReportingProblem` → `saveManagerSiteBooking`,
 *   `FirebaseBackend.saveSubcontractorBooking`.
 * - **Delete**: the delete and its tombstone (`bookingTombstonePath`, `bookingTombstoneWriteFields` + server
 *   `deletedAt`, no metadata) in one write online; offline a queued `bookingDelete` with `bookingDeleteFingerprint`
 *   (only when `bookingDeleteOfflineAction` is allowed offline: a subcontractor booking is online only). A queued
 *   change of the same booking being sent right now is waited for first (bounded). iOS: `BookingStore.deleteBooking`,
 *   `ManagerScheduleStore.deleteBooking`, `FirebaseBackend.deleteBookingWithTombstone`.
 * - **Notices**: after a labour or manager schedule edit or delete the server confirmed, the overtime reopen notice
 *   (`overtimeLineReopened`, `overtimeReopenedRecipients`, `overtimeReopenedMessage`), written through
 *   `notificationCreateFields`, best effort, as iOS `OvertimeReopenNotice` / `NotificationService.notifyOvertimeLineReopened`.
 *   iOS sends `booking_hours_changed_by_owner` only from the Overtime page's direct change, never from a booking edit,
 *   so this class does not either.
 *
 * Dates go to the rulebook in the session's organisation zone ([Session.timeZone]), never the phone's.
 *
 * @param online the phone's connection ([us.projectplanner.android.data.offline.Connectivity.isOnline]).
 * @param noticeScope where the notices are sent: they outlive the screen and never hold up the save.
 * @param inFlightWaitMillis how long a delete waits for a queued change of the same booking that is being sent (iOS
 *   `waitUntilNotInFlight(timeoutSeconds: FirestoreWriteAck.defaultTimeoutSeconds)`, a Swift constant: proposal P37).
 */
class BookingEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val outbox: OutboxStore,
    private val online: StateFlow<Boolean>,
    private val noticeScope: CoroutineScope,
    private val inFlightWaitMillis: Long = FirestoreWriter.DEFAULT_WAIT_MILLIS,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    // iOS `AppNotification.id` is a new `UUID()`, stored as its upper-case text.
    private val newNotificationId: () -> String = { UUID.randomUUID().toString().uppercase() },
) {
    private val json = Json { encodeDefaults = true }

    // MARK: - Who may

    /**
     * `canWriteBooking` for this booking: whether the screen offers Edit. Null without a rulebook answer, or when the
     * stored booking does not read. iOS: `JobAccessContext.viewerCanRebook` / `bookingWriteRefusal`.
     */
    suspend fun mayEdit(access: BookingAccess, booking: EditableBooking, timeZone: String): Boolean? {
        val row = (read(booking, timeZone) as? Read.Row)?.row ?: return null
        return engine.canWriteBooking(access.viewer, permissionRef(booking.collection, row), access.job, access.managers)
    }

    /**
     * `bookingRemoveAction` for this booking: `delete` ([us.projectplanner.android.rulebook.BookingRemoveAction.DELETE])
     * or `none`, the one remove control a booking screen shows. Null without a rulebook answer, or when the stored
     * booking does not read. iOS: `BookingStore.canDeleteBooking`, `ManagerScheduleStore.canDeleteBooking`,
     * `SubcontractorBookingEditSheet` (all `JobAccessContext.bookingRemoveAction`).
     */
    suspend fun removeAction(access: BookingAccess, booking: EditableBooking, timeZone: String): String? {
        val row = (read(booking, timeZone) as? Read.Row)?.row ?: return null
        return engine.bookingRemoveAction(access.viewer, permissionRef(booking.collection, row), access.job, access.managers)
    }

    /**
     * The delete confirmation's signed-timesheet warning: `bookingDeleteSignedTimesheetWarning(dayKey, sheets)` for the
     * booking's day in the organisation zone. [sheets] are the booked person's timesheets (`{ startDayKey, endDayKey,
     * …stored fields }`, iOS `signedTimesheetCandidates`). [Answered.value] null when there is no warning (the delete is
     * still allowed); null without a rulebook answer. iOS: `BookingStore.warnIfOnSignedTimesheet`.
     */
    suspend fun deleteWarning(booking: EditableBooking, timeZone: String, sheets: List<JsonObject>): Answered<String>? {
        val row = (read(booking, timeZone) as? Read.Row)?.row ?: return null
        val dayKey = dayKey(row, timeZone) ?: return null
        return engine.bookingDeleteSignedTimesheetWarning(dayKey, sheets)
    }

    // MARK: - Edit

    /**
     * Saves an edit of an existing booking.
     *
     * @param next ONLY the fields the screen changed (BookingEditRules.kt: a `date` / `updatedAt` in it gets written).
     *   A times edit passes the slot group (`timeSlot`, `workStartTime`, `workEndTime`, `isBreakRemoved`); null removes
     *   an optional field. A manager schedule booking takes the slot group only, until web P52.
     * @param rate Edit Booking's overtime rate when the screen changed it (labour and manager schedule bookings); null
     *   leaves the stored rate alone.
     * @param summary the booking after the change, for "Not synced" if a queued edit is refused.
     * @param notices what the overtime reopen notice reads; null sends none (labour and manager schedule bookings only).
     */
    suspend fun saveEdit(
        session: Session,
        access: BookingAccess,
        booking: EditableBooking,
        next: JsonObject,
        rate: OvertimeRateChoice? = null,
        summary: SyncSummaryBooking? = null,
        notices: OvertimeNoticeInputs? = null,
    ): BookingEditResult {
        val zone = session.timeZone
        val row = when (val r = read(booking, zone)) {
            Read.NoAnswer -> return BookingEditResult.RulesUnavailable
            Read.Rejected -> return BookingEditResult.Unreadable
            is Read.Row -> r.row
        }
        // Both the job it is on and the job it moves to must be the viewer's (iOS `writeRefusal([before, after])`).
        val mayBefore = engine.canWriteBooking(access.viewer, permissionRef(booking.collection, row), access.job, access.managers)
            ?: return BookingEditResult.RulesUnavailable
        val mayAfter = engine.canWriteBooking(
            access.viewer, permissionRef(booking.collection, row, next), access.movedToJob ?: access.job, access.managers,
        ) ?: return BookingEditResult.RulesUnavailable
        if (!mayBefore || !mayAfter) return BookingEditResult.NotAllowed

        if (booking.collection == BookingCollection.MANAGER_SCHEDULE) {
            // Until web P52 gives the normalised `next` shape, only the fields this slice can pass as iOS does.
            val slotGroup = engine.constantStrings(SLOT_GROUP) ?: return BookingEditResult.RulesUnavailable
            if (next.keys.any { it !in slotGroup }) return BookingEditResult.WaitsForUpdate(BookingReplay.WAITS_FOR_UPDATE)
        }
        val answer = when (booking.collection) {
            BookingCollection.LABOUR -> engine.bookingUpdateWriteFields(booking.stored, next)
            BookingCollection.MANAGER_SCHEDULE -> engine.managerSiteBookingUpdateWriteFields(booking.stored, next)
            BookingCollection.SUBCONTRACTOR -> engine.subcontractorBookingWriteFields(booking.stored, next)
            else -> return BookingEditResult.NotAllowed
        } ?: return BookingEditResult.RulesUnavailable
        var write = RulebookWrite.fromAnswer(answer) ?: return BookingEditResult.RulesUnavailable
        if (rate != null) {
            // Subcontractor bookings carry no overtime rate (`overtimeRateControl` is for labour and manager bookings).
            if (booking.collection == BookingCollection.SUBCONTRACTOR) return BookingEditResult.NotAllowed
            val stored = (row[RATE_FIELD] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            val rateWrite = RulebookWrite.fromAnswer(engine.overtimeMultiplierWriteFields(stored, rate.multiplier))
                ?: return BookingEditResult.RulesUnavailable
            write = RulebookWrite(
                JsonObject(write.set + rateWrite.set),
                (write.remove + rateWrite.remove).distinct(),
            )
        }
        if (write.isEmpty) return BookingEditResult.NothingToSave

        val path = bookingPath(session, booking)
        // A date-like field as an instant has the create's P51 hazard: never written as a guess (known issue #49).
        if (writer.editWaitsOnP51(path, write.set)) return BookingEditResult.WaitsForUpdate(BookingReplay.WAITS_FOR_UPDATE)

        val isOnline = online.value
        if (booking.collection == BookingCollection.SUBCONTRACTOR) {
            // iOS reads the subcontractor booking from the server before an edit (`saveSubcontractorBooking`), so the
            // edit is never made offline; it has no queued form.
            if (!isOnline) return onlineOnly()
        } else if (!isOnline || outbox.hasUnsentBookingChange(session.uid, session.organizationId, booking.collection, booking.id)) {
            // Offline, or an older change of this booking still waits in the queue: queued after it, so it never
            // overtakes it (the queue joins two edits; the later value of a field wins).
            return queueSave(session, booking, write, summary)
        }

        val noticeInputs = notices?.takeIf { booking.collection != BookingCollection.SUBCONTRACTOR }
        val after = applied(booking.stored, write)
        val result = writer.update(
            path = path,
            write = write,
            uid = session.uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = true,
            // iOS `holdReopenNoticesUntilConfirmed`: an edit Firestore held past its wait is announced once the server
            // has it, never if it refuses it.
            onSettledAfterTimeout = { error ->
                if (error == null && noticeInputs != null) announce(session, booking, row, after, noticeInputs)
            },
        )
        return when (result) {
            WriteResult.Saved -> {
                if (noticeInputs != null) announce(session, booking, row, after, noticeInputs)
                BookingEditResult.Confirmed
            }
            WriteResult.NothingToWrite -> BookingEditResult.NothingToSave
            WriteResult.PendingSync -> BookingEditResult.PendingSync
            WriteResult.RulesUnavailable -> BookingEditResult.RulesUnavailable
            WriteResult.NotAllowed -> BookingEditResult.NotAllowed
            is WriteResult.Refused -> BookingEditResult.Refused(result.message)
            is WriteResult.Failed -> BookingEditResult.Failed(result.message, result.code)
        }
    }

    private suspend fun queueSave(
        session: Session,
        booking: EditableBooking,
        write: RulebookWrite,
        summary: SyncSummaryBooking?,
    ): BookingEditResult {
        // RULEBOOK §2: the queued edit keeps the fingerprint of the copy before it, for a later offline delete.
        val baseline = engine.bookingDeleteFingerprint(withCollection(booking), session.timeZone)
            ?: return BookingEditResult.RulesUnavailable
        val payload = BookingSavePayload(
            collection = booking.collection,
            documentId = booking.id,
            isCreate = false,
            set = write.set,
            remove = write.remove,
            timeZone = session.timeZone,
            baselineFingerprint = baseline,
            previous = booking.stored,
            summary = summary,
        )
        val entry = entry(session, EDIT_ACTION, OutboxOperation.BOOKING_SAVE, booking.id, json.encodeToJsonElement(payload) as JsonObject)
        return enqueued(outbox.enqueueBookingSave(entry))
    }

    // MARK: - Delete

    /**
     * Deletes a booking with its tombstone (RULEBOOK §2). Online: the delete and the tombstone in one write; a change
     * of this booking still in the queue sends it through the queue after that change (the queue's §2 rules: a queued
     * delete replaces a queued edit, and a booking created offline is dropped). Offline (labour and manager schedule
     * bookings): queued with `bookingDeleteFingerprint`, after waiting (bounded) for a queued change of the booking that
     * is being sent right now. A subcontractor booking is online only.
     *
     * Show [deleteWarning] in the confirmation first; the delete is allowed either way.
     *
     * @param summary the booking as it was, for "Not synced" if a queued delete is refused.
     * @param notices what the overtime reopen notice reads; null sends none.
     */
    suspend fun delete(
        session: Session,
        access: BookingAccess,
        booking: EditableBooking,
        summary: SyncSummaryBooking? = null,
        notices: OvertimeNoticeInputs? = null,
    ): BookingEditResult {
        val zone = session.timeZone
        val row = when (val r = read(booking, zone)) {
            Read.NoAnswer -> return BookingEditResult.RulesUnavailable
            Read.Rejected -> return BookingEditResult.Unreadable
            is Read.Row -> r.row
        }
        val may = engine.canDeleteBooking(access.viewer, permissionRef(booking.collection, row), access.job, access.managers)
            ?: return BookingEditResult.RulesUnavailable
        if (!may) return BookingEditResult.NotAllowed
        val actionId = engine.bookingDeleteOfflineAction(booking.collection) ?: return BookingEditResult.RulesUnavailable
        val availability = engine.offlineAvailability(actionId) ?: return BookingEditResult.RulesUnavailable
        val queueable = availability == OfflineAvailability.ALLOWED_OFFLINE

        if (!online.value) {
            if (!queueable) return onlineOnly()
            // The plan: a queued change of this booking being sent now finishes first (bounded), so the delete is
            // queued against what was really sent (iOS `isInFlight` / `waitUntilNotInFlight`).
            outbox.awaitBookingNotInFlight(booking.collection, booking.id, inFlightWaitMillis)
            return queueDelete(session, booking, actionId, summary)
        }
        if (outbox.bookingInFlight(booking.collection, booking.id)) {
            // iOS: a replayed write is handed to Firestore first, so the delete and its tombstone follow it.
            outbox.awaitBookingNotInFlight(booking.collection, booking.id, inFlightWaitMillis)
        }
        if (queueable && outbox.hasUnsentBookingChange(session.uid, session.organizationId, booking.collection, booking.id)) {
            return queueDelete(session, booking, actionId, summary)
        }

        val tombstonePath = engine.bookingTombstonePath(session.organizationId, booking.id) ?: return BookingEditResult.RulesUnavailable
        val tombstone = engine.bookingTombstoneWriteFields(booking.id, booking.collection, session.uid)
            ?: return BookingEditResult.RulesUnavailable
        val tombstoneAt = tombstonePath.value ?: return BookingEditResult.Unreadable
        val tombstoneFields = tombstone.value ?: return BookingEditResult.Unreadable
        val path = bookingPath(session, booking)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            // iOS `deleteBookingWithTombstone`: one batch, the tombstone carrying only its own fields and the server
            // `deletedAt` (RULEBOOK §2, no write metadata).
            delete(path)
            create(tombstoneAt, tombstoneFields, withMetadata = false, serverTimeFields = listOf(BookingReplay.TOMBSTONE_DELETED_AT))
        }
        return when (result) {
            is TransactionResult.Committed -> {
                if (notices != null && booking.collection != BookingCollection.SUBCONTRACTOR) {
                    announce(session, booking, row, null, notices)
                }
                BookingEditResult.Confirmed
            }
            TransactionResult.RulesUnavailable -> BookingEditResult.RulesUnavailable
            TransactionResult.NotAllowed -> BookingEditResult.NotAllowed
            is TransactionResult.Failed -> when (engine.offlineDeleteRefusalDecision(result.code)) {
                null -> BookingEditResult.RulesUnavailable
                // Deleted already (elsewhere, or a first attempt that reached the server).
                OfflineRefusalDecision.ALREADY_GONE -> BookingEditResult.Confirmed
                // iOS: a tombstone already there means the booking is already deleted; otherwise the refusal stands.
                OfflineRefusalDecision.REFUSE_PERMISSION ->
                    if (tombstoned(session.uid, tombstoneAt) == true) BookingEditResult.Confirmed
                    else BookingEditResult.Failed(result.message, result.code)
                // The connection dropped: queued with its tombstone, as iOS `OfflineWriteSupport.shouldQueue` does.
                else -> if (queueable) queueDelete(session, booking, actionId, summary)
                else BookingEditResult.Failed(result.message, result.code)
            }
        }
    }

    private suspend fun queueDelete(
        session: Session,
        booking: EditableBooking,
        actionId: String,
        summary: SyncSummaryBooking?,
    ): BookingEditResult {
        val fingerprint = engine.bookingDeleteFingerprint(withCollection(booking), session.timeZone)
            ?: return BookingEditResult.RulesUnavailable
        val payload = BookingDeletePayload(booking.collection, booking.id, fingerprint, session.timeZone, summary)
        val entry = entry(session, actionId, OutboxOperation.BOOKING_DELETE, booking.id, json.encodeToJsonElement(payload) as JsonObject)
        return enqueued(outbox.enqueueBookingDelete(entry))
    }

    /** True when the tombstone is stored, false when not, null when it could not be read (a read-only transaction). */
    private suspend fun tombstoned(uid: String, tombstonePath: String): Boolean? =
        when (val read = writer.transaction(uid, SyncWriteTrigger.USER_ACTION) { read(tombstonePath) != null }) {
            is TransactionResult.Committed -> read.value
            else -> null
        }

    // MARK: - Overtime reopen notice (RULEBOOK §25)

    private fun announce(session: Session, booking: EditableBooking, before: JsonObject, after: JsonObject?, inputs: OvertimeNoticeInputs) {
        noticeScope.launch {
            try {
                val afterRow = after?.let { stored ->
                    (read(booking.copy(stored = stored), session.timeZone) as? Read.Row)?.row ?: return@launch
                }
                sendReopenNotices(session, booking.collection, before, afterRow, inputs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort, as iOS: a notice never undoes or blocks the booking change.
            }
        }
    }

    /**
     * The reopen notice, as iOS `NotificationService.notifyOvertimeLineReopened`: the booked account
     * (`notificationRecipientAccountId`), PAYE only (`isPayeAccount`), `overtimeLineReopened` with the records the
     * editor may read, then one inbox row per `overtimeReopenedRecipients` id with `overtimeReopenedMessage`: the person's
     * row `overtime_request_reviewed`, a line manager's `overtime_request_submitted` opening that person. Written through
     * `notificationCreateFields` as a new document, no write metadata (RULEBOOK §13). Returns the paths written.
     */
    internal suspend fun sendReopenNotices(
        session: Session,
        collection: String,
        beforeRow: JsonObject,
        afterRow: JsonObject?,
        inputs: OvertimeNoticeInputs,
    ): List<String> {
        val zone = session.timeZone
        val before = overtimeInput(collection, beforeRow, zone, inputs) ?: return emptyList()
        val after = afterRow?.let { overtimeInput(collection, it, zone, inputs) ?: return emptyList() }
        val personId = before.text("personId") ?: return emptyList()
        val dayKey = before.text("dayKey") ?: return emptyList()
        val bookingId = before.text("id") ?: return emptyList()
        val account = engine.notificationRecipientAccountId(personId, inputs.roster, inputs.operatives)?.value ?: return emptyList()
        val person = inputs.roster.firstOrNull { it.text("id") == account } ?: return emptyList()
        if (engine.isPayeAccount(person) != true) return emptyList()
        val records = inputs.overtimeRecords(account)
        val outcome = engine.overtimeLineReopened(before, after, inputs.organization, zone, records?.reviews, records?.requests)
            ?: return emptyList()
        if (!outcome.reopened) return emptyList()
        val recipients = engine.overtimeReopenedRecipients(personId, JsonPrimitive(session.uid), inputs.roster, inputs.operatives, outcome.returned)
            ?: return emptyList()
        val scheduled = engine.constantStrings(SCHEDULED_TYPES) ?: return emptyList()
        val personName = inputs.personName(account)
        val written = mutableListOf<String>()
        for (userId in recipients) {
            val forPerson = userId == account
            val text = engine.overtimeReopenedMessage(dayKey, inputs.jobNumber, forLineManager = !forPerson, personName = personName) ?: continue
            val type = if (forPerson) TYPE_REVIEWED else TYPE_SUBMITTED
            // iOS `FirebaseBackend.notificationRelatedId(for:)`: every related-id kind given the booking id, and the day.
            val ids = LinkedHashMap<String, JsonElement>()
            RELATED_ID_FIELDS.forEach { ids[it] = JsonPrimitive(bookingId) }
            ids["paymentDayKey"] = JsonPrimitive(dayKey)
            val relatedId = engine.notificationRelatedId(type, JsonObject(ids)) ?: continue
            val input = JsonObject(mapOf(
                "organizationId" to JsonPrimitive(session.organizationId),
                "type" to JsonPrimitive(type),
                "title" to JsonPrimitive(text.title),
                "message" to JsonPrimitive(text.message),
                "userId" to JsonPrimitive(userId),
                "relatedId" to (relatedId.value?.let(::JsonPrimitive) ?: JsonNull),
                "deepLinkUserId" to (if (forPerson) JsonNull else JsonPrimitive(account)),
                "dayKey" to JsonPrimitive(dayKey),
                // iOS `notificationActorUserId`: the signed-in uid, except on a scheduled type.
                "actorUserId" to (if (type in scheduled) JsonNull else JsonPrimitive(session.uid)),
                "serverTimestamp" to JsonPrimitive(SERVER_TIME_TOKEN),
            ))
            val set = engine.notificationCreateFields(input, null)?.value ?: continue
            val serverTime = set.filterValues { it == JsonPrimitive(SERVER_TIME_TOKEN) }.keys.toList()
            val path = "organizations/${session.organizationId}/notifications/${newNotificationId()}"
            val result = writer.create(
                path = path,
                fields = JsonObject(set - serverTime.toSet()),
                uid = session.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = false,
                serverTimeFields = serverTime,
            )
            if (result == WriteResult.Saved || result == WriteResult.PendingSync) written += path
        }
        return written
    }

    /**
     * The `OvertimeBookingInput` the overtime rules read (every key present), from the booking as its reader read it:
     * iOS `OvertimeBookingInputs.labour` / `managerSite` with `withJobs`. The day is `dayKeyInOrganizationZone`.
     */
    private suspend fun overtimeInput(collection: String, row: JsonObject, zone: String, inputs: OvertimeNoticeInputs): JsonObject? {
        val dayKey = dayKey(row, zone) ?: return null
        val labour = collection == BookingCollection.LABOUR
        return JsonObject(mapOf(
            "id" to (row["id"] ?: return null),
            "collection" to JsonPrimitive(collection),
            "personId" to (row[if (labour) "operativeId" else "userId"] ?: JsonNull),
            "dayKey" to JsonPrimitive(dayKey),
            "timeSlot" to (row["timeSlot"] ?: JsonNull),
            "workStartTime" to (row["workStartTime"] ?: JsonNull),
            "workEndTime" to (row["workEndTime"] ?: JsonNull),
            "isBreakRemoved" to (row["isBreakRemoved"] ?: JsonPrimitive(false)),
            "otMultiplierOverride" to (row[RATE_FIELD] ?: JsonNull),
            "status" to (if (labour) (row["status"] ?: JsonNull) else JsonNull),
            "jobId" to (row[if (labour) "projectId" else "locationId"] ?: JsonNull),
            "jobNumber" to (inputs.jobNumber?.let(::JsonPrimitive) ?: JsonNull),
            "jobName" to (inputs.jobName?.let(::JsonPrimitive) ?: JsonNull),
        ))
    }

    // MARK: - Helpers

    private sealed interface Read {
        data object NoAnswer : Read
        data object Rejected : Read
        data class Row(val row: JsonObject) : Read
    }

    /** The booking through its collection's document reader (`parseBookingDocument`, …), in the organisation zone. */
    private suspend fun read(booking: EditableBooking, zone: String): Read {
        val docs = listOf(StoredDocument(booking.id, booking.stored))
        val rows = when (booking.collection) {
            BookingCollection.LABOUR -> engine.parseBookings(docs, zone)
            BookingCollection.MANAGER_SCHEDULE -> engine.parseManagerSiteBookings(docs, zone)
            BookingCollection.SUBCONTRACTOR -> engine.parseSubcontractorBookings(docs, zone)
            else -> return Read.Rejected
        } ?: return Read.NoAnswer
        return rows.firstOrNull()?.let { Read.Row(it) } ?: Read.Rejected
    }

    /**
     * The `{ collection, projectId? , userId?, locationType?, locationId? }` input `canWriteBooking` reads, from the
     * read booking, with an edit's changed fields over it ([overlay]; a null there means the field is removed). Which of
     * them names a job is the rulebook's (`bookingJobId`).
     */
    private fun permissionRef(collection: String, row: JsonObject, overlay: JsonObject? = null): JsonObject {
        val keys = if (collection == BookingCollection.MANAGER_SCHEDULE) listOf("userId", "locationType", "locationId") else listOf("projectId")
        val out = LinkedHashMap<String, JsonElement>()
        out["collection"] = JsonPrimitive(collection)
        for (key in keys) {
            val value = overlay?.get(key) ?: row[key]
            if (value != null && value !is JsonNull) out[key] = value
        }
        return JsonObject(out)
    }

    /** The day of a read booking (`dateMs`) in the organisation zone. */
    private suspend fun dayKey(row: JsonObject, zone: String): String? {
        val ms = (row["dateMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong() ?: return null
        return engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(ms), zone)
    }

    /** The stored booking with [write] applied: what the server holds once the update lands (for the reopen notice). */
    private fun applied(stored: JsonObject, write: RulebookWrite): JsonObject =
        JsonObject(LinkedHashMap(stored).apply { write.remove.forEach { remove(it) }; putAll(write.set) })

    /** `bookingDeleteFingerprint` reads the stored booking with its collection. */
    private fun withCollection(booking: EditableBooking) =
        JsonObject(booking.stored + ("collection" to JsonPrimitive(booking.collection)))

    private fun bookingPath(session: Session, booking: EditableBooking) =
        "organizations/${session.organizationId}/${booking.collection}/${booking.id}"

    private fun entry(session: Session, actionId: String, operation: String, documentId: String, payload: JsonObject) = OutboxEntry(
        id = newId(),
        actionId = actionId,
        operation = operation,
        organizationId = session.organizationId,
        userId = session.uid,
        entityId = documentId,
        payload = payload,
        createdAtMs = now(),
    )

    private suspend fun enqueued(result: BookingEnqueueResult): BookingEditResult = when (result) {
        BookingEnqueueResult.Queued -> BookingEditResult.Queued
        BookingEnqueueResult.DroppedLocal -> BookingEditResult.DroppedLocal
        BookingEnqueueResult.OnlineOnly -> onlineOnly()
        BookingEnqueueResult.RulesUnavailable -> BookingEditResult.RulesUnavailable
        // Not reached for an edit or a delete (a Replace's conflict; a payload this class built): nothing was queued.
        BookingEnqueueResult.Conflict, BookingEnqueueResult.Unreadable -> BookingEditResult.Failed(NOT_QUEUED)
    }

    /** Offline and online only: the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`; nothing was written. */
    private suspend fun onlineOnly(): BookingEditResult =
        engine.offlineOnlineOnlyMessage()?.let { BookingEditResult.OnlineOnly(it) } ?: BookingEditResult.RulesUnavailable

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        /** RULEBOOK §2 `OFFLINE_ACTIONS` id of a booking edit (a name only; `offlineAvailability` decides). */
        const val EDIT_ACTION = "booking.edit"

        /** The rulebook's slot write group constant (`timeSlot`, `workStartTime`, `workEndTime`, `isBreakRemoved`). */
        private const val SLOT_GROUP = "BOOKING_SLOT_WRITE_GROUP"

        /** The rulebook's scheduled notification types (no actor on them). */
        private const val SCHEDULED_TYPES = "SCHEDULED_NOTIFICATION_TYPES"

        private const val RATE_FIELD = "otMultiplierOverride"

        /** Notification type names (RULEBOOK §13 `NOTIFICATION_TYPES`), as iOS sends the reopen notice. */
        const val TYPE_REVIEWED = "overtime_request_reviewed"
        const val TYPE_SUBMITTED = "overtime_request_submitted"

        /** iOS `notificationRelatedId(for:)`'s related-id kinds, each given the booking id. */
        private val RELATED_ID_FIELDS = listOf(
            "holidayBookingId", "jobId", "variationId", "clientId", "userId", "taskId", "deadlineId",
            "issueId", "warningKey", "ideaId", "overtimeRequestId", "bookingId",
        )

        /** Stands for the server time in `notificationCreateFields`' answer; written as Firestore's server timestamp. */
        internal const val SERVER_TIME_TOKEN = "@@ANDROID_SERVER_TIME@@"

        /** Kotlin-side text (proposal P38): a change this class could not queue. */
        private const val NOT_QUEUED = "This change couldn't be saved on this phone."
    }
}
