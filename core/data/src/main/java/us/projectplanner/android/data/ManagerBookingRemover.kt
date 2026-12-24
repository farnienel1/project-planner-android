package us.projectplanner.android.data

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.BookingReplay
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.OvertimeStrike
import us.projectplanner.android.rulebook.REVIEWER_BOOKING_EDITS
import us.projectplanner.android.rulebook.ReviewBookingWarning
import us.projectplanner.android.rulebook.ReviewedBooking
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.canWriteBooking
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.reviewerBookingEditRecord
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetLabourLineReviewActions
import us.projectplanner.android.rulebook.timesheetLineBooking
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetReviewBookingTombstone
import us.projectplanner.android.rulebook.timesheetReviewDeleteBookingWarning
import us.projectplanner.android.rulebook.timesheetReviewOvertimeStrike

/** ✕ on one labour line: what the reviewer reads before anything is written. */
data class BookingRemoval(
    val lineId: String,
    val warning: ReviewBookingWarning,
    val booking: ReviewedBooking,
    /** The booking as it was read for [warning]: only this one is changed. */
    val stored: JsonObject,
    /** Only its overtime goes: the booking's new times. Null: the whole booking is deleted. */
    val trim: OvertimeStrike.Trim?,
)

sealed interface BookingRemovalAsked {
    data class Ask(val removal: BookingRemoval) : BookingRemovalAsked

    /** It cannot be removed now, and why. */
    data class No(val outcome: ManagerSaveOutcome) : BookingRemovalAsked
}

/**
 * ✕ on a labour line of a timesheet under review (parity A67, RULEBOOK §8 1.72.0, 1.74.0; web
 * `lib/timesheets/timesheetReviewBookingWrite.ts`, iOS `OperativeTimesheetReviewView.requestReviewRemoval` /
 * `confirmReviewRemoval`). It changes the BOOKING, never a review of the line: on an overtime line the booking is trimmed to
 * its standard hours (`timesheetReviewOvertimeStrike`), or deleted when it has none; on a standard line it is deleted with its
 * tombstone (`timesheetReviewBookingDelete`). Online only.
 *
 * [ask] reads the booking from the server and gives the rulebook's warning; [remove] writes once the reviewer agrees, in one
 * transaction: the sheet and the booking are read fresh, a booking that changed since it was shown is left alone, and the
 * change is recorded on the sheet in the same commit (`reviewerBookingEdits.{key}`), so the sheet stays with the reviewer.
 * After a delete the booker and the job's managers are told ([BookingCancelledNotices], RULEBOOK §13).
 */
