package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * The variations Excel export's controller (parity A52, iOS `VariationsListView.exportWorkbook` +
 * `VariationWorkbookBuilder.writeFile`) against canned rulebook answers: what it passes to `variationExportRows` (every
 * variation as read, the organisation zone and currency, `canSeeVariationCosts`), that the file is named by
 * `variationExportFileName`, that the words around the rows are `variationWorkbookText`'s with the moment and the zone, that money uses
 * `currencySymbol`, and that any missing rulebook answer gives "Couldn't load the rules — try again" with Try again,
 * never a guessed file. The real answers: `VariationExportRulesTest` (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VariationsExportControllerTest {
    private class Engine(val answers: MutableMap<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    /** What `variationExportRows` 1.122.2 answered under node for one variation with costs hidden (trimmed to two columns each). */
    private val rows = Json.parseToJsonElement(
        """{"currency":"EUR","includeCost":false,
            "summaryColumns":[{"key":"voNumber","label":"VO no."},{"key":"totalCost","label":"Total cost"},{"key":"labourHours","label":"Labour hours"}],
            "lineColumns":[{"key":"voNumber","label":"VO"},{"key":"cost","label":"Cost"}],
            "summaryRows":[{"voNumber":"VO-001","totalCost":null,"labourHours":8}],
            "summaryTotals":{"count":1,"labourHours":8,"totalCost":null},
            "lineRows":[{"voNumber":"VO-001","cost":null}]}""",
    )

    private fun engine() = Engine(
        mutableMapOf(
            "variationExportRows" to { _ -> rows },
            // Constants come through `batch` with the constant's name (`RulebookEngine.constant`).
            "VARIATION_EXPORT_COST_KEYS" to { _ -> Json.parseToJsonElement("""["customTotal","subcontractorTotal","totalCost","cost","lineTotal"]""") },
            "variationExportFileName" to { a -> JsonPrimitive("${(a[0] as JsonPrimitive).content}-variations.xlsx") },
            "VARIATION_WORKBOOK_TEXT" to { _ -> Json.parseToJsonElement("""{"summarySheet":"Variations","linesSheet":"Line items","company":"Company","job":"Job","generated":"Generated","logo":"Company logo"}""") },
            "variationWorkbookText" to { _ ->
                Json.parseToJsonElement(
                    """{"summaryTitle":"Variations","header":[{"label":"Company","value":"Raccord MEP"},{"label":"Job","value":"P1 · High Street"},
                        {"label":"Generated","value":"12 Dec 2026, 01:00 by Bo Boss"}],"totalsLabel":"Totals (1)","linesTitle":"Line items","linesSubtitle":"P1 · High Street"}""",
                )
            },
            "currencySymbol" to { _ -> JsonPrimitive("€") },
        ),
    )

    private class Writer : WorkbookFileWriter {
        var name: String? = null
        var entries: Map<String, ByteArray>? = null
        var answer: File? = File("P1-variations.xlsx")
        override suspend fun write(fileName: String, entries: Map<String, ByteArray>): File? {
            name = fileName
            this.entries = entries
            return answer
        }
    }

    private class Logos(private val answer: WorkbookLogoLoad) : WorkbookLogoLoader {
        val asked = mutableListOf<String>()
        override suspend fun load(url: String): WorkbookLogoLoad {
            asked += url
            return answer
        }
    }

    private val variation = Json.parseToJsonElement("""{"id":"v1","voNumber":"VO-001","isDeleted":false,"createdAtMs":1796029200000}""").jsonObject
    private val removed = Json.parseToJsonElement("""{"id":"v9","voNumber":"VO-009","isDeleted":true}""").jsonObject

    private val request = VariationsExportRequest(
        variations = listOf(variation, removed),
        includeCost = false,
        currency = "EUR",
        companyName = "Raccord MEP",
        jobNumber = "P1",
        jobName = "High Street",
        generatedBy = "Bo Boss",
    )

    private val now = 1796983200000L

    private fun controller(
        scope: TestScope,
        engine: Engine,
        writer: WorkbookFileWriter = Writer(),
        logos: WorkbookLogoLoader = Logos(WorkbookLogoLoad.Missing),
        logo: Answered<String>? = Answered("https://files.test/logo.png"),
        own: CoroutineScope = scope,
    ) = VariationsExportController(engine, own, logos, writer, "Pacific/Auckland", { logo }, { now }, StandardTestDispatcher(scope.testScheduler))

    private fun text(bytes: ByteArray?) = String(bytes!!)

    @Test fun theRulebookGivesTheRowsNameDayAndSymbolThenTheFileIsShared() = runTest {
        val engine = engine()
        val writer = Writer()
        val logos = Logos(WorkbookLogoLoad.Loaded(WorkbookLogo(byteArrayOf(1, 2), "png", 120, 40)))
        val c = controller(this, engine, writer, logos)
        c.export(request)
        assertTrue(c.ui.value.preparing)
        advanceUntilIdle()

        // Every variation as read goes in (the rule leaves removed ones out), with the zone, currency and includeCost.
        val (_, rowsArgs) = engine.asked.first { it.first == "variationExportRows" }
        assertEquals(JsonArray(listOf(variation, removed)), rowsArgs[0])
        assertEquals(
            Json.parseToJsonElement("""{"timeZone":"Pacific/Auckland","currency":"EUR","includeCost":false}"""),
            rowsArgs[1],
        )
        assertEquals(JsonArray(listOf(JsonPrimitive("P1"))), engine.asked.first { it.first == "variationExportFileName" }.second)
        // The words around them: the moment, the organisation zone and the rulebook's own count.
        assertEquals(
            Json.parseToJsonElement("""[{"companyName":"Raccord MEP","jobNumber":"P1","jobName":"High Street","generatedAtMs":$now,"generatedBy":"Bo Boss","timeZone":"Pacific/Auckland","count":1.0}]"""),
            engine.asked.first { it.first == "variationWorkbookText" }.second,
        )
        // The money symbol of the answer's currency.
        assertEquals(JsonArray(listOf(JsonPrimitive("EUR"))), engine.asked.first { it.first == "currencySymbol" }.second)
        assertEquals(listOf("https://files.test/logo.png"), logos.asked)

        assertEquals("P1-variations.xlsx", writer.name)
        val entries = writer.entries!!
        val sheet1 = text(entries["xl/worksheets/sheet1.xml"])
        assertTrue(sheet1.contains(">12 Dec 2026, 01:00 by Bo Boss<"))
        assertTrue(sheet1.contains(">Totals (1)<"))
        // `includeCost` false: the cost columns are gone, the others stay.
        assertFalse(sheet1.contains("Total cost"))
        assertTrue(sheet1.contains("Labour hours"))
        assertFalse(text(entries["xl/worksheets/sheet2.xml"]).contains(">Cost<"))
        assertTrue(text(entries["xl/styles.xml"]).contains("&quot;€&quot;#,##0.00"))
        assertTrue(entries.containsKey("xl/media/image1.png"))

        assertEquals(File("P1-variations.xlsx"), c.ui.value.share)
        assertFalse(c.ui.value.preparing)
        assertNull(c.ui.value.notice)
        c.shared()
        assertNull(c.ui.value.share)
    }

    @Test fun noLogoOrASlowOneMakesTheFileWithoutIt() = runTest {
        val slow = WorkbookLogoLoader { delay(VariationsExportController.LOGO_TIMEOUT_MS + 1); WorkbookLogoLoad.Missing }
        for ((logo, loader) in listOf(Answered<String>(null) to Logos(WorkbookLogoLoad.Missing), Answered("https://files.test/logo.png") to slow)) {
            val writer = Writer()
            val c = controller(this, engine(), writer, loader, logo)
            c.export(request)
            advanceUntilIdle()
            assertFalse(writer.entries!!.keys.any { it.startsWith("xl/media/") || it.startsWith("xl/drawings/") })
            assertEquals(File("P1-variations.xlsx"), c.ui.value.share)
        }
    }

    @Test fun noRulebookAnswerIsNeverAGuessedFile() = runTest {
        for (missing in listOf("variationExportRows", "VARIATION_EXPORT_COST_KEYS", "variationExportFileName", "VARIATION_WORKBOOK_TEXT", "variationWorkbookText", "currencySymbol")) {
            val engine = engine().also { it.answers.remove(missing) }
            val writer = Writer()
            val c = controller(this, engine, writer)
            c.export(request)
            advanceUntilIdle()
            assertNull(missing, writer.entries)
            assertNull(c.ui.value.share)
            val notice = c.ui.value.notice as VariationsExportNotice.RulesUnavailable
            // Try again asks the rulebook again; with the answer back the file is made.
            engine.answers.putAll(engine().answers)
            notice.retry()
            advanceUntilIdle()
            assertEquals(missing, "P1-variations.xlsx", writer.name)
            assertNull(c.ui.value.notice)
        }
    }

    @Test fun anAnswerOfTheWrongShapeIsNoAnswer() = runTest {
        val engine = engine().also { it.answers["variationExportRows"] = { _ -> Json.parseToJsonElement("""{"summaryColumns":"nope"}""") } }
        val writer = Writer()
        val c = controller(this, engine, writer)
        c.export(request)
        advanceUntilIdle()
        assertNull(writer.entries)
        assertTrue(c.ui.value.notice is VariationsExportNotice.RulesUnavailable)
    }

    @Test fun aLogoTheRulebookCouldNotReadOrNoLogoAnswerIsNoAnswer() = runTest {
        for ((logo, loader) in listOf(Answered("https://files.test/logo.png") to Logos(WorkbookLogoLoad.RulesUnavailable), null to Logos(WorkbookLogoLoad.Missing))) {
            val writer = Writer()
            val c = controller(this, engine(), writer, loader, logo)
            c.export(request)
            advanceUntilIdle()
            assertNull(writer.entries)
            assertTrue(c.ui.value.notice is VariationsExportNotice.RulesUnavailable)
        }
    }

    @Test fun aFileThatCannotBeWrittenSaysSo() = runTest {
        val writer = Writer().apply { answer = null }
        val c = controller(this, engine(), writer)
        c.export(request)
        advanceUntilIdle()
        assertEquals(VariationsExportNotice.Failed, c.ui.value.notice)
        assertNull(c.ui.value.share)
        assertFalse(c.ui.value.preparing)
    }

    /** Anything unexpected while the file is made ends in the Failed line; the button never stays on "Preparing". */
    @Test fun anUnexpectedErrorSaysFailedAndFreesTheButton() = runTest {
        val throwing = WorkbookFileWriter { _, _ -> throw IllegalStateException("disk gone") }
        // A sheet name Excel refuses throws inside the workbook build.
        val badName = engine().also {
            it.answers["VARIATION_WORKBOOK_TEXT"] = { _ -> Json.parseToJsonElement("""{"summarySheet":"Variations: all","linesSheet":"Line items","company":"Company","job":"Job","generated":"Generated","logo":"Company logo"}""") }
        }
        for ((writer, engine) in listOf(throwing to engine(), Writer() to badName)) {
            val c = controller(this, engine, writer)
            c.export(request)
            assertTrue(c.ui.value.preparing)
            advanceUntilIdle()
            assertEquals(VariationsExportNotice.Failed, c.ui.value.notice)
            assertNull(c.ui.value.share)
            assertFalse(c.ui.value.preparing)
        }
    }

    /** Leaving the page mid-build cancels the export: no Failed line, and the button is free again. */
    @Test fun aCancelledExportFreesTheButtonWithoutFailed() = runTest {
        val own = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val c = controller(this, engine(), WorkbookFileWriter { _, _ -> awaitCancellation() }, own = own)
        c.export(request)
        advanceUntilIdle()
        assertTrue(c.ui.value.preparing)
        own.cancel()
        advanceUntilIdle()
        assertFalse(c.ui.value.preparing)
        assertNull(c.ui.value.notice)
        assertNull(c.ui.value.share)
    }

    /** A cancellation that is not the scope's own (say a nested timeout) still frees the button. */
    @Test fun aStrayCancellationFreesTheButton() = runTest {
        val own = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val c = controller(this, engine(), WorkbookFileWriter { _, _ -> throw CancellationException("stray") }, own = own)
        c.export(request)
        advanceUntilIdle()
        assertFalse(c.ui.value.preparing)
        assertNull(c.ui.value.share)
        // The button works again.
        c.export(request)
        assertTrue(c.ui.value.preparing)
        own.cancel()
    }

    @Test fun aSecondTapWhilePreparingIsIgnored() = runTest {
        val engine = engine()
        val c = controller(this, engine)
        c.export(request)
        c.export(request)
        advanceUntilIdle()
        assertEquals(1, engine.asked.count { it.first == "variationExportRows" })
    }

    @Test fun theFilesLandInTheirOwnFolderWithTheRulebooksName() = runTest {
        val root = kotlin.io.path.createTempDirectory("viewer").toFile()
        try {
            val files = VariationWorkbookFiles { root }
            val entries = mapOf("[Content_Types].xml" to "<Types/>".toByteArray())
            val first = files.write("P1-variations.xlsx", entries)!!
            val second = files.write("P1-variations.xlsx", entries)!!
            assertEquals("P1-variations.xlsx", first.name)
            assertTrue(first.parentFile!!.name.startsWith("variations-"))
            assertFalse(first.parentFile == second.parentFile)
            assertEquals(VariationWorkbookFiles.FALLBACK_NAME, files.write("a/b.xlsx", entries)!!.name)
            assertEquals(VariationWorkbookFiles.FALLBACK_NAME, files.write("x".repeat(300), entries)!!.name)
        } finally {
            root.deleteRecursively()
        }
    }
}
