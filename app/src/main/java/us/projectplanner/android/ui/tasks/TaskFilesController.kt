package us.projectplanner.android.ui.tasks

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.AttachableAudit
import us.projectplanner.android.data.AttachableAudits
import us.projectplanner.android.data.AttachmentOutcome
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploader
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.DeadlineAudit
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.TaskAttachments
import us.projectplanner.android.data.TaskDocument
import us.projectplanner.android.data.TaskProof
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.ViewerState
import us.projectplanner.android.data.attachableAudits
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskUploadRules
import us.projectplanner.android.rulebook.taskAttachmentHelp
import us.projectplanner.android.rulebook.taskAttachmentRefusal
import us.projectplanner.android.rulebook.taskAttachmentSources
import us.projectplanner.android.rulebook.taskCopy
import us.projectplanner.android.rulebook.taskUploadProgressText
import us.projectplanner.android.rulebook.taskUploadRules
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.ComingFiles
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.PickResult
import us.projectplanner.android.ui.files.PickedFile
import us.projectplanner.android.ui.files.pickedFolder
import us.projectplanner.android.ui.pay.claims.ClaimEvidencePhotoMaker
import us.projectplanner.android.ui.pay.claims.PreparedEvidence
import javax.inject.Inject

/** One file of the task form or the complete step: stored on the task already, or picked now. */
data class TaskFileUi(
    val key: String,
    /** Its name; empty for a stored photo, which has none ([number]: "Image 2"). */
    val name: String,
    val image: Boolean,
    val state: State,
    val number: Int = 0,
    /** How much of it is up, while it goes up. */
    val percent: Int = 0,
    /** Why it did not go up. */
    val error: String? = null,
) {
    enum class State { STORED, WAITING, UPLOADING, UPLOADED, FAILED }
}

/** "Attachments" on the form, "Proof of work" on the complete step. Every word is `TASK_COPY`'s or `TASK_ATTACHMENT_…`'s. */
data class TaskFilesUi(
    val title: String,
    /** `taskAttachmentSources('android')` token → its label. */
    val sources: List<Pair<String, String>>,
    val help: String,
    val retry: String,
    val remove: String,
    val files: List<TaskFileUi> = emptyList(),
    val audit: DeadlineAudit? = null,
    /** Files are on their way from the camera or the phone, or being checked: Save waits for them. */
    val coming: Boolean = false,
    /** Files are going up: the page can still be left, which stops them. */
    val uploading: Boolean = false,
    /** `taskUploadProgressText`, while they do. */
    val progress: String? = null,
) {
    /** Nothing is saved while one is on its way: it would go without it. */
    val busy: Boolean get() = coming || uploading
}

/** What a task's pages upload with, and the job's site audits they may offer (null: none). */
class TaskAttaching(
    val uploads: AttachmentUploads,
    val intake: AttachmentIntake,
    val notUploaded: String,
    /** A photo this phone took, of this type and at this moment, drawn again with the date and time on it ([ClaimEvidencePhotoMaker]). */
    val stamp: suspend (source: UploadSource, contentType: String, takenAtMs: Long) -> PreparedEvidence,
    val audits: ((jobId: String) -> Flow<AttachableAudits>)?,
)

/** [TaskAttaching] for the app. */
class TaskAttachingFactory @Inject constructor(private val uploads: AttachmentUploader, @ApplicationContext private val context: Context) {
    fun of(engine: RulebookEngine, listener: PlannedListener, session: Session, viewer: Flow<ViewerState>) = TaskAttaching(
        uploads,
        AttachmentIntake.forApp(context, uploads, KIND),
        context.getString(R.string.task_files_not_uploaded),
        stamp = ClaimEvidencePhotoMaker(
            engine, { uploads.check(KIND, it) }, session.timeZone, { pickedFolder(context) }, context.getString(R.string.pay_claims_photo_unreadable),
        )::prepare,
        audits = { jobId -> attachableAudits(engine, listener, session, viewer, jobId) },
    )

    private companion object {
        val KIND = AttachmentPlace.Task("", image = true).kind
    }
}

