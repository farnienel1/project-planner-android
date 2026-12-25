package us.projectplanner.android.ui.site

import java.io.File
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteAuditDraft
import us.projectplanner.android.data.SiteAuditDraftItem
import us.projectplanner.android.data.SiteAuditDraftJob
import us.projectplanner.android.data.SiteAuditDraftOwner
import us.projectplanner.android.data.SiteAuditDraftStore
import us.projectplanner.android.data.SiteAuditOpened
import us.projectplanner.android.data.SiteAuditSendState
import us.projectplanner.android.data.SiteAuditSender
import us.projectplanner.android.data.SiteAuditSending
import us.projectplanner.android.data.SiteAuditSubmit
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditFieldCounter
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec
import us.projectplanner.android.rulebook.canSetSiteAuditVisibility
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.siteAuditFieldCounters
import us.projectplanner.android.rulebook.siteAuditFieldLabels
import us.projectplanner.android.rulebook.siteAuditPhotoSpec
import us.projectplanner.android.rulebook.siteAuditPhotoStampText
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

    /** The change did not reach the server: "This audit could not be saved. Check the connection and try again.", then the server's own words, if any. */
    data class NotSaved(val message: String?) : SiteAuditNotice

    /** The saved audit could not be read, or is no longer there. */
    data class NotOpened(val gone: Boolean) : SiteAuditNotice
}

/** A photo of Multi-add on its way to the list, where it is shown at once (iOS's placeholder). [before]: what was added after it. */
data class SiteAuditPhotoComing(val id: String, val before: Set<String> = emptySet())

/** A row of the items list: an item, or ([item] null) a photo still on its way. */
data class SiteAuditItemRow(val id: String, val item: SiteAuditDraftItem?)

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
    /** Multi-add's photos still being copied or checked, in the order picked. Not in the kept draft, as on iOS. */
    val coming: List<SiteAuditPhotoComing> = emptyList(),
    /** The kept draft opens once the photos its last page was still adding are in: one of them may never come. */
    val opensAfterPhotos: Boolean = false,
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
    /** Said with a saved change: somebody else took off an item this person changed (`siteAuditDroppedItemsText`). */
    val dropped: String? = null,
    /** The saved audit this form changes, as it was opened, under its own id; [draft]'s id is only its folder on this phone. Null: a new audit. */
    val opened: SiteAuditDraft? = null,
    /** The page is for changing a saved audit, also before that is read ([opened]). */
    val changing: Boolean = opened != null,
    /** This person is offered "Visible to operatives" (`canSetSiteAuditVisibility`). */
    val mayHide: Boolean = false,
    /** A saved audit's photos on this phone, by link; null: that one could not be read. */
    val savedPhotos: Map<String, File?> = emptyMap(),
) {
    /** The stored photo of [item] is still on its way here. */
    fun photoOnItsWay(item: SiteAuditDraftItem): Boolean = item.photo.isEmpty() && item.imageUrl != null && item.imageUrl !in savedPhotos

    /** The stored photo of [item] could not be read. It stays with the audit unless another is taken. */
    fun photoUnread(item: SiteAuditDraftItem): Boolean = item.photo.isEmpty() && item.imageUrl in savedPhotos && savedPhotos[item.imageUrl] == null

    /** Where the submitted audit is, from the sender's [states] (those since the app started). */
    fun sending(states: Map<String, SiteAuditSendState>): SiteAuditSendState? = draft?.let { states[it.id] } ?: SiteAuditSendState.Saved.takeIf { sent }

    /** How many photos of Multi-add are still on their way. */
    val adding: Int get() = coming.size

    /** The items and the photos on their way, in the order they were added. */
    val rows: List<SiteAuditItemRow> get() = draft?.items.orEmpty().mapTo(mutableListOf()) { SiteAuditItemRow(it.id, it) }.also { rows ->
        for (photo in coming) rows.add(photo.placeAmong(rows.map { it.id }), SiteAuditItemRow(photo.id, null))
    }

    /** iOS `canGoNext`. */
    val canGoToItems: Boolean get() = draft?.job != null && (opened != null || draft.authorName.isNotBlank())
    val canPreview: Boolean get() = draft?.items.orEmpty().isNotEmpty() && adding == 0

    /** The open item has a photo on its way. */
    val photoComing: Boolean get() = item != null && item.id in photosComing

    /** iOS `canSave` of the item editor: a photo, and nothing the rulebook refuses. A photo on its way is waited for, or the one it replaces would be saved. */
    val canSaveItem: Boolean get() = item != null && (item.photo.isNotEmpty() || item.imageUrl != null) && itemReady && !photoComing
    val canSubmit: Boolean get() = canPreview && !submitting && problem == null
}

