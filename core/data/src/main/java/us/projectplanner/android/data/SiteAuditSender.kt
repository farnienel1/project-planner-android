package us.projectplanner.android.data

import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.AlsoWaiting
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OutboxRetryTimer
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canOpenSiteAudit
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseSiteAudits
import us.projectplanner.android.rulebook.personalSiteAuditValidationError
import us.projectplanner.android.rulebook.personalSiteAuditWriteFields
import us.projectplanner.android.rulebook.personalSiteAuditsCollection
import us.projectplanner.android.rulebook.siteAuditEditError
import us.projectplanner.android.rulebook.siteAuditFieldLimitError
import us.projectplanner.android.rulebook.siteAuditPhotoObjectPath
import us.projectplanner.android.rulebook.siteAuditPhotoSpec
import us.projectplanner.android.rulebook.siteAuditPhotoStampText
import us.projectplanner.android.rulebook.siteAuditVisibilityToSave
import us.projectplanner.android.rulebook.siteAuditWriteFields
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.uploadFileExtension

/** What Submit came to. */
sealed interface SiteAuditSubmit {
    /** Kept on this phone and being sent: [SiteAuditSender.states] says how it goes. */
    data object Kept : SiteAuditSubmit

    /** Refused in the rulebook's own [message] (a photo without a title, a field over its limit, the upload rules). */
    data class Refused(val message: String) : SiteAuditSubmit

    /** This person may not add site audits, or no job is picked. */
    data object NotAllowed : SiteAuditSubmit

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : SiteAuditSubmit

    /** The phone could not keep it (no space). Nothing was sent. */
    data object NotKept : SiteAuditSubmit

    /** A changed audit is on the server ([SiteAuditSending.change]). */
    data object Saved : SiteAuditSubmit

    /** As [Saved], but not what this person changed on an item somebody else took off meanwhile: [message] says so, in the rulebook's words. */
    data class SavedExcept(val message: String) : SiteAuditSubmit

    /** A changed audit did not reach the server: [message] in its words, if any. What was changed is still in the form. */
    data class NotSaved(val message: String?) : SiteAuditSubmit
}

/** A saved audit as its form opens it ([SiteAuditSending.openSaved]). */
sealed interface SiteAuditOpened {
    /** [draft]: what is stored, under the audit's own id. [audit]: the same as `parseSiteAuditDocument` reads it, for its PDF. */
    data class Ready(val draft: SiteAuditDraft, val audit: JsonObject) : SiteAuditOpened

    /** This person may not change it. */
    data object NotAllowed : SiteAuditOpened

    /** It is not there any more. */
    data object Gone : SiteAuditOpened

    /** Neither the server nor this phone's copy could be read. */
    data object NotRead : SiteAuditOpened

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : SiteAuditOpened
}

/** Where a submitted audit is (iOS `SiteAuditUploadState`). */
sealed interface SiteAuditSendState {
    /** Uploading photo [number] of [total]. */
    data class Uploading(val number: Int, val total: Int) : SiteAuditSendState

    /** Every photo is up; the audit is being written. */
    data object Saving : SiteAuditSendState

    /** No connection: it goes by itself when the connection is back. */
    data object Waiting : SiteAuditSendState

    /** Not sent. [message]: the rulebook's or the server's words, if any. [rulesUnavailable]: the rulebook did not answer. */
    data class NotSent(val message: String? = null, val rulesUnavailable: Boolean = false) : SiteAuditSendState

    /** Saved to the organisation; it is no longer kept on this phone. */
    data object Saved : SiteAuditSendState
}

/** A submitted audit still on this phone, for its report PDF ([SiteAuditSender.forReport]). */
sealed interface SiteAuditForReport {
    /**
     * [audit] as `parseSiteAuditDocument` reads the audit it becomes; each item's `imageURL` is the path of its own copy of
     * the photo, which is whoever's asked to delete.
     */
    data class Ready(val audit: JsonObject, val job: SiteAuditDraftJob) : SiteAuditForReport

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : SiteAuditForReport

    /** It is no longer on this phone (saved or discarded), or its photos could not be read. */
    data object Gone : SiteAuditForReport
}

/** A site audit's checks and sending, so its screens are tested with a fake. */
interface SiteAuditSending {
    /** Each submitted audit's state, by id, since the app started. */
    val states: StateFlow<Map<String, SiteAuditSendState>>

    /** The phone's connection. */
    val online: StateFlow<Boolean>

    fun drafts(session: Session): Flow<List<SiteAuditDraft>>

    /**
     * Why [draft] cannot be submitted, in the rulebook's words; `.value` null when it can. Null without an answer.
     * [changed]: the saved audit it was opened from, when it changes one.
     */
    suspend fun problem(draft: SiteAuditDraft, changed: SiteAuditDraft? = null): Answered<String>?

    /**
     * The pick-time check of a photo that is drawn again before it is kept: its type and bytes (`uploadAllowed` for
     * `site_audit_photo`) and `photoPrepareRefusal`. The cap is for the photo as it is sent.
     */
    suspend fun checkPhoto(source: UploadSource): UploadCheckResult

    /** The same before a picked photo is copied, when the picker told its size. Null: go on. */
    suspend fun checkPhotoBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult?

    /** Keeps [draft] on the phone as submitted, then sends it. The page may close. */
    suspend fun submit(session: Session, draft: SiteAuditDraft): SiteAuditSubmit

