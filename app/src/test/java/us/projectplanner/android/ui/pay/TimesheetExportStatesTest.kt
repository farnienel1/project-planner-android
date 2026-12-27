package us.projectplanner.android.ui.pay

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.UnfinishedExports
import us.projectplanner.android.ui.files.storableFileName
import us.projectplanner.android.ui.pay.claims.claimReportFileName

/** What User timesheets shows of an export, account by account, and what of it stays on the phone. */
class TimesheetExportStatesTest {
    private class Unfinished : UnfinishedExports {
        val held = mutableMapOf<String, List<String>>()
        override fun start(owner: String, names: List<String>) { held[owner] = names }
        override fun end(owner: String) { held.remove(owner) }
        override fun names(owner: String) = held[owner]
        override fun clear() = held.clear()
    }

    private val unfinished = Unfinished()
    private val states = TimesheetExportStates(unfinished) { "interrupted: ${it.joinToString()}" }
    private fun shown(owner: String) = states.all.value[owner] ?: TimesheetExportUi()
    private val exporting = TimesheetExportUi(exporting = true)

    @Test fun aPressDuringAnotherAccountsRunIsAnswered() {
        assertTrue(states.begin("ada/org1", exporting) { "HELD" })
        assertFalse(states.begin("bob/org1", exporting) { "HELD" })
        assertEquals(TimesheetExportUi(message = "HELD", failed = true), shown("bob/org1"))
        // The run that is going is untouched, and its own second press changes nothing: "Sending timesheets…" is on that page.
        assertEquals(exporting, shown("ada/org1"))
        assertFalse(states.begin("ada/org1", TimesheetExportUi(downloading = "x")) { "HELD" })
        assertEquals(exporting, shown("ada/org1"))
        states.changeIfIdle("ada/org1") { TimesheetExportUi() }
        assertEquals(exporting, shown("ada/org1"))
        // It ends on the page of the one who started it, and the other can go.
        states.end("ada/org1", TimesheetExportUi(message = "2 exported"))
        assertEquals("HELD", shown("bob/org1").message)
        assertTrue(states.begin("bob/org1", exporting) { "HELD" })
        assertEquals("2 exported", shown("ada/org1").message)
    }

    @Test fun anInterruptedExportIsToldUntilItIsDismissedOrAnotherRuns() {
        unfinished.start("ada/org1", listOf("Luke", "Ann"))
        states.tellInterrupted("bob/org1")
        assertEquals(TimesheetExportUi(), shown("bob/org1"))
        val told = TimesheetExportUi(message = "interrupted: Luke, Ann", failed = true, unfinished = true)
        repeat(2) {
            states.tellInterrupted("ada/org1")
            assertEquals(told, shown("ada/org1"))
        }
        states.dismiss("ada/org1")
        assertEquals(TimesheetExportUi(), shown("ada/org1"))
        assertNull(unfinished.names("ada/org1"))

        // Never while a run is going: its own entry is no interruption. Once it has ended, its outcome stays.
        assertTrue(states.begin("ada/org1", exporting) { "HELD" })
        unfinished.start("ada/org1", listOf("Luke"))
        states.tellInterrupted("ada/org1")
        assertEquals(exporting, shown("ada/org1"))
        unfinished.end("ada/org1")
        states.end("ada/org1", TimesheetExportUi(message = "1 exported"))
        states.tellInterrupted("ada/org1")
        assertEquals("1 exported", shown("ada/org1").message)
    }

