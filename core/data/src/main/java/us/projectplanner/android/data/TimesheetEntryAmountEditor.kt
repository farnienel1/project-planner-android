package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseTimesheetEntries
import us.projectplanner.android.rulebook.parseTimesheetLateExtras
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetReviewAmountEdit
import us.projectplanner.android.rulebook.timesheetSavePlan

/** What a reviewer's new amount came to. The screen words each one. */
sealed interface AmountEditOutcome {
    data object Saved : AmountEditOutcome

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (`approvals.timesheet_signing` is online only). Nothing written. */
    data class Offline(val message: String) : AmountEditOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : AmountEditOutcome

    /** The sheet is gone: `EDIT_OF_MISSING_DOCUMENT_MESSAGE`. Nothing written. */
    data class Gone(val message: String) : AmountEditOutcome

    /**
     * The rule refused it: [message] is the rule's own words (`TIMESHEET_AMOUNT_EDIT_REFUSAL_MESSAGES` through
     * `timesheetReviewAmountEdit`, or `timesheetSavePlan`'s `refusal`). Nothing written.
     */
    data class Refused(val message: String) : AmountEditOutcome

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
 * 2. the sheet as read (entries from `parseTimesheetEntries`, late extras from `parseTimesheetLateExtras`) goes to
 *    `timesheetReviewAmountEdit` with the typed amount ([typedAmount]); a refusal is shown in the rule's words;
 * 3. its `sheet` goes to `timesheetSavePlan` as `next`, with the stored sheet and the sheet as read as `loaded`;
 * 4. the plan's `update` is written as it says ([SavePlanWrite]: Timestamps, deleted keys, server times), with
 *    `writeMetadataFields(uid, 'android')` ([FirestoreWriter.transaction]).
 *
 * Stopped, nothing written, when the rule says the signed copy must be rebuilt (`follows.reapplySignedCopy`): that needs
 * the signed-snapshot step, which has no rulebook function Android can call yet (P491, known issue #409). A declined entry
 * whose amount is retyped pays the entry's own amount under 1.140.0; the new amount from 1.145.0 (owner decision), with no
 * change here.
 */
class TimesheetEntryAmountEditor(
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
        data object SignedCopy : Step
        data class Refused(val message: String) : Step
    }

    /** The sheet's pay run as the page read it (`resolveTimesheetPeriod`): the plan's `period`. */
    data class Period(val startDayKey: String, val endDayKey: String)

    suspend fun edit(
        session: Session,
        documentId: String,
        personId: String,
        period: Period,
        who: SheetReviewer,
        kind: String,
        entryId: String,
        amountText: String,
    ): AmountEditOutcome {
        when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
            is ActionGate.Disabled -> return AmountEditOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return AmountEditOutcome.RulesUnavailable
            ActionGate.Enabled -> Unit
        }
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return AmountEditOutcome.RulesUnavailable
        val path = "organizations/${session.organizationId}/settings/$documentId"
        val list = if (kind == TimesheetEntryKinds.PRICE_WORK) TimesheetAmountEditLists.PRICE_WORK else TimesheetAmountEditLists.EXPENSES
        val amount = typedAmount(amountText)
        val at = nowMs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction Step.Gone
            if (!(engine.timesheetEntriesDecidable(stored, who) ?: noAnswer())) return@transaction Step.NotNow
            val parsed = engine.parseTimesheetEntries(documentId, stored, session.timeZone, session.organizationId) ?: noAnswer()
            val asRead = JsonObject(buildMap<String, JsonElement> {
                putAll(stored)
                put(TimesheetAmountEditLists.PRICE_WORK, parsed[TimesheetAmountEditLists.PRICE_WORK] as? JsonArray ?: noAnswer())
                put(TimesheetAmountEditLists.EXPENSES, parsed[TimesheetAmountEditLists.EXPENSES] as? JsonArray ?: noAnswer())
                if (stored[TimesheetAmountEditLists.LATE_EXTRAS] is JsonArray) {
                    put(
                        TimesheetAmountEditLists.LATE_EXTRAS,
                        engine.parseTimesheetLateExtras(documentId, stored, session.timeZone, session.organizationId, listOf(personId)) ?: noAnswer(),
                    )
                }
            })
            val edit = engine.timesheetReviewAmountEdit(asRead, list, entryId, amount, session.uid, who.reviewer, at) ?: noAnswer()
            edit.text("refusal")?.let { return@transaction Step.Refused(edit.text("message") ?: noAnswer()) }
            val next = edit["sheet"] as? JsonObject ?: noAnswer()
            val follows = edit["follows"] as? JsonObject ?: noAnswer()
            val reapply = (follows["reapplySignedCopy"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
            if (reapply) return@transaction Step.SignedCopy
            val plan = engine.timesheetSavePlan(JsonObject(mapOf(
                "stored" to stored,
                "loaded" to asRead,
                "next" to next,
                "writerUserId" to JsonPrimitive(session.uid),
                "writerIsReviewer" to JsonPrimitive(who.reviewer),
                "subjectHasLineManager" to JsonPrimitive(!who.subjectSelfSigned),
                "organizationId" to JsonPrimitive(session.organizationId),
                "userId" to JsonPrimitive(personId),
                "documentId" to JsonPrimitive(documentId),
                "ownerUserIds" to JsonArray(listOf(JsonPrimitive(personId))),
                "timeZone" to JsonPrimitive(session.timeZone),
                "period" to JsonObject(mapOf("startDayKey" to JsonPrimitive(period.startDayKey), "endDayKey" to JsonPrimitive(period.endDayKey))),
                "nowMs" to JsonPrimitive(at),
                "makingChanges" to JsonPrimitive(false),
            ))) ?: noAnswer()
            when (plan.text("action")) {
                "update" -> Unit
                "none" -> return@transaction Step.Written
                "refused" -> return@transaction Step.Refused(plan.text("refusal") ?: noAnswer())
                // A stored sheet is never created again; any other answer is not one this save can write.
                else -> noAnswer()
            }
            val write = SavePlanWrite.from(plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
            val metadata = (plan["withWriteMetadata"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
            update(path, write.write, withMetadata = metadata, tokens = write.tokens, serverTimeFields = write.serverTimeFields)
            Step.Written
        }
        return when (result) {
            is TransactionResult.Committed -> when (val step = result.value) {
                Step.Written -> AmountEditOutcome.Saved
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
