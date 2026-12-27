package us.projectplanner.android.data

import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.projectplanner.android.data.offline.writeTextToDisk

/**
 * The job a site audit is made on: its stored id, which kind (`projects` / `smallWorks`), its number and name. A personal
 * audit's ([PERSONAL_AUDIT]) is only the number and name typed on it: it is on no stored job.
 */
@Serializable
data class SiteAuditDraftJob(val id: String, val kind: String, val jobNumber: String, val siteName: String)

/** [SiteAuditDraftJob.kind] of a personal site audit (RULEBOOK §26), kept here while it waits for a signal. */
const val PERSONAL_AUDIT = "personal"

/**
 * One item of a new site audit: its [photo] (the file's name in the draft's folder), the words typed, and the moment the
 * photo was added ([takenAtMs], from the phone's clock, as iOS `capturedAt`). [place] fixes the photo's object name
 * (`siteAuditPhotoObjectPath`) and is never used twice in one audit. [imageUrl] and [imagePath] are set once it is uploaded.
 */
@Serializable
data class SiteAuditDraftItem(
    val id: String,
    val photo: String,
    /** The picked file's name and claimed type, as the upload rules read them. */
    val fileName: String,
    val declaredType: String? = null,
    val takenAtMs: Long,
    val place: Int,
    val title: String = "",
    val comments: String = "",
    val assignee: String = "",
    val location: String = "",
    val annotations: String = "",
    val imageUrl: String? = null,
    val imagePath: String? = null,
)

/**
 * A new site audit on this phone, not saved yet (iOS `SiteAuditDraft`). [id] becomes the audit's id. [submittedAtMs] is set
 * by Submit: from then on it is only waiting to be sent, and no longer edited. [createdAtMs] is the audit's created moment,
 * fixed at the first Submit.
 */
@Serializable
data class SiteAuditDraft(
    val id: String,
    val type: String,
    /** The organisation's day (`YYYY-MM-DD`). */
    val date: String,
    val authorName: String,
    val job: SiteAuditDraftJob? = null,
    val customTitle: String = "",
    val items: List<SiteAuditDraftItem> = emptyList(),
    val nextPlace: Int = 0,
    val updatedAtMs: Long = 0,
    val createdAtMs: Long? = null,
    val submittedAtMs: Long? = null,
    /** "Visible to operatives", as chosen. */
    val visibleToOperatives: Boolean = true,
) {
    val submitted: Boolean get() = submittedAtMs != null

    /** A personal site audit waiting to be sent: its owner's alone, on no job. */
    val personal: Boolean get() = job?.kind == PERSONAL_AUDIT
}

/** Whose drafts: one account in one organisation. Nobody else on this phone is shown them. */
data class SiteAuditDraftOwner(val uid: String, val organizationId: String) {
    constructor(session: Session) : this(session.uid, session.organizationId)
}

/**
 * New site audits kept on this phone until they are saved (RULEBOOK §29 "Saving never loses an audit"; iOS
 * `SiteAuditDraftStore`): `site-audit-drafts/{person}/{organisation}/{draft}/draft.json` with each item's photo beside it,
 * in the app's private storage, which is never backed up. The words are written whole to a temporary file first, which is on
 * the disk before it takes the old one's place, so a crash or a flat battery leaves the last good copy.
 *
 * Every failure is an answer (false, null), never thrown.
 */