    @Test fun onlyOldPdfsAreSweptAndSigningOutTakesEverything() = runTest {
        val cache = Files.createTempDirectory("export-files").toFile()
        val now = 1_000_000_000_000L
        val shared = TimesheetExportFiles.writeOrNull(cache, "Luke.pdf", byteArrayOf(1))!!.parentFile!!
        val folders = listOf(shared, TimesheetExportFiles.uploads(cache).apply { mkdirs() })
        val old = folders.map { File(it, "old.pdf").apply { writeText("x"); setLastModified(now - 11 * 60_000) } }
        val new = folders.map { File(it, "new.pdf").apply { writeText("x"); setLastModified(now - 9 * 60_000) } }
        TimesheetExportFiles.clean(cache, now)
        assertFalse(old.any { it.exists() })
        assertTrue(new.all { it.exists() })

        unfinished.start("ada/org1", listOf("Luke"))
        val uid = MutableStateFlow<String?>("ada")
        val job = launch { TimesheetExportFiles.clearWhenSignedOut(uid, cache, unfinished) }
        testScheduler.runCurrent()
        assertTrue(new.all { it.exists() })
        uid.value = null
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (folders.any { it.exists() } || unfinished.held.isNotEmpty()) { testScheduler.runCurrent(); delay(5) } } }
        job.cancel()
        cache.deleteRecursively()
    }

    /** The name of a week's PDF has the person's and the company's in it: too long for the phone, it was not kept and nothing was shared. */
    @Test fun aVeryLongNameIsCutAndStaysAPdf() {
        val cache = Files.createTempDirectory("export-long").toFile()
        fun kept(name: String) = TimesheetExportFiles.writeOrNull(cache, name, byteArrayOf(1, 2))!!.name
        // The date stays, so a person's second PDF never takes the place of the first.
        for (made in listOf("1791187620", "1791187680")) assertEquals("Timesheet-" + "É".repeat(115) + "-$made.pdf", kept("Timesheet-" + "É".repeat(150) + "-$made.pdf"))
        for (run in listOf("16.09.2026", "23.09.2026")) {
            assertEquals("É".repeat(110) + " timesheet for payme $run.pdf", kept("É".repeat(110) + " timesheet for payment run date $run.pdf"))
        }
        assertEquals("no date to keep", "É".repeat(125) + ".pdf", kept("É".repeat(150) + ".pdf"))
        assertEquals("no two dots before the ending", "a".repeat(249) + ".pdf", storableFileName("a".repeat(249) + "..." + "b".repeat(9) + ".pdf"))
        assertEquals("never half a letter", "a" + "\uD83D\uDE00".repeat(62) + ".pdf", storableFileName("a" + "\uD83D\uDE00".repeat(80) + ".pdf"))
        assertEquals("Site no. 4", storableFileName("Site no. 4"))
        val claim = claimReportFileName(JsonObject(mapOf("userName" to JsonPrimitive("Ann ".repeat(90)), "rangeStart" to JsonPrimitive("2026-12-01"), "rangeEnd" to JsonPrimitive("2026-12-31"))), priceWork = true)
        assertEquals(255, claim.length)
        assertTrue(claim, claim.startsWith("price-work-Ann-Ann-") && claim.endsWith("-2026-12-01-2026-12-31.pdf"))
        cache.deleteRecursively()
    }

    /** No room, or no folder to write in: the page is told, and the app does not close. */
    @Test fun aPdfThePhoneCannotKeepIsNoCrash() {
        val cache = Files.createTempDirectory("export-full").toFile()
        val kept = TimesheetExportFiles.writeOrNull(cache, "Luke.pdf", byteArrayOf(1, 2))!!
        assertEquals("Luke.pdf" to 2L, kept.name to kept.length())
        assertNull(TimesheetExportFiles.writeOrNull(kept, "Luke.pdf", byteArrayOf(1)))
        cache.deleteRecursively()
    }

    /** Space runs out half-way: what was written holds pay, so none of it stays. */
    @Test fun aHalfWrittenPdfDoesNotStay() {
        val cache = Files.createTempDirectory("export-half").toFile()
        var half: File? = null
        assertNull(TimesheetExportFiles.writeOrNull(cache, "Luke.pdf", byteArrayOf(1, 2)) { file, bytes ->
            file.writeBytes(bytes.copyOf(1))
            half = file.takeIf { it.exists() }
            throw IOException("No space left on device")
        })
        assertEquals("Luke.pdf", half?.name)
        assertFalse(half!!.exists())
        cache.deleteRecursively()
    }

    /** Download PDF on a full phone says its own words, not that older timesheets could not be checked. */
    @Test fun aDownloadThePhoneCannotKeepSaysSo() {
        assertEquals(TimesheetExportUi(message = "Couldn't build the PDF for Luke.", failed = true), TimesheetExportUi.downloaded(null, "Couldn't build the PDF for Luke."))
        assertEquals(TimesheetExportUi(share = File("Luke.pdf")), TimesheetExportUi.downloaded(File("Luke.pdf"), "Couldn't build the PDF for Luke."))
    }

    /** Rulebook 1.190.0 (point 11): the PDF opens all the same, and it is said that the tax numbers asked for are not on it. */
    @Test fun aDownloadWithoutItsTaxNumbersOpensAndSaysSo() {
        val note = "Tax numbers could not be read, so the PDF is without them: Luke."
        assertEquals(TimesheetExportUi(share = File("Luke.pdf"), message = note, failed = true), TimesheetExportUi.downloaded(File("Luke.pdf"), "Couldn't build the PDF for Luke.", note))
        assertEquals("the PDF that was not kept comes first", "Couldn't build the PDF for Luke.", TimesheetExportUi.downloaded(null, "Couldn't build the PDF for Luke.", note).message)
    }

    /**
     * A restart after an interrupted export: the sign-in arrives a moment later, and the note must still be there to show.
     * Each `emit` comes back only when what it says has been dealt with, so nothing here waits for a clock, and "ada" is
     * never skipped. (A `MutableStateFlow` keeps only its newest value: "ada" was lost when the PDFs were still being
     * removed. The app's `AuthRepository.user` hands on every value.)
     */
    @Test fun theNoteOfAnInterruptedExportOutlivesARestart() = runTest {
        val cache = Files.createTempDirectory("export-restart").toFile()
        val folder = TimesheetExportFiles.uploads(cache).apply { mkdirs() }
        unfinished.start("ada/org1", listOf("Luke"))
        val uid = flow {
            emit(null)
            assertFalse(folder.exists())
            assertEquals("at app start", listOf("Luke"), unfinished.names("ada/org1"))
            emit("ada")
            assertEquals("signed in", listOf("Luke"), unfinished.names("ada/org1"))
            emit(null)
        }
        TimesheetExportFiles.clearWhenSignedOut(uid, cache, unfinished)
        assertNull("signed out", unfinished.names("ada/org1"))
        cache.deleteRecursively()
    }
}
