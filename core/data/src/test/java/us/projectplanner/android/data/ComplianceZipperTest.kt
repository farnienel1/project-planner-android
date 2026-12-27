package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipFile

/**
 * Download zip (parity A47) against hand-canned rulebook answers: online only, the rulebook's names, limits and file
 * name, each link opened only through `safeExternalUrl`, the parts deleted, nothing left behind when it stops. The real
 * answers: `OrgComplianceWriteRulesTest` (emulator).
 */
class ComplianceZipperTest {
    private val root: File = Files.createTempDirectory("zip-test").toFile().apply { deleteOnExit() }
    private val work = File(root, "work")
    private val share = File(root, "viewer")

    /** Each object's bytes by path; a path missing here is refused by Storage. */
    private val objects = mutableMapOf<String, ByteArray>()
    private var unsafe = false
    private var offlineLink = false

    private fun answers(availability: String): Map<String, (JsonArray) -> JsonElement> = mapOf(
        "offlineAvailability" to { _ -> JsonPrimitive(availability) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "orgComplianceZipFileName" to { a -> JsonPrimitive("Insurance-and-accreditations-${a[0].jsonPrimitive.content}.zip") },
        "ORG_COMPLIANCE_ZIP_MAX_DOCUMENTS" to { _ -> JsonPrimitive(3) },
        "ORG_COMPLIANCE_ZIP_MAX_BYTES" to { _ -> JsonPrimitive(10) },
        "ORG_COMPLIANCE_ZIP_TOO_LARGE_MESSAGE" to { _ -> JsonPrimitive("These documents are too large for one zip (200 MB). Choose fewer.") },
        "orgComplianceZipEntryNames" to { a ->
            val seen = mutableSetOf<String>()
            JsonArray(
                (a[0] as JsonArray).map { row ->
                    val name = row.jsonObject["fileName"]!!.jsonPrimitive.content
                    JsonPrimitive(if (seen.add(name)) name else name.replace(".", " (2)."))
                },
            )
        },
        "safeExternalUrl" to { a -> if (unsafe) JsonNull else a[0] },
    )

    private fun zipper(online: Boolean = true, availability: String = "onlineOnly", engine: CannedEngine = CannedEngine(answers(availability))) = ComplianceZipper(
        engine,
        links = FileLinks { path -> if (offlineLink) throw FileLinkUnreachable() else "https://files.test/$path" },
        downloader = Downloader { url, into ->
            val bytes = objects[url.removePrefix("https://files.test/")] ?: return@Downloader DownloadAnswer(403, null)
            into.writeBytes(bytes)
            DownloadAnswer(200, "application/pdf")
        },
        gate = OfflineGate(engine),
        online = MutableStateFlow(online),
        workFolder = { work },
        shareFolder = { share },
        io = Dispatchers.Unconfined,
    )

    private fun item(name: String, title: String = name, path: String = "organizations/org1/compliance/$name") = ComplianceZipItem(path, name, title)

    @Test
    fun theZipHoldsEveryTickedFileUnderTheRulebooksNamesAndThePartsAreGone() = runTest {
        objects["organizations/org1/compliance/a.pdf"] = "AAAA".toByteArray()
        objects["organizations/org1/compliance/b"] = "BBB".toByteArray()
        val outcome = zipper().zip(listOf(item("a.pdf"), item("b", "b", "organizations/org1/compliance/b").copy(fileName = "a.pdf")), "2026-12-11")
        outcome as ComplianceZipOutcome.Ready
        assertEquals("Insurance-and-accreditations-2026-12-11.zip", outcome.file.name)
        assertEquals(share, outcome.file.parentFile.parentFile)
        assertTrue(outcome.file.parentFile.name.startsWith("compliance-"))
        ZipFile(outcome.file).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(listOf("a.pdf", "a (2).pdf"), entries.map { it.name })
            assertEquals("AAAA", zip.getInputStream(entries[0]).readBytes().decodeToString())
            assertEquals("BBB", zip.getInputStream(entries[1]).readBytes().decodeToString())
        }
        assertTrue(work.listFiles().isNullOrEmpty())
    }

    @Test
    fun aSecondZipOfTheSameDayDoesNotOverwriteTheFirst() = runTest {
        objects["organizations/org1/compliance/a.pdf"] = "A".toByteArray()
        val first = zipper().zip(listOf(item("a.pdf")), "2026-12-11") as ComplianceZipOutcome.Ready
        val second = zipper().zip(listOf(item("a.pdf")), "2026-12-11") as ComplianceZipOutcome.Ready
        assertTrue(first.file != second.file)
        assertTrue(first.file.exists() && second.file.exists())
    }

    @Test
    fun offlineItIsTheRulebooksWordsAndNothingIsDownloaded() = runTest {
        objects["organizations/org1/compliance/a.pdf"] = "A".toByteArray()
        assertEquals(ComplianceZipOutcome.Offline("Connect to the internet to change this"), zipper(online = false).zip(listOf(item("a.pdf")), "2026-12-11"))
        assertFalse(share.exists())
    }

