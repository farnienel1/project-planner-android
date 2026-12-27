package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.LeaveBookForOtherAction
import us.projectplanner.android.rulebook.LeaveNoticeSubject
import us.projectplanner.android.rulebook.OtherLeaveRemoveCopy
import us.projectplanner.android.rulebook.LeavePick
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canBookLeaveFor
import us.projectplanner.android.rulebook.canDecideLeave
import us.projectplanner.android.rulebook.holidayBookedForYouNotice
import us.projectplanner.android.rulebook.holidayCancelledByManagerNotice
import us.projectplanner.android.rulebook.holidayDecisionRecipients
import us.projectplanner.android.rulebook.holidayRequestCreateDocument
import us.projectplanner.android.rulebook.holidayRequestRanges
import us.projectplanner.android.rulebook.holidaySlotChangeWriteFields
import us.projectplanner.android.rulebook.leaveDecisionRequester
import us.projectplanner.android.rulebook.leaveRequestCheck
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.otherLeaveRemoveCopy
import us.projectplanner.android.rulebook.parseHolidays
import us.projectplanner.android.rulebook.text
import java.util.UUID

/**
 * What booking or changing leave on a Team person's calendar needs (iOS `OperativeAnnualLeaveCalendarView`
 * `bookSelectedDay` / `saveBookingChange`), every part read by the rulebook:
 *
 * @property viewer the viewer as the Team rules take them ([LeaveTeam.viewer]); [roster] the organisation's users.
 * @property person who `canBookLeaveFor` is asked about: the person's users row, or `{ id, email }` of a catalogue row
 *   with no account (as iOS `canBookForPerson` passes the requester).
 * @property userId the record's `userId` (the person's account), or null for a catalogue row with no account.
 * @property operativeId the record's `operativeId`: a catalogue row's own id when it has no account, else the account's
 *   row as `leaveOperativeRowIdForAccount({ account, operatives })` matches it (1.137.0, P410; iOS matches it in Swift),
 *   else null.
 * @property records the person's leave records (`leaveRecordsForAccount`, read by `parseHolidayDocument`), for the
 *   "day already has leave" check; [nonWorkingDayKeys] the region's bank holidays that have loaded.
 * @property mayBook `canBookLeaveFor(viewer, person, roster)`: false shows iOS's "Only this person's line manager or an
 *   admin can book their annual leave." and the buttons are off.
 * @property actor the viewer's users row (else the session's), named in the person's notice by the rulebook.
 * @property removable the ids of [records] the viewer may remove: `canDecideLeave(viewer, leaveDecisionRequester(record,
 *   roster), roster)` (1.137.0, P411; iOS `canDecide(booking)` on the change panel).
 * @property personName the person as their page names them, for a change refused once that page may have closed ([LateLeave]).
 */
data class PersonLeaveBookBasis(
    val organizationId: String,
    val uid: String,
    val timeZone: String,
    val viewer: JsonObject,
    val person: JsonObject,
    val roster: List<JsonObject>,
    val userId: String?,
    val operativeId: String?,
    val records: List<JsonObject>,
    val nonWorkingDayKeys: List<String>,
    val mayBook: Boolean,
    val actor: JsonObject? = null,
    val removable: Set<String> = emptySet(),
    val personName: String? = null,
)

/** What booking or changing a Team person's leave did ([PersonLeaveBooker]). */
sealed interface PersonLeaveBookResult {
    /**
     * Saved: [pendingSync] when Firestore still holds it past the wait (iOS `isPendingSync`). A removal is never
     * pending: it is one transaction, confirmed by the server or not done.
     */
    data class Saved(val pendingSync: Boolean) : PersonLeaveBookResult

    /** The slot chosen is the one stored (`holidaySlotChangeWriteFields` answered nothing to write). */
    data object NothingToChange : PersonLeaveBookResult

    /** `canBookLeaveFor` says this viewer may not book this person's leave (iOS: "Only this person's line manager …"). */
    data object NotAllowed : PersonLeaveBookResult

    /** The rulebook refused it ([message] its words, `LEAVE_REQUEST_DAY_TAKEN_MESSAGE`); nothing was written. */
    data class Refused(val message: String) : PersonLeaveBookResult

    /** Offline and the rulebook says this is online only (`OFFLINE_ONLINE_ONLY_MESSAGE`); nothing was written. */
    data class OnlineOnly(val message: String) : PersonLeaveBookResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : PersonLeaveBookResult

