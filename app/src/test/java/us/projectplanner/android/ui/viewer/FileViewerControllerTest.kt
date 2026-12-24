package us.projectplanner.android.ui.viewer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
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
    private val zipBytes = "PK\u0003\u0004".toByteArray()
    private val oleBytes = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private class Inspector(var pages: Int? = 2, var image: Boolean = true) : FileInspector {
        override fun pdfPages(file: File): Int? = pages
        override fun isImage(file: File): Boolean = image
        override fun typeOf(extension: String): String? = mapOf("docx" to WORD, "doc" to OLD_WORD)[extension]
        override fun extensionOf(mimeType: String): String? = mapOf("text/plain" to "txt", WORD to "docx")[mimeType]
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
        val failed = c.phase.value as ViewerPhase.Failed
        assertEquals(ViewerProblem.UnreadablePdf, failed.problem)
        // iOS keeps Share up: the file came, it just can't be shown here.
        assertEquals("application/pdf", failed.mimeType)
        assertTrue(failed.file!!.name.endsWith(".pdf"))
    }

    @Test fun anImageShowsWithItsType() = runTest {
        val c = controller(document) { _, _ -> FetchOutcome.Fetched(file("view-3", pngBytes), "plan.png", "image/png") }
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
            val failed = c.phase.value as ViewerPhase.Failed
            assertEquals(problem, failed.problem)
            // Share stays for a file that came and can't be shown, never for one that is empty or didn't come (iOS).
            assertEquals(problem == ViewerProblem.Unsupported, failed.file != null)
        }
    }

    @Test fun aWordDocumentCanBeSharedThoughNotShown() = runTest {
        val c = controller(document, Inspector(image = false)) { _, _ -> FetchOutcome.Fetched(file("view-d", zipBytes), "rams.docx", "application/zip", "application/zip") }
        c.load()
        advanceUntilIdle()
        val failed = c.phase.value as ViewerPhase.Failed
        assertEquals(ViewerProblem.Unsupported, failed.problem)
        assertEquals(WORD, failed.mimeType)
        assertEquals("view-d.docx", failed.file!!.name)
        c.close()
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    /** iOS Quick Look shows any kind of attachment: one the app can't draw is for the phone's own app, named and typed for it. */
    @Test fun anotherKindOfAttachmentIsForThePhonesOwnApp() = runTest {
        val cases = listOf(
            // A Word file's first bytes read "zip" (new) or "ole" (old) in the rulebook: its name's ending says which app opens it.
            Triple(FetchOutcome.Fetched(file("view-w", zipBytes), "plan.docx", "application/zip", "application/zip"), WORD, "view-w.docx"),
            Triple(FetchOutcome.Fetched(file("view-q", oleBytes), "plan.doc", "application/x-ole-storage", "application/octet-stream"), OLD_WORD, "view-q.doc"),
            // No ending in the link, or one the phone does not know: what the file server said it is, not "zip".
            Triple(FetchOutcome.Fetched(file("view-s", zipBytes), "plan", "application/zip", WORD), WORD, "view-s.docx"),
            Triple(FetchOutcome.Fetched(file("view-k", zipBytes), "plan.v2", "application/zip", WORD), WORD, "view-k.v2"),
            // The server's "some file" says nothing: the first bytes do.
            Triple(FetchOutcome.Fetched(file("view-z", zipBytes), "plan", "application/zip", "application/octet-stream"), "application/zip", "view-z"),
            Triple(FetchOutcome.Fetched(file("view-n", "hours".toByteArray()), "notes", null, "text/plain"), "text/plain", "view-n.txt"),
            // An image the rulebook knows by its first bytes and this phone can't draw.
            Triple(FetchOutcome.Fetched(file("view-h", byteArrayOf(1, 2)), "photo.heic", "image/heic", "image/heic"), "image/heic", "view-h.heic"),
            // Nothing known about it.
            Triple(FetchOutcome.Fetched(file("view-u", byteArrayOf(1, 2)), "notes", null), "application/octet-stream", "view-u"),
        )
        for ((fetched, type, name) in cases) {
            val c = controller(attachment, Inspector(image = false)) { _, _ -> fetched }
            c.load()
            advanceUntilIdle()
            val other = c.phase.value as ViewerPhase.OtherApp
            assertEquals(type, other.mimeType)
            assertEquals(name, other.file.name)
            assertTrue(other.file.exists())
            // No app took it: nothing is left behind.
            c.close()
            assertFalse(name, other.file.exists())
        }
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun aLockedPdfAttachmentIsForThePhonesOwnPdfApp() = runTest {
        val c = controller(attachment, Inspector(pages = null)) { _, _ -> FetchOutcome.Fetched(file("view-l", pdfBytes), "locked.pdf", "application/pdf") }
        c.load()
        advanceUntilIdle()
        val other = c.phase.value as ViewerPhase.OtherApp
        assertEquals("application/pdf" to "view-l.pdf", other.mimeType to other.file.name)
    }

    @Test fun aFileAnotherAppOpenedIsKeptOnClose() = runTest {
        val c = controller(attachment, Inspector(image = false)) { _, _ -> FetchOutcome.Fetched(file("view-o", zipBytes), "plan.docx", null) }
        c.load()
        advanceUntilIdle()
        val opened = (c.phase.value as ViewerPhase.OtherApp).file
        c.shared()
        c.close()
        // The other app may still be reading it; the fetcher's one-hour sweep removes it.
        assertTrue(opened.exists())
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
        // A fetch that finishes even though the viewer was closed meanwhile (a download that ignored the cancel).
        val c = controller(document) { _, _ -> withContext(NonCancellable) { gate.await() }; FetchOutcome.Fetched(downloaded, "a.pdf", null) }
        c.load()
        advanceUntilIdle()
        c.close()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ViewerPhase.Loading, c.phase.value)
        assertFalse(downloaded.exists())
        assertTrue(temp.root.listFiles()!!.isEmpty())
        c.load() // a closed viewer never loads again
        advanceUntilIdle()
        assertEquals(ViewerPhase.Loading, c.phase.value)
    }

    @Test fun closingWhileTheFileIsBeingReadLeavesNothing() = runTest {
        // Close lands after the fetch returned, while the PDF is being checked (and renamed).
        lateinit var c: FileViewerController
        val inspector = object : FileInspector {
            override fun pdfPages(file: File): Int? {
                c.close()
                return 3
            }
            override fun isImage(file: File) = false
        }
        c = controller(document, inspector) { _, _ -> FetchOutcome.Fetched(file("view-7", pdfBytes), "a.pdf", null) }
        c.load()
        advanceUntilIdle()
        assertEquals(ViewerPhase.Loading, c.phase.value)
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun tryAgainWhileTheFileIsBeingReadLeavesOnlyTheNewFile() = runTest {
        lateinit var c: FileViewerController
        var first = true
        val inspector = object : FileInspector {
            override fun pdfPages(file: File): Int? {
                if (first) { first = false; c.load() }
                return 1
            }
            override fun isImage(file: File) = false
        }
        var n = 0
        c = controller(document, inspector) { _, _ -> FetchOutcome.Fetched(file("view-t${n++}", pdfBytes), "a.pdf", null) }
        c.load()
        advanceUntilIdle()
        val shown = (c.phase.value as ViewerPhase.Pdf).file
        assertEquals(listOf(shown.name), temp.root.listFiles()!!.map { it.name })
    }

    @Test fun aSharedFileIsKeptOnClose() = runTest {
        val c = controller(document) { _, _ -> FetchOutcome.Fetched(file("view-8", pdfBytes), "a.pdf", null) }
        c.load()
        advanceUntilIdle()
        val shown = (c.phase.value as ViewerPhase.Pdf).file
        c.shared()
        c.close()
        // Left for the other app; the fetcher's one-hour sweep removes it.
        assertTrue(shown.exists())
    }

    @Test fun pdfAndImageFilesAreReadAsTheIphoneReadsThem() {
        assertTrue(ViewerFiles.looksLikePdf("rams.PDF", ByteArray(0)))
        assertTrue(ViewerFiles.looksLikePdf("", pdfBytes))
        assertFalse(ViewerFiles.looksLikePdf("plan.png", pngBytes))
        // Share's type is the rulebook's `detectUploadContentType` answer (given by the fetcher), else generic.
        assertEquals("image/png", ViewerFiles.shareType("image/png", pdf = false))
        assertEquals("image/*", ViewerFiles.shareType(null, pdf = false))
        assertEquals("image/*", ViewerFiles.shareType("application/zip", pdf = false))
        assertEquals("application/pdf", ViewerFiles.shareType(null, pdf = true))
        assertEquals("jpg", ViewerFiles.imageExtension("cert"))
        assertEquals("heic", ViewerFiles.imageExtension("IMG_1.HEIC"))
    }

    private companion object {
        const val WORD = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        const val OLD_WORD = "application/msword"
    }
}
