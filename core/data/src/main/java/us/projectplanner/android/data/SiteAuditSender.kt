package us.projectplanner.android.data

import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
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
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canOpenSiteAudit
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseSiteAudits
import us.projectplanner.android.rulebook.personalSiteAuditValidationError
import us.projectplanner.android.rulebook.siteAuditFieldLimitError
import us.projectplanner.android.rulebook.siteAuditPhotoObjectPath
import us.projectplanner.android.rulebook.siteAuditWriteFields
import us.projectplanner.android.rulebook.taskViewerRole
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

/** A new site audit's checks and sending, so its screens are tested with a fake. */
interface SiteAuditSending {
    /** Each submitted audit's state, by id, since the app started. */
    val states: StateFlow<Map<String, SiteAuditSendState>>

    /** The phone's connection. */
    val online: StateFlow<Boolean>

    fun drafts(session: Session): Flow<List<SiteAuditDraft>>

    /** Why [draft] cannot be submitted, in the rulebook's words; `.value` null when it can. Null without an answer. */
    suspend fun problem(draft: SiteAuditDraft): Answered<String>?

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
 *    kept as it comes, so a retry sends only the rest, to the same names. A photo that takes longer than [photoLimitMs]
 *    stops the try.
 * 3. **The audit** is written once, after every photo, in one transaction: `siteAuditWriteFields(null, audit)` with
 *    `writeMetadataFields(uid, 'android')`, only when `siteAudits/{id}` is not there yet. So a lost answer or a second try
 *    never writes it again over what somebody has changed since.
 * 4. **Saved**, the copy on the phone goes. Anything else keeps it as not sent, with Retry and Discard. It is also tried
 *    again when the connection returns, when that person opens the app ([sendWaiting]) and, while the app is open and online,
 *    on the queue's own timer ([OutboxRetryTimer]; iOS `OutboxRetryPolicy.shouldKeepRetrying` counts queued audits too): a
 *    weak signal often never reports the connection going. One audit at a time.
 *
 * Discard deletes the photos already up only where `fileDeletePermission` allows and only when the server says the audit
 * was not saved. Photos and documents are only ever sent as the person who made the audit ([signedIn]).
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
    private val photoLimitMs: Long = PHOTO_LIMIT_MS,
    /** The wait before timer pass n (`offlineRetryDelaySeconds`), in milliseconds; null without an answer. */
    retryDelayMs: suspend (pass: Int) -> Long? = { null },
) : SiteAuditSending, AlsoWaiting {
    private val _states = MutableStateFlow<Map<String, SiteAuditSendState>>(emptyMap())
    override val states: StateFlow<Map<String, SiteAuditSendState>> = _states

    /** One audit is sent at a time. */
    private val turn = Mutex()

    /** Each audit's send in progress or waiting its turn. */
    private val sends = mutableMapOf<String, Job>()

    /** Whose audit each of [states] is: a person's, in one organisation. Set before its first state is said. */
    private val owners = ConcurrentHashMap<String, SiteAuditDraftOwner>()

    /** The person and organisation open now: who [sendWaiting] was last called for. Theirs are tried again when the connection returns. */
    private val opened = MutableStateFlow<Session?>(null)

    /**
     * Submitted and not saved yet, those being sent now included, so the timer's waits grow over failed tries. Only those of
     * [opened], the ones [sendAll] can send: never another organisation's, nor those of whoever was signed in before.
     */
    override val waiting: StateFlow<Int> = combine(_states, opened) { states, open ->
        val owner = open?.let(::SiteAuditDraftOwner)
        states.count { (id, state) -> state != SiteAuditSendState.Saved && owner != null && owners[id] == owner }
    }.stateIn(scope, SharingStarted.Eagerly, 0)

    init {
        scope.launch { online.collect { if (it) opened.value?.let(::sendWaiting) } }
        OutboxRetryTimer(waiting, online, retryDelayMs) { opened.value?.let(::sendWaiting) }.start(scope)
    }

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
    override suspend fun problem(draft: SiteAuditDraft): Answered<String>? {
        val asked = draft.items.map { listOf(it) }.ifEmpty { listOf(emptyList()) }
        for (items in asked) {
            val shape = JsonObject(
                mapOf(
                    "jobNumber" to JsonPrimitive(""), "jobName" to JsonPrimitive(JOB_GIVEN), "type" to JsonPrimitive(draft.type),
                    "customTitle" to JsonPrimitive(""), "date" to JsonPrimitive(draft.date), "authorName" to JsonPrimitive(draft.authorName),
                    "items" to JsonArray(items.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "title" to JsonPrimitive(it.title))) }),
                ),
            )
            val refusal = engine.personalSiteAuditValidationError(shape, null, null) ?: return null
            if (refusal.value != null) return refusal
        }
        val fields = listOf(mapOf("customTitle" to draft.customTitle)) + draft.items.map {
            mapOf("title" to it.title, "location" to it.location, "assignee" to it.assignee, "comments" to it.comments, "annotations" to it.annotations)
        }
        for (texts in fields) {
            val limit = engine.siteAuditFieldLimitError(texts) ?: return null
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
        val now = nowMs()
        val kept = store.save(
            SiteAuditDraftOwner(session),
            draft.copy(createdAtMs = draft.createdAtMs ?: now, submittedAtMs = now, updatedAtMs = now),
        )
        if (!kept) return SiteAuditSubmit.NotKept
        start(session, draft.id, SyncWriteTrigger.USER_ACTION)
        return SiteAuditSubmit.Kept
    }

    override fun retry(session: Session, id: String) = start(session, id, SyncWriteTrigger.USER_ACTION)

    /** Sends every audit [session]'s person has submitted here and not sent: when their session opens, and on reconnect. */
    fun sendWaiting(session: Session) {
        opened.value = session
        scope.launch {
            store.sweep(SiteAuditDraftOwner(session), nowMs() - DAY_MS)
            sendEach(session)
        }
    }

    private suspend fun sendEach(session: Session) = store.drafts(SiteAuditDraftOwner(session)).first().filter { it.submitted }
        .forEach { start(session, it.id, SyncWriteTrigger.OFFLINE_REPLAY) }

    private fun start(session: Session, id: String, trigger: String) {
        synchronized(sends) {
            if (sends[id]?.isActive == true) return
            owners[id] = SiteAuditDraftOwner(session)
            opened.compareAndSet(null, session)
            val job = scope.launch {
                turn.withLock {
                    val state = try {
                        send(session, id, trigger)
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

    /** One try, from the photos left to the audit's document. Null: there is nothing to say (it is gone, or somebody else signed in). */
    private suspend fun send(session: Session, id: String, trigger: String): SiteAuditSendState? {
        val owner = SiteAuditDraftOwner(session)
        var draft = store.load(owner, id)?.takeIf { it.submitted } ?: return _states.value[id]
        if (signedIn() != session.uid) return null
        if (!online.value) return SiteAuditSendState.Waiting
        val none = SiteAuditSendState.NotSent(rulesUnavailable = true)
        // Asked again on every try: it may have waited while their access changed.
        if (!(engine.canOpenSiteAudit(session.userDocument) ?: return none)) return SiteAuditSendState.NotSent()
        val created = draft.createdAtMs ?: return SiteAuditSendState.NotSent()
        for ((index, item) in draft.items.withIndex()) {
            if (item.imageUrl != null) continue
            say(id, SiteAuditSendState.Uploading(index + 1, draft.items.size))
            val source = UploadSource(store.photo(owner, id, item.photo), item.fileName, item.declaredType, photo = true)
            var path: String? = null
            val outcome = withTimeoutOrNull(photoLimitMs) {
                uploader.upload(UPLOAD_KIND, source, onStarting = { path = it }) { photoPath(session, id, created, item, it) }
            }
            val refusal = when (outcome) {
                is UploadOutcome.Uploaded -> null
                is UploadOutcome.Refused -> return SiteAuditSendState.NotSent(outcome.message)
                UploadOutcome.RulesUnavailable -> return none
                is UploadOutcome.Failed -> SiteAuditSendState.NotSent(outcome.message)
                null -> SiteAuditSendState.NotSent()
            }
            // Read also after a refusal: this very photo may be up already, from a try whose answer was lost (§29).
            val url = path?.let { link(it) }
            if (url == null) return refusal ?: SiteAuditSendState.NotSent()
            draft = store.update(owner, id) { kept ->
                kept.copy(items = kept.items.map { if (it.id == item.id) it.copy(imageUrl = url, imagePath = path) else it })
            } ?: return if (store.load(owner, id) == null) null else SiteAuditSendState.NotSent()
            if (signedIn() != session.uid) return null
        }
        say(id, SiteAuditSendState.Saving)
        // Once it is on its way to the server, a sign-out or Discard waits for the answer.
        return withContext(NonCancellable) { write(session, draft, created, trigger) }
    }

    private suspend fun photoPath(session: Session, id: String, created: Long, item: SiteAuditDraftItem, extension: String): String? =
        engine.siteAuditPhotoObjectPath(PATH_KIND, session.organizationId, session.uid, id, created, item.place, extension)?.value

    private suspend fun link(path: String): String? = try {
        withTimeoutOrNull(LINK_LIMIT_MS) { links.downloadUrl(path) }?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun write(session: Session, draft: SiteAuditDraft, created: Long, trigger: String): SiteAuditSendState {
        val none = SiteAuditSendState.NotSent(rulesUnavailable = true)
        val job = draft.job ?: return none
        val dayStart = engine.organizationDayStartMs(draft.date, session.timeZone) ?: return none
        val moments = SiteAuditMoments(writer::timestamp)
        val audit = document(session, draft, job, dayStart, created, moments::at) { it.imageUrl.orEmpty() }
        val fields = RulebookWrite.fromAnswer(engine.siteAuditWriteFields(null, audit))?.set?.takeIf { it.isNotEmpty() } ?: return none
        val path = path(session.organizationId, draft.id)
        val result = writer.transaction(session.uid, trigger) {
            if (read(path) == null) create(path, fields, withMetadata = true, tokens = moments.tokens)
        }
        return when (result) {
            is TransactionResult.Committed -> {
                store.remove(SiteAuditDraftOwner(session), draft.id)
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
            // What both apps start with and what a missing value is read as. Who may turn it off is not in the rulebook (P701).
            "visibleToOperatives" to JsonPrimitive(true),
            "items" to JsonArray(draft.items.map { item ->
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive(item.id),
                        "title" to JsonPrimitive(item.title),
                        "location" to JsonPrimitive(item.location),
                        "assignee" to JsonPrimitive(item.assignee),
                        "comments" to JsonPrimitive(item.comments),
                        "annotations" to JsonPrimitive(item.annotations),
                        "imageURL" to JsonPrimitive(link(item)),
                        "imageCapturedAt" to at(item.takenAtMs),
                        "createdAt" to at(item.takenAtMs),
                    ),
                )
            }),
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
        val job = draft.job ?: return SiteAuditForReport.Gone
        val created = draft.createdAtMs ?: return SiteAuditForReport.Gone
        val dayStart = engine.organizationDayStartMs(draft.date, session.timeZone) ?: return SiteAuditForReport.RulesUnavailable
        val copies = store.copyPhotos(owner, id, newFile) ?: return SiteAuditForReport.Gone
        val fields = document(session, draft, job, dayStart, created, ::storedMoment) { copies[it.id]?.path.orEmpty() }
        val audit = engine.parseSiteAudits(listOf(StoredDocument(draft.id, fields)), session.timeZone)?.singleOrNull()
        if (audit == null) {
            copies.values.forEach { it.delete() }
            return SiteAuditForReport.RulesUnavailable
        }
        return SiteAuditForReport.Ready(audit, job)
    }

    /** A moment as a stored Timestamp is read ([FirestoreJson]). */
    private fun storedMoment(epochMs: Long) = JsonObject(
        mapOf("seconds" to JsonPrimitive(Math.floorDiv(epochMs, 1_000L)), "nanoseconds" to JsonPrimitive(Math.floorMod(epochMs, 1_000L) * 1_000_000L)),
    )

    override suspend fun discard(session: Session, id: String) {
        stop(id)
        val owner = SiteAuditDraftOwner(session)
        val draft = store.load(owner, id)
        val created = draft?.createdAtMs
        // Each photo's own name, whether or not its upload was heard to finish (deleting one that is not there does nothing).
        val photos = if (created == null) emptyList() else draft.items.mapNotNull { item ->
            item.imagePath ?: engine.uploadFileExtension(item.fileName)?.let { photoPath(session, id, created, item, it) }
        }
        store.remove(owner, id)
        say(id, null)
        if (photos.isNotEmpty()) deletePhotos(session, id, photos)
    }

    /** Only when the server says the audit was never saved: its photos would otherwise be gone from a saved audit. */
    private suspend fun deletePhotos(session: Session, id: String, photos: List<String>) {
        if (reader.serverOnly(path(session.organizationId, id)) != DocumentRead.Missing) return
        val role = engine.taskViewerRole(session.userDocument) ?: return
        val now = nowMs()
        val allowed = photos.filter { engine.fileDeletePermission(it, session.organizationId, session.uid, role, now, null) == true }
        uploader.deleteEach(allowed) { signedIn() == session.uid }
    }

    private suspend fun stop(id: String) {
        synchronized(sends) { sends[id] }?.cancelAndJoin()
    }

    /**
     * How many drafts the person signed in has on this phone, in every organisation: what their sign-out deletes
     * (`signOutConfirmationText`). A submitted audit in [waiting] is counted there, so it is not said twice; one of another
     * organisation is not in it, so it is counted here.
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
        val open = opened.value?.takeIf { it.uid == uid }
        withTimeoutOrNull(SIGN_OUT_LIMIT_MS) {
            stopping.joinAll()
            if (open != null) store.drafts(SiteAuditDraftOwner(open)).first().filter { it.createdAtMs != null }.forEach { discard(open, it.id) }
        }
        opened.value = null
        store.removeAll(uid)
        _states.value = emptyMap()
        owners.clear()
    }

    companion object {
        /** `OFFLINE_ACTIONS` id of submitting a new site audit (allowed offline). iOS `OfflinePolicy` `site_audit.submit`. */
        const val OFFLINE_ACTION = "site_audit.submit"

        /** The Storage upload kind of a job audit's photo (`STORED_FILE_KINDS`): photos only, 10 MB. */
        const val UPLOAD_KIND = "site_audit_photo"

        /** `siteAuditPhotoObjectPath`'s kind for a job audit's photos. */
        private const val PATH_KIND = "project"

        /** [problem] never asks about the job: it was picked from the list, not typed. */
        private const val JOB_GIVEN = "-"

        /** The longest one photo may take in one try (iOS: 180 s for a site audit photo, RULEBOOK §29). */
        const val PHOTO_LIMIT_MS = 180_000L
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
