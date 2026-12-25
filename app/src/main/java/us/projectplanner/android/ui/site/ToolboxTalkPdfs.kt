package us.projectplanner.android.ui.site

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.viewer.FileViewerContent
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.ViewerPhase
import us.projectplanner.android.ui.viewer.shareViewerFile
import java.io.File
import java.util.UUID

/** Where the talk PDF asked for has got to. */
sealed interface TalkPdf {
    data object Making : TalkPdf

    /** Made: for the share sheet, or for the in-app viewer under [previewTitle]. */
    data class Made(val file: File, val pages: Int, val previewTitle: String?) : TalkPdf
    data object Failed : TalkPdf
    data object RulesUnavailable : TalkPdf
}

/** A written talk PDF. */
data class TalkPdfFile(val file: File, val pages: Int)

/**
 * One talk PDF at a time (parity A54), kept by the page's view model so it outlives the phone turning. [safeName] is
 * `fileNameSafeText` of the talk's title; without its answer no file is made. [write] draws and saves the PDF.
 */
class ToolboxTalkPdfs(
    private val scope: CoroutineScope,
    private val safeName: suspend (title: String) -> String?,
    private val write: suspend (ToolboxTalkDocument, safeTitle: String) -> TalkPdfFile,
) {
    private val _state = MutableStateFlow<TalkPdf?>(null)
    val state: StateFlow<TalkPdf?> = _state

    /** Makes [document] to share, or to show in the app under [previewTitle]. Nothing while one is being made or shown. */
    fun make(document: ToolboxTalkDocument, previewTitle: String? = null) {
        if (!_state.compareAndSet(null, TalkPdf.Making)) return
        scope.launch {
            _state.value = try {
                safeName(document.title)?.let { name -> write(document, name).let { TalkPdf.Made(it.file, it.pages, previewTitle) } } ?: TalkPdf.RulesUnavailable
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                TalkPdf.Failed
            }
        }
    }

    /** The PDF was shared, its viewer closed, or the alert read. */
    fun done() {
        if (_state.value != TalkPdf.Making) _state.value = null
    }
}

/**
 * Writes each PDF into a folder of its own in the viewer's temporary folder (`cache/viewer/toolbox-talk-{random}/`, shared
 * read-only through `ViewerFileProvider`), under the iPhone's file name. They hold signatures: what is older than an hour
 * goes before a new one is made, and all of them when nobody is signed in ([clearWhenSignedOut]).
 */
class ToolboxTalkPdfFiles(private val words: Resources, private val nowMs: () -> Long = System::currentTimeMillis, private val folder: () -> File) {
    suspend fun write(document: ToolboxTalkDocument, safeTitle: String): TalkPdfFile = withContext(Dispatchers.IO) {
        StoredFileFetcher.sweepStale(folder(), nowMs())
        val drawn = ToolboxTalkPdf.draw(document, words)
        val file = File(File(folder(), "$PREFIX${UUID.randomUUID()}").apply { mkdirs() }, fileName(document.custom, safeTitle, nowMs()))
        file.writeBytes(drawn.bytes)
        TalkPdfFile(file, drawn.pages)
    }

    companion object {
        private const val PREFIX = "toolbox-talk-"

        /** A file name holds 255 bytes; a longer title loses its end here, never inside the PDF. */
        private const val LONGEST_TITLE = 60

        /** iOS `ToolboxTalk-{title}-{seconds}.pdf` / `CustomTBT-Signatures-{title}-{seconds}.pdf`, spaces as "_". */
        internal fun fileName(custom: Boolean, safeTitle: String, nowMs: Long): String {
            val title = safeTitle.replace(' ', '_').take(LONGEST_TITLE).trimEnd(Char::isHighSurrogate)
            return (if (custom) "CustomTBT-Signatures-" else "ToolboxTalk-") + "$title-${nowMs / 1000}.pdf"
        }

        /** Deletes every talk PDF in [folder] each time [uid] says nobody is signed in, also at app start. */
        suspend fun clearWhenSignedOut(uid: Flow<String?>, folder: () -> File) = uid.distinctUntilChanged().collect { signedIn ->
            if (signedIn == null) withContext(Dispatchers.IO) {
                folder().listFiles()?.forEach { if (it.name.startsWith(PREFIX)) it.deleteRecursively() }
            }
        }
    }
}

/** Makes a talk PDF from any Health & Safety page: to share, or to show under the title given. */
internal val LocalTalkPdfs = staticCompositionLocalOf<(ToolboxTalkDocument, String?) -> Unit> { { _, _ -> } }

/**
 * What the made PDF does: the system share sheet once, or the in-app viewer until it is closed; or why there is none. One that
 * comes while the app lock covers the app waits; what is on screen already stays under it, so a viewer shared from keeps its page.
 */
@Composable
internal fun ToolboxTalkPdfOutcome(pdfs: ToolboxTalkPdfs) {
    val state by pdfs.state.collectAsStateWithLifecycle()
    var onScreen by remember { mutableStateOf<TalkPdf?>(null) }
    if (LocalAppLockCovering.current && state !== onScreen) return
    SideEffect { onScreen = state }
    val context = LocalContext.current
    when (val pdf = state) {
        null, TalkPdf.Making -> Unit
        is TalkPdf.Made -> if (pdf.previewTitle == null) {
            ShareOnceUnlocked(pdf) {
                pdfs.done()
                shareViewerFile(context, pdf.file, TALK_PDF_TYPE)
            }
        } else {
            Dialog(onDismissRequest = pdfs::done, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                FileViewerContent(
                    FileViewerRequest("", pdf.previewTitle), ViewerPhase.Pdf(pdf.file, pdf.pages),
                    onClose = pdfs::done, onRetry = {}, onShare = { file, type -> shareViewerFile(context, file, type) },
                )
            }
        }
        TalkPdf.Failed, TalkPdf.RulesUnavailable -> AlertDialog(
            onDismissRequest = pdfs::done,
            title = { Text(stringResource(R.string.hs_title)) },
            text = { Text(stringResource(if (pdf == TalkPdf.Failed) R.string.hsp_failed else R.string.engine_failed), modifier = Modifier.testTag("healthSafety.pdfOutcome")) },
            confirmButton = { TextButton(onClick = pdfs::done, modifier = Modifier.testTag("healthSafety.pdfOutcome.ok")) { Text(stringResource(android.R.string.ok)) } },
        )
    }
}

/** iOS `HSGhostButton(tint: HS.blue)`: "Download", "Download / share PDF", "Download blank template". */
@Composable
internal fun BlueGhostButton(
    label: String, icon: ImageVector, tag: String, modifier: Modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), onClick: () -> Unit,
) = Row(
    modifier.clip(RoundedCornerShape(14.dp)).background(HS.BlueBg)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, contentDescription = null, tint = HS.Blue)
    Spacer(Modifier.width(8.dp))
    // Beside another button on a small phone "Download" is wider than its room: smaller, never broken.
    val style = MaterialTheme.typography.labelLarge
    Text(
        label, style = style, fontWeight = FontWeight.Bold, color = PPInk.textFor(HS.Blue), textAlign = TextAlign.Center,
        autoSize = WholeWordsAutoSize(style.fontSize, minScale = 0.7f, lines = 3),
    )
}

private const val TALK_PDF_TYPE = "application/pdf"
