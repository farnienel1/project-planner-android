package us.projectplanner.android.ui.site

import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteAuditDraft
import us.projectplanner.android.data.SiteAuditDraftItem
import us.projectplanner.android.data.SiteAuditDraftJob
import us.projectplanner.android.data.SiteAuditDraftOwner
import us.projectplanner.android.data.SiteAuditDraftStore
import us.projectplanner.android.data.SiteAuditSendState
import us.projectplanner.android.data.SiteAuditSender
import us.projectplanner.android.data.SiteAuditSending
import us.projectplanner.android.data.SiteAuditSubmit
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditFieldCounter
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.siteAuditFieldCounters
import us.projectplanner.android.rulebook.siteAuditFieldLabels
import us.projectplanner.android.rulebook.siteAuditPhotoSpec
import us.projectplanner.android.rulebook.siteAuditTypeChips
import us.projectplanner.android.rulebook.siteAuditTypes
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.keepForPage
import us.projectplanner.android.ui.files.readFilled

/** The create flow's pages, in order (iOS `SiteAuditCreateFlowView` steps 1 to 3, then its success sheet). */
enum class SiteAuditStep { Details, Items, Preview, Submitted }

/** A line under the form. */
sealed interface SiteAuditNotice {
    /** The rulebook's words, shown as they are. */
    data class Text(val message: String) : SiteAuditNotice

    /** This person may not add site audits: "This audit cannot be saved." */
    data object NotAllowed : SiteAuditNotice

    /** The phone could not keep it (no space): nothing was sent. */
    data object NotKept : SiteAuditNotice
}

/** The create flow's state. Null [draft]: still loading, or the rulebook gave no answer ([retry] set). */
data class SiteAuditCreateUi(
    val step: SiteAuditStep = SiteAuditStep.Details,
    val draft: SiteAuditDraft? = null,
    /** Opened from a job: the job cannot be changed. */
    val jobLocked: Boolean = false,
    /** `SITE_AUDIT_TYPES`. */
    val types: List<String> = emptyList(),
    /** `SITE_AUDIT_FIELD_LABELS`. */
    val labels: Map<String, String> = emptyMap(),
    /** The item open in the editor, as typed so far; [itemIsNew] until it is saved to the list. */
    val item: SiteAuditDraftItem? = null,
    val itemIsNew: Boolean = false,
    /** The rulebook has nothing against the open item as typed (a title, every field within its limit). */
    val itemReady: Boolean = false,
    /** `taskDateText(date)`: "11 Dec 2026". */
    val dateText: String = "",
    /** `siteAuditFieldCounter` of `customTitle` and of the open item's fields. */
    val counters: Map<String, SiteAuditFieldCounter> = emptyMap(),
    /** Why it cannot be submitted yet, in the rulebook's words; null when it can. */
    val problem: String? = null,
    /** Picked photos still being checked. */
    val adding: Int = 0,
    /** The items whose own photo is being copied or drawn again, one entry for each photo. */
    val photosComing: List<String> = emptyList(),
    /** The open item's photo could not be used. */
    val photoError: String? = null,
    /** A photo of Multi-add that could not be added: it stays until the next Multi-add starts, or Preview. */
    val addError: String? = null,
    val notice: SiteAuditNotice? = null,
    /** The rulebook did not answer: "Couldn't load the rules — try again". */
    val retry: (() -> Unit)? = null,
    val submitting: Boolean = false,
    /** Submitted before Android closed the app, and not on this phone any more: it is saved ([SiteAuditSender] keeps it until then). */
    val sent: Boolean = false,
) {
    /** Where the submitted audit is, from the sender's [states] (those since the app started). */
    fun sending(states: Map<String, SiteAuditSendState>): SiteAuditSendState? = draft?.let { states[it.id] } ?: SiteAuditSendState.Saved.takeIf { sent }

    /** iOS `canGoNext`. */
    val canGoToItems: Boolean get() = draft?.job != null && draft.authorName.isNotBlank()
    val canPreview: Boolean get() = draft?.items.orEmpty().isNotEmpty() && adding == 0

    /** The open item has a photo on its way. */
    val photoComing: Boolean get() = item != null && item.id in photosComing

    /** iOS `canSave` of the item editor: a photo, and nothing the rulebook refuses. A photo on its way is waited for, or the one it replaces would be saved. */
    val canSaveItem: Boolean get() = item != null && item.photo.isNotEmpty() && itemReady && !photoComing
    val canSubmit: Boolean get() = canPreview && !submitting && problem == null
}