    /** Tries a submitted audit again: only what is not up yet. */
    fun retry(session: Session, id: String)

    /** Deletes a draft, or a submitted audit that was not saved, with its photos. */
    suspend fun discard(session: Session, id: String)

    /** The saved audit [id] of a job of [kind], to be changed. */
    suspend fun openSaved(session: Session, id: String, kind: String): SiteAuditOpened

    /**
     * Saves what is different between [opened] ([openSaved]) and [draft] to the audit [opened] is. [draft]'s own id is only
     * its folder on this phone, where the photos taken for it are; an item keeps `imageUrl` until its photo is taken again.
     * Answers when the server has.
     */
    suspend fun change(session: Session, opened: SiteAuditDraft, draft: SiteAuditDraft): SiteAuditSubmit
}

/**
 * Saving a new site audit on a job (parity A53, RULEBOOK §29 "Saving never loses an audit", §24, §2 `site_audit.submit`;
 * iOS `SiteAuditCreateFlowView.submitAudit`, `SiteAuditOfflineStore`, `FirebaseBackend.saveSiteAudit`; web
 * `siteAuditSender`). Every decision is the rulebook's; this class passes inputs and writes the answers.
 *
 * 1. **Submit** checks who (`canOpenSiteAudit`; the job is one the page took from `visibleJobs`), the words
 *    (`personalSiteAuditValidationError`, `siteAuditFieldLimitError`) and `offlineAvailability("site_audit.submit")`, then
 *    marks the audit submitted on the phone ([SiteAuditDraftStore]) before anything is sent.
 * 2. **Each photo** goes to `siteAuditPhotoObjectPath({ kind: 'project' … })` for the audit's created moment and the
 *    photo's own place, through [StorageUploader] (`uploadAllowed`) as it is kept on the phone, then its link is read. Each link is
 *    kept as it comes, so a retry sends only the rest, to the same names. A photo that
 *    stands still for [photoStallMs] stops the try; one that keeps moving takes as long as it needs (iOS
 *    `siteAuditUploadStallSeconds`, with no limit in all since 25 Nov).
 * 3. **The audit** is written once, after every photo, in one transaction: `siteAuditWriteFields(null, audit)` with
 *    `writeMetadataFields(uid, 'android')`, only when `siteAudits/{id}` is not there yet. So a lost answer or a second try
 *    never writes it again over what somebody has changed since.
 * 4. **Saved**, the copy on the phone goes. Anything else keeps it as not sent, with Retry and Discard. It is also tried
 *    again when the connection returns, when that person opens the app ([sendWaiting]) and, while the app is open and online,
 *    on the queue's own timer ([OutboxRetryTimer]; iOS `OutboxRetryPolicy.shouldKeepRetrying` counts queued audits too): a
 *    weak signal often never reports the connection going. One audit at a time.
 *
 * **An audit of another of the person's companies** goes too, while this one is open (known issue #1391; iOS
 * `SiteAuditOfflineStore.syncPending`): with its own company and never the open one, for which that company's access is read
 * first ([CompanyAccessReader]). One whose company does not open for them any more stays on this phone, unsent, and counts
 * among their drafts.
 *
 * Discard deletes the photos already up only where `fileDeletePermission` allows and only when the server says the audit
 * was not saved. Photos and documents are only ever sent as the person who made the audit ([signedIn]).
 *
 * **A personal site audit** saved without a signal ([keepPersonal]; 1.190.0 point 64, §26) waits and is sent the same way, under
 * the same `site_audit.submit`: its photos under its owner's own name, its document by `personalSiteAuditWriteFields`.
 *
 * **Changing a saved audit** ([change]; P702, iOS `submitAudit` with `existingAudit`, web `siteAuditStore`) is never kept
 * for later: what `offlineAvailability` answers for an action its table does not name, "onlineOnly". `siteAuditEditError`
 * checks it, new photos go up under names of their own, and one transaction writes [siteAuditChange] over the audit read
 * again from the server, if `canEditSiteAudit` still says so. An audit deleted meanwhile is never made again. The photos
 * of a change that was not saved are deleted as above; one lost with an item a colleague took off is told
 * (`siteAuditDroppedItemsText`).
 */
