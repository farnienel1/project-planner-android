package us.projectplanner.android.ui.viewer

import android.content.Context
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import java.io.File
import java.util.UUID
import us.projectplanner.android.ui.components.WholePageDialog

/** A stored file to hand to another app. [name] is the file name its record holds, or the iPhone's stand-in for it. */
data class FileShareRequest(val file: FileViewerRequest, val name: String)

/** Where the file asked for has got to. */
sealed interface FileShare {
    val request: FileShareRequest

    /** Not here: on its way ([ViewerPhase.Loading]), or why it can't be fetched, in the viewer's own words. */
    data class Waiting(override val request: FileShareRequest, val phase: ViewerPhase) : FileShare
    data class Ready(override val request: FileShareRequest, val file: File, val mimeType: String) : FileShare
}

/**
 * "Download / share" (iOS `HSRemoteFileCache` and the share sheet): one stored file at a time, fetched through the
 * rulebook's link rules ([fetch]) and handed over whatever kind it is, also one the viewer can't show (a PDF with a
 * password, a Word file). Kept by the page's view model, so it outlives the phone turning.
 *
 * Each file gets a folder of its own in the viewers' temporary folder ([folder], `cache/viewer/share-{random}/`, shared
 * read-only through `ViewerFileProvider` and swept after an hour) and its record's name, made safe by the rulebook's
 * `fileNameSafeText` ([safeName]) and a very long one shortened by its `fileNameWithin` ([within]); without those answers
 * nothing is shared.
 */
class FileShares(
    private val scope: CoroutineScope,
    private val fetch: suspend (ref: String, mode: FetchMode) -> FetchOutcome,
    private val safeName: suspend (String) -> String?,
    private val within: suspend (name: String, max: Int) -> String?,
    private val folder: () -> File,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The phone's own type for an extension. */
    private val typeOf: (extension: String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) },
) {
    private val _state = MutableStateFlow<FileShare?>(null)
    val state: StateFlow<FileShare?> = _state

    private var job: Job? = null

    /** Fetches [request]'s file; nothing while another one is on its way. Again after a failure: try again. */
    fun start(request: FileShareRequest) {
        if ((_state.value as? FileShare.Waiting)?.phase == ViewerPhase.Loading) return
        _state.value = FileShare.Waiting(request, ViewerPhase.Loading)
        job = scope.launch {
            // Closed while on its way: neither the download nor its named copy is kept.
            var downloaded: File? = null
            var named: File? = null
            _state.value = try {
                val outcome = fetch(request.file.ref, FetchMode.Document)
                downloaded = (outcome as? FetchOutcome.Fetched)?.file
                when (outcome) {
                    FetchOutcome.RulesUnavailable -> FileShare.Waiting(request, ViewerPhase.RulesUnavailable)
                    FetchOutcome.CannotOpen -> failed(request, ViewerProblem.CannotOpen)
                    FetchOutcome.Unreachable -> failed(request, ViewerProblem.Unreachable)
                    is FetchOutcome.HttpStatus -> failed(request, ViewerProblem.ServerStatus(outcome.code))
                    is FetchOutcome.Fetched -> if (outcome.file.length() == 0L) {
                        outcome.file.delete()
                        failed(request, ViewerProblem.Empty)
                    } else {
                        val name = fileName(request.name, outcome.name, nowMs(), within)?.let { safeName(it) }
                        if (name == null) {
                            outcome.file.delete()
                            FileShare.Waiting(request, ViewerPhase.RulesUnavailable)
                        } else {
                            val file = withContext(io) { place(outcome.file, name) { named = it } }
                            // The file's or the record's own ending, never the "pdf" [fileName] gives a file without one.
                            val ending = extension(outcome.name) ?: extension(request.name)
                            FileShare.Ready(request, file, ViewerFiles.otherType(ofExtension = ending?.let { typeOf(it.lowercase()) }, fromServer = outcome.serverType, detected = outcome.contentType))
                        }
                    }
                }
            } catch (e: CancellationException) {
                downloaded?.delete()
                named?.parentFile?.deleteRecursively()
                throw e
            } catch (_: Exception) {
                downloaded?.delete()
                named?.parentFile?.deleteRecursively()
                failed(request, ViewerProblem.CannotOpen)
            }
        }
    }

    /** The file was handed over, or its page closed: what is still on its way stops. */
    fun done() {
        job?.cancel()
        _state.value = null
    }

    private fun failed(request: FileShareRequest, problem: ViewerProblem) = FileShare.Waiting(request, ViewerPhase.Failed(problem))

    private fun place(source: File, name: String, made: (File) -> Unit): File {
        val target = File(File(folder(), "$PREFIX${UUID.randomUUID()}").apply { mkdirs() }, name)
        made(target)
        if (!source.renameTo(target)) {
            source.copyTo(target)
            source.delete()
        }
        return target
    }

    companion object {
        private const val PREFIX = "share-"

        /** The most characters of a record's name in the file's: a file name holds 255 bytes on the phone. */
        private const val LONGEST_NAME = 60

        /**
         * iOS `HSRemoteFileCache.download`: `{name}-{seconds}.{extension}`, the extension the link's ([link] is the last
         * part of its path), else the name's own, else "pdf". Null: [within] had no answer.
         */
        internal suspend fun fileName(name: String, link: String, nowMs: Long, within: suspend (String, Int) -> String?): String? {
            val own = extension(name)
            val base = within(if (own == null) name else name.dropLast(own.length + 1), LONGEST_NAME) ?: return null
            return "${base.ifBlank { "document" }}-${nowMs / 1000}.${extension(link) ?: own ?: "pdf"}"
        }

        private fun extension(name: String): String? =
            name.substringAfterLast('.', "").takeIf { it.length in 1..10 && it.all(Char::isLetterOrDigit) }
    }
}

/** The viewer's own page while the file is on its way or can't be fetched, then the share sheet, once. */
@Composable
fun FileShareOutcome(shares: FileShares, share: (Context, File, String) -> Unit = ::shareViewerFile) {
    val state by shares.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    when (val asked = state) {
        null -> Unit
        is FileShare.Ready -> ShareOnceUnlocked(asked) {
            shares.done()
            share(context, asked.file, asked.mimeType)
        }
        is FileShare.Waiting -> WholePageDialog(onDismissRequest = shares::done) {
            FileViewerContent(asked.request.file, asked.phase, onClose = shares::done, onRetry = { shares.start(asked.request) }, onShare = { _, _ -> })
        }
    }
}
