package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetReviewAmountEdit

/** What a reviewer's new amount came to. The screen words each one. */
sealed interface AmountEditOutcome {
    data object Saved : AmountEditOutcome

    /** The sheet already said so: nothing was written. */
    data object AlreadySaved : AmountEditOutcome

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (`approvals.timesheet_signing` is online only). Nothing written. */
    data class Offline(val message: String) : AmountEditOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : AmountEditOutcome

    /** The sheet or the entry is gone: `EDIT_OF_MISSING_DOCUMENT_MESSAGE`. Nothing written. */
    data class Gone(val message: String) : AmountEditOutcome

    /**
     * The rule refused it: [message] is the rule's own words (`TIMESHEET_AMOUNT_EDIT_REFUSAL_MESSAGES` through
     * `timesheetReviewAmountEdit`). Nothing written.
     */
    data class Refused(val message: String) : AmountEditOutcome

    /** The sheet changed after the page showed it: `timesheetSavePlan`'s words ([ManagerSaveOutcome.Changed]). Nothing written. */
    data class Changed(val message: String) : AmountEditOutcome

    /** The sheet changed meanwhile (signed off, exported, signature removed): ⚙ is not offered now. Nothing written. */
    data object NoLongerDecidable : AmountEditOutcome

    /**
     * The rule says the signed copy must be rebuilt for this amount (`follows.reapplySignedCopy`), which Android cannot do
     * yet (P232 / P491, known issue #409). Nothing written.
     */
    data object SignedCopyNeeded : AmountEditOutcome

    /** The server refused it or it could not be sent; [message] is Firestore's. */
    data class Failed(val message: String) : AmountEditOutcome
}

/**
 * Typed text as the number `timesheetReviewAmountEdit` reads (`newAmount`). Plain conversion only: the text trimmed and
 * read as a decimal number ("12", "12.5", "12." as iOS takes it, ".5"). Anything else (a currency sign, a thousands comma, letters) is passed on as the text itself,
 * so the rule answers it with its own `badAmount` refusal; whether a number is allowed (below 0, above
 * `TIMESHEET_ENTRY_AMOUNT_MAX`) is the rule's. Web strips "£" and commas first (`parseTimesheetManagerAmount`, outside
 * `lib/canonical`) and iOS strips the currency sign: no rulebook function says how typed text becomes an amount
 * (known issue #408, proposal P497).
 */
fun typedAmount(text: String): JsonPrimitive {
    val trimmed = text.trim()
    val number = trimmed.takeIf { DECIMAL.matches(it) }?.toDoubleOrNull()
    return if (number != null && number.isFinite()) JsonPrimitive(number) else JsonPrimitive(trimmed)
}

private val DECIMAL = Regex("""-?\d+(\.\d*)?|-?\.\d+""")

/**
 * The line manager's ⚙ on one price work or expense entry of someone's timesheet (parity A67, RULEBOOK §8 1.139.0 /
 * 1.140.0; web `draftAfterAmountEdit` then `saveTimesheetDraft`). One Firestore transaction on `settings/{documentId}`:
 *
 * 1. the sheet is read fresh and [timesheetEntriesDecidable] asked again: ⚙ is offered only where ✓ / ✕ are (before the
 *    line manager signs);
 * 2. the sheet as the page showed it ([EntryReviewRequest.shown]) goes to `timesheetReviewAmountEdit` with the typed amount
 *    ([typedAmount]); a refusal is shown in the rule's words;
 * 3. its `sheet` goes to `timesheetSavePlan` as `next`, with the stored sheet and the page's as `loaded`, and what the plan
 *    says is written ([writeEntryReview]): an entry another device added or changed since stays (1.171.0).
 *
 * Stopped, nothing written, when the rule says the signed copy must be rebuilt (`follows.reapplySignedCopy`): that needs
 * the signed-snapshot step, which has no rulebook function Android can call yet (P491, known issue #409). A declined entry
 * whose amount is retyped pays the amount typed (rulebook 1.145.0, owner decision 23 Dec 2026).
 */
class TimesheetEntryAmountEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private sealed interface Step {
        data class Done(val write: EntryReviewWrite) : Step
        data object Gone : Step
        data object NotNow : Step
        data object SignedCopy : Step
        data class Refused(val message: String) : Step
    }

    suspend fun edit(session: Session, request: EntryReviewRequest, kind: String, entryId: String, amountText: String): AmountEditOutcome {
        when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
            is ActionGate.Disabled -> return AmountEditOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return AmountEditOutcome.RulesUnavailable
            ActionGate.Enabled -> Unit
        }
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return AmountEditOutcome.RulesUnavailable
        val path = "organizations/${session.organizationId}/settings/${request.documentId}"
        val list = TimesheetEntryKinds.field(kind)
        val amount = typedAmount(amountText)
        val at = nowMs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction Step.Gone
            if (!(engine.timesheetEntriesDecidable(stored, request.who) ?: noAnswer())) return@transaction Step.NotNow
            val edit = engine.timesheetReviewAmountEdit(request.shown, list, entryId, amount, session.uid, request.who.reviewer, at) ?: noAnswer()
            edit.text("refusal")?.let { return@transaction Step.Refused(edit.text("message") ?: noAnswer()) }
            // Deleted on another device since: an amount for it would be paid nowhere.
            val sheet = engine.timesheetLoadedSheet(stored, request.documentId, session.timeZone, request.ownerUserIds, at) ?: noAnswer()
            if (sheet.entryRow(list, entryId) == null) return@transaction Step.Gone
            val next = edit["sheet"] as? JsonObject ?: noAnswer()
            val follows = edit["follows"] as? JsonObject ?: noAnswer()
            val reapply = (follows["reapplySignedCopy"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
            if (reapply) return@transaction Step.SignedCopy
            Step.Done(writeEntryReview(engine, session, request, path, stored, next, at))
        }
        return when (result) {
            is TransactionResult.Committed -> when (val step = result.value) {
                is Step.Done -> when (val write = step.write) {
                    EntryReviewWrite.Written -> AmountEditOutcome.Saved
                    EntryReviewWrite.Unchanged -> AmountEditOutcome.AlreadySaved
                    is EntryReviewWrite.Changed -> AmountEditOutcome.Changed(write.message)
                }
                Step.Gone -> AmountEditOutcome.Gone(gone)
                Step.NotNow -> AmountEditOutcome.NoLongerDecidable
                Step.SignedCopy -> AmountEditOutcome.SignedCopyNeeded
                is Step.Refused -> AmountEditOutcome.Refused(step.message)
            }
            TransactionResult.RulesUnavailable -> AmountEditOutcome.RulesUnavailable
            TransactionResult.NotAllowed -> AmountEditOutcome.RulesUnavailable
            is TransactionResult.Failed -> if (result.code == "unavailable") {
                engine.offlineOnlineOnlyMessage()?.let(AmountEditOutcome::Offline) ?: AmountEditOutcome.RulesUnavailable
            } else {
                AmountEditOutcome.Failed(result.message)
            }
        }
    }
}
