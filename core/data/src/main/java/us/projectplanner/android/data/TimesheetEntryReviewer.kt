package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.isTimesheetAwaitingSignOff
import us.projectplanner.android.rulebook.isTimesheetExported
import us.projectplanner.android.rulebook.isTimesheetFullySigned
import us.projectplanner.android.rulebook.isTimesheetManagerSigned
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseTimesheetEntries
import us.projectplanner.android.rulebook.parseTimesheetEntryReviews
import us.projectplanner.android.rulebook.parseTimesheetStatusFields
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetEntryId
import us.projectplanner.android.rulebook.timesheetEntryReviewWriteFields
import us.projectplanner.android.rulebook.timesheetLineReviewActionsAllowed

/** The entry kinds as the rulebook names them (`timesheetEntryId`, `timesheetEntryFingerprint`). */
object TimesheetEntryKinds {
    const val PRICE_WORK = "priceWork"
    const val EXPENSE = "expense"

    /** The sheet field a kind's rows are stored in (`priceWorkEntries`, `expenseEntries`). */
    fun field(kind: String): String = if (kind == PRICE_WORK) "priceWorkEntries" else "expenseEntries"
}

/** The two decisions a reviewer's ✓ and ✕ write (`TimesheetEntryDecision`). ⚙ (a new amount) is [TimesheetEntryAmountEditor]. */
object TimesheetEntryDecisions {
    const val APPROVED = "approved"
    const val DECLINED = "declined"
}

/**
 * Who opens a sheet, worked out once per page from the rulebook: [reviewer] is `timesheetWriterIsReviewer` (the subject's
 * line manager or an admin, never the subject under any id), [subjectSelfSigned] is `timesheetSelfSigned(subject)`.
 */
data class SheetReviewer(val reviewer: Boolean, val subjectSelfSigned: Boolean)

/**
 * Whether the reviewer may approve or decline the price work and expenses of [sheet] now. iOS `canManagerReview`
 * (`InvoicingView.swift` :6713), every part a rulebook answer: a reviewer ([SheetReviewer.reviewer]), the sheet not
 * exported (`isTimesheetExported`, `timesheetLineReviewActionsAllowed`), a subject who needs a counter-signature
 * (`timesheetSelfSigned` false), no manager signature yet (`isTimesheetManagerSigned`) and the person's signature on it
 * (iOS `operativeHasSigned`: `isTimesheetFullySigned(fields, false)` or `isTimesheetAwaitingSignOff(fields, true)`).
 *
 * Not here (known issue #152): iOS's second way in, a signed-off sheet reopened by a booking change
 * (`signedTimesheetBookingChanges`), and its block while the person must sign changed bookings again. Both need the
 * sheet's live labour lines, which only Swift and web build today (proposal P232). Null: no rulebook answer.
 */
suspend fun RulebookEngine.timesheetEntriesDecidable(sheet: JsonObject, who: SheetReviewer): Boolean? {
    // Until P232 Android cannot tell whether the person must sign changed bookings again (iOS `canManagerReview`
    // refuses while `bookingChange.waitingForPerson`, RULEBOOK §8 1.47.0), so it never guesses yes: no ✓ / ✕ on a
    // sheet that carries a signed-bookings record ([hasSignedBookingsRecord]).
    if (hasSignedBookingsRecord(sheet)) return if (timesheetEntriesOpenToReview(sheet, who) == null) null else false
    return timesheetEntriesOpenToReview(sheet, who)
}

/**
 * [timesheetEntriesDecidable] without the signed-bookings hold: the sheet is otherwise open to the reviewer's ✓ / ✕.
 * Review Timesheet uses it to say why ✓ / ✕ are held back on such a sheet. Null: no rulebook answer.
 */
suspend fun RulebookEngine.timesheetEntriesOpenToReview(sheet: JsonObject, who: SheetReviewer): Boolean? {
    if (!who.reviewer || who.subjectSelfSigned) return false
    val fields = parseTimesheetStatusFields(sheet) ?: return null
    if (isTimesheetExported(fields) ?: return null) return false
    if (!(timesheetLineReviewActionsAllowed(sheet) ?: return null)) return false
    if (isTimesheetManagerSigned(fields) ?: return null) return false
    val signedAlone = isTimesheetFullySigned(fields, false) ?: return null
    val waitingForManager = isTimesheetAwaitingSignOff(fields, true) ?: return null
    return signedAlone || waitingForManager
}

