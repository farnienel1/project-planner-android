package us.projectplanner.android.ui.viewer

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The in-app viewers (parity A24) with a fake fetch: iOS `InAppRemoteDocumentViewer`'s "Loading {noun}…" and
 * "Couldn’t open {noun}" with the reason, and `TaskAttachmentViewerSheet`'s "Opening…", failure and Try again. The
 * phone's own PDF renderer and image decoder read real files written here. The rulebook's link answers are tested in
 * `StoredFileFetcherTest` (JVM) and `StoredFileRulesTest` (core:rulebook).
 */
@RunWith(AndroidJUnit4::class)
class FileViewerContentTest {
    /**
     * The v2 rule (`junit4.v2`), not the deprecated v1 one. The v1 rule runs the screen's coroutines
     * (`rememberCoroutineScope`, `produceState`) on an `UnconfinedTestDispatcher`, so after the viewer's real
     * `withContext(Dispatchers.IO)` hops (download inspection, image decode, PDF page render) the rest of the coroutine
     * ran on the IO worker, and the test framework's `ApplyingContinuationInterceptor` then applied snapshot changes
     * from that worker. Compose UI work for this Owner then happened on two threads at once, which is the flaky
     * "Detected multithreaded access to SnapshotStateObserver: previousThreadId=54/58" (17 Dec 2026, PRs #252, #254).
     * The v2 rule queues those coroutines on a `StandardTestDispatcher` that the test clock runs on the main thread, as
     * `AndroidUiDispatcher.Main` does in the app.
     */
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = File(rule.activity.cacheDir, "viewer").apply { mkdirs() }

    private fun png(): File = File(folder, "view-${UUID.randomUUID()}").apply {
        val bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun pdf(pages: Int): File = File(folder, "view-${UUID.randomUUID()}").apply {
        val document = PdfDocument()
        repeat(pages) { index ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(300, 400, index + 1).create())
            page.canvas.drawText("Page ${index + 1}", 40f, 60f, Paint())
            document.finishPage(page)
        }
        outputStream().use { document.writeTo(it) }
        document.close()
    }

