package us.projectplanner.android.ui.subcontractors

import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import us.projectplanner.android.data.DocumentOutcome
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorDocumentEditor
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.SubcontractorDocument
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.PickedFacts
import us.projectplanner.android.ui.files.PreparedPick
import us.projectplanner.android.ui.files.preparePick
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.files.whileWanted
import java.io.File
import us.projectplanner.android.ui.orgsettings.LogoRedraw

/**
 * The words the page uses that the rulebook has no export for yet. They are iOS's own, from
 * `FirebaseBackend+SubcontractorDocuments.swift` and `SubcontractorDocumentsSection.swift` (proposal P122, known issue #76).
 */
data class DocumentWords(
    /** "Not uploaded — " before the files that did not upload. */
    val notUploadedPrefix: String,
    /** An `invalid` add answer, or a platform failure with no words of its own. */
    val notSaved: String,
    /** "Couldn't load the rules — try again". */
    val rulesUnavailable: String,
    /** A photo the phone cannot read or draw again: never uploaded as picked (iOS `StorageUploadPolicy.photoReadFailedMessage`). */
    val photoUnreadable: String,
)

/**
 * One picked file, copied into the app's cache: [source] to upload, [name] as picked (stored and shown; a redrawn photo's
 * ends as the photo now is, iOS `subcontractorDocumentDisplayName`). [name] is
 * empty when the picker gave none: the rulebook's builder then names the entry itself (`subcontractorDocumentAddWriteFields`).
 */
data class PendingFile(val source: UploadSource, val name: String)

/** Files picked for one [kind] ([label]: "Insurance" / "RAMS"), with the optional expiry date chosen for all of them (iOS `SubcontractorDocumentPendingUpload`). */
data class PendingUpload(val kind: String, val label: String, val files: List<PendingFile>, val expiresOn: String? = null)

/** "Edit expiry" of one document: [saving] while it saves, [error] the words of a refusal (iOS `SubcontractorDocumentExpiryEdit`). */
data class ExpiryEdit(val kind: String, val document: SubcontractorDocument, val saving: Boolean = false, val error: String? = null)

/**
 * What the documents section shows besides the documents themselves: whether its actions work now ([gate]), the kind
 * uploading or whose picked files are being copied ([busyKind]), the red line under the section ([message]), and the two sheets ([pending], [editing]).
 */
data class DocumentsUiState(
    val gate: ActionGate? = null,
    val busyKind: String? = null,
    val message: String? = null,
    val pending: PendingUpload? = null,
    val uploading: Boolean = false,
    val editing: ExpiryEdit? = null,
)

/**
 * The firm page's documents section (iOS `SubcontractorDocumentsSection`): the upload sheet (several files, one optional
 * expiry for all, uploaded one by one, "Not uploaded — name: reason · …" for the ones that did not), Edit expiry and
 * Remove. Every decision is [editor]'s (the rulebook's); this class holds the page's state and words the outcomes.
 * [discard] deletes a picked file's cache copy once it is uploaded or dropped.
 */
