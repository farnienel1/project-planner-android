package us.projectplanner.android.ui.site

import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.PersonalAuditDraft
import us.projectplanner.android.data.PersonalAuditOutcome
import us.projectplanner.android.data.PersonalAuditPhoto
import us.projectplanner.android.data.PersonalAuditProgress
import us.projectplanner.android.data.PersonalSiteAuditEditor
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.personalAuditTakenTexts
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditFieldCounter
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.personalSiteAuditCreateLabel
import us.projectplanner.android.rulebook.personalSiteAuditPrivateNote
import us.projectplanner.android.rulebook.personalSiteAuditTitles
import us.projectplanner.android.rulebook.siteAuditFieldCounters
import us.projectplanner.android.rulebook.siteAuditFieldLabels
import us.projectplanner.android.rulebook.siteAuditPhotoSpec
import us.projectplanner.android.rulebook.siteAuditPhotoStampText
import us.projectplanner.android.rulebook.siteAuditTypeChips
import us.projectplanner.android.rulebook.siteAuditTypes
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.PickedFacts
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import java.io.File
import java.time.Instant
import java.util.UUID
import us.projectplanner.android.ui.session.SendTurn

/** The rulebook's words of the form: its title, privacy note, field labels (`SITE_AUDIT_FIELD_LABELS`) and `SITE_AUDIT_TYPES`. */
data class PersonalAuditWords(val title: String, val note: String, val labels: Map<String, String>, val types: List<String> = emptyList()) {
    fun label(field: String): String = labels[field].orEmpty()
}

/** A notice under the form. */
sealed interface PersonalAuditNotice {
    /** The rulebook's words, or the page's own sentence with the reason after it, shown as they are. */
    data class Text(val message: String) : PersonalAuditNotice

    /** "Couldn't load the rules — try again" with Try again. */
    data class RulesUnavailable(val retry: () -> Unit) : PersonalAuditNotice

    /** `personalSiteAuditWriteFields` gave no document: Android's "This audit cannot be saved." (P130 (e)). */
    data object NotSaveable : PersonalAuditNotice

    /** No signal, and the phone could not keep it: Android's line. */
    data object NotKept : PersonalAuditNotice

    /** A save failed with no words: Android's generic line. */
    data object Failed : PersonalAuditNotice
}

/** The form's state. Null [words]: the rulebook gave no answer ("Couldn't load the rules — try again"). */
data class PersonalAuditFormUi(
    val words: PersonalAuditWords?,
    val draft: PersonalAuditDraft = PersonalAuditDraft(),
    /** `taskDateText(date)`: "11 Dec 2026". */
    val dateText: String = "",
    /** `siteAuditFieldCounter` under each field, by [counterKey]. */
    val counters: Map<String, SiteAuditFieldCounter> = emptyMap(),
    /** When each photo was taken ([personalAuditTakenTexts]), by photo id. */
    val taken: Map<String, String> = emptyMap(),
    /** Photos taken or picked that are on their way: Save waits for them, or it would leave them out. */
    val photosComing: Int = 0,
    /** A photo that could not be added (the rulebook's words, or Android's for a location that could not be removed). */
    val photoError: String? = null,
    /** Picked before Android closed the app and gone from the phone since: said above Save until each has been added again with this line showing ([PersonalAuditFormController.pickerOpened]). */
    val photosGone: Int = 0,
    val progress: PersonalAuditProgress? = null,
    val notice: PersonalAuditNotice? = null,
    /** `OFFLINE_ONLINE_ONLY_MESSAGE` while `offlineAvailability("site_audit.submit")` blocks Save. */
    val offlineMessage: String? = null,
    /** The saved audit's id, once saved: the form closes. */
    val savedId: String? = null,
    /** Kept on this phone until there is a signal (1.190.0, point 64): the form is locked and says so. */
    val kept: Boolean = false,
    /** Saved on this phone, waiting for the server (known issue #128): the form is locked and says so. */
    val serverWait: ServerWaitState? = null,
    /** An audit is still being saved from the page this one stands for ([SendTurn]): nothing to fill in until then. */
    val waitsForEarlier: Boolean = false,
    /** That audit is sent, and the server has not answered: said as on its own form, over one that can be filled in. */
    val earlierWait: ServerWaitState? = null,
    /** That audit was saved: the form closes, as it would have there. */
    val earlierSaved: Boolean = false,
) {
    val canSave: Boolean get() = words != null && !waitsForEarlier && !earlierSaved && progress == null && offlineMessage == null && savedId == null && !kept && serverWait == null && photosComing == 0
    val canEdit: Boolean get() = !waitsForEarlier && !earlierSaved && progress == null && savedId == null && !kept && serverWait == null

    companion object {
        /** The counter key of a top-level field, or of a photo's field ([photoId] given). */
        fun counterKey(field: String, photoId: String? = null): String = if (photoId == null) field else "$photoId/$field"
    }
}

