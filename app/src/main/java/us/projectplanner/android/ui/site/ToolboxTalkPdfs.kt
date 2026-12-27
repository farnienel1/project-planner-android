package us.projectplanner.android.ui.site

import android.content.res.Resources
import android.graphics.BitmapFactory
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.data.SignaturePictureRead
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.DrawingLayout
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.fileNameSafeText
import us.projectplanner.android.rulebook.fileNameWithin
import us.projectplanner.android.rulebook.siteAuditReportColors
import us.projectplanner.android.rulebook.siteAuditReportTextWidths
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxTalkPdfLayout
import us.projectplanner.android.rulebook.toolboxTalkPdfSignatureRefs
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.WholePageDialog
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.pdf.LayoutOpPdf
import us.projectplanner.android.ui.viewer.FileViewerContent
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.ViewerPhase
import us.projectplanner.android.ui.viewer.shareViewerFile
import java.io.File
import java.io.IOException
import java.util.UUID

/** Where the talk PDF asked for has got to. */
sealed interface TalkPdf {
    /** On its way: the viewer's own page says so under [title]. */
    data class Making(val title: String) : TalkPdf

    /** Made: for the share sheet, or for the in-app viewer under [previewTitle]. */
    data class Made(val file: File, val pages: Int, val previewTitle: String?) : TalkPdf
    data object Failed : TalkPdf
    data object RulesUnavailable : TalkPdf
}

/** A written talk PDF. */
data class TalkPdfFile(val file: File, val pages: Int)

/**
 * One talk PDF at a time (parity A54), kept by the page's view model so it outlives the phone turning. [safeName] is
 * the talk's title as a file name holds it ([ToolboxTalkPdfFiles.safeTitle]); without that answer no file is made. [write] draws and saves the PDF; null when
 * the rulebook had no page for it.
 */
class ToolboxTalkPdfs(
    private val scope: CoroutineScope,
    private val safeName: suspend (title: String) -> String?,
    private val write: suspend (ToolboxTalkDocument, safeTitle: String) -> TalkPdfFile?,
) {
    private val _state = MutableStateFlow<TalkPdf?>(null)
    val state: StateFlow<TalkPdf?> = _state

    private var job: Job? = null

    /** Makes [document] to share, or to show in the app under [previewTitle]. Nothing while one is being made or shown. */
    fun make(document: ToolboxTalkDocument, previewTitle: String? = null) {
        if (!_state.compareAndSet(null, TalkPdf.Making(previewTitle ?: document.title))) return
        job = scope.launch {
            val made = try {
                safeName(document.title)?.let { name -> write(document, name)?.let { TalkPdf.Made(it.file, it.pages, previewTitle) } } ?: TalkPdf.RulesUnavailable
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                TalkPdf.Failed
            }
            // Its page was closed meanwhile: neither the file nor a failure opens anything over what is shown now.
            ensureActive()
            _state.value = made
        }
    }

    /** The PDF was shared, its page closed, or the alert read: one still being made stops. */
    fun done() {
        job?.cancel()
        _state.value = null
    }
}

/** A talk's pages as the rulebook laid them out, ready to draw: [signatureRefs] name each signature's picture, in the order given. */
internal class ToolboxTalkPlan(val layout: DrawingLayout, val textWidths: List<Double>, val missingPictureFill: String, val signatureRefs: List<String>)

/**
 * `toolboxTalkPdfLayout` of [talk], with each signature's picture given as its size in pixels ([sizes], in the order of its
 * signatures; null when there is none or it cannot be read). Null when the rulebook had no answer to any part.
 */