class ManagerBookingRemover(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val context: ReplaySessionContext,
    private val scope: CoroutineScope,
    private val cancelled: BookingCancelledNotices = BookingCancelledNotices.None,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val saving = AtomicBoolean(false)

    private sealed interface Step {
        /** [recorded]: the sheet holds the change, so it stays with the reviewer. */
        data class Written(val recorded: Boolean) : Step
        data object SheetGone : Step
        data object BookingGone : Step
        data object NotNow : Step
    }

    private class Runs {
        @Volatile var sent = 0
        @Volatile var last: Step.Written? = null
        @Volatile var found: Step.Written? = null
    }

    private suspend fun notAllowed(request: ManagerSheetRequest): ManagerSaveOutcome? = when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
        is ActionGate.Disabled -> ManagerSaveOutcome.Offline(g.message)
        ActionGate.RulesUnavailable -> ManagerSaveOutcome.RulesUnavailable
        ActionGate.Enabled -> ManagerSaveOutcome.NotNow.takeIf { !request.who.reviewer || request.inputs.person.text("id") != request.personId }
    }

    // MARK: - Asking

    suspend fun ask(session: Session, request: ManagerSheetRequest, line: ManagerLabourLine): BookingRemovalAsked {
        fun no(outcome: ManagerSaveOutcome) = BookingRemovalAsked.No(outcome)
        val unavailable = no(ManagerSaveOutcome.RulesUnavailable)
        notAllowed(request)?.let { return no(it) }
        val lines = when (val read = engine.reviewLines(request, session.timeZone)) {
            is ReviewLinesRead.Not -> return no(read.outcome)
            is ReviewLinesRead.Ready -> read.lines
        }
        val row = lines.line(line.id) ?: return no(ManagerSaveOutcome.NotNow)
        val booking = (engine.timesheetLineBooking(row) ?: return unavailable).value ?: return no(ManagerSaveOutcome.NotNow)
        val stored = when (val read = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { read(path(session, booking)) }) {
            is TransactionResult.Committed -> read.value ?: return no(refused(MISSING) ?: return unavailable)
            is TransactionResult.Failed -> return no(failed(read) ?: return unavailable)
            else -> return unavailable
        }
        val day = engine.englishDayKeyText(line.dayKey, "shortWeekdayDayShortMonth") ?: return unavailable
        val summary = listOf(day, line.title, line.times).filter(String::isNotBlank).joinToString(" · ")
        val overtime = row.flag("isOvertimeLine") == true
        if (overtime) {
            when (val strike = engine.timesheetReviewOvertimeStrike(booking, stored, line.dayKey, request.inputs.organization, session.timeZone, summary) ?: return unavailable) {
                is OvertimeStrike.Trim -> return BookingRemovalAsked.Ask(BookingRemoval(line.id, strike.warning, booking, stored, strike))
                is OvertimeStrike.Refused -> return no(ManagerSaveOutcome.Refused(strike.message))
                OvertimeStrike.Delete -> Unit
            }
        }
        val warning = engine.timesheetReviewDeleteBookingWarning(summary, overtime, mayRebook(session, booking, stored)) ?: return unavailable
        return BookingRemovalAsked.Ask(BookingRemoval(line.id, warning, booking, stored, trim = null))
    }

    /** `canWriteBooking` for the booking (iOS `reviewViewerCanRebook`). Null when it is not known: no note is shown on a guess. */
    private suspend fun mayRebook(session: Session, booking: ReviewedBooking, stored: JsonObject): Boolean? {
        val access = context.current(session.organizationId, session.uid)?.bookingAccess() ?: return null
        val documents = listOf(StoredDocument(booking.id, stored))
        val row = (if (booking.collection == BookingCollection.MANAGER_SCHEDULE) engine.parseManagerSiteBookings(documents, session.timeZone)
            else engine.parseBookings(documents, session.timeZone))?.singleOrNull() ?: return null
        val asked = bookingPermissionRef(booking.collection, row)
        val jobId = (engine.bookingJobId(asked) ?: return null).value?.trim().orEmpty()
        val job = if (jobId.isEmpty()) null else access.jobs.firstOrNull { it.text("id")?.trim().equals(jobId, ignoreCase = true) }
        return engine.canWriteBooking(access.viewer, asked, job, access.managers)
    }

    // MARK: - Removing

    /** Saves [removal] once the reviewer agreed to its warning. */
    suspend fun remove(session: Session, request: ManagerSheetRequest, removal: BookingRemoval): ManagerSaveOutcome {
        if (!saving.compareAndSet(false, true)) return ManagerSaveOutcome.Busy
        return scope.async {
            try {
                removeOnce(session, request, removal)
            } finally {
                saving.set(false)
            }
        }.await()
    }

    private suspend fun removeOnce(session: Session, request: ManagerSheetRequest, removal: BookingRemoval): ManagerSaveOutcome {
        val unavailable = ManagerSaveOutcome.RulesUnavailable
        notAllowed(request)?.let { return it }
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return unavailable
        val updated = engine.textConstant("TIMESHEET_REVIEW_BOOKING_UPDATED_MESSAGE") ?: return unavailable
        val notRecorded = engine.textConstant("TIMESHEET_REVIEW_BOOKING_NOT_RECORDED_MESSAGE") ?: return unavailable
        val lines = when (val read = engine.reviewLines(request, session.timeZone)) {
            is ReviewLinesRead.Not -> return read.outcome
            is ReviewLinesRead.Ready -> read.lines
        }
        val row = lines.line(removal.lineId) ?: return ManagerSaveOutcome.NotNow
        val at = nowMs()
        val runs = Runs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { run(session, request, removal, lines, row, at, runs) }
        fun written(step: Step.Written): ManagerSaveOutcome {
            if (removal.trim == null) cancelled.bookingCancelled(
                CancelledBooking(session.organizationId, session.uid, removal.booking.collection, removal.booking.id, removal.stored, session.timeZone),
            )
            return ManagerSaveOutcome.BookingChanged(if (step.recorded) updated else notRecorded)
        }
        if (result is TransactionResult.Committed) return when (val step = result.value) {
            is Step.Written -> written(step)
            Step.SheetGone -> ManagerSaveOutcome.Gone(gone)
            Step.BookingGone -> refused(MISSING) ?: unavailable
            Step.NotNow -> ManagerSaveOutcome.NotNow
        }
        runs.found?.let { return written(it) }
        val failure = result as? TransactionResult.Failed
        return when {
            // Sent once and turned down, or never sent: nothing was written.
            runs.sent > 1 || runs.sent == 1 && failure?.code !in ManagerTimesheetSaver.REFUSED -> ManagerSaveOutcome.Unconfirmed
            failure == null -> unavailable
            else -> failed(failure) ?: unavailable
        }
    }

    private suspend fun TransactionWriter.run(
        session: Session, request: ManagerSheetRequest, removal: BookingRemoval, lines: ReviewLines, line: JsonObject, at: Long, runs: Runs,
    ): Step {
        val booking = removal.booking
        val trim = removal.trim
        val sheetPath = "organizations/${session.organizationId}/settings/${request.documentId}"
        val stored = read(sheetPath) ?: return Step.SheetGone
        val live = read(path(session, booking))
        if (live != removal.stored) {
            val earlier = runs.last
            // Firestore ran this press again after its first commit's answer was lost, and that commit was saved.
            if (earlier != null && isOurs(live, trim, session.uid)) return earlier.also { runs.found = it }
            return if (live == null) Step.BookingGone else Step.NotNow
        }
        val sheet = engine.timesheetLoadedSheet(stored, request.documentId, session.timeZone, request.ownerUserIds, at) ?: noAnswer()
        val change = engine.signedTimesheetChangeForPeriod(ManagerSheetBuilder.changeInput(lines.input, sheet, request.who.subjectSelfSigned)) ?: noAnswer()
        if (!(engine.reviewStanding(stored, change, request.who) ?: noAnswer()).canReview) return Step.NotNow
        if (!(engine.timesheetLabourLineReviewActions(stored, listOf(line)) ?: noAnswer()).single().removeBooking) return Step.NotNow
        val record = (engine.reviewerBookingEditRecord(stored, booking, live, trim?.set, trim?.remove.orEmpty(), session.uid, session.timeZone) ?: noAnswer()).value
        if (trim != null) {
            if (trim.set.isEmpty() && trim.remove.isEmpty()) return Step.NotNow
            update(path(session, booking), RulebookWrite(trim.set, trim.remove), withMetadata = true)
        } else {
            val tombstone = (engine.timesheetReviewBookingTombstone(booking, session.uid) ?: noAnswer()).value ?: return Step.NotNow
            val tombstonePath = engine.bookingTombstonePath(session.organizationId, booking.id)?.value ?: noAnswer()
            delete(path(session, booking))
            create(tombstonePath, tombstone, withMetadata = false, serverTimeFields = listOf(BookingReplay.TOMBSTONE_DELETED_AT))
        }
        if (record != null) {
            // `before` holds the booking's stored values: its times are written as times again.
            val (value, tokens) = StoredRows.tokenized(record.value) { seconds, nanos -> timestamp(seconds, nanos) }
            val dated = JsonObject((value as? JsonObject ?: noAnswer()) + ("editedAt" to JsonPrimitive(EDITED_AT)))
            update(
                sheetPath, RulebookWrite(JsonObject(mapOf("$REVIEWER_BOOKING_EDITS.${record.key}" to dated))), withMetadata = true,
                tokens = tokens + (EDITED_AT to serverTime),
            )
        }
        runs.sent++
        return Step.Written(recorded = record != null).also { runs.last = it }
    }

    /** [live] is the booking as this press leaves it. */
    private fun isOurs(live: JsonObject?, trim: OvertimeStrike.Trim?, uid: String): Boolean =
        if (trim == null || live == null) trim == null && live == null
        else live.text("updatedBy") == uid && trim.set.all { (key, value) -> live[key] == value } && trim.remove.none(live::containsKey)

    /** What a failure is told as: refused by the security rules, gone, no signal, or Firestore's own words. */
    private suspend fun failed(failure: TransactionResult.Failed): ManagerSaveOutcome? = when (failure.code) {
        "permission-denied" -> refused("TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE")
        "not-found" -> refused(MISSING)
        "unavailable" -> engine.offlineOnlineOnlyMessage()?.let(ManagerSaveOutcome::Offline)
        else -> ManagerSaveOutcome.Failed(failure.message)
    }

    private suspend fun refused(constant: String): ManagerSaveOutcome? = engine.textConstant(constant)?.let(ManagerSaveOutcome::Refused)

    private fun path(session: Session, booking: ReviewedBooking) = "organizations/${session.organizationId}/${booking.collection}/${booking.id}"

    private companion object {
        const val MISSING = "TIMESHEET_REVIEW_BOOKING_MISSING_MESSAGE"
        const val EDITED_AT = "\u0000pp-review-edited-at"
    }
}