/** Where the photo goes among [ids]: in front of the first one added after it, else last. */
private fun SiteAuditPhotoComing.placeAmong(ids: List<String>): Int = ids.indexOfFirst { it in before }.let { if (it < 0) ids.size else it }

/** The most photos of Multi-add copied at one time (iOS `multiAddParallelLoads`). */
private const val COPIES_AT_ONCE = 3

/** A photo not here after this long (one that is only in the cloud) lets the next one start. */
private const val SLOW_COPY_MS = 4_000L

/** The type of every photo kept with a new audit ([redrawSiteAuditPhoto]). */
private const val JPEG = "image/jpeg"

/**
 * A new site audit on a job (parity A53; iOS `SiteAuditCreateFlowView`, `SiteAuditAddItemView`): Details, Items, Audit
 * preview, Submit. The words, types, counters and refusals are the rulebook's; saving is [SiteAuditSending]'s.
 *
 * Kept on the phone as the person works ([SiteAuditDraftStore]) from its first item on, as iOS, so it survives the app
 * closing; [persistIn] outlives the page, so the last words typed are kept too. Nothing is uploaded before Submit.
 * The page itself keeps which audit it was, and the item open in the editor ([filled]).
 *
 * The same form changes a saved audit (iOS `existingAudit`): Details, Items, then Save, for what [SiteAuditSending.openSaved]
 * read. It is never a draft: closing the page leaves the audit as it was, and only its new photos are on the phone meanwhile.
 */
