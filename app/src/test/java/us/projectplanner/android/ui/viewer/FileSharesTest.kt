package us.projectplanner.android.ui.viewer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import java.io.File

/**
 * "Download / share" on a stored file (parity A54), as iOS `HSRemoteFileCache` and the share sheet. The fetch is faked (its
 * rulebook answers are tested in `StoredFileFetcherTest`), and so are `fileNameSafeText` and `fileNameWithin` (`DocumentTextRulesTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FileSharesTest {
    @get:Rule val temp = TemporaryFolder()

    private val roof = FileShareRequest(FileViewerRequest("https://files.test/rams", "Roof RAMS", "RAMS"), "Roof/works.pdf")

    private fun download(bytes: String = "%PDF-1.4", name: String = "a.pdf", type: String? = "application/pdf", server: String? = null) =
        FetchOutcome.Fetched(File(temp.root, "view-1").apply { writeText(bytes) }, name, type, server)

    private fun TestScope.shares(
        safeName: suspend (String) -> String? = { it.replace('/', '-') }, within: suspend (String, Int) -> String? = { name, _ -> name },
        fetch: suspend (String, FetchMode) -> FetchOutcome,
    ) = FileShares(this, fetch, safeName, within, { temp.root }, { 1_798_104_600_999 }, StandardTestDispatcher(testScheduler)) { PHONE_TYPES[it] }

    private fun FileShares.failure() = ((state.value as FileShare.Waiting).phase as ViewerPhase.Failed).problem

    @Test fun theFileGoesOutUnderItsOwnName() = runTest {
        val asked = mutableListOf<Pair<String, FetchMode>>()
        val shares = shares { ref, mode -> asked += ref to mode; download() }
        shares.start(roof)
        assertEquals(FileShare.Waiting(roof, ViewerPhase.Loading), shares.state.value)
        advanceUntilIdle()
        val ready = shares.state.value as FileShare.Ready
        assertEquals("Roof-works-1798104600.pdf", ready.file.name)
        assertEquals("application/pdf", ready.mimeType)
        assertEquals("%PDF-1.4", ready.file.readText())
        assertTrue("in a folder of its own", ready.file.parentFile!!.name.startsWith("share-"))
        assertFalse("the download itself is not left behind", File(temp.root, "view-1").exists())
        assertEquals(listOf("https://files.test/rams" to FetchMode.Document), asked)
        shares.done()
        assertNull(shares.state.value)
        assertTrue("kept for the app it was given to", ready.file.exists())
    }

    /** The viewer can't show a Word file; the iPhone shares it all the same. */
    @Test fun aFileTheViewerCannotShowIsSharedToo() = runTest {
        val shares = shares { _, _ -> download("PK old Word", "b.doc", null) }
        shares.start(roof.copy(name = "Method.docx"))
        advanceUntilIdle()
        assertEquals("the link's extension first, as the iPhone", listOf("Method-1798104600.doc", "application/msword"), (shares.state.value as FileShare.Ready).let { listOf(it.file.name, it.mimeType) })
        val unknown = shares { _, _ -> download("?", "", null) }
        unknown.start(roof.copy(name = "notes.xyz"))
        advanceUntilIdle()
        assertEquals(listOf("notes-1798104600.xyz", "application/octet-stream"), (unknown.state.value as FileShare.Ready).let { listOf(it.file.name, it.mimeType) })
    }

    /**
     * The rulebook reads only a Word file's container ("zip", "ole"): shared as that, no Word app is offered. So its name's
     * ending comes first, then what the file server said, then those first bytes.
     */
    @Test fun aWordFileIsSharedAsWordNotAsAZip() = runTest {
        val cases = listOf(
            Triple(download("PK new Word", "b.docx", "application/zip", "application/zip"), "Method", WORD),
            Triple(download("old Word", "b.DOC", "application/x-ole-storage", "application/octet-stream"), "Method", "application/msword"),
            Triple(download("PK new Word", "b", "application/zip", null), "Method.docx", WORD),
            Triple(download("PK new Word", "b", "application/zip", WORD), "Method", WORD),
            Triple(download("PK", "b", "application/zip", "application/octet-stream"), "Method", "application/zip"),
            // The ".pdf" the iPhone's name gives a file without an ending says nothing about its kind.
            Triple(download("a photo", "b", "image/png", null), "Method", "image/png"),
        )
        for ((outcome, name, type) in cases) {
            val shares = shares { _, _ -> outcome.also { it.file.writeText("bytes") } }
            shares.start(roof.copy(name = name))
            advanceUntilIdle()
            assertEquals("${outcome.name} $name", type, (shares.state.value as FileShare.Ready).mimeType)
        }
    }

    @Test fun aFileThatCannotBeFetchedSaysWhy() = runTest {
        val outcomes = mapOf(
            FetchOutcome.CannotOpen to ViewerProblem.CannotOpen, FetchOutcome.Unreachable to ViewerProblem.Unreachable,
            FetchOutcome.HttpStatus(403) to ViewerProblem.ServerStatus(403), download(bytes = "") to ViewerProblem.Empty,
        )
        for ((outcome, problem) in outcomes) {
            val shares = shares { _, _ -> outcome }
            shares.start(roof)
            advanceUntilIdle()
            assertEquals(problem, shares.failure())
        }
        assertEquals("nothing is kept", emptyList<String>(), temp.root.list()!!.toList())
    }

    @Test fun withoutTheRulebooksNameNothingIsSharedAndItCanBeTriedAgain() = runTest {
        var safe: String? = null
        var short: String? = "Roof"
        val shares = shares({ safe }, { _, _ -> short }) { _, _ -> download() }
        shares.start(roof)
        advanceUntilIdle()
        assertEquals(FileShare.Waiting(roof, ViewerPhase.RulesUnavailable), shares.state.value)
        assertEquals(emptyList<String>(), temp.root.list()!!.toList())
        safe = "Roof.pdf"
        short = null
        shares.start(roof)
        advanceUntilIdle()
        assertEquals("nor without its shorter name", FileShare.Waiting(roof, ViewerPhase.RulesUnavailable), shares.state.value)
        assertEquals(emptyList<String>(), temp.root.list()!!.toList())
        short = "Roof"
        shares.start(roof)
        advanceUntilIdle()
        assertEquals("Roof.pdf", (shares.state.value as FileShare.Ready).file.name)
    }

    @Test fun oneAtATimeAndClosingStopsIt() = runTest {
        val gate = CompletableDeferred<Unit>()
        var fetched = 0
        val shares = shares({ gate.await(); it }) { _, _ -> fetched++; download() }
        shares.start(roof)
        shares.start(roof.copy(name = "second press.pdf"))
        advanceUntilIdle()
        assertEquals(1, fetched)
        assertEquals(FileShare.Waiting(roof, ViewerPhase.Loading), shares.state.value)
        shares.done()
        advanceUntilIdle()
        assertNull(shares.state.value)
        assertEquals("the download is deleted", emptyList<String>(), temp.root.list()!!.toList())
    }

    /** iOS `HSRemoteFileCache.download`: `{name}-{seconds}.{extension}`; what a very long one becomes is the rulebook's (`fileNameWithin`, 1.201.0). */
    @Test fun theNameIsTheIPhones() = runTest {
        suspend fun name(name: String, link: String) = FileShares.fileName(name, link, 1_000) { long, max -> if (long.length <= max) long else "$max of ${long.length}" }
        assertEquals("Roof v1.2-1.pdf", name("Roof v1.2.pdf", "a.pdf"))
        assertEquals("the record's own, when the link has none", "Roof-1.docx", name("Roof.docx", "a"))
        assertEquals("PDF, when neither has one", "Roof-1.pdf", name("Roof", ""))
        assertEquals("a point inside a name is not an extension", "Mr. Smith-1.pdf", name("Mr. Smith", ""))
        assertEquals("document-1.pdf", name(".pdf", ""))
        assertEquals("60 of 300-1.pdf", name("é".repeat(300) + ".pdf", ""))
        assertNull(FileShares.fileName("Roof.pdf", "a.pdf", 1_000) { _, _ -> null })
    }

    private companion object {
        const val WORD = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        val PHONE_TYPES = mapOf("doc" to "application/msword", "docx" to WORD, "pdf" to "application/pdf")
    }
}
