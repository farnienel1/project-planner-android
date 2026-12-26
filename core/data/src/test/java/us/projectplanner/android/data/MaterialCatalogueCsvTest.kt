package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The catalogue CSV download and upload preview (parity A50) against canned rulebook answers
 * (`material-catalogue-canned.json`, produced with node from the packed `canonical-business.js` 1.122.2; see
 * [MaterialCatalogueEditorTest]). The rulebook reads every cell and refuses every file; these tests check that Android
 * passes the file's name, size and text as iOS does and shows what comes back.
 */
class MaterialCatalogueCsvTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-catalogue-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject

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

    private fun csv(silent: Set<String> = emptySet()) =
        MaterialCatalogueCsv(Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent))

    private fun text(name: String) = refs[name]!!.jsonPrimitive.content

    @Test fun theDownloadIsTheRulebooksCsvSortedByName() = runTest {
        val apple = refs["apple"]!!.jsonObject
        val zebra = refs["zebra"]!!.jsonObject
        // Given Z first, the rulebook is asked with "apple box" first (iOS sorts by name, ignoring case).
        val out = csv().export(listOf(zebra, apple))!!
        val lines = out.trimEnd('\n').split('\n')
        assertEquals(3, lines.size)
        assertEquals("a1,apple box,Other,Acme,AB-1,Box,100,pcs,20mm,Box,,", lines[1])
        assertTrue(lines[2].startsWith("z1,Zebra tape"))
    }

    /** Known issue #68 (10). Fails without the fix: "Écrou" came after "Zebra tape". */
    @Test fun aNameWithAnAccentStandsWithItsLetter() {
        val names = listOf("Zebra tape", "Écrou", "eclipse", "Apple box")
        val sorted = names.map { JsonObject(mapOf("name" to JsonPrimitive(it))) }.catalogueByName().map { it["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("Apple box", "eclipse", "Écrou", "Zebra tape"), sorted)
    }

    @Test fun theTemplateIsTheHeaderLine() = runTest {
        val template = csv().template()!!
        assertTrue(template.startsWith("Catalogue ID,Name,Category,"))
        assertTrue(template.endsWith("\n"))
        assertEquals(1, template.count { it == '\n' })
    }

    @Test fun theLimitLineIsTheRulebooks() = runTest {
        // `MATERIAL_CATALOGUE_CSV_LIMIT_TEXT` (1.132.0, row 3), as iOS `materialCatalogueCsvLimitText`; no answer is null.
        assertEquals("max 2 MB · 10,000 items", csv().limitText())
        assertNull(csv(silent = setOf("MATERIAL_CATALOGUE_CSV_LIMIT_TEXT")).limitText())
    }

    @Test fun oneByteMoreThanTheLimitIsRead() = runTest {
        assertEquals(2_097_153L, csv().readLimit())
    }

    @Test fun aGoodFileIsPreviewedWithItsRefusedAndRepeatedRows() = runTest {
        val read = csv().read("catalogue.csv", text("good").toByteArray(Charsets.UTF_8))
        read as CatalogueCsvRead.Preview
        assertEquals(listOf("Cable", "Glue"), read.rows.map { it["name"]!!.jsonPrimitive.content })
        assertEquals(listOf("Row 5: Order unit \"Crate\" is not one of Each, Box, Pack, Drum, Reel, Coil, Pallet, Length, Metre."), read.errors)
        assertEquals(listOf(3), read.duplicateRows)
    }

    @Test fun aFileWithNoRowsSaysSo() = runTest {
        assertEquals(CatalogueCsvRead.NoRows, csv().read("empty.csv", text("empty").toByteArray(Charsets.UTF_8)))
    }

    @Test fun theRulebookRefusesTheFileByNameOrText() = runTest {
        assertEquals(
            CatalogueCsvRead.Refused("Choose a .csv file. Excel (.xlsx) and Numbers files cannot be read — save as CSV first."),
            csv().read("catalogue.xlsx", ByteArray(5)),
        )
        // Not UTF-8: the bad byte reaches the rulebook as U+FFFD, which it refuses.
        assertEquals(
            CatalogueCsvRead.Refused("That file is not saved as UTF-8 text. In your spreadsheet choose \"CSV UTF-8\" when you save it."),
            csv().read("bad.csv", byteArrayOf(0x4E, 0xFF.toByte(), 0x0A)),
        )
    }

    @Test fun withoutTheRulesNothingIsShown() = runTest {
        val bytes = text("good").toByteArray(Charsets.UTF_8)
        for (silent in listOf("materialCatalogueCsvFileError", "materialCatalogueCsvTextError", "parseMaterialCatalogueCsv")) {
            assertEquals(silent, CatalogueCsvRead.RulesUnavailable, csv(setOf(silent)).read("catalogue.csv", bytes))
        }
        val items = listOf(refs["apple"]!!.jsonObject)
        assertEquals(null, csv(setOf("materialCatalogueCsvExport")).export(items))
        assertEquals(null, csv(setOf("materialQuantityWriteFields")).export(items))
        assertEquals(null, csv(setOf("MATERIAL_CATALOGUE_CSV_HEADER")).template())
        assertEquals(null, csv(setOf("MATERIAL_CATALOGUE_CSV_MAX_BYTES")).readLimit())
    }
}