internal class SiteAuditCreateController(
    private val engine: RulebookEngine,
    private val sender: SiteAuditSending,
    private val store: SiteAuditDraftStore,
    private val session: Session,
    private val scope: CoroutineScope,
    private val persistIn: CoroutineScope,
    /** [redrawSiteAuditPhoto] off the main thread in the app; a fake in tests. */
    private val redraw: suspend (file: File, spec: SiteAuditPhotoSpec, stamp: String) -> Boolean,
    /** Android's words for a photo that could not be read or drawn. */
    private val unreadable: String,
    /** Android's words for a photo the phone could not keep. */
    private val photoNotKept: String,
    /** The title a Multi-add photo starts with (iOS "Photo item"). */
    private val photoTitle: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = SiteAuditSender::newId,
    /** A saved audit's photo, by its link; null when it could not be read. */
    private val savedPhoto: suspend (link: String) -> File? = { null },
    /** What Submit, or a saved audit's Save, could not do, for the app to say once the page has closed; null when it starts or went through. */
    private val failed: (LateReason?) -> Unit = {},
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

    /** The last Multi-add and those before it; and its photos having all been started, which the next one waits for. */
    private var adding: Job? = null
    private var started: Job? = null
    private val copies = Semaphore(COPIES_AT_ONCE)

    /** The photos of Multi-add on their way, by the id their item will have. */
    private val bringing = mutableMapOf<String, Job>()

    /** A photo on its way to the item [itemId], for as long as somebody waits for it. */
    private class Wait(val itemId: String?) {
        var job: Job? = null
    }

    private val waits = mutableListOf<Wait>()

    /** The page as it stood: which audit, where the person was in it, and the item open in the editor. [draft] only when the phone has none. */
    @Serializable
    private data class Filled(val id: String, val draft: SiteAuditDraft?, val step: SiteAuditStep, val jobLocked: Boolean, val item: SiteAuditDraftItem?, val itemIsNew: Boolean, val opened: SiteAuditDraft? = null, val saving: Boolean = false, val dropped: String? = null)

    /**
     * What the page keeps for when Android closes the app; null before the form is open, and while a new audit is being
     * submitted: that one is on the phone. A saved audit's change is only here until the server has it.
     */
    fun filled(): String? {
        val ui = _ui.value
        val draft = ui.draft?.takeIf { !ui.submitting || ui.opened != null } ?: return null
        // A saved audit's new photos are kept by this page alone.
        (listOfNotNull(ui.item) + draft.items.filter { ui.opened != null }).firstOrNull { it.photo.isNotEmpty() && !onDisk }
            ?.let { store.photo(owner, draft.id, it.photo).parentFile?.keepForPage() }
        // An audit can be long and Android keeps little with a page. Once sent it goes from the phone: its page needs the job.
        val kept = if (submitted) draft.copy(items = emptyList()) else draft.takeIf { !onDisk }
        return Filled(draft.id, kept, ui.step, ui.jobLocked, ui.item, ui.itemIsNew, ui.opened, saving = ui.submitting, dropped = ui.dropped).asFilled()
    }

    /** Starts a new audit, on [job] when opened from one, opens the kept draft [draftId], or goes on from [filled]. Once. */
    fun open(job: SiteAuditDraftJob? = null, draftId: String? = null, filled: String? = null) = once { load(job, draftId, readFilled(filled)) }

    /** Opens the saved audit [id] of a job of [kind] to be changed, or goes on from [filled]. Once. */
    fun openSaved(id: String, kind: String, filled: String? = null) = once { loadSaved(id, kind, readFilled<Filled>(filled)?.takeIf { it.opened != null }) }

    private fun once(load: () -> Unit) {
        if (opened) return
        opened = true
        load()
    }

    private fun loadSaved(id: String, kind: String, filled: Filled?) {
        _ui.update { it.copy(changing = true) }
        // Closed while it was being saved: its new photos go from the phone only once the server has the change, so it is read again.
        val landed = filled != null && filled.saving &&
            filled.draft?.items.orEmpty().any { it.photo.isNotEmpty() && store.photo(owner, filled.id, it.photo).length() == 0L }
        if (filled != null && !landed) return load(null, null, filled)
        scope.launch {
            val again = { clearRetry(); loadSaved(id, kind, null) }
            when (val read = sender.openSaved(session, id, kind)) {
                is SiteAuditOpened.Ready -> load(null, null, Filled(newId(), null, SiteAuditStep.Details, jobLocked = true, null, false, read.draft))
                SiteAuditOpened.RulesUnavailable -> _ui.update { it.copy(retry = again) }
                SiteAuditOpened.NotAllowed -> _ui.update { it.copy(notice = SiteAuditNotice.NotAllowed) }
                SiteAuditOpened.Gone -> _ui.update { it.copy(notice = SiteAuditNotice.NotOpened(gone = true)) }
                SiteAuditOpened.NotRead -> _ui.update { it.copy(notice = SiteAuditNotice.NotOpened(gone = false)) }
            }
        }
    }

    private fun load(job: SiteAuditDraftJob?, draftId: String?, filled: Filled?) {
        opening = filled?.id ?: draftId
        scope.launch {
            val types = engine.siteAuditTypes()
            val general = engine.siteAuditTypeChips(listOf(""))?.single()
            val labels = engine.siteAuditFieldLabels()
            val today = engine.dayKeyInOrganizationZone(Instant.ofEpochMilli(nowMs()).toString(), session.timeZone)
            val author = engine.personSignatureName(session.user)
            val mayHide = engine.canSetSiteAuditVisibility(session.userDocument)
            if (types == null || general == null || labels == null || today.isNullOrBlank() || author == null || mayHide == null) {
                _ui.update { it.copy(retry = { clearRetry(); load(job, draftId, filled) }) }
                return@launch
            }
            val kept = (filled?.id ?: draftId)?.let { id ->
                _ui.update { it.copy(opensAfterPhotos = store.isAdding(id)) }
                store.waitForAdding(id)
                _ui.update { it.copy(opensAfterPhotos = false) }
                store.load(owner, id)
            }
            onDisk = kept != null
            val sent = kept == null && filled?.step == SiteAuditStep.Submitted
            submitted = sent || kept?.submitted == true
            // Opened from the hub's list and deleted meanwhile, or a new one: an empty audit.
            val changes = filled?.opened
            val folder = filled?.id
            val draft = kept ?: filled?.draft ?: changes?.copy(id = folder ?: newId())
                ?: SiteAuditDraft(id = newId(), type = general, date = today, authorName = author, job = job)
            // The item that was open in the editor, with its photo unless that is gone from the phone: the editor then says so.
            val before = filled?.takeIf { !submitted && it.id == draft.id }?.item
            val photoGone = before != null && before.photo.isNotEmpty() && store.photo(owner, draft.id, before.photo).length() == 0L
            val item = if (photoGone) before?.copy(photo = "") else before
            item?.photo?.takeIf { it.isNotEmpty() && draft.items.none { saved -> saved.photo == it } }?.let(unsavedPhotos::add)
            _ui.update {
                it.copy(
                    draft = draft, labels = labels, retry = null, sent = sent, dropped = filled?.dropped, opened = changes, mayHide = mayHide,
                    // A type an old app stored stays one of the choices, as on the website.
                    types = listOfNotNull(changes?.type?.takeIf { type -> type.isNotEmpty() && type !in types }) + types,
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
            for (link in changes?.items.orEmpty().mapNotNull { it.imageUrl }.distinct()) {
                val photo = savedPhoto(link)
                _ui.update { it.copy(savedPhotos = it.savedPhotos + (link to photo)) }
            }
        }
    }

    /** The kept draft being opened. */
    private var opening: String? = null

    override fun openWithoutPhotos() {
        opening?.let(store::stopAdding)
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
            SiteAuditStep.Items -> if (ui.submitting) return true else SiteAuditStep.Details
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
        if (_ui.value.submitting || submitted || _ui.value.opened != null) return
        _ui.update { it.copy(step = SiteAuditStep.Details, item = null, jobLocked = false) }
        edit { it.copy(job = null) }
    }

    // MARK: Items

    /** "Add item": an empty item, given to the author as iOS does. */
    override fun newItem() = openItem(isNew = true) { draft -> SiteAuditDraftItem(newId(), photo = "", fileName = "", takenAtMs = 0, place = draft.nextPlace, assignee = draft.authorName) }

    override fun openItem(id: String) = openItem(isNew = false) { draft -> draft.items.firstOrNull { it.id == id } }

    private fun openItem(isNew: Boolean, find: (SiteAuditDraft) -> SiteAuditDraftItem?) {
        if (_ui.value.submitting) return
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
        if (before == null) _ui.update { now -> now.copy(coming = now.coming.map { it.copy(before = it.before + item.id) }) }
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
        // A photo on its way is not for the same item opened again.
        stopPhoto()
        _ui.update { it.copy(item = null, itemIsNew = false, photoError = null) }
        dropUnsaved()
        refresh()
    }

    /** The bin. A photo still on its way is let go (iOS: "deleting a stuck placeholder lets the person carry on"). */
    override fun removeItem(id: String) {
        if (_ui.value.submitting) return
        if (comes(id)) {
            noLongerComes(id)
            bringing.remove(id)?.cancel()
            return
        }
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
        val wait = Wait(itemId).also(waits::add)
        wait.job = scope.launch {
            try {
                // After Android closed the app behind the camera, the photo is here before the form is open again.
                _ui.first { it.draft != null }
                val source = copied(pick) ?: return@launch
                val photo = keepWhole(source, nowMs()) { if (wait in waits) photoRefused(itemId, it) } ?: return@launch
                if (itemId == null || wait !in waits || _ui.value.item?.id != itemId) return@launch dropPhoto(photo)
                unsavedPhotos += photo.name
                _ui.update { ui -> ui.copy(item = ui.item?.copy(photo = photo.name, fileName = photo.fileName, declaredType = JPEG, takenAtMs = photo.takenAtMs, imageUrl = null), photoError = null) }
                refresh()
            } finally {
                noLongerWaits(wait)
            }
        }
    }

    private fun noLongerWaits(wait: Wait) {
        if (waits.remove(wait) && wait.itemId != null) _ui.update { it.copy(photosComing = it.photosComing - wait.itemId) }
    }

    /**
     * Stops waiting for the open item's photo: the one it had and every word typed stay, and Take, Library and Save are there
     * again. On iOS that wait is in the system's own picker, whose Cancel goes back to the item as it was.
     */
    override fun stopPhoto() {
        val itemId = _ui.value.item?.id ?: return
        waits.filter { it.itemId == itemId }.forEach {
            noLongerWaits(it)
            it.job?.cancel()
        }
    }

    /**
     * The photo [pick] copies. A copy out of the cloud that has stopped answering cannot be stopped: who is cancelled while
     * they wait for it goes at once, and a photo that comes after that is deleted.
     */
    private suspend fun copied(pick: suspend () -> UploadSource?): UploadSource? {
        val copy = persistIn.async { pick().also { if (!isActive) it?.file?.delete() } }
        try {
            return copy.await()
        } catch (e: CancellationException) {
            copy.cancel()
            // It had come at that very moment.
            if (!copy.isCancelled) copy.await()?.file?.delete()
            throw e
        }
    }

    /** [keep], to its end even when nobody waits any more: half-way it would leave a file behind. */
    private suspend fun keepWhole(source: UploadSource, takenAtMs: Long, refused: (String) -> Unit): KeptPhoto? = withContext(NonCancellable) { keep(source, takenAtMs, refused) }

    /** A photo kept for an item that no longer wants it. */
    private fun dropPhoto(photo: KeptPhoto) {
        val id = _ui.value.draft?.id ?: return
        persistIn.launch { store.removePhoto(owner, id, photo.name) }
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
     * "Multi-add": each photo becomes an item called [photoTitle] until it is given its own title, as iOS, and is in the list at
     * once, in the order picked, as one on its way. [pick] copies the photo when its turn comes (null: it could not be read).
     * One after another; one that takes long does not hold the next, up to [COPIES_AT_ONCE] together, and the bin lets it go
     * ([removeItem]). It goes on when the page closes; the draft opens again once it is done
     * ([SiteAuditDraftStore.waitForAdding]) or they are left out ([openWithoutPhotos]), so two forms never write one draft.
     * Only the first [MOST_PHOTOS_AT_ONCE] are taken: [notAdded] says how many were not, in the place of a photo that was refused.
     */
    fun multiAdd(picked: List<suspend () -> UploadSource?>, notAdded: (Int) -> String = { unreadable }) {
        val picks = picked.take(MOST_PHOTOS_AT_ONCE).map { newId() to it }
        if (picks.isEmpty() || _ui.value.submitting) return
        val id = _ui.value.draft?.id
        if (id == null) {
            // As [itemPhoto]: the form is on its way.
            scope.launch { _ui.first { it.draft != null }; multiAdd(picked, notAdded) }
            return
        }
        _ui.update { it.copy(coming = it.coming + picks.map { (photo, _) -> SiteAuditPhotoComing(photo) }, addError = (picked.size - picks.size).takeIf { more -> more > 0 }?.let(notAdded)) }
        val pickedAt = nowMs()
        val earlier = adding
        val before = started
        val allStarted = Job()
        val job = scope.launch {
            before?.join()
            for ((photo, pick) in picks) {
                if (!comes(photo)) continue
                val one = launch { copies.withPermit { bring(photo, pickedAt, pick) } }
                bringing[photo] = one
                withTimeoutOrNull(SLOW_COPY_MS) { one.join() }
            }
            allStarted.complete()
            earlier?.join()
        }
        job.invokeOnCompletion { cause ->
            allStarted.complete()
            if (cause != null) earlier?.cancel()
        }
        adding = job
        started = allStarted
        store.adding(id, job)
    }

    /** One photo of Multi-add into the list, under [id]; it is dated [pickedAt], not when its copy came (iOS `capturedAt`). */
    private suspend fun bring(id: String, pickedAt: Long, pick: suspend () -> UploadSource?) {
        try {
            val source = copied(pick) ?: return
            val photo = keepWhole(source, pickedAt) { if (comes(id)) addRefused(it) } ?: return
            // Let go meanwhile, or the draft is open on another page by now ([openWithoutPhotos]).
            if (!comes(id) || !currentCoroutineContext().isActive) return dropPhoto(photo)
            _ui.update { ui ->
                val draft = ui.draft ?: return@update ui
                val item = SiteAuditDraftItem(id, photo.name, photo.fileName, JPEG, photo.takenAtMs, draft.nextPlace, title = photoTitle, assignee = draft.authorName)
                val at = ui.coming.indexOfFirst { it.id == id }
                val place = ui.coming[at].placeAmong(draft.items.map { it.id })
                ui.copy(
                    draft = draft.copy(items = draft.items.take(place) + item + draft.items.drop(place), nextPlace = draft.nextPlace + 1),
                    // Those picked before it stay in front of it.
                    coming = ui.coming.take(at).map { it.copy(before = it.before + id) } + ui.coming.drop(at + 1),
                )
            }
            refresh()
            // Its save has ended before the draft opens on another page, which would else miss it.
            withContext(NonCancellable) { persist().join() }
        } finally {
            bringing -= id
            noLongerComes(id)
        }
    }

    private fun comes(id: String) = _ui.value.coming.any { it.id == id }

    private fun noLongerComes(id: String) = _ui.update { ui -> ui.copy(coming = ui.coming.filter { it.id != id }) }

    /** A photo kept with the draft, a JPEG: its [name] there, the [fileName] it goes up with, and when it was added. */
    private class KeptPhoto(val name: String, val fileName: String, val takenAtMs: Long)

    /**
     * Checks a picked photo, draws it again as `SITE_AUDIT_PHOTO_SPEC` says with its date on it and keeps that one with the
     * draft, so the draft, the PDF and the upload all have the same photo. The date is `siteAuditPhotoStampText` of
     * [takenAtMs], the moment the item stores, in the organisation's zone (P700).
     */
    private suspend fun keep(source: UploadSource, takenAtMs: Long, refused: (String) -> Unit): KeptPhoto? {
        val id = _ui.value.draft?.id ?: return null
        val refusal = when (val checked = sender.checkPhoto(source)) {
            is UploadCheckResult.Allowed -> {
                val spec = engine.siteAuditPhotoSpec() ?: return noRules(source)
                val stamp = engine.siteAuditPhotoStampText(takenAtMs, session.timeZone) ?: return noRules(source)
                unreadable.takeUnless { redraw(source.file, spec, stamp) }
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
        return KeptPhoto(name, source.fileName.substringBeforeLast('.').ifBlank { "photo" } + ".jpg", takenAtMs)
    }

    /** No rulebook answer: the photo is not taken, and the page says so. */
    private fun noRules(source: UploadSource): KeptPhoto? {
        source.file.delete()
        _ui.update { it.copy(retry = ::clearRetry) }
        return null
    }

    override fun photo(item: SiteAuditDraftItem): File? =
        if (item.photo.isEmpty()) _ui.value.savedPhotos[item.imageUrl] else _ui.value.draft?.let { store.photo(owner, it.id, item.photo) }

    // MARK: Submit

    /** "Submit & generate PDF": kept on the phone as submitted, then sent; the page may close at once. A saved audit's Save waits for the server. */
    override fun submit() {
        // [submitted]: it is on the phone to send; keeping it again after it went would send it twice.
        if (submitted || !_ui.value.canSubmit) return
        _ui.update { it.copy(submitting = true, notice = null) }
        failed(null)
        scope.launch {
            val result = writing.withLock {
                val ui = _ui.value
                val draft = ui.draft ?: return@launch
                val came = if (ui.opened == null) sender.submit(session, draft) else sender.change(session, ui.opened, draft)
                if (came == SiteAuditSubmit.Kept || came == SiteAuditSubmit.Saved || came is SiteAuditSubmit.SavedExcept) {
                    submitted = true
                    onDisk = true
                }
                came
            }
            Feedback.saved(FeedbackOutcomes.siteAudit(result))
            _ui.update {
                when (result) {
                    SiteAuditSubmit.Kept -> it.copy(submitting = false, step = SiteAuditStep.Submitted)
                    SiteAuditSubmit.Saved -> it.copy(submitting = false, step = SiteAuditStep.Submitted, sent = true)
                    is SiteAuditSubmit.SavedExcept -> it.copy(submitting = false, step = SiteAuditStep.Submitted, sent = true, dropped = result.message)
                    is SiteAuditSubmit.NotSaved -> it.copy(submitting = false, notice = SiteAuditNotice.NotSaved(result.message))
                    is SiteAuditSubmit.Refused -> it.copy(submitting = false, notice = SiteAuditNotice.Text(result.message))
                    SiteAuditSubmit.NotAllowed -> it.copy(submitting = false, notice = SiteAuditNotice.NotAllowed)
                    SiteAuditSubmit.NotKept -> it.copy(submitting = false, notice = SiteAuditNotice.NotKept)
                    SiteAuditSubmit.RulesUnavailable -> it.copy(submitting = false, retry = { clearRetry(); submit() })
                }
            }
            failed(late(result))
        }
    }

    /** [result] as the app says it when no page is left, in the page's own words, under the audit's own title when it has one. */
    private fun late(result: SiteAuditSubmit): LateReason? {
        val about = _ui.value.draft?.customTitle
        return when (result) {
            SiteAuditSubmit.Kept, SiteAuditSubmit.Saved -> null
            is SiteAuditSubmit.SavedExcept -> LateReason.Words(result.message, about)
            is SiteAuditSubmit.NotSaved -> result.message?.let { LateReason.Own(R.string.site_audit_last_error, about, it) } ?: LateReason.Own(R.string.personal_audit_failed, about)
            is SiteAuditSubmit.Refused -> LateReason.Words(result.message, about)
            SiteAuditSubmit.NotAllowed -> LateReason.Own(R.string.personal_audit_cannot_save, about)
            SiteAuditSubmit.NotKept -> LateReason.Own(R.string.site_audit_not_kept, about)
            SiteAuditSubmit.RulesUnavailable -> LateReason.NoRules(about)
        }
    }

    /** It is said over the app instead. */
    fun failedTold() = _ui.update { it.copy(notice = null) }

    // MARK: Keeping and counting

    /**
     * Keeps the draft as it is now. Nothing before the first item; from then on every change, even when all items are
     * removed (iOS `draftSnapshot`). [thenRemove]: photos the kept draft no longer names.
     */
    private fun persist(thenRemove: List<String> = emptyList()): Job =
        persistIn.launch {
            writing.withLock {
                val draft = _ui.value.draft
                val used = { _ui.value.draft?.items.orEmpty().map { it.photo } }
                if (draft == null || submitted) return@withLock
                // A saved audit's form is never a draft on the phone.
                if (_ui.value.opened != null) return@withLock thenRemove.filter { it.isNotEmpty() && it !in used() }.forEach { store.removePhoto(owner, draft.id, it) }
                if (!onDisk && draft.items.isEmpty()) return@withLock
                if (store.save(owner, draft.copy(updatedAtMs = nowMs()))) {
                    onDisk = true
                    _ui.update { if (it.notice == SiteAuditNotice.NotKept) it.copy(notice = null) else it }
                    thenRemove.filter { it.isNotEmpty() && it !in used() }.forEach { store.removePhoto(owner, draft.id, it) }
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
            val changes = asked.opened
            val was = changes?.items?.firstOrNull { it.id == item?.id }
            // A text the saved audit already has is never too long while it is left as it is.
            val stored = listOfNotNull(changes?.let { "customTitle" to it.customTitle }) + was?.let {
                listOf("title" to it.title, "comments" to it.comments, "assignee" to it.assignee, "location" to it.location, "annotations" to it.annotations)
            }.orEmpty()
            val counters = engine.siteAuditFieldCounters(fields, stored.toMap())
            val dateText = engine.dayKeyTextEach(listOf(draft.date))?.single()
            val problem = sender.problem(draft, changes)
            val itemProblem = item?.let { sender.problem(draft.copy(customTitle = changes?.customTitle.orEmpty(), items = listOf(it)), changes) }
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
