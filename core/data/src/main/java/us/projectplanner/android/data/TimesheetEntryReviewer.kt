package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.isTimesheetAwaitingSignOff
import us.projectplanner.android.rulebook.isTimesheetExported
import us.projectplanner.android.rulebook.isTimesheetFullySigned
import us.projectplanner.android.rulebook.isTimesheetManagerSigned
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseTimesheetStatusFields
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetLineReviewActionsAllowed
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetSavePlan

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

    /** The sheet already said so: nothing was written. */
    data object AlreadySaved : EntryReviewOutcome

    /** Offline: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE` (`approvals.timesheet_signing` is online only). Nothing written. */
    data class Offline(val message: String) : EntryReviewOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : EntryReviewOutcome

    /** The sheet or the entry is gone: [message] is `EDIT_OF_MISSING_DOCUMENT_MESSAGE`. Nothing written. */
    data class Gone(val message: String) : EntryReviewOutcome

    /** The sheet changed after the page showed it: `timesheetSavePlan`'s words ([ManagerSaveOutcome.Changed]). Nothing written. */
    data class Changed(val message: String) : EntryReviewOutcome

    /** The sheet changed meanwhile (signed off, exported, signature removed): no decision may be made now. Nothing written. */
    data object NoLongerDecidable : EntryReviewOutcome

    /** The server refused it or it could not be sent; [message] is Firestore's. */
    data class Failed(val message: String) : EntryReviewOutcome
}

/**
 * The sheet a reviewer decides on where its labour cannot be shown ([SheetDetail.manager] null): no bookings, so no signed
 * copy is made here. The twin of [ManagerSheetRequest]; the stored sheet is read fresh by the savers.
 */
data class EntryReviewRequest(
    val documentId: String,
    /** The person whose sheet it is (their users id). */
    val personId: String,
    /** Every id the person goes by (`personIdSet`). */
    val ownerUserIds: List<String>,
    /** The pay run, organisation days (`resolveTimesheetPeriod`): the plan's `period`. */
    val startDayKey: String,
    val endDayKey: String,
    val who: SheetReviewer,
    /** The sheet as the page showed it (`timesheetLoadedSheet`): see [ManagerSheetRequest.shown]. */
    val shown: JsonObject,
    /** See [ManagerSheetRequest.readAtMs]. */
    val readAtMs: Long? = null,
)

/** The row [entryId] of [list] on this sheet (`timesheetLoadedSheet`), or null. */
internal fun JsonObject.entryRow(list: String, entryId: String): JsonObject? =
    (this[list] as? JsonArray)?.firstNotNullOfOrNull { raw -> (raw as? JsonObject)?.takeIf { it.text("id") == entryId } }

/** This sheet with [decision] on its row [entryId] of [list], and no revised amount; null when it has no such row. */
internal fun JsonObject.decided(list: String, entryId: String, decision: String): JsonObject? {
    if (entryRow(list, entryId) == null) return null
    return JsonObject(this + (list to JsonArray((this[list] as JsonArray).map { raw ->
        val row = raw as? JsonObject
        if (row?.text("id") != entryId) raw
        else JsonObject(row + mapOf("managerDecision" to JsonPrimitive(decision), "managerRevisedAmount" to JsonNull))
    })))
}

/** What [writeEntryReview] did. */
internal sealed interface EntryReviewWrite {
    /** What `timesheetSavePlan` said, for its `notSaved` ([TimesheetNotSaved]); null when it refused. */
    val plan: JsonObject?

    data class Written(override val plan: JsonObject) : EntryReviewWrite

    /** The sheet already said so. */
    data class Unchanged(override val plan: JsonObject) : EntryReviewWrite

    /** The plan refused it: the sheet changed after the page showed it. */
    data class Changed(val message: String) : EntryReviewWrite {
        override val plan: JsonObject? get() = null
    }
}

/**
 * Writes [next], the page's sheet ([EntryReviewRequest.shown]) with one decision or amount on it, over [stored] as
 * `timesheetSavePlan` says ([SavePlanWrite], `writeMetadataFields(uid, 'android')`): what another device stored since stays.
 */
