package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.detectUploadContentType
import us.projectplanner.android.rulebook.fileReportStoragePath
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.rulebook.safeExternalUrls
import us.projectplanner.android.rulebook.storedFileKind
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID

/** How a viewer may reach a stored file. */
enum class FetchMode {
    /**
     * The document viewer (iOS `InAppRemoteDocumentViewer` through `StoredFileLink.resolvedURL`): a link
     * `safeExternalUrl` accepts, or a Storage object (from a `gs://` URL, a bare path or a download URL the file server
     * refuses, such as one without its token) whose fresh download link `safeExternalUrl` accepts.
     */
    Document,

    /** The attachment viewer (iOS `TaskAttachmentViewerSheet`): only a link `safeExternalUrl` accepts. */
    Attachment,
}

/** What fetching a stored file gave. */
sealed interface FetchOutcome {
    /**
     * The file, downloaded into the viewer's temporary folder (the caller deletes it on close). [name] is the last part
     * of the link's decoded path (its extension is the file's, when it has one); [contentType] is what the rulebook's
     * `detectUploadContentType` reads in its first bytes (null: a kind it does not know). [serverType] is the content type
     * the file server gave, if any.
     */
    data class Fetched(val file: File, val name: String, val contentType: String?, val serverType: String? = null) : FetchOutcome

    /** The server answered [code] (not 2xx). Nothing is kept. */
    data class HttpStatus(val code: Int) : FetchOutcome

    /** No connection (or no answer in time). */
    data object Unreachable : FetchOutcome

    /** Nothing the app may open (the rulebook refused the link, or Storage refused the object). */
    data object CannotOpen : FetchOutcome

