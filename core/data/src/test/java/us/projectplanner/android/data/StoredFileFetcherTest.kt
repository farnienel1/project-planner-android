package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * The viewers' fetcher (parity A24) against canned rulebook answers. `stored-file-canned.json` was produced by running
 * the packed `canonical-business.js` with node: each entry of `calls` is a function (`safeExternalUrl`,
 * `fileReportStoragePath`, `storedFileKind`), the exact arguments Android must pass and the rulebook's answer. The fake
 * engine answers only a call whose arguments match exactly. Nothing here decides which link is safe: the tests check
 * that the fetcher does what the answers say (a link the rulebook refuses is never downloaded; Storage is asked only for
 * an object the rulebook names). The real engine is tested on the emulator (`StoredFileRulesTest`).
 */
class StoredFileFetcherTest {
    @get:Rule val temp = TemporaryFolder()

    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/stored-file-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        val asked = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    /** Storage's fresh links by path, or a thrown error. */
    private class FakeLinks(private val links: Map<String, String>, private val error: Exception? = null) : FileLinks {
        val asked = mutableListOf<String>()
        override suspend fun downloadUrl(path: String): String {
            asked += path
            error?.let { throw it }
            return links[path] ?: throw IllegalStateException("object not found")
        }
    }

    /** Answers by URL: a status (with bytes for 2xx), or no connection. */
    private class FakeDownloader(private val answers: Map<String, Pair<Int, ByteArray>>, private val offline: Boolean = false) : Downloader {
        val asked = mutableListOf<String>()
        override suspend fun download(url: String, into: File): DownloadAnswer {
            asked += url
            if (offline) throw IOException("offline")
            val (status, bytes) = answers[url] ?: (404 to ByteArray(0))
            if (status in 200..299) into.writeBytes(bytes)
            return DownloadAnswer(status, if (url.contains(".png")) "image/png" else "application/pdf")
        }
    }