    @Test
    fun moreThanTheRulebooksLimitIsRefusedBeforeAnyDownload() = runTest {
        assertEquals(ComplianceZipOutcome.TooMany(3), zipper().zip(List(4) { item("f$it.pdf") }, "2026-12-11"))
        assertFalse(work.exists())
    }

    @Test
    fun overTheRulebooksSizeStopsWithItsWordsAndKeepsNothing() = runTest {
        objects["organizations/org1/compliance/a.pdf"] = ByteArray(6)
        objects["organizations/org1/compliance/b.pdf"] = ByteArray(6)
        assertEquals(
            ComplianceZipOutcome.TooLarge("These documents are too large for one zip (200 MB). Choose fewer."),
            zipper().zip(listOf(item("a.pdf"), item("b.pdf")), "2026-12-11"),
        )
        assertTrue(work.listFiles().isNullOrEmpty())
        assertTrue(share.listFiles().isNullOrEmpty())
    }

    @Test
    fun aFileThatCannotBeDownloadedIsNamed() = runTest {
        objects["organizations/org1/compliance/a.pdf"] = "A".toByteArray()
        assertEquals(ComplianceZipOutcome.NotDownloaded("PL 2026"), zipper().zip(listOf(item("a.pdf"), item("gone.pdf", "PL 2026")), "2026-12-11"))
        offlineLink = true
        assertEquals(ComplianceZipOutcome.NotDownloaded("a.pdf"), zipper().zip(listOf(item("a.pdf")), "2026-12-11"))
        assertTrue(work.listFiles().isNullOrEmpty())
    }

    @Test
    fun aLinkTheRulebookRefusesIsNeverDownloaded() = runTest {
        objects["organizations/org1/compliance/a.pdf"] = "A".toByteArray()
        unsafe = true
        assertEquals(ComplianceZipOutcome.CannotOpen("PL"), zipper().zip(listOf(item("a.pdf", "PL")), "2026-12-11"))
    }

    @Test
    fun noAnswerIsRulesUnavailable() = runTest {
        objects["organizations/org1/compliance/a.pdf"] = "A".toByteArray()
        val noNames = CannedEngine(answers("onlineOnly") - "orgComplianceZipEntryNames")
        assertEquals(ComplianceZipOutcome.RulesUnavailable, zipper(engine = noNames).zip(listOf(item("a.pdf")), "2026-12-11"))
        val noLimit = CannedEngine(answers("onlineOnly") - "ORG_COMPLIANCE_ZIP_MAX_BYTES")
        assertEquals(ComplianceZipOutcome.RulesUnavailable, zipper(engine = noLimit).zip(listOf(item("a.pdf")), "2026-12-11"))
    }

    /** The phone's own words ("… (Not a directory)") are for developers: the page says its own sentence. */
    @Test
    fun aZipThatCannotBeWrittenSaysNothingOfThePhonesOwn() = runTest {
        objects["organizations/org1/compliance/a.pdf"] = "A".toByteArray()
        root.mkdirs()
        share.writeText("a file where the folder should be")
        assertEquals(ComplianceZipOutcome.Failed(null), zipper().zip(listOf(item("a.pdf")), "2026-12-11"))
        assertTrue(work.listFiles().isNullOrEmpty())
    }

    @Test
    fun aDownloaderErrorIsNotDownloaded() = runTest {
        val engine = CannedEngine(answers("onlineOnly"))
        val failing = ComplianceZipper(
            engine, { "https://files.test/x" }, { _, _ -> throw IOException("reset") }, OfflineGate(engine), MutableStateFlow(true),
            { work }, { share }, io = Dispatchers.Unconfined,
        )
        assertEquals(ComplianceZipOutcome.NotDownloaded("a.pdf"), failing.zip(listOf(item("a.pdf")), "2026-12-11"))
    }

    private fun zipperOver(downloader: Downloader): ComplianceZipper {
        val engine = CannedEngine(answers("onlineOnly"))
        return ComplianceZipper(engine, { "https://files.test/x" }, downloader, OfflineGate(engine), MutableStateFlow(true), { work }, { share }, io = Dispatchers.Unconfined)
    }

    /** Known issue #1547: a file that takes longer than a minute is waited for while more of it arrives. */
    @Test
    fun aBigFileOnAWeakSignalIsWaitedFor() = runTest {
        val weak = zipperOver { _, into ->
            repeat(10) {
                delay(20_000)
                into.appendBytes(byteArrayOf(1))
            }
            DownloadAnswer(200, null)
        }
        assertTrue(weak.zip(listOf(item("a.pdf")), "2026-12-11") is ComplianceZipOutcome.Ready)
    }

    @Test
    fun aDownloadThatStandsStillIsNotDownloaded() = runTest {
        val stalls = zipperOver { _, into ->
            into.writeBytes(byteArrayOf(1))
            delay(60 * 60_000L)
            DownloadAnswer(200, null)
        }
        assertEquals(ComplianceZipOutcome.NotDownloaded("a.pdf"), stalls.zip(listOf(item("a.pdf")), "2026-12-11"))
        assertTrue(work.listFiles().isNullOrEmpty())
        assertTrue("it did not wait the hour", testScheduler.currentTime < 5 * 60_000L)
    }
}
