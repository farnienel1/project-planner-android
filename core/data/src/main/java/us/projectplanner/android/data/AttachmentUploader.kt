package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.fileDeletePermission
import us.projectplanner.android.rulebook.healthSafetyFileStoragePath
import us.projectplanner.android.rulebook.taskCopy
import us.projectplanner.android.rulebook.taskFileStoragePath
import us.projectplanner.android.rulebook.taskViewerRole
import java.util.concurrent.atomic.AtomicLong

/** A file that is up: where it is in Storage (only to take it back) and its download link, which is what is stored. */
@Serializable
data class StoredUpload(val path: String, val url: String)

/** Where an attached file belongs: its upload kind (`STORED_FILE_KINDS`) and the rulebook's path for it. */
sealed interface AttachmentPlace {
    val kind: String

    /** A deadline's file (`healthSafetyFileStoragePath`, category `deadlines`). */
    data class Deadline(val jobId: String) : AttachmentPlace {
        override val kind get() = "health_safety"
    }

    /** Evidence of one of the job's variations (`healthSafetyFileStoragePath`, category `variations`, as web). */
    data class Variation(val jobId: String) : AttachmentPlace {
        override val kind get() = "variation_evidence"
    }

    /** A task's photo ([image]) or document, attached or as proof (`taskFileStoragePath`). */
    data class Task(val taskId: String, val image: Boolean) : AttachmentPlace {
        override val kind get() = "task_attachment"
    }
}

/** What one attached file's upload came to. */
sealed interface AttachmentOutcome {
    data class Stored(val file: StoredUpload) : AttachmentOutcome

    /** `uploadAllowed` said no, in its own words. */
    data class Refused(val message: String) : AttachmentOutcome

    /** "Couldn't load the rules — try again". */
    data object RulesUnavailable : AttachmentOutcome

    /** It did not go up; [stalled]: nothing was sent for the time allowed. Nothing of it is kept. */
    data class Failed(val stalled: Boolean = false) : AttachmentOutcome
}

