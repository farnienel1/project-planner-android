package us.projectplanner.android.ui.viewer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import java.io.File

/** Which iPhone viewer a file opens in. */
enum class ViewerStyle {
    /** `InAppRemoteDocumentViewer`: "Done", Share, "Loading {noun}…", "Couldn’t open {noun}" with the reason. */
    Document,

    /** `TaskAttachmentViewerSheet`: "Close", "Opening…", "This file can't be opened…" with Try again. */
    Attachment,
}

/**
 * One file to show. [ref] is the stored reference as the record holds it (a link, a `gs://` URL or a Storage path); the
 * rulebook decides whether it may open. [title] and [noun] are the iPhone's words for the screen that opens it
 * ("Certificate" / "certificate", the RAMS title / "RAMS", "Evidence" / "document").
 */
data class FileViewerRequest(val ref: String, val title: String, val noun: String = "document", val style: ViewerStyle = ViewerStyle.Document)

/** Why a file could not be shown. The words are the iPhone's (see [FileViewerScreen]). */
sealed interface ViewerProblem {
    /** "Server returned status N." */
    data class ServerStatus(val code: Int) : ViewerProblem

    /** "The {noun} file was empty." */
    data object Empty : ViewerProblem

    /** "This file doesn’t look like a readable PDF." */
    data object UnreadablePdf : ViewerProblem

    /** "Unsupported {noun} format. Use PDF or an image." */
    data object Unsupported : ViewerProblem

    /** iOS `StoredFileLink.Unopenable`: "This file could not be opened. Try again." */
    data object CannotOpen : ViewerProblem

    /** No connection (iOS shows the system's own error text here; Android has its own words, known issue #64). */
    data object Unreachable : ViewerProblem

    /** The attachment viewer's one failure: "This file can't be opened. Check your connection and try again." */
    data object AttachmentFailed : ViewerProblem
}

/** Where a viewer is. */
sealed interface ViewerPhase {
    data object Loading : ViewerPhase

    /** A PDF the phone's renderer could open, with its page count. */
    data class Pdf(val file: File, val pages: Int) : ViewerPhase

    /** An image the phone can decode. [mimeType] is what Share hands over. */
    data class Image(val file: File, val mimeType: String) : ViewerPhase

    data class Failed(val problem: ViewerProblem) : ViewerPhase

    /** The rulebook had no answer: "Couldn't load the rules — try again", with Try again. */
    data object RulesUnavailable : ViewerPhase
}

/** What the phone can read in a downloaded file (Android's `PdfRenderer` and `BitmapFactory`; fakes in tests). */
interface FileInspector {
    /** The page count when the phone's PDF renderer opens [file], else null. */
    fun pdfPages(file: File): Int?

    /** True when [file] decodes as an image. */
    fun isImage(file: File): Boolean
}

/** File plumbing shared by both viewers, as the iPhone's viewers read a downloaded file. Display only. */
object ViewerFiles {
    private val PDF_MAGIC = byteArrayOf(0x25, 0x50, 0x44, 0x46) // "%PDF"
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "heic", "heif", "gif", "webp")

    /** The extension of [name], lower case ("" when none). */
    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase().takeIf { it.length in 1..5 }.orEmpty()

    /** iOS `isPDF` / `pathExtension == "pdf"`: the name says PDF, or the first four bytes are `%PDF`. */
    fun looksLikePdf(name: String, head: ByteArray): Boolean =
        extension(name) == "pdf" || (head.size >= 4 && head.copyOf(4).contentEquals(PDF_MAGIC))

    /**
     * The type Share hands over: what the rulebook's `detectUploadContentType` read in the file (`application/pdf`,
     * `image/png`…), else the generic `application/pdf` / any image type for what the phone showed (known issue #64).
     */
    fun shareType(detected: String?, pdf: Boolean): String = when {
        pdf -> "application/pdf"
        detected != null && detected.startsWith("image/") -> detected
        else -> "image/*"
    }

    /** The extension the temporary file gets once its kind is known, so a shared copy opens in other apps. */
    fun imageExtension(name: String): String = extension(name).takeIf { it in IMAGE_EXTENSIONS } ?: "jpg"

    /** The first [count] bytes of [file]. */
    fun head(file: File, count: Int = 8): ByteArray = file.inputStream().use { input ->
        val buffer = ByteArray(count)
        val read = input.read(buffer).coerceAtLeast(0)
        buffer.copyOf(read)
    }
}

