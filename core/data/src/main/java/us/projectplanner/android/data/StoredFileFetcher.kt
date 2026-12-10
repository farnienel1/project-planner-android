package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.fileReportStoragePath
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.rulebook.storedFileKind
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID

/** How a viewer may reach a stored file. */
enum class FetchMode {
    /**
     * The document viewer (iOS `InAppRemoteDocumentViewer` through `StoredFileLink.resolvedURL`): a link
     * `safeExternalUrl` accepts, or a Storage object (from a `gs://` URL, a bare path or a download URL without its
     * token) whose fresh download link `safeExternalUrl` accepts.
     */
    Document,

    /** The attachment viewer (iOS `TaskAttachmentViewerSheet`): only a link `safeExternalUrl` accepts. */
    Attachment,
}

/** What fetching a stored file gave. */
sealed interface FetchOutcome {
    /**
     * The file, downloaded into the viewer's temporary folder (the caller deletes it on close). [name] is the last part
     * of the link's decoded path (its extension is the file's, when it has one); [mimeType] the server's content type.
     */
    data class Fetched(val file: File, val name: String, val mimeType: String?) : FetchOutcome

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

/** [Downloader] over `HttpURLConnection` (the same client the app's profile photos use). */
class HttpDownloader : Downloader {
    override suspend fun download(url: String, into: File): DownloadAnswer = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        try {
            val status = connection.responseCode
            if (status in 200..299) {
                connection.inputStream.use { input -> into.outputStream().use { input.copyTo(it) } }
            }
            DownloadAnswer(status, connection.contentType?.substringBefore(';')?.trim()?.lowercase()?.ifEmpty { null })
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
 * iOS and web choose between the link and Storage with a pattern in app code (`StoredFileTarget`, web
 * `lib/healthSafety/storedFile.ts`: a Firebase object link without `token=` goes to Storage). Android does not copy that
 * pattern (proposal P78, known issue #64): a link the rulebook accepts is tried first, and only when the server refuses
 * it (not 2xx) and the rulebook names a Storage object for it is Storage asked for a fresh link.
 *
 * Writes nothing anywhere but [folder] (the app's cache). The caller deletes the file when the viewer closes.
 */
class StoredFileFetcher(
    private val engine: RulebookEngine,
    private val links: FileLinks,
    private val downloader: Downloader,
    private val folder: () -> File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun fetch(ref: String, mode: FetchMode): FetchOutcome {
        val safe = engine.safeExternalUrl(ref) ?: return FetchOutcome.RulesUnavailable
        if (mode == FetchMode.Attachment) {
            val url = safe.value ?: return FetchOutcome.CannotOpen
            return download(url)
        }
        val path = engine.fileReportStoragePath(ref) ?: return FetchOutcome.RulesUnavailable
        val storagePath = path.value?.let { candidate ->
            val kind = engine.storedFileKind(candidate) ?: return FetchOutcome.RulesUnavailable
            candidate.takeIf { kind.value != null }
        }
        val direct = safe.value
        if (direct != null) {
            val first = download(direct)
            if (first !is FetchOutcome.HttpStatus || storagePath == null) return first
        }
        if (storagePath == null) return FetchOutcome.CannotOpen
        return fromStorage(storagePath)
    }

    /** The viewer's temporary files older than an hour (left by a closed app), removed before each new download. */
    private fun sweep(dir: File) {
        val cutoff = now() - STALE_MS
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
    }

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
        sweep(dir)
        val target = File(dir, "view-${UUID.randomUUID()}")
        val answer = try {
            withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) { downloader.download(url, target) }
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
        return FetchOutcome.Fetched(target, nameOf(url), answer.mimeType)
    }

    companion object {
        const val LINK_TIMEOUT_MS = 15_000L
        const val DOWNLOAD_TIMEOUT_MS = 60_000L
        private const val STALE_MS = 60 * 60 * 1000L

        /**
         * The last part of [url]'s decoded path ("a.pdf" for `…/o/organizations%2F…%2Fa.pdf?alt=media`), as iOS reads
         * `URL.pathExtension` from it. Empty when the link has no path.
         */
        fun nameOf(url: String): String =
            runCatching { URI(url).path }.getOrNull().orEmpty().substringAfterLast('/')
    }
}

/**
 * Which stored file references a viewer may open, for rows that show "View" or "No file" (iOS
 * `StoredFileTarget.canOpen` through `storedFileURL`). [safe] is `safeExternalUrl` of each reference (already asked by
 * the caller). A reference the rulebook accepts as a link gives that link; otherwise one naming a Storage object that
 * `storedFileKind` knows (a `gs://` URL, a bare `organizations/…` path) gives the reference itself, which the viewer
 * resolves through Storage; anything else gives null ("No file"). Null for the whole list when the engine had no answer.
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
