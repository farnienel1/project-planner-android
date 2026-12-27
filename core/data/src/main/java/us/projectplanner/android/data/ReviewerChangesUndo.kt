package us.projectplanner.android.data

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.REVIEWER_BOOKING_EDITS
import us.projectplanner.android.rulebook.ReviewedBooking
import us.projectplanner.android.rulebook.ReviewerSessionRecord
import us.projectplanner.android.rulebook.ReviewerUndoAction
import us.projectplanner.android.rulebook.ReviewerUndoBooking
import us.projectplanner.android.rulebook.ReviewerUndoEntry
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetReviewerRestoredRecords
import us.projectplanner.android.rulebook.timesheetReviewerSessionRecords
import us.projectplanner.android.rulebook.timesheetReviewerUndoPlan

/** What putting a reviewer's changes back came to. */
sealed interface ReviewerUndoOutcome {
    /** [refused]: why each booking that could not be put back was left as it is, in the rulebook's words. */
    data class Done(val refused: List<String>) : ReviewerUndoOutcome

    /** It stopped: what was put back before stays so, and the rest can be tried again. */
    data class Stopped(val outcome: ManagerSaveOutcome) : ReviewerUndoOutcome
}

/**
 * "Cancel changes" (parity A67, RULEBOOK §8 1.90.0; web `lib/timesheets/timesheetReviewerUndoWrite.ts`, iOS
 * `cancelReviewerChanges`): what a reviewer changed on a sheet since it was signed off goes back to how it was. The plan is the
 * rulebook's (`timesheetReviewerUndoPlan`), asked again inside each transaction from the sheet, the booking and its tombstone
 * read fresh, so a change made meanwhile is never overwritten and two presses never make a booking twice:
 *
 * - a changed booking gets its old hours back, and its record leaves the sheet, in one commit;
 * - a removed booking is made again under a new id (the old one stays deleted, RULEBOOK §2), with the two records that keep the
 *   sheet from reading as changed (`timesheetReviewerRestoredRecords`). Somebody who may not book the job is refused it;
 * - the decisions on price work and expenses go back in one last commit, in the reviews and on the entries themselves (1.173.0,
 *   P785): an entry's own lower decision wins, so one that kept its decline would still pay £0.
 *
 * Online only.
 */