/**
 * The files of the task form and of the complete step (parity A42; RULEBOOK §34 "Attachments", §24): what is on the task,
 * what is picked, and sending it. As web `useTaskUploads`: a file is checked when picked (`uploadAllowed`, then
 * `taskAttachmentCheck` beside what is there); files go up only on Save, `TASK_ATTACHMENT_RULES.upload.parallel` at a time;
 * the task is written once, after every file is up; a file that is up stays up while a refused save is tried again; leaving
 * stops them and takes back what went up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskFilesController(
    private val engine: RulebookEngine,
    private val attaching: TaskAttaching,
    private val scope: CoroutineScope,
    private val session: Session,
    /** Outlives the page: the app's own copies go also when it is gone. */
    private val sendScope: CoroutineScope = scope,
    private val alert: (TaskAlert) -> Unit,
) {
    private data class Pick(val key: String, val file: PickedFile, val sent: Long = 0, val state: TaskFileUi.State = TaskFileUi.State.WAITING, val stored: StoredUpload? = null, val error: String? = null) {
        val size: Long = file.source.file.length()
    }

    /** What is stored on the task: only the form can take any of it off. */
    private data class Kept(val images: List<Pair<Int, String>> = emptyList(), val document: TaskDocument? = null, val audit: DeadlineAudit? = null)

    private data class Open(val taskId: String, val proof: Boolean, val opened: Kept, val kept: Kept, val storedProof: Int, val picks: List<Pick> = emptyList())

    /** What was picked and taken off, as the page keeps it for when Android closes the app. A file that was up goes up again. */
    @Serializable
    data class Filled(
        val taskId: String, val picks: List<FilledPick>, val removedImages: List<String>, val documentRemoved: Boolean,
        val auditChanged: Boolean, val audit: DeadlineAudit?,
    )

    @Serializable
    data class FilledPick(val file: FilledFile, val contentType: String)

    private var open: Open? = null
    private var made = 0
    private var retrying: Job? = null

    private val _ui = MutableStateFlow<TaskFilesUi?>(null)
    val ui: StateFlow<TaskFilesUi?> = _ui

    private val job = MutableStateFlow<String?>(null)

    /** The job's site audits, read while the choice is open; null: not offered. */
    val audits: StateFlow<AttachableAudits>? = attaching.audits?.let { of ->
        job.filterNotNull().flatMapLatest(of).stateIn(scope, SharingStarted.WhileSubscribed(5_000), AttachableAudits.Loading)
    }

    val uploading: Boolean get() = _ui.value?.uploading == true

    /** [TaskFilesUi.busy]: Save waits. */
    val busy: Boolean get() = _ui.value?.busy == true

    private val coming = ComingFiles(scope) { n -> _ui.update { it?.copy(coming = n > 0) } }

    /** Moves or copies a picked file here, with the form: turning the phone does not lose it. */
    fun bring(work: suspend (wanted: () -> Boolean) -> Unit) = coming.bring(work)

    /** "Stop waiting": the form goes on without the photos and files on their way. */
    fun stopWaiting() = coming.stopWaiting()

    /** Something was picked, a file still on its way included, or taken off. */
    val changed: Boolean get() = open.let { it != null && (it.picks.isNotEmpty() || it.kept != it.opened || _ui.value?.coming == true) }

    /** [Filled] of the page that is open; null: none is. */
    fun filled(): Filled? = open?.let { o ->
        Filled(
            o.taskId, o.picks.map { FilledPick(FilledFile.of(it.file.source), it.file.contentType) },
            removedImages = o.opened.images.map { it.second } - o.kept.images.map { it.second }.toSet(),
            documentRemoved = o.opened.document != null && o.kept.document == null,
            auditChanged = o.kept.audit != o.opened.audit, audit = o.kept.audit,
        )
    }

    /**
     * The form on [task] (null: a new one, to be saved as [taskId]), or the complete step ([proof]); [before]: as it was when
     * Android closed the app, without a picked file that is gone from the phone, which is then said. False: no rulebook answer.
     * [givenUp]: asked once the rulebook has answered; true: nothing opens, and nothing is said of its files.
     */
    suspend fun open(taskId: String, jobId: String, task: JsonObject?, proof: Boolean, before: Filled? = null, givenUp: () -> Boolean = { false }): Boolean {
        val sources = engine.taskAttachmentSources() ?: return false
        val words = TaskFilesUi(
            title = (if (proof) engine.taskCopy("complete", "proofOfWork") else engine.taskCopy("form", "attachmentsLabel")) ?: return false,
            sources = sources.filter { (token, _) -> token in KNOWN && (token != AUDIT || (!proof && audits != null)) },
            help = engine.taskAttachmentHelp() ?: return false,
            retry = engine.taskCopy("attachments", "retry") ?: return false,
            remove = engine.taskCopy("attachments", "remove") ?: return false,
        )
        if (givenUp()) return true
        val kept = if (proof || task == null) Kept() else Kept(
            images = task.links("attachedImageURLs").mapIndexed { at, url -> at + 1 to url },
            document = task.text("attachedFileURL")?.takeIf { it.isNotBlank() }?.let { TaskDocument(it, task.text("attachedFileName")) },
            audit = task.text("attachedSiteAuditId")?.takeIf { it.isNotBlank() }?.let { DeadlineAudit(it, task.text("attachedSiteAuditTitle").orEmpty()) },
        )
        job.value = jobId.takeIf { it.isNotBlank() }
        val now = if (before == null) kept else Kept(
            images = kept.images.filterNot { it.second in before.removedImages },
            document = kept.document?.takeUnless { before.documentRemoved },
            audit = if (before.auditChanged) before.audit else kept.audit,
        )
        val picks = before?.picks.orEmpty().mapNotNull { pick -> pick.file.source()?.let { Pick("pick-${++made}", PickedFile(it, pick.contentType)) } }
        open = Open(taskId, proof, kept, now, if (proof && task != null) task.links("completionImages").size + task.links("completionFiles").size else 0, picks)
        coming.formClosed()
        _ui.value = words
        show()
        val gone = before?.picks.orEmpty().size - picks.size
        if (gone > 0) alert(TaskAlert.FilesGone(gone))
        return true
    }

    private fun show() {
        val now = open ?: return
        _ui.update { ui ->
            ui?.copy(
                files = now.kept.images.map { (number, url) -> TaskFileUi(url, "", image = true, TaskFileUi.State.STORED, number) } +
                    listOfNotNull(now.kept.document?.let { TaskFileUi(DOCUMENT, it.name.orEmpty(), image = false, TaskFileUi.State.STORED) }) +
                    now.picks.map { TaskFileUi(it.key, it.file.name, it.file.isImage, it.state, percent = percent(it.sent, it.size), error = it.error) },
                audit = now.kept.audit,
            )
        }
    }

    private fun percent(sent: Long, size: Long) = if (size <= 0) 0 else (sent * 100 / size).toInt().coerceIn(0, 100)

    private fun change(work: (Open) -> Open) {
        open = open?.let(work)
        show()
    }

    private fun patch(key: String, work: (Pick) -> Pick) = change { o -> o.copy(picks = o.picks.map { if (it.key == key) work(it) else it }) }

    // MARK: - Picking

    /** Whether a file with this name, type and size may be picked; when not, it says why. */
    suspend fun mayPick(name: String, type: String?, sizeBytes: Long): Boolean = when (val refused = attaching.intake.before(name, type, sizeBytes)) {
        null -> true
        else -> false.also { say(refused) {} }
    }

    fun pick(source: UploadSource) = pick(source, null)

    /** [ready]: [source] made ready already, so a photo is not drawn a second time. */
    private fun pick(source: UploadSource, ready: PickedFile?) {
        val (at, proof) = open?.let { it.taskId to it.proof } ?: return
        coming.bring { wanted ->
            val taken = ready?.let { PickResult.Ready(it) } ?: attaching.intake.take(source)
            // Closed meanwhile: not for the next form, not even one on the same task.
            if (!wanted()) return@bring attaching.intake.drop(source, taken)
            val drawn = (taken as? PickResult.Ready)?.file
            val result = if (proof && drawn != null) stamped(drawn) else taken
            if (result !is PickResult.Ready) return@bring if (wanted()) say(result) { pick(drawn?.source ?: source, drawn) } else attaching.intake.drop(source, taken)
            val file = result.file
            val now = open?.takeIf { it.taskId == at && !uploading } ?: return@bring attaching.intake.drop(file.source)
            val counted = engine.taskAttachmentRefusal(
                file.name, file.contentType, file.source.file.length(),
                existingFiles = now.storedProof + now.kept.images.size + (if (now.kept.document != null) 1 else 0) + now.picks.size,
                existingDocuments = (if (now.kept.document != null) 1 else 0) + now.picks.count { !it.file.isImage },
            )
            if (!wanted()) return@bring attaching.intake.drop(file.source)
            val refused = counted ?: return@bring say(PickResult.RulesUnavailable) { pick(file.source, file) }
            // The form moved on while the rulebook answered: this file was counted for a form that is gone.
            if (open !== now) return@bring pick(file.source, file)
            refused.value?.let { attaching.intake.drop(file.source); return@bring alert(TaskAlert.Failed(it)) }
            change { it.copy(picks = it.picks + Pick("pick-${++made}", file)) }
        }
    }

    /**
     * Proof of work taken with this phone's camera carries the day and time it was taken, in the company's zone, as a claim's
     * photo does (RULEBOOK §34, 1.187.0; iOS `TaskCompletionPopupView`). One picked from the phone is left as it is: nothing
     * says when it was taken. No answer for the stamp: the rules did not load, and the photo is kept to try again with.
     */
    private suspend fun stamped(file: PickedFile): PickResult {
        val takenAt = file.source.takenAtMs ?: return PickResult.Ready(file)
        return when (val made = attaching.stamp(file.source, file.contentType, takenAt)) {
            is PreparedEvidence.Ready -> {
                if (made.redrawn) attaching.intake.drop(file.source)
                PickResult.Ready(PickedFile(made.source, made.source.declaredType ?: file.contentType))
            }
            is PreparedEvidence.Refused -> PickResult.Refused(made.message).also { attaching.intake.drop(file.source) }
            PreparedEvidence.RulesUnavailable -> PickResult.RulesUnavailable
        }
    }

    fun pickFailed(message: String) = alert(TaskAlert.Failed(message))

    private fun say(result: PickResult, retry: () -> Unit) = when (result) {
        is PickResult.Ready -> Unit
        is PickResult.Refused -> alert(TaskAlert.Failed(result.message))
        PickResult.RulesUnavailable -> alert(TaskAlert.RulesUnavailable(retry))
    }

    /** "Remove" on a file: a stored one comes off the task when it is saved; a picked one goes, and is taken back if it is up. */
    fun remove(key: String) {
        if (uploading) return
        val now = open ?: return
        now.picks.firstOrNull { it.key == key }?.let { drop(listOf(it), takeBack = true) }
        change { o ->
            o.copy(
                kept = o.kept.copy(images = o.kept.images.filterNot { it.second == key }, document = o.kept.document?.takeIf { key != DOCUMENT }),
                picks = o.picks.filterNot { it.key == key },
            )
        }
    }

    fun pickAudit(audit: AttachableAudit?) {
        if (!uploading) change { o -> o.copy(kept = o.kept.copy(audit = audit?.let { DeadlineAudit(it.id, it.title) })) }
    }

    /**
     * "Retry" on a file that did not go up: that one now, the others with the next save. Not while another one is on its way
     * here: nothing is added while files go up, so that one would be dropped.
     */
    fun retry(key: String) {
        val now = open ?: return
        if (!busy) retrying = scope.launch { send(now.picks.filter { it.key == key }) }
    }

    // MARK: - Sending

    /** Sends every file not up yet. False: one is not up, and why has been said. */
    suspend fun sendAll(): Boolean {
        val now = open ?: return false
        return send(now.picks.filter { it.state != TaskFileUi.State.UPLOADED })
    }

    /** A file did not go up because the rulebook gave no answer. */
    private var unanswered = false

    private suspend fun send(waiting: List<Pick>): Boolean {
        if (waiting.isEmpty()) return true
        val rules = engine.taskUploadRules() ?: return false.also { alert(TaskAlert.RulesUnavailable(retry = {})) }
        val at = open?.taskId ?: return false
        unanswered = false
        _ui.update { it?.copy(uploading = true) }
        waiting.forEach { row -> patch(row.key) { it.copy(state = TaskFileUi.State.WAITING, error = null, sent = 0) } }
        try {
            coroutineScope {
                val words = launch { _ui.collectLatest { progress(waiting.map { it.key }) } }
                val queue = ArrayDeque(waiting)
                List(minOf(rules.parallel, waiting.size)) { launch { while (true) sendOne(at, queue.removeFirstOrNull() ?: break, rules) } }.joinAll()
                words.cancel()
            }
        } finally {
            _ui.update { it?.copy(uploading = false, progress = null) }
        }
        val sent = open?.picks?.filter { row -> waiting.any { it.key == row.key } }.orEmpty()
        if (sent.size == waiting.size && sent.all { it.state == TaskFileUi.State.UPLOADED }) return true
        alert(if (unanswered) TaskAlert.RulesUnavailable(retry = {}) else TaskAlert.Failed(attaching.notUploaded))
        return false
    }

    private suspend fun progress(keys: List<String>) {
        val rows = open?.picks?.filter { it.key in keys }.orEmpty().ifEmpty { return }
        val text = engine.taskUploadProgressText(rows.count { it.state == TaskFileUi.State.UPLOADED }, rows.size, percent(rows.sumOf { it.sent }, rows.sumOf { it.size }))
        _ui.update { if (it?.uploading == true) it.copy(progress = text) else it }
    }

    private suspend fun sendOne(taskId: String, pick: Pick, rules: TaskUploadRules) {
        patch(pick.key) { it.copy(state = TaskFileUi.State.UPLOADING) }
        var outcome: AttachmentOutcome
        var tries = 0
        do {
            outcome = attaching.uploads.upload(session, AttachmentPlace.Task(taskId, pick.file.isImage), pick.file.source, rules.stallTimeoutMs) { sent -> patch(pick.key) { it.copy(sent = sent) } }
            // Only one that sent nothing for a while is tried again by itself (iOS `putTaskData`).
        } while ((outcome as? AttachmentOutcome.Failed)?.stalled == true && tries++ < rules.maxRetries)
        val error = when (val it = outcome) {
            is AttachmentOutcome.Stored -> return patch(pick.key) { row -> row.copy(state = TaskFileUi.State.UPLOADED, stored = it.file, sent = row.size) }
            is AttachmentOutcome.Refused -> it.message
            AttachmentOutcome.RulesUnavailable -> null.also { unanswered = true }
            is AttachmentOutcome.Failed -> if (it.stalled) engine.taskCopy("errors", "uploadStalled", mapOf("name" to pick.file.name)) else engine.taskCopy("attachments", "failed", mapOf("name" to pick.file.name))
        }
        patch(pick.key) { it.copy(state = TaskFileUi.State.FAILED, sent = 0, error = error ?: attaching.notUploaded) }
    }

    /** What the form saves, once [sendAll] said yes; null: it changed nothing. */
    fun attachments(): TaskAttachments? = open?.takeIf { changed }?.let { o ->
        TaskAttachments(
            imageUrls = o.kept.images.map { it.second }, document = o.kept.document, siteAudit = o.kept.audit,
            newImages = o.links(image = true), newDocument = o.picks.lastOrNull { !it.file.isImage }?.let { row -> row.stored?.let { TaskDocument(it.url, row.file.name) } },
        )
    }

    /** The complete step's new proof, once [sendAll] said yes. */
    fun proof(): TaskProof = open?.let { TaskProof(it.links(image = true), it.links(image = false)) } ?: TaskProof()

    private fun Open.links(image: Boolean) = picks.filter { it.file.isImage == image }.mapNotNull { it.stored?.url }

    /** The id a new task's files went up under. */
    val taskId: String? get() = open?.taskId

    // MARK: - Leaving

    /** The page closed. [saved]: the task has the files, so only the app's own copies go. */
    fun close(saved: Boolean) = leave()(saved)

    /**
     * The page closed while its task is being saved: the files wait for that save's answer, told to what this gives back
     * (true: the task has them, or may have them; false: they are taken back). Another page can open meanwhile.
     */
    fun leave(): (saved: Boolean) -> Unit {
        val picks = open?.picks.orEmpty()
        retrying?.cancel()
        open = null
        job.value = null
        _ui.value = null
        coming.formClosed()
        return { saved -> drop(picks, takeBack = !saved) }
    }

    /** Files of a save nobody can say was stored ([keepSent]): the task may name them, so they are never taken back. */
    private val maybeOnTask = mutableSetOf<StoredUpload>()

    /** The save was sent and its answer never came ([us.projectplanner.android.data.TaskSave.maybeSaved]): what went up stays up. */
    fun keepSent() {
        maybeOnTask += open?.picks.orEmpty().mapNotNull { it.stored }
    }

    /** A form kept from before ([filled]) was given up before it opened: the app's own copies of what was picked for it go. */
    fun forget(filled: Filled) {
        if (filled.picks.isNotEmpty()) scope.launch { filled.picks.mapNotNull { it.file.source() }.forEach { attaching.intake.drop(it) } }
    }

    private fun drop(picks: List<Pick>, takeBack: Boolean) {
        if (picks.isEmpty()) return
        sendScope.launch { picks.forEach { attaching.intake.drop(it.file.source) } }
        val back = picks.mapNotNull { it.stored }.filter { it !in maybeOnTask }
        if (takeBack && back.isNotEmpty()) attaching.uploads.takeBack(session, back)
    }

    private fun JsonObject.links(name: String) = (this[name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf(String::isNotBlank) }

    companion object {
        /** The document already on the task, in [TaskFileUi.key]. */
        const val DOCUMENT = "document"
        const val CAMERA = "camera"
        const val LIBRARY = "library"
        const val FILES = "files"
        const val AUDIT = "site_audit"
        private val KNOWN = setOf(CAMERA, LIBRARY, FILES, AUDIT)
    }
}