class SiteAuditSender(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val uploader: StorageUploader,
    private val links: FileLinks,
    private val gate: OfflineGate,
    override val online: StateFlow<Boolean>,
    val store: SiteAuditDraftStore,
    /** The app's scope: leaving the page never stops a send. */
    private val scope: CoroutineScope,
    private val signedIn: () -> String?,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val photoStallMs: Long = UPLOAD_STALL_MS,
    /** The wait before timer pass n (`offlineRetryDelaySeconds`), in milliseconds; null without an answer. */
    retryDelayMs: suspend (pass: Int) -> Long? = { null },
    /** Draws the photo in [file] again as a new audit's is kept ([madeJpeg]); false: it cannot, so the photo is not sent. */
    private val redraw: suspend (file: File, spec: SiteAuditPhotoSpec, stamp: String) -> Boolean = { _, _, _ -> false },
    /** What is said of a photo that cannot be drawn again, naming it: its number in the audit's list, from 1, and its item's title. */
    private val photoUnreadable: (number: Int, title: String) -> String? = { _, _ -> null },
    /** Who the person signed in is in a company of theirs that is not open ([CompanyAccessReader.read]). */
    private val companyAccess: suspend (SiteAuditDraftOwner) -> CompanyAccess = { CompanyAccess.NotKnown },
    /** [engine] as the form asks it while it is open ([problem], [openSaved]); a send never waits for the rules. */
    private val pages: RulebookEngine = engine,
) : SiteAuditSending, AlsoWaiting {
    private val _states = MutableStateFlow<Map<String, SiteAuditSendState>>(emptyMap())
    override val states: StateFlow<Map<String, SiteAuditSendState>> = _states

    /** One audit is sent at a time. */
    private val turn = Mutex()

    /** Each audit's send in progress or waiting its turn. */
    private val sends = mutableMapOf<String, Job>()

    /** Whose audit each of [states] is: a person's, in one organisation. Set before its first state is said. */
    private val owners = ConcurrentHashMap<String, SiteAuditDraftOwner>()

    /** The other companies whose access was read here, for their photos when the person signs out ([clearOnSignOut]). */
    private val otherCompanies = ConcurrentHashMap<SiteAuditDraftOwner, Session>()

    /** The person and organisation open now: who [sendWaiting] was last called for. Theirs are tried again when the connection returns. */
    private val opened = MutableStateFlow<Session?>(null)

    /**
     * Submitted and not saved yet, those being sent now included, so the timer's waits grow over failed tries. Every one that
     * [sendAll] can send, in whichever of the person's companies it was made (iOS `pendingCount`): never one whose company is
     * closed to them, nor those of whoever was signed in before.
     */
    override val waiting: StateFlow<Int> = combine(_states, opened) { states, open ->
        states.count { (id, state) -> state != SiteAuditSendState.Saved && open != null && owners[id]?.uid == open.uid }
    }.stateIn(scope, SharingStarted.Eagerly, 0)

    init {
        scope.launch { online.collect { if (it) opened.value?.let(::sendWaiting) } }
        OutboxRetryTimer(waiting, online, retryDelayMs) { opened.value?.let(::sendWaiting) }.start(scope)
    }

    override suspend fun waitingFor(userId: String): Int = store.submittedCount(userId)

    override suspend fun sendAll() {
        val open = opened.value ?: return
        sendEach(open)
        synchronized(sends) { sends.values.toList() }.joinAll()
    }

    override fun drafts(session: Session): Flow<List<SiteAuditDraft>> = store.drafts(SiteAuditDraftOwner(session))

    override suspend fun checkPhoto(source: UploadSource): UploadCheckResult = uploader.checkPick(UPLOAD_KIND, source)

    override suspend fun checkPhotoBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? =
        uploader.checkPickBeforeCopy(UPLOAD_KIND, fileName, declaredType, sizeBytes)

    /**
     * The rulebook has no check named for a job's audit (web proposal P702), so its words come from the personal audit's,
     * asked about one item at a time: its cap on photos and its job fields' limits are the personal audit's only.
     */
    override suspend fun problem(draft: SiteAuditDraft, changed: SiteAuditDraft?): Answered<String>? {
        if (changed != null) return pages.siteAuditEditError(changed.edit(), draft.edit())
        val asked = draft.items.map { listOf(it) }.ifEmpty { listOf(emptyList()) }
        for (items in asked) {
            val shape = JsonObject(
                mapOf(
                    "jobNumber" to JsonPrimitive(""), "jobName" to JsonPrimitive(JOB_GIVEN), "type" to JsonPrimitive(draft.type),
                    "customTitle" to JsonPrimitive(""), "date" to JsonPrimitive(draft.date), "authorName" to JsonPrimitive(draft.authorName),
                    "items" to JsonArray(items.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "title" to JsonPrimitive(it.title))) }),
                ),
            )
            val refusal = pages.personalSiteAuditValidationError(shape, null, null) ?: return null
            if (refusal.value != null) return refusal
        }
        val fields = listOf(mapOf("customTitle" to draft.customTitle)) + draft.items.map {
            mapOf("title" to it.title, "location" to it.location, "assignee" to it.assignee, "comments" to it.comments, "annotations" to it.annotations)
        }
        for (texts in fields) {
            val limit = pages.siteAuditFieldLimitError(texts) ?: return null
            if (limit.value != null) return limit
        }
        return Answered(null)
    }

    override suspend fun submit(session: Session, draft: SiteAuditDraft): SiteAuditSubmit {
        when (engine.canOpenSiteAudit(session.userDocument)) {
            null -> return SiteAuditSubmit.RulesUnavailable
            false -> return SiteAuditSubmit.NotAllowed
            true -> Unit
        }
        if (draft.job == null) return SiteAuditSubmit.NotAllowed
        when (val g = gate.gate(OFFLINE_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return SiteAuditSubmit.Refused(g.message)
            ActionGate.RulesUnavailable -> return SiteAuditSubmit.RulesUnavailable
        }
        val problem = problem(draft) ?: return SiteAuditSubmit.RulesUnavailable
        problem.value?.let { return SiteAuditSubmit.Refused(it) }
        val visible = engine.siteAuditVisibilityToSave(session.userDocument, draft.visibleToOperatives, stored = null) ?: return SiteAuditSubmit.RulesUnavailable
        val now = nowMs()
        val kept = store.save(
            SiteAuditDraftOwner(session),
            draft.copy(createdAtMs = draft.createdAtMs ?: now, submittedAtMs = now, updatedAtMs = now, visibleToOperatives = visible),
        )
        if (!kept) return SiteAuditSubmit.NotKept
        start(session, draft.id, SyncWriteTrigger.USER_ACTION)
        return SiteAuditSubmit.Kept
    }

    /**
     * Keeps [audit], a personal one [PersonalSiteAuditEditor] has checked, with a copy of each item's photo ([photos], by item
     * id), then sends it when there is a signal. False when the phone could not keep it: nothing of it is left here.
     */
    suspend fun keepPersonal(session: Session, audit: SiteAuditDraft, photos: Map<String, File>): Boolean {
        val owner = SiteAuditDraftOwner(session)
        val items = audit.items.map { item ->
            val name = photos[item.id]?.let { store.addPhoto(owner, audit.id, item.id, it, copy = true) }
            item.copy(photo = name ?: return dropped(owner, audit.id))
        }
        if (!store.save(owner, audit.copy(items = items))) return dropped(owner, audit.id)
        start(session, audit.id, SyncWriteTrigger.USER_ACTION)
        return true
    }

    private suspend fun dropped(owner: SiteAuditDraftOwner, id: String): Boolean {
        store.remove(owner, id)
        return false
    }

    override fun retry(session: Session, id: String) = start(session, id, SyncWriteTrigger.USER_ACTION)

    /** Sends every audit [session]'s person has submitted here and not sent, in every company: when their session opens, and on reconnect. */
    fun sendWaiting(session: Session) {
        opened.value = session
        scope.launch {
            store.sweep(SiteAuditDraftOwner(session), nowMs() - DAY_MS)
            sendEach(session)
        }
    }

    private suspend fun sendEach(session: Session) {
        val owner = SiteAuditDraftOwner(session)
        store.drafts(owner).first().filter { it.submitted }.forEach { start(session, it.id, SyncWriteTrigger.OFFLINE_REPLAY) }
        store.submittedElsewhere(owner).forEach { (other, id) -> start(other, null, id, SyncWriteTrigger.OFFLINE_REPLAY) }
    }

    private fun start(session: Session, id: String, trigger: String) {
        opened.compareAndSet(null, session)
        start(SiteAuditDraftOwner(session), session, id, trigger)
    }

    /** [session]: [owner]'s own. Null: their company is not the open one, so its access is read when the turn comes. */
    private fun start(owner: SiteAuditDraftOwner, session: Session?, id: String, trigger: String) {
        synchronized(sends) {
            if (sends[id]?.isActive == true) return
            owners[id] = owner
            val job = scope.launch {
                turn.withLock {
                    val state = try {
                        if (session != null) send(session, id, trigger) else sendElsewhere(owner, id, trigger)
                    } catch (e: CancellationException) {
                        say(id, null)
                        throw e
                    }
                    say(id, state)
                }
            }
            sends[id] = job
            job.invokeOnCompletion { synchronized(sends) { if (sends[id] === job) sends -= id } }
        }
    }

    private fun say(id: String, state: SiteAuditSendState?) = _states.update { if (state == null) it - id else it + (id to state) }

    /**
     * One try of an audit of another of the person's companies, as who they are there now: the access read just before is that
     * company's own, never the open one's. Null as [send]; also when it does not open for them, and the audit stays kept.
     */
    private suspend fun sendElsewhere(owner: SiteAuditDraftOwner, id: String, trigger: String): SiteAuditSendState? {
        if (signedIn() != owner.uid) return null
        if (!online.value) return SiteAuditSendState.Waiting
        val session = when (val access = companyAccess(owner)) {
            is CompanyAccess.Opens -> access.session.takeIf { SiteAuditDraftOwner(it) == owner } ?: return null
            CompanyAccess.Closed -> return null
            CompanyAccess.NotKnown -> return SiteAuditSendState.NotSent()
        }
        otherCompanies[owner] = session
        return send(session, id, trigger, asked = session)
    }

    /**
     * One try, from the photos left to the audit's document. Null: there is nothing to say (it is gone, or somebody else signed
     * in). [asked]: the access read for this very try, for an audit of a company that is not open.
     */
    private suspend fun send(session: Session, id: String, trigger: String, asked: Session? = null): SiteAuditSendState? {
        val owner = SiteAuditDraftOwner(session)
        var draft = store.load(owner, id)?.takeIf { it.submitted } ?: return _states.value[id]
        if (signedIn() != session.uid) return null
        if (!online.value) return SiteAuditSendState.Waiting
        val none = SiteAuditSendState.NotSent(rulesUnavailable = true)
        // Asked again on every try: it may have waited while their access changed.
        if (!draft.personal && !(engine.canOpenSiteAudit(session.userDocument) ?: return none)) return SiteAuditSendState.NotSent()
        val created = draft.createdAtMs ?: return SiteAuditSendState.NotSent()
        for ((index, item) in draft.items.withIndex()) {
            if (item.imageUrl != null) continue
            say(id, SiteAuditSendState.Uploading(index + 1, draft.items.size))
            val sent = sendPhoto(session, id, id, created, item, index + 1, draft.personal)
            val url = sent.url ?: return sent.refusal
            draft = store.update(owner, id) { kept ->
                kept.copy(items = kept.items.map { if (it.id == item.id) it.copy(imageUrl = url, imagePath = sent.path) else it })
            } ?: return if (store.load(owner, id) == null) null else SiteAuditSendState.NotSent()
            if (signedIn() != session.uid) return null
        }
        say(id, SiteAuditSendState.Saving)
        // Once it is on its way to the server, a sign-out or Discard waits for the answer.
        return withContext(NonCancellable) { if (draft.personal) writePersonal(session, draft, created, trigger) else write(session, draft, created, trigger, asked) }
    }

    /** A photo that went up: its name and its link; no [url]: why not. */
    private class PhotoSent(val path: String?, val url: String?, val refusal: SiteAuditSendState.NotSent)

    /** Sends the photo of [item], the [number]th of its list and kept in the [folder] of a draft, for the audit [id]. */
    private suspend fun sendPhoto(session: Session, folder: String, id: String, created: Long, item: SiteAuditDraftItem, number: Int, personal: Boolean = false): PhotoSent {
        val file = store.photo(SiteAuditDraftOwner(session), folder, item.photo)
        when (madeJpeg(session, file, item)) {
            true -> Unit
            false -> return PhotoSent(null, null, SiteAuditSendState.NotSent(photoUnreadable(number, item.title)))
            null -> return PhotoSent(null, null, SiteAuditSendState.NotSent(rulesUnavailable = true))
        }
        val source = UploadSource(file, sentName(item), JPEG, photo = true)
        var path: String? = null
        val outcome = uploader.uploadUnlessStalled(if (personal) PERSONAL_SITE_AUDIT_KIND else UPLOAD_KIND, source, onStarting = { path = it }, stallMs = photoStallMs) {
            photoPath(session, id, created, item, it, personal)
        }
        val refusal = when (outcome) {
            is UploadOutcome.Refused -> return PhotoSent(null, null, SiteAuditSendState.NotSent(outcome.message))
            UploadOutcome.RulesUnavailable -> return PhotoSent(null, null, SiteAuditSendState.NotSent(rulesUnavailable = true))
            is UploadOutcome.Failed -> SiteAuditSendState.NotSent(outcome.message)
            is UploadOutcome.Uploaded, null -> SiteAuditSendState.NotSent()
        }
        // Read also after a refusal: this very photo may be up already, from a try whose answer was lost (§29).
        return PhotoSent(path, path?.let { link(it) }, refusal)
    }

    /**
     * Every photo is a redrawn JPEG by the time it is kept, but one kept before 25 Dec 2026 is as it was picked: a HEIC with
     * the place it was taken in it. It is drawn again here, so that never goes up. False: it cannot be. Null: no rulebook answer.
     */
    private suspend fun madeJpeg(session: Session, file: File, item: SiteAuditDraftItem): Boolean? {
        val type = (uploader.detectedType(file) ?: return null).value
        // One that is gone or empty: the upload's own check says so. One of a type the rulebook can't tell is drawn again too.
        if (type == JPEG || file.length() == 0L) return true
        val spec = engine.siteAuditPhotoSpec() ?: return null
        val stamp = engine.siteAuditPhotoStampText(item.takenAtMs, session.timeZone) ?: return null
        // On a copy, so an app stopped half way still has the photo.
        val copy = File(file.path + ".redrawn")
        return try {
            file.copyTo(copy, overwrite = true)
            redraw(copy, spec, stamp) && copy.renameTo(file)
        } catch (_: IOException) {
            false
        } finally {
            copy.delete()
        }
    }

    /** [item]'s photo by the name it goes up with: it is a JPEG by then ([madeJpeg]). */
    private fun sentName(item: SiteAuditDraftItem) = item.fileName.substringBeforeLast('.').ifBlank { "photo" } + ".jpg"

    private suspend fun photoPath(session: Session, id: String, created: Long, item: SiteAuditDraftItem, extension: String, personal: Boolean): String? =
        engine.siteAuditPhotoObjectPath(if (personal) PERSONAL_PHOTO_PATH_KIND else PATH_KIND, session.organizationId, session.uid, id, created, item.place, extension)?.value

    private suspend fun link(path: String): String? = try {
        withTimeoutOrNull(LINK_LIMIT_MS) { links.downloadUrl(path) }?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun write(session: Session, draft: SiteAuditDraft, created: Long, trigger: String, asked: Session?): SiteAuditSendState {
        val none = SiteAuditSendState.NotSent(rulesUnavailable = true)
        val job = draft.job ?: return none
        val dayStart = engine.organizationDayStartMs(draft.date, session.timeZone) ?: return none
        val moments = SiteAuditMoments(writer::timestamp)
        // Who hides it is asked again while their own company is open, or its access was read for this try; else it goes as they chose it at Submit.
        val open = asked ?: opened.value?.takeIf { SiteAuditDraftOwner(it) == SiteAuditDraftOwner(session) }
        val visible = if (open == null) draft.visibleToOperatives
        else engine.siteAuditVisibilityToSave(open.userDocument, draft.visibleToOperatives, stored = null) ?: return none
        val audit = document(session, draft.copy(visibleToOperatives = visible), job, dayStart, created, moments::at) { it.imageUrl.orEmpty() }
        val fields = RulebookWrite.fromAnswer(engine.siteAuditWriteFields(null, audit))?.set?.takeIf { it.isNotEmpty() } ?: return none
        return writeOnce(session, draft.id, path(session.organizationId, draft.id), fields, moments, trigger)
    }

    /** As [PersonalSiteAuditEditor] writes one, with the moment it was made (web `savePersonalSiteAudit` with `createdAtMs`), never the server's of now. */
    private suspend fun writePersonal(session: Session, draft: SiteAuditDraft, created: Long, trigger: String): SiteAuditSendState {
        val none = SiteAuditSendState.NotSent(rulesUnavailable = true)
        val job = draft.job ?: return none
        val full = personalAuditShape(
            job.jobNumber, job.siteName, draft.type, draft.customTitle, draft.date, draft.authorName,
            draft.items.map { personalAuditItem(it.id, it.title, it.location, it.comments, it.imagePath.orEmpty(), it.takenAtMs) },
        )
        val refusal = engine.personalSiteAuditValidationError(full, session.organizationId, session.uid) ?: return none
        refusal.value?.let { return SiteAuditSendState.NotSent(it) }
        val fields = (engine.personalSiteAuditWriteFields(session.uid, full, session.organizationId) ?: return none).value ?: return SiteAuditSendState.NotSent()
        val moments = SiteAuditMoments(writer::timestamp)
        val path = path(session, draft.id, personal = true) ?: return none
        return writeOnce(session, draft.id, path, JsonObject(fields + ("createdAt" to moments.at(created))), moments, trigger)
    }

    /** Only when the audit is not there yet; saved, its copy on the phone goes. */
    private suspend fun writeOnce(session: Session, id: String, path: String, fields: JsonObject, moments: SiteAuditMoments, trigger: String): SiteAuditSendState {
        val none = SiteAuditSendState.NotSent(rulesUnavailable = true)
        val result = writer.transaction(session.uid, trigger) {
            if (read(path) == null) create(path, fields, withMetadata = true, tokens = moments.tokens)
        }
        return when (result) {
            is TransactionResult.Committed -> {
                store.remove(SiteAuditDraftOwner(session), id)
                SiteAuditSendState.Saved
            }
            TransactionResult.RulesUnavailable -> none
            TransactionResult.NotAllowed -> SiteAuditSendState.NotSent()
            is TransactionResult.Failed -> SiteAuditSendState.NotSent(result.message.takeIf { it.isNotBlank() })
        }
    }

    /** The audit's document: each moment in it as [at] puts it, each photo's link as [link] gives it. */
    private fun document(session: Session, draft: SiteAuditDraft, job: SiteAuditDraftJob, dayStart: Long, created: Long, at: (Long) -> JsonElement, link: (SiteAuditDraftItem) -> String) = JsonObject(
        mapOf(
            "id" to JsonPrimitive(draft.id),
            "organizationId" to JsonPrimitive(session.organizationId),
            "projectId" to JsonPrimitive(job.id),
            "projectJobNumber" to JsonPrimitive(job.jobNumber),
            "projectName" to JsonPrimitive(job.siteName),
            "type" to JsonPrimitive(draft.type),
            "customTitle" to JsonPrimitive(draft.customTitle.trim()),
            "authorName" to JsonPrimitive(draft.authorName),
            "date" to at(dayStart),
            "createdAt" to at(created),
            "createdByUserId" to JsonPrimitive(session.uid),
            "visibleToOperatives" to JsonPrimitive(draft.visibleToOperatives),
            "items" to JsonArray(draft.items.map { siteAuditItemRow(it, link(it), at) }),
        ),
    )

    /**
     * The submitted audit [id] for its report PDF while it is still on this phone (iOS `submitAudit` builds it from the
     * photos there, before they upload): what will be written, read back by the rulebook's own reader as the audit's page
     * reads it, with each photo copied to a file of [newFile]'s.
     */
    suspend fun forReport(session: Session, id: String, newFile: () -> File): SiteAuditForReport {
        val owner = SiteAuditDraftOwner(session)
        val draft = store.load(owner, id) ?: return SiteAuditForReport.Gone
        // A personal audit's PDF is made on its own page, once it is saved.
        val job = draft.job?.takeIf { !draft.personal } ?: return SiteAuditForReport.Gone
        val created = draft.createdAtMs ?: return SiteAuditForReport.Gone
        val dayStart = engine.organizationDayStartMs(draft.date, session.timeZone) ?: return SiteAuditForReport.RulesUnavailable
        val copies = store.copyPhotos(owner, id, newFile) ?: return SiteAuditForReport.Gone
        val fields = document(session, draft, job, dayStart, created, ::instant) { copies[it.id]?.path.orEmpty() }
        val audit = engine.parseSiteAudits(listOf(StoredDocument(draft.id, fields)), session.timeZone)?.singleOrNull()
        if (audit == null) {
            copies.values.forEach { it.delete() }
            return SiteAuditForReport.RulesUnavailable
        }
        return SiteAuditForReport.Ready(audit, job)
    }

    override suspend fun discard(session: Session, id: String) {
        stop(id)
        val owner = SiteAuditDraftOwner(session)
        val draft = store.load(owner, id)
        val created = draft?.createdAtMs
        val personal = draft?.personal == true
        // Each photo's own name, whether or not its upload was heard to finish (deleting one that is not there does nothing).
        val photos = if (created == null) emptyList() else draft.items.mapNotNull { item ->
            item.imagePath ?: engine.uploadFileExtension(sentName(item))?.let { photoPath(session, id, created, item, it, personal) }
        }
        store.remove(owner, id)
        say(id, null)
        if (photos.isNotEmpty()) path(session, id, personal)?.let { deletePhotos(session, it, photos) }
    }

    /**
     * Only when the server says the audit was never saved: its photos would otherwise be gone from a saved audit. Of a saved
     * one, those [unused] finds in it.
     */
    private suspend fun deletePhotos(session: Session, path: String, all: List<String>, unused: (JsonObject) -> List<String> = { emptyList() }) {
        val photos = when (val read = reader.serverOnly(path)) {
            DocumentRead.Missing -> all
            is DocumentRead.Found -> unused(FirestoreJson.document(read.data)).ifEmpty { return }
            is DocumentRead.Failed -> return
        }
        val role = engine.taskViewerRole(session.userDocument) ?: return
        val now = nowMs()
        val allowed = photos.filter { engine.fileDeletePermission(it, session.organizationId, session.uid, role, now, null) == true }
        uploader.deleteEach(allowed) { signedIn() == session.uid }
    }

    /** Where the audit [id] is stored; null when the rulebook did not name the personal ones' collection. */
    private suspend fun path(session: Session, id: String, personal: Boolean): String? =
        if (!personal) path(session.organizationId, id)
        else engine.personalSiteAuditsCollection()?.takeIf { it.isNotBlank() }?.let { "organizations/${session.organizationId}/$it/$id" }

    // MARK: Changing a saved audit

    override suspend fun openSaved(session: Session, id: String, kind: String): SiteAuditOpened {
        val stored = when (val read = reader.serverThenCache(path(session.organizationId, id))) {
            is DocumentRead.Found -> FirestoreJson.document(read.data)
            DocumentRead.Missing -> return SiteAuditOpened.Gone
            is DocumentRead.Failed -> return SiteAuditOpened.NotRead
        }
        val none = SiteAuditOpened.RulesUnavailable
        if (!(pages.mayChangeSiteAudits(session, listOf(stored))?.single() ?: return none)) return SiteAuditOpened.NotAllowed
        val audit = pages.parseSiteAudits(listOf(StoredDocument(id, stored)), session.timeZone)?.singleOrNull() ?: return none
        val view = siteAuditViews(pages, listOf(audit), session.timeZone)?.single() ?: return none
        val items = view.items.mapIndexed { place, item ->
            SiteAuditDraftItem(
                item.id, photo = "", fileName = "", takenAtMs = 0, place = place, title = item.title, comments = item.comments,
                assignee = item.assignee, location = item.location, annotations = item.annotations, imageUrl = item.photoUrl,
            )
        }
        val job = SiteAuditDraftJob(audit.text("projectId").orEmpty(), kind, view.jobNumber, view.jobName)
        return SiteAuditOpened.Ready(
            SiteAuditDraft(
                id, view.type, view.dayKey.orEmpty(), view.authorName, job, view.customTitle, items, nextPlace = items.size,
                visibleToOperatives = audit.flag("visibleToOperatives") ?: return none,
            ),
            audit,
        )
    }

    /** In the app's scope: a page that closes meanwhile leaves nothing half done. */
    override suspend fun change(session: Session, opened: SiteAuditDraft, draft: SiteAuditDraft): SiteAuditSubmit = scope.async { changed(session, opened, draft) }.await()

    private suspend fun changed(session: Session, opened: SiteAuditDraft, draft: SiteAuditDraft): SiteAuditSubmit {
        when (val g = gate.gate(CHANGE_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return SiteAuditSubmit.Refused(g.message)
            ActionGate.RulesUnavailable -> return SiteAuditSubmit.RulesUnavailable
        }
        val problem = problem(draft, opened) ?: return SiteAuditSubmit.RulesUnavailable
        problem.value?.let { return SiteAuditSubmit.Refused(it) }
        // Every photo sent, by its name: its link, or null when that was not heard.
        val sent = linkedMapOf<String, String?>()
        val now = nowMs()
        val result = try {
            val links = mutableMapOf<String, String>()
            var refusal: SiteAuditSendState.NotSent? = null
            for ((index, item) in draft.items.withIndex()) {
                if (item.photo.isEmpty()) continue
                if (signedIn() != session.uid) return SiteAuditSubmit.NotSaved(null)
                val photo = sendPhoto(session, draft.id, opened.id, now, item, index + 1)
                photo.path?.let { sent[it] = photo.url }
                if (photo.url == null) { refusal = photo.refusal; break }
                links[item.id] = photo.url
            }
            val stopped = refusal
            when {
                stopped == null -> writeChange(session, opened, draft.copy(items = draft.items.map { it.copy(imageUrl = links[it.id] ?: it.imageUrl) }))
                stopped.rulesUnavailable -> SiteAuditSubmit.RulesUnavailable
                else -> SiteAuditSubmit.NotSaved(stopped.message)
            }
        } finally {
            if (sent.isNotEmpty()) withContext(NonCancellable) {
                deletePhotos(session, path(session.organizationId, opened.id), sent.keys.toList()) { audit ->
                    val shown = audit.siteRows("items").map { it.text("imageURL") }
                    sent.filterValues { it == null || it !in shown }.keys.toList()
                }
            }
        }
        if (result == SiteAuditSubmit.Saved || result is SiteAuditSubmit.SavedExcept) store.remove(SiteAuditDraftOwner(session), draft.id)
        return result
    }

    private suspend fun writeChange(session: Session, opened: SiteAuditDraft, next: SiteAuditDraft): SiteAuditSubmit {
        if (signedIn() != session.uid) return SiteAuditSubmit.NotSaved(null)
        val path = path(session.organizationId, opened.id)
        val result = writer.transaction<SiteAuditSubmit>(session.uid, SyncWriteTrigger.USER_ACTION) {
            // Deleted meanwhile: never made again.
            val stored = read(path) ?: return@transaction SiteAuditSubmit.Refused(engine.textConstant(MISSING_MESSAGE) ?: noAnswer())
            if (!(engine.mayChangeSiteAudits(session, listOf(stored))?.single() ?: noAnswer())) return@transaction SiteAuditSubmit.NotAllowed
            val change = engine.siteAuditChange(session, stored, opened, next) ?: noAnswer()
            // Two people each took off a different one of the last photos: neither leaves the audit with none.
            change.refused?.let { return@transaction SiteAuditSubmit.Refused(it) }
            val (set, tokens) = StoredRows.tokenized(change.write.set) { seconds, nanos -> timestamp(seconds, nanos) }
            update(path, RulebookWrite(set as JsonObject, change.write.remove), withMetadata = true, tokens = tokens)
            change.dropped?.let { SiteAuditSubmit.SavedExcept(it) } ?: SiteAuditSubmit.Saved
        }
        return when (result) {
            is TransactionResult.Committed -> result.value
            TransactionResult.RulesUnavailable -> SiteAuditSubmit.RulesUnavailable
            TransactionResult.NotAllowed -> SiteAuditSubmit.NotSaved(null)
            is TransactionResult.Failed -> SiteAuditSubmit.NotSaved(result.message.takeIf { it.isNotBlank() })
        }
    }

    private suspend fun stop(id: String) {
        synchronized(sends) { sends[id] }?.cancelAndJoin()
    }

    /**
     * How many drafts the person signed in has on this phone, in every organisation: what their sign-out deletes
     * (`signOutConfirmationText`). A submitted audit in [waiting] is counted there, so it is not said twice; one of a company
     * that is closed to them is not in it, so it is counted here.
     */
    suspend fun draftCount(): Int {
        val uid = signedIn() ?: return 0
        val counted = if (opened.value?.uid == uid) waiting.value else 0
        return (store.count(uid) - counted).coerceAtLeast(0)
    }

    /**
     * A sign-out the person chose, before Firebase signs out (RULEBOOK §29 "Sign-out and old copies"): sends stop, and every
     * draft of theirs goes, with the photos of unsaved ones as Discard does, all within [SIGN_OUT_LIMIT_MS]. A forced
     * sign-out never comes here ([us.projectplanner.android.data.offline.OfflineSyncControl.clearOnSignOut]).
     */
    suspend fun clearOnSignOut() {
        val uid = signedIn() ?: return
        val stopping = synchronized(sends) { sends.values.toList() }.onEach { it.cancel() }
        val companies = (listOfNotNull(opened.value) + otherCompanies.values).filter { it.uid == uid }.distinctBy(::SiteAuditDraftOwner)
        withTimeoutOrNull(SIGN_OUT_LIMIT_MS) {
            stopping.joinAll()
            companies.forEach { company -> store.drafts(SiteAuditDraftOwner(company)).first().filter { it.createdAtMs != null }.forEach { discard(company, it.id) } }
        }
        opened.value = null
        otherCompanies.clear()
        store.removeAll(uid)
        _states.value = emptyMap()
        owners.clear()
    }

    companion object {
        /** `OFFLINE_ACTIONS` id of submitting a new site audit (allowed offline). iOS `OfflinePolicy` `site_audit.submit`. */
        const val OFFLINE_ACTION = "site_audit.submit"

        /** Changing a saved audit. Not in `OFFLINE_ACTIONS`, so `offlineAvailability` answers "onlineOnly". */
        const val CHANGE_ACTION = "site_audit.edit"

        /** Web's words for an edit of a document that is gone. */
        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"

        /** The Storage upload kind of a job audit's photo (`STORED_FILE_KINDS`): photos only, 10 MB. */
        const val UPLOAD_KIND = "site_audit_photo"

        private const val JPEG = "image/jpeg"

        /** `siteAuditPhotoObjectPath`'s kind for a job audit's photos. */
        private const val PATH_KIND = "project"

        /** [problem] never asks about the job: it was picked from the list, not typed. */
        private const val JOB_GIVEN = "-"

        private const val LINK_LIMIT_MS = 15_000L
        private const val SIGN_OUT_LIMIT_MS = 5_000L
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        internal fun path(organizationId: String, auditId: String) = "organizations/$organizationId/siteAudits/$auditId"

        /** A new audit's or item's id, as iOS writes them (upper-case UUID). */
        fun newId(): String = UUID.randomUUID().toString().uppercase()
    }
}

/**
 * The moments of one document: the rulebook takes each as a token text, and the writer swaps it for a Timestamp. The texts
 * hold a random part, so nothing typed can ever read as one.
 */
private class SiteAuditMoments(private val timestamp: (Long) -> Any) {
    private val mark = UUID.randomUUID().toString()
    val tokens = mutableMapOf<String, Any?>()

    fun at(epochMs: Long): JsonPrimitive {
        val token = "moment:$mark:$epochMs"
        tokens[token] = timestamp(epochMs)
        return JsonPrimitive(token)
    }
}
