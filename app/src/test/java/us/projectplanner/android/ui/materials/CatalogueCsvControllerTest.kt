package us.projectplanner.android.ui.materials

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.MaterialCatalogueCsv
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.IOException

/**
 * The catalogue CSV page's download and upload preview (parity A50) against canned rulebook answers
 * (`material-catalogue-canned.json`, produced with node from the packed `canonical-business.js` 1.122.2). Nothing is
 * saved from an upload: the write waits for the batch writer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogueCsvControllerTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-catalogue-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private class Source(private val fileName: String?, private val bytes: ByteArray?) : CsvSource {
        var limit: Long? = null
        /** The thread the name was read on: the picker's name comes from the content resolver, so never the test's. */
        var nameThread: String? = null
        override val name: String?
            get() {
                nameThread = Thread.currentThread().name
                return fileName
            }
        override fun read(limit: Long): ByteArray {
            this.limit = limit
            return bytes ?: throw IOException("gone")
        }
    }

    /** Records each written file; [error] fails the write. Answers a made-up content link. */
    private class Files : CsvFiles {
        val written = mutableListOf<Pair<String, String>>()
        var error: Exception? = null
        override fun write(fileName: String, text: String): String {
            error?.let { throw it }
            written += fileName to text
            return "content://test.cataloguefiles/catalogue/$fileName"
        }
    }

    /** The events sent to the screen, collected as they come. */
    private fun TestScope.shared(c: CatalogueCsvController): MutableList<CsvShared> {
        val out = mutableListOf<CsvShared>()
        backgroundScope.launch { c.share.collect { out += it } }
        return out
    }

    private fun csv(silent: Set<String> = emptySet()) =
        MaterialCatalogueCsv(Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent))

    private val items = listOf(refs["zebra"]!!.jsonObject, refs["apple"]!!.jsonObject)

    @Test fun aDownloadWarnsFirstThenSharesTheFile() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val files = Files()
        val c = CatalogueCsvController(csv(), this, io, files) { items }
        val events = shared(c)
        c.askDownload(CsvDownload.Catalogue)
        assertEquals(CsvAlert.DownloadWarning(CsvDownload.Catalogue), c.alert.value)
        c.download(CsvDownload.Catalogue)
        assertNull(c.alert.value)
        assertTrue(c.busy.value)
        advanceUntilIdle()
        runCurrent() // the screen's collector runs in the background scope
        val (name, text) = files.written.single()
        assertEquals("material_catalogue.csv", name)
        assertTrue(text.contains("\na1,apple box,"))
        assertEquals(listOf(CsvShared(name, "content://test.cataloguefiles/catalogue/material_catalogue.csv")), events)
        assertFalse(c.busy.value)

        c.download(CsvDownload.Template)
        advanceUntilIdle()
        runCurrent()
        assertEquals("material_catalogue_upload_template.csv", files.written[1].first)
        assertEquals(1, files.written[1].second.count { it == '\n' })
        assertEquals(2, events.size)
    }

    @Test fun aCatalogueStillLoadingIsNotDownloaded() = runTest {
        val files = Files()
        val c = CatalogueCsvController(csv(), this, StandardTestDispatcher(testScheduler), files) { null }
        c.download(CsvDownload.Catalogue)
        advanceUntilIdle()
        assertTrue(files.written.isEmpty())
        assertNull(c.alert.value)
    }

    @Test fun aDownloadWaitsForAScreenToShareIt() = runTest {
        // Sent while no screen is collecting (rotation, back stack): the next screen gets it, once.
        val c = CatalogueCsvController(csv(), this, StandardTestDispatcher(testScheduler), Files()) { items }
        c.download(CsvDownload.Template)
        advanceUntilIdle()
        val events = shared(c)
        runCurrent()
        assertEquals(1, events.size)
    }

    @Test fun aShareThatFailsSaysWhy() = runTest {
        val files = Files().apply { error = IOException("No space left on device") }
        val c = CatalogueCsvController(csv(), this, StandardTestDispatcher(testScheduler), files) { items }
        val events = shared(c)
        c.download(CsvDownload.Template)
        advanceUntilIdle()
        assertEquals(CsvAlert.ImportError("No space left on device"), c.alert.value)
        assertTrue(events.isEmpty())
        assertFalse(c.busy.value)
    }

    @Test fun withoutTheRulesTheDownloadTriesAgain() = runTest {
        val c = CatalogueCsvController(csv(setOf("materialCatalogueCsvExport")), this, StandardTestDispatcher(testScheduler), Files()) { items }
        c.download(CsvDownload.Catalogue)
        advanceUntilIdle()
        assertTrue(c.alert.value is CsvAlert.RulesUnavailable)
    }

    @Test fun aPickedFileIsPreviewedAndNothingIsSaved() = runTest {
        val c = CatalogueCsvController(csv(), this, StandardTestDispatcher(testScheduler), Files()) { items }
        val source = Source("catalogue.csv", refs["good"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8))
        c.picked(source)
        advanceUntilIdle()
        assertEquals(2_097_153L, source.limit)
        assertTrue("name read in the IO block", source.nameThread != null)
        assertEquals(
            CsvPreview(
                "catalogue.csv",
                rows = 2,
                errors = listOf("Row 5: Order unit \"Crate\" is not one of Each, Box, Pack, Drum, Reel, Coil, Pallet, Length, Metre."),
                duplicates = 1,
            ),
            c.preview.value,
        )
        c.closePreview()
        assertNull(c.preview.value)
    }

    @Test fun aRefusedFileShowsTheRulebooksWords() = runTest {
        val c = CatalogueCsvController(csv(), this, StandardTestDispatcher(testScheduler), Files()) { items }
        c.picked(Source("catalogue.xlsx", ByteArray(5)))
        advanceUntilIdle()
        assertEquals(
            CsvAlert.ImportError("Choose a .csv file. Excel (.xlsx) and Numbers files cannot be read — save as CSV first."),
            c.alert.value,
        )
        assertNull(c.preview.value)
    }

    @Test fun anEmptyOrUnreadableFileSaysSo() = runTest {
        val c = CatalogueCsvController(csv(), this, StandardTestDispatcher(testScheduler), Files()) { items }
        c.picked(Source("empty.csv", refs["empty"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()
        assertEquals(CsvAlert.NoRows, c.alert.value)
        c.dismissAlert()
        c.picked(Source("gone.csv", null))
        advanceUntilIdle()
        assertEquals(CsvAlert.CannotRead, c.alert.value)
    }

    @Test fun withoutTheRulesTheUploadTriesAgain() = runTest {
        val c = CatalogueCsvController(csv(setOf("parseMaterialCatalogueCsv")), this, StandardTestDispatcher(testScheduler), Files()) { items }
        c.picked(Source("catalogue.csv", refs["good"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()
        assertTrue(c.alert.value is CsvAlert.RulesUnavailable)
        c.retryAlert()
        advanceUntilIdle()
        assertTrue(c.alert.value is CsvAlert.RulesUnavailable)
        assertNull(c.preview.value)
    }
}