    private val pdf = "%PDF-1.7\n".toByteArray()

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent)

    private fun fetcher(engine: RulebookEngine, links: FileLinks, downloader: Downloader, timeoutMs: Long = StoredFileFetcher.DOWNLOAD_TIMEOUT_MS, now: () -> Long = System::currentTimeMillis) =
        StoredFileFetcher(engine, links, downloader, { File(temp.root, "viewer") }, now, timeoutMs)

    @Test fun aLinkTheRulebookAcceptsIsDownloadedAsIs() = runTest {
        val url = refs.getValue("tokened")
        val links = FakeLinks(emptyMap())
        val downloads = FakeDownloader(mapOf(url to (200 to pdf)))
        val outcome = fetcher(engine(), links, downloads).fetch(url, FetchMode.Document)
        outcome as FetchOutcome.Fetched
        assertEquals("u1_1765000000000.pdf", outcome.name)
        // The type comes from the file's first bytes, as the rulebook's `detectUploadContentType` reads them.
        assertEquals("application/pdf", outcome.contentType)
        assertEquals("application/pdf", outcome.serverType)
        assertTrue(outcome.file.readBytes().contentEquals(pdf))
        assertEquals(File(temp.root, "viewer"), outcome.file.parentFile)
        assertEquals(listOf(url), downloads.asked)
        assertTrue(links.asked.isEmpty())
    }

    /** A Firebase link saved without its token opens, as on iOS and web: Storage gives the member a fresh link (#64 (1)). */
    @Test fun aLinkTheServerRefusesOpensThroughStorage() = runTest {
        val stale = refs.getValue("tokenless")
        val path = "organizations/org1/healthSafety/job1/other/coshh.pdf"
        for (refusal in listOf(401, 403)) {
            val links = FakeLinks(mapOf(path to refs.getValue("fresh")))
            val downloads = FakeDownloader(mapOf(stale to (refusal to ByteArray(0)), refs.getValue("fresh") to (200 to pdf)))
            val outcome = fetcher(engine(), links, downloads).fetch(stale, FetchMode.Document) as FetchOutcome.Fetched
            assertEquals("coshh.pdf", outcome.name)
            assertTrue(outcome.file.readBytes().contentEquals(pdf))
            // The link first, as the rulebook accepts it; Storage only once the server has refused it.
            assertEquals(listOf(stale, refs.getValue("fresh")), downloads.asked)
            assertEquals(listOf(path), links.asked)
            assertEquals(listOf(outcome.file), File(temp.root, "viewer").listFiles()!!.toList())
            outcome.file.delete()
        }
    }

    @Test fun aRefusedLinkKeepsTheServersAnswerWhenStorageHasNothingForThisPerson() = runTest {
        // No access, or no such object: Storage throws. A link that names no object of ours is never asked for.
        val stale = refs.getValue("tokenless")
        val noAccess = FakeLinks(emptyMap())
        assertEquals(
            FetchOutcome.HttpStatus(403),
            fetcher(engine(), noAccess, FakeDownloader(mapOf(stale to (403 to ByteArray(0))))).fetch(stale, FetchMode.Document),
        )
        assertEquals(listOf("organizations/org1/healthSafety/job1/other/coshh.pdf"), noAccess.asked)
        val elsewhere = refs.getValue("plain")
        val links = FakeLinks(emptyMap())
        assertEquals(
            FetchOutcome.HttpStatus(403),
            fetcher(engine(), links, FakeDownloader(mapOf(elsewhere to (403 to ByteArray(0))))).fetch(elsewhere, FetchMode.Document),
        )
        assertTrue(links.asked.isEmpty())
        assertTrue(File(temp.root, "viewer").listFiles()!!.isEmpty())
    }

    @Test fun onlyARefusalAsksStorage() = runTest {
        // A missing file (404) or a server fault is what it says, even for a link that names one of our objects.
        val stale = refs.getValue("tokenless")
        for (status in listOf(404, 500)) {
            val links = FakeLinks(mapOf("organizations/org1/healthSafety/job1/other/coshh.pdf" to refs.getValue("fresh")))
            val downloads = FakeDownloader(mapOf(stale to (status to ByteArray(0))))
            assertEquals(FetchOutcome.HttpStatus(status), fetcher(engine(), links, downloads).fetch(stale, FetchMode.Document))
            assertTrue(links.asked.isEmpty())
        }
    }

    @Test fun aRefusedLinkWithNoRulebookAnswerOrNoConnectionSaysThat() = runTest {
        val stale = refs.getValue("tokenless")
        val refused = mapOf(stale to (403 to ByteArray(0)))
        for (silent in listOf("fileReportStoragePath", "storedFileKind")) {
            val f = fetcher(engine(setOf(silent)), FakeLinks(emptyMap()), FakeDownloader(refused))
            assertEquals(silent, FetchOutcome.RulesUnavailable, f.fetch(stale, FetchMode.Document))
        }
        val f = fetcher(engine(), FakeLinks(emptyMap(), FileLinkUnreachable()), FakeDownloader(refused))
        assertEquals(FetchOutcome.Unreachable, f.fetch(stale, FetchMode.Document))
    }

    @Test fun aGsLinkOrABarePathOpensThroughStorage() = runTest {
        val links = FakeLinks(
            mapOf(
                "organizations/org1/healthSafety/job1/rams/old.pdf" to refs.getValue("freshGs"),
                "organizations/org1/operatives/op1/qualifications/q1/certificates/cert.jpg" to refs.getValue("freshCert"),
            ),
        )
        val downloads = FakeDownloader(mapOf(refs.getValue("freshGs") to (200 to pdf), refs.getValue("freshCert") to (200 to byteArrayOf(1, 2, 3))))
        val f = fetcher(engine(), links, downloads)
        assertTrue(f.fetch(refs.getValue("gs"), FetchMode.Document) is FetchOutcome.Fetched)
        val cert = f.fetch(refs.getValue("bare"), FetchMode.Document)
        assertEquals("cert.jpg", (cert as FetchOutcome.Fetched).name)
        // Bytes the rulebook doesn't recognise: no type (Share then says "image/*").
        assertEquals(null, cert.contentType)
        // What the file server said is kept beside it, for the app that is asked to open it.
        assertEquals("application/pdf", cert.serverType)
        assertEquals(listOf(refs.getValue("freshGs"), refs.getValue("freshCert")), downloads.asked)
    }

    @Test fun whatTheRulebookRefusesIsNeverDownloaded() = runTest {
        val links = FakeLinks(emptyMap())
        val downloads = FakeDownloader(emptyMap())
        val f = fetcher(engine(), links, downloads)
        for (name in listOf("http", "file", "name")) {
            assertEquals(name, FetchOutcome.CannotOpen, f.fetch(refs.getValue(name), FetchMode.Document))
        }
        // "rams.pdf" is a path no rule allows (`storedFileKind` null): Storage isn't asked.
        assertTrue(downloads.asked.isEmpty())
        assertTrue(links.asked.isEmpty())
    }

    @Test fun theAttachmentViewerOpensOnlyAcceptedLinksNeverStorage() = runTest {
        val links = FakeLinks(mapOf("organizations/org1/healthSafety/job1/other/coshh.pdf" to refs.getValue("fresh")))
        val stale = refs.getValue("tokenless")
        val downloads = FakeDownloader(mapOf(stale to (403 to ByteArray(0)), refs.getValue("plain") to (200 to byteArrayOf(9))))
        val f = fetcher(engine(), links, downloads)
        assertEquals(FetchOutcome.HttpStatus(403), f.fetch(stale, FetchMode.Attachment))
        assertEquals(FetchOutcome.CannotOpen, f.fetch(refs.getValue("gs"), FetchMode.Attachment))
        assertTrue(f.fetch(refs.getValue("plain"), FetchMode.Attachment) is FetchOutcome.Fetched)
        assertTrue(links.asked.isEmpty())
    }

    @Test fun aServerRefusalWithNoStorageObjectIsTheStatus() = runTest {
        val url = refs.getValue("plain")
        val outcome = fetcher(engine(), FakeLinks(emptyMap()), FakeDownloader(mapOf(url to (404 to ByteArray(0))))).fetch(url, FetchMode.Document)
        assertEquals(FetchOutcome.HttpStatus(404), outcome)
        assertTrue(File(temp.root, "viewer").listFiles()!!.isEmpty())
    }

    @Test fun noConnectionIsUnreachable() = runTest {
        val f = fetcher(engine(), FakeLinks(emptyMap(), FileLinkUnreachable()), FakeDownloader(emptyMap(), offline = true))
        assertEquals(FetchOutcome.Unreachable, f.fetch(refs.getValue("plain"), FetchMode.Document))
        assertEquals(FetchOutcome.Unreachable, f.fetch(refs.getValue("gs"), FetchMode.Document))
    }

    @Test fun storageRefusingTheObjectCannotOpen() = runTest {
        val f = fetcher(engine(), FakeLinks(emptyMap()), FakeDownloader(emptyMap()))
        assertEquals(FetchOutcome.CannotOpen, f.fetch(refs.getValue("gs"), FetchMode.Document))
    }

    @Test fun noRulebookAnswerIsRulesUnavailableAndNothingIsFetched() = runTest {
        for (silent in listOf("safeExternalUrl", "fileReportStoragePath", "storedFileKind")) {
            val downloads = FakeDownloader(mapOf(refs.getValue("tokened") to (200 to pdf)))
            val links = FakeLinks(mapOf("organizations/org1/healthSafety/job1/rams/old.pdf" to refs.getValue("freshGs")))
            val f = fetcher(engine(setOf(silent)), links, downloads)
            val ref = if (silent == "safeExternalUrl") refs.getValue("tokened") else refs.getValue("gs")
            assertEquals(silent, FetchOutcome.RulesUnavailable, f.fetch(ref, FetchMode.Document))
            assertTrue(silent, downloads.asked.isEmpty())
            assertTrue(silent, links.asked.isEmpty())
        }
    }

    @Test fun rowsShowViewOnlyForWhatTheRulebookLetsOpen() = runTest {
        val e = engine()
        val order = listOf("tokened", "gs", "bare", "plain", "http", "file", "name")
        val input = order.map { refs.getValue(it) } + listOf(null, "")
        val safe = input.map { ref -> if (ref == refs.getValue("tokened") || ref == refs.getValue("plain")) ref else null }
        val open = e.openableStoredFileRefs(input, safe)!!
        assertEquals(
            listOf(refs.getValue("tokened"), refs.getValue("gs"), refs.getValue("bare"), refs.getValue("plain"), null, null, null, null, null),
            open,
        )
        assertEquals(null, engine(setOf("storedFileKind")).openableStoredFileRefs(listOf(refs.getValue("gs")), listOf(null)))
    }

    /** Deadlines ask `safeExternalUrl` only for the rows that have a file; each answer goes back to its own row. */
    @Test fun onlyPresentReferencesAreAskedAndAnswersKeepTheirRows() = runTest {
        val e = engine()
        val input = listOf(refs.getValue("tokened"), null, refs.getValue("http"), null, refs.getValue("plain"))
        assertEquals(listOf(refs.getValue("tokened"), null, null, null, refs.getValue("plain")), e.safeExternalUrlsOfPresent(input))
        assertEquals(listOf("safeExternalUrl", "safeExternalUrl", "safeExternalUrl"), e.asked)
        // No file anywhere: nothing is asked, every row stays without a link.
        val none = engine()
        assertEquals(listOf(null, null), none.safeExternalUrlsOfPresent(listOf(null, null)))
        assertTrue(none.asked.isEmpty())
        // All or nothing: no answer for one reference is no answer for the list.
        assertEquals(null, engine(setOf("safeExternalUrl")).safeExternalUrlsOfPresent(input))
    }

    @Test fun answersThatDoNotMatchThePresentReferencesAreNoAnswerForTheList() {
        val input = listOf("a", null, "b")
        assertEquals(listOf("A", null, null), placeAnswersOfPresent(input, listOf("A", null)))
        // One answer short, or one too many: the rows can't be matched, so nothing is shown rather than a shifted list.
        assertEquals(null, placeAnswersOfPresent(input, listOf("A")))
        assertEquals(null, placeAnswersOfPresent(input, listOf("A", "B", "C")))
        assertEquals(listOf(null, null), placeAnswersOfPresent(listOf(null, null), emptyList()))
    }

    @Test fun noAnswerForTheFilesTypeIsRulesUnavailableAndTheFileIsDeleted() = runTest {
        val url = refs.getValue("tokened")
        val f = fetcher(engine(setOf("detectUploadContentType")), FakeLinks(emptyMap()), FakeDownloader(mapOf(url to (200 to pdf))))
        assertEquals(FetchOutcome.RulesUnavailable, f.fetch(url, FetchMode.Document))
        assertTrue(File(temp.root, "viewer").listFiles()!!.isEmpty())
    }

    /** Writes a few bytes, then waits (a slow server) until cancelled. */
    private class SlowDownloader : Downloader {
        override suspend fun download(url: String, into: File): DownloadAnswer {
            into.writeBytes(byteArrayOf(1, 2, 3))
            delay(10 * 60_000L)
            return DownloadAnswer(200, null)
        }
    }

    @Test fun theTimeLimitStopsADownloadAndDeletesThePart() = runTest {
        val f = fetcher(engine(), FakeLinks(emptyMap()), SlowDownloader(), timeoutMs = 5_000)
        assertEquals(FetchOutcome.Unreachable, f.fetch(refs.getValue("plain"), FetchMode.Document))
        assertTrue(File(temp.root, "viewer").listFiles()!!.isEmpty())
    }

    @Test fun closingTheViewerStopsADownloadAndDeletesThePart() = runTest {
        val f = fetcher(engine(), FakeLinks(emptyMap()), SlowDownloader())
        val job = launch { f.fetch(refs.getValue("plain"), FetchMode.Document) }
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, File(temp.root, "viewer").listFiles()!!.size)
        job.cancel()
        job.join()
        assertTrue(File(temp.root, "viewer").listFiles()!!.isEmpty())
    }

    @Test fun cancelledWhileTheTypeIsReadDeletesTheFile() = runTest {
        val url = refs.getValue("tokened")
        val canned = engine()
        // The rulebook is still reading the file's type when the caller goes away.
        val slowType = object : RulebookEngine by canned {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
                if (function == "detectUploadContentType") awaitCancellation() else canned.call(function, args, memo)
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
                if (calls.any { it.function == "detectUploadContentType" }) awaitCancellation() else canned.batch(calls)
        }
        val f = fetcher(slowType, FakeLinks(emptyMap()), FakeDownloader(mapOf(url to (200 to pdf))))
        val job = launch { f.fetch(url, FetchMode.Document) }
        runCurrent()
        assertEquals(1, File(temp.root, "viewer").listFiles()!!.size)
        job.cancel()
        job.join()
        assertTrue(File(temp.root, "viewer").listFiles()!!.isEmpty())
    }

    @Test fun theCopyStopsOnCancelMidStream() = runBlocking {
        // A slow stream (one byte every 20 ms, real time): the copy stops at the cancel, not at the stream's end.
        var reads = 0
        val slow = object : InputStream() {
            override fun read(): Int = read(ByteArray(1), 0, 1)
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                Thread.sleep(20)
                reads++
                b[off] = 7
                return 1
            }
        }
        val out = ByteArrayOutputStream()
        val copied = withTimeoutOrNull(300) { withContext(Dispatchers.IO) { slow.copyToCancellable(out) } }
        assertEquals(null, copied)
        val stoppedAt = reads
        Thread.sleep(100)
        assertEquals(stoppedAt, reads)
        assertTrue(reads in 1..40)
    }

    @Test fun theSweepRemovesOnlyFilesOlderThanAnHour() {
        val dir = File(temp.root, "viewer").apply { mkdirs() }
        val old = File(dir, "view-old").apply { writeText("x"); setLastModified(1_000_000L) }
        val fresh = File(dir, "view-new").apply { writeText("x"); setLastModified(1_000_000L + 3_000_000L) }
        // A compliance zip's own folder goes with what is in it.
        val zipFolder = File(dir, "compliance-z").apply { mkdirs() }
        File(zipFolder, "a.zip").writeText("x")
        zipFolder.setLastModified(1_000_000L)
        fetcher(engine(), FakeLinks(emptyMap()), FakeDownloader(emptyMap()), now = { 1_000_000L + 3_700_000L }).sweepStale()
        assertFalse(old.exists())
        assertFalse(zipFolder.exists())
        assertTrue(fresh.exists())
    }

    @Test fun nameIsTheDecodedLastPart() {
        assertEquals("u1_1765000000000.pdf", StoredFileFetcher.nameOf(refs.getValue("tokened")))
        assertEquals("site-plan.png", StoredFileFetcher.nameOf(refs.getValue("plain")))
        assertEquals("", StoredFileFetcher.nameOf("https://example.com"))
    }
}