    /** The server refused it or it could not be sent; [message] for the error alert (null: the app's fallback). */
    data class Failed(val message: String?) : PersonLeaveBookResult
}

/**
 * Booking or changing a Team person's annual leave from their calendar (parity A63; RULEBOOK §9 "Self-booking" and
 * "Annual leave → Team", §2). iOS: `OperativeAnnualLeaveCalendarView.bookSelectedDay` (`HolidayStore.createRequests(…,
 * status: .approved, approvedByUserId:)`) and `saveBookingChange` (`HolidayStore.saveBooking`). Kotlin decides nothing:
 *
 * - **Online only** as `offlineAvailability('annual_leave.book_for_other')` says (1.125.0, P188: booking leave for
 *   another person); iOS refuses leave for someone else offline too. A slot change on someone else's leave is the same
 *   action (iOS gates both with the same permission; the rulebook names no other id for it).
 * - **Who**: `canBookLeaveFor(viewer, person, roster)` (= `canDecideLeave`: their line manager or an admin, never another
 *   manager; a catalogue row with no account, admins only), asked again at the save, as iOS `bookSelectedDay` does.
 * - **Book**: `leaveRequestCheck` refuses a day that already has leave (`LEAVE_REQUEST_DAY_TAKEN_MESSAGE`; the panel
 *   only offers a free day, so this is a guard against a stale page), then `holidayRequestRanges` for the one pick and
 *   `holidayRequestCreateDocument` with `status: 'approved'` and `approvedByUserId` the viewer: one new document with the
 *   rulebook's server times (`createdAt`, `updatedAt`, `approvedAt`) and `writeMetadataFields(uid, 'android')`.
 * - **Change**: `holidaySlotChangeWriteFields({ newTimeSlot, storedTimeSlot })` (`timeSlot` only; nothing when
 *   unchanged), a partial update with the write metadata. iOS checks no allowance for a manager's change; neither does
 *   this (the rulebook's `leaveSlotIncreaseCheck` words address the person themself).
 * - **Remove** (1.137.0, P411; iOS `removeApprovedBooking`): online only as `offlineAvailability('annual_leave.
 *   remove_for_other')` says (the iPhone queued it). One transaction, as [LeaveDecider]: the record is read from the
 *   server (`parseHolidayDocument`), `canDecideLeave(viewer, leaveDecisionRequester(stored, roster), roster)` is asked
 *   on what is stored, then `holidayBookings/{id}` is deleted. So it is confirmed by the server or not done at all.
 * - **The person's notice** (1.137.0, P410; iOS `notifyAnnualLeaveBookingConfirmation` after a book or change,
 *   `notifyAnnualLeaveCancelledByManager` after a removal): `holidayBookedForYouNotice` / `holidayCancelledByManagerNotice`
 *   to `holidayDecisionRecipients(leaveDecisionRequester(record, roster), viewer, roster)` (RULEBOOK §13: the two notices
 *   go to `holidayDecisionRecipients`), naming the viewer, written as every other
 *   notice ([CompanyActivityNotices], `notificationCreateDocument`). The rulebook answers nothing for a ghost or a
 *   person with no account. Best effort, only once the server has the change: a book or change that Firestore still
 *   holds past its wait tells the person when it lands (`onSettledAfterTimeout` with no error), never when it is
 *   refused. A change is told with its own moment (`changedAtMs`, 1.198.0), and only when the day part is another one
 *   (nothing to change writes nothing and tells nobody). A notice that fails never undoes the leave (as iOS). Nobody is
 *   sent an email about any of it.
 *
 * Writes go to the open organisation only ([PersonLeaveBookBasis.organizationId]).
 */