/**
 * Whether [sheet] stores the person's signed-bookings record (`operativeSignedBookings`, RULEBOOK §8 1.47.0). Not a
 * rule: it only says the rulebook's booking-change check (`signedTimesheetBookingChanges`, which needs the week's live
 * bookings and labour lines, P232) would be needed before a decision, so Android holds ✓ / ✕ back (known issue #152).
 */
fun hasSignedBookingsRecord(sheet: JsonObject): Boolean = (sheet["operativeSignedBookings"] as? JsonArray)?.isNotEmpty() == true

/** What a reviewer's ✓ / ✕ came to. The screen words each one. */
sealed interface EntryReviewOutcome {
    data object Saved : EntryReviewOutcome

    /** Offline: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE` (`approvals.timesheet_signing` is online only). Nothing written. */
    data class Offline(val message: String) : EntryReviewOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : EntryReviewOutcome

    /** The sheet or the entry is gone: [message] is `EDIT_OF_MISSING_DOCUMENT_MESSAGE`. Nothing written. */
    data class Gone(val message: String) : EntryReviewOutcome

    /** The sheet changed meanwhile (signed off, exported, signature removed): no decision may be made now. Nothing written. */
    data object NoLongerDecidable : EntryReviewOutcome

    /** The server refused it or it could not be sent; [message] is Firestore's. */
    data class Failed(val message: String) : EntryReviewOutcome
}

/**
 * A line manager's ✓ (approve) or ✕ (decline) on one price work or expense entry of someone's timesheet (parity A67;
 * iOS `OperativeTimesheetReviewView.updateExpenseDecision` / `updatePriceWorkDecision`, saved by
 * `TimesheetDraftStore.saveToCloud` as the reviewer). One Firestore transaction on `settings/{documentId}`:
 *
 * 1. the sheet is read fresh and [timesheetEntriesDecidable] asked again (nothing is written once it is signed off or
 *    exported elsewhere);
 * 2. every entry as `parseTimesheetEntries` reads it, the chosen one with the new decision and no revised amount, goes to
 *    `timesheetEntryReviewWriteFields` with the parsed stored reviews (`parseTimesheetEntryReviews`): its dotted
 *    `extraEntryReviews.{id}` fields are written (only the changed ones);
 * 3. the entry's inline `managerDecision` / `managerRevisedAmount` in the stored array is set too, as iOS writes the
 *    arrays (RULEBOOK §8: "still written for older builds"; an inline decision counts when it pays less, so without it a
 *    ✓ after an older ✕ would not take). The array is the stored one with only that entry's two fields changed, found by
 *    `timesheetEntryId`; every other row, and every stored instant ([StoredRows]), is written back as it was read;
 * 4. with `writeMetadataFields(uid, 'android')` and the server `updatedAt` ([FirestoreWriter.transaction]).
 *
 * Online only: `offlineAvailability("approvals.timesheet_signing")` (iOS queues the reviewer's save offline: known issue
 * #152). The signed snapshot is never touched: a decision before the counter-signature has none to change.
 */
