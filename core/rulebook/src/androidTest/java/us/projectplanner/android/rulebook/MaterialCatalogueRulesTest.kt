package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The catalogue editor and CSV wrappers (MaterialCatalogueRules.kt, parity A50) answer from the real packed rulebook:
 * RULEBOOK §28 (`materialCatalogueItemFields`, `materialCatalogueItemWriteFields`, `materialContentError`, the CSV
 * export, file and text checks and parser) and §16 (`canManageMaterialCatalogue`). Each expected value is what the
 * packed `canonical-business.js` 1.122.2 answered under node.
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

    @Test fun whatIsInOne() = runTest {
        assertNull(engine.materialContentError("50", "m", "Drum")!!.value)
        assertNull(engine.materialContentError("", "m", "Drum")!!.value)
        assertEquals("Enter what is in one as a number above 0, or leave it blank.", engine.materialContentError("12,5", "m", "Drum")!!.value)
        assertEquals(listOf("Each", "Box", "Pack", "Drum", "Reel", "Coil", "Pallet", "Length", "Metre"), engine.materialOrderUnits())
    }

    @Test fun theCsvFilesChecksAndParser() = runTest {
        val header = engine.materialCatalogueCsvHeader()!!
        assertTrue(header.startsWith("Catalogue ID,Name,Category,Manufacturer/Brand,Product Code,Order unit,"))
        assertEquals(2_097_152L, engine.materialCatalogueCsvMaxBytes())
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

    // MARK: - Saving an upload (`materialCatalogueWrites`; iOS `CanonicalBusinessEngine.materialCatalogueWrites`)

    private val storedItems = listOf(
        "A1" to obj("""{"name":"Cable","brand":"","orderUnit":"Each","defaultUnit":"Number","category":"Electrical"}"""),
        "old" to obj("""{"name":"Old item","brand":"","orderUnit":"Each","defaultUnit":"Number","category":"Other"}"""),
    )
    private val nextItems = listOf(
        obj(
            """{"id":"a1","name":"Cable","category":"Electrical","brand":"","productCode":"","orderUnit":"Drum","contentAmount":50,
               "contentMeasure":"m","size":"","createdByUserId":"u1","createdByName":"Admin"}""",
        ),
        obj(
            """{"id":"n1","name":"Tape","category":"Electrical","brand":"","productCode":"","orderUnit":"Each","contentAmount":null,
               "contentMeasure":null,"size":"","createdByUserId":"u1","createdByName":"Admin"}""",
        ),
    )

    @Test fun anUploadWritesOnlyWhatChangedAndDeletesWhatIsMissing() = runTest {
        val plan = engine.materialCatalogueWrites(storedItems, nextItems, loaded = true)!!
        assertEquals(
            listOf(
                // `a1` names the stored `A1` (`normalizeDocumentId`): an update of the quantity only, written together.
                MaterialCatalogueWriteRow(
                    "A1", create = false,
                    set = obj("""{"orderUnit":"Drum","contentAmount":50,"contentMeasure":"m","defaultUnit":"Drum","length":"50","sizeOrLength":"50","lengthUnit":"M"}"""),
                    remove = emptyList(),
                ),
                MaterialCatalogueWriteRow(
                    "n1", create = true,
                    set = obj("""{"id":"n1","name":"Tape","brand":"","orderUnit":"Each","defaultUnit":"Number","category":"Electrical","createdByUserId":"u1","createdByName":"Admin"}"""),
                    remove = emptyList(),
                ),
            ),
            plan.write,
        )
        assertEquals(listOf("old"), plan.remove)
    }

    @Test fun nothingIsDeletedWithoutAFullLoadOrIntoAnEmptyCatalogue() = runTest {
        assertEquals(emptyList<String>(), engine.materialCatalogueWrites(storedItems, nextItems, loaded = false)!!.remove)
        val empty = engine.materialCatalogueWrites(storedItems, emptyList(), loaded = true)!!
        assertEquals(MaterialCatalogueWritePlan(emptyList(), emptyList()), empty)
    }
}
