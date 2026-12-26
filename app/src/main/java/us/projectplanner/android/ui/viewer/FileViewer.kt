package us.projectplanner.android.ui.viewer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.ui.applock.AppLockMainWindowCover
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.theme.PPSystem
import java.io.File
import kotlin.math.ceil

/** The app-wide [StoredFileFetcher] (DataModule), for viewers opened from any screen. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface FileViewerEntryPoint {
    fun storedFileFetcher(): StoredFileFetcher
}

/**
 * Shows [request] full screen over the app (iOS presents both viewers as a sheet). The file is fetched through the
 * rulebook's link rules ([StoredFileFetcher]); its temporary copy is deleted when the viewer closes. Read only.
 * [onReport] opens the report sheet for a request that has a [FileViewerRequest.report]: the screen draws that sheet after
 * this one, so it lies over the open viewer, as on the iPhone.
 */
@Composable
fun FileViewerDialog(request: FileViewerRequest, onReport: (FileReportTarget) -> Unit = {}, onClose: () -> Unit) {
    val context = LocalContext.current
    val fetcher = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, FileViewerEntryPoint::class.java).storedFileFetcher()
    }
    val scope = rememberCoroutineScope()
    val controller = remember(request) { FileViewerController(request, scope, fetcher::fetch, AndroidFileInspector) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        FileViewerScreen(controller, onClose, onReport = onReport)
    }
}

/**
 * One viewer over [controller]: loads on first show, deletes its file when it leaves the screen. Tests drive this, with
 * their own [openElsewhere] for the phone's other apps.
 */
@Composable
fun FileViewerScreen(
    controller: FileViewerController,
    onClose: () -> Unit,
    openElsewhere: (Context, File, String) -> Boolean = ::openViewerFile,
    onReport: (FileReportTarget) -> Unit = {},
) {
    DisposableEffect(controller) {
        controller.load()
        onDispose { controller.close() }
    }
    val phase by controller.phase.collectAsStateWithLifecycle()
    val context = LocalContext.current
    FileViewerContent(
        controller.request,
        phase,
        onClose,
        onRetry = controller::load,
        onShare = { file, type ->
            // A shared file is kept on close (the other app may still be reading it); the one-hour sweep removes it.
            controller.shared()
            shareViewerFile(context, file, type)
        },
        // The same for a file another app opened; one that no app took is deleted on close.
        onOpen = { file, type -> openElsewhere(context, file, type).also { if (it) controller.shared() } },
        onReport = onReport,
    )
}

/**
 * The viewer for one [phase] (no loading of its own). Document style: iOS `InAppRemoteDocumentViewer` — "Done", the
 * title, Share once the file is shown, "Loading {noun}…", the PDF's pages one under the other or the image fitted,
 * "Couldn’t open {noun}" with the reason. Attachment style: iOS `TaskAttachmentViewerSheet` — "Close", "Opening…",
 * "This file can't be opened. Check your connection and try again." with Try again. A kind the app can't show itself
 * (Quick Look can) goes to the phone's own app through [onOpen], which answers whether an app took it. A request with a
 * [FileViewerRequest.report] has iOS's "…" with "Report a problem with this file" in every phase, once the rulebook
 * offers it (SiteAuditView.swift:2310).
 */