class TimesheetEntryReviewer(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private sealed interface Step {
        data object Written : Step
        data object Gone : Step
        data object NotNow : Step
    }

    suspend fun decide(session: Session, documentId: String, who: SheetReviewer, kind: String, entryId: String, decision: String): EntryReviewOutcome {
        when (val g = gate.gate(ACTION, online.value)) {
            is ActionGate.Disabled -> return EntryReviewOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return EntryReviewOutcome.RulesUnavailable
            ActionGate.Enabled -> Unit
        }
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return EntryReviewOutcome.RulesUnavailable
        val path = "organizations/${session.organizationId}/settings/$documentId"
        val field = TimesheetEntryKinds.field(kind)
        val reviewedAt = nowMs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val sheet = read(path) ?: return@transaction Step.Gone
            if (!(engine.timesheetEntriesDecidable(sheet, who) ?: noAnswer())) return@transaction Step.NotNow
            val parsed = engine.parseTimesheetEntries(documentId, sheet, session.timeZone, session.organizationId) ?: noAnswer()
            // iOS passes the expenses first, then the price work (`saveToCloud` `signedRows`).
            val rows = listOf(TimesheetEntryKinds.EXPENSE to "expenseEntries", TimesheetEntryKinds.PRICE_WORK to "priceWorkEntries").flatMap { (rowKind, name) ->
                (parsed[name] as? JsonArray)?.map { (it as? JsonObject ?: noAnswer()) to rowKind } ?: noAnswer()
            }
            if (rows.none { (row, rowKind) -> rowKind == kind && row.text("id") == entryId }) return@transaction Step.Gone
            val entries = rows.map { (row, rowKind) ->
                val chosen = rowKind == kind && row.text("id") == entryId
                JsonObject(buildMap {
                    put("id", row["id"] ?: JsonNull)
                    put("amount", row["amount"] ?: JsonPrimitive(0))
                    put("managerDecision", if (chosen) JsonPrimitive(decision) else row["managerDecision"] ?: JsonNull)
                    put("managerRevisedAmount", if (chosen) JsonNull else row["managerRevisedAmount"] ?: JsonNull)
                    row.text("reviewFingerprint")?.takeIf(String::isNotEmpty)?.let { put("reviewFingerprint", JsonPrimitive(it)) }
                })
            }
            val stored = engine.parseTimesheetEntryReviews(sheet) ?: noAnswer()
            // Not exported: `timesheetEntriesDecidable` said so on this same read.
            val reviews = engine.timesheetEntryReviewWriteFields(sheet, stored, entries, session.uid, reviewedAt, exported = false, sheetDocId = documentId)
                ?: noAnswer()
            val storedRows = sheet[field] as? JsonArray ?: return@transaction Step.Gone
            var inlineChanged = false
            val inline = storedRows.mapIndexed { index, raw ->
                val row = raw as? JsonObject ?: return@mapIndexed raw
                val id = engine.timesheetEntryId(documentId, kind, index, row) ?: noAnswer()
                if (id != entryId) return@mapIndexed row
                // A row stored without an id gets the rulebook's id written on it (RULEBOOK §8; iOS keeps the id it
                // read and writes it back with the row).
                val changes = buildMap<String, JsonElement> {
                    if (row.text("id").isNullOrBlank()) put("id", JsonPrimitive(id))
                    if (row.text("managerDecision") != decision) put("managerDecision", JsonPrimitive(decision))
                    if (row["managerRevisedAmount"].let { it != null && it !is JsonNull }) put("managerRevisedAmount", JsonNull)
                }
                if (changes.isEmpty()) row else JsonObject(row + changes).also { inlineChanged = true }
            }
            // Nothing changes (the rulebook wrote no review field and the row already says so): nothing is written.
            if (reviews.isEmpty() && !inlineChanged) return@transaction Step.Written
            if (inlineChanged) {
                val (array, tokens) = StoredRows.tokenized(JsonArray(inline)) { seconds, nanos -> timestamp(seconds, nanos) }
                update(path, RulebookWrite(JsonObject(reviews + (field to array))), withMetadata = true, tokens = tokens)
            } else {
                update(path, RulebookWrite(reviews), withMetadata = true)
            }
            Step.Written
        }
        return when (result) {
            is TransactionResult.Committed -> when (result.value) {
                Step.Written -> EntryReviewOutcome.Saved
                Step.Gone -> EntryReviewOutcome.Gone(gone)
                Step.NotNow -> EntryReviewOutcome.NoLongerDecidable
            }
            TransactionResult.RulesUnavailable -> EntryReviewOutcome.RulesUnavailable
            TransactionResult.NotAllowed -> EntryReviewOutcome.RulesUnavailable
            // The server could not be reached mid-save: the rulebook's offline words, as before the save.
            is TransactionResult.Failed -> if (result.code == "unavailable") {
                engine.offlineOnlineOnlyMessage()?.let(EntryReviewOutcome::Offline) ?: EntryReviewOutcome.RulesUnavailable
            } else {
                EntryReviewOutcome.Failed(result.message)
            }
        }
    }

    companion object {
        /** The rulebook's offline action of timesheet approvals (`OFFLINE_ACTIONS`): online only. */
        const val ACTION = "approvals.timesheet_signing"
    }
}
