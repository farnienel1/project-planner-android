package us.projectplanner.android.ui.viewer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import java.io.File

/**
 * The viewers' state (parity A24), as iOS `InAppRemoteDocumentViewer.loadDocument` and `TaskAttachmentViewerSheet.load`
 * turn a download into what the screen shows. The fetch is faked (its rulebook answers are tested in
 * `StoredFileFetcherTest`), and so is the phone's PDF and image reading ([FileInspector]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FileViewerControllerTest {
    @get:Rule val temp = TemporaryFolder()

    private val pdfBytes = "%PDF-1.4\n".toByteArray()
    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private class Inspector(var pages: Int? = 2, var image: Boolean = true) : FileInspector {
        override fun pdfPages(file: File): Int? = pages
        override fun isImage(file: File): Boolean = image
    }

    private fun file(name: String, bytes: ByteArray) = File(temp.root, name).apply { writeBytes(bytes) }

    private fun TestScope.controller(
        request: FileViewerRequest,
        inspector: FileInspector = Inspector(),
        fetch: suspend (String, FetchMode) -> FetchOutcome,
    ): FileViewerController {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return FileViewerController(request, this, fetch, inspector, dispatcher)
    }

    private val document = FileViewerRequest("https://files.test/rams", "Roof RAMS", "RAMS")
    private val attachment = FileViewerRequest("https://files.test/a.jpg", "Photo 1", style = ViewerStyle.Attachment)

    @Test fun aPdfShowsItsPages() = runTest {
        val modes = mutableListOf<FetchMode>()
        val c = controller(document) { _, mode -> modes += mode; FetchOutcome.Fetched(file("view-1", pdfBytes), "rams", "application/pdf") }
        assertEquals(ViewerPhase.Loading, c.phase.value)
        c.load()
        advanceUntilIdle()
        val shown = c.phase.value as ViewerPhase.Pdf
        assertEquals(2, shown.pages)
        // Recognised by its first bytes (no ".pdf" in the link), renamed so a shared copy opens elsewhere.
        assertTrue(shown.file.name.endsWith(".pdf"))
        assertEquals(listOf(FetchMode.Document), modes)
    }

    @Test fun aPdfThePhoneCannotReadSaysSo() = runTest {
        val c = controller(document, Inspector(pages = null)) { _, _ -> FetchOutcome.Fetched(file("view-2", pdfBytes), "x.pdf", null) }
        c.load()
        advanceUntilIdle()
        assertEquals(ViewerPhase.Failed(ViewerProblem.UnreadablePdf), c.phase.value)
    }

    @Test fun anImageShowsWithItsType() = runTest {
        val c = controller(document) { _, _ -> FetchOutcome.Fetched(file("view-3", pngBytes), "plan.png", null) }
        c.load()
        advanceUntilIdle()
        val shown = c.phase.value as ViewerPhase.Image
        assertEquals("image/png", shown.mimeType)
        assertTrue(shown.file.name.endsWith(".png"))
    }

    @Test fun documentFailuresKeepTheirReasons() = runTest {
        val cases = listOf(
            FetchOutcome.HttpStatus(403) to ViewerProblem.ServerStatus(403),
            FetchOutcome.CannotOpen to ViewerProblem.CannotOpen,
            FetchOutcome.Unreachable to ViewerProblem.Unreachable,
            FetchOutcome.Fetched(file("empty", ByteArray(0)), "a.pdf", null) to ViewerProblem.Empty,
            FetchOutcome.Fetched(file("word", "PK\u0003\u0004".toByteArray()), "a.docx", null) to ViewerProblem.Unsupported,
        )
        for ((outcome, problem) in cases) {
            val c = controller(document, Inspector(image = false)) { _, _ -> outcome }
            c.load()
            advanceUntilIdle()
            assertEquals(ViewerPhase.Failed(problem), c.phase.value)
        }
    }

    @Test fun theAttachmentViewerHasOneFailureAndTryAgain() = runTest {
        var calls = 0
        val c = controller(attachment) { _, mode ->
            assertEquals(FetchMode.Attachment, mode)
            calls++
            if (calls == 1) FetchOutcome.HttpStatus(404) else FetchOutcome.Fetched(file("view-4", pngBytes), "a.jpg", "image/jpeg")
        }
        c.load()
        advanceUntilIdle()
        assertEquals(ViewerPhase.Failed(ViewerProblem.AttachmentFailed), c.phase.value)
        c.load() // Try again
        assertEquals(ViewerPhase.Loading, c.phase.value)
        advanceUntilIdle()
        assertEquals("image/jpeg", (c.phase.value as ViewerPhase.Image).mimeType)
        assertEquals(2, calls)
    }

    @Test fun noRulesIsItsOwnStateInBothStyles() = runTest {
        for (request in listOf(document, attachment)) {
            val c = controller(request) { _, _ -> FetchOutcome.RulesUnavailable }
            c.load()
            advanceUntilIdle()
            assertEquals(ViewerPhase.RulesUnavailable, c.phase.value)
        }
    }

    @Test fun closingDeletesTheTemporaryFile() = runTest {
        val downloaded = file("view-5", pdfBytes)
        val c = controller(document) { _, _ -> FetchOutcome.Fetched(downloaded, "a.pdf", null) }
        c.load()
        advanceUntilIdle()
        val shown = (c.phase.value as ViewerPhase.Pdf).file
        assertTrue(shown.exists())
        c.close()
        assertFalse(shown.exists())
    }

    @Test fun tryAgainDeletesTheFileBefore() = runTest {
        var n = 0
        val c = controller(document) { _, _ -> FetchOutcome.Fetched(file("view-r${n++}", pdfBytes), "a.pdf", null) }
        c.load()
        advanceUntilIdle()
        val first = (c.phase.value as ViewerPhase.Pdf).file
        c.load()
        assertFalse(first.exists())
        advanceUntilIdle()
        assertTrue((c.phase.value as ViewerPhase.Pdf).file.exists())
    }

    @Test fun closingCancelsTheLoad() = runTest {
        val gate = CompletableDeferred<Unit>()
        val downloaded = file("view-6", pdfBytes)
        val c = controller(document) { _, _ -> gate.await(); FetchOutcome.Fetched(downloaded, "a.pdf", null) }
        c.load()
        advanceUntilIdle()
        c.close()
        gate.complete(Unit)
        advanceUntilIdle()
        // The load was cancelled with the viewer; the file it would have shown is not kept and nothing is shown.
        assertEquals(ViewerPhase.Loading, c.phase.value)
        c.load()
        advanceUntilIdle()
        assertEquals(ViewerPhase.Loading, c.phase.value)
    }

    @Test fun pdfAndImageFilesAreReadAsTheIphoneReadsThem() {
        assertTrue(ViewerFiles.looksLikePdf("rams.PDF", ByteArray(0)))
        assertTrue(ViewerFiles.looksLikePdf("", pdfBytes))
        assertFalse(ViewerFiles.looksLikePdf("plan.png", pngBytes))
        assertEquals("image/webp", ViewerFiles.imageMimeType("a.webp", null))
        assertEquals("image/png", ViewerFiles.imageMimeType("a", "image/png"))
        assertEquals("image/jpeg", ViewerFiles.imageMimeType("a", "application/octet-stream"))
        assertEquals("jpg", ViewerFiles.imageExtension("cert"))
        assertEquals("heic", ViewerFiles.imageExtension("IMG_1.HEIC"))
    }
}
