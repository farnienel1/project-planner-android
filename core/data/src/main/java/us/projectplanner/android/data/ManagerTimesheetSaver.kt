package us.projectplanner.android.data

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.rulebook.TimesheetSnapshotActions
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.signedTimesheetChangeForPeriod
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentSubjectId
import us.projectplanner.android.rulebook.timesheetEntriesDeclinedWaiting
import us.projectplanner.android.rulebook.timesheetLabourLineReviewActions
import us.projectplanner.android.rulebook.timesheetLateExtraReviewable
import us.projectplanner.android.rulebook.timesheetLineManagerSigned
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetManagerSignOffFields
import us.projectplanner.android.rulebook.timesheetReviewAmountEdit
import us.projectplanner.android.rulebook.timesheetReviewAmountTyped
import us.projectplanner.android.rulebook.timesheetSavePlan
import us.projectplanner.android.rulebook.timesheetSheetChangedByReviewer
import us.projectplanner.android.rulebook.timesheetSignedSnapshot
import us.projectplanner.android.rulebook.timesheetSnapshotStep

/** What a reviewer does to a sheet on Review Timesheet. */
sealed interface ManagerAction {
    /** "Sign off & finalise" / "Counter-sign again": the signature drawn, base64 PNG. */
    data class SignOff(val signaturePngBase64: String) : ManagerAction

    /** ✓ on a labour line: as it is. */
    data class ApproveLine(val lineId: String) : ManagerAction

    /** ✓ or ✕ ([TimesheetEntryDecisions]) on an entry of [list] ([TimesheetAmountEditLists]). */
    data class Decide(val list: String, val entryId: String, val decision: String) : ManagerAction

    /** ⚙ on an entry of [list]: the amount as typed. */
    data class Amount(val list: String, val entryId: String, val text: String) : ManagerAction

    /**
     * Nobody's press: the signed copy was frozen with no labour lines ([ManagerSheet.rebuildsSignedCopy]) and is built again
     * from the live bookings, the signatures as they are.
     */
    data object RebuildSignedCopy : ManagerAction
}

/** What a reviewer's save came to. The screen words each one. */
sealed interface ManagerSaveOutcome {
    data object Saved : ManagerSaveOutcome

    /** The sheet already said so: nothing was written, so the page has nothing new to show. */
    data object AlreadySaved : ManagerSaveOutcome

    /**
     * A labour line's booking was changed ([ManagerBookingEditor]); [message] is what the reviewer is told about it. [complete]:
     * false when Cancel changes left something that could not go back ([ReviewerChangesUndo]).
     */
    data class BookingChanged(val message: String, val complete: Boolean = true) : ManagerSaveOutcome

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (`approvals.timesheet_signing` is online only). Nothing written. */
    data class Offline(val message: String) : ManagerSaveOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : ManagerSaveOutcome

    /** The bookings, pay or people behind the figures are not in yet: `timesheetSnapshotReady`'s words. Nothing written. */
    data class NotLoaded(val message: String) : ManagerSaveOutcome

    /** The rulebook refused it, in its own words (a bad amount, lines that could not be worked out). Nothing written. */
    data class Refused(val message: String) : ManagerSaveOutcome

    /**
     * The sheet changed after the page showed it, so this would sign or pay for something unseen: `timesheetSavePlan`'s words
     * (`TIMESHEET_SIGN_CHANGED_MESSAGE`, `TIMESHEET_REVIEW_CHANGED_MESSAGE`, `TIMESHEET_COUNTER_SIGN_CHANGED_MESSAGE`).
     * Nothing written. What was open over the page closes, so the new figures are looked at first.
     */
    data class Changed(val message: String) : ManagerSaveOutcome

    /** The sheet or the entry is gone: `EDIT_OF_MISSING_DOCUMENT_MESSAGE`. Nothing written. */
    data class Gone(val message: String) : ManagerSaveOutcome

    /** The sheet changed meanwhile: this may not be done to it now. Nothing written. */
    data object NotNow : ManagerSaveOutcome

