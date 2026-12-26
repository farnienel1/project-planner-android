package us.projectplanner.android.ui.viewer

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.data.FileReportForm
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.filereport.LocalFileReports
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
        rule.onNodeWithTag("fileViewer.share").assertDoesNotExist()
    }

    @Test fun aWordFileIsUnsupported() {
        val word = File(folder, "view-word").apply { writeBytes("PK\u0003\u0004 not an image".toByteArray()) }
        show(certificate) { _, _ -> FetchOutcome.Fetched(word, "cert.docx", null) }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Unsupported certificate format. Use PDF or an image.").assertIsDisplayed()
        // iOS's document viewer shows no other kind either, and leaves its Share button up.
        rule.onNodeWithTag("fileViewer.share").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.otherApp").assertDoesNotExist()
    }

    private val plan = FileViewerRequest("https://files.test/plan.docx", "Plan", style = ViewerStyle.Attachment)
    private val wordType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private fun word(): File = File(folder, "view-${UUID.randomUUID()}").apply { writeBytes("PK\u0003\u0004 not an image".toByteArray()) }

    /** iOS Quick Look shows a Word attachment; Android hands it to the phone's own app for it. */
    @Test fun aWordAttachmentOpensInAnotherAppOnceAndAgainWithOpen() {
        val tester = StateRestorationTester(rule)
        val opened = mutableListOf<Pair<String, String>>()
        val fetch: suspend (String, FetchMode) -> FetchOutcome = { _, _ -> FetchOutcome.Fetched(word(), "plan.docx", null, wordType) }
        tester.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { FileViewerController(plan, scope, fetch, AndroidFileInspector) }
            FileViewerScreen(controller, onClose = {}, openElsewhere = { _, file, type -> opened += file.extension to type; file.exists() })
        }
        rule.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(listOf("docx" to wordType), opened)
        rule.onNodeWithText("This file opens in another app on your phone.").assertIsDisplayed()
        // A rotation fetches the file again, and doesn't send the person to the other app again.
        tester.emulateSavedInstanceStateRestore()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.otherApp.open")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        assertEquals(1, opened.size)
        rule.onNodeWithTag("fileViewer.otherApp.open").performClick()
        rule.waitForIdle()
        assertEquals(2, opened.size)
    }

    @Test fun whenNoAppCanOpenItThePageSaysSoWithShareAndNothingIsLeftBehind() {
        val file = word()
        val fetch: suspend (String, FetchMode) -> FetchOutcome = { _, _ -> FetchOutcome.Fetched(file, "plan.docx", null, wordType) }
        rule.setContent {
            var open by remember { mutableStateOf(true) }
            if (open) {
                val scope = rememberCoroutineScope()
                val controller = remember { FileViewerController(plan, scope, fetch, AndroidFileInspector) }
                FileViewerScreen(controller, onClose = { open = false }, openElsewhere = { _, _, _ -> false })
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.otherApp.share")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("No app on this phone can open this file. Share it to save it or send it on.").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.otherApp.open").assertDoesNotExist()
        val shown = folder.listFiles()!!.single { it.name.startsWith(file.name) }
        rule.onNodeWithTag("fileViewer.close").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
        assertFalse(shown.exists())
    }

    /** A Word document that came while the app was away: the phone's app for it would open over the lock. */
    @Test fun aFileForAnotherAppOpensOnceAfterTheUnlock() {
        val file = word()
        var opened = 0
        var covering by mutableStateOf(true)
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering) {
                FileViewerContent(plan, ViewerPhase.OtherApp(file, wordType), onClose = {}, onRetry = {}, onShare = { _, _ -> }, onOpen = { _, _ -> ++opened > 0 })
            }
        }
        rule.waitForIdle()
        assertEquals("not over the lock", 0, opened)
        for (unlock in 1..2) {
            rule.runOnIdle { covering = false }
            rule.waitForIdle()
            assertEquals("once, not after every unlock", 1, opened)
            rule.runOnIdle { covering = true }
        }
    }

    @Test fun aFileForAnotherAppStaysUsableUnderEachCondition() {
        val file = word()
        var opened = 0
        var shared = 0
        rule.showUnderEachCondition(content = {
            // It opens by itself the first time; the second time, from Open, no app takes it.
            FileViewerContent(plan, ViewerPhase.OtherApp(file, wordType), onClose = {}, onRetry = {}, onShare = { _, _ -> shared++ }, onOpen = { _, _ -> ++opened % 2 == 1 })
        }) {
            rule.onNodeWithTag("fileViewer.close").assertUsable()
            rule.onNodeWithTag("fileViewer.message").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("fileViewer.otherApp.open").assertUsable().performClick()
            rule.waitForIdle()
            rule.onNodeWithTag("fileViewer.message").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("fileViewer.otherApp.share").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size * 2, opened)
        assertEquals(PhoneCondition.entries.size, shared)
    }

    @Test fun theOtherAppMayReadTheFileAndNothingMore() {
        val file = File(folder, "view-${UUID.randomUUID()}.docx").apply { writeText("PK") }
        val asked = mutableListOf<Intent>()
        val phone = object : ContextWrapper(rule.activity) {
            override fun startActivity(intent: Intent) {
                asked += intent
            }
        }
        assertTrue(openViewerFile(phone, file, wordType))
        val intent = asked.single()
        assertEquals(Intent.ACTION_VIEW to wordType, intent.action to intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val uri = intent.data!!
        assertEquals("${rule.activity.packageName}.viewerfiles", uri.authority)
        assertEquals("PK", rule.activity.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
        file.delete()
    }

    @Test fun noAppForTheFileIsNoCrash() {
        val file = File(folder, "view-${UUID.randomUUID()}.docx").apply { writeText("PK") }
        val phone = object : ContextWrapper(rule.activity) {
            override fun startActivity(intent: Intent): Unit = throw ActivityNotFoundException()
        }
        assertFalse(openViewerFile(phone, file, wordType))
        file.delete()
    }

    @Test fun aPdfShowsItsPagesAndShare() {
        val file = pdf(2)
        show(rams) { _, _ -> FetchOutcome.Fetched(file, "rams.pdf", "application/pdf") }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.pdf.page.0")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("fileViewer.pdf").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.share").assertIsDisplayed()
    }

    /** The viewer is a window of its own, so it has its own cover under the app lock, and comes back at the page being read. */
    @Test fun aPdfIsCoveredUnderTheLockAndKeepsItsPage() {
        val file = pdf(2)
        var covering by mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering) {
                FileViewerContent(rams, ViewerPhase.Pdf(file, 2), onClose = {}, onRetry = {}, onShare = { _, _ -> })
            }
        }
        fun top(page: Int): Float {
            rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.pdf.page.$page")).fetchSemanticsNodes().isNotEmpty() }
            return rule.onNodeWithTag("fileViewer.pdf.page.$page").fetchSemanticsNode().positionInRoot.y
        }
        top(0)
        val before = top(1)
        rule.onNodeWithTag("fileViewer.pdf").performTouchInput { swipeUp() }
        val reading = top(1)
        assertTrue("page two came up: $before, $reading", reading < before)
        rule.runOnIdle { covering = true }
        rule.onNodeWithTag("appLock.mainWindowCover").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
        rule.onNodeWithTag("fileViewer.pdf.page.1").assertDoesNotExist()
        rule.runOnIdle { covering = false }
        rule.onNodeWithTag("appLock.mainWindowCover").assertDoesNotExist()
        rule.onNodeWithTag("fileViewer").assertIsDisplayed()
        assertEquals("still where it was read", reading, top(1), 0.5f)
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

    /** Known issue #980: fails without the fix, a photo made larger was back at its fitted size once the phone was turned. */
    @Test fun aTurnedPhoneKeepsTheZoom() {
        val file = png()
        val tester = StateRestorationTester(rule)
        tester.setContent { FittedImage(file, failed = {}) }
        fun width(): Int {
            rule.waitUntil(5_000) { rule.onAllNodes(hasTag("fileViewer.image.picture")).fetchSemanticsNodes().isNotEmpty() }
            return rule.onNodeWithTag("fileViewer.image.picture").fetchSemanticsNode().size.width
        }
        val fitted = width()
        rule.onNodeWithTag("fileViewer.image").performTouchInput { pinch(center - Offset(40f, 0f), center - Offset(120f, 0f), center + Offset(40f, 0f), center + Offset(120f, 0f)) }
        val larger = width()
        assertTrue("larger: $fitted, $larger", larger > fitted)
        tester.emulateSavedInstanceStateRestore()
        assertEquals(larger, width())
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
        rule.onNodeWithTag("fileViewer.failed.detail").assertTextEquals("This file could not be opened. Try again.")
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

    // MARK: the "…" of iOS's enlarged site audit photo (SiteAuditView.swift:2310)

    private val auditPhoto = photo.copy(title = "", report = FileReportTarget("site_audit", "a1", "gs://bucket/crack.jpg", ""))

    /** The rulebook's label for the link (null: it offers none); the sheet itself is `FileReportContentTest`'s. */
    private class Label(private val label: String?) : FileReports {
        override val online = MutableStateFlow(true)
        override suspend fun linkLabel(target: FileReportTarget, people: FileReportPeople?): String? = label
        override suspend fun form(): FileReportForm? = null
        override suspend fun sendGate(online: Boolean): ActionGate = ActionGate.Enabled
        override suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome = error("not sent here")
    }

    private val reportLabel = "Report a problem with this file"

    @Test fun anAuditPhotosMenuReportsItWhateverTheFileDoes() {
        val file = png()
        var phase by mutableStateOf<ViewerPhase>(ViewerPhase.Loading)
        val reported = mutableListOf<FileReportTarget>()
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides Label(reportLabel)) {
                FileViewerContent(auditPhoto, phase, onClose = {}, onRetry = {}, onShare = { _, _ -> }, onReport = { reported += it })
            }
        }
        val phases = listOf(ViewerPhase.Loading, ViewerPhase.Image(file, "image/png"), ViewerPhase.Failed(ViewerProblem.AttachmentFailed), ViewerPhase.RulesUnavailable)
        for (next in phases) {
            rule.runOnIdle { phase = next }
            rule.onNodeWithTag("fileViewer.more").performClick()
            rule.onNodeWithText(reportLabel).assertIsDisplayed()
            rule.onNodeWithTag("fileViewer.more.report").performClick()
            rule.onNodeWithText(reportLabel).assertDoesNotExist()
        }
        assertEquals(List(phases.size) { auditPhoto.report }, reported)
    }

    @Test fun thereIsNoMenuWithoutTheRulebooksLabelOrOnOtherFiles() {
        var request by mutableStateOf(auditPhoto)
        var label by mutableStateOf<String?>(null)
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides remember(label) { Label(label) }) {
                FileViewerContent(request, ViewerPhase.Loading, onClose = {}, onRetry = {}, onShare = { _, _ -> })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("fileViewer.more").assertDoesNotExist()
        rule.runOnIdle { label = reportLabel }
        rule.onNodeWithTag("fileViewer.more").assertIsDisplayed()
        rule.runOnIdle { request = photo }
        rule.waitForIdle()
        rule.onNodeWithTag("fileViewer.more").assertDoesNotExist()
    }

    @Test fun anAuditPhotosButtonsStayUsableUnderEachCondition() {
        val file = png()
        rule.showUnderEachCondition(content = {
            CompositionLocalProvider(LocalFileReports provides remember { Label(reportLabel) }) {
                FileViewerContent(auditPhoto, ViewerPhase.Image(file, "image/png"), onClose = {}, onRetry = {}, onShare = { _, _ -> })
            }
        }) {
            rule.onNodeWithTag("fileViewer.close").assertUsable()
            rule.onNodeWithTag("fileViewer.share").assertUsable()
            rule.onNodeWithTag("fileViewer.more").assertUsable().performClick()
            rule.onNodeWithTag("fileViewer.more.report").assertIsDisplayed().performClick()
        }
    }

    @Test fun anOpenAuditPhotoKeepsItsMenuAfterARotation() {
        val tester = StateRestorationTester(rule)
        val seen = mutableListOf<FileViewerRequest?>()
        tester.setContent {
            var viewing by rememberFileViewerRequest()
            Text("host", modifier = Modifier.testTag("host").clickable { if (viewing == null) viewing = auditPhoto else seen += viewing })
        }
        rule.onNodeWithTag("host").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("host").performClick()
        rule.waitForIdle()
        assertEquals(listOf<FileViewerRequest?>(auditPhoto), seen)
    }

    private fun hasTag(tag: String) = androidx.compose.ui.test.hasTestTag(tag)
}
