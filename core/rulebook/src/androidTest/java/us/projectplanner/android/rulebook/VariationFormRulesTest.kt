package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The variation form's rules of 1.190.0 (VariationFormRules.kt) against the packed rulebook: web's own contract cases. */
@RunWith(AndroidJUnit4::class)
class VariationFormRulesTest {
    private val engine get() = TestEngine.engine

    private data class Case(val name: String, val input: JsonElement, val expected: JsonElement)

    private fun contract(function: String, count: Int): List<Case> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }
            .map { Case(it.getValue("name").jsonPrimitive.content, it.getValue("input"), it.getValue("expected")) }
            .also { assertEquals("$function cases", count, it.size) }

    @Test fun aNewLabourLineOpensWithAFullDay() = runTest {
        for (case in contract("variationNewLabourHours", 2)) {
            val buttons = case.input.jsonArray.map { VariationHourShortcut(it.jsonObject.getValue("label").jsonPrimitive.content, it.jsonObject.getValue("hours").jsonPrimitive.double) }
            assertEquals(case.name, case.expected.jsonPrimitive.double, engine.variationNewLabourHours(buttons))
        }
        // Working hours not known: no buttons, so the hours are typed.
        val buttons = engine.variationHourShortcuts(null, "2026-12-01")!!
        assertEquals("no buttons, an empty box", 0.0, engine.variationNewLabourHours(buttons))
    }

    @Test fun hoursAreWrittenInOneWay() = runTest {
        val cases = contract("variationHoursText", 4)
        // 1.190.0 (point 25): never rounded to one figure.
        assertEquals("7.25", engine.variationHoursText(7.25))
        for (case in cases) assertEquals(case.name, case.expected.jsonPrimitive.content, engine.variationHoursText(case.input.jsonPrimitive.double))
        assertEquals(cases.map { it.expected.jsonPrimitive.content }, engine.variationHoursTextEach(cases.map { it.input.jsonPrimitive.double }))
        assertEquals(emptyList<String>(), engine.variationHoursTextEach(emptyList()))
    }

    @Test fun theMaterialsOfferedWhileANameIsTyped() = runTest {
        for (case in contract("variationMaterialSuggestions", 7)) {
            val input = case.input.jsonObject
            val want = case.expected.jsonArray.map { VariationMaterialSuggestion(it.jsonObject.getValue("name").jsonPrimitive.content, it.jsonObject.getValue("unit").jsonPrimitive.content) }
            assertEquals(case.name, want, engine.variationMaterialSuggestions(input.getValue("typed").jsonPrimitive.content, input.getValue("catalogue").jsonArray.map { it.jsonObject }))
        }
        // The rows the app holds are the catalogue reader's.
        val item = JsonObject(mapOf("name" to JsonPrimitive("Cable clips"), "defaultUnit" to JsonPrimitive("Box")))
        val row = engine.parseMaterialCatalogue(listOf(StoredDocument("c1", item)))!!.single()
        assertEquals(listOf(VariationMaterialSuggestion("Cable clips", "box")), engine.variationMaterialSuggestions("clips", listOf(row)))
    }
}