@Composable
fun FileViewerContent(
    request: FileViewerRequest,
    phase: ViewerPhase,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onShare: (File, String) -> Unit,
    onOpen: (File, String) -> Boolean = { _, _ -> false },
    onReport: (FileReportTarget) -> Unit = {},
) {
    val document = request.style == ViewerStyle.Document
    val more = rememberFileReportMenu(request.report)
    DarkStatusBarIconsWhile(true)
    // The viewer has a window of its own, which the lock's window alone would not cover while it is being replaced.
    AppLockMainWindowCover(LocalAppLockCovering.current) {
        Surface(Modifier.fillMaxSize().testTag("fileViewer"), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp)) {
                    TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterStart).testTag(if (document) "fileViewer.done" else "fileViewer.close")) {
                        Text(stringResource(if (document) R.string.viewer_done else R.string.viewer_close), fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        request.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp).testTag("fileViewer.title"),
                    )
                    val shown = when (phase) {
                        is ViewerPhase.Pdf -> phase.file to "application/pdf"
                        is ViewerPhase.Image -> phase.file to phase.mimeType
                        is ViewerPhase.OtherApp -> phase.file to phase.mimeType
                        is ViewerPhase.Failed -> phase.file?.let { it to (phase.mimeType ?: "application/octet-stream") }
                        ViewerPhase.Loading, ViewerPhase.RulesUnavailable -> null
                    }
                    Row(Modifier.align(Alignment.CenterEnd)) {
                        if (shown != null) {
                            IconButton(onClick = { onShare(shown.first, shown.second) }, modifier = Modifier.testTag("fileViewer.share")) {
                                Icon(Icons.Rounded.IosShare, contentDescription = stringResource(R.string.viewer_share), tint = PPInk.Blue)
                            }
                        }
                        if (more.offered) {
                            Box {
                                IconButton(onClick = { more.open = true }, modifier = Modifier.testTag("fileViewer.more")) {
                                    Icon(Icons.Rounded.MoreHoriz, contentDescription = stringResource(R.string.viewer_more), tint = PPInk.Blue)
                                }
                                FileReportMenu(more, "fileViewer.more", onReport)
                            }
                        }
                    }
                }
                HorizontalDivider(color = PPInk.Line)
                Box(Modifier.fillMaxSize().background(if (phase is ViewerPhase.Pdf) PPInk.Page else MaterialTheme.colorScheme.surface)) {
                    when (phase) {
                        ViewerPhase.Loading -> Column(
                            Modifier.align(Alignment.Center).testTag("fileViewer.loading"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                if (document) stringResource(R.string.viewer_loading, request.noun) else stringResource(R.string.viewer_opening),
                                style = MaterialTheme.typography.bodyMedium,
                                color = PPInk.Ink2,
                            )
                        }
                        ViewerPhase.RulesUnavailable -> Retry(stringResource(R.string.engine_failed), "fileViewer.rulesUnavailable", onRetry)
                        is ViewerPhase.Failed -> if (phase.problem == ViewerProblem.AttachmentFailed) {
                            Retry(stringResource(R.string.viewer_attachment_failed), "fileViewer.failed", onRetry)
                        } else {
                            Failure(request.noun, problemText(phase.problem, request.noun))
                        }
                        is ViewerPhase.OtherApp -> InAnotherApp(request.ref, phase, onOpen, onShare)
                        is ViewerPhase.Pdf -> PdfPages(phase.file, phase.pages)
                        is ViewerPhase.Image -> FittedImage(phase.file) {
                            if (document) {
                                Failure(request.noun, stringResource(R.string.viewer_cannot_open))
                            } else {
                                Retry(stringResource(R.string.viewer_attachment_failed), "fileViewer.failed", onRetry)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun problemText(problem: ViewerProblem, noun: String): String = when (problem) {
    is ViewerProblem.ServerStatus -> stringResource(R.string.viewer_server_status, problem.code)
    ViewerProblem.Empty -> stringResource(R.string.viewer_empty, noun)
    ViewerProblem.UnreadablePdf -> stringResource(R.string.viewer_unreadable_pdf)
    ViewerProblem.Unsupported -> stringResource(R.string.viewer_unsupported, noun)
    ViewerProblem.CannotOpen -> stringResource(R.string.viewer_cannot_open)
    ViewerProblem.Unreachable -> stringResource(R.string.viewer_unreachable)
    ViewerProblem.AttachmentFailed -> stringResource(R.string.viewer_attachment_failed)
}

/** iOS `ContentUnavailableView("Couldn’t open {noun}", systemImage: "doc.badge.ellipsis", description: reason)`. */
@Composable
private fun Failure(noun: String, reason: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        UnavailableNotice(Icons.Rounded.Description, stringResource(R.string.viewer_couldnt_open, noun), "fileViewer.failed", detail = reason)
    }
}

/** iOS attachment failure: the orange warning, the words, a filled "Try again". Also the no-rules state. */
@Composable
private fun Retry(message: String, tag: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPSystem.Orange, modifier = Modifier.size(28.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.testTag("fileViewer.message"))
        Button(onClick = onRetry, modifier = Modifier.testTag("fileViewer.retry")) { Text(stringResource(R.string.try_again)) }
    }
}

/**
 * Android's twin of Quick Look for a kind the app can't draw: [shown] opens in the phone's own app as soon as it has come
 * (once: not again after a rotation or on the way back), with Open to go there again. When no app can open it, the page
 * says so and offers Share.
 */
@Composable
private fun InAnotherApp(ref: String, shown: ViewerPhase.OtherApp, onOpen: (File, String) -> Boolean, onShare: (File, String) -> Unit) {
    // null: not tried yet; false: no app on the phone can open it.
    var opened by rememberSaveable(ref) { mutableStateOf<Boolean?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    ShareOnceUnlocked(shown) {
        // The person may have left the app while the file came: it opens when they are back, never over another app or the lock.
        if (opened == null) lifecycle.withResumed { opened = onOpen(shown.file, shown.mimeType) }
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp).testTag("fileViewer.otherApp"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Rounded.Description, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(44.dp))
        Text(
            stringResource(if (opened == false) R.string.viewer_no_app else R.string.viewer_other_app),
            style = MaterialTheme.typography.bodyMedium,
            color = PPInk.Ink2,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("fileViewer.message"),
        )
        if (opened == false) {
            Button(onClick = { onShare(shown.file, shown.mimeType) }, modifier = Modifier.testTag("fileViewer.otherApp.share")) {
                Text(stringResource(R.string.viewer_share))
            }
        } else {
            Button(onClick = { opened = onOpen(shown.file, shown.mimeType) }, modifier = Modifier.testTag("fileViewer.otherApp.open")) {
                Text(stringResource(R.string.viewer_open))
            }
        }
    }
}

/**
 * Two fingers zoom what is shown (iOS `PDFView` and Quick Look), 1 (fitted) to [MAX_VIEWER_ZOOM] times. One finger is left
 * to the scrolling inside. [onZoom] gets the change and where between the fingers it happened.
 */
private fun Modifier.pinch(key: Any, onZoom: (Float, Offset) -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            // The initial pass: before the scrolling inside, which would take the first finger's drag.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } > 1) {
                val change = event.calculateZoom()
                if (change != 1f) onZoom(change, event.calculateCentroid())
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

/**
 * [content] at the screen's width, wider when zoomed ([pinch]), then scrolled sideways too. [content] gets the zoom and
 * the screen's width and height; [down] moves its own up-and-down scroll so what is between the fingers stays there.
 */
@Composable
private fun Zoomed(key: Any, tag: String, down: (Float, Float) -> Unit, content: @Composable (Float, Dp, Dp) -> Unit) {
    // Kept when the phone is turned, as the place in the file is (known issue #980).
    var zoom by rememberSaveable(key) { mutableFloatStateOf(1f) }
    val sideways = rememberScrollState()
    val pinched = Modifier.pinch(key) { change, at ->
        val next = (zoom * change).coerceIn(1f, MAX_VIEWER_ZOOM)
        val by = next / zoom
        zoom = next
        sideways.dispatchRawDelta((sideways.value + at.x) * (by - 1))
        down(at.y, by)
    }
    BoxWithConstraints(Modifier.fillMaxSize().then(pinched).testTag(tag)) {
        val width = maxWidth
        val height = maxHeight
        Box(Modifier.fillMaxSize().horizontalScroll(sideways)) { content(zoom, width, height) }
    }
}

/** iOS `PDFView` (`singlePageContinuous`, vertical, auto-scaled): every page one under the other at the screen's width. */
@Composable
private fun PdfPages(file: File, pages: Int) {
    val opened = remember(file) {
        runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()?.let { descriptor ->
            runCatching { OpenPdf(descriptor, PdfRenderer(descriptor)) }.getOrElse {
                descriptor.close()
                null
            }
        }
    }
    DisposableEffect(opened) { onDispose { opened?.close() } }
    if (opened == null) return
    val list = rememberLazyListState()
    Zoomed(file, "fileViewer.pdf", down = { at, by -> list.dispatchRawDelta((list.firstVisibleItemScrollOffset + at) * (by - 1)) }) { zoom, width, height ->
        // Drawn sharper in whole steps, not on every movement of a pinch.
        val widthPx = (with(LocalDensity.current) { (width - 16.dp).roundToPx() } * ceil(zoom).toInt()).coerceIn(1, MAX_PDF_PAGE_PX)
        LazyColumn(Modifier.width(width * zoom).height(height), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pages) { index ->
                // Each page is drawn while it is on screen and its bitmap freed when it scrolls away, so a long PDF
                // holds only the visible pages in memory.
                var page by remember(opened, index) { mutableStateOf<RenderedPage?>(null) }
                LaunchedEffect(opened, index, widthPx) {
                    val sharper = opened.render(index, widthPx) ?: return@LaunchedEffect
                    // The page drawn before stays until the sharper one shows, so zooming never blanks it.
                    val before = page
                    page = sharper
                    repeat(2) { withFrameNanos {} }
                    before?.bitmap?.recycle()
                }
                DisposableEffect(opened, index) {
                    onDispose {
                        val left = page
                        page = null
                        left?.bitmap?.recycle()
                    }
                }
                val shown = page
                val pageLabel = stringResource(R.string.viewer_page, index + 1)
                // A page is paper: white in light and dark mode (the document itself never follows the app's mode).
                if (shown != null) {
                    val image = remember(shown) { shown.bitmap.asImageBitmap() }
                    Image(
                        image,
                        contentDescription = pageLabel,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).aspectRatio(shown.ratio).background(Color.White).testTag("fileViewer.pdf.page.$index"),
                    )
                } else {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).aspectRatio(PAGE_RATIO_GUESS).background(Color.White))
                }
            }
        }
    }
}