/** The screens' view of [AttachmentUploader], so they are tested with a fake. */
interface AttachmentUploads {
    /** A picked file, before its bytes are copied (null: go on). */
    suspend fun checkBeforeCopy(kind: String, fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult?

    /** A file as it will be uploaded, with its bytes (`uploadAllowed`, `photoPrepareRefusal`). */
    suspend fun check(kind: String, source: UploadSource): UploadCheckResult

    /** The checks of a picked file of [kind], whose photos are redrawn before they go up. */
    fun picks(kind: String): PickChecks

    /** Uploads [source] and gives its download link. [stallMs]: given up when nothing is sent for so long. */
    suspend fun upload(session: Session, place: AttachmentPlace, source: UploadSource, stallMs: Long? = null, onSent: (Long) -> Unit = {}): AttachmentOutcome

    /** Deletes files just uploaded that nothing uses, where `fileDeletePermission` allows. Returns at once. */
    fun takeBack(session: Session, files: List<StoredUpload>)
}

/** Deleting a file taken off a list, so the screen can say when it is kept. */
interface StoredFileRemover {
    /** True when `fileDeletePermission` allowed it and Storage did it; false: the file is still there. */
    suspend fun remove(session: Session, path: String, uploadedAtMs: Long?): Boolean
}

/**
 * The files put on a deadline, a task or a variation (RULEBOOK §24, P238, P242; parity A42, A43, A52): each is a new Storage object at the
 * rulebook's path, checked with `uploadAllowed`, and what is stored of it is its download link, never the path (iOS
 * `FirebaseBackend.uploadHealthSafetyFile` / `uploadTaskFile` / `downloadURLOrRemoveUpload`). The link is asked for
 * [LINK_TRIES] times, as iOS; without one the file is taken back. A cancelled or failed upload is taken back too, on the
 * app's own scope, so leaving the page leaves nothing behind.
 */
class AttachmentUploader(
    private val engine: RulebookEngine,
    private val uploader: StorageUploader,
    private val links: FileLinks,
    /** The app's scope: deleting outlives the page. */
    private val scope: CoroutineScope,
    /** Who is signed in now: a file is taken back only while it is still the person who uploaded it. */
    private val signedIn: () -> String?,
    /** The phone's clock (UTC ms), as iOS `unixMillisecondsNow`: it only names the file. */
    private val nowMs: () -> Long = System::currentTimeMillis,
) : AttachmentUploads, StoredFileRemover {
    /** The moment the last file was named with: two files picked together never get one name. */
    private val named = AtomicLong()

    override suspend fun checkBeforeCopy(kind: String, fileName: String, declaredType: String?, sizeBytes: Long) = uploader.checkPickBeforeCopy(kind, fileName, declaredType, sizeBytes)

    override suspend fun check(kind: String, source: UploadSource) = uploader.check(kind, source)

    override fun picks(kind: String) = uploader.picks(kind)

    override suspend fun upload(session: Session, place: AttachmentPlace, source: UploadSource, stallMs: Long?, onSent: (Long) -> Unit): AttachmentOutcome {
        var started: String? = null
        var kept = false
        try {
            val sent = stopWhenStalled(stallMs, source.file.length()) { moving ->
                uploader.upload(place.kind, source, onStarting = { started = it; moving(0) }, onSent = { moving(it); onSent(it) }) { pathOf(session, place, source.fileName) }
            } ?: return AttachmentOutcome.Failed(stalled = true)
            val path = when (sent) {
                is UploadOutcome.Uploaded -> sent.path
                is UploadOutcome.Refused -> return AttachmentOutcome.Refused(sent.message)
                UploadOutcome.RulesUnavailable -> return AttachmentOutcome.RulesUnavailable
                is UploadOutcome.Failed -> return AttachmentOutcome.Failed()
            }
            val url = link(path) ?: return AttachmentOutcome.Failed()
            kept = true
            return AttachmentOutcome.Stored(StoredUpload(path, url))
        } finally {
            if (!kept) started?.let { takeBack(session, listOf(StoredUpload(it, ""))) }
        }
    }

    private suspend fun pathOf(session: Session, place: AttachmentPlace, fileName: String): String? {
        val moment = named.updateAndGet { maxOf(it + 1, nowMs()) }
        val org = session.organizationId
        return when (place) {
            is AttachmentPlace.Deadline -> engine.healthSafetyFileStoragePath(org, place.jobId, DEADLINES, session.uid, fileName, moment)
            is AttachmentPlace.Variation -> engine.healthSafetyFileStoragePath(org, place.jobId, VARIATIONS, session.uid, fileName, moment)
            is AttachmentPlace.Task -> engine.taskFileStoragePath(org, place.taskId, session.uid, fileName, moment, place.image)
        }
    }

    private suspend fun link(path: String): String? {
        repeat(LINK_TRIES) { attempt ->
            if (attempt > 0) delay(LINK_PAUSE_MS * attempt)
            try {
                withTimeoutOrNull(LINK_LIMIT_MS) { links.downloadUrl(path) }?.takeIf { it.isNotBlank() }?.let { return it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Asked again.
            }
        }
        return null
    }

    override fun takeBack(session: Session, files: List<StoredUpload>) {
        if (files.isEmpty()) return
        scope.launch {
            val role = engine.taskViewerRole(session.userDocument) ?: return@launch
            val allowed = files.map { it.path }.filter { engine.fileDeletePermission(it, session.organizationId, session.uid, role, nowMs(), null) == true }
            uploader.deleteEach(allowed) { signedIn() == session.uid }
        }
    }

    override suspend fun remove(session: Session, path: String, uploadedAtMs: Long?): Boolean {
        val role = engine.taskViewerRole(session.userDocument) ?: return false
        if (engine.fileDeletePermission(path, session.organizationId, session.uid, role, nowMs(), uploadedAtMs) != true) return false
        return uploader.deleteEach(listOf(path)) { signedIn() == session.uid }.isNotEmpty()
    }

    companion object {
        private const val DEADLINES = "deadlines"
        private const val VARIATIONS = "variations"

        /** iOS `healthSafetyDownloadURLAttempts`. */
        private const val LINK_TRIES = 3
        private const val LINK_PAUSE_MS = 500L
        private const val LINK_LIMIT_MS = 15_000L
    }
}

/**
 * [work], sending [size] bytes, stopped when, after its first `moving` (how many have gone up), it has not said so again for [limitMs]
 * (null: never stopped), or for as long as the next chunk may take ([nextChunkMs]). Null: it was stopped.
 */
internal suspend fun <T : Any> stopWhenStalled(limitMs: Long?, size: Long, work: suspend (moving: (sent: Long) -> Unit) -> T): T? {
    if (limitMs == null) return work {}
    return coroutineScope {
        val moves = Channel<Long>(Channel.CONFLATED)
        var stalled = false
        val job = async { work { moves.trySend(it) } }
        val watch = launch {
            var sent: Long? = moves.receive()
            while (sent != null) sent = withTimeoutOrNull(maxOf(limitMs, nextChunkMs(sent, size))) { moves.receive() }
            stalled = true
            job.cancel()
        }
        try {
            job.await()
        } catch (e: CancellationException) {
            if (stalled) null else throw e
        } finally {
            watch.cancel()
        }
    }
}

/**
 * How long Storage's next chunk may take on a weak signal ([WEAK_BYTES_A_SECOND]). Its chunks double from 256 KB (`UploadTask`), and
 * nothing of one counts as sent before all of it is: 4 MB in the middle of a 10 MB file says nothing for minutes, and still moves.
 */
private fun nextChunkMs(sent: Long, size: Long): Long = minOf(sent + FIRST_CHUNK_BYTES, size - sent) * 1000 / WEAK_BYTES_A_SECOND

private const val FIRST_CHUNK_BYTES = 256L * 1024
private const val WEAK_BYTES_A_SECOND = 10L * 1024

/** iOS `variationUploadStallSeconds`, which every upload there goes by: given up when nothing has gone up for a minute. */
internal const val UPLOAD_STALL_MS = 60_000L

/** [StorageUploader.upload], given up when it stands still for [stallMs] ([stopWhenStalled]). Null then: what it may have left is the caller's to delete. */
internal suspend fun StorageUploader.uploadUnlessStalled(
    kind: String, source: UploadSource, onStarting: (path: String) -> Unit = {}, stallMs: Long = UPLOAD_STALL_MS, pathFor: suspend (extension: String) -> String?,
): UploadOutcome? = stopWhenStalled(stallMs, source.file.length()) { moving -> upload(kind, source, onStarting = { onStarting(it); moving(0) }, onSent = moving, pathFor) }

/** The rulebook's words for an upload that stood still (`TASK_COPY.errors.uploadStalled`); null, with no name or no answer: the page's own. */
internal suspend fun RulebookEngine.uploadStalledWords(fileName: String): String? = if (fileName.isBlank()) null else taskCopy("errors", "uploadStalled", mapOf("name" to fileName))

/**
 * Deletes what an upload that stood still, or ended in an error, may have left ([discard]), waited for only [STALLED_DISCARD_MS]:
 * there may be no signal, and Storage goes on trying by itself after that.
 */
internal suspend fun discardStalled(started: String?, discard: suspend (path: String) -> Unit) {
    if (started != null) withContext(NonCancellable) { withTimeoutOrNull(STALLED_DISCARD_MS) { discard(started) } }
}

private const val STALLED_DISCARD_MS = 10_000L
