package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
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
import us.projectplanner.android.data.offline.storedAfter
import us.projectplanner.android.data.offline.BookingSavePayload
import us.projectplanner.android.data.offline.InFlightBookingChange
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.ReplayBookingAccess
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
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.jobCollectionForJobId
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.bookingDeleteFingerprint
import us.projectplanner.android.rulebook.bookingDeleteOfflineAction
import us.projectplanner.android.rulebook.bookingDeleteSignedTimesheetWarning
import us.projectplanner.android.rulebook.bookingJobCollectionFields
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.bookingLeaveGroupWriteFields
import us.projectplanner.android.rulebook.bookingNotAllowedMessage
import us.projectplanner.android.rulebook.bookingRemoveAction
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.bookingTombstoneWriteFields
import us.projectplanner.android.rulebook.bookingUpdateWriteFields
import us.projectplanner.android.rulebook.canDeleteBooking
import us.projectplanner.android.rulebook.canWriteBooking
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.managerSiteBookingUpdateWriteFields
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineDeleteRefusalDecision
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.overtimeMultiplierValidationError
import us.projectplanner.android.rulebook.overtimeMultiplierWriteFields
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
 * @property job the stored job the booking ITSELF names now (its `projectId`, or a manager booking's job
 *   `locationId`), as the rulebook reads it; never the job an edit moves it to (that is [movedToJob]). Null when it
 *   names none or it is not loaded (then only admins may, the rulebook's answer).
 * @property managers the managers list rows.
 * @property movedToJob the job an edit moves the booking to, required when its `next` changes the job (`bookingJobId`
 *   differs before and after; without it [BookingEditor.saveEdit] answers [BookingEditResult.CallerError]); the edit
 *   must be allowed on both, as iOS checks the booking before and after (`BookingStore.updateBookingReturningResult`).
 */
data class BookingAccess(
    val viewer: JsonObject,
    val job: JsonObject?,
    val managers: List<JsonObject>,
    val movedToJob: JsonObject? = null,
)

/** Edit Booking's overtime rate (`overtimeRateControl`): [multiplier] null is the organisation's rate. */
data class OvertimeRateChoice(val multiplier: Double?)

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

    /** `canWriteBooking` / `canDeleteBooking` said no: nothing was written or queued. [message]: why (`bookingNotAllowedMessage`); null when only the words had no answer. */
    data class NotAllowed(val message: String?) : BookingEditResult

    /** The account that asked is not the one signed in now: nothing was written or queued, and there is nobody to tell. */
    data object AccountChanged : BookingEditResult

    /** The rulebook says the value is not valid; [message] is its text (`overtimeMultiplierValidationError`). */
    data class Invalid(val message: String) : BookingEditResult

    /**
     * The call itself was wrong (a programming mistake, not the person's): an overtime rate for a subcontractor
     * booking, a job move without [BookingAccess.movedToJob], or a write trigger the rulebook does not allow
     * (`syncWriteAllowed`). [reason] is for the log, never shown. Nothing was written or queued.
     */
    data class CallerError(val reason: String) : BookingEditResult

    /** Offline and the rulebook says this is online only: nothing was written. [message] is the rulebook's. */
    data class OnlineOnly(val message: String) : BookingEditResult

    /**
     * Android cannot write this edit correctly yet and wrote nothing: a date-like field as an instant (web P51,
     * known issue #49), or a manager schedule booking field outside times, break and a move's place.
     */
    data class WaitsForUpdate(val message: String) : BookingEditResult

    /** The rulebook refused it; [message] is the rulebook's (for example `EDIT_OF_MISSING_DOCUMENT_MESSAGE`). */
    data class Refused(val message: String) : BookingEditResult

    /** The stored booking does not read as a booking (its reader rejected it): nothing was written. */
    data object Unreadable : BookingEditResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : BookingEditResult

    /** The server refused it, or it could not be sent. [message] is why in plain words; [code] its error code text. */
    data class Failed(val message: String, val code: String? = null) : BookingEditResult
}

