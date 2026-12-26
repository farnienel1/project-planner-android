package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The catalogue editor and CSV wrappers (MaterialCatalogueRules.kt, parity A50) answer from the real packed rulebook:
 * RULEBOOK §28 (`materialCatalogueItemFields`, `materialCatalogueItemWriteFields`, `materialContentError`, the CSV
 * export, file and text checks and parser, `materialCatalogueImportPlan`) and §16 (`canManageMaterialCatalogue`). Each expected value is what the
 * packed `canonical-business.js` 1.122.2 answered under node (the upload plan: 1.128.0).
 */
@RunWith(AndroidJUnit4::class)
class MaterialCatalogueRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val cable = obj(
        """{"id":"id1","name":"Cable","brand":"","productCode":"","orderUnit":"Drum","contentAmount":"50","contentMeasure":"m",
           "size":"","category":"","createdByUserId":"u1","createdByName":"Admin"}""",
    )

    @Test fun onlyAdminsManageTheCatalogue() = runTest {
        val admin = engine.taskViewerRole(obj("""{"permissions":{"adminAccess":true}}"""))!!
        val manager = engine.taskViewerRole(obj("""{"permissions":{"managerAccess":true},"permissionLevel":"manager"}"""))!!
        assertEquals(true, engine.canManageMaterialCatalogue(admin))
        assertEquals(false, engine.canManageMaterialCatalogue(manager))
    }

    @Test fun aNewItemsFieldsAndItsWrite() = runTest {
        val fields = engine.materialCatalogueItemFields(cable)!!
        assertEquals(JsonPrimitive(50), fields["contentAmount"])
        assertEquals(JsonPrimitive("Drum"), fields["defaultUnit"])
        assertEquals(JsonPrimitive("Other"), fields["category"])
        assertEquals(JsonNull, fields["productCode"])
        val write = engine.materialCatalogueItemWriteFields(null, fields) as JsonObject
        val set = write["set"] as JsonObject
        assertEquals(JsonPrimitive("Admin"), set["createdByName"])
        assertTrue("nulls are not written", "productCode" !in set && "size" !in set)
        assertEquals(JsonArray(emptyList()), write["remove"])
    }

    @Test fun anEditWritesOnlyWhatChanged() = runTest {
        val stored = (engine.materialCatalogueItemWriteFields(null, engine.materialCatalogueItemFields(cable)!!) as JsonObject)["set"] as JsonObject
        val renamed = JsonObject(cable + ("name" to JsonPrimitive("Cable 2.5mm")) - "createdByUserId" - "createdByName")
        val write = engine.materialCatalogueItemWriteFields(stored, engine.materialCatalogueItemFields(renamed)!!) as JsonObject
        assertEquals(obj("""{"name":"Cable 2.5mm"}"""), write["set"])
        val same = JsonObject(cable - "createdByUserId" - "createdByName")
        assertEquals(JsonObject(emptyMap()), (engine.materialCatalogueItemWriteFields(stored, engine.materialCatalogueItemFields(same)!!) as JsonObject)["set"])
    }

    /** A drum of 100 m stored under a sheet that opened it as "Each" and makes it a box of 20: the old length goes with it. */
    @Test fun aQuantityIsWrittenAsAWhole() = runTest {
        val quantity = engine.materialCatalogueQuantityFields()!!
        assertEquals(setOf("orderUnit", "contentAmount", "contentMeasure", "defaultUnit", "length", "sizeOrLength", "lengthUnit"), quantity)
        suspend fun fields(change: String) = engine.materialCatalogueItemFields(JsonObject(cable - "createdByUserId" - "createdByName" + obj(change)))!!
        val opened = fields("""{"orderUnit":"Each","contentAmount":null,"contentMeasure":null}""")
        val stored = fields("""{"contentAmount":"100"}""")
        val box = fields("""{"orderUnit":"Box","contentAmount":"20","contentMeasure":"pcs"}""")
        val write = engine.materialCatalogueItemWriteFields(JsonObject(opened - quantity + stored.filterKeys { it in quantity }), box) as JsonObject
        assertEquals(obj("""{"orderUnit":"Box","contentAmount":20,"contentMeasure":"pcs","defaultUnit":"Box"}"""), write["set"])
        assertEquals(setOf("length", "sizeOrLength", "lengthUnit"), write.getValue("remove").jsonArray.map { it.jsonPrimitive.content }.toSet())
    }

    @Test fun whatIsInOne() = runTest {
        assertNull(engine.materialContentError("50", "m", "Drum")!!.value)
        assertNull(engine.materialContentError("", "m", "Drum")!!.value)
        assertEquals("Enter what is in one as a number above 0, or leave it blank.", engine.materialContentError("12,5", "m", "Drum")!!.value)
        assertEquals(listOf("Each", "Box", "Pack", "Drum", "Reel", "Coil", "Pallet", "Length", "Metre"), engine.materialOrderUnits())
    }

    /** The header's figures (P691): 23:30 UTC on 11 June is already 12 June in London, so "today" is the company's day. */
    @Test fun theThreeFigures() = runTest {
        val lateOn11th = 1_781_220_600_000L
        fun item(brand: String, category: String, createdAtMs: Long?) =
            JsonObject(mapOf("id" to JsonPrimitive("x"), "brand" to JsonPrimitive(brand), "category" to JsonPrimitive(category), "createdAtMs" to JsonPrimitive(createdAtMs)))
        val items = listOf(
            item("Wago", "Electrical", lateOn11th),
            item("WAGO", "Electrical", lateOn11th - 60 * 60_000L),
            item("", "", lateOn11th - 29 * 60_000L),
            item("", "Other", null),
        )
        // 1.187.0: "Wago" and "WAGO" are one brand.
        assertEquals(MaterialCatalogueCounts(brands = 1, categories = 2, addedToday = 2), engine.materialCatalogueCounts(items, lateOn11th, "Europe/London"))
        assertEquals("a day later nothing is new", 0, engine.materialCatalogueCounts(items, lateOn11th + 86_400_000L, "Europe/London")!!.addedToday)
        assertEquals(MaterialCatalogueCounts(0, 0, 0), engine.materialCatalogueCounts(emptyList(), lateOn11th, "Europe/London"))
    }

    @Test fun everySampleOfTheThreeFiguresAnswersAsTheContract() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.content == "materialCatalogueCounts" }
        assertTrue("samples: ${samples.size}", samples.size >= 2)
        for (sample in samples) {
            val (items, options) = sample.getValue("args").jsonArray
            val expected = sample.getValue("expected").jsonObject
            fun count(key: String) = expected.getValue(key).jsonPrimitive.int
            assertEquals(
                sample.getValue("name").jsonPrimitive.content,
                MaterialCatalogueCounts(brands = count("brands"), categories = count("categories"), addedToday = count("addedToday")),
                engine.materialCatalogueCounts(
                    items.jsonArray.map { it.jsonObject },
                    options.jsonObject.getValue("nowMs").jsonPrimitive.long, options.jsonObject.getValue("timeZone").jsonPrimitive.content,
                ),
            )
        }
    }

    @Test fun theCsvFilesChecksAndParser() = runTest {
        val header = engine.materialCatalogueCsvHeader()!!
        assertTrue(header.startsWith("Catalogue ID,Name,Category,Manufacturer/Brand,Product Code,Order unit,"))
        assertEquals(2_097_152L, engine.materialCatalogueCsvMaxBytes())
        // 1.132.0 (row 3): the line under each upload, as iOS shows it.
        assertEquals("max 2 MB · 10,000 items", engine.materialCatalogueCsvLimitText())
        assertEquals(
            "Choose a .csv file. Excel (.xlsx) and Numbers files cannot be read — save as CSV first.",
            engine.materialCatalogueCsvFileError("catalogue.xlsx", 5)!!.value,
        )
        assertEquals("That file is empty.", engine.materialCatalogueCsvFileError("a.csv", 0)!!.value)
        assertNull(engine.materialCatalogueCsvFileError("a.csv", 20)!!.value)
        assertEquals(
            "That file is not saved as UTF-8 text. In your spreadsheet choose \"CSV UTF-8\" when you save it.",
            engine.materialCatalogueCsvTextError("N�\n")!!.value,
        )
        assertNull(engine.materialCatalogueCsvTextError("﻿Name,Category\nA,B\n")!!.value)
        val parsed = engine.parseMaterialCatalogueCsv(
            "Name,Category,Order unit\nCable,Electrical,Drum\nCable,Electrical,Drum\nGlue,,Each\nTape,Electrical,Crate\n",
        )!!
        assertEquals(2, parsed.rows.size)
        assertEquals(listOf(3), parsed.duplicateRows)
        assertEquals(
            listOf("Row 5: Order unit \"Crate\" is not one of Each, Box, Pack, Drum, Reel, Coil, Pallet, Length, Metre."),
            parsed.errors,
        )
    }

    @Test fun theQuantityWithItsOldColumns() = runTest {
        val models = listOf(
            obj("""{"orderUnit":"Box","contentAmount":100,"contentMeasure":"pcs"}"""),
            obj("""{"orderUnit":"Each","contentAmount":null,"contentMeasure":null}"""),
        )
        val fields = engine.materialQuantityWriteFieldsEach(models, "defaultUnit")!!
        assertEquals(JsonPrimitive("Box"), fields[0]["defaultUnit"])
        assertEquals(JsonPrimitive("Number"), fields[1]["defaultUnit"])
        assertEquals(JsonNull, fields[1]["length"])
        assertEquals(emptyList<JsonObject>(), engine.materialQuantityWriteFieldsEach(emptyList(), "defaultUnit"))
    }

    @Test fun theDownloadIsHeaderThenOneRowPerItem() = runTest {
        val item = obj("""{"id":"a1","name":"apple box","category":"Other","brand":"","productCode":null,"orderUnit":"Each"}""")
        val csv = engine.materialCatalogueCsvExport(listOf(item))!!
        val lines = csv.trimEnd('\n').split('\n')
        assertEquals(engine.materialCatalogueCsvHeader(), lines[0])
        assertTrue(lines[1].startsWith("a1,apple box,Other,"))
        // A cell a spreadsheet would run as a formula gets the rulebook's apostrophe.
        val formula = engine.materialCatalogueCsvExport(listOf(obj("""{"id":"f1","name":"=1+1","category":"Other","orderUnit":"Each"}""")))!!
        assertTrue(formula.contains(",'=1+1,"))
    }

    // MARK: - Saving an upload (`materialCatalogueImportPlan`, 1.127.0 P83; 1.128.0 parser)

    private val storedItems = listOf(
        "A1" to obj("""{"name":"Cable","brand":"","orderUnit":"Each","defaultUnit":"Number","category":"Electrical"}"""),
        "old" to obj("""{"name":"Old item","brand":"","orderUnit":"Each","defaultUnit":"Number","category":"Other"}"""),
        "B2" to obj("""{"name":"Box","productCode":"BX1","brand":"","orderUnit":"Each","defaultUnit":"Number","category":"Other"}"""),
    )
    private val uploadText = "Catalogue ID,Name,Category,Product Code,Order unit,Contents amount,Contents measure\n" +
        "a1,Cable,Electrical,,Drum,50,m\n,Tape,Electrical,,Each,,\n,box,Other,BX1,Each,,\n"

    private suspend fun plan(unreadRows: Int = 0, loaded: Boolean = true, rows: List<JsonObject>? = null): MaterialCatalogueImportPlan {
        val parsed = rows ?: engine.parseMaterialCatalogueCsv(uploadText)!!.rows
        return engine.materialCatalogueImportPlan(parsed, storedItems, loaded, listOf("n1", "n2", "n3"), "u1", "Admin", unreadRows)!!
    }

    @Test fun anUploadKeepsEachRowsItemByIdThenByNameAndCode() = runTest {
        val plan = plan()
        assertNull(plan.error)
        assertEquals(
            listOf(
                // `a1` names the stored `A1` (Catalogue ID without case): only the quantity changes.
                MaterialCatalogueWriteRow(
                    "A1", create = false,
                    set = obj("""{"orderUnit":"Drum","contentAmount":50,"contentMeasure":"m","defaultUnit":"Drum","length":"50","sizeOrLength":"50","lengthUnit":"M"}"""),
                    remove = emptyList(),
                ),
                // No id and no stored match: a new item on the first new id, the creator fields included, no createdAt.
                MaterialCatalogueWriteRow(
                    "n1", create = true,
                    set = obj("""{"id":"n1","name":"Tape","brand":"","orderUnit":"Each","defaultUnit":"Number","category":"Electrical","createdByUserId":"u1","createdByName":"Admin"}"""),
                    remove = emptyList(),
                ),
                // No id, but "box" + "BX1" is the stored `B2` (case ignored): it keeps its id; only the name's case changes.
                MaterialCatalogueWriteRow("B2", create = false, set = obj("""{"name":"box"}"""), remove = emptyList()),
            ),
            plan.write,
        )
        assertEquals(listOf("old"), plan.remove)
        assertEquals(Triple(1, 2, 0), Triple(plan.added, plan.updated, plan.unchanged))
    }

    @Test fun nothingIsRemovedWhenARowCouldNotBeRead() = runTest {
        assertEquals(emptyList<String>(), plan(unreadRows = 1).remove)
    }

    @Test fun nothingIsWrittenWithoutAFullReadOrWithNoRows() = runTest {
        val notLoaded = plan(loaded = false)
        assertEquals(
            "Your catalogue could not be read, so nothing was changed. Check your connection and try again.",
            notLoaded.error,
        )
        assertTrue(notLoaded.write.isEmpty() && notLoaded.remove.isEmpty())
        assertEquals("That CSV has no materials. The current catalogue was left unchanged.", plan(rows = emptyList()).error)
    }
}
