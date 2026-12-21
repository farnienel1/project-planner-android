package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.LeaveBookForOtherAction
import us.projectplanner.android.rulebook.LeavePick
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canBookLeaveFor
import us.projectplanner.android.rulebook.holidayRequestCreateDocument
import us.projectplanner.android.rulebook.holidayRequestRanges
import us.projectplanner.android.rulebook.holidaySlotChangeWriteFields
import us.projectplanner.android.rulebook.leaveRequestCheck
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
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
 * @property operativeId the record's `operativeId` (a catalogue row with no account), else null. iOS also writes the
 *   `operativeId` of the row it matches to an account by email in Swift; Android leaves it out (known issue #310).
 * @property records the person's leave records (`leaveRecordsForAccount`, read by `parseHolidayDocument`), for the
 *   "day already has leave" check; [nonWorkingDayKeys] the region's bank holidays that have loaded.
 * @property mayBook `canBookLeaveFor(viewer, person, roster)`: false shows iOS's "Only this person's line manager or an
 *   admin can book their annual leave." and the buttons are off.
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
)

/** What booking or changing a Team person's leave did ([PersonLeaveBooker]). */
sealed interface PersonLeaveBookResult {
    /** Saved: [pendingSync] when Firestore still holds it past the wait (iOS `isPendingSync`). */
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
 * - **No notice**: iOS writes `holiday_booked_for_you` to the person; the rulebook names its recipients
 *   (`holidayDecisionRecipients`) but has no row builder or words for it, so Android writes none (known issue #310, web
 *   proposal P410).
 *
 * Writes go to the open organisation only ([PersonLeaveBookBasis.organizationId]).
 */
class PersonLeaveBooker(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /** A write the server refused after its wait ran out: the app-wide "Change not saved" alert ([LateRefusals]). */
    private val lateRefused: () -> Unit = {},
) {
    /** The phone's connection, so the panel's buttons are asked again when it changes. */
    val connection: StateFlow<Boolean> get() = online

    /** Null when booking for someone else may go ahead now; otherwise why not (iOS `.onlineOnly`). */
    suspend fun blocked(): PersonLeaveBookResult? {
        val availability = engine.offlineAvailability(LeaveBookForOtherAction.BOOK_FOR_OTHER) ?: return PersonLeaveBookResult.RulesUnavailable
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
        val result = try {
            writer.createDocument(
                path = "organizations/$org/$HOLIDAY_BOOKINGS/${document.documentId}",
                document = document,
                uid = basis.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                wait = FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS,
                onSettledAfterTimeout = { error -> if (error != null) lateRefused() },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            WriteResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        return outcome(result)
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
        val result = try {
            writer.update(
                path = "organizations/$org/$HOLIDAY_BOOKINGS/$id",
                write = RulebookWrite(JsonObject(set)),
                uid = basis.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = fields.withWriteMetadata,
                tokens = tokens,
                wait = FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS,
                onSettledAfterTimeout = { error -> if (error != null) lateRefused() },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            WriteResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        return outcome(result)
    }

    /** Online (or allowed offline) and `canBookLeaveFor` allows it now; else why not. */
    private suspend fun allowed(basis: PersonLeaveBookBasis): PersonLeaveBookResult? {
        blocked()?.let { return it }
        val may = engine.canBookLeaveFor(basis.viewer, basis.person, basis.roster) ?: return PersonLeaveBookResult.RulesUnavailable
        return if (may) null else PersonLeaveBookResult.NotAllowed
    }

    /** The open organisation's id; null when missing or holding a slash. */
    private fun organization(basis: PersonLeaveBookBasis): String? = basis.organizationId.trim().takeIf { it.isNotEmpty() && '/' !in it }

    private fun outcome(result: WriteResult): PersonLeaveBookResult = when (result) {
        WriteResult.Saved -> PersonLeaveBookResult.Saved(pendingSync = false)
        WriteResult.PendingSync -> PersonLeaveBookResult.Saved(pendingSync = true)
        WriteResult.NothingToWrite -> PersonLeaveBookResult.NothingToChange
        is WriteResult.Refused -> PersonLeaveBookResult.Refused(result.message)
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> PersonLeaveBookResult.RulesUnavailable
        is WriteResult.Failed -> PersonLeaveBookResult.Failed(result.message)
    }

    companion object {
        private const val HOLIDAY_BOOKINGS = "holidayBookings"
        private const val STATUS_APPROVED = "approved"

        /** Token texts the writer swaps for Timestamps (`FirestoreValues` tokens), one per field. */
        private const val TIMESTAMP_TOKEN = "__ANDROID_PERSON_LEAVE_TIMESTAMP__:"
    }
}
