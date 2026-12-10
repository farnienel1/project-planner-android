package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File
import java.io.IOException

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

    private fun fetcher(engine: RulebookEngine, links: FileLinks, downloader: Downloader) =
        StoredFileFetcher(engine, links, downloader, { File(temp.root, "viewer") })

    @Test fun aLinkTheRulebookAcceptsIsDownloadedAsIs() = runTest {
        val url = refs.getValue("tokened")
        val links = FakeLinks(emptyMap())
        val downloads = FakeDownloader(mapOf(url to (200 to pdf)))
        val outcome = fetcher(engine(), links, downloads).fetch(url, FetchMode.Document)
        outcome as FetchOutcome.Fetched
        assertEquals("u1_1765000000000.pdf", outcome.name)
        assertEquals("application/pdf", outcome.mimeType)
        assertTrue(outcome.file.readBytes().contentEquals(pdf))
        assertEquals(File(temp.root, "viewer"), outcome.file.parentFile)
        assertEquals(listOf(url), downloads.asked)
        assertTrue(links.asked.isEmpty())
    }

    @Test fun aRefusedLinkToAStorageObjectAsksStorageForAFreshLink() = runTest {
        // A Firebase link without its token answers 403; the rulebook names its object, so Storage gives a fresh link.
        val stale = refs.getValue("tokenless")
        val fresh = refs.getValue("fresh")
        val links = FakeLinks(mapOf("organizations/org1/healthSafety/job1/other/coshh.pdf" to fresh))
        val downloads = FakeDownloader(mapOf(stale to (403 to ByteArray(0)), fresh to (200 to pdf)))
        val outcome = fetcher(engine(), links, downloads).fetch(stale, FetchMode.Document)
        assertTrue(outcome is FetchOutcome.Fetched)
        assertEquals(listOf(stale, fresh), downloads.asked)
        assertEquals(listOf("organizations/org1/healthSafety/job1/other/coshh.pdf"), links.asked)
        // The failed download left nothing behind; only the shown file is in the folder.
        assertEquals(1, File(temp.root, "viewer").listFiles()!!.size)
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

    @Test fun nameIsTheDecodedLastPart() {
        assertEquals("u1_1765000000000.pdf", StoredFileFetcher.nameOf(refs.getValue("tokened")))
        assertEquals("site-plan.png", StoredFileFetcher.nameOf(refs.getValue("plain")))
        assertEquals("", StoredFileFetcher.nameOf("https://example.com"))
    }
}