internal suspend fun RulebookEngine.toolboxTalkPlan(talk: HsTalkPdf, sizes: List<Pair<Int, Int>?>, timeZone: String): ToolboxTalkPlan? {
    val signatures = talk.signatures.mapIndexed { index, signature ->
        val image = sizes[index]?.let { (width, height) -> JsonObject(mapOf("width" to JsonPrimitive(width), "height" to JsonPrimitive(height))) }
        JsonObject(signature.row + ("image" to (image ?: JsonNull)))
    }
    val input = JsonObject(
        mapOf(
            "talk" to talk.talk, "issue" to (talk.issue ?: JsonNull), "signatures" to JsonArray(signatures), "users" to JsonArray(talk.users),
            "projectLabel" to JsonPrimitive(talk.projectLabel), "timeZone" to JsonPrimitive(timeZone),
            // Android finds a font for every letter, so none is replaced (rulebook 1.193.0).
            "drawsAllLetters" to JsonPrimitive(true),
        ),
    )
    val layout = toolboxTalkPdfLayout(input) ?: return null
    return ToolboxTalkPlan(
        layout, siteAuditReportTextWidths(layout) ?: return null, siteAuditReportColors()?.get("border") ?: return null,
        toolboxTalkPdfSignatureRefs(talk.signatures.map { it.row.text("id").orEmpty() }) ?: return null,
    )
}

/**
 * Writes each PDF into a folder of its own in the viewer's temporary folder (`cache/viewer/toolbox-talk-{random}/`, shared
 * read-only through `ViewerFileProvider`), under the iPhone's file name. They hold signatures: what is older than an hour
 * goes before a new one is made, and all of them when nobody is signed in ([clearWhenSignedOut]).
 *
 * A talk is the rulebook's own page, drawn as the site audit report is ([LayoutOpPdf]); an uploaded talk's signature sheet is
 * [ToolboxTalkPdf]'s. Null when the rulebook had no answer.
 */