/** One drawn PDF page and its width / height ratio. */
private class RenderedPage(val bitmap: Bitmap, val ratio: Float)

/** A `PdfRenderer` and its file, used one page at a time (the renderer allows one open page). */
private class OpenPdf(private val descriptor: ParcelFileDescriptor, private val renderer: PdfRenderer) {
    private val lock = Mutex()
    private var closed = false

    /** Page [index] drawn [widthPx] wide on white, with its width / height ratio. Null once closed or on a bad page. */
    suspend fun render(index: Int, widthPx: Int): RenderedPage? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (closed) return@withLock null
            runCatching {
                renderer.openPage(index).use { page ->
                    val ratio = page.width.toFloat() / page.height.coerceAtLeast(1)
                    val heightPx = (widthPx / ratio).toInt().coerceIn(1, MAX_PDF_PAGE_PX * 2)
                    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(AndroidColor.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    RenderedPage(bitmap, ratio)
                }
            }.getOrNull()
        }
    }

    /** Closes the renderer once any page being drawn is done (off the main thread). */
    fun close() {
        CoroutineScope(Dispatchers.IO).launch {
            lock.withLock {
                if (closed) return@withLock
                closed = true
                runCatching { renderer.close() }
                runCatching { descriptor.close() }
            }
        }
    }
}