class PersonLeaveBooker(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /**
     * A write the server refused after its wait ran out: the app-wide "Change not saved" alert, with whose leave it was and its
     * days ([LateBookingRefusals.refused]).
     */
    private val lateRefused: (LateLeave) -> Unit = {},
    /** Where the person's notice is written ([BookingLeaveNotices]; a fake in tests). */
    private val notices: CompanyActivityNotices = CompanyActivityNotices { _, _ -> NoticeReport() },
    /** Where a notice of a write that landed after its wait is sent; it outlives any screen. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The phone's connection, so the panel's buttons are asked again when it changes. */
    val connection: StateFlow<Boolean> get() = online

    /**
     * Null when [action] (booking for someone else, or [LeaveBookForOtherAction.REMOVE_FOR_OTHER]) may go ahead now;
     * otherwise why not (iOS `.onlineOnly`).
     */
    suspend fun blocked(action: String = LeaveBookForOtherAction.BOOK_FOR_OTHER): PersonLeaveBookResult? {
        val availability = engine.offlineAvailability(action) ?: return PersonLeaveBookResult.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return engine.offlineOnlineOnlyMessage()?.let { PersonLeaveBookResult.OnlineOnly(it) } ?: PersonLeaveBookResult.RulesUnavailable
    }

    /** Books [timeSlot] (`FULL DAY`, `AM`, `PM`) on [dayKey] for the person, approved (iOS "Book leave"). */
    suspend fun book(basis: PersonLeaveBookBasis, dayKey: String, timeSlot: String): PersonLeaveBookResult {
        allowed(basis)?.let { return it }
        val org = organization(basis) ?: return PersonLeaveBookResult.RulesUnavailable
        if (basis.userId == null && basis.operativeId == null) return PersonLeaveBookResult.RulesUnavailable
        val pick = LeavePick(dayKey, timeSlot)
        val zoneAndDaysOff = JsonObject(mapOf(
            "timeZone" to JsonPrimitive(basis.timeZone),
            "nonWorkingDayKeys" to JsonArray(basis.nonWorkingDayKeys.map(::JsonPrimitive)),
        ))
        val check = engine.leaveRequestCheck(listOf(pick), basis.records, zoneAndDaysOff) ?: return PersonLeaveBookResult.RulesUnavailable
        check.refusal?.let { return PersonLeaveBookResult.Refused(it) }
        val range = engine.holidayRequestRanges(listOf(pick), basis.timeZone)?.singleOrNull() ?: return PersonLeaveBookResult.RulesUnavailable
        val input = JsonObject(mapOf(
            "id" to JsonPrimitive(newId()),
            "organizationId" to JsonPrimitive(org),
            "userId" to (basis.userId?.let(::JsonPrimitive) ?: JsonNull),
            "operativeId" to (basis.operativeId?.let(::JsonPrimitive) ?: JsonNull),
            "startDayKey" to JsonPrimitive(range.startDayKey),
            "endDayKey" to JsonPrimitive(range.endDayKey),
            "timeSlot" to JsonPrimitive(range.timeSlot),
            "status" to JsonPrimitive(STATUS_APPROVED),
            "approvedByUserId" to JsonPrimitive(basis.uid),
            "timeZone" to JsonPrimitive(basis.timeZone),
        ))
        val document = (engine.holidayRequestCreateDocument(input) as? CreateDocumentAnswer.Ok)?.document ?: return PersonLeaveBookResult.RulesUnavailable
        val owner = JsonObject(mapOf("userId" to input.getValue("userId"), "operativeId" to input.getValue("operativeId")))
        val notify: suspend () -> Unit = {
            tell(basis, Notice.BOOKED, owner, LeaveNoticeSubject(document.documentId, null, range.startDayKey, range.endDayKey, range.timeSlot, basis.person))
        }
        val result = try {
            writer.createDocument(
                path = "organizations/$org/$HOLIDAY_BOOKINGS/${document.documentId}",
                document = document,
                uid = basis.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                wait = FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS,
                onSettledAfterTimeout = settled(basis, input, notify),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            engine.writeThrew(e)
        }
        return outcome(result, NotSaved.LEAVE_BOOK).also { done -> if (done is PersonLeaveBookResult.Saved && !done.pendingSync) notify() }
    }

    /**
     * Changes [record]'s slot to [newTimeSlot] (iOS "Save change" on "Change approved booking"). [record] is the
     * person's approved record as `parseHolidayDocument` read it (the one `leaveDayKind` names for the day).
     */
    suspend fun changeSlot(basis: PersonLeaveBookBasis, record: JsonObject, newTimeSlot: String): PersonLeaveBookResult {
        allowed(basis)?.let { return it }
        val org = organization(basis) ?: return PersonLeaveBookResult.RulesUnavailable
        val id = record.text("id")?.trim().orEmpty()
        if (id.isEmpty() || '/' in id) return PersonLeaveBookResult.RulesUnavailable
        val answer = engine.holidaySlotChangeWriteFields(newTimeSlot, record.text("timeSlot")) ?: return PersonLeaveBookResult.RulesUnavailable
        val fields = answer.value ?: return PersonLeaveBookResult.NothingToChange
        // The slot change names no timestamp; were it to, each is written as a Firestore Timestamp, as OwnLeaveChanger.
        val tokens = mutableMapOf<String, Any?>()
        val set = LinkedHashMap(fields.set)
        for (key in fields.timestampFields) {
            val ms = (fields.set[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return PersonLeaveBookResult.RulesUnavailable
            val token = TIMESTAMP_TOKEN + key
            tokens[token] = writer.timestamp(ms)
            set[key] = JsonPrimitive(token)
        }
        // Each change is a notice of its own (1.198.0): without its moment a second change would be the first one's row again.
        val changedAt = now()
        val notify: suspend () -> Unit = { tell(basis, Notice.BOOKED, record, subject(basis, record, id, newTimeSlot), changedAt) }
        val result = try {
            writer.update(
                path = "organizations/$org/$HOLIDAY_BOOKINGS/$id",
                write = RulebookWrite(JsonObject(set)),
                uid = basis.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = fields.withWriteMetadata,
                tokens = tokens,
                wait = FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS,
                onSettledAfterTimeout = settled(basis, record, notify),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            engine.writeThrew(e)
        }
        return outcome(result, NotSaved.LEAVE_CHANGE).also { done -> if (done is PersonLeaveBookResult.Saved && !done.pendingSync) notify() }
    }

    /**
     * Removes [record], the person's approved leave (iOS "Remove" on "Remove annual leave?", `removeApprovedBooking` →
     * `HolidayStore.deleteBooking`): online only, only when `canDecideLeave` allows it (asked again here), then the
     * person's `holidayCancelledByManagerNotice`.
     */
    suspend fun removeForOther(basis: PersonLeaveBookBasis, record: JsonObject): PersonLeaveBookResult {
        blocked(LeaveBookForOtherAction.REMOVE_FOR_OTHER)?.let { return it }
        val org = organization(basis) ?: return PersonLeaveBookResult.RulesUnavailable
        val id = record.text("id")?.trim().orEmpty()
        if (id.isEmpty() || '/' in id) return PersonLeaveBookResult.RulesUnavailable
        val path = "organizations/$org/$HOLIDAY_BOOKINGS/$id"
        // The record an earlier run of this press removed: Firestore runs the transaction again when its answer was lost.
        var sent: Removal.Removed? = null
        val result = writer.transaction<Removal>(basis.uid, SyncWriteTrigger.USER_ACTION) {
            // Already gone (removed elsewhere meanwhile): nothing to delete, and nobody is told again.
            val stored = read(path) ?: return@transaction sent ?: Removal.Gone
            val parsed = engine.parseHolidays(listOf(StoredDocument(id, stored)), basis.timeZone) ?: noAnswer()
            val current = parsed.singleOrNull() ?: return@transaction Removal.NotAllowed
            val requester = engine.leaveDecisionRequester(current, basis.roster) ?: noAnswer()
            val who = requester.value ?: return@transaction Removal.NotAllowed
            val may = engine.canDecideLeave(basis.viewer, who, basis.roster) ?: noAnswer()
            if (!may) return@transaction Removal.NotAllowed
            delete(path)
            Removal.Removed(current).also { sent = it }
        }
        return when (result) {
            is TransactionResult.Committed -> when (val removal = result.value) {
                Removal.Gone -> PersonLeaveBookResult.Saved(pendingSync = false)
                Removal.NotAllowed -> PersonLeaveBookResult.NotAllowed
                is Removal.Removed -> {
                    val stored = removal.record
                    tell(basis, Notice.CANCELLED, stored, subject(basis, stored, id, stored.text("timeSlot")))
                    PersonLeaveBookResult.Saved(pendingSync = false)
                }
            }
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> PersonLeaveBookResult.RulesUnavailable
            is TransactionResult.Failed -> PersonLeaveBookResult.Failed(engine.failureWords(NotSaved.LEAVE_REMOVE, result))
        }
    }

    /** What the removal's transaction found: the record [Removed] as it was stored, [Gone] already, or [NotAllowed]. */
    private sealed interface Removal {
        data class Removed(val record: JsonObject) : Removal
        data object Gone : Removal
        data object NotAllowed : Removal
    }

    /**
     * The late outcome of a write Firestore held past its wait: refused → the app's "Change not saved" alert, naming the leave
     * [record]; landed → [notify] (the person's notice), sent from [scope] as the screen may have gone.
     */
    private fun settled(basis: PersonLeaveBookBasis, record: JsonObject, notify: suspend () -> Unit): (Throwable?) -> Unit = { error ->
        if (error != null) lateRefused(LateLeave(basis.uid, basis.organizationId, basis.personName, record)) else scope.launch { notify() }
    }

    /** `OTHER_LEAVE_REMOVE_COPY` for the remove button, its confirm and its "Success" (null without an answer). */
    suspend fun removeCopy(): OtherLeaveRemoveCopy? = engine.otherLeaveRemoveCopy()

    /** The notice's leave: [record]'s days with [timeSlot] (the recipient is the rulebook's, [tell]). */
    private fun subject(basis: PersonLeaveBookBasis, record: JsonObject, id: String, timeSlot: String?) = LeaveNoticeSubject(
        holidayId = id,
        recipientUserId = null,
        startDayKey = record.text("startDayKey"),
        endDayKey = record.text("endDayKey"),
        timeSlot = timeSlot,
        person = basis.person,
    )

    private enum class Notice { BOOKED, CANCELLED }

    /**
     * The person's notice of a book, change or removal the server has, as [LeaveDecider] tells a decision: whose leave
     * it is (`leaveDecisionRequester(owner, roster)`, [owner] the record or its `userId` / `operativeId`), who is told
     * (`holidayDecisionRecipients(requester, viewer, roster)`, never the viewer), then one rulebook row each, given
     * the viewer's own record for the rulebook to name them (P500). Best effort: no answer, no recipient or a ghost
     * writes nothing, and nothing here undoes the save. [changedAtMs]: the moment of a change, null for a booking.
     */
    private suspend fun tell(basis: PersonLeaveBookBasis, notice: Notice, owner: JsonObject, subject: LeaveNoticeSubject, changedAtMs: Long? = null) {
        try {
            val org = organization(basis) ?: return
            val requester = engine.leaveDecisionRequester(owner, basis.roster)?.value ?: return
            val recipients = engine.holidayDecisionRecipients(requester, JsonObject(mapOf("id" to JsonPrimitive(basis.uid))), basis.roster) ?: return
            if (recipients.isEmpty()) return
            val manager = basis.actor ?: JsonObject(mapOf("id" to JsonPrimitive(basis.uid)))
            val rows = recipients.mapNotNull { recipient ->
                val to = subject.copy(recipientUserId = recipient)
                val row = when (notice) {
                    Notice.BOOKED -> engine.holidayBookedForYouNotice(to, manager, changedAtMs)
                    Notice.CANCELLED -> engine.holidayCancelledByManagerNotice(to, manager)
                }?.value ?: return@mapNotNull null
                JsonObject(row + mapOf("organizationId" to JsonPrimitive(org), "actorUserId" to JsonPrimitive(basis.uid)))
            }
            if (rows.isNotEmpty()) notices.companyActivity(rows, basis.uid)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // As iOS: the leave is saved; its notice is not retried.
        }
    }

    /** Online (or allowed offline) and `canBookLeaveFor` allows it now; else why not. */
    private suspend fun allowed(basis: PersonLeaveBookBasis): PersonLeaveBookResult? {
        blocked()?.let { return it }
        val may = engine.canBookLeaveFor(basis.viewer, basis.person, basis.roster) ?: return PersonLeaveBookResult.RulesUnavailable
        return if (may) null else PersonLeaveBookResult.NotAllowed
    }

    /** The open organisation's id; null when missing or holding a slash. */
    private fun organization(basis: PersonLeaveBookBasis): String? = basis.organizationId.trim().takeIf { it.isNotEmpty() && '/' !in it }

    private suspend fun outcome(result: WriteResult, sentence: String): PersonLeaveBookResult = when (result) {
        WriteResult.Saved -> PersonLeaveBookResult.Saved(pendingSync = false)
        WriteResult.PendingSync -> PersonLeaveBookResult.Saved(pendingSync = true)
        WriteResult.NothingToWrite -> PersonLeaveBookResult.NothingToChange
        is WriteResult.Refused -> PersonLeaveBookResult.Refused(result.message)
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> PersonLeaveBookResult.RulesUnavailable
        is WriteResult.Failed -> PersonLeaveBookResult.Failed(engine.failureWords(sentence, result))
    }

    companion object {
        private const val HOLIDAY_BOOKINGS = "holidayBookings"
        private const val STATUS_APPROVED = "approved"

        /** Token texts the writer swaps for Timestamps (`FirestoreValues` tokens), one per field. */
        private const val TIMESTAMP_TOKEN = "__ANDROID_PERSON_LEAVE_TIMESTAMP__:"
    }
}