    /** Something on the sheet still waits for ✓ ✕ ⚙, so it cannot be signed off. Nothing written. */
    data object DecisionsPending : ManagerSaveOutcome

    /** Another of this reviewer's saves is under way: this press did nothing. */
    data object Busy : ManagerSaveOutcome

    /** The server refused it or it could not be sent; [message] is Firestore's. Nothing written. */
    data class Failed(val message: String) : ManagerSaveOutcome

    /** It was sent and no answer came back: it may or may not be saved. */
    data object Unconfirmed : ManagerSaveOutcome
}

/**
 * A line manager's (or an admin's) saves on somebody's timesheet: signing it off, ✓ on a labour line, and ✓ ✕ ⚙ on price
 * work, expenses and late extras (parity A67, RULEBOOK §8; web `TimesheetPeriodPage.handleManagerSign` / `persist` then
 * `saveTimesheetDraft`, iOS `OperativeTimesheetReviewView.finaliseManagerSignOff` / `persistDraft` then `saveToCloud`). The
 * twin of [OwnTimesheetSaver]. Online only, one press at a time.
 *
 * Every input must have loaded first (`timesheetSnapshotReady`). Then one Firestore transaction on `settings/{documentId}`:
 *
 * 1. the sheet is read fresh (`timesheetLoadedSheet`) and [reviewStanding] asked again over the pay run's live bookings
 *    (`signedTimesheetChangeForPeriod`): what may no longer be done writes nothing;
 * 2. the action is put on the sheet as the page showed it ([ManagerSheetRequest.shown]): `timesheetSignOffWriteFields` for the
 *    signature (never while something waits for a decision), a `payrollLineReviews` approval, an entry's decision, or
 *    `timesheetReviewAmountEdit`; [ManagerAction.RebuildSignedCopy] takes the stored sheet as it is, and stops here unless its
 *    copy still is without its labour (`timesheetSnapshotNeedsRebuild`);
 * 3. `timesheetSnapshotStep` and `timesheetSignedSnapshot` build, keep or clear the signed copy;
 * 4. `timesheetSavePlan` as the reviewer, given the stored sheet, the page's and the changed one, says what is written: its
 *    reviews (`extraEntryReviews`), its undo records (`timesheetReviewerReviewRecord`), and what another device stored since
 *    the page was drawn, which stays (1.171.0). It refuses, in its own words, when the person signed again or the save would
 *    pay from figures the page has not shown. It is written as it says ([SavePlanWrite]) with
 *    `writeMetadataFields(uid, 'android')`.
 *
 * Once a signature is on the server, [notices] tells the person. Any rule without an answer ends it with nothing written.
 *
 * Firestore runs the transaction again when a commit's answer is lost, also when that commit was saved. The next run then
 * finds this press's own signature (its moment and its drawing): it is signed, not "already signed". A decision saved
 * twice is the same decision. The save and its notice run in [scope] (the app's), so leaving the page loses neither.
 */
class ManagerTimesheetSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val notices: TimesheetSignedNotices = TimesheetSignedNotices.None,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** What a save could not keep, for the page to show until it is closed. */
    private val notSaved: TimesheetNotSaved = TimesheetNotSaved(engine),
) {
    private val saving = AtomicBoolean(false)

    private sealed interface Step {
        /** [signed]: the notice to the person, when this save is a signature. */
        data class Written(val signed: SignedTimesheet?) : Step
        data object Unchanged : Step
        data object Gone : Step
        data object NotNow : Step
        data object Pending : Step
        data class Refused(val message: String) : Step
        data class Changed(val message: String) : Step
    }

    private class Runs {
        /** How many runs handed the save to the server. */
        @Volatile var sent = 0

        /** A run found this press's own signature stored. */
        @Volatile var found: Step.Written? = null
        @Volatile var signed: SignedTimesheet? = null

        /** The last run's plan that was written, or had nothing to write. */
        @Volatile var plan: JsonObject? = null
    }

    /** Everything worked out before the sheet is read: nothing here depends on it. */
    private class Prepared(
        val lines: ReviewLines,
        val signerName: String,
        val personName: String,
        /** The id the document is filed under (web `timesheetSaveTarget`); the person's own when it names none. */
        val subjectId: String,
        val at: Long,
        /** The ⚙ box as `timesheetReviewAmountTyped` read it; "" for every other action, which never asks for it. */
        val newAmount: JsonPrimitive,
    )

    suspend fun save(session: Session, request: ManagerSheetRequest, action: ManagerAction): ManagerSaveOutcome {
        if (!saving.compareAndSet(false, true)) return ManagerSaveOutcome.Busy
        return scope.async {
            try {
                saveOnce(session, request, action)
            } finally {
                saving.set(false)
            }
        }.await()
    }

    private suspend fun saveOnce(session: Session, request: ManagerSheetRequest, action: ManagerAction): ManagerSaveOutcome {
        val unavailable = ManagerSaveOutcome.RulesUnavailable
        when (val g = gate.gate(TimesheetEntryReviewer.ACTION, online.value)) {
            is ActionGate.Disabled -> return ManagerSaveOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return unavailable
            ActionGate.Enabled -> Unit
        }
        val inputs = request.inputs
        if (!request.who.reviewer || inputs.person.text("id") != request.personId) return ManagerSaveOutcome.NotNow
        if (action is ManagerAction.SignOff && action.signaturePngBase64.isBlank()) return ManagerSaveOutcome.NotNow
        val gone = engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE") ?: return unavailable
        // The ⚙ box is read before the transaction (1.190.0, point 6): an empty box or a text that is no amount is refused in the rule's words.
        val newAmount = if (action is ManagerAction.Amount) {
            val typed = engine.timesheetReviewAmountTyped(action.text) ?: return unavailable
            JsonPrimitive(typed.amount ?: return ManagerSaveOutcome.Refused(typed.error ?: return unavailable))
        } else JsonPrimitive("")
        val lines = when (val read = engine.reviewLines(request, session.timeZone)) {
            is ReviewLinesRead.Not -> return read.outcome
            is ReviewLinesRead.Ready -> read.lines
        }
        val prepared = Prepared(
            lines = lines,
            signerName = engine.personSignatureName(session.user) ?: return unavailable,
            personName = engine.personSignatureName(inputs.person) ?: return unavailable,
            subjectId = (engine.timesheetDocumentSubjectId(request.documentId) ?: return unavailable).ifBlank { request.personId },
            at = nowMs(),
            newAmount = newAmount,
        )
        val path = "organizations/${session.organizationId}/settings/${request.documentId}"
        val runs = Runs()
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { run(session, request, action, prepared, path, runs) }
        fun saved(step: Step.Written): ManagerSaveOutcome {
            notSaved.saved(session, request.documentId, runs.plan)
            step.signed?.let { notices.signed(session, it) }
            return ManagerSaveOutcome.Saved
        }
        if (result is TransactionResult.Committed) return when (val step = result.value) {
            is Step.Written -> saved(step)
            Step.Unchanged -> ManagerSaveOutcome.AlreadySaved.also { notSaved.saved(session, request.documentId, runs.plan) }
            Step.Gone -> ManagerSaveOutcome.Gone(gone)
            Step.NotNow -> ManagerSaveOutcome.NotNow
            Step.Pending -> ManagerSaveOutcome.DecisionsPending
            is Step.Refused -> ManagerSaveOutcome.Refused(step.message)
            is Step.Changed -> ManagerSaveOutcome.Changed(step.message)
        }
        runs.found?.let { return saved(it) }
        val refused = (result as? TransactionResult.Failed)?.takeIf { it.code in REFUSED }
        return when {
            // Sent once and refused, or never sent: nothing was written.
            runs.sent > 1 || runs.sent == 1 && refused == null -> ManagerSaveOutcome.Unconfirmed
            result !is TransactionResult.Failed -> unavailable
            result.code == "unavailable" -> engine.offlineOnlineOnlyMessage()?.let(ManagerSaveOutcome::Offline) ?: unavailable
            else -> ManagerSaveOutcome.Failed(result.message)
        }
    }

    private suspend fun TransactionWriter.run(
        session: Session, request: ManagerSheetRequest, action: ManagerAction, prepared: Prepared, path: String, runs: Runs,
    ): Step {
        val stored = read(path) ?: return Step.Gone
        if (action is ManagerAction.SignOff && isOurs(stored, action, prepared.at)) return Step.Written(runs.signed).also { runs.found = it }
        val sheet = engine.timesheetLoadedSheet(stored, request.documentId, session.timeZone, request.ownerUserIds, prepared.at) ?: noAnswer()
        val exportedAtStored = (sheet["exportedAtStored"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
        val selfSigned = request.who.subjectSelfSigned
        val change = engine.signedTimesheetChangeForPeriod(ManagerSheetBuilder.changeInput(prepared.lines.input, sheet, selfSigned)) ?: noAnswer()
        val standing = engine.reviewStanding(stored, change, request.who) ?: noAnswer()
        // What may be done is asked of the sheet as it is now; what is done is done to the one the reviewer was looking at. Nobody
        // presses anything when the signed copy is built again, so that is made on the sheet as it is stored now: late extras as they
        // stand now, and on an old sheet with no stored review `timesheetSavePlan` stores today's decisions under this reviewer.
        val shown = if (action == ManagerAction.RebuildSignedCopy) sheet else request.shown

        val next: JsonObject = when (action) {
            is ManagerAction.SignOff -> {
                if (!standing.mayCounterSign) return Step.NotNow
                if (engine.decisionsPending(stored, request.documentId, session.timeZone, exportedAtStored) ?: noAnswer()) return Step.Pending
                val signature = engine.timesheetManagerSignOffFields(prepared.at, prepared.signerName, session.uid, action.signaturePngBase64) ?: noAnswer()
                JsonObject(shown + signature)
            }
            is ManagerAction.ApproveLine -> {
                val line = prepared.lines.line(action.lineId)
                if (line == null || !standing.canReview) return Step.NotNow
                if (!(engine.timesheetLabourLineReviewActions(stored, listOf(line)) ?: noAnswer()).single().approve) return Step.NotNow
                val approved = JsonObject(mapOf("decision" to JsonPrimitive(TimesheetEntryDecisions.APPROVED), "revisedAmount" to JsonNull))
                val reviews = shown["payrollLineReviews"] as? JsonObject ?: JsonObject(emptyMap())
                JsonObject(shown + ("payrollLineReviews" to JsonObject(reviews + (action.lineId to approved))))
            }
            is ManagerAction.Decide -> {
                notOpen(request, sheet, standing, exportedAtStored, action)?.let { return it }
                shown.decided(action.list, action.entryId, action.decision) ?: noAnswer()
            }
            is ManagerAction.Amount -> {
                notOpen(request, sheet, standing, exportedAtStored, action)?.let { return it }
                val edit = engine.timesheetReviewAmountEdit(shown, action.list, action.entryId, prepared.newAmount, session.uid, request.who.reviewer, prepared.at)
                    ?: noAnswer()
                edit.text("refusal")?.let { return Step.Refused(edit.text("message") ?: noAnswer()) }
                edit["sheet"] as? JsonObject ?: noAnswer()
            }
            ManagerAction.RebuildSignedCopy -> {
                // Built since the page was drawn, by another device or by an earlier run whose answer was lost; or exported.
                val built = if (runs.sent > 0) Step.Written(null) else Step.Unchanged
                val frozen = stored["weeklyReportOverride"] as? JsonObject ?: return built
                val lines = engine.linesAsSigned(request.inputs, prepared.lines.lines, sheet) ?: noAnswer()
                if (!(engine.signedCopyNeedsRebuild(stored, frozen, lines) ?: noAnswer())) return built
                shown
            }
        }
        val signing = action is ManagerAction.SignOff
        val signed = withSignedCopy(session, request, prepared, next, signing, standing, exportedAtStored)
        val plan = engine.timesheetSavePlan(JsonObject(mapOf(
            "stored" to stored,
            "loaded" to shown,
            "next" to signed,
            "writerUserId" to JsonPrimitive(session.uid),
            "writerIsReviewer" to JsonPrimitive(true),
            "subjectHasLineManager" to JsonPrimitive(!selfSigned),
            "organizationId" to JsonPrimitive(session.organizationId),
            "userId" to JsonPrimitive(prepared.subjectId),
            "documentId" to JsonPrimitive(request.documentId),
            "ownerUserIds" to JsonArray(request.ownerUserIds.map(::JsonPrimitive)),
            "timeZone" to JsonPrimitive(session.timeZone),
            "period" to JsonObject(mapOf("startDayKey" to JsonPrimitive(request.startDayKey), "endDayKey" to JsonPrimitive(request.endDayKey))),
            "nowMs" to JsonPrimitive(prepared.at),
            // Make changes on the signed-off sheet: each decision is recorded, so Cancel changes can put it back (1.90.0).
            "makingChanges" to JsonPrimitive(standing.makingChanges(request, sheet)),
        ) + notSaved.shown(session, request.documentId))) ?: noAnswer()
        when (plan.text("action")) {
            "update" -> Unit
            // The decision is already on the sheet: an earlier run of this press put it there, or it was so before. A new
            // signature always changes it, so `none` is no answer to one.
            "none" -> if (signing) noAnswer() else {
                runs.plan = plan
                return if (runs.sent > 0) Step.Written(null) else Step.Unchanged
            }
            "refused" -> return Step.Changed(plan.text("refusal") ?: noAnswer())
            // A stored sheet is never created again.
            else -> noAnswer()
        }
        val write = SavePlanWrite.from(plan, { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
        val metadata = (plan["withWriteMetadata"] as? JsonPrimitive)?.booleanOrNull ?: noAnswer()
        val notice = if (!signing) null else SignedTimesheet(
            person = request.inputs.person,
            startDayKey = request.startDayKey,
            endDayKey = request.endDayKey,
            revision = (sheet["revision"] as? JsonPrimitive)?.intOrNull ?: 0,
            signedAtMs = prepared.at,
            signedByName = prepared.signerName,
            changedByReviewer = (engine.timesheetSheetChangedByReviewer(sheet) ?: noAnswer()) || standing.signedEntriesChanged,
            payChanged = standing.payChanged,
        )
        update(path, write.write, withMetadata = metadata, tokens = write.tokens, serverTimeFields = write.serverTimeFields)
        runs.plan = plan
        runs.signed = notice
        runs.sent++
        return Step.Written(notice)
    }

    /**
     * This press's own signature, saved by an earlier run whose answer was lost: its moment to the millisecond, as this app
     * wrote it, and its drawing.
     */
    private fun isOurs(stored: JsonObject, action: ManagerAction.SignOff, at: Long): Boolean {
        val time = stored["managerSignedAt"] as? JsonObject ?: return false
        val seconds = (time["seconds"] as? JsonPrimitive)?.longOrNull ?: return false
        val nanos = (time["nanoseconds"] as? JsonPrimitive)?.longOrNull ?: 0L
        return seconds * 1_000L + nanos / 1_000_000L == at && stored.text("managerSignatureImageBase64") == action.signaturePngBase64
    }

    /** Why ✓ ✕ ⚙ may not be used on this entry now, or null when they may. */
    private suspend fun TransactionWriter.notOpen(
        request: ManagerSheetRequest, sheet: JsonObject, standing: ReviewStanding, exportedAtStored: Boolean, action: ManagerAction,
    ): Step? {
        val (list, entryId) = when (action) {
            is ManagerAction.Decide -> action.list to action.entryId
            is ManagerAction.Amount -> action.list to action.entryId
            else -> return Step.NotNow
        }
        val row = (sheet[list] as? JsonArray)?.firstNotNullOfOrNull { raw -> (raw as? JsonObject)?.takeIf { it.text("id") == entryId } } ?: return Step.Gone
        val open = if (list == TimesheetAmountEditLists.LATE_EXTRAS) {
            standing.lateExtrasOpen && (engine.timesheetLateExtraReviewable(row.text("lateState") ?: noAnswer(), exportedAtStored) ?: noAnswer())
        } else {
            // Make changes has ✕ and ⚙, no ✓: a signed entry is already as it was agreed.
            standing.canReview ||
                standing.makingChanges(request, sheet) && (action !is ManagerAction.Decide || action.decision != TimesheetEntryDecisions.APPROVED) ||
                standing.declinedOpen && (engine.timesheetEntriesDeclinedWaiting(listOf(row)) ?: noAnswer()).single()
        }
        return if (open) null else Step.NotNow
    }

    /** [next] with the signed copy it leaves (web `applyWeeklyReportOverride`): built, kept or cleared, as the rules say. */
    private suspend fun TransactionWriter.withSignedCopy(
        session: Session, request: ManagerSheetRequest, prepared: Prepared, next: JsonObject, signing: Boolean, standing: ReviewStanding, exportedAtStored: Boolean,
    ): JsonObject {
        if (signing && !(engine.timesheetLineManagerSigned(next) ?: noAnswer())) noAnswer()
        val selfSigned = request.who.subjectSelfSigned
        val step = engine.timesheetSnapshotStep(
            next, if (signing) TimesheetSnapshotActions.COUNTER_SIGN else TimesheetSnapshotActions.SAVE, signing && standing.bookingsReopened, selfSigned,
        ) ?: noAnswer()
        // The counter-signature freezes what the person signed, never another rate (RULEBOOK §8, 1.189.0).
        val lines = if (step.collectLines) engine.linesAsSigned(request.inputs, prepared.lines.lines, next) ?: noAnswer() else JsonArray(emptyList())
        val snapshot = engine.timesheetSignedSnapshot(JsonObject(mapOf(
            "sheet" to next,
            "lines" to lines,
            "approver" to JsonObject(mapOf("userId" to JsonPrimitive(session.uid), "name" to JsonPrimitive(prepared.signerName.ifBlank { session.uid }))),
            "person" to JsonObject(mapOf("id" to JsonPrimitive(request.personId), "name" to JsonPrimitive(prepared.personName.ifBlank { request.personId }))),
            "approvedAtMs" to JsonPrimitive(prepared.at),
            "selfSigned" to JsonPrimitive(selfSigned),
            "policyState" to prepared.lines.policyState,
            "timeZone" to JsonPrimitive(session.timeZone),
            "exportedAtStored" to JsonPrimitive(exportedAtStored),
            "rebuildSnapshot" to JsonPrimitive(step.rebuildSnapshot),
            "refreshSignedMoney" to JsonPrimitive(step.refreshSignedMoney),
        ))) ?: noAnswer()
        val answer = snapshot as? JsonObject
        return when {
            // A signature that completes the sheet always leaves a signed copy: without one nothing is signed.
            answer == null && signing -> noAnswer()
            answer == null -> if (next["weeklyReportOverride"] is JsonObject) JsonObject(next + ("weeklyReportOverride" to JsonNull)) else next
            answer.flag("unchanged") == true -> next
            else -> JsonObject(next + ("weeklyReportOverride" to (answer["signedCopy"] as? JsonObject ?: noAnswer())))
        }
    }

    internal companion object {
        /** Firestore's answers that say the commit was turned down. Any other failure leaves open whether it was saved. */
        val REFUSED = setOf(
            "invalid-argument", "not-found", "already-exists", "permission-denied", "failed-precondition", "aborted", "out-of-range", "unimplemented",
        )
    }
}