/** The job a booking is on: its [id] (null: on none, as a site survey) and, when it is loaded, the [job]. */
data class BookingJob(val id: String?, val job: JsonObject?) {
    /** "J100 High St", as the pages that open Edit booking name it. */
    val place: String get() = listOfNotNull(job?.text("jobNumber"), job?.text("siteName")).filter { it.isNotBlank() }.joinToString(" ")
}

/**
 * Edits and deletes existing labour (`bookings`), manager schedule (`managerSiteBookings`: times, break and the job) and subcontractor (`subcontractorBookings`) bookings (wave 3 slice 3B; parity A26 edit sheets, A29 cell
 * edit, A32, A33 edit). The data layer the part C screens call; no screen here.
 *
 * Every decision is the rulebook's (BookingEditRules.kt, BookingOfflineRules.kt); this class only reads the booking
 * through its document reader, asks, and routes the answer:
 *
 * - **Who may**: `canWriteBooking` / `canDeleteBooking` / `bookingRemoveAction` with the viewer, the booking's job and
 *   the managers, as iOS `JobAccessContext.bookingWriteRefusal` / `bookingRemoveAction` build them. Refused → nothing
 *   is written or queued ([BookingEditResult.NotAllowed]).
 * - **Edit**: the partial update `bookingUpdateWriteFields` / `managerSiteBookingUpdateWriteFields` /
 *   `subcontractorBookingWriteFields` gives from the stored booking and only the changed fields, plus the rate's
 *   `overtimeMultiplierWriteFields`; online through [FirestoreWriter.update] with `writeMetadataFields(uid,
 *   'android')`, offline as a queued `bookingSave` when `offlineAvailability('booking.edit')` allows it (RULEBOOK §2).
 *   iOS: `BookingStore.updateBookingReturningResult` → `FirebaseBackend.saveBooking`,
 *   `ManagerScheduleStore.saveBookingReportingProblem` → `saveManagerSiteBooking`, `FirebaseBackend.saveSubcontractorBooking`
 *   (iOS keeps a subcontractor edit online only, in Swift; the rulebook allows `booking.edit` offline with no
 *   subcontractor exception, and the queue carries it, so Android queues it: known issue #55).
 * - **Delete**: the delete and its tombstone (`bookingTombstonePath`, `bookingTombstoneWriteFields` + server
 *   `deletedAt`, no metadata) in one write online; offline a queued `bookingDelete` with `bookingDeleteFingerprint`
 *   (only when `bookingDeleteOfflineAction` is allowed offline: a subcontractor booking is online only). A queued
 *   change of the same booking being sent right now is waited for first (bounded), and the fingerprint is taken of the
 *   booking as that change leaves it. iOS: `BookingStore.deleteBooking`, `ManagerScheduleStore.deleteBooking`,
 *   `FirebaseBackend.deleteBookingWithTombstone`.
 * - **"Booking cancelled"** (RULEBOOK §13 1.138.0): once the server confirmed the delete of a labour or manager schedule
 *   booking it still held (read in the same transaction), [BookingCancelledNotices] with that stored copy. A queued
 *   delete tells them when its replay is applied ([us.projectplanner.android.data.offline.BookingReplay]); a refused or
 *   already-gone delete tells nobody.
 * - **The overtime reopen notice** (RULEBOOK §25): once the server confirmed an edit (also one Firestore held past its
 *   wait) or a delete of a labour or manager schedule booking, [OvertimeReopenNotices] with the booking before and after
 *   (iOS `OvertimeReopenNotice` → `NotificationService.notifyOvertimeLineReopened`). A queued change is told when its
 *   replay is applied; a refused one never. iOS sends `booking_hours_changed_by_owner` only from the Overtime page's
 *   direct change, never from a booking edit, so this class does not either.
 *
 * Dates go to the rulebook in the session's organisation zone ([Session.timeZone]), never the phone's.
 *
 * @param online the phone's connection ([us.projectplanner.android.data.offline.Connectivity.isOnline]).
 * @param inFlightWaitMillis how long a delete waits for a queued change of the same booking that is being sent (iOS
 *   `waitUntilNotInFlight(timeoutSeconds: FirestoreWriteAck.defaultTimeoutSeconds)`, a Swift constant: proposal P37).
 */
class BookingEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val outbox: OutboxStore,
    private val online: StateFlow<Boolean>,
    private val inFlightWaitMillis: Long = FirestoreWriter.DEFAULT_WAIT_MILLIS,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** "Booking cancelled" once the server confirmed a delete of a booking it still held (RULEBOOK §13 1.138.0). */
    private val cancelled: BookingCancelledNotices = BookingCancelledNotices.None,
    /** The overtime reopen notice once the server confirmed an edit or a delete (RULEBOOK §25). */
    private val reopened: OvertimeReopenNotices = OvertimeReopenNotices.None,
    /** The account signed in now, as [BookingSaver]'s; null: not checked. */
    private val signedInUid: (() -> String?)? = null,
    /**
     * The jobs the open session has loaded, for which collection an old booking's job is in ([jobCollectionNow]); null when it
     * has not, or another session is open. iOS: `BookingJobCollectionContext`, which `ProjectStore` keeps.
     */
    private val loadedJobs: suspend (Session) -> ReplayBookingAccess? = { null },
    /**
     * Told when an edit the server had not answered in time is refused afterwards, as [BookingSaver] tells of a new booking (iOS
     * tells of every held write, `SDKPendingWrites.lateRefusalNotification`), with whose booking and which day.
     */
    private val lateRefusal: (session: Session, about: String) -> Unit = { _, _ -> },
) {
    private val json = Json { encodeDefaults = true }

    // MARK: - Who may

    /**
     * Another account has signed in, or nobody is, since the change was asked for: it runs on once its page is left, and is
     * neither sent under the next person's login nor put in their queue. Asked just before each write.
     */
    private fun accountChanged(session: Session): Boolean = signedInUid != null && signedInUid.invoke() != session.uid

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
     * [booking] as this phone last saved it: with this account's unsent edits in it, so Edit booking opens on them (iOS
     * opens its sheet from the store, which holds the edit; known issue #53).
     */
    suspend fun withUnsentEdits(session: Session, booking: EditableBooking): EditableBooking =
        booking.copy(stored = outbox.bookingWithUnsentEdits(session.uid, session.organizationId, booking.collection, booking.id, booking.stored))

    /**
     * [access] for [booking] as it is stored now: on the job it names itself, as somebody may have moved it since it was
     * [opened]. Null: no answer.
     */
    suspend fun accessNow(
        access: BookingAccess, opened: EditableBooking, booking: EditableBooking, timeZone: String, jobs: List<JsonObject>, twinSmallWorks: List<JsonObject>,
    ): BookingAccess? = if (booking == opened) access else jobOf(booking, timeZone, jobs, twinSmallWorks)?.let { access.copy(job = it.job) }

    /**
     * The job [booking] itself names (`bookingJobId`, `jobCollection`; [jobOfBooking]). For a booking read [withUnsentEdits]
     * this is the job of a move that still waits to be sent, where the row it was opened from may still be on the old one.
     * Null: no answer, or the booking does not read.
     */
    suspend fun jobOf(booking: EditableBooking, timeZone: String, jobs: List<JsonObject>, twinSmallWorks: List<JsonObject>): BookingJob? {
        val row = (read(booking, timeZone) as? Read.Row)?.row ?: return null
        val id = (engine.bookingJobId(permissionRef(booking.collection, row)) ?: return null).value ?: return BookingJob(null, null)
        return BookingJob(id, (engine.jobOfBooking(booking.stored, id, jobs, twinSmallWorks) ?: return null).value)
    }

    /**
     * Saves an edit of an existing booking.
     *
     * @param access who is asking; [BookingAccess.job] is the booking's own job now, and [BookingAccess.movedToJob]
     *   must be given when [next] moves it to another job.
     * @param synced the stored booking as the screen holds it. This account's unsent edits are read in here, whether the
     *   screen's copy holds them already or not.
     * @param next ONLY the fields the screen changed (BookingEditRules.kt: a `date` / `updatedAt` in it gets written).
     *   A times edit passes the slot group (`timeSlot`, `workStartTime`, `workEndTime`, `isBreakRemoved`); null removes
     *   an optional field. A manager schedule booking takes the slot group, and its place group with a move.
     * @param rate Edit Booking's overtime rate when the screen changed it (labour and manager schedule bookings); null
     *   leaves the stored rate alone. A rate the rulebook calls invalid answers [BookingEditResult.Invalid].
     * @param summary the booking after the change, for "Not synced" if a queued edit is refused.
     * @param leaveGroup the booking was opened from inside a group: the saved edit takes it out of the group in the same
     *   write (`bookingLeaveGroupWriteFields`, RULEBOOK §21). An edit that changes nothing writes nothing and leaves it in.
     * @param about whose booking and which day ("Sam Lee, Wed 9 Dec"), for a refusal that comes after the wait ([lateRefusal]).
     */
    suspend fun saveEdit(
        session: Session,
        access: BookingAccess,
        synced: EditableBooking,
        next: JsonObject,
        rate: OvertimeRateChoice? = null,
        summary: SyncSummaryBooking? = null,
        leaveGroup: Boolean = false,
        about: String = "",
    ): BookingEditResult {
        val zone = session.timeZone
        // Compared with the booking as this phone last saved it: against the synced copy, an edit back to the synced value
        // would read as "nothing to save" while the queue still sends the first edit (known issue #53).
        val booking = withUnsentEdits(session, synced)
        val row = when (val r = read(booking, zone)) {
            Read.NoAnswer -> return BookingEditResult.RulesUnavailable
            Read.Rejected -> return BookingEditResult.Unreadable
            is Read.Row -> r.row
        }
        if (booking.collection == BookingCollection.MANAGER_SCHEDULE) {
            // The slot group, and with a move the place group (web's Daily Overview booking sheet writes the same two).
            val slotGroup = engine.constantStrings(SLOT_GROUP) ?: return BookingEditResult.RulesUnavailable
            val placeGroup = if (access.movedToJob == null) emptyList() else engine.constantStrings(PLACE_GROUP) ?: return BookingEditResult.RulesUnavailable
            if (next.keys.any { it !in slotGroup && it !in placeGroup }) return BookingEditResult.WaitsForUpdate(BookingReplay.WAITS_FOR_UPDATE)
        }
        if (rate != null && booking.collection == BookingCollection.SUBCONTRACTOR) {
            // Subcontractor bookings carry no overtime rate (`overtimeRateControl` is for labour and manager bookings).
            return BookingEditResult.CallerError("an overtime rate was passed for a subcontractor booking")
        }
        // Both the job it is on and the job it moves to must be the viewer's (iOS `writeRefusal([before, after])`).
        val beforeRef = permissionRef(booking.collection, row)
        val afterRef = permissionRef(booking.collection, row, next)
        val jobBefore = engine.bookingJobId(beforeRef) ?: return BookingEditResult.RulesUnavailable
        val jobAfter = engine.bookingJobId(afterRef) ?: return BookingEditResult.RulesUnavailable
        if (access.movedToJob == null && !jobBefore.value.equals(jobAfter.value, ignoreCase = true)) {
            return BookingEditResult.CallerError("next moves the booking to another job but movedToJob was not given")
        }
        val mayBefore = engine.canWriteBooking(access.viewer, beforeRef, access.job, access.managers)
            ?: return BookingEditResult.RulesUnavailable
        val mayAfter = engine.canWriteBooking(access.viewer, afterRef, access.movedToJob ?: access.job, access.managers)
            ?: return BookingEditResult.RulesUnavailable
        if (!mayBefore || !mayAfter) return notAllowed(access)

        val answer = when (booking.collection) {
            BookingCollection.LABOUR -> engine.bookingUpdateWriteFields(booking.stored, next)
            BookingCollection.MANAGER_SCHEDULE -> engine.managerSiteBookingUpdateWriteFields(booking.stored, next)
            BookingCollection.SUBCONTRACTOR -> engine.subcontractorBookingWriteFields(booking.stored, next)
            else -> return BookingEditResult.CallerError("not a booking collection: ${booking.collection}")
        } ?: return BookingEditResult.RulesUnavailable
        var write = wholeSlot(RulebookWrite.fromAnswer(answer) ?: return BookingEditResult.RulesUnavailable, next)
            ?: return BookingEditResult.RulesUnavailable
        if (rate != null) {
            val invalid = engine.overtimeMultiplierValidationError(rate.multiplier) ?: return BookingEditResult.RulesUnavailable
            invalid.value?.let { return BookingEditResult.Invalid(it) }
            val stored = (row[RATE_FIELD] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            val rateWrite = RulebookWrite.fromAnswer(engine.overtimeMultiplierWriteFields(stored, rate.multiplier))
                ?: return BookingEditResult.RulesUnavailable
            write = RulebookWrite(
                JsonObject(write.set + rateWrite.set),
                (write.remove + rateWrite.remove).distinct(),
            )
        }
        if (write.isEmpty) return BookingEditResult.NothingToSave
        if (leaveGroup) {
            val leave = RulebookWrite.fromAnswer(engine.bookingLeaveGroupWriteFields(booking.stored)) ?: return BookingEditResult.RulesUnavailable
            write = RulebookWrite(JsonObject(write.set + leave.set), (write.remove + leave.remove).distinct())
        }
        // RULEBOOK §17: every booking carries its job's collection, "written on create and edit by both apps". One stored
        // before that has none, and this edit gives it one, as iOS `saveBooking` and web's `updateBooking` do.
        if (booking.stored.text(JOB_COLLECTION).isNullOrBlank() && JOB_COLLECTION !in next) {
            val kind = jobCollectionNow(session, jobAfter.value) ?: return BookingEditResult.RulesUnavailable
            val fields = engine.bookingJobCollectionFields(booking.collection, kind.value, row.text("locationType"))
                ?: return BookingEditResult.RulesUnavailable
            write = RulebookWrite(JsonObject(write.set + fields), write.remove)
        }

        val path = bookingPath(session, booking)
        // A date-like field as an instant has the create's P51 hazard: never written as a guess (known issue #49).
        if (writer.editWaitsOnP51(path, write.set)) return BookingEditResult.WaitsForUpdate(BookingReplay.WAITS_FOR_UPDATE)

        // Offline, or an older change of this booking still waits in the queue: queued after it, so it never overtakes
        // it (the queue joins two edits; the later value of a field wins). Whether an edit may wait offline is the
        // rulebook's (`offlineAvailability('booking.edit')`, asked by the queue): an online-only answer comes back as
        // [BookingEditResult.OnlineOnly].
        if (!online.value || outbox.hasUnsentBookingChange(session.uid, session.organizationId, booking.collection, booking.id)) {
            return queueSave(session, booking, write, summary)
        }
        // One change, one notice, whether the server confirms it now or after the wait (never when it refuses it).
        val change = ChangedBooking(
            session.organizationId, session.uid, booking.collection, booking.id,
            before = booking.stored, after = storedAfter(booking.stored, write.set, write.remove), timeZone = zone,
        )
        if (accountChanged(session)) return BookingEditResult.AccountChanged
        return when (val result = writer.update(
            path = path,
            write = write,
            uid = session.uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = true,
            onSettledAfterTimeout = { error -> if (error == null) reopened.bookingChanged(change) else lateRefusal(session, about) },
        )) {
            WriteResult.Saved -> {
                reopened.bookingChanged(change)
                BookingEditResult.Confirmed
            }
            WriteResult.NothingToWrite -> BookingEditResult.NothingToSave
            WriteResult.PendingSync -> BookingEditResult.PendingSync
            WriteResult.RulesUnavailable -> BookingEditResult.RulesUnavailable
            WriteResult.NotAllowed -> BookingEditResult.CallerError(TRIGGER_REFUSED)
            is WriteResult.Refused -> BookingEditResult.Refused(result.message)
            is WriteResult.Failed -> BookingEditResult.Failed(result.message, result.code)
        }
    }

    /**
     * [write] with every hours field [next] takes away, when it writes the hours at all: the rulebook's builder leaves out
     * a time this phone's copy never had, but a colleague may have stored one since ("the slot with its clock times and
     * break … written together", RULEBOOK §1). Taking away a field that is not there changes nothing. Null without an answer
     * (`BOOKING_SLOT_WRITE_GROUP`, asked only when [next] takes something away).
     */
    private suspend fun wholeSlot(write: RulebookWrite, next: JsonObject): RulebookWrite? {
        val gone = next.filterValues { it is JsonNull }.keys
        if (gone.isEmpty()) return write
        val slotGroup = engine.constantStrings(SLOT_GROUP) ?: return null
        return if (slotGroup.none { it in write.set || it in write.remove }) write
        else RulebookWrite(write.set, (write.remove + gone.filter { it in slotGroup }).distinct())
    }

    /**
     * The collection the job with [jobId] is in (`jobCollectionForJobId` over the loaded jobs, as iOS
     * `BookingJobCollectionContext.jobCollection`). [Maybe.value] null when that is not known: no job, the jobs are not loaded,
     * one of their lists failed (it is not empty for that), or both collections have the id. The booking then stays without one,
     * never with the project's by guess: with that a small work's manager could no longer change it. Null without an answer.
     */
    private suspend fun jobCollectionNow(session: Session, jobId: String?): Maybe<String>? {
        val jobs = jobId?.let { loadedJobs(session) } ?: return Maybe(null)
        if (jobs.jobsFailed) return Maybe(null)
        return engine.jobCollectionForJobId(jobId, jobs.jobIds("projects"), jobs.jobIds("smallWorks"))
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
        if (accountChanged(session)) return BookingEditResult.AccountChanged
        return enqueued(outbox.enqueueBookingSave(entry))
    }

    // MARK: - Delete

    /**
     * Deletes a booking with its tombstone (RULEBOOK §2). A queued change of this booking that is being sent right now
     * is waited for first (bounded, iOS `isInFlight` / `waitUntilNotInFlight`), and the booking is then taken as that
     * change leaves it, so a queued delete's fingerprint matches what the server holds. Online: the delete and the
     * tombstone in one write; a change of this booking still in the queue sends it through the queue after that change
     * (the queue's §2 rules: a queued delete replaces a queued edit, and a booking created offline is dropped). Offline
     * (labour and manager schedule bookings): queued with `bookingDeleteFingerprint`. A subcontractor booking is online
     * only (`bookingDeleteOfflineAction`).
     *
     * Show [deleteWarning] in the confirmation first; the delete is allowed either way.
     *
     * @param summary the booking as it was, for "Not synced" if a queued delete is refused.
     */
    suspend fun delete(
        session: Session,
        access: BookingAccess,
        booking: EditableBooking,
        summary: SyncSummaryBooking? = null,
    ): BookingEditResult {
        val zone = session.timeZone
        val row = when (val r = read(booking, zone)) {
            Read.NoAnswer -> return BookingEditResult.RulesUnavailable
            Read.Rejected -> return BookingEditResult.Unreadable
            is Read.Row -> r.row
        }
        val may = engine.canDeleteBooking(access.viewer, permissionRef(booking.collection, row), access.job, access.managers)
            ?: return BookingEditResult.RulesUnavailable
        if (!may) return notAllowed(access)
        val actionId = engine.bookingDeleteOfflineAction(booking.collection) ?: return BookingEditResult.RulesUnavailable
        val availability = engine.offlineAvailability(actionId) ?: return BookingEditResult.RulesUnavailable
        val queueable = availability == OfflineAvailability.ALLOWED_OFFLINE
        if (!online.value && !queueable) return onlineOnly()

        val current = afterInFlight(booking)
        if (!online.value) return queueDelete(session, current, actionId, summary)
        if (queueable && outbox.hasUnsentBookingChange(session.uid, session.organizationId, booking.collection, booking.id)) {
            return queueDelete(session, current, actionId, summary)
        }

        val tombstonePath = engine.bookingTombstonePath(session.organizationId, booking.id) ?: return BookingEditResult.RulesUnavailable
        val tombstone = engine.bookingTombstoneWriteFields(booking.id, booking.collection, session.uid)
            ?: return BookingEditResult.RulesUnavailable
        val tombstoneAt = tombstonePath.value ?: return BookingEditResult.Unreadable
        val tombstoneFields = tombstone.value ?: return BookingEditResult.Unreadable
        val path = bookingPath(session, booking)
        if (accountChanged(session)) return BookingEditResult.AccountChanged
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            // What the server holds, for the "Booking cancelled" and overtime reopen notices: none when it is already gone
            // (RULEBOOK §13, §25).
            val live = read(path)
            // iOS `deleteBookingWithTombstone`: one batch, the tombstone carrying only its own fields and the server
            // `deletedAt` (RULEBOOK §2, no write metadata).
            delete(path)
            create(tombstoneAt, tombstoneFields, withMetadata = false, serverTimeFields = listOf(BookingReplay.TOMBSTONE_DELETED_AT))
            live
        }
        return when (result) {
            is TransactionResult.Committed -> {
                result.value?.let { live ->
                    cancelled.bookingCancelled(CancelledBooking(session.organizationId, session.uid, booking.collection, booking.id, live, zone))
                    reopened.bookingChanged(ChangedBooking(session.organizationId, session.uid, booking.collection, booking.id, live, null, zone))
                }
                BookingEditResult.Confirmed
            }
            TransactionResult.RulesUnavailable -> BookingEditResult.RulesUnavailable
            TransactionResult.NotAllowed -> BookingEditResult.CallerError(TRIGGER_REFUSED)
            is TransactionResult.Failed -> when (engine.offlineDeleteRefusalDecision(result.code)) {
                null -> BookingEditResult.RulesUnavailable
                // Deleted already (elsewhere, or a first attempt that reached the server).
                OfflineRefusalDecision.ALREADY_GONE -> BookingEditResult.Confirmed
                // iOS: a tombstone already there means the booking is already deleted; otherwise the refusal stands.
                OfflineRefusalDecision.REFUSE_PERMISSION ->
                    if (tombstoned(session.uid, tombstoneAt) == true) BookingEditResult.Confirmed
                    else BookingEditResult.Failed(result.message, result.code)
                // Any other failure: queued with its tombstone only when the phone has gone offline meanwhile, as iOS
                // `OfflineWriteSupport.shouldQueue(error:isOnline:)` queues when not online (Android reads the
                // connection from [online], the same as every writer here; it has no error-text test). Otherwise
                // the failure stands and nothing is queued.
                else -> if (queueable && !online.value) queueDelete(session, current, actionId, summary)
                else BookingEditResult.Failed(result.message, result.code)
            }
        }
    }

    /**
     * The booking once any queued change of it that is being sent right now has gone: waits for it (bounded), then
     * takes the copy that change leaves when it was sent, or when the wait ran out (it is then with Firestore, as
     * iOS's own copy already holds it). A change refused or kept to retry leaves [booking] as it was (a kept one is
     * joined by the queue's §2 rules); a change that deletes the booking leaves it too (the delete then finds it gone).
     */
    private suspend fun afterInFlight(booking: EditableBooking): EditableBooking {
        val flying: List<InFlightBookingChange> = outbox.bookingChangesInFlight(booking.collection, booking.id)
        if (flying.isEmpty()) return booking
        val settled = outbox.awaitBookingNotInFlight(booking.collection, booking.id, inFlightWaitMillis)
        val last = flying.last()
        val landed = !settled || outbox.wasSent(last.entryId)
        val after = last.after
        return if (landed && after != null) booking.copy(stored = after) else booking
    }

    private suspend fun queueDelete(
        session: Session,
        booking: EditableBooking,
        actionId: String,
        summary: SyncSummaryBooking?,
    ): BookingEditResult {
        val fingerprint = engine.bookingDeleteFingerprint(withCollection(booking), session.timeZone)
            ?: return BookingEditResult.RulesUnavailable
        val payload = BookingDeletePayload(booking.collection, booking.id, fingerprint, session.timeZone, summary, booking.stored)
        val entry = entry(session, actionId, OutboxOperation.BOOKING_DELETE, booking.id, json.encodeToJsonElement(payload) as JsonObject)
        if (accountChanged(session)) return BookingEditResult.AccountChanged
        return enqueued(outbox.enqueueBookingDelete(entry))
    }

    /** True when the tombstone is stored, false when not, null when it could not be read (a read-only transaction). */
    private suspend fun tombstoned(uid: String, tombstonePath: String): Boolean? =
        when (val read = writer.transaction(uid, SyncWriteTrigger.USER_ACTION) { read(tombstonePath) != null }) {
            is TransactionResult.Committed -> read.value
            else -> null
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

    private fun permissionRef(collection: String, row: JsonObject, overlay: JsonObject? = null): JsonObject =
        bookingPermissionRef(collection, row, overlay)

    /** The day of a read booking (`dateMs`) in the organisation zone. */
    private suspend fun dayKey(row: JsonObject, zone: String): String? {
        val ms = (row["dateMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong() ?: return null
        return engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(ms), zone)
    }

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
        // The phone could not keep it (no space left, say): nothing was queued.
        BookingEnqueueResult.NotKept -> BookingEditResult.Failed(NOT_QUEUED)
        // Not reached for an edit or a delete (a Replace's two refusals; a payload this class built): nothing was queued.
        BookingEnqueueResult.Conflict, BookingEnqueueResult.BeingSent, BookingEnqueueResult.Unreadable -> BookingEditResult.Failed(NOT_QUEUED)
    }

    /** Offline and online only: the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`; nothing was written. */
    private suspend fun onlineOnly(): BookingEditResult =
        engine.offlineOnlineOnlyMessage()?.let { BookingEditResult.OnlineOnly(it) } ?: BookingEditResult.RulesUnavailable

    /** `canWriteBooking` / `canDeleteBooking` said no: the rulebook's words for this viewer (1.187.0). A refusal without them is still a refusal. */
    private suspend fun notAllowed(access: BookingAccess): BookingEditResult = BookingEditResult.NotAllowed(engine.bookingNotAllowedMessage(access.viewer))

    companion object {
        /** RULEBOOK §2 `OFFLINE_ACTIONS` id of a booking edit (a name only; `offlineAvailability` decides). */
        const val EDIT_ACTION = "booking.edit"

        /** The rulebook's slot write group constant (`timeSlot`, `workStartTime`, `workEndTime`, `isBreakRemoved`). */
        private const val SLOT_GROUP = "BOOKING_SLOT_WRITE_GROUP"

        /** A manager schedule booking's place: its kind, its job and the job's collection, written together. */
        private const val PLACE_GROUP = "MANAGER_SITE_BOOKING_LOCATION_WRITE_GROUP"

        private const val RATE_FIELD = "otMultiplierOverride"

        /** The collection a booking's job is stored in (`bookingJobCollectionFields`). */
        private const val JOB_COLLECTION = "jobCollection"

        /** [BookingEditResult.CallerError]'s reason when the writer's trigger check said no. */
        private const val TRIGGER_REFUSED = "the write trigger is not allowed (syncWriteAllowed)"

        /** Kotlin-side text (proposal P38): a change this class could not queue. */
        private const val NOT_QUEUED = "This change couldn't be saved on this phone."
    }
}

/**
 * The `{ collection, projectId? , userId?, locationType?, locationId? }` input `canWriteBooking` / `canDeleteBooking`
 * read, from a booking as its document reader gives it, with an edit's changed fields over it ([overlay]; a null there
 * means the field is removed). Which of them names a job is the rulebook's (`bookingJobId`). Also the offline delete
 * replay's input ([us.projectplanner.android.data.offline.BookingReplay]).
 */
internal fun bookingPermissionRef(collection: String, row: JsonObject, overlay: JsonObject? = null): JsonObject {
    val keys = if (collection == BookingCollection.MANAGER_SCHEDULE) listOf("userId", "locationType", "locationId") else listOf("projectId")
    val out = LinkedHashMap<String, JsonElement>()
    out["collection"] = JsonPrimitive(collection)
    for (key in keys) {
        val value = overlay?.get(key) ?: row[key]
        if (value != null && value !is JsonNull) out[key] = value
    }
    return JsonObject(out)
}