/** The type of every photo kept with a new audit ([redrawSiteAuditPhoto]). */
private const val JPEG = "image/jpeg"

/**
 * A new site audit on a job (parity A53; iOS `SiteAuditCreateFlowView`, `SiteAuditAddItemView`): Details, Items, Audit
 * preview, Submit. The words, types, counters and refusals are the rulebook's; saving is [SiteAuditSending]'s.
 *
 * Kept on the phone as the person works ([SiteAuditDraftStore]) from its first item on, as iOS, so it survives the app
 * closing; [persistIn] outlives the page, so the last words typed are kept too. Nothing is uploaded before Submit.
 * The page itself keeps which audit it was, and the item open in the editor ([filled]).
 */
internal class SiteAuditCreateController(
    private val engine: RulebookEngine,
    private val sender: SiteAuditSending,
    private val store: SiteAuditDraftStore,
    private val session: Session,
    private val scope: CoroutineScope,
    private val persistIn: CoroutineScope,
    /** [redrawSiteAuditPhoto] off the main thread in the app; a fake in tests. */
    private val redraw: suspend (file: File, spec: SiteAuditPhotoSpec) -> Boolean,
    /** Android's words for a photo that could not be read or drawn. */
    private val unreadable: String,
    /** Android's words for a photo the phone could not keep. */
    private val photoNotKept: String,
    /** The title a Multi-add photo starts with (iOS "Photo item"). */
    private val photoTitle: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = SiteAuditSender::newId,
) : SiteAuditCreateActions {
    private val owner = SiteAuditDraftOwner(session)
    private val _ui = MutableStateFlow(SiteAuditCreateUi())
    val ui: StateFlow<SiteAuditCreateUi> = _ui
    private var opened = false
    private var refreshing: Job? = null

    /** One write to the phone at a time; after [submitted] the sender owns the draft. */
    private val writing = Mutex()
    private var onDisk = false
    private var submitted = false

    /** Photo files of the item open in the editor that are not in the list yet. */
    private val unsavedPhotos = mutableSetOf<String>()

    /** The last Multi-add: the next one waits for it. */
    private var adding: Job? = null

    /** The page as it stood: which audit, where the person was in it, and the item open in the editor. [draft] only when the phone has none. */
    @Serializable
    private data class Filled(val id: String, val draft: SiteAuditDraft?, val step: SiteAuditStep, val jobLocked: Boolean, val item: SiteAuditDraftItem?, val itemIsNew: Boolean)

    /** What the page keeps for when Android closes the app; null before the form is open and while it is being submitted. */
    fun filled(): String? {
        val ui = _ui.value
        val draft = ui.draft?.takeIf { !ui.submitting } ?: return null
        ui.item?.photo?.takeIf { it.isNotEmpty() && !onDisk }?.let { store.photo(owner, draft.id, it).parentFile?.keepForPage() }
        // An audit can be long and Android keeps little with a page. Once sent it goes from the phone: its page needs the job.
        val kept = if (submitted) draft.copy(items = emptyList()) else draft.takeIf { !onDisk }
        return Filled(draft.id, kept, ui.step, ui.jobLocked, ui.item, ui.itemIsNew).asFilled()
    }

    /** Starts a new audit, on [job] when opened from one, opens the kept draft [draftId], or goes on from [filled]. Once. */
    fun open(job: SiteAuditDraftJob? = null, draftId: String? = null, filled: String? = null) {
        if (opened) return
        opened = true
        load(job, draftId, readFilled(filled))
    }

    private fun load(job: SiteAuditDraftJob?, draftId: String?, filled: Filled?) {
        scope.launch {
            val types = engine.siteAuditTypes()
            val general = engine.siteAuditTypeChips(listOf(""))?.single()
            val labels = engine.siteAuditFieldLabels()
            val today = engine.dayKeyInOrganizationZone(Instant.ofEpochMilli(nowMs()).toString(), session.timeZone)
            val author = engine.personSignatureName(session.user)
            if (types == null || general == null || labels == null || today.isNullOrBlank() || author == null) {
                _ui.update { it.copy(retry = { clearRetry(); load(job, draftId, filled) }) }
                return@launch
            }
            val kept = (filled?.id ?: draftId)?.let {
                store.waitForAdding(it)
                store.load(owner, it)
            }
            onDisk = kept != null
            val sent = kept == null && filled?.step == SiteAuditStep.Submitted
            submitted = sent || kept?.submitted == true
            // Opened from the hub's list and deleted meanwhile, or a new one: an empty audit.
            val draft = kept ?: filled?.draft
                ?: SiteAuditDraft(id = newId(), type = general, date = today, authorName = author, job = job)
            // The item that was open in the editor, with its photo unless that is gone from the phone: the editor then says so.
            val before = filled?.takeIf { !submitted && it.id == draft.id }?.item
            val photoGone = before != null && before.photo.isNotEmpty() && store.photo(owner, draft.id, before.photo).length() == 0L
            val item = if (photoGone) before?.copy(photo = "") else before
            item?.photo?.takeIf { it.isNotEmpty() && draft.items.none { saved -> saved.photo == it } }?.let(unsavedPhotos::add)
            _ui.update {
                it.copy(
                    draft = draft, types = types, labels = labels, retry = null, sent = sent,
                    // Never without a job: they could not pick one.
                    jobLocked = draft.job != null && (filled?.jobLocked ?: (kept == null)), item = item, itemIsNew = item != null && filled?.itemIsNew == true,
                    photoError = if (photoGone) unreadable else it.photoError,
                    step = when {
                        submitted -> SiteAuditStep.Submitted
                        filled != null && filled.id == draft.id && filled.step != SiteAuditStep.Submitted -> filled.step
                        draft.job != null && draft.items.isNotEmpty() -> SiteAuditStep.Items
                        else -> SiteAuditStep.Details
                    },
                )
            }
            refresh()
        }
    }

    private fun clearRetry() = _ui.update { it.copy(retry = null) }

    // MARK: Steps

    override fun next() {
        _ui.update {
            when {
                it.step == SiteAuditStep.Details && it.canGoToItems -> it.copy(step = SiteAuditStep.Items, notice = null)
                it.step == SiteAuditStep.Items && it.canPreview -> it.copy(step = SiteAuditStep.Preview, notice = null, addError = null)
                else -> it
            }
        }
        persist()
    }

    /** One step back; false on the first one (and once submitted), where the page itself closes. */
    override fun back(): Boolean {
        val ui = _ui.value
        if (ui.item != null) {
            closeItem()
            return true
        }
        val step = when (ui.step) {
            SiteAuditStep.Items -> SiteAuditStep.Details
            SiteAuditStep.Preview -> if (ui.submitting) return true else SiteAuditStep.Items
            else -> return false
        }
        _ui.update { it.copy(step = step, notice = null) }
        return true
    }

    // MARK: Details

    /** Changes the type, job, title or date. */
    override fun edit(change: (SiteAuditDraft) -> SiteAuditDraft) {
        _ui.update { ui -> ui.copy(draft = ui.draft?.let { change(it).copy(id = it.id, items = it.items, nextPlace = it.nextPlace) }) }
        refresh()
        persist()
    }

    /** The draft's job is not one of theirs any more: they pick another first. Too late once it is submitted. */
    fun jobGone() {
        if (_ui.value.submitting || submitted) return
        _ui.update { it.copy(step = SiteAuditStep.Details, item = null, jobLocked = false) }
        edit { it.copy(job = null) }
    }

    // MARK: Items

    /** "Add item": an empty item, given to the author as iOS does. */
    override fun newItem() = openItem(isNew = true) { draft -> SiteAuditDraftItem(newId(), photo = "", fileName = "", takenAtMs = 0, place = draft.nextPlace, assignee = draft.authorName) }

    override fun openItem(id: String) = openItem(isNew = false) { draft -> draft.items.firstOrNull { it.id == id } }

    private fun openItem(isNew: Boolean, find: (SiteAuditDraft) -> SiteAuditDraftItem?) {
        val item = _ui.value.draft?.let(find) ?: return
        _ui.update { it.copy(item = item, itemIsNew = isNew, itemReady = false, photoError = null) }
        refresh()
    }

    override fun editItem(change: (SiteAuditDraftItem) -> SiteAuditDraftItem) {
        _ui.update { ui -> ui.copy(item = ui.item?.let { change(it).copy(id = it.id, photo = it.photo, place = it.place) }) }
        refresh()
    }

    /** The editor's Save: the item goes into the list. A new one gets its place now: Multi-add may have used the first one meanwhile. */
    override fun saveItem() {
        val ui = _ui.value
        val item = ui.item?.takeIf { ui.canSaveItem } ?: return
        val before = ui.draft?.items?.firstOrNull { it.id == item.id }
        _ui.update { now ->
            val draft = now.draft ?: return@update now
            now.copy(
                draft = if (before == null) draft.copy(items = draft.items + item.copy(place = draft.nextPlace), nextPlace = draft.nextPlace + 1)
                else draft.copy(items = draft.items.map { if (it.id == item.id) item else it }),
                item = null, itemIsNew = false, photoError = null,
            )
        }
        unsavedPhotos -= item.photo
        dropUnsaved()
        refresh()
        // The photo it replaced goes once the new one is on the disk.
        persist(thenRemove = listOfNotNull(before?.photo?.takeIf { it != item.photo }))
    }

    /** The editor's Cancel. */
    override fun closeItem() {
        _ui.update { it.copy(item = null, itemIsNew = false, photoError = null) }
        dropUnsaved()
        refresh()
    }

    override fun removeItem(id: String) {
        val item = _ui.value.draft?.items?.firstOrNull { it.id == id } ?: return
        _ui.update { ui -> ui.copy(draft = ui.draft?.copy(items = ui.draft.items.filter { it.id != id })) }
        refresh()
        persist(thenRemove = listOf(item.photo))
    }

    private fun dropUnsaved() {
        val id = _ui.value.draft?.id ?: return
        val photos = unsavedPhotos.toList().also { unsavedPhotos.clear() }
        persistIn.launch { photos.forEach { store.removePhoto(owner, id, it) } }
    }

    // MARK: Photos

    /** False (with the rulebook's words shown) when a picked photo is already refused on its size, before it is copied. */
    suspend fun mayCopy(fileName: String, declaredType: String?, sizeBytes: Long, refused: (String) -> Unit): Boolean =
        when (val checked = sender.checkPhotoBeforeCopy(fileName, declaredType, sizeBytes)) {
            null, is UploadCheckResult.Allowed -> true
            is UploadCheckResult.Refused -> false.also { refused(checked.message) }
            UploadCheckResult.RulesUnavailable -> false.also { _ui.update { it.copy(retry = ::clearRetry) } }
        }

    /**
     * The photo picked for the item [itemId] could not be read (or there is no camera): [message], or the "could not be
     * read" line. Nothing is said once that item is closed.
     */
    fun photoRefused(itemId: String?, message: String = unreadable) =
        _ui.update { if (it.item == null || it.item.id != itemId) it else it.copy(photoError = message) }

    /** A photo of Multi-add that could not be added, as [photoRefused]. */
    fun addRefused(message: String = unreadable) = _ui.update { it.copy(addError = message) }

    /**
     * The photo of the item [itemId], which was open when the camera or library was: taken, taken again, or picked. Dropped
     * when that item is no longer the open one, so it never lands on another. [pick] copies or moves it to where the form keeps
     * its files (null: it could not, and has said why).
     */
    fun itemPhoto(itemId: String?, pick: suspend () -> UploadSource?) {
        _ui.update { if (it.item?.id == itemId) it.copy(photoError = null) else it }
        if (itemId != null) _ui.update { it.copy(photosComing = it.photosComing + itemId) }
        scope.launch {
            try {
                // After Android closed the app behind the camera, the photo is here before the form is open again.
                _ui.first { it.draft != null }
                val photo = pick()?.let { source -> keep(source) { photoRefused(itemId, it) } } ?: return@launch
                if (itemId == null || _ui.value.item?.id != itemId) {
                    _ui.value.draft?.let { store.removePhoto(owner, it.id, photo.name) }
                    return@launch
                }
                unsavedPhotos += photo.name
                _ui.update { ui -> ui.copy(item = ui.item?.copy(photo = photo.name, fileName = photo.fileName, declaredType = JPEG, takenAtMs = photo.takenAtMs), photoError = null) }
                refresh()
            } finally {
                if (itemId != null) _ui.update { it.copy(photosComing = it.photosComing - itemId) }
            }
        }
    }

    /**
     * The camera's photo for the item [itemId]: [move] takes it out of the viewer's swept folder, null when there is none. Here
     * and not on the page, so Save waits for it too, and a page made again meanwhile (the phone turned) does not lose it.
     */
    fun cameraPhoto(itemId: String?, move: suspend () -> File?) = itemPhoto(itemId) {
        val file = move()
        if (file == null) photoRefused(itemId)
        // A camera photo is JPEG; its bytes are checked by `uploadAllowed`.
        file?.let { UploadSource(it, "${it.nameWithoutExtension}.jpg", null, photo = true) }
    }

    /**
     * "Multi-add": each photo becomes an item called [photoTitle] until it is given its own title, as iOS. [pick] copies the photo when its turn comes (null: it
     * could not be read). One after another, so they stay in the order picked. It goes on when the page closes; the draft
     * opens again once it is done ([SiteAuditDraftStore.waitForAdding]), so two forms never write one draft. Only the first
     * [MOST_PHOTOS_AT_ONCE] are taken: [notAdded] says how many were not, in the place of a photo that was refused.
     */
    fun multiAdd(picked: List<suspend () -> UploadSource?>, notAdded: (Int) -> String = { unreadable }) {
        val picks = picked.take(MOST_PHOTOS_AT_ONCE)
        if (picks.isEmpty()) return
        val id = _ui.value.draft?.id
        if (id == null) {
            // As [itemPhoto]: the form is on its way.
            scope.launch { _ui.first { it.draft != null }; multiAdd(picked, notAdded) }
            return
        }
        _ui.update { it.copy(adding = it.adding + picks.size, addError = (picked.size - picks.size).takeIf { more -> more > 0 }?.let(notAdded)) }
        val before = adding
        val job = scope.launch {
            before?.join()
            for (pick in picks) {
                val source = pick()
                val photo = source?.let { keep(it, ::addRefused) }
                if (photo != null) _ui.update { ui ->
                    val draft = ui.draft ?: return@update ui
                    val item = SiteAuditDraftItem(newId(), photo.name, photo.fileName, JPEG, photo.takenAtMs, draft.nextPlace, title = photoTitle, assignee = draft.authorName)
                    ui.copy(draft = draft.copy(items = draft.items + item, nextPlace = draft.nextPlace + 1))
                }
                _ui.update { it.copy(adding = it.adding - 1) }
                refresh()
                persist().join()
            }
        }
        adding = job
        store.adding(id, job)
    }

    /** A photo kept with the draft, a JPEG: its [name] there, the [fileName] it goes up with, and when it was added. */
    private class KeptPhoto(val name: String, val fileName: String, val takenAtMs: Long)

    /**
     * Checks a picked photo, draws it again as `SITE_AUDIT_PHOTO_SPEC` says and keeps that one with the draft, so the
     * draft, the PDF and the upload all have the same photo.
     */
    private suspend fun keep(source: UploadSource, refused: (String) -> Unit): KeptPhoto? {
        val taken = nowMs()
        val id = _ui.value.draft?.id ?: return null
        val refusal = when (val checked = sender.checkPhoto(source)) {
            is UploadCheckResult.Allowed -> {
                val spec = engine.siteAuditPhotoSpec() ?: return noRules(source)
                unreadable.takeUnless { redraw(source.file, spec) }
            }
            is UploadCheckResult.Refused -> checked.message
            UploadCheckResult.RulesUnavailable -> return noRules(source)
        }
        if (refusal != null) {
            source.file.delete()
            refused(refusal)
            return null
        }
        val name = store.addPhoto(owner, id, newId(), source.file)
        if (name == null) {
            source.file.delete()
            // With the photo's own message: the next save that works clears [SiteAuditNotice.NotKept].
            refused(photoNotKept)
            return null
        }
        return KeptPhoto(name, source.fileName.substringBeforeLast('.').ifBlank { "photo" } + ".jpg", taken)
    }

    /** No rulebook answer: the photo is not taken, and the page says so. */
    private fun noRules(source: UploadSource): KeptPhoto? {
        source.file.delete()
        _ui.update { it.copy(retry = ::clearRetry) }
        return null
    }

    override fun photo(item: SiteAuditDraftItem): File? = _ui.value.draft?.takeIf { item.photo.isNotEmpty() }?.let { store.photo(owner, it.id, item.photo) }

    // MARK: Submit

    /** "Submit & generate PDF": kept on the phone as submitted, then sent; the page may close at once. */
    override fun submit() {
        // [submitted]: it is on the phone to send; keeping it again after it went would send it twice.
        if (submitted || !_ui.value.canSubmit) return
        _ui.update { it.copy(submitting = true, notice = null) }
        scope.launch {
            val result = writing.withLock {
                val draft = _ui.value.draft ?: return@launch
                sender.submit(session, draft).also {
                    if (it == SiteAuditSubmit.Kept) {
                        submitted = true
                        onDisk = true
                    }
                }
            }
            Feedback.saved(FeedbackOutcomes.siteAudit(result))
            _ui.update {
                when (result) {
                    SiteAuditSubmit.Kept -> it.copy(submitting = false, step = SiteAuditStep.Submitted)
                    is SiteAuditSubmit.Refused -> it.copy(submitting = false, notice = SiteAuditNotice.Text(result.message))
                    SiteAuditSubmit.NotAllowed -> it.copy(submitting = false, notice = SiteAuditNotice.NotAllowed)
                    SiteAuditSubmit.NotKept -> it.copy(submitting = false, notice = SiteAuditNotice.NotKept)
                    SiteAuditSubmit.RulesUnavailable -> it.copy(submitting = false, retry = { clearRetry(); submit() })
                }
            }
        }
    }

    // MARK: Keeping and counting

    /**
     * Keeps the draft as it is now. Nothing before the first item; from then on every change, even when all items are
     * removed (iOS `draftSnapshot`). [thenRemove]: photos the kept draft no longer names.
     */
    private fun persist(thenRemove: List<String> = emptyList()): Job =
        persistIn.launch {
            writing.withLock {
                val draft = _ui.value.draft
                if (draft == null || submitted || (!onDisk && draft.items.isEmpty())) return@withLock
                if (store.save(owner, draft.copy(updatedAtMs = nowMs()))) {
                    onDisk = true
                    _ui.update { if (it.notice == SiteAuditNotice.NotKept) it.copy(notice = null) else it }
                    val used = _ui.value.draft?.items.orEmpty().map { it.photo }
                    thenRemove.filter { it !in used }.forEach { store.removePhoto(owner, draft.id, it) }
                } else {
                    _ui.update { it.copy(notice = SiteAuditNotice.NotKept) }
                }
            }
        }

    /** The counters, day texts and what is missing, from the rulebook, for what is there now. */
    private fun refresh() {
        val asked = _ui.value
        val draft = asked.draft ?: return
        refreshing?.cancel()
        refreshing = scope.launch {
            val item = asked.item
            val fields = listOf("customTitle" to draft.customTitle) + item?.let {
                listOf("title" to it.title, "comments" to it.comments, "assignee" to it.assignee, "location" to it.location, "annotations" to it.annotations)
            }.orEmpty()
            val counters = engine.siteAuditFieldCounters(fields)
            val dateText = engine.dayKeyTextEach(listOf(draft.date))?.single()
            val problem = sender.problem(draft)
            val itemProblem = item?.let { sender.problem(draft.copy(customTitle = "", items = listOf(it))) }
            _ui.update {
                if (counters == null || dateText == null || problem == null || (item != null && itemProblem == null)) it.copy(retry = { clearRetry(); refresh() })
                else it.copy(
                    counters = fields.map { (field, _) -> field }.zip(counters).toMap(), dateText = dateText,
                    problem = problem.value,
                    itemReady = itemProblem != null && itemProblem.value == null,
                )
            }
        }
    }
}