class SiteAuditDraftStore internal constructor(
    private val root: () -> File,
    private val io: CoroutineDispatcher,
    private val sync: (FileDescriptor) -> Unit,
) {
    constructor(root: () -> File, io: CoroutineDispatcher = Dispatchers.IO) : this(root, io, FileDescriptor::sync)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()

    /** Bumped after each change, so the lists read the folder again. */
    private val changes = MutableStateFlow(0L)

    /** Multi-adds still putting photos into a draft, by draft id. */
    private val adding = ConcurrentHashMap<String, Job>()

    /**
     * Folders of the drafts removed since the app started. A save or a photo still on its way never brings one back: a
     * draft's id is never used again. Read and changed under [lock].
     */
    private val removed = mutableSetOf<File>()

    /** [job] is putting photos into the draft [id]; its page may close before it is done. */
    fun adding(id: String, job: Job) {
        adding[id] = job
        job.invokeOnCompletion { adding.remove(id, job) }
    }

    fun isAdding(id: String): Boolean = adding.containsKey(id)

    /** Leaves out the photos still on their way to the draft [id]. */
    fun stopAdding(id: String) {
        adding[id]?.cancel()
    }

    /** Waits until nothing puts photos into the draft [id] any more. */
    suspend fun waitForAdding(id: String) {
        adding[id]?.join()
    }

    /** [owner]'s drafts, last worked on first. */
    fun drafts(owner: SiteAuditDraftOwner): Flow<List<SiteAuditDraft>> =
        changes.map { synchronized(lock) { list(folder(owner)) } }.flowOn(io).distinctUntilChanged()

    suspend fun load(owner: SiteAuditDraftOwner, id: String): SiteAuditDraft? = on { read(folder(owner, id)) }

    /** Keeps [draft]; false when the phone could not (no space). A draft saved here is on the disk. */
    suspend fun save(owner: SiteAuditDraftOwner, draft: SiteAuditDraft): Boolean = on { write(folder(owner, draft.id), draft) } ?: false

    /** Changes a kept draft. Null when it is not there any more (deleted meanwhile) or could not be kept. */
    suspend fun update(owner: SiteAuditDraftOwner, id: String, change: (SiteAuditDraft) -> SiteAuditDraft): SiteAuditDraft? = on {
        val folder = folder(owner, id)
        read(folder)?.let(change)?.takeIf { write(folder, it) }
    }

    /**
     * Puts a picked photo's [file] into the draft's folder (moved) and gives its name there; null when it could not.
     * [photoId] is new for every photo, so one taken again never replaces the first until it is saved. [copy]: [file] stays too.
     */
    suspend fun addPhoto(owner: SiteAuditDraftOwner, id: String, photoId: String, file: File, copy: Boolean = false): String? = on {
        val folder = folder(owner, id)
        if (folder in removed) return@on null
        folder.mkdirs()
        val name = "${safe(photoId)}.photo"
        val target = File(folder, name)
        if (copy) file.copyTo(target, overwrite = true)
        else if (!file.renameTo(target)) {
            file.copyTo(target, overwrite = true)
            file.delete()
        }
        name
    }

    /** The photo [name] of a draft on this phone. */
    fun photo(owner: SiteAuditDraftOwner, id: String, name: String): File = File(folder(owner, id), name)

    /**
     * Copies each item's photo of the draft [id] to a new file of [newFile]'s, by item id: its PDF is made from them while
     * the draft itself may be sent, saved and removed. All or nothing: null when the draft is gone, a photo of it is not
     * there or could not be copied.
     */
    suspend fun copyPhotos(owner: SiteAuditDraftOwner, id: String, newFile: () -> File): Map<String, File>? {
        val copied = mutableListOf<File>()
        val all = on {
            read(folder(owner, id))?.items?.associate { item -> item.id to newFile().also { copied += it; photo(owner, id, item.photo).copyTo(it, overwrite = true) } }
        }
        if (all == null) withContext(io) { copied.forEach { it.delete() } }
        return all
    }

    suspend fun removePhoto(owner: SiteAuditDraftOwner, id: String, name: String) {
        on { photo(owner, id, name).delete() }
    }

    /** Photos picked for an audit that was never kept (the app stopped first), untouched since [beforeMs]. */
    suspend fun sweep(owner: SiteAuditDraftOwner, beforeMs: Long) {
        on {
            folder(owner).listFiles().orEmpty()
                .filter { it.lastModified() < beforeMs && !File(it, DRAFT_FILE).exists() }.forEach { it.deleteRecursively() }
        }
    }

    /** Removes the draft with its photos, and stops a Multi-add still putting photos into it. */
    suspend fun remove(owner: SiteAuditDraftOwner, id: String) {
        adding[id]?.cancel()
        on {
            val folder = folder(owner, id)
            removed += folder
            folder.deleteRecursively()
        }
        changes.update { it + 1 }
    }

    /** How many drafts [uid] has here, in every organisation (iOS `draftCount`): what their sign-out deletes. */
    suspend fun count(uid: String): Int = on { folder(uid).listFiles().orEmpty().sumOf { list(it).size } } ?: 0

    /** The submitted audits of [owner]'s person that wait here in their other organisations, first submitted first, each with whose it is. */
    suspend fun submittedElsewhere(owner: SiteAuditDraftOwner): List<Pair<SiteAuditDraftOwner, String>> = on {
        folder(owner.uid).listFiles().orEmpty().filter { it != folder(owner) }.flatMap { folder ->
            // The folder's name is the only place that says which organisation: one that does not lead back to it is left alone.
            val other = organization(folder)?.let { SiteAuditDraftOwner(owner.uid, it) }?.takeIf { folder(it) == folder }
            if (other == null) emptyList() else list(folder).filter { it.submitted }.map { other to it }
        }.sortedBy { (_, draft) -> draft.submittedAtMs }.map { (other, draft) -> other to draft.id }
    }.orEmpty()

    /** How many of [uid]'s here, in every organisation, are submitted and not saved yet. */
    suspend fun submittedCount(uid: String): Int = on { folder(uid).listFiles().orEmpty().sumOf { o -> list(o).count { it.submitted } } } ?: 0

    /** Deletes every draft of [uid] (a sign-out they chose). A forced sign-out leaves them for when that person is back. */
    suspend fun removeAll(uid: String) {
        adding.values.forEach { it.cancel() }
        on {
            folder(uid).listFiles().orEmpty().forEach { organisation -> removed += organisation.listFiles().orEmpty() }
            folder(uid).deleteRecursively()
        }
        changes.update { it + 1 }
    }

    private suspend fun <T> on(work: () -> T): T? = withContext(io) {
        synchronized(lock) {
            try {
                work()
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }

    private fun list(organisation: File): List<SiteAuditDraft> =
        organisation.listFiles().orEmpty().mapNotNull(::read).sortedByDescending { it.updatedAtMs }

    /** The draft in [folder]; null for none, or one that cannot be read (its folder is left alone). */
    private fun read(folder: File): SiteAuditDraft? = runCatching {
        json.decodeFromString(SiteAuditDraft.serializer(), File(folder, DRAFT_FILE).readText())
    }.getOrNull()

    /** The new copy takes the old one's place in one step; when it cannot, the old one stays. */
    private fun write(folder: File, draft: SiteAuditDraft): Boolean {
        if (folder in removed) return false
        folder.mkdirs()
        val next = File(folder, "$DRAFT_FILE.tmp")
        next.writeTextToDisk(json.encodeToString(SiteAuditDraft.serializer(), draft), sync)
        if (!next.renameTo(File(folder, DRAFT_FILE))) return false
        changes.update { it + 1 }
        return true
    }

    private fun folder(uid: String) = File(root(), "p-${safe(uid)}")
    private fun folder(owner: SiteAuditDraftOwner) = File(folder(owner.uid), "o-${safe(owner.organizationId)}")
    private fun folder(owner: SiteAuditDraftOwner, id: String) = File(folder(owner), "d-${safe(id)}")

    /** Which organisation's [folder] this is, from its name ([safe]). */
    private fun organization(folder: File): String? =
        folder.name.takeIf { it.startsWith("o-") }?.let { runCatching { URLDecoder.decode(it.removePrefix("o-"), "UTF-8") }.getOrNull() }

    private fun safe(id: String) = URLEncoder.encode(id.trim(), "UTF-8")

    private companion object {
        const val DRAFT_FILE = "draft.json"
    }
}
