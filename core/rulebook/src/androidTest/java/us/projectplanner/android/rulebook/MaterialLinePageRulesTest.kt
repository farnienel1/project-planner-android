package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The wrappers of a job's material lines and of adding to the catalogue (MaterialLinePageRules.kt, parity A48, A50) answer from the real packed rulebook (RULEBOOK §28). */
@RunWith(AndroidJUnit4::class)
class MaterialLinePageRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val admin = obj("""{"permissions":{"adminAccess":true},"firstName":"Site","surname":"Lead"}""")
    private val operative = obj("""{"permissions":{"operativeMode":true},"firstName":"Ollie","surname":"Op","email":"ollie@example.test"}""")

    private val lines = listOf(
        obj("""{"addedByUserId":"ollie","addedBy":"Someone"}"""),
        obj("""{"addedByUserId":"nina","addedBy":"Ollie Op"}"""),
        obj("""{"addedBy":"ollie op"}"""),
        obj("""{"addedByUserId":"","addedBy":"OLLIE@example.test"}"""),
        obj("""{"addedBy":"Nina New"}"""),
        obj("""{}"""),
    )

    @Test fun anOperativeChangesTheirOwnLinesAndAnAdminAny() = runTest {
        assertEquals(listOf(true, false, true, true, false, false), engine.canManageMaterialLines("ollie", operative, null, lines))
        assertEquals(List(6) { true }, engine.canManageMaterialLines("ada", admin, null, lines))
        assertEquals("the account's own email", listOf(true), engine.canManageMaterialLines("ollie", JsonObject(operative - "email"), "ollie@example.test", listOf(lines[3])))
        assertEquals(emptyList<Boolean>(), engine.canManageMaterialLines("ollie", operative, null, emptyList()))
    }

    @Test fun theDayTheListOpensOn() = runTest {
        suspend fun day(vararg keys: String) = engine.materialsNearestDayWithLines(keys.toList(), "2026-12-08")!!.value
        assertEquals("2026-12-08", day("2026-12-08", "2026-12-09"))
        assertEquals("2026-12-10", day("2026-12-10", "2026-12-15"))
        assertEquals("the earlier of two as near", "2026-12-06", day("2026-12-06", "2026-12-10"))
        assertNull(day())
    }

    @Test fun aSecondOfTheSameNameAndCodeIsFound() = runTest {
        val cable = obj("""{"id":"c1","name":"Cable","productCode":"C1"}""")
        assertEquals("c1", engine.materialCatalogueDuplicate(" cable ", "c1", listOf(cable))!!.value?.text("id"))
        assertNull(engine.materialCatalogueDuplicate("Cable", "", listOf(cable))!!.value)
        assertEquals("\"Cable\" with code \"C1\" is already in your catalogue. Add anyway?", engine.materialCatalogueDuplicateMessage("Cable", "C1"))
    }

    @Test fun theCategoriesAlreadyUsed() = runTest {
        val used = listOf("Electrical", "Plumbing", "Fixings", "Electrical")
        assertEquals(listOf("Electrical", "Fixings", "Plumbing"), engine.materialCategoryChips(used, ""))
        assertEquals(listOf("Plumbing"), engine.materialCategoryChips(used, "plu"))
        assertEquals(emptyList<String>(), engine.materialCategoryChips(used, "zz"))
    }

    /** Reel, Coil and Pack join as themselves; someone who does not keep the catalogue adds nothing. */
    @Test fun aTypedLineJoinsTheCatalogueWithItsOwnUnit() = runTest {
        val role = engine.taskViewerRole(admin)!!
        for (unit in listOf("Reel", "Coil", "Pack")) {
            val line = engine.materialLineFields(
                obj("""{"id":"m1","projectId":"job1","quantity":3,"orderUnit":"$unit","contentAmount":null,"contentMeasure":null,"material":"Glue","dayKey":"2026-12-21","status":"draft","category":"Fixings"}"""),
                "Europe/London",
            )!!
            val item = engine.materialCatalogueItemFromLine(line, emptyList(), role, "new1", 1_797_811_200_000, "ada", "Site Lead")!!.value!!
            assertEquals("new1", item.documentId)
            assertEquals(unit, item.set.text("orderUnit"))
            assertEquals("Fixings", item.set.text("category"))
            assertEquals("ada", item.set.text("createdByUserId"))
            assertEquals(listOf("createdAt"), item.timestampFields)

            val held = JsonObject(mapOf("id" to JsonPrimitive("c1"), "name" to JsonPrimitive("glue"), "productCode" to JsonNull))
            assertNull("already there", engine.materialCatalogueItemFromLine(line, listOf(held), role, "new1", 0, "ada", "Site Lead")!!.value)
            val operativeRole = engine.taskViewerRole(operative)!!
            assertNull("an operative", engine.materialCatalogueItemFromLine(line, emptyList(), operativeRole, "new1", 0, "ollie", "Ollie Op")!!.value)
        }
    }
}