    /** The rulebook had no answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : FetchOutcome
}

/** The answer of one download: the HTTP [status] and the server's content type. */
data class DownloadAnswer(val status: Int, val mimeType: String?)

/**
 * Downloads [url] into [into]. Throws [IOException] when there is no connection. Plumbing only: [url] is always an
 * answer of the rulebook's `safeExternalUrl`.
 */
fun interface Downloader {
    suspend fun download(url: String, into: File): DownloadAnswer
}

/**
 * Copies [this] into [output] a chunk at a time, stopping with [CancellationException] as soon as the coroutine is
 * cancelled (Done, a rotation, the time limit), so a stopped viewer never keeps downloading.
 */
suspend fun InputStream.copyToCancellable(output: OutputStream) {
    val buffer = ByteArray(16 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = read(buffer)
        if (read < 0) break
        output.write(buffer, 0, read)
    }
}

/**
 * [Downloader] over `HttpURLConnection` (the same client the app's profile photos use). The blocking work runs on the IO
 * pool; when the caller is cancelled the connection is closed at once, which ends a read waiting on the network.
 */
class HttpDownloader : Downloader {
    override suspend fun download(url: String, into: File): DownloadAnswer = coroutineScope {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        val work = async(Dispatchers.IO) {
            val status = connection.responseCode
            if (status in 200..299) {
                connection.inputStream.use { input -> into.outputStream().use { input.copyToCancellable(it) } }
            }
            DownloadAnswer(status, connection.contentType?.substringBefore(';')?.trim()?.lowercase()?.ifEmpty { null })
        }
        try {
            work.await()
        } catch (e: CancellationException) {
            connection.disconnect()
            throw e
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Fetches a stored file for the in-app viewers (parity A24), read only. Which references may be opened comes from the
 * rulebook: `safeExternalUrl` for a link, `fileReportStoragePath` and `storedFileKind` for a Storage object (§24). A
 * Storage object's download link comes from [links] (the signed-in member's read rule, as iOS
 * `Storage.reference(withPath:).downloadURL()`), and is opened only when `safeExternalUrl` accepts it.
 *
 * As the rulebook answers: a reference `safeExternalUrl` accepts is opened as that link; otherwise one whose
 * `fileReportStoragePath` names an object `storedFileKind` knows is read through Storage; anything else is no file.
 *
 * A link the file server itself refuses (401 or 403: one saved without its token) is then read through Storage too, when
 * those same two functions name its object. iOS and web send such a link to Storage straight away, by looking for
 * `token=` in app code (`StoredFileTarget`, web `lib/healthSafety/storedFile.ts`). Android does not copy that pattern
 * (AGENTS.md rule 3): the server's own refusal says it. Storage gives the file only to a member its read rule lets have it.
 * Where Storage has nothing either, the server's answer stands (known issue #64).
 *
 * Writes nothing anywhere but [folder] (the app's cache). The caller deletes the file when the viewer closes.
 */
class StoredFileFetcher(
    private val engine: RulebookEngine,
    private val links: FileLinks,
    private val downloader: Downloader,
    private val folder: () -> File,
    private val now: () -> Long = System::currentTimeMillis,
    private val downloadTimeoutMs: Long = DOWNLOAD_TIMEOUT_MS,
) {
    suspend fun fetch(ref: String, mode: FetchMode): FetchOutcome {
        val safe = engine.safeExternalUrl(ref) ?: return FetchOutcome.RulesUnavailable
        val link = safe.value
        if (mode == FetchMode.Attachment) return if (link == null) FetchOutcome.CannotOpen else download(link)
        if (link == null) return storedObject(ref)
        val opened = download(link)
        if (opened !is FetchOutcome.HttpStatus || opened.code !in LINK_REFUSED) return opened
        val stored = storedObject(ref)
        return if (stored == FetchOutcome.CannotOpen) opened else stored
    }

    /** The Storage object the rulebook reads in [ref], or [FetchOutcome.CannotOpen] when it names none. */
    private suspend fun storedObject(ref: String): FetchOutcome {
        val path = engine.fileReportStoragePath(ref) ?: return FetchOutcome.RulesUnavailable
        val storagePath = path.value ?: return FetchOutcome.CannotOpen
        val kind = engine.storedFileKind(storagePath) ?: return FetchOutcome.RulesUnavailable
        if (kind.value == null) return FetchOutcome.CannotOpen
        return fromStorage(storagePath)
    }

    /**
     * Removes the viewer's temporary files older than an hour: a file someone shared (kept on close so the other app
     * can still read it) or one left by a process that was killed, and a compliance zip's own folder with what is in
     * it. Runs at app start, before each download and before a Weekly report's files are made.
     */
    fun sweepStale() = sweepStale(folder(), now())

    private suspend fun fromStorage(path: String): FetchOutcome {
        val link = try {
            withTimeoutOrNull(LINK_TIMEOUT_MS) { links.downloadUrl(path) } ?: return FetchOutcome.Unreachable
        } catch (e: CancellationException) {
            throw e
        } catch (e: FileLinkUnreachable) {
            return FetchOutcome.Unreachable
        } catch (e: Exception) {
            return FetchOutcome.CannotOpen // Missing, or no access.
        }
        val safe = engine.safeExternalUrl(link) ?: return FetchOutcome.RulesUnavailable
        return download(safe.value ?: return FetchOutcome.CannotOpen)
    }

    private suspend fun download(url: String): FetchOutcome {
        val dir = folder().apply { mkdirs() }
        sweepStale()
        val target = File(dir, "view-${UUID.randomUUID()}")
        val answer = try {
            withTimeoutOrNull(downloadTimeoutMs) { downloader.download(url, target) }
        } catch (e: CancellationException) {
            target.delete()
            throw e
        } catch (e: IOException) {
            null
        }
        if (answer == null) {
            target.delete()
            return FetchOutcome.Unreachable
        }
        if (answer.status !in 200..299) {
            target.delete()
            return FetchOutcome.HttpStatus(answer.status)
        }
        if (!target.exists()) target.createNewFile()
        val serverType = answer.mimeType
        // The kind for Share comes from the file's own first bytes, as the rulebook reads an upload's.
        val head = try {
            target.inputStream().use { input -> ByteArray(HEAD_BYTES).let { it.copyOf(input.read(it).coerceAtLeast(0)) } }
        } catch (e: IOException) {
            ByteArray(0)
        }
        val contentType = if (head.isEmpty()) {
            null
        } else {
            // Cancelled while the rulebook reads the type (the viewer closed, a row left the screen): delete the file.
            val answer = try {
                engine.detectUploadContentType(head)
            } catch (e: CancellationException) {
                target.delete()
                throw e
            } ?: run {
                target.delete()
                return FetchOutcome.RulesUnavailable
            }
            answer.value
        }
        return FetchOutcome.Fetched(target, nameOf(url), contentType, serverType)
    }

    companion object {
        /**
         * The viewers' temporary folder under the app's cache (`cache/viewer`): shared read-only through
         * `ViewerFileProvider` (`res/xml/viewer_file_paths.xml`) and swept after an hour ([sweepStale]).
         */
        const val VIEWER_FOLDER = "viewer"

        /** The file server's answers that mean "not with this link" (a missing file, 404, is not one of them). */
        private val LINK_REFUSED = setOf(401, 403)

        const val LINK_TIMEOUT_MS = 15_000L
        const val DOWNLOAD_TIMEOUT_MS = 60_000L
        private const val STALE_MS = 60 * 60 * 1000L

        /** [sweepStale] for the pages that write their own files into [VIEWER_FOLDER]. */
        fun sweepStale(folder: File, nowMs: Long) {
            folder.listFiles()?.forEach { if (it.lastModified() < nowMs - STALE_MS) it.deleteRecursively() }
        }

        /** How many first bytes are read for the content type (`UPLOAD_HEAD_BYTES` is 1024). */
        private const val HEAD_BYTES = 1024

        /**
         * The last part of [url]'s decoded path ("a.pdf" for `…/o/organizations%2F…%2Fa.pdf?alt=media`), as iOS reads
         * `URL.pathExtension` from it. Empty when the link has no path.
         */
        fun nameOf(url: String): String =
            runCatching { URI(url).path }.getOrNull().orEmpty().substringAfterLast('/')
    }
}

/**
 * `safeExternalUrl` of each reference, asking the rulebook only about the references that are there (through
 * `safeExternalUrls`, which sends them in trips of 250 with `batchInTrips`): a missing one keeps null in its place, as
 * the rulebook answers for it (`typeof url !== "string"` gives null). Null for the whole list when the engine had no
 * answer, so the caller shows "Couldn't load the rules" rather than a partial list.
 */
suspend fun RulebookEngine.safeExternalUrlsOfPresent(refs: List<String?>): List<String?>? {
    val present = refs.filterNotNull()
    val answers = safeExternalUrls(present) ?: return null
    return placeAnswersOfPresent(refs, answers)
}

/**
 * Puts [answers] (one per non-null entry of [refs], in order) back in the rows they belong to; a null entry stays null.
 * Null when the count does not match, so the all-or-nothing promise of [safeExternalUrlsOfPresent] holds here and does
 * not rest on how `safeExternalUrls` batches its trips.
 */
internal fun placeAnswersOfPresent(refs: List<String?>, answers: List<String?>): List<String?>? {
    val present = refs.withIndex().filter { it.value != null }
    if (answers.size != present.size) return null
    val safe = arrayOfNulls<String>(refs.size)
    present.forEachIndexed { asked, (index, _) -> safe[index] = answers[asked] }
    return safe.toList()
}

/**
 * Which stored file references a viewer may open, for rows that show "View" or "No file" (iOS
 * `StoredFileTarget.canOpen` through `storedFileURL`), exactly as [StoredFileFetcher.fetch] will open them. [safe] is
 * `safeExternalUrl` of each reference (already asked by the caller). A reference the rulebook accepts as a link gives that
 * link; otherwise one naming a Storage object that `storedFileKind` knows (a `gs://` URL, a bare `organizations/…` path)
 * gives the reference itself, which the viewer reads through Storage; anything else gives null ("No file"). Null for the whole list when the engine had no answer.
 */
suspend fun RulebookEngine.openableStoredFileRefs(refs: List<String?>, safe: List<String?>): List<String?>? =
    refs.mapIndexed { index, ref ->
        safe.getOrNull(index)?.let { return@mapIndexed it }
        if (ref.isNullOrBlank()) return@mapIndexed null
        val path = fileReportStoragePath(ref) ?: return null
        val storagePath = path.value ?: return@mapIndexed null
        val kind = storedFileKind(storagePath) ?: return null
        if (kind.value != null) ref.trim() else null
    }