/**
 * iOS: the image `scaledToFit` in a vertical scroll, with padding. Large photos are decoded smaller (sampled). A file
 * whose header looked like an image but that the phone then can't decode shows [failed].
 */
@Composable
internal fun FittedImage(file: File, failed: @Composable () -> Unit) {
    // null: decoding; Result.failure: the phone couldn't decode it.
    val image by produceState<Result<ImageBitmap>?>(null, file) {
        value = withContext(Dispatchers.IO) { decodeSampled(file, MAX_IMAGE_EDGE_PX) }?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("undecodable"))
    }
    val decoded = image
    when {
        decoded == null -> Box(Modifier.fillMaxSize().testTag("fileViewer.image"))
        decoded.isFailure -> failed()
        else -> {
            val scroll = rememberScrollState()
            Zoomed(file, "fileViewer.image", down = { at, by -> scroll.dispatchRawDelta((scroll.value + at) * (by - 1)) }) { zoom, width, height ->
                Column(Modifier.width(width * zoom).height(height).verticalScroll(scroll).padding(16.dp)) {
                    Image(
                        decoded.getOrThrow(), contentDescription = null, contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth().testTag("fileViewer.image.picture"),
                    )
                }
            }
        }
    }
}

/** [file] decoded with its EXIF turn applied, at most [maxEdge] pixels on its long edge. Null when it can't be read. */
internal fun decodeSampled(file: File, maxEdge: Int): ImageBitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        val longest = maxOf(info.size.width, info.size.height)
        var sample = 1
        while (longest / sample > maxEdge) sample *= 2
        decoder.setTargetSampleSize(sample)
    }.asImageBitmap()
}.getOrNull()