    private fun show(request: FileViewerRequest, onClose: () -> Unit = {}, fetch: suspend (String, FetchMode) -> FetchOutcome) {
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { FileViewerController(request, scope, fetch, AndroidFileInspector) }
            FileViewerScreen(controller, onClose)
        }
    }

    private val rams = FileViewerRequest("https://files.test/rams.pdf", "Roof RAMS", "RAMS")
    private val certificate = FileViewerRequest("https://files.test/cert.jpg", "Certificate", "certificate")
    private val photo = FileViewerRequest("https://files.test/a.jpg", "Photo 1", style = ViewerStyle.Attachment)

    @Test fun documentLoadingSaysTheNoun() {
        val never = CompletableDeferred<FetchOutcome>()
        show(rams) { _, _ -> never.await() }
        rule.onNodeWithText("Loading RAMS…").assertIsDisplayed()
        rule.onNodeWithText("Roof RAMS").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.done").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.share").assertDoesNotExist()
    }

    @Test fun aServerRefusalShowsCouldntOpenWithTheStatus() {
        show(rams) { _, _ -> FetchOutcome.HttpStatus(403) }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Couldn’t open RAMS").assertIsDisplayed()
        rule.onNodeWithText("Server returned status 403.").assertIsDisplayed()
        // The document viewer has no Try again (iOS): Done closes it.
        rule.onNodeWithTag("fileViewer.retry").assertDoesNotExist()
    }

    @Test fun anEmptyFileAndAnUnreadableFileSaySo() {
        val empty = File(folder, "view-empty").apply { writeBytes(ByteArray(0)) }
        show(certificate) { _, _ -> FetchOutcome.Fetched(empty, "cert.jpg", "image/jpeg") }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Couldn’t open certificate").assertIsDisplayed()
        rule.onNodeWithText("The certificate file was empty.").assertIsDisplayed()
    }

    @Test fun aWordFileIsUnsupported() {
        val word = File(folder, "view-word").apply { writeBytes("PK\u0003\u0004 not an image".toByteArray()) }
        show(certificate) { _, _ -> FetchOutcome.Fetched(word, "cert.docx", null) }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Unsupported certificate format. Use PDF or an image.").assertIsDisplayed()
    }

    @Test fun aPdfShowsItsPagesAndShare() {
        val file = pdf(2)
        show(rams) { _, _ -> FetchOutcome.Fetched(file, "rams.pdf", "application/pdf") }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.pdf.page.0")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("fileViewer.pdf").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.share").assertIsDisplayed()
    }

    /** A page's own "Download / share": the file goes to the share sheet once, and the viewer closes. */
    @Test fun aFileAskedForToShareIsSharedOnceItIsHere() {
        val file = png()
        val fetched = CompletableDeferred<FetchOutcome>()
        val shared = mutableListOf<Pair<File, String>>()
        var closed = 0
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { FileViewerController(certificate, scope, { _, _ -> fetched.await() }, AndroidFileInspector) }
            FileViewerScreen(controller, { closed++ }, shareAtOnce = true) { _, given, type -> shared += given to type }
        }
        rule.onNodeWithText("Loading certificate…").assertIsDisplayed()
        assertEquals(0, closed)
        fetched.complete(FetchOutcome.Fetched(file, "cert.png", "image/png"))
        rule.waitUntil(5_000) { closed > 0 }
        rule.waitForIdle()
        assertEquals(listOf("image/png"), shared.map { it.second })
        assertEquals(1, closed)
    }

    @Test fun aFileAskedForToShareThatCannotBeReadSaysWhy() {
        var closed = 0
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { FileViewerController(rams, scope, { _, _ -> FetchOutcome.HttpStatus(403) }, AndroidFileInspector) }
            FileViewerScreen(controller, { closed++ }, shareAtOnce = true) { _, _, _ -> error("nothing to share") }
        }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Couldn’t open RAMS").assertIsDisplayed()
        assertEquals(0, closed)
    }

    @Test fun anImageShows() {
        val file = png()
        show(certificate) { _, _ -> FetchOutcome.Fetched(file, "cert.png", "image/png") }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.image")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("fileViewer.share").assertIsDisplayed()
    }

    /** iOS `PDFView` and Quick Look zoom with two fingers, and never below the fitted size. */
    @Test fun twoFingersZoomAPdf() {
        val file = pdf(2)
        show(rams) { _, _ -> FetchOutcome.Fetched(file, "rams.pdf", "application/pdf") }
        twoFingersZoom(within = "fileViewer.pdf", shown = "fileViewer.pdf.page.0")
    }

    @Test fun twoFingersZoomAPhoto() {
        val file = png()
        show(photo) { _, _ -> FetchOutcome.Fetched(file, "a.png", "image/png") }
        twoFingersZoom(within = "fileViewer.image", shown = "fileViewer.image.picture")
    }

    private fun twoFingersZoom(within: String, shown: String) {
        fun width(): Int {
            rule.waitUntil(5_000) { rule.onAllNodes(hasTag(shown)).fetchSemanticsNodes().isNotEmpty() }
            return rule.onNodeWithTag(shown).fetchSemanticsNode().size.width
        }
        val fitted = width()
        rule.onNodeWithTag(within).performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(120f, 0f), center + Offset(40f, 0f), center + Offset(120f, 0f)) }
        assertTrue("$shown is larger", width() > fitted * 2)
        rule.onNodeWithTag(within).performTouchInput { pinch(center - Offset(200f, 0f), center - Offset(20f, 0f), center + Offset(200f, 0f), center + Offset(20f, 0f)) }
        assertEquals("$shown is back to fitted", fitted, width())
    }

    @Test fun aShownFileStaysUsableUnderEachCondition() {
        var shared = 0
        val file = png()
        rule.showUnderEachCondition(content = {
            FileViewerContent(certificate, ViewerPhase.Image(file, "image/png"), onClose = {}, onRetry = {}, onShare = { _, _ -> shared++ })
        }) {
            rule.onNodeWithTag("fileViewer.done").assertUsable()
            rule.onNodeWithTag("fileViewer.share").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, shared)
    }

    @Test fun aFailedAttachmentStaysUsableUnderEachCondition() {
        var retried = 0
        rule.showUnderEachCondition(content = {
            FileViewerContent(photo, ViewerPhase.Failed(ViewerProblem.AttachmentFailed), onClose = {}, onRetry = { retried++ }, onShare = { _, _ -> })
        }) {
            rule.onNodeWithTag("fileViewer.close").assertUsable()
            rule.onNodeWithTag("fileViewer.message").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("fileViewer.retry").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, retried)
    }

    @Test fun theAttachmentViewerFailsThenTriesAgain() {
        var calls = 0
        val file = png()
        show(photo) { _, mode ->
            assertEquals(FetchMode.Attachment, mode)
            calls++
            if (calls == 1) FetchOutcome.Unreachable else FetchOutcome.Fetched(file, "a.png", "image/png")
        }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("This file can't be opened. Check your connection and try again.").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.close").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.retry").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.image")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("fileViewer.retry").assertDoesNotExist()
        assertEquals(2, calls)
    }

    @Test fun attachmentLoadingSaysOpening() {
        val never = CompletableDeferred<FetchOutcome>()
        show(photo) { _, _ -> never.await() }
        rule.onNodeWithText("Opening…").assertIsDisplayed()
    }

    @Test fun noRulesSaysSoWithTryAgain() {
        var calls = 0
        show(rams) { _, _ -> calls++; FetchOutcome.RulesUnavailable }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.rulesUnavailable")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.retry").performClick()
        rule.waitUntil(5_000) { calls == 2 }
    }

    @Test fun doneClosesAndTheFileIsDeleted() {
        val file = png()
        val fetch: suspend (String, FetchMode) -> FetchOutcome = { _, _ -> FetchOutcome.Fetched(file, "cert.png", "image/png") }
        rule.setContent {
            var open by remember { mutableStateOf(true) }
            if (open) {
                val scope = rememberCoroutineScope()
                val controller = remember { FileViewerController(certificate, scope, fetch, AndroidFileInspector) }
                FileViewerScreen(controller, onClose = { open = false })
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.image")).fetchSemanticsNodes().isNotEmpty() }
        val shown = folder.listFiles()!!.single { it.name.startsWith(file.name) }
        rule.onNodeWithTag("fileViewer.done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
        // Leaving the screen deletes the temporary copy (iOS deletes it on close too).
        assertFalse(shown.exists())
    }

    @Test fun anImageThePhoneCannotDecodeSaysSo() {
        // A real PNG cut short four bytes into its pixel data: its header and size read (so it counts as an image),
        // its pixels don't decode. Cut before the pixel data (the old 40 bytes), the API 36 emulator in CI didn't show
        // this message: its size check (BitmapFactory) likely failed too, which makes the file "Unsupported" instead.
        val whole = png().readBytes()
        val pixels = String(whole, Charsets.ISO_8859_1).indexOf("IDAT")
        assertTrue(pixels > 0)
        val cut = File(folder, "view-cut").apply { writeBytes(whole.copyOf(pixels + 4 + 4)) }
        show(certificate) { _, _ -> FetchOutcome.Fetched(cut, "cert.png", "image/png") }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("fileViewer.reason").assertTextEquals("This file could not be opened. Try again.")
        rule.onNodeWithText("This file could not be opened. Try again.").assertIsDisplayed()
    }

    @Test fun anOpenViewerSurvivesARotation() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            var viewing by rememberFileViewerRequest()
            Text(
                viewing?.let { "${it.title}|${it.noun}|${it.style}" } ?: "closed",
                modifier = Modifier.testTag("host").clickable { viewing = photo },
            )
        }
        rule.onNodeWithTag("host").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Photo 1|document|Attachment").assertIsDisplayed()
    }

    private fun hasTag(tag: String) = androidx.compose.ui.test.hasTestTag(tag)
}
