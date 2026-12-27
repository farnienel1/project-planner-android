package us.projectplanner.android.ui.pay.claims

import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.ClaimOutcome
import us.projectplanner.android.data.ClaimReportOutcome
import us.projectplanner.android.data.ClaimReportRow
import us.projectplanner.android.data.PayeClaimActions
import us.projectplanner.android.data.PayeClaimEditor
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.PayeClaims
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.claimEvidenceHeadingText
import us.projectplanner.android.rulebook.constant
import us.projectplanner.android.rulebook.constantText
import us.projectplanner.android.rulebook.valueOrNull
import us.projectplanner.android.rulebook.payeClaimReportNotice
import us.projectplanner.android.rulebook.payeClaimReviewOutcomeLabel
import us.projectplanner.android.rulebook.payeClaimReviewWrites
import us.projectplanner.android.rulebook.text
import java.io.File

/** The rulebook's words where a piece of evidence cannot stand on its page (`PAYE_CLAIM_EVIDENCE_NOT_DRAWN_NOTE`, `…_UNREADABLE_NOTE`). */
interface EvidenceNotes {
    val notDrawnNote: String
    val unreadableNote: String
}

/** The rulebook's words the claim pages show (§26 `PAYE_CLAIM_*`, `PRICE_WORK_*`, `EXPENSE_*`, `CLAIM_EVIDENCE_*`). */
data class ClaimWords(
    val addLabel: String,
    val generateLabel: String,
    val amountLabel: String,
    val approveLabel: String,
    val editLabel: String,
    val deleteLabel: String,
    val saveChangesLabel: String,
    val deleteConfirm: String,
    val editReviewNote: String,
    val approverNote: String,
    val jobNumberLabel: String,
    val evidenceHeading: String,
    val evidenceHelp: String,
    val takePhoto: String,
    val choosePhoto: String,
    val addSiteAudit: String,
    val addFile: String,
    val siteAuditNote: String,
    val legacyReceiptNote: String,
    val noEvidence: String,
    val evidenceLimit: String,
    override val notDrawnNote: String,
    override val unreadableNote: String,
    val levelLabels: Map<String, String>,
    /** The form's Evidence card: `claimEvidenceHeadingText`, "Evidence (at least one)" for an expense. */
    val formEvidenceHeading: String = evidenceHeading,
    /** The rulebook's message → the card of the form it is about ([ClaimCard]). */
    val messageCards: Map<String, ClaimCard> = emptyMap(),
    /** The page with nothing on it: "No price work in this range." (`PRICE_WORK_EMPTY_MESSAGE`, `EXPENSES_EMPTY_MESSAGE`). */
    val emptyMessage: String = "",
) : EvidenceNotes {
    /** The card [message] belongs on; null: under the whole form. */
    fun cardOf(message: String): ClaimCard? = messageCards[message]

    companion object {
        /** iOS `AddPayeClaimSheet`'s own list of which message belongs on which card. */
        private val MESSAGE_CARDS = mapOf(
            "PAYE_CLAIM_TITLE_MESSAGE" to ClaimCard.DETAILS,
            "PRICE_WORK_JOB_NUMBER_REQUIRED_MESSAGE" to ClaimCard.DETAILS,
            "PRICE_WORK_JOB_NUMBER_TOO_LONG_MESSAGE" to ClaimCard.DETAILS,
            "PAYE_CLAIM_DATE_MESSAGE" to ClaimCard.DATES,
            "PRICE_WORK_DATES_MESSAGE" to ClaimCard.DATES,
            "PRICE_WORK_APPROVER_REQUIRED_MESSAGE" to ClaimCard.APPROVER,
            "PRICE_WORK_APPROVER_INVALID_MESSAGE" to ClaimCard.APPROVER,
            "PAYE_CLAIM_AMOUNT_MESSAGE" to ClaimCard.AMOUNT,
            "TYPED_MONEY_UNCLEAR_MESSAGE" to ClaimCard.AMOUNT,
            "EXPENSE_EVIDENCE_REQUIRED_MESSAGE" to ClaimCard.EVIDENCE,
            "PAYE_CLAIM_EVIDENCE_LIMIT_MESSAGE" to ClaimCard.EVIDENCE,
            "PAYE_CLAIM_EVIDENCE_INVALID_MESSAGE" to ClaimCard.EVIDENCE,
        )

        /**
         * Reads them all for [kind] (`priceWork` / `expense`). Null when any is missing: "Couldn't load the rules — try
         * again". iOS reads the same constants through `CanonicalBusinessEngine.payeClaimText`.
         */
        suspend fun load(engine: RulebookEngine, kind: String): ClaimWords? {
            val pw = kind == "priceWork"
            suspend fun t(name: String) = engine.constantText(name)
            val levels = engine.constant("JOB_MANAGER_LEVEL_LABELS").valueOrNull() as? JsonObject ?: return null
            return ClaimWords(
                addLabel = t(if (pw) "PRICE_WORK_ADD_LABEL" else "EXPENSE_ADD_LABEL") ?: return null,
                generateLabel = t(if (pw) "PRICE_WORK_GENERATE_REPORT_LABEL" else "EXPENSES_GENERATE_REPORT_LABEL") ?: return null,
                amountLabel = t(if (pw) "PRICE_WORK_AMOUNT_LABEL" else "EXPENSE_AMOUNT_LABEL") ?: return null,
                approveLabel = t("OVERTIME_APPROVE_LABEL") ?: return null,
                editLabel = t("PAYE_CLAIM_EDIT_LABEL") ?: return null,
                deleteLabel = t("PAYE_CLAIM_DELETE_LABEL") ?: return null,
                saveChangesLabel = t("PAYE_CLAIM_SAVE_CHANGES_LABEL") ?: return null,
                deleteConfirm = t("PAYE_CLAIM_DELETE_CONFIRM_MESSAGE") ?: return null,
                editReviewNote = t("PAYE_CLAIM_EDIT_REVIEW_NOTE") ?: return null,
                approverNote = t("PAYE_CLAIM_APPROVER_NOT_NOTIFIED_NOTE") ?: return null,
                jobNumberLabel = t("PRICE_WORK_JOB_NUMBER_LABEL") ?: return null,
                evidenceHeading = t("CLAIM_EVIDENCE_HEADING") ?: return null,
                evidenceHelp = t("CLAIM_EVIDENCE_HELP_TEXT") ?: return null,
                takePhoto = t("CLAIM_EVIDENCE_TAKE_PHOTO_LABEL") ?: return null,
                choosePhoto = t("CLAIM_EVIDENCE_CHOOSE_PHOTO_LABEL") ?: return null,
                addSiteAudit = t("CLAIM_EVIDENCE_ADD_SITE_AUDIT_LABEL") ?: return null,
                addFile = t("CLAIM_EVIDENCE_ADD_FILE_LABEL") ?: return null,
                siteAuditNote = t("CLAIM_EVIDENCE_SITE_AUDIT_NOTE") ?: return null,
                legacyReceiptNote = t("CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE") ?: return null,
                noEvidence = t("CLAIM_EVIDENCE_NONE_TEXT") ?: return null,
                evidenceLimit = t("PAYE_CLAIM_EVIDENCE_LIMIT_MESSAGE") ?: return null,
                notDrawnNote = t("PAYE_CLAIM_EVIDENCE_NOT_DRAWN_NOTE") ?: return null,
                unreadableNote = t("PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE") ?: return null,
                levelLabels = levels.mapNotNull { (k, v) -> (v as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { k to it } }.toMap(),
                formEvidenceHeading = engine.claimEvidenceHeadingText(kind) ?: return null,
                emptyMessage = t(if (pw) "PRICE_WORK_EMPTY_MESSAGE" else "EXPENSES_EMPTY_MESSAGE") ?: return null,
                messageCards = MESSAGE_CARDS.entries.associate { (name, card) -> (t(name) ?: return null) to card },
            )
        }
    }
}

/** The cards of the Add / Edit form a message can belong on. */
enum class ClaimCard { DETAILS, DATES, APPROVER, AMOUNT, EVIDENCE }

/** What a claim page tells the person after an action. The screen words each one. */
sealed interface ClaimNotice {
    /** The rulebook's words, or the page's own sentence with the reason after it, shown as they are. */
    data class Text(val message: String) : ClaimNotice

    /** "Couldn't load the rules — try again" with Try again. */
    data class RulesUnavailable(val retry: () -> Unit) : ClaimNotice

    /** A write failed with no words: Android's generic "could not be saved" line. */
    data object Failed : ClaimNotice

    /** The report's PDF could not be drawn and the rulebook has no words for it either: Android's generic line. */
    data object PdfFailed : ClaimNotice

    /** Saved on this phone, waiting for the server (known issue #128): amber, red after about 90 s. */
    data class WaitingForServer(val state: ServerWaitState) : ClaimNotice
}

/** A file ready for the share sheet. */
data class SharedFile(val file: File, val mimeType: String)

/** A drawn claim report; [notDrawn] pieces of evidence are only listed in it. */
data class ClaimPdf(val file: File, val notDrawn: Int = 0)

/** Draws a saved claim report as a PDF ([ClaimReportPdf] in the app; a fake in tests). Null: it could not be drawn. */
fun interface ClaimPdfMaker {
    suspend fun make(report: JsonObject, generatedByName: String?, words: ClaimWords): ClaimPdf?
}

/** The list page's state: the reviewer's unsaved ✓ / ✕ and the plan Approve saves, and what is running. */
data class ClaimsUi(
    /** item id → `approved` / `rejected`, not saved until Approve (RULEBOOK §26). */
    val decisions: Map<String, String> = emptyMap(),
    /** `payeClaimReviewWrites` for [decisions]: what Approve writes and says. */
    val plan: JsonObject? = null,
    /** item id → `payeClaimReviewOutcomeLabel` of its planned outcome (e.g. "Not theirs — left out."). */
    val outcomeLabels: Map<String, String> = emptyMap(),
    val busy: Boolean = false,
    /** The saved report whose PDF is being made ([ClaimReportRow.id]). */
    val sharing: String? = null,
    val notice: ClaimNotice? = null,
    val share: SharedFile? = null,
    /** The item whose Delete is being confirmed. */
    val confirmDelete: String? = null,
    /**
     * Action id ([PayeClaimActions]) → `OFFLINE_ONLINE_ONLY_MESSAGE` for each action `offlineAvailability` blocks now
     * (all of them while offline: P91). Their buttons are greyed out and the message shown.
     */
    val blocked: Map<String, String> = emptyMap(),
) {
    /** The offline message to show, when any action is blocked. */
    val offlineMessage: String? get() = blocked.values.firstOrNull()

    /** Approve may be pressed: the plan writes something. */
    val canApprove: Boolean get() = !busy && PayeClaimActions.REVIEW !in blocked && ((plan?.get("writes") as? kotlinx.serialization.json.JsonArray)?.isNotEmpty() == true)
}

/**
 * Price work / expenses of one person in a range (iOS `PayeClaimsRangeView`, `PayeClaimDetailSheet`,
 * `PayeClaimsPastPayrunsView.share`): the reviewer's ✓ / ✕ and Approve, Delete, Generate report and sharing a saved
 * report. Every decision is the rulebook's (`payeClaimReviewWrites`, `payeClaimReviewOutcomeLabel`) or the editor's.
 */
class ClaimsController(
    private val engine: RulebookEngine,
    private val editor: PayeClaimEditor,
    private val session: Session,
    private val scope: CoroutineScope,
    private val pdf: ClaimPdfMaker,
    /** Why an approval was not kept, once its page's model has gone: the app says it then. */
    private val late: (LateReason) -> Unit = {},
) {
    private val _ui = MutableStateFlow(ClaimsUi())
    val ui: StateFlow<ClaimsUi> = _ui

    /** Whether the phone is online (the screen asks [refreshGates] again when it changes). */
    val online: StateFlow<Boolean> get() = editor.online

    /** The claims the plan was last made from. */
    private var latest: PayeClaims? = null
    /** Counts the visits of the page ([startAgain]). */
    private var visits = 0

    /** Asks `offlineAvailability` for each claim action again (call when [online] changes). */
    fun refreshGates() {
        scope.launch {
            val blocked = buildMap {
                for (action in listOf(PayeClaimActions.SAVE, PayeClaimActions.REVIEW, PayeClaimActions.REPORT)) {
                    (editor.gate(action) as? ActionGate.Disabled)?.let { put(action, it.message) }
                }
            }
            _ui.update { it.copy(blocked = blocked) }
        }
    }

    /**
     * The claims changed (a listener update): the review plan is made again from them, as iOS makes it on every draw
     * (`PayeClaimsRangeView.claimList`, PayeClaimsViews.swift:405), so Approve never saves a stale plan.
     */
    fun claimsChanged(claims: PayeClaims) {
        if (latest == claims) return
        latest = claims
        val decisions = _ui.value.decisions
        if (decisions.isNotEmpty()) scope.launch { replan(claims, decisions) }
    }

    /** A ✓ or ✕ on [itemId]; the plan is asked again. */
    fun decide(claims: PayeClaims, itemId: String, decision: String) {
        latest = claims
        val decisions = _ui.value.decisions + (itemId to decision)
        _ui.update { it.copy(decisions = decisions) }
        scope.launch { replan(claims, decisions) }
    }

    /** `payeClaimReviewWrites` for [decisions] over [claims]; null when the engine had no answer (the notice says so). */
    private suspend fun replan(claims: PayeClaims, decisions: Map<String, String>): JsonObject? {
        val subjectId = claims.subject.text("id").orEmpty()
        val plan = engine.payeClaimReviewWrites(claims.items, decisions, claims.reviews, subjectId, claims.personIds, session.uid)
        if (plan == null) {
            // Not once the marks are others, or went with their page.
            _ui.update { if (it.decisions == decisions) it.copy(plan = null, notice = ClaimNotice.RulesUnavailable { scope.launch { replan(claims, decisions) } }) else it }
            return null
        }
        val outcomes = plan["outcomes"] as? JsonObject
        val labels = buildMap {
            for (id in decisions.keys) {
                val outcome = (outcomes?.get(id) as? kotlinx.serialization.json.JsonPrimitive)?.content
                engine.payeClaimReviewOutcomeLabel(outcome)?.value?.let { put(id, it) }
            }
        }
        _ui.update { if (it.decisions == decisions) it.copy(plan = plan, outcomeLabels = labels) else it }
        return plan
    }

    /** Approve: the plan made again from the latest claims, its writes in one batch, then its message ("Approved 1 of 2."). Not while some may be [PayeClaims.missing]. */
    fun approve(claims: PayeClaims) {
        if (_ui.value.busy || _ui.value.plan == null || claims.missing != null) return
        val decisions = _ui.value.decisions
        _ui.update { it.copy(busy = true, notice = null) }
        scope.launch {
            latest = claims
            val plan = replan(claims, decisions)
            // No answer (the notice says so), or nothing left to write once the claims changed: nothing is saved.
            if (plan == null || (plan["writes"] as? kotlinx.serialization.json.JsonArray).isNullOrEmpty()) {
                _ui.update { it.copy(busy = false) }
                return@launch
            }
            // Once started, the approval finishes even if the page's model goes meanwhile.
            val outcome = withContext(NonCancellable) { editor.approve(session, plan).let { if (it is ClaimOutcome.WaitingForServer) awaitServer(it.confirmation) else it } }
            // Guide v1.1 §4 (owner decision 2): `claimsApproved` when the plan counts an approved item (its `approved`,
            // as iOS reads `preview.approved`), else `claimsDeclined`; not saved → `actionRefused`.
            val approvedCount = (plan["approved"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: 0
            Feedback.play(FeedbackOutcomes.claimsReview(outcome, approvedCount))
            // The page has gone with the person's access (known issue #1341): there is no next visit to say it on.
            if (!currentCoroutineContext().isActive) {
                val person = withContext(NonCancellable) { editor.personName(claims.subject) }
                outcome.lateReason(person)?.let(late)
                return@launch
            }
            _ui.update {
                when (outcome) {
                    is ClaimOutcome.SavedWithMessage -> it.copy(busy = false, decisions = emptyMap(), plan = null, outcomeLabels = emptyMap(), notice = ClaimNotice.Text(outcome.message))
                    else -> it.copy(busy = false, notice = notice(outcome) { approve(claims) })
                }
            }
        }
    }

    /**
     * The page has closed: ✓ and ✕ not saved, an open question and what was said go, as the iPhone's `@State`. While something is
     * being saved the marks stay until its answer: saved, they go too ([savedOn]); not saved, they are there to try again.
     */
    fun startAgain() {
        visits++
        stopSharing()
        _ui.update { if (it.busy) it.copy(confirmDelete = null, share = null) else ClaimsUi(blocked = it.blocked) }
    }

    /** Another page was opened over this one, or it has closed: no share sheet comes up by itself on the way back. */
    fun stopSharing() {
        // Nothing is saved by it: the PDF is drawn anew when it is asked for again.
        sharing?.takeIf { it.isActive }?.let { drawing -> drawing.cancel(); _ui.update { it.copy(busy = false, sharing = null) } }
        shared()
    }

    /** What was asked for on the visit [visit] is saved: the other marks go with that page if it has closed meanwhile. */
    private fun ClaimsUi.savedOn(visit: Int): ClaimsUi = if (visit == visits) this else copy(decisions = emptyMap(), plan = null, outcomeLabels = emptyMap())

    fun askDelete(itemId: String) = _ui.update { it.copy(confirmDelete = itemId) }

    fun cancelDelete() = _ui.update { it.copy(confirmDelete = null) }

    /** Delete the confirmed item (its evidence goes too while Storage allows it). */
    fun delete(claims: PayeClaims, kind: String, onDone: () -> Unit) {
        val id = _ui.value.confirmDelete ?: return
        val item = claims.items.firstOrNull { it.text("id") == id } ?: return
        _ui.update { it.copy(busy = true, confirmDelete = null, notice = null) }
        val visit = visits
        scope.launch {
            val outcome = editor.delete(session, kind, item)
            Feedback.saved(FeedbackOutcomes.claim(outcome))
            _ui.update { if (outcome == ClaimOutcome.Saved) it.savedOn(visit).copy(busy = false, notice = null) else it.copy(busy = false, notice = notice(outcome) { askDelete(id) }) }
            if (outcome == ClaimOutcome.Saved) onDone()
        }
    }

    /** Generate report: save the frozen copy, then draw the saved copy and hand it to the share sheet. Not while some may be [PayeClaims.missing]: the saved copy would be short. */
    fun generate(claims: PayeClaims, kind: String, start: String, end: String, words: ClaimWords) {
        if (_ui.value.busy || claims.missing != null) return
        val currency = claims.currency ?: return
        _ui.update { it.copy(busy = true, notice = null) }
        val visit = visits
        scope.launch {
            val saved = editor.saveReport(session, kind, claims.subject, currency, start, end, claims.items, onScreen = { visit == visits })
            // Guide §4 `timesheetSaved`: the report is saved (iOS plays it once the copy is stored).
            Feedback.play(
                when (saved) {
                    is ClaimReportOutcome.NotSaved -> FeedbackEvent.ACTION_REFUSED
                    is ClaimReportOutcome.Unknown -> null
                    else -> FeedbackEvent.TIMESHEET_SAVED
                },
            )
            when (saved) {
                is ClaimReportOutcome.Saved -> draw(saved.report, nameOf(claims, saved.report), words, visit)
                ClaimReportOutcome.SavedNotReadBack -> made(null, visit)
                is ClaimReportOutcome.NotSaved -> _ui.update { it.copy(busy = false, notice = notice(saved.outcome) { generate(claims, kind, start, end, words) }) }
                // Not a failure: Generate may be pressed again, for the same report.
                is ClaimReportOutcome.Unknown -> _ui.update { it.copy(busy = false, notice = ClaimNotice.Text(saved.message)) }
            }
        }
    }

    /** Share a saved report again (Past PAYE payruns' saved reports). */
    fun share(row: ClaimReportRow, words: ClaimWords) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, sharing = row.id, notice = null) }
        val visit = visits
        sharing = scope.launch { draw(row.report, row.generatedByName, words, visit) }
    }

    /** The saved report being drawn ([share]). */
    private var sharing: Job? = null

    private suspend fun draw(report: JsonObject, generatedByName: String?, words: ClaimWords, visit: Int) = made(pdf.make(report, generatedByName, words), visit)

    /**
     * The PDF of a saved report, or null when it could not be made: `payeClaimReportNotice`'s words, and the share sheet. Not once
     * the page it was asked on ([visit]) has closed: the report is saved and listed, and nothing opens by itself at the next visit.
     */
    private suspend fun made(pdf: ClaimPdf?, visit: Int) {
        val words = engine.payeClaimReportNotice(pdf != null, pdf?.notDrawn ?: 0)
        _ui.update {
            it.savedOn(visit).copy(
                busy = false, sharing = null,
                notice = words?.let(ClaimNotice::Text) ?: ClaimNotice.PdfFailed.takeIf { pdf == null },
                share = pdf?.takeIf { visit == visits }?.let { made -> SharedFile(made.file, "application/pdf") },
            )
        }
    }

    /**
     * A save waiting for the server (known issue #128; owner decision 17 Nov): the page stays busy with the amber note,
     * red after about 90 s, until the server answers; then the note goes and the answer is shown as usual.
     */
    private suspend fun <T> awaitServer(confirmation: ServerConfirmation<T>): T {
        _ui.update { it.copy(notice = ClaimNotice.WaitingForServer(ServerWaitState.WAITING)) }
        val late = followServerAnswer(confirmation) {
            _ui.update { if (it.notice is ClaimNotice.WaitingForServer) it.copy(notice = ClaimNotice.WaitingForServer(ServerWaitState.NOT_CONFIRMED)) else it }
        }
        _ui.update { if (it.notice is ClaimNotice.WaitingForServer) it.copy(notice = null) else it }
        return late
    }

    fun shared() = _ui.update { it.copy(share = null) }

    /** A waiting-for-the-server note stays until the server answers (known issue #128). */
    fun dismissNotice() = _ui.update { if (it.notice is ClaimNotice.WaitingForServer) it else it.copy(notice = null) }

    /** The report's maker, as the roster names them: the signed-in person, who just made it. */
    private suspend fun nameOf(claims: PayeClaims, report: JsonObject): String? {
        val by = report.text("generatedBy") ?: return null
        val row = claims.approverRoster.firstOrNull { it.text("id").equals(by, ignoreCase = true) } ?: return null
        return editor.personName(row)
    }

    private fun notice(outcome: ClaimOutcome, retry: () -> Unit): ClaimNotice = when (outcome) {
        is ClaimOutcome.Offline -> ClaimNotice.Text(outcome.message)
        is ClaimOutcome.Refused -> ClaimNotice.Text(outcome.message)
        ClaimOutcome.RulesUnavailable -> ClaimNotice.RulesUnavailable(retry)
        is ClaimOutcome.Failed -> outcome.message?.takeIf { it.isNotBlank() }?.let { ClaimNotice.Text(it) } ?: ClaimNotice.Failed
        ClaimOutcome.Saved -> ClaimNotice.Failed
        is ClaimOutcome.SavedWithMessage -> ClaimNotice.Text(outcome.message)
        is ClaimOutcome.WaitingForServer -> ClaimNotice.WaitingForServer(ServerWaitState.WAITING)
    }
}

/**
 * Why a claim's save or approval was not kept, in the words its page would have shown, for the app to say once that page has
 * gone; [about]: the claim's title, or whose claims they are. Null: it was kept.
 */
internal fun ClaimOutcome.lateReason(about: String?): LateReason? {
    val name = about?.trim()?.ifEmpty { null }
    return when (this) {
        ClaimOutcome.Saved, is ClaimOutcome.SavedWithMessage, is ClaimOutcome.WaitingForServer -> null
        is ClaimOutcome.Offline -> LateReason.Words(message, name)
        is ClaimOutcome.Refused -> LateReason.Words(message, name)
        ClaimOutcome.RulesUnavailable -> LateReason.NoRules(name)
        is ClaimOutcome.Failed -> message?.takeIf(String::isNotBlank)?.let { LateReason.Words(it, name) } ?: LateReason.Own(R.string.pay_claims_failed, name)
    }
}

/** The lists [closed] start again, their pages having closed; what another one said after its page had closed waits for that page. */
internal fun Map<String, ClaimsController>.startAgain(closed: Set<String>) = forEach { (key, claims) -> if (key in closed) claims.startAgain() }