/**
 * Create Personal Site Audit (iOS `PersonalSiteAuditCreateView`, parity A53). It keeps what is typed and picked; the
 * words, counters, checks and the save are the rulebook's, asked through [PersonalSiteAuditEditor]. Nothing is uploaded
 * until Save. Kept in its view model, so the form and a save in progress outlive a rotation or the camera recreating
 * the activity; the page itself keeps what is typed and picked for when Android closes the app ([filled]).
 *
 * - The date starts on the organisation's today (`dayKeyInOrganizationZone(now)`) and the author is the person's
 *   `personSignatureName` (first name and surname, else their email; iOS `fullName`, else email, in Swift).
 * - Every photo is checked as it was picked (`photoPrepareRefusal`, `uploadAllowed` for `personal_site_audit`), then drawn
 *   again by [redraw] as a job audit's is (1.187.0, §29): a JPEG of `SITE_AUDIT_PHOTO_SPEC`, never enlarged, with its date
 *   (`siteAuditPhotoStampText`) printed on it, and so with no location. One the phone cannot draw is refused with [unreadable].
 * - Each photo's `takenAtMs` is the phone clock's UTC moment when it was added ([nowMs]), as iOS (owner Q97); the date on
 *   the photo is that moment, in the organisation's zone.
 */
class PersonalAuditFormController(
    private val engine: RulebookEngine,
    private val editor: PersonalSiteAuditEditor,
    private val session: Session,
    private val scope: CoroutineScope,
    /** [redrawSiteAuditPhoto] off the main thread in the app; a fake in tests. */
    private val redraw: suspend (file: File, spec: SiteAuditPhotoSpec, stamp: String) -> Boolean,
    /** What a photo the phone cannot draw says. */
    private val unreadable: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /**
     * Where a save runs, uploads included: it goes on to its end when the page's model goes with the person's access or their
     * company ([us.projectplanner.android.ui.session.PageSends]; known issue #1695), and the form opened after it waits for it.
     */
    private val sends: SendTurn,
    /** Why an audit was not saved, once its form has closed or its page's model has gone: the app says it then. Also that it was, for a model that has gone. */
    private val late: (LateReason) -> Unit = {},
) {
    private val _ui = MutableStateFlow<PersonalAuditFormUi?>(null)

    /** Null while the form is closed (or still loading the rulebook's answers). */
    val ui: StateFlow<PersonalAuditFormUi?> = _ui
    private var saving: Job? = null
    private var counting: Job? = null

    /** Bumped by [close]: an [addPhoto] answer for an earlier form is not added to a later one. */
    private var generation = 0
    /** The send the form stands for: its own, or the one it waits for. */
    private var stands: SendTurn.Going? = null
    /** Counts "Stop waiting", so a photo that was no longer waited for is not added when it comes. */
    private var stops = 0

    /** Picked copies not in the draft yet (being checked, or waiting on Try again): deleted when the form closes. */
    private val unplaced = mutableSetOf<File>()

    /**
     * The last picker was opened with the line about a missing photo already showing, so what it brings may stand for that photo. The
     * one whose camera was open when the photo went missing does not. Kept with the form ([Filled]): Android may close the app
     * behind this picker too, and what it brings then still counts.
     */
    private var forGone = false

    fun pickerOpened() {
        forGone = (_ui.value?.photosGone ?: 0) > 0
    }

    @Serializable
    private data class Filled(val jobNumber: String, val jobName: String, val customTitle: String, val date: String, val type: String, val photos: List<FilledPhoto>, val gone: Int = 0, val forGone: Boolean = false)

    @Serializable
    private data class FilledPhoto(val id: String, val file: FilledFile, val title: String, val location: String, val comments: String, val takenAtMs: Long)

    /** What the page keeps for when Android closes the app; null while the form is closed, being saved or saved. */
    fun filled(): String? = _ui.value?.takeIf { it.canEdit }?.let { ui ->
        val draft = ui.draft
        Filled(
            draft.jobNumber, draft.jobName, draft.customTitle, draft.date, draft.type,
            draft.photos.map { FilledPhoto(it.id, FilledFile.of(it.source), it.title, it.location, it.comments, it.takenAtMs) },
            ui.photosGone, forGone,
        ).asFilled()
    }

    /** Opens an empty form, or one as [filled] left it (once; a form already open is kept, e.g. after a rotation). */
    fun open(filled: String? = null) {
        if (_ui.value != null) return
        val before = readFilled<Filled>(filled)
        val draft = before?.run {
            PersonalAuditDraft(
                jobNumber = jobNumber, jobName = jobName, customTitle = customTitle, date = date, type = type,
                photos = photos.mapNotNull { photo -> photo.file.source()?.let { PersonalAuditPhoto(photo.id, it, photo.title, photo.location, photo.comments, photo.takenAtMs) } },
            )
        }
        val gone = if (before == null || draft == null) 0 else before.gone + before.photos.size - draft.photos.size
        forGone = before?.forGone == true
        _ui.value = PersonalAuditFormUi(words = null, draft = draft ?: PersonalAuditDraft(), photosGone = gone)
        waitForEarlier()
        load()
    }

    /**
     * The page was opened again while its earlier audit was still being saved: this form shows that and takes nothing until it is over.
     * Saved: it closes, with the audit in the list; not saved: it is this one's turn, and the app says why. Once it is sent, only the
     * server's answer is waited for, which without a signal may take long: the form says so, and another audit can be made.
     */
    private fun waitForEarlier() {
        val earlier = sends.left(scope) ?: return
        val form = generation
        stands = earlier
        _ui.update { it?.copy(waitsForEarlier = true) }
        scope.launch {
            val waits = launch { earlier.serverWait.collect { wait -> if (form == generation) _ui.update { it?.copy(waitsForEarlier = wait == null, earlierWait = wait) } } }
            val saved = earlier.ended()
            waits.cancel()
            if (form != generation) return@launch
            val held = _ui.value?.waitsForEarlier == true
            _ui.update { it?.copy(waitsForEarlier = false, earlierWait = null, earlierSaved = held && saved) }
            if (held && !saved) waitForEarlier()
        }
    }

    private fun load() {
        scope.launch {
            val title = engine.personalSiteAuditCreateLabel()
            val note = engine.personalSiteAuditPrivateNote()
            val labels = engine.siteAuditFieldLabels()
            val types = engine.siteAuditTypes()
            // What a missing type reads as ("General"): the one the form starts on, as iOS.
            val general = engine.siteAuditTypeChips(listOf(""))?.single()
            val today = engine.dayKeyInOrganizationZone(Instant.ofEpochMilli(nowMs()).toString(), session.timeZone)
            val author = engine.personSignatureName(session.user)
            if (title == null || note == null || labels == null || types == null || general == null || today.isNullOrBlank() || author == null) {
                _ui.update { it?.copy(words = null, notice = PersonalAuditNotice.RulesUnavailable { retryLoad() }) }
                return@launch
            }
            _ui.update {
                it?.copy(
                    words = PersonalAuditWords(title, note, labels, types),
                    draft = it.draft.copy(date = it.draft.date.ifEmpty { today }, authorName = author, type = it.draft.type.ifEmpty { general }),
                    notice = null,
                )
            }
            refresh()
            refreshGate()
        }
    }

    private fun retryLoad() {
        _ui.update { it?.copy(notice = null) }
        load()
    }

    /**
     * Closes the form. A save still uploading is cancelled with it (the editor deletes what it uploaded); once the
     * document write is sent it may still land, as Firestore keeps it. The picked copies are deleted, and so is any
     * photo still being checked or waiting on Try again. [synchronously] deletes them on the calling thread, for a
     * caller whose scope is already cancelled (a ViewModel's `onCleared`); they are small local files.
     */
    fun close(synchronously: Boolean = false) {
        generation++
        if (scope.isActive) stands?.formClosed()
        stands = null
        saving?.cancel()
        saving = null
        val files = (_ui.value?.draft?.photos.orEmpty().map { it.source.file } + unplaced).distinct()
        unplaced.clear()
        _ui.value = null
        if (synchronously) files.forEach { it.delete() } else deleteFiles(files)
    }

    /**
     * The page's model has gone, with its scope: the form closes in place, but for a save still running. That one goes on to its end
     * ([save]), and the picked copies it uploads from are deleted then.
     */
    fun pageGone() {
        if (saving?.isActive != true) close(synchronously = true)
    }

    /** Asks `offlineAvailability("site_audit.submit")` again (call when the connection changes). */
    fun refreshGate() {
        scope.launch {
            val gate = editor.gate()
            _ui.update {
                when (gate) {
                    ActionGate.Enabled -> it?.copy(offlineMessage = null)
                    is ActionGate.Disabled -> it?.copy(offlineMessage = gate.message)
                    ActionGate.RulesUnavailable -> it?.copy(notice = PersonalAuditNotice.RulesUnavailable { refreshGate() })
                }
            }
        }
    }

    /** Changes the audit's own fields (type, job number, job name, title, date). */
    fun edit(change: (PersonalAuditDraft) -> PersonalAuditDraft) {
        if (_ui.value?.canEdit != true) return
        _ui.update { it?.copy(draft = change(it.draft).copy(photos = it.draft.photos)) }
        refresh()
    }

    /** Changes one photo's title, location or comments. */
    fun editPhoto(id: String, change: (PersonalAuditPhoto) -> PersonalAuditPhoto) {
        if (_ui.value?.canEdit != true) return
        _ui.update { ui -> ui?.copy(draft = ui.draft.copy(photos = ui.draft.photos.map { if (it.id == id) change(it).copy(id = it.id, source = it.source) else it })) }
        refresh()
    }

    /**
     * Before copying a picked photo whose size the picker gave: false (with the rulebook's refusal said to [refused]) when
     * `uploadAllowed` already refuses it, e.g. over 10 MB. [asked]: the form it was picked for; a later one hears nothing.
     */
    private suspend fun mayCopy(fileName: String, declaredType: String?, sizeBytes: Long, asked: Int, refused: (String) -> Unit): Boolean =
        when (val checked = editor.checkPhotoBeforeCopy(fileName, declaredType, sizeBytes)) {
            null, is UploadCheckResult.Allowed -> true
            is UploadCheckResult.Refused -> {
                refused(checked.message)
                false
            }
            UploadCheckResult.RulesUnavailable -> {
                if (asked == generation) _ui.update { it?.copy(notice = PersonalAuditNotice.RulesUnavailable { dismissNotice() }) }
                false
            }
        }

    /**
     * A photo picked from the library: [facts] is what the picker says of it, null when it cannot be read; one over the cap is
     * refused before [copy] copies it by its name. [unreadable] says it could not be read or copied.
     * Here and not on the page, for the reasons of [cameraPhoto].
     */
    internal fun libraryPhoto(unreadable: String, facts: suspend () -> PickedFacts?, copy: suspend (name: String) -> File?) {
        val asked = generation
        addPhoto { refused ->
            val picked = facts()
            if (picked == null) {
                refused(unreadable)
                return@addPhoto null
            }
            if (picked.size != null && !mayCopy(picked.name, picked.type, picked.size, asked, refused)) return@addPhoto null
            val copied = copy(picked.name)
            if (copied == null) refused(unreadable)
            copied?.let { UploadSource(it, picked.name, picked.type, photo = true) }
        }
    }

    /**
     * The camera's photo: [move] takes it out of the viewer's swept folder, null when there is none ([unreadable] says so).
     * Here and not on the page, so Save waits for it too, and a page made again meanwhile (the phone turned) does not lose it.
     */
    fun cameraPhoto(unreadable: String, move: suspend () -> File?) = addPhoto { refused ->
        val file = move()
        if (file == null) refused(unreadable)
        // A camera photo is JPEG: its name gives `uploadFileExtension` "jpg"; the bytes are checked by `uploadAllowed`.
        file?.let { UploadSource(it, "${it.nameWithoutExtension}.jpg", null, photo = true) }
    }

    /**
     * Copies or moves one photo to the form's own folder ([pick]; null: it could not, and has said why with the function it is
     * given), checks it, removes its location and adds it (taken now). A photo the rulebook refuses, or whose location could
     * not be removed, is deleted and its refusal shown.
     */
    fun addPhoto(pick: suspend (refused: (String) -> Unit) -> UploadSource?) = add(null, pick)

    /** [standsForGone]: known already for a photo tried again; null reads [forGone] once the form is open. */
    private fun add(standsForGone: Boolean?, pick: suspend (refused: (String) -> Unit) -> UploadSource?) {
        val asked = generation
        val stop = stops
        scope.launch {
            // After Android closed the app behind the camera, the photo is here before the form is open again.
            _ui.first { it != null }
            if (asked != generation) return@launch
            val stands = standsForGone ?: forGone
            _ui.update { it?.copy(photosComing = it.photosComing + 1) }
            try {
                pick { message -> if (asked == generation && stop == stops) photoRefused(message) }?.let { place(it, asked, stop, stands) }
            } finally {
                // A form opened since counts its own.
                if (asked == generation && stop == stops) _ui.update { it?.copy(photosComing = it.photosComing - 1) }
            }
        }
    }

    /** "Stop waiting": the form goes on without the photos on their way; each is deleted when it comes. */
    fun stopWaiting() {
        stops++
        _ui.update { it?.copy(photosComing = 0) }
    }

    private suspend fun place(source: UploadSource, asked: Int, stop: Int, forGone: Boolean) {
        if (asked == generation) unplaced += source.file
        val takenAtMs = nowMs()
        val checked = when (val answer = editor.checkPhoto(source)) {
            is UploadCheckResult.Allowed -> {
                val spec = engine.siteAuditPhotoSpec()
                val stamp = engine.siteAuditPhotoStampText(takenAtMs, session.timeZone)
                if (spec == null || stamp == null) UploadCheckResult.RulesUnavailable
                else if (redraw(source.file, spec, stamp)) answer
                else UploadCheckResult.Refused(unreadable)
            }
            else -> answer
        }
        // The form closed (or closed and opened again) meanwhile, or no longer waits: this copy belongs to no form now.
        if (asked != generation || stop != stops || _ui.value == null) {
            unplaced -= source.file
            deleteFile(source.file)
            return
        }
        when (checked) {
            is UploadCheckResult.Allowed -> {
                unplaced -= source.file
                val drawn = source.copy(fileName = source.fileName.substringBeforeLast('.').ifBlank { "photo" } + ".jpg", declaredType = "image/jpeg")
                val photo = PersonalAuditPhoto(id = newId(), source = drawn, takenAtMs = takenAtMs)
                _ui.update { it?.copy(draft = it.draft.copy(photos = it.draft.photos + photo), photoError = null, photosGone = if (forGone) (it.photosGone - 1).coerceAtLeast(0) else it.photosGone) }
                refresh()
            }
            is UploadCheckResult.Refused -> {
                unplaced -= source.file
                deleteFile(source.file)
                _ui.update { it?.copy(photoError = checked.message) }
            }
            // Kept (in [unplaced]) for Try again; deleted if the form closes first.
            UploadCheckResult.RulesUnavailable -> _ui.update { it?.copy(notice = PersonalAuditNotice.RulesUnavailable { add(forGone) { source } }) }
        }
    }

    /** A refusal found before a photo existed (it could not be read, no camera). */
    fun photoRefused(message: String) = _ui.update { it?.copy(photoError = message) }

    fun removePhoto(id: String) {
        val ui = _ui.value ?: return
        if (!ui.canEdit) return
        val gone = ui.draft.photos.filter { it.id == id }
        _ui.update { it?.copy(draft = it.draft.copy(photos = it.draft.photos.filterNot { p -> p.id == id })) }
        deletePicks(gone)
        refresh()
    }

    fun dismissNotice() = _ui.update { it?.copy(notice = null) }

    /** Save audit: the checks, the uploads with their progress, then the document. The form closes once saved. */
    fun save() {
        val ui = _ui.value ?: return
        if (!ui.canSave) return
        val first = if (ui.draft.photos.isEmpty()) PersonalAuditProgress.Saving else PersonalAuditProgress.Uploading(1, ui.draft.photos.size)
        _ui.update { it?.copy(progress = first, notice = null) }
        val draft = ui.draft
        val saved = generation
        val going = sends.begin(scope, what = null)
        stands = going
        val sent = sends.launch {
            val outcome = try {
                editor.save(session, draft) { step -> _ui.update { it?.copy(progress = step) } }
            } finally {
                // A cancelled or failed save never leaves the form stuck on "Uploading…".
                _ui.update { it?.copy(progress = null) }
                // The page went meanwhile ([pageGone]): the form is on none any more, and its copies are needed no longer.
                if (!scope.isActive && generation == saved) {
                    saving = null
                    close(synchronously = true)
                }
            }
            if (outcome.isSafe) going.saved = true
            if (scope.isActive || outcome is PersonalAuditOutcome.WaitingForServer) show(outcome, draft, going) else tellLate(outcome, draft)
        }
        going.runs(sent)
        saving = sent
    }

    private val PersonalAuditOutcome.isSafe: Boolean get() = this is PersonalAuditOutcome.Saved || this == PersonalAuditOutcome.Kept

    /**
     * The form is closed, or its page has gone with the person's access (known issue #1341): a refusal is told; that it was saved, or
     * is kept on this phone, only when the page has gone, as the page opened in its place was not there to see it (known issue #1695).
     */
    private suspend fun tellLate(outcome: PersonalAuditOutcome, draft: PersonalAuditDraft) {
        val name = withContext(NonCancellable) { titleOf(draft) }
        val saved = if (scope.isActive || !outcome.isSafe) null
        else LateReason.Warning(R.string.site_audit_saved, name.orEmpty(), note = R.string.site_audit_kept_note.takeIf { outcome == PersonalAuditOutcome.Kept })
        val why = outcome.lateReason(name) ?: saved ?: return
        Feedback.saved(FeedbackOutcomes.personalAudit(outcome))
        late(why)
    }

    private fun show(outcome: PersonalAuditOutcome, draft: PersonalAuditDraft, going: SendTurn.Going) {
        Feedback.saved(FeedbackOutcomes.personalAudit(outcome))
        if (outcome is PersonalAuditOutcome.WaitingForServer) {
            // Owner decision 17 Nov: stay on the form with the amber note, red after about 90 s. Followed apart from
            // the save job; the editor deals with the photos after a late answer itself, app-wide, even once the form is closed.
            val shown = generation
            going.serverWait.value = ServerWaitState.WAITING
            _ui.update { it?.copy(progress = null, serverWait = ServerWaitState.WAITING) }
            val following = sends.launch {
                val answer = followServerAnswer(outcome.confirmation) {
                    going.serverWait.value = ServerWaitState.NOT_CONFIRMED
                    if (generation == shown) _ui.update { if (it?.serverWait != null) it.copy(serverWait = ServerWaitState.NOT_CONFIRMED) else it }
                }
                if (answer.isSafe) going.saved = true
                if (generation == shown && scope.isActive && currentCoroutineContext().isActive) {
                    _ui.update { it?.copy(serverWait = null) }
                    return@launch show(answer, draft, going)
                }
                tellLate(answer, draft)
            }
            going.runs(following)
            return
        }
        if (outcome is PersonalAuditOutcome.Saved) deletePicks(draft.photos)
        _ui.update {
            it?.copy(
                progress = null,
                savedId = (outcome as? PersonalAuditOutcome.Saved)?.id,
                kept = outcome == PersonalAuditOutcome.Kept,
                notice = when (outcome) {
                    is PersonalAuditOutcome.Saved, PersonalAuditOutcome.Kept -> null
                    PersonalAuditOutcome.NotKept -> PersonalAuditNotice.NotKept
                    is PersonalAuditOutcome.Offline -> PersonalAuditNotice.Text(outcome.message)
                    is PersonalAuditOutcome.Refused -> PersonalAuditNotice.Text(outcome.message)
                    PersonalAuditOutcome.RulesUnavailable -> PersonalAuditNotice.RulesUnavailable { save() }
                    PersonalAuditOutcome.NotSaveable -> PersonalAuditNotice.NotSaveable
                    is PersonalAuditOutcome.Failed -> outcome.message?.takeIf(String::isNotBlank)?.let(PersonalAuditNotice::Text) ?: PersonalAuditNotice.Failed
                    is PersonalAuditOutcome.WaitingForServer -> null
                },
            )
        }
    }

    /** The audit's name in the person's list (`personalSiteAuditTitle`); null with no answer. */
    private suspend fun titleOf(draft: PersonalAuditDraft): String? {
        val fields = mapOf("jobNumber" to draft.jobNumber, "jobName" to draft.jobName, "customTitle" to draft.customTitle, "type" to draft.type, "date" to draft.date)
        return engine.personalSiteAuditTitles(listOf(JsonObject(fields.mapValues { JsonPrimitive(it.value) })))?.firstOrNull()
    }

    /** The counters, the date's text and each photo's "Taken" words, from the rulebook, for what is typed now. */
    private fun refresh() {
        val ui = _ui.value ?: return
        if (ui.words == null) return
        val draft = ui.draft
        counting?.cancel()
        counting = scope.launch {
            val fields = buildList {
                add(PersonalAuditFormUi.counterKey("jobNumber") to ("jobNumber" to draft.jobNumber))
                add(PersonalAuditFormUi.counterKey("jobName") to ("jobName" to draft.jobName))
                add(PersonalAuditFormUi.counterKey("customTitle") to ("customTitle" to draft.customTitle))
                draft.photos.forEach { photo ->
                    add(PersonalAuditFormUi.counterKey("title", photo.id) to ("title" to photo.title))
                    add(PersonalAuditFormUi.counterKey("location", photo.id) to ("location" to photo.location))
                    add(PersonalAuditFormUi.counterKey("comments", photo.id) to ("comments" to photo.comments))
                }
            }
            val counters = engine.siteAuditFieldCounters(fields.map { it.second })
            val dateText = engine.dayKeyTextEach(listOf(draft.date))?.single()
            val taken = personalAuditTakenTexts(engine, draft.photos.map { it.takenAtMs }, session.timeZone)
            _ui.update { current ->
                when {
                    current == null || current.draft != draft -> current
                    counters == null || dateText == null || taken == null -> current.copy(notice = PersonalAuditNotice.RulesUnavailable { dismissNotice(); refresh() })
                    else -> current.copy(
                        counters = fields.map { it.first }.zip(counters).toMap(),
                        dateText = dateText,
                        taken = draft.photos.map { it.id }.zip(taken).toMap(),
                    )
                }
            }
        }
    }

    /** The picked photos are the form's own temporary copies: gone once not needed. */
    private fun deletePicks(photos: List<PersonalAuditPhoto>) = deleteFiles(photos.map { it.source.file })

    private fun deleteFiles(files: List<File>) {
        if (files.isEmpty()) return
        scope.launch(Dispatchers.IO) { files.forEach { it.delete() } }
    }

    private fun deleteFile(file: File) {
        scope.launch(Dispatchers.IO) { file.delete() }
    }
}

/** Why an audit was not saved, in the form's words, for the app to say once the form has gone; [about]: its name. Null: it was, or it is kept. */
internal fun PersonalAuditOutcome.lateReason(about: String?): LateReason? = when (this) {
    is PersonalAuditOutcome.Saved, PersonalAuditOutcome.Kept, is PersonalAuditOutcome.WaitingForServer -> null
    PersonalAuditOutcome.NotKept -> LateReason.Own(R.string.site_audit_not_kept, about)
    is PersonalAuditOutcome.Offline -> LateReason.Words(message, about)
    is PersonalAuditOutcome.Refused -> LateReason.Words(message, about)
    PersonalAuditOutcome.RulesUnavailable -> LateReason.NoRules(about)
    PersonalAuditOutcome.NotSaveable -> LateReason.Own(R.string.personal_audit_cannot_save, about)
    is PersonalAuditOutcome.Failed -> message?.takeIf(String::isNotBlank)?.let { LateReason.Words(it, about) } ?: LateReason.Own(R.string.personal_audit_failed, about)
}
