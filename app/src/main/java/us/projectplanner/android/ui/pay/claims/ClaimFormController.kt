package us.projectplanner.android.ui.pay.claims

import us.projectplanner.android.R
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.ClaimOutcome
import us.projectplanner.android.data.PayeClaimActions
import us.projectplanner.android.data.PayeClaimEditor
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.PayeClaimKinds
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.PayeClaims
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.currencySymbol
import us.projectplanner.android.rulebook.formatPayePayrunDay
import us.projectplanner.android.rulebook.payeClaimEditDraft
import us.projectplanner.android.rulebook.payeClaimEvidenceMax
import us.projectplanner.android.rulebook.priceWorkApproverCandidates
import us.projectplanner.android.rulebook.priceWorkJobNumberMax
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import java.io.File
import us.projectplanner.android.ui.session.SendTurn

/** One approver the form offers (`priceWorkApproverCandidates`): id, name and level (`admin` / `manager`). */
data class Approver(val id: String, val name: String, val level: String)

/** What is typed into the Add / Edit form (iOS `AddPayeClaimSheet`'s fields). Days are `YYYY-MM-DD`. */
@Serializable
data class ClaimFields(
    val title: String = "",
    val details: String = "",
    val jobNumber: String = "",
    val from: String = "",
    val to: String = "",
    val approver: String = "",
    val amount: String = "",
    /** A timesheet's price work only: "Manager who agreed this", typed or picked from the names offered. */
    val agreedManager: String = "",
    /** A timesheet's price work only: "Add end date" is on (then [to] is the end date, '' until one is chosen). */
    val hasEnd: Boolean = false,
)

/** The rulebook's words under each field of a timesheet's entry (`timesheetEntryDraft`); null: nothing wrong there. */
data class ClaimFieldErrors(
    val jobNumber: String? = null,
    val amount: String? = null,
    val date: String? = null,
    val endDate: String? = null,
    val evidence: String? = null,
)

/** What the rulebook says about the form as typed: the first thing missing, the words by field, and what to offer. */
data class ClaimFormCheck(
    val error: String?,
    val errors: ClaimFieldErrors = ClaimFieldErrors(),
    val jobNumbers: List<String> = emptyList(),
    val managers: List<String> = emptyList(),
)

/** The form's state. Null [approvers] or [evidenceMax]: the rulebook gave no answer. */
data class ClaimFormUi(
    val editing: JsonObject?,
    val fields: ClaimFields,
    /** Saved evidence kept on an edit. */
    val kept: List<JsonObject>,
    /** Picked, uploaded on Add / Save. */
    val pending: List<PendingClaimEvidence>,
    val approvers: List<Approver>?,
    val evidenceMax: Int?,
    /** `priceWorkValidationError` / `expenseValidationError` before upload; null when the draft may be saved. */
    val draftError: String? = null,
    /** The draft check had no answer. */
    val draftUnavailable: Boolean = false,
    /** A photo or file that could not be added (the rulebook's words), shown on the Evidence card. */
    val evidenceError: String? = null,
    /**
     * Picked before Android closed the app and gone from the phone since: said on the Evidence card and right above Save, so
     * nothing goes in without its receipt unseen, until each has been added again. Only a pick whose picker was
     * opened with this line showing counts as one added again ([ClaimFormActions.pickerOpened]).
     */
    val picksGone: Int = 0,
    /** Picks still being copied, checked or cleaned ([ClaimFormActions.addEvidence]): Save waits for them. */
    val addingEvidence: Int = 0,
    /**
     * The evidence check had no answer: "Couldn't load the rules — try again" on the Evidence card (iOS shows its
     * evidence message there too), never the form's [notice], so it can't replace a waiting-for-the-server note.
     */
    val evidenceRetry: (() -> Unit)? = null,
    /** Upload progress while saving: (done, total); (total, total) while the document is written. */
    val saving: Pair<Int, Int>? = null,
    val notice: ClaimNotice? = null,
    val done: Boolean = false,
    /** `formatPayePayrunDay` of the From and To days ("Tue 1 Dec"). */
    val fromText: String = "",
    val toText: String = "",
    /** `OFFLINE_ONLINE_ONLY_MESSAGE` while `offlineAvailability` blocks Add / Save ([ClaimFormWork.gate]). */
    val offlineMessage: String? = null,
    /** The last check's words by field and what it offers ([ClaimFormCheck]); a timesheet's entry only. */
    val check: ClaimFormCheck = ClaimFormCheck(null),
    /** The organisation's currency code and `currencySymbol`, beside the amount; "" when a timesheet's entry. */
    val currency: String = "",
    val currencySymbol: String = "",
    /** `PRICE_WORK_JOB_NUMBER_MAX`: the job number stops there as it is typed. */
    val jobNumberMax: Int? = null,
    /** The item being edited has been approved or rejected, so saving changes sends it back (`payeClaimReviewState`). */
    val reviewed: Boolean = false,
    /** The same kind of thing is still being saved from the page this one stands for ([us.projectplanner.android.ui.session.SendTurn]): nothing to fill in until then. */
    val waitsForEarlier: Boolean = false,
    /** That one is sent, and the server has not answered: said as on its own form. */
    val earlierWait: ServerWaitState? = null,
) {
    /** iOS shows the rulebook's message once the person has started (a name or an amount typed). */
    val shownError: String? get() = if (started) draftError else null
    val started: Boolean get() = fields.title.isNotEmpty() || fields.amount.isNotEmpty()
    /**
     * Saved on this phone, waiting for the server (known issue #128): Save and Add evidence are off. The text fields,
     * days, approver rows and the evidence's Remove buttons stay active, as on iOS (owner decision 14 Dec); the late
     * Saved closes the form with the draft that was sent.
     */
    val waitingForServer: Boolean get() = notice is ClaimNotice.WaitingForServer
    val canSave: Boolean get() = !done && !waitsForEarlier && answered && draftError == null && !draftUnavailable && saving == null && offlineMessage == null && !waitingForServer && addingEvidence == 0
    val evidenceCount: Int get() = kept.size + pending.size
    /** The rulebook gave the form its approvers and its limit; without them there is only Try again ([ClaimFormActions.startAgain]). */
    val answered: Boolean get() = approvers != null && evidenceMax != null
    /**
     * Also while saving or waiting for the server, as iOS's Add evidence buttons, never disabled (`ClaimEvidenceEditor.swift:63–96`;
     * owner decision 14 Dec, match the iPhone). A pick added then is not part of the save under way (iOS uploads the
     * `evidence` copied at Save, `PayeClaimsViews.swift:1126–1131`).
     */
    val canAddEvidence: Boolean get() = evidenceMax != null && evidenceCount < evidenceMax
}