class SubcontractorDocumentsController(
    private val editor: SubcontractorDocumentEditor,
    private val scope: CoroutineScope,
    private val words: DocumentWords,
    /** Draws a picked photo again, so where it was taken does not go up with it ([preparePick]). */
    private val redraw: LogoRedraw,
    /** Runs an upload to its end, also when another of the person's companies opens meanwhile, as the iPhone's (known issue #1392). */
    private val sendScope: CoroutineScope = scope,
    private val discard: (PendingFile) -> Unit = { it.source.file.delete() },
) {
    private val mutable = MutableStateFlow(DocumentsUiState())
    val state: StateFlow<DocumentsUiState> = mutable.asStateFlow()

    private val _failed = MutableStateFlow<LateReason?>(null)

    /**
     * A document not uploaded, removed or changed, for the app to say once the page has closed
     * ([us.projectplanner.android.ui.nav.SaysWhatFailed]). Not a picked file that was refused: nothing was being saved yet.
     */
    val failed: StateFlow<LateReason?> = _failed.asStateFlow()

    /** [failed] is said over the app instead. */
    fun failedTold() {
        _failed.value = null
        mutable.update { it.copy(message = null, editing = it.editing?.copy(error = null)) }
    }

    private var session: Session? = null
    private var firmId: String? = null
    private var gateJob: Job? = null

    /** The firm whose documents these are; asks the gate now and whenever the connection changes. */
    fun open(session: Session, firmId: String) {
        this.session = session
        this.firmId = firmId
        if (gateJob != null) return
        gateJob = scope.launch { editor.online.collect { refreshGate() } }
    }

    /** Asks `offlineAvailability` again (Try again after no answer). */
    fun refreshGate() {
        scope.launch {
            val gate = editor.gate()
            mutable.update { it.copy(gate = gate) }
        }
    }

    /** Before copying a picked file whose size the picker told: `uploadAllowed` without bytes. Null: copy it. */
    suspend fun refusalBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): String? =
        when (val check = editor.checkBeforeCopy(fileName, declaredType, sizeBytes)) {
            null, is UploadCheckResult.Allowed -> null
            is UploadCheckResult.Refused -> check.message
            UploadCheckResult.RulesUnavailable -> words.rulesUnavailable
        }

    /** Upload was pressed: the earlier message goes (iOS clears it before the file picker opens). */
    fun pickStarted() = mutable.update { it.copy(message = null) }

    /**
     * Files were picked for [kind] and are being copied, until [picked]. The iPhone opens its sheet at once; a large file
     * from a cloud drive takes a while to copy here, so the section shows it is busy with it. The answer is the pick's
     * number, for [wanted] and [picked].
     */
    fun copying(kind: String): Int {
        mutable.update { if (it.uploading) it else it.copy(busyKind = kind) }
        return ++picks
    }

    /** The number of the last pick; the page closing counts on too, so what it was waiting for is nobody's. */
    private var picks = 0

    /** Whether the page still waits for the files of the pick numbered [pick]. */
    fun wanted(pick: Int): Boolean = pick == picks

    /**
     * The files [picked] for [kind], one after the other: each one's [facts], `uploadAllowed` on its size, then its [copy]; all
     * of them go to the sheet ([picked]). Nobody waiting for [pick] any more, the one on its way is let go at once
     * ([whileWanted]) and the rest is not copied: they would hold a slow line beside the next ones.
     */
    internal suspend fun <T> bring(
        kind: String, label: String, files: List<T>, pick: Int, unreadable: String, facts: suspend (T) -> PickedFacts?, copy: suspend (T, name: String) -> File?,
    ) {
        val stillWanted = { wanted(pick) }
        val here = mutableListOf<PendingFile>()
        val refusals = mutableListOf<String>()
        for (file in files) {
            if (!stillWanted()) break
            val known = whileWanted(stillWanted) { facts(file) }
            val name = known?.name.orEmpty()
            val refusal = known?.size?.let { size -> refusalBeforeCopy(name, known.type, size) }
            if (refusal != null) {
                refusals += line(name, refusal)
                continue
            }
            val copied = whileWanted(stillWanted) { copy(file, name) }
            if (copied == null) refusals += line(name, unreadable) else here += PendingFile(UploadSource(copied, name, known?.type, photo = false), name)
        }
        picked(kind, label, here, refusals, pick)
    }

    /**
     * The page has closed: its sheets go, and so do files still being copied for it. A copy that never ends (a cloud drive
     * that stops answering) kept every Upload off until the app was started again. An upload on its way carries on.
     */
    fun pageClosed() {
        picks++
        mutable.update { if (it.uploading) it else it.copy(busyKind = null) }
        cancelPending()
        cancelEdit()
    }

    /**
     * Files were picked and copied for [kind]. Each one is made ready before the upload sheet offers it ([preparePick]:
     * `uploadAllowed` on its bytes, a photo drawn again). A refused file, a photo that cannot be read and one
     * with no rulebook answer are deleted. [refusals] are files already refused before copying ("name: reason"); all
     * of them are named under the section, as iOS shows a failed upload. The pick replaces the files already waiting on
     * the sheet, and their copies are deleted. Files no longer [wanted] ([pick]: [copying]'s answer) are deleted, and
     * nothing is said of them.
     */
    suspend fun picked(kind: String, label: String, files: List<PendingFile>, refusals: List<String> = emptyList(), pick: Int = picks) {
        val kept = mutableListOf<PendingFile>()
        val refused = refusals.toMutableList()
        for (file in files) {
            // Nobody waits for the rest: a large photo takes a while to draw.
            if (!wanted(pick)) {
                discard(file)
                continue
            }
            when (val made = preparePick(file.source, editor.picks, redraw)) {
                is PreparedPick.Ready -> kept += PendingFile(made.source, if (file.name.isBlank()) file.name else made.source.fileName)
                is PreparedPick.Refused -> refused += line(file.name, made.message)
                PreparedPick.Unreadable -> refused += line(file.name, words.photoUnreadable)
                PreparedPick.RulesUnavailable -> refused += line(file.name, words.rulesUnavailable)
            }
        }
        if (!wanted(pick)) return kept.forEach(discard)
        // The new pick replaces the sheet's earlier files (even when none of the new ones is kept): their copies are
        // deleted, unless an upload is using them (its own clean-up deletes them when it ends).
        val replaced = mutable.getAndUpdate {
            it.copy(
                pending = if (kept.isEmpty()) null else PendingUpload(kind, label, kept),
                busyKind = it.busyKind.takeIf { _ -> it.uploading },
                message = if (refused.isEmpty()) null else words.notUploadedPrefix + refused.joinToString(" · "),
            )
        }
        if (!replaced.uploading) replaced.pending?.files?.filterNot { it in kept }?.forEach(discard)
    }

    /** The upload sheet as the page keeps it for when Android closes the app (known issue #810): each file by where its copy is. */
    @Serializable
    private data class Filled(val kind: String, val label: String, val files: List<FilledFile>, val expiresOn: String? = null)

    /** The files waiting on the upload sheet, for `KeepFilledForm`; null while there are none, and while they upload. */
    fun filled(): String? = mutable.value.takeIf { !it.uploading }?.pending?.run { Filled(kind, label, files.map { FilledFile.of(it.source) }, expiresOn).asFilled() }

    /** [filled] back after Android closed the app, without the files gone from the phone: [unreadable] is said of each. Files already waiting stay. */
    fun reopen(filled: String, unreadable: String? = null) {
        val before = readFilled<Filled>(filled) ?: return
        val (here, gone) = before.files.map { it to it.source() }.partition { it.second != null }
        val files = here.mapNotNull { it.second }.map { PendingFile(it, it.fileName) }
        val said = unreadable?.takeIf { gone.isNotEmpty() }?.let { words -> gone.joinToString(" · ") { line(it.first.name, words) } }
        mutable.update {
            if (it.pending != null || it.uploading) it
            else it.copy(pending = if (files.isEmpty()) null else PendingUpload(before.kind, before.label, files, before.expiresOn), message = said ?: it.message)
        }
    }

    /** The expiry chosen on the upload sheet (`YYYY-MM-DD`; null: none). */
    fun expiryChosen(day: String?) = mutable.update { if (it.uploading) it else it.copy(pending = it.pending?.copy(expiresOn = day)) }

    /** "name: reason", or the reason alone for a file the picker gave no name. */
    fun line(name: String, reason: String): String = if (name.isBlank()) reason else "$name: $reason"

    /** Cancel on the upload sheet: nothing is uploaded and the copies are deleted. */
    fun cancelPending() {
        if (mutable.value.uploading) return
        mutable.value.pending?.files?.forEach(discard)
        mutable.update { it.copy(pending = null) }
    }

    /**
     * Upload on the sheet: each file in turn with [expiresOn] (`YYYY-MM-DD`, or null for none). The sheet closes when
     * done; the files that did not save are named under the section (retrying from the sheet would upload the saved ones
     * a second time, as iOS says).
     */
    fun upload(expiresOn: String?) {
        val pending = mutable.value.pending ?: return
        val session = session ?: return
        val firm = firmId ?: return
        if (mutable.value.uploading) return
        _failed.value = null
        mutable.update { it.copy(uploading = true, busyKind = pending.kind) }
        sendScope.launch {
            val failures = mutableListOf<String>()
            try {
                for (file in pending.files) {
                    val outcome = editor.upload(session, firm, pending.kind, file.source, file.name, expiresOn)
                    // A stalled upload's sentence says which file it was.
                    val named = (outcome as? DocumentOutcome.Failed)?.named == true
                    wordsFor(outcome)?.let { failures += if (named) it else line(file.name, it) }
                }
                // One feedback for the whole upload (guide §1.3): every file saved, or the refusal. Not when cancelled.
                Feedback.saved(failures.isEmpty())
            } finally {
                pending.files.forEach(discard)
                val message = if (failures.isEmpty()) null else words.notUploadedPrefix + failures.joinToString(" · ")
                mutable.update { it.copy(uploading = false, busyKind = null, pending = null, message = message) }
                _failed.value = message?.let { LateReason.Words(it) }
            }
        }
    }

    /** Edit expiry from a row's menu. */
    fun editExpiry(kind: String, document: SubcontractorDocument) = mutable.update { it.copy(editing = ExpiryEdit(kind, document)) }

    /**
     * Cancel and back on the Edit expiry sheet: also while it saves, which carries on (iOS's Cancel is never greyed out). A
     * late refusal is said under the section.
     */
    fun cancelEdit() = mutable.update { it.copy(editing = null) }

    /** Save on the Edit expiry sheet ([expiresOn] null clears it). It closes once saved; a refusal stays on the sheet. */
    fun saveExpiry(expiresOn: String?) {
        val edit = mutable.value.editing ?: return
        val session = session ?: return
        val firm = firmId ?: return
        if (edit.saving) return
        val saving = edit.copy(saving = true, error = null)
        _failed.value = null
        mutable.update { it.copy(editing = saving) }
        scope.launch {
            // Once started, the save finishes even if the sheet and its page close (Cancel, then Back) meanwhile.
            val outcome = withContext(NonCancellable) { editor.setExpiry(session, firm, edit.kind, edit.document.id, expiresOn) }
            Feedback.saved(FeedbackOutcomes.document(outcome))
            val error = wordsFor(outcome)
            mutable.update {
                // Its own sheet, or it was cancelled meanwhile: one opened since is left alone.
                val open = it.editing === saving
                when {
                    error == null -> it.copy(editing = if (open) null else it.editing, message = null)
                    open -> it.copy(editing = edit.copy(saving = false, error = error))
                    else -> it.copy(message = line(edit.document.name, error))
                }
            }
            _failed.value = error?.let { LateReason.Words(it, edit.document.name) }
        }
    }

    /** Remove from a row's menu: no question first, as iOS. A kept file says `FILE_KEPT_ON_REMOVE_COPY`. */
    fun remove(kind: String, document: SubcontractorDocument) {
        val session = session ?: return
        val firm = firmId ?: return
        _failed.value = null
        scope.launch {
            // Once started, the remove finishes even if the page goes meanwhile: the list first, then the file.
            val outcome = withContext(NonCancellable) { editor.remove(session, firm, kind, document) }
            Feedback.saved(FeedbackOutcomes.document(outcome))
            val message = when (outcome) {
                // No `FILE_KEPT_ON_REMOVE_COPY` answer: the rulebook's words are missing, never a blank line.
                is DocumentOutcome.SavedFileKept -> outcome.message ?: words.rulesUnavailable
                else -> wordsFor(outcome)
            }
            mutable.update { it.copy(message = message) }
            _failed.value = wordsFor(outcome)?.let { LateReason.Words(it, document.name) }
        }
    }

    /** The words of an outcome that did not save, else null. */
    private fun wordsFor(outcome: DocumentOutcome): String? = when (outcome) {
        DocumentOutcome.Saved, is DocumentOutcome.SavedFileKept -> null
        is DocumentOutcome.Offline -> outcome.message
        DocumentOutcome.RulesUnavailable -> words.rulesUnavailable
        is DocumentOutcome.Refused -> outcome.message
        DocumentOutcome.NotSaved -> words.notSaved
        is DocumentOutcome.DocumentGone -> outcome.message
        is DocumentOutcome.Failed -> outcome.message ?: words.notSaved
    }
}