/**
 * One viewer's state (both styles). [fetch] downloads the file (`StoredFileFetcher.fetch` in the app), [inspector]
 * says what the phone can read. Loads on [load]; a new [load] (Try again) cancels the one before. [close] deletes the
 * temporary file (not one that was shared), and a load cancelled or finishing after [close] deletes what it downloaded.
 *
 * Which links may open is never decided here: the fetcher asks the rulebook (`safeExternalUrl`, `fileReportStoragePath`,
 * `storedFileKind`); this only turns its outcome into what the screen shows, as iOS `InAppRemoteDocumentViewer.loadDocument`
 * and `TaskAttachmentViewerSheet.load` do.
 */
class FileViewerController(
    val request: FileViewerRequest,
    private val scope: CoroutineScope,
    private val fetch: suspend (ref: String, mode: FetchMode) -> FetchOutcome,
    private val inspector: FileInspector,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _phase = MutableStateFlow<ViewerPhase>(ViewerPhase.Loading)
    val phase: StateFlow<ViewerPhase> = _phase.asStateFlow()

    private var job: Job? = null

    /** The file on screen (set only when a load is published, on the caller's thread). */
    private var file: File? = null
    private var shared = false
    private var closed = false

    fun load() {
        if (closed) return
        job?.cancel()
        discard()
        _phase.value = ViewerPhase.Loading
        job = scope.launch {
            val mode = if (request.style == ViewerStyle.Attachment) FetchMode.Attachment else FetchMode.Document
            var outcome: FetchOutcome? = null
            var shown: Shown? = null
            try {
                val fetched = fetch(request.ref, mode)
                outcome = fetched
                // Kept as soon as it exists: a cancel landing as the file is read still finds what to delete.
                val result = withContext(io) { present(fetched).also { shown = it } }
                ensureActive()
                if (closed) {
                    result.delete()
                    return@launch
                }
                file = result.file
                _phase.value = result.phase
            } catch (e: CancellationException) {
                // Closed or Try again while loading: nothing this load downloaded or renamed is kept.
                (outcome as? FetchOutcome.Fetched)?.file?.delete()
                shown?.delete()
                throw e
            }
        }
    }

    /** Share handed the file to another app: it is kept on close and removed later by the fetcher's one-hour sweep. */
    fun shared() {
        shared = true
    }

    /** The viewer closed: its temporary file is deleted (unless it was shared). */
    fun close() {
        closed = true
        job?.cancel()
        discard()
    }

    private fun discard() {
        if (!shared) file?.delete()
        file = null
        shared = false
    }

    /** What a load shows, and the file it downloaded (renamed), if any. */
    private class Shown(val phase: ViewerPhase, val file: File?, val other: File?) {
        fun delete() {
            file?.delete()
            other?.delete()
        }
    }

    private fun failed(problem: ViewerProblem): ViewerPhase =
        ViewerPhase.Failed(if (request.style == ViewerStyle.Attachment) ViewerProblem.AttachmentFailed else problem)

    private fun present(outcome: FetchOutcome): Shown = when (outcome) {
        FetchOutcome.RulesUnavailable -> Shown(ViewerPhase.RulesUnavailable, null, null)
        FetchOutcome.CannotOpen -> Shown(failed(ViewerProblem.CannotOpen), null, null)
        FetchOutcome.Unreachable -> Shown(failed(ViewerProblem.Unreachable), null, null)
        is FetchOutcome.HttpStatus -> Shown(failed(ViewerProblem.ServerStatus(outcome.code)), null, null)
        is FetchOutcome.Fetched -> inspect(outcome)
    }

    private fun inspect(fetched: FetchOutcome.Fetched): Shown {
        val downloaded = fetched.file
        if (downloaded.length() == 0L) return Shown(failed(ViewerProblem.Empty), downloaded, null)
        val head = ViewerFiles.head(downloaded)
        if (ViewerFiles.looksLikePdf(fetched.name, head)) {
            val named = rename(downloaded, "pdf")
            val pages = inspector.pdfPages(named)
            val phase = if (pages != null && pages > 0) ViewerPhase.Pdf(named, pages) else failed(ViewerProblem.UnreadablePdf)
            return Shown(phase, named, downloaded)
        }
        val named = rename(downloaded, ViewerFiles.imageExtension(fetched.name))
        val phase = if (inspector.isImage(named)) {
            ViewerPhase.Image(named, ViewerFiles.shareType(fetched.contentType, pdf = false))
        } else {
            failed(ViewerProblem.Unsupported)
        }
        return Shown(phase, named, downloaded)
    }

    private fun rename(source: File, extension: String): File {
        val target = File(source.parentFile, "${source.name}.$extension")
        return if (source.renameTo(target)) target else source
    }
}