/**
 * What the Add / Edit form asks of its controller ([ClaimFormController]): split out so a screen test can stand in for
 * it (`ClaimFormDialogTest`). Every answer behind these stays the rulebook's, asked by the controller.
 */
interface ClaimFormActions {
    fun edit(change: (ClaimFields) -> ClaimFields)
    /** A camera, picker or audit list was opened from this form: what it brings may stand for a pick that is gone ([ClaimFormUi.picksGone]). */
    fun pickerOpened()
    /**
     * [bring] copies, moves or draws one piece (null: it could not, and has said why with the function it is given); then it is
     * checked and kept. All of it with the form and not with the page, which Android makes again when the phone is turned: a
     * photo on its way was lost then. Save is off from here on, so it never starts without a pick that is still on its way.
     */
    fun addEvidence(bring: suspend (refused: (String) -> Unit) -> PendingClaimEvidence?)
    /** Asks for the approvers and the evidence limit again, with everything typed and picked still there ([ClaimFormUi.answered]). */
    fun startAgain()
    suspend fun mayCopy(fileName: String, declaredType: String?, sizeBytes: Long): Boolean
    fun evidenceRefused(message: String)
    /** "Stop waiting": the form goes on without the photos and files on their way. */
    fun stopWaiting()
    fun removeKept(entry: JsonObject)
    fun removePending(piece: PendingClaimEvidence)
    fun save()
}

/**
 * What one Add / Edit form is for: its rules and its save. [PayeClaimFormWork] is a PAYE claim's, `OwnEntryFormWork` a
 * timesheet's price work and expenses. Each answer is the rulebook's.
 */
interface ClaimFormWork {
    /** The form as it opens for [editing] (null: Add). Null approvers and evidence limit: no rulebook answer. */
    suspend fun start(editing: JsonObject?): ClaimFormUi

    /** Whether the save may be pressed now (`offlineAvailability`). */
    suspend fun gate(): ActionGate

    /** The form as typed with [evidenceCount] pieces of evidence; null: no rulebook answer. */
    suspend fun check(fields: ClaimFields, evidenceCount: Int): ClaimFormCheck?

    /** `formatPayePayrunDay`: "Tue 1 Dec". */
    suspend fun dayText(dayKey: String): String?

    /** The check of one file as it was picked, before its photo is redrawn. */
    suspend fun checkPick(source: UploadSource): UploadCheckResult

    /** The check of one file as it will be uploaded. */
    suspend fun checkEvidence(source: UploadSource): UploadCheckResult

    suspend fun checkEvidenceBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult?

    /** False while the save cannot even start (a PAYE claim without the organisation's currency). */
    val maySave: Boolean get() = true