class ReviewerChangesUndo(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    /** A new booking's id, as [BookingEditor] makes one. */
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val running = AtomicBoolean(false)

    private sealed interface Step {
        /** Put back now, or by somebody else since. */
        data object Done : Step
        data class Refused(val message: String) : Step
    }

    /** Puts every change back, then tells the reviewer: [ManagerSaveOutcome.BookingChanged]. */
    suspend fun cancel(session: Session, request: ManagerSheetRequest): ManagerSaveOutcome {
        val done = engine.textConstant("TIMESHEET_REVIEWER_CANCEL_CHANGES_DONE_MESSAGE") ?: return ManagerSaveOutcome.RulesUnavailable
        return when (val undone = undo(session, request)) {
            is ReviewerUndoOutcome.Stopped -> undone.outcome
            is ReviewerUndoOutcome.Done -> ManagerSaveOutcome.BookingChanged((listOf(done) + undone.refused).joinToString(" "), complete = undone.refused.isEmpty())
        }
    }

    suspend fun undo(session: Session, request: ManagerSheetRequest): ReviewerUndoOutcome {
        fun stopped(outcome: ManagerSaveOutcome) = ReviewerUndoOutcome.Stopped(outcome)
        when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
            is ActionGate.Disabled -> return stopped(ManagerSaveOutcome.Offline(g.message))
            ActionGate.RulesUnavailable -> return stopped(ManagerSaveOutcome.RulesUnavailable)
            ActionGate.Enabled -> Unit
        }
        if (!request.who.reviewer) return stopped(ManagerSaveOutcome.NotNow)
        if (!running.compareAndSet(false, true)) return stopped(ManagerSaveOutcome.Busy)
        return scope.async {
            try {
                undoAll(session, "organizations/${session.organizationId}/settings/${request.documentId}")
            } finally {
                running.set(false)
            }
        }.await()
    }

    private suspend fun undoAll(session: Session, sheetPath: String): ReviewerUndoOutcome {
        val unavailable = ReviewerUndoOutcome.Stopped(ManagerSaveOutcome.RulesUnavailable)
        val notAllowed = engine.textConstant("TIMESHEET_REVIEWER_UNDO_NOT_ALLOWED_MESSAGE") ?: return unavailable
        val notChanged = engine.textConstant("TIMESHEET_REVIEW_BOOKING_REFUSED_MESSAGE") ?: return unavailable
        val read = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { read(sheetPath) }
        val sheet = when (read) {
            is TransactionResult.Committed -> read.value ?: return ReviewerUndoOutcome.Stopped(ManagerSaveOutcome.Gone(engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return unavailable))
            is TransactionResult.Failed -> return failed(read)
            else -> return unavailable
        }
        val refused = mutableListOf<String>()
        val records = engine.timesheetReviewerSessionRecords(sheet) ?: return unavailable
        for (record in records) {
            if (!record.booking || record.bookingId.isEmpty()) continue
            val id = newId()
            val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { undoBooking(session, sheetPath, record, id, notAllowed) }
            when {
                result is TransactionResult.Committed -> (result.value as? Step.Refused)?.let { refused += it.message }
                // The rules turned it down: never tried another way.
                result is TransactionResult.Failed && result.code == "permission-denied" -> refused += if (record.deleted) notAllowed else notChanged
                result is TransactionResult.Failed -> return failed(result)
                else -> return unavailable
            }
        }
        return when (val last = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { undoDecisions(session, sheetPath) }) {
            is TransactionResult.Committed -> ReviewerUndoOutcome.Done(refused)
            is TransactionResult.Failed -> failed(last)
            else -> unavailable
        }
    }

    private suspend fun TransactionWriter.undoBooking(session: Session, sheetPath: String, record: ReviewerSessionRecord, id: String, notAllowed: String): Step {
        fun path(collection: String, id: String) = "organizations/${session.organizationId}/$collection/$id"
        val booking = ReviewedBooking(record.collection, record.bookingId)
        val sheet = read(sheetPath) ?: return Step.Done
        val live = read(path(booking.collection, booking.id))
        val tombstoned = read(engine.bookingTombstonePath(session.organizationId, booking.id)?.value ?: noAnswer()) != null
        val plan = engine.timesheetReviewerUndoPlan(sheet, listOf(ReviewerUndoBooking(booking, live, tombstoned)), session.timeZone) ?: noAnswer()
        // Not in the plan any more: put back elsewhere, or signed off again since.
        return when (val action = plan.actions.firstOrNull { it.key == record.key } ?: return Step.Done) {
            is ReviewerUndoAction.Refuse -> Step.Refused(action.message)
            is ReviewerUndoAction.Restore -> {
                val (set, tokens) = StoredRows.tokenized(action.set) { seconds, nanos -> timestamp(seconds, nanos) }
                update(path(booking.collection, booking.id), RulebookWrite(set as JsonObject, action.remove), withMetadata = true, tokens = tokens)
                update(sheetPath, RulebookWrite(JsonObject(emptyMap()), listOf("$REVIEWER_BOOKING_EDITS.${action.key}")), withMetadata = true)
                Step.Done
            }
            is ReviewerUndoAction.Recreate -> {
                val created = JsonObject(action.data + ("id" to JsonPrimitive(id)))
                val old = (sheet[REVIEWER_BOOKING_EDITS] as? JsonObject)?.get(action.key) as? JsonObject ?: JsonObject(emptyMap())
                val (before, after) = (engine.timesheetReviewerRestoredRecords(sheet, action.key, old, booking.collection, id, created, session.uid, session.timeZone) ?: noAnswer()).value
                    ?: return Step.Refused(notAllowed)
                createAgain(path(booking.collection, id), created, serverTimeFields = listOf("createdAt"))
                val (rows, tokens) = StoredRows.tokenized(JsonObject(mapOf(
                    "$REVIEWER_BOOKING_EDITS.${before.key}" to before.value,
                    "$REVIEWER_BOOKING_EDITS.${after.key}" to JsonObject(after.value + ("editedAt" to JsonPrimitive(EDITED_AT))),
                ))) { seconds, nanos -> timestamp(seconds, nanos) }
                update(sheetPath, RulebookWrite(rows as JsonObject), withMetadata = true, tokens = tokens + (EDITED_AT to serverTime))
                Step.Done
            }
        }
    }

    /** The decisions on price work and expenses, where the reviews and where the entries keep them, and the records of them, from the sheet read again. */
    private suspend fun TransactionWriter.undoDecisions(session: Session, sheetPath: String) {
        val sheet = read(sheetPath) ?: return
        val plan = engine.timesheetReviewerUndoPlan(sheet, emptyList(), session.timeZone) ?: noAnswer()
        // A booking's record stays while its booking could not be put back.
        val records = plan.removeRecordKeys.filter { key -> plan.actions.none { it.key == key } }.map { "$REVIEWER_BOOKING_EDITS.$it" }
        val fields = JsonObject(plan.reviewSet + (putBack(sheet, plan.entries) ?: noAnswer()))
        if (fields.isEmpty() && plan.reviewRemove.isEmpty() && records.isEmpty()) return
        val (set, tokens) = StoredRows.tokenized(fields) { seconds, nanos -> timestamp(seconds, nanos) }
        update(sheetPath, RulebookWrite(set as JsonObject, plan.reviewRemove + records), withMetadata = true, tokens = tokens)
    }

    /** The lists [entries] name, as the [sheet] stores them, with only those entries' own decisions replaced; null when one names no stored entry. */
    private fun putBack(sheet: JsonObject, entries: List<ReviewerUndoEntry>): Map<String, JsonArray>? = entries.groupBy { it.list }.mapValues { (list, back) ->
        val rows = (sheet[list] as? JsonArray ?: return null).toMutableList()
        for (entry in back) rows[entry.index] = JsonObject((rows.getOrNull(entry.index) as? JsonObject ?: return null) + entry.set)
        JsonArray(rows)
    }

    private suspend fun failed(failure: TransactionResult.Failed): ReviewerUndoOutcome = ReviewerUndoOutcome.Stopped(
        when (failure.code) {
            "unavailable" -> engine.offlineOnlineOnlyMessage()?.let(ManagerSaveOutcome::Offline) ?: ManagerSaveOutcome.RulesUnavailable
            else -> ManagerSaveOutcome.Failed(engine.failureWords(NotSaved.TIMESHEET_UNDO, failure))
        },
    )

    private companion object {
        const val EDITED_AT = "\u0000pp-review-edited-at"
    }
}