/** [FileInspector] on the phone: `PdfRenderer` for PDFs, the image header for images, its own list of file types. */
object AndroidFileInspector : FileInspector {
    override fun pdfPages(file: File): Int? = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { it.pageCount }
        }
    }.getOrNull()

    override fun isImage(file: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    override fun typeOf(extension: String): String? = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)

    override fun extensionOf(mimeType: String): String? = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
}

/**
 * The viewers' own FileProvider (manifest authority `{applicationId}.viewerfiles`), reading only `cache/viewer`
 * (`res/xml/viewer_file_paths.xml`). Its own class, so a later provider in the app can't clash with it.
 */
class ViewerFileProvider : FileProvider(R.xml.viewer_file_paths)

/** Keeps an open viewer's request across a rotation (the file is downloaded again). */
val FileViewerRequestSaver: Saver<FileViewerRequest?, Any> = listSaver(
    save = { request ->
        request?.let {
            listOf(it.ref, it.title, it.noun, it.style.name) + (it.report?.run { listOf(surface, parentId, fileRef, fileName) } ?: emptyList())
        } ?: emptyList()
    },
    restore = { saved ->
        if (saved.size < 4) null else FileViewerRequest(
            saved[0], saved[1], saved[2], ViewerStyle.valueOf(saved[3]),
            report = if (saved.size < 8) null else FileReportTarget(saved[4], saved[5], saved[6], saved[7]),
        )
    },
)

/** The screen's open viewer, if any: null when closed. Survives a rotation. */
@Composable
fun rememberFileViewerRequest(): MutableState<FileViewerRequest?> =
    rememberSaveable(stateSaver = FileViewerRequestSaver) { mutableStateOf(null) }

/** iOS Share (`UIActivityViewController`): the system share sheet with a read-only copy of the shown file. */
fun shareViewerFile(context: Context, file: File, mimeType: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(mimeType)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // No app can take it: nothing happens, as iOS's share sheet with no targets.
    }
}

/** Opens [uri] in the phone's own app for [mimeType], which may read it and nothing else of the app's. */
internal fun openViewerIntent(uri: Uri, mimeType: String): Intent =
    Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

/** Hands a read-only copy of [file] to the phone's own app for it. False: no app on the phone can open it. */
fun openViewerFile(context: Context, file: File, mimeType: String): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file)
    return try {
        context.startActivity(openViewerIntent(uri, mimeType))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

private const val MAX_PDF_PAGE_PX = 2160
private const val MAX_VIEWER_ZOOM = 5f
private const val MAX_IMAGE_EDGE_PX = 2048
private const val PAGE_RATIO_GUESS = 0.707f