    /** Whether the save that has just been answered could not keep what was typed, because somebody else changed the same thing: the page behind says so. */
    val lost: Boolean get() = false

    /** What to read about the save that has just gone through, once no page is there to show it (a signature that went with it). */
    val savedNote: String? get() = null

    /** One at a time of these for a person and company, over pages opened again ([us.projectplanner.android.ui.session.PageSends.turn]). */
    val sendKind: String

    /** What a save of the form opened for [editing] changes; null: it adds something. */
    fun sends(editing: JsonObject?): String?

    /**
     * Uploads [ui]'s picks, then writes the form [latest] gives once they are uploaded (iOS builds its draft after the upload,
     * `PayeClaimsViews.swift:1137–1150`).
     */
    suspend fun save(ui: ClaimFormUi, latest: () -> ClaimFormUi, onUpload: (done: Int, total: Int) -> Unit): ClaimOutcome
}

/** `payeClaimReviewState`'s state of an item nobody has decided on since it was last saved. */
private const val NEEDS_REVIEW = "needsReview"

/** Add Price Work / Add Expense and Edit of a PAYE claim (iOS `AddPayeClaimSheet`), through [PayeClaimEditor]. */
class PayeClaimFormWork(
    private val engine: RulebookEngine,
    private val editor: PayeClaimEditor,
    private val session: Session,
    private val kind: String,
    /** The page's latest claims (subject, approvers, currency, range); the screen passes each update. */
    var claims: PayeClaims,
) : ClaimFormWork {
    override val sendKind: String get() = "claim/$kind"

    override fun sends(editing: JsonObject?): String? = editing?.text("id")

    private val priceWork get() = kind == PayeClaimKinds.PRICE_WORK

    /** Empty for Add (from today when the range holds it), or [editing]'s values (`payeClaimEditDraft`). */
    override suspend fun start(editing: JsonObject?): ClaimFormUi {
        val approvers = if (priceWork) {
            engine.priceWorkApproverCandidates(claims.subject, claims.approverRoster, session.organizationId)
                ?.map { Approver(it.text("id").orEmpty(), it.text("name").orEmpty(), it.text("level").orEmpty()) }
        } else {
            emptyList()
        }
        val max = engine.payeClaimEvidenceMax()
        var fields = ClaimFields(from = claims.defaultDay, to = claims.defaultDay)
        var kept = emptyList<JsonObject>()
        if (editing != null) {
            val draft = engine.payeClaimEditDraft(editing) ?: return ClaimFormUi(editing, fields, kept, emptyList(), null, null)
            val start = draft.text("startDate") ?: draft.text("date").orEmpty()
            fields = ClaimFields(
                title = draft.text("title").orEmpty(),
                details = draft.text("details").orEmpty(),
                jobNumber = draft.text("jobNumber").orEmpty(),
                from = start,
                to = draft.text("endDate") ?: start,
                approver = draft.text("approvedByUserId").orEmpty(),
                // The stored number as text, as the rulebook reads a typed amount.
                amount = (draft["amount"] as? JsonPrimitive)?.content.orEmpty(),
            )
            kept = (draft["evidence"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        }
        val currency = claims.currency.orEmpty()
        return ClaimFormUi(
            editing, fields, kept, emptyList(), approvers, max,
            currency = currency,
            currencySymbol = currency.takeIf(String::isNotEmpty)?.let { engine.currencySymbol(it) }.orEmpty(),
            jobNumberMax = engine.priceWorkJobNumberMax(),
            reviewed = editing != null && claims.rows.any { it.id == editing.text("id") && it.reviewState != NEEDS_REVIEW },
        )
    }

    override suspend fun gate(): ActionGate = editor.gate(PayeClaimActions.SAVE)

    /** The draft as the rulebook reads it (iOS `AddPayeClaimSheet.submit`'s `draft`), without its evidence. */
    private fun draft(f: ClaimFields): JsonObject = JsonObject(
        if (priceWork) {
            mapOf(
                "title" to JsonPrimitive(f.title), "details" to JsonPrimitive(f.details), "jobNumber" to JsonPrimitive(f.jobNumber),
                "startDate" to JsonPrimitive(f.from), "endDate" to JsonPrimitive(f.to),
                "approvedByUserId" to JsonPrimitive(f.approver), "amount" to JsonPrimitive(f.amount),
            )
        } else {
            mapOf(
                "title" to JsonPrimitive(f.title), "details" to JsonPrimitive(f.details), "jobNumber" to JsonPrimitive(f.jobNumber),
                "date" to JsonPrimitive(f.from), "amount" to JsonPrimitive(f.amount),
            )
        },
    )

    override suspend fun check(fields: ClaimFields, evidenceCount: Int): ClaimFormCheck? =
        editor.draftError(kind, draft(fields), evidenceCount, claims.subject, claims.approverRoster, session.organizationId)?.let { ClaimFormCheck(it.value) }

    override suspend fun dayText(dayKey: String): String? = engine.formatPayePayrunDay(dayKey)

    override suspend fun checkPick(source: UploadSource): UploadCheckResult = editor.checkPick(source)

    override suspend fun checkEvidence(source: UploadSource): UploadCheckResult = editor.checkEvidence(source)

    override suspend fun checkEvidenceBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        editor.checkEvidenceBeforeCopy(fileName, declaredType, sizeBytes)

    override val maySave: Boolean get() = claims.currency != null

    override suspend fun save(ui: ClaimFormUi, latest: () -> ClaimFormUi, onUpload: (done: Int, total: Int) -> Unit): ClaimOutcome {
        val claims = claims
        return editor.save(
            session, kind, ui.editing, draft(ui.fields), ui.kept, ui.pending, claims.subject, claims.approverRoster,
            claims.currency ?: return ClaimOutcome.RulesUnavailable,
            afterUploads = { latest().let { now -> draft(now.fields) to now.kept } }, onUpload = onUpload,
        )
    }
}

/**
 * The Add / Edit form of a price work or expense line (iOS `AddPayeClaimSheet` and `TimesheetMoneyEntrySheet`,
 * `ClaimEvidenceEditor`). It keeps what is typed and picked; the checks, the stored fields and the evidence checks are the
 * rulebook's, asked through its [ClaimFormWork]. Nothing is uploaded until Add / Save.
 *
 * Every picked photo (camera, library or Files) is redrawn as the rulebook says by [prepare] once its type has been read,
 * and named [photoName] as iOS names it; a PDF is kept as picked. A site audit copy, which Android draws itself, is not
 * touched. Kept in the view model by page, so the form and a save in progress outlive a rotation or the camera recreating
 * the activity; the page itself keeps what is typed and picked for when Android closes the app ([filled]).
 */
class ClaimFormController(
    private val work: ClaimFormWork,
    private val scope: CoroutineScope,
    /** [ClaimEvidencePhotoMaker.prepare] in the app; a fake in tests. Given the pick and the type read from its bytes. */
    private val prepare: suspend (source: UploadSource, contentType: String) -> PreparedEvidence,
    /** "Photo 2": the name of the photo that will be the form's nth piece of evidence. */
    private val photoName: (Int) -> String,
    /**
     * The words for a picked file the rulebook could not check before it was copied: iOS's `uploadNoAnswerMessage`
     * ("This file could not be checked. Try again.", shown on its evidence card with no retry button). Nothing was
     * copied, so "Try again" means picking the file again.
     */
    private val fileNotChecked: String,
    /**
     * Where a save runs, uploads included: it goes on to its end when the page's model goes with the person's access or their
     * company ([us.projectplanner.android.ui.session.PageSends]; known issue #1695), and the form opened after it waits for it.
     */
    private val sends: SendTurn,
    /** Why a save was not kept, once its form has closed or its page's model has gone: the app says it then. Also that one was, for a model that has gone. */
    private val late: (LateReason) -> Unit = {},
) : ClaimFormActions {
    private val _ui = MutableStateFlow<ClaimFormUi?>(null)
    /** Null while the form is closed (or still loading the rulebook's answers). */
    val ui: StateFlow<ClaimFormUi?> = _ui
    private var checking: Job? = null
    private var saving: Job? = null
    /** The send the form stands for: its own, or the one it waits for. */
    private var stands: SendTurn.Going? = null
    /** Counts closes, so a late server answer for a closed form is not shown on the next one. */
    private var opened = 0
    /** Counts "Stop waiting", so a pick that was no longer waited for is not added when it comes. */
    private var stops = 0
    /** Which form, and which wait of it, a pick belongs to. */
    private fun wait() = opened to stops
    /** Picks whose check had no rulebook answer, kept for the Evidence card's Try again ([ClaimFormUi.evidenceRetry]). */
    private val held = mutableListOf<Held>()

    /** A held pick; [forGone]: its picker was opened with the line about a missing pick showing. */
    private class Held(val piece: PendingClaimEvidence, val forGone: Boolean)

    /**
     * The last picker was opened with the line about a missing pick already showing, so what it brings may stand for that pick. The
     * photo whose camera was open when the pick went missing does not. Kept with the form ([Filled]): Android may close the app
     * behind this picker too, and what it brings then still counts.
     */
    private var forGone = false
    /** The form has its first values: the rulebook's answer ([ClaimFormWork.start]) or what the page kept. */
    private var begun = false
    /**
     * Picks removed while a save was uploading: the save still uploads them (it took its copy at Save, as iOS), so their
     * files are deleted only once that save is over ([removePending]).
     */
    private val removedWhileSaving = mutableListOf<PendingClaimEvidence>()

    @Serializable
    private data class Filled(val editing: JsonObject?, val fields: ClaimFields, val kept: List<JsonObject>, val pending: List<FilledPick>, val gone: Int = 0, val forGone: Boolean = false)

    @Serializable
    private data class FilledPick(val file: FilledFile, val label: String, val kind: String, val audit: JsonObject?)

    companion object {
        /** The picked files [filled] kept: for a form given up before it could open again, whose picks nothing else deletes. */
        fun picksIn(filled: String): List<File> = readFilled<Filled>(filled)?.pending.orEmpty().map { File(it.file.path) }
    }

    /** What the page keeps for when Android closes the app; null while the form is closed, being saved or saved, or before its first values came. */
    fun filled(): String? = _ui.value?.takeIf { begun && it.saving == null && !it.waitingForServer && !it.done }?.let { ui ->
        Filled(ui.editing, ui.fields, ui.kept, ui.pending.map { FilledPick(FilledFile.of(it.source), it.label, it.kind, it.audit) }, ui.picksGone, forGone).asFilled()
    }

    /**
     * Opens the form again as [filled] left it, a picked file that is gone from the phone left out and said ([ClaimFormUi.picksGone]). False when it can't be
     * read; a form already open stays as it is (the phone was only turned).
     */
    fun reopen(filled: String): Boolean {
        if (_ui.value != null) return true
        val before = readFilled<Filled>(filled) ?: return false
        openAs(before.editing, before)
        return true
    }

    /** Opens the form: empty for Add, or [editing]'s values ([ClaimFormWork.start]). */
    fun open(editing: JsonObject?) = openAs(editing, before = null)

    private fun openAs(editing: JsonObject?, before: Filled?) {
        // A new form: anything still running for an earlier one (a pick, a count, a server answer) is not this one's.
        opened++
        forGone = before?.forGone == true
        begun = before != null
        scope.launch {
            val start = work.start(editing)
            begun = begun || start.answered
            _ui.value = if (before == null) start else {
                val here = before.pending.mapNotNull { pick -> pick.file.source()?.let { PendingClaimEvidence(it, pick.label, pick.kind, pick.audit) } }
                start.copy(fields = before.fields, kept = before.kept, pending = here, picksGone = before.gone + before.pending.size - here.size)
            }
            waitForEarlier()
            recheck()
            refreshGate()
        }
    }

    /**
     * The page was opened again while its earlier form was still being saved: this one shows that and takes nothing until it is over.
     * Saved: the form closes, as it would have there, with the new line on the page; not saved: it is this one's turn, and the app says why.
     */
    private fun waitForEarlier() {
        val earlier = sends.left(scope) ?: return
        val form = opened
        stands = earlier
        _ui.update { it?.copy(waitsForEarlier = true) }
        scope.launch {
            val waits = launch { earlier.serverWait.collect { wait -> if (form == opened) _ui.update { it?.copy(earlierWait = wait) } } }
            val saved = earlier.ended()
            waits.cancel()
            if (form != opened) return@launch
            _ui.update { it?.copy(waitsForEarlier = false, earlierWait = null, done = saved && earlier.what == work.sends(it.editing)) }
            if (_ui.value?.done == false) waitForEarlier()
        }
    }

    override fun startAgain() {
        val asked = opened
        val shown = _ui.value ?: return
        if (shown.answered) return
        scope.launch {
            val start = work.start(shown.editing)
            if (asked != opened) return@launch
            _ui.update { now ->
                when {
                    now == null || now.answered -> now
                    // Nothing was read before, so there is nothing of the person's to keep.
                    !begun -> start.copy(waitsForEarlier = now.waitsForEarlier, earlierWait = now.earlierWait, done = now.done)
                    else -> start.copy(
                        waitsForEarlier = now.waitsForEarlier, earlierWait = now.earlierWait, done = now.done,
                        fields = now.fields, kept = now.kept, pending = now.pending, picksGone = now.picksGone,
                        addingEvidence = now.addingEvidence, evidenceError = now.evidenceError, evidenceRetry = now.evidenceRetry,
                    )
                }
            }
            begun = begun || start.answered
            recheck()
            refreshGate()
        }
    }

    /**
     * Closes the form. A save still uploading is cancelled with it (the editor deletes what it uploaded); once the
     * document write is sent it may still land, as Firestore keeps it.
     */
    fun close() {
        if (!gone) stands?.formClosed()
        saving?.cancel()
        deletePicks(takePicks())
    }

    /** Ends the form; what it answers is every pick that was still its own. */
    private fun takePicks(): List<PendingClaimEvidence> {
        opened++
        saving = null
        stands = null
        val picks = _ui.value?.pending.orEmpty() + held.map { it.piece } + removedWhileSaving
        held.clear()
        removedWhileSaving.clear()
        _ui.value = null
        return picks
    }

    /** The page's model has gone: its form is not on any page any more. */
    private val gone: Boolean get() = !scope.isActive

    /**
     * A save of the form [form] is over after the page's model had gone, however it ended, or signing out stopped it: nothing keeps
     * that form ([filled] says nothing while it is saved), so its picks go with it. At once, as nothing started here now would run.
     */
    private suspend fun overOnceGone(form: Int) {
        if ((gone || !currentCoroutineContext().isActive) && form == opened) takePicks().forEach { it.source.file.delete() }
    }

    /** The picked files are the form's own temporary copies (camera, picker, audit copy): gone once not needed. */
    private fun deletePicks(pieces: List<PendingClaimEvidence>) {
        if (pieces.isEmpty()) return
        scope.launch(Dispatchers.IO) { pieces.forEach { it.source.file.delete() } }
    }

    /** Asks `offlineAvailability` again ([ClaimFormWork.gate]; call when the connection changes). */
    fun refreshGate() {
        scope.launch {
            val message = (work.gate() as? ActionGate.Disabled)?.message
            _ui.update { it?.copy(offlineMessage = message) }
        }
    }

    override fun edit(change: (ClaimFields) -> ClaimFields) {
        _ui.update { it?.copy(fields = change(it.fields)) }
        recheck()
    }

    override fun addEvidence(bring: suspend (refused: (String) -> Unit) -> PendingClaimEvidence?) {
        val form = wait()
        val forGone = forGone
        countAdding(form, +1)
        scope.launch {
            try {
                val piece = bring { message -> if (form == wait()) evidenceRefused(message) }
                when {
                    piece == null -> Unit
                    // The form was closed or stopped waiting meanwhile: its pick is not wanted, by the next form either.
                    form != wait() -> deletePicks(listOf(piece))
                    else -> add(piece, forGone)
                }
            } finally {
                countAdding(form, -1)
            }
        }
    }

    override fun pickerOpened() {
        forGone = (_ui.value?.picksGone ?: 0) > 0
    }

    /**
     * Checks one picked file (`uploadAllowed` for claim evidence, `photoPrepareRefusal` for a photo), redraws a photo and
     * keeps it. A file that is refused, or cannot be redrawn, is deleted.
     */
    private fun add(piece: PendingClaimEvidence, forGone: Boolean) {
        // While saving or waiting, a pick joins the form but not the save under way (it uploads the picks taken at Save),
        // as on iOS; if that save ends the form, the pick goes with it ([close]).
        // No form open (closed while the screen was still copying it): the pick is not wanted (#185 review).
        if (_ui.value == null) {
            deletePicks(listOf(piece))
            return
        }
        val form = wait()
        countAdding(form, +1)
        scope.launch {
            try {
                checkPick(piece, form, forGone)
            } finally {
                countAdding(form, -1)
            }
            recheck()
        }
    }

    /** Checks one pick (`uploadAllowed` / `photoPrepareRefusal`), gets it ready and keeps it, for the form [form]. */
    private suspend fun checkPick(piece: PendingClaimEvidence, form: Pair<Int, Int>, forGone: Boolean) {
        val checked = if (piece.audit != null) work.checkEvidence(piece.source) else work.checkPick(piece.source)
        // The form was closed or stopped waiting meanwhile: its pick is not wanted.
        if (form != wait()) {
            deletePicks(listOf(piece))
            return
        }
        when (checked) {
            is UploadCheckResult.Allowed -> {
                val ready = if (piece.audit != null) PreparedEvidence.Ready(piece.source, redrawn = false) else prepare(piece.source, checked.contentType)
                val made = (ready as? PreparedEvidence.Ready)?.takeIf { it.redrawn }?.let { piece.copy(source = it.source) }
                if (form != wait()) return deletePicks(listOfNotNull(piece, made))
                when (ready) {
                    is PreparedEvidence.Ready -> {
                        if (made != null) deletePicks(listOf(piece))
                        _ui.update {
                            it?.copy(
                                pending = it.pending + (made?.named(it.evidenceCount) ?: piece), evidenceError = null,
                                picksGone = if (forGone) (it.picksGone - 1).coerceAtLeast(0) else it.picksGone,
                            )
                        }
                    }
                    is PreparedEvidence.Refused -> {
                        deletePicks(listOf(piece))
                        _ui.update { it?.copy(evidenceError = ready.message) }
                    }
                    PreparedEvidence.RulesUnavailable -> hold(Held(piece, forGone))
                }
            }
            is UploadCheckResult.Refused -> {
                deletePicks(listOf(piece))
                _ui.update { it?.copy(evidenceError = checked.message) }
            }
            UploadCheckResult.RulesUnavailable -> hold(Held(piece, forGone))
        }
    }

    /** A photo picked from Files is a photo like any other: "Photo n" (iOS `addFile` → `addPhoto`). */
    private fun PendingClaimEvidence.named(count: Int) = if (kind == "photo") this else copy(label = photoName(count + 1), kind = "photo")

    /** Picks on their way: Save waits while any is (#179 review: a photo taken just before Save). */
    private fun countAdding(form: Pair<Int, Int>, by: Int) {
        if (form == wait()) _ui.update { it?.copy(addingEvidence = (it.addingEvidence + by).coerceAtLeast(0)) }
    }

    /**
     * Keeps [pick] for the Evidence card's "Couldn't load the rules — try again". Never the form's notice, so
     * a waiting-for-the-server note stays with its locks (#179 review).
     */
    private fun hold(pick: Held) {
        held += pick
        _ui.update { it?.copy(evidenceRetry = ::retryHeld) }
    }

    /** Try again: checks the held picks again. */
    private fun retryHeld() {
        val picks = held.toList()
        held.clear()
        _ui.update { it?.copy(evidenceRetry = null) }
        picks.forEach { add(it.piece, it.forGone) }
    }

    /**
     * Before copying a picked file whose size the picker gave: false (with the rulebook's refusal shown) when
     * `uploadAllowed` already refuses it, e.g. over 10 MB.
     */
    override suspend fun mayCopy(fileName: String, declaredType: String?, sizeBytes: Long): Boolean =
        when (val checked = work.checkEvidenceBeforeCopy(fileName, declaredType, sizeBytes)) {
            null, is UploadCheckResult.Allowed -> true
            is UploadCheckResult.Refused -> {
                _ui.update { it?.copy(evidenceError = checked.message) }
                false
            }
            UploadCheckResult.RulesUnavailable -> {
                // Nothing was copied, so there is no Try again row: the Evidence card shows iOS's words, meaning pick
                // the file again (never the form's notice, #179 review; never a Try again that does nothing, #185 review).
                _ui.update { it?.copy(evidenceError = fileNotChecked) }
                false
            }
        }

    override fun stopWaiting() {
        stops++
        _ui.update { it?.copy(addingEvidence = 0) }
    }

    /** A refusal found before a file existed (a site audit copy that could not be drawn). */
    override fun evidenceRefused(message: String) = _ui.update { it?.copy(evidenceError = message) }

    /**
     * Remove works while saving or waiting for the server too, as iOS's evidence rows (`ClaimEvidenceEditor.swift:51–59`,
     * never disabled; owner decision 14 Dec). A kept entry removed during the upload is left out of the save, which reads
     * the kept evidence after its uploads, as iOS (`PayeClaimsViews.swift:1137–1150`).
     */
    override fun removeKept(entry: JsonObject) {
        _ui.update { it?.copy(kept = it.kept - entry) }
        recheck()
    }

    /**
     * As [removeKept], but a pick removed during the upload is still saved, as on iOS: the save uploads the picks taken at
     * Save (iOS's `evidence` value copy, `PayeClaimsViews.swift:1131`). Its file is kept until that save is over.
     */
    override fun removePending(piece: PendingClaimEvidence) {
        _ui.update { it?.copy(pending = it.pending - piece) }
        if (saving?.isActive == true) removedWhileSaving += piece else deletePicks(listOf(piece))
        recheck()
    }

    /** A waiting-for-the-server note stays until the server answers (known issue #128). */
    fun dismissNotice() = _ui.update { if (it?.notice is ClaimNotice.WaitingForServer) it else it?.copy(notice = null) }

    private fun recheck() {
        val ui = _ui.value ?: return
        checking?.cancel()
        checking = scope.launch {
            val answer = work.check(ui.fields, ui.evidenceCount)
            val fromText = ui.fields.from.takeIf(String::isNotBlank)?.let { work.dayText(it) }.orEmpty()
            val toText = ui.fields.to.takeIf(String::isNotBlank)?.let { work.dayText(it) }.orEmpty()
            _ui.update { current ->
                if (current == null || current.fields != ui.fields || current.evidenceCount != ui.evidenceCount) current
                else current.copy(
                    draftError = answer?.error, draftUnavailable = answer == null, check = answer ?: ClaimFormCheck(null), fromText = fromText, toText = toText,
                )
            }
        }
    }

    /**
     * Add / Save changes: uploads the picks taken now, then writes the form as it is once they are uploaded (title, approver,
     * kept evidence: iOS builds its draft after the upload, `PayeClaimsViews.swift:1137–1150`). The form closes once the
     * server has it.
     */
    override fun save() {
        val ui = _ui.value ?: return
        if (!ui.canSave || !work.maySave) return
        _ui.update { it?.copy(saving = 0 to ui.pending.size, notice = null) }
        val form = opened
        val going = sends.begin(scope, work.sends(ui.editing))
        stands = going
        val sent = sends.launch {
            val outcome = try {
                work.save(ui, latest = { _ui.value ?: ui }) { done, total -> _ui.update { it?.copy(saving = done to total) } }
            } finally {
                overOnceGone(form)
                // A cancelled or failed save never leaves the form stuck on "Uploading…".
                _ui.update { it?.copy(saving = null) }
                // The upload is over: the picks removed meanwhile can go.
                deletePicks(removedWhileSaving.toList())
                removedWhileSaving.clear()
            }
            if (outcome.kept) going.saved = true
            if (gone && outcome !is ClaimOutcome.WaitingForServer) tellLate(outcome, ui) else show(outcome, ui, going)
        }
        going.runs(sent)
        saving = sent
    }

    private val ClaimOutcome.kept: Boolean get() = this == ClaimOutcome.Saved || this is ClaimOutcome.SavedWithMessage

    /**
     * The form is closed, or its page has gone with the person's access (known issue #1341): a refusal is told; that it was saved only
     * when the page has gone, as the page opened in its place was not there to see it (known issue #1695).
     */
    private fun tellLate(outcome: ClaimOutcome, ui: ClaimFormUi) {
        val why = outcome.lateReason(ui.fields.title) ?: (if (gone && outcome.kept) savedReason(ui.fields.title, outcome) else null) ?: return
        Feedback.play(FeedbackOutcomes.claimLine(outcome, work.lost))
        late(why)
    }

    /** "Saved" over the line's name, with what there is to read about it. */
    private fun savedReason(title: String, outcome: ClaimOutcome): LateReason =
        LateReason.Warning(R.string.variation_saved_title, listOfNotNull(title.trim(), (outcome as? ClaimOutcome.SavedWithMessage)?.message ?: work.savedNote).filter { it.isNotEmpty() }.joinToString("\n"))

    private fun show(outcome: ClaimOutcome, ui: ClaimFormUi, going: SendTurn.Going) {
        if (outcome is ClaimOutcome.WaitingForServer) {
            // Owner decision 17 Nov: stay on the form with the amber note, red after about 90 s. Followed apart from
            // the save job; the editor deals with the evidence after a late answer itself, app-wide, even once the form is closed.
            val form = opened
            going.serverWait.value = ServerWaitState.WAITING
            _ui.update { it?.copy(saving = null, notice = ClaimNotice.WaitingForServer(ServerWaitState.WAITING)) }
            val following = sends.launch {
                val answer = followServerAnswer(outcome.confirmation) {
                    going.serverWait.value = ServerWaitState.NOT_CONFIRMED
                    if (form == opened) _ui.update { if (it?.notice is ClaimNotice.WaitingForServer) it.copy(notice = ClaimNotice.WaitingForServer(ServerWaitState.NOT_CONFIRMED)) else it }
                }
                if (answer.kept) going.saved = true
                overOnceGone(form)
                if (form == opened && currentCoroutineContext().isActive) show(answer, ui, going) else tellLate(answer, ui)
            }
            going.runs(following)
            return
        }
        // Guide §4 `timesheetSaved`: a price work or expense line is saved (iOS `PayeClaimsViews` save).
        Feedback.play(FeedbackOutcomes.claimLine(outcome, work.lost))
        if (outcome == ClaimOutcome.Saved) deletePicks(ui.pending)
        _ui.update {
            it?.copy(
                saving = null,
                done = outcome == ClaimOutcome.Saved,
                notice = when (outcome) {
                    ClaimOutcome.Saved -> null
                    is ClaimOutcome.Offline -> ClaimNotice.Text(outcome.message)
                    is ClaimOutcome.Refused -> ClaimNotice.Text(outcome.message)
                    ClaimOutcome.RulesUnavailable -> ClaimNotice.RulesUnavailable { save() }
                    is ClaimOutcome.Failed -> outcome.message?.takeIf(String::isNotBlank)?.let { m -> ClaimNotice.Text(m) } ?: ClaimNotice.Failed
                    is ClaimOutcome.SavedWithMessage -> ClaimNotice.Text(outcome.message)
                    is ClaimOutcome.WaitingForServer -> ClaimNotice.WaitingForServer(ServerWaitState.WAITING)
                },
            )
        }
    }
}