class ToolboxTalkPdfFiles(
    private val words: Resources,
    private val engine: RulebookEngine,
    private val timeZone: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Reads a signature's picture that is a document of its own (`SignaturePictures`). */
    private val picture: suspend (path: String) -> SignaturePictureRead = { SignaturePictureRead.NotLoaded },
    private val folder: () -> File,
) {
    suspend fun write(asked: ToolboxTalkDocument, safeTitle: String): TalkPdfFile? = withContext(Dispatchers.IO) {
        val document = withPictures(asked, picture)
        StoredFileFetcher.sweepStale(folder(), nowMs())
        val made = File(folder(), "$PREFIX${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(made, fileName(document.custom, safeTitle, nowMs()))
        var pages: Int? = null
        try {
            if (document.custom) {
                val drawn = ToolboxTalkPdf.draw(document, words)
                file.writeBytes(drawn.bytes)
                pages = drawn.pages
            } else {
                pages = writeTalk(document.pdf, file, File(made, "signatures"))
            }
        } finally {
            if (pages == null) made.deleteRecursively()
        }
        pages?.let { TalkPdfFile(file, it) }
    }

    /** Draws the rulebook's pages into [file] and says how many; [pictures] holds the signatures while they are drawn. */
    private suspend fun writeTalk(talk: HsTalkPdf, file: File, pictures: File): Int? = try {
        pictures.mkdirs()
        val kept = talk.signatures.mapIndexed { index, signature -> keep(signature.imageBase64, File(pictures, "$index")) }
        engine.toolboxTalkPlan(talk, kept.map { it?.second }, timeZone)?.let { plan ->
            val byRef = plan.signatureRefs.zip(kept).mapNotNull { (ref, picture) -> picture?.let { ref to it.first } }.toMap()
            LayoutOpPdf(byRef, plan.missingPictureFill) { BitmapFactory.decodeFile(it.path) }.write(plan.layout, plan.textWidths, file)
            plan.layout.pages.size
        }
    } finally {
        pictures.deleteRecursively()
    }

    /** The stored signature as [file], with its size in pixels; null when it is no picture. */
    private fun keep(base64: String?, file: File): Pair<File, Pair<Int, Int>>? {
        val bytes = ToolboxTalkPdf.signatureBytes(base64) ?: return null
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val size = picture.width to picture.height
        picture.recycle()
        file.writeBytes(bytes)
        return file to size
    }

    companion object {
        private const val PREFIX = "toolbox-talk-"

        /** The most characters of a title in the file's name, which holds 255 bytes on the phone; the PDF has all of it. */
        private const val LONGEST_TITLE = 60

        /** [title] in a file name: the rulebook's `fileNameSafeText`, a very long one shortened by its `fileNameWithin`. Null without an answer. */
        suspend fun safeTitle(engine: RulebookEngine, title: String): String? = engine.fileNameSafeText(title)?.let { engine.fileNameWithin(it, LONGEST_TITLE) }

        /** iOS `ToolboxTalk-{title}-{seconds}.pdf` / `CustomTBT-Signatures-{title}-{seconds}.pdf`, spaces as "_". */
        internal fun fileName(custom: Boolean, safeTitle: String, nowMs: Long): String {
            val title = safeTitle.replace(' ', '_')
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
 * The viewer's own page while the PDF is being made, as for a stored file to share ([us.projectplanner.android.ui.viewer.FileShareOutcome]).
 * Then what the made one does: the system share sheet once, or that page until it is closed; or why there is none. One that
 * comes while the app lock covers the app waits; what is on screen already stays under it, so a viewer shared from keeps its page.
 */
@Composable
internal fun ToolboxTalkPdfOutcome(pdfs: ToolboxTalkPdfs) {
    val state by pdfs.state.collectAsStateWithLifecycle()
    var onScreen by remember { mutableStateOf<TalkPdf?>(null) }
    if (LocalAppLockCovering.current && state !== onScreen) return
    SideEffect { onScreen = state }
    val context = LocalContext.current
    // One page for both, so that a PDF to look at comes on the page that said it was on its way.
    val page: Pair<String, ViewerPhase>? = when (val pdf = state) {
        is TalkPdf.Making -> pdf.title to ViewerPhase.Loading
        is TalkPdf.Made -> pdf.previewTitle?.let { it to ViewerPhase.Pdf(pdf.file, pdf.pages) }
        else -> null
    }
    page?.let { (title, phase) ->
        WholePageDialog(onDismissRequest = pdfs::done) {
            FileViewerContent(
                FileViewerRequest("", title), phase,
                onClose = pdfs::done, onRetry = {}, onShare = { file, type -> shareViewerFile(context, file, type) },
            )
        }
    }
    when (val pdf = state) {
        null, is TalkPdf.Making -> Unit
        is TalkPdf.Made -> if (pdf.previewTitle == null) {
            ShareOnceUnlocked(pdf) {
                pdfs.done()
                shareViewerFile(context, pdf.file, TALK_PDF_TYPE)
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
        .clickable(role = Role.Button, onClick = hsTap(onClick)).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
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

/**
 * [document] with every signature's picture that is a document of its own read by [picture], each once (RULEBOOK §1) and
 * all at the same time: one after another, a slow line would be waited for as often as there are signatures. Throws when one
 * cannot be read: the file would print somebody as signed without the signature they gave.
 */
internal suspend fun withPictures(document: ToolboxTalkDocument, picture: suspend (path: String) -> SignaturePictureRead): ToolboxTalkDocument {
    val paths = (document.pdf.signatures.mapNotNull { it.imagePath } + document.signers.mapNotNull { it.imagePath }).distinct()
    val read = coroutineScope {
        paths.map { path ->
            async {
                when (val one = picture(path)) {
                    is SignaturePictureRead.Read -> path to one.base64
                    SignaturePictureRead.NotLoaded -> throw IOException("a signature's picture was not loaded")
                }
            }
        }.awaitAll().toMap()
    }
    return document.copy(
        pdf = document.pdf.copy(signatures = document.pdf.signatures.map { one -> one.imagePath?.let { one.copy(imageBase64 = read[it], imagePath = null) } ?: one }),
        signers = document.signers.map { one -> one.imagePath?.let { one.copy(imageBase64 = read[it], imagePath = null) } ?: one },
    )
}