internal suspend fun TransactionWriter.writeEntryReview(
    engine: RulebookEngine, session: Session, request: EntryReviewRequest, path: String, stored: JsonObject, next: JsonObject, at: Long,
    /** [TimesheetNotSaved.shown]. */
    notSavedShown: Map<String, JsonElement>,
): EntryReviewWrite {
    val plan = engine.timesheetSavePlan(JsonObject(mapOf(
        "stored" to stored,
        "loaded" to request.shown,
        "next" to next,
        "writerUserId" to JsonPrimitive(session.uid),
        "writerIsReviewer" to JsonPrimitive(request.who.reviewer),
        "subjectHasLineManager" to JsonPrimitive(!request.who.subjectSelfSigned),
        "organizationId" to JsonPrimitive(session.organizationId),
        "userId" to JsonPrimitive(request.personId),
        "documentId" to JsonPrimitive(request.documentId),
        "ownerUserIds" to JsonArray(request.ownerUserIds.map(::JsonPrimitive)),
        "timeZone" to JsonPrimitive(session.timeZone),
        "period" to JsonObject(mapOf("startDayKey" to JsonPrimitive(request.startDayKey), "endDayKey" to JsonPrimitive(request.endDayKey))),
        "nowMs" to JsonPrimitive(at),
        "makingChanges" to JsonPrimitive(false),
    ) + notSavedShown)) ?: noAnswer()
    when (plan.text("action")) {
        "update" -> Unit
        "none" -> return EntryReviewWrite.Unchanged(plan)
        "refused" -> return EntryReviewWrite.Changed(plan.text("refusal") ?: noAnswer())
        // A stored sheet is never created again; any other answer is not one this save can write.
        else -> noAnswer()
    }
    val write = SavePlanWrite.from(plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
    val metadata = (plan["withWriteMetadata"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
    update(path, write.write, withMetadata = metadata, tokens = write.tokens, serverTimeFields = write.serverTimeFields)
    return EntryReviewWrite.Written(plan)
}

/**
 * A line manager's ✓ (approve) or ✕ (decline) on one price work or expense entry of someone's timesheet, on a page without
 * its labour (parity A67; iOS `OperativeTimesheetReviewView.updateExpenseDecision` / `updatePriceWorkDecision`, saved by
 * `TimesheetDraftStore.saveToCloud` as the reviewer). One Firestore transaction on `settings/{documentId}`:
 *
 * 1. the sheet is read fresh (`timesheetLoadedSheet`) and [timesheetEntriesDecidable] asked again (nothing is written once
 *    it is signed off or exported elsewhere); an entry that has gone meanwhile is [EntryReviewOutcome.Gone];
 * 2. the decision is put on the sheet as the page showed it, with no revised amount;
 * 3. `timesheetSavePlan` says what is written ([writeEntryReview]): the reviews that changed (`extraEntryReviews.{id}`) and
 *    the decision inside the entry. An entry another device added, changed or deleted since stays as it is there.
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
    /** What a save could not keep, for the page to show until it is closed. */
    private val notSaved: TimesheetNotSaved = TimesheetNotSaved(engine),
) {
    private sealed interface Step {
        data class Done(val write: EntryReviewWrite) : Step
        data object Gone : Step
        data object NotNow : Step
    }

    suspend fun decide(session: Session, request: EntryReviewRequest, kind: String, entryId: String, decision: String): EntryReviewOutcome {
        when (val g = gate.gate(ACTION, online.value)) {
            is ActionGate.Disabled -> return EntryReviewOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return EntryReviewOutcome.RulesUnavailable
            ActionGate.Enabled -> Unit
        }
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return EntryReviewOutcome.RulesUnavailable
        val path = "organizations/${session.organizationId}/settings/${request.documentId}"
        val list = TimesheetEntryKinds.field(kind)
        val at = nowMs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction Step.Gone
            if (!(engine.timesheetEntriesDecidable(stored, request.who) ?: noAnswer())) return@transaction Step.NotNow
            val sheet = engine.timesheetLoadedSheet(stored, request.documentId, session.timeZone, request.ownerUserIds, at) ?: noAnswer()
            if (sheet.entryRow(list, entryId) == null) return@transaction Step.Gone
            val next = request.shown.decided(list, entryId, decision) ?: noAnswer()
            Step.Done(writeEntryReview(engine, session, request, path, stored, next, at, notSaved.shown(session, request.documentId)))
        }
        return when (result) {
            is TransactionResult.Committed -> when (val step = result.value) {
                is Step.Done -> when (val write = step.write.also { notSaved.saved(session, request.documentId, it.plan) }) {
                    is EntryReviewWrite.Written -> EntryReviewOutcome.Saved
                    is EntryReviewWrite.Unchanged -> EntryReviewOutcome.AlreadySaved
                    is EntryReviewWrite.Changed -> EntryReviewOutcome.Changed(write.message)
                }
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
