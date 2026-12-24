package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The sub contractor editors' wrappers against the real packed rulebook (RULEBOOK §30, 1.156.0). */
@RunWith(AndroidJUnit4::class)
class SubcontractorFormRulesTest {
    private val engine get() = TestEngine.engine
    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val firms = listOf(
        obj("""{"id":"b","name":"bolt Ltd","subcontractorType":"Electrical","contacts":[]}"""),
        obj("""{"id":"a","name":"Acme","subcontractorType":"Roofing","contacts":[]}"""),
        obj("""{"id":"c","name":"Cable Co","subcontractorType":"Electrical","contacts":[]}"""),
    )

    @Test fun theListItsTradesAndItsSearch() = runTest {
        suspend fun shown(trade: String?, query: String) = engine.subcontractorFirmsPage(firms, trade, query)!!.firms.map { it.text("id") }
        val page = engine.subcontractorFirmsPage(firms, null, "")!!
        assertEquals("All", page.allTrades)
        assertEquals(listOf("Electrical", "Roofing"), page.trades)
        assertEquals(page.trades, engine.subcontractorTrades(firms))
        assertEquals(listOf("a", "b", "c"), shown(null, ""))
        assertEquals(listOf("b", "c"), shown("Electrical", ""))
        assertEquals(listOf("a"), shown(null, "roof"))
        assertEquals(emptyList<String>(), shown("Electrical", "acme"))
    }

    @Test fun whatMayBeSaved() = runTest {
        assertEquals(true, engine.subcontractorFirmReady("Acme", "Roofing"))
        assertEquals(false, engine.subcontractorFirmReady("Acme", " "))
        assertEquals(true, engine.subcontractorContactReady("Dee", "Dale"))
        assertEquals(false, engine.subcontractorContactReady("Dee", ""))
        assertEquals(listOf("Finance", "Contract Manager", "Project Manager", "Site Manager", "Supervisor", "Installer"), engine.subcontractorContactPositions())
        assertEquals("Installer", engine.subcontractorDefaultPosition())
        assertEquals("Mary" to "Ann Lee", engine.subcontractorContactNameParts("Mary Ann Lee"))
        assertEquals("" to "", engine.subcontractorContactNameParts(""))
    }

    @Test fun anOperativeIntoItsPlace() = runTest {
        val form = SubcontractorContactForm("n1", " Dee ", "Dale", " dee@x.test", "", "", " ")
        val dee = engine.subcontractorContactFields(form, 5_000) as JsonObject
        assertEquals("Dee Dale", dee.text("name"))
        assertEquals("Installer", dee.text("position"))
        assertEquals(JsonNull, dee["tradeType"])
        assertEquals(JsonPrimitive(5_000), dee["createdAtMs"])
        assertEquals(JsonNull, engine.subcontractorContactFields(form.copy(lastName = ""), 5_000))
        val list = engine.subcontractorContactsWith(listOf(dee), obj("""{"id":"n2","name":"Eve"}"""))!!
        assertEquals(listOf("n1", "n2"), list.map { it.text("id") })
        assertEquals(listOf("Dee D", "Eve"), engine.subcontractorContactsWith(list, obj("""{"id":"n1","name":"Dee D"}"""))!!.map { it.text("name") })
    }

    @Test fun newTradesJoinTheCompanysList() = runTest {
        val stored = obj("""{"trades":["Electrical"]}""")
        val answer = engine.tradeTypeInventoryWriteFields(stored, listOf("ELECTRICAL", " Dryliner ", ""))!!.value!!
        assertEquals(listOf("Electrical", "Dryliner"), answer["trades"]!!.jsonArray.map { (it as JsonPrimitive).content })
        assertEquals("only the trades are written", setOf("trades"), answer.keys)
        assertNull("nothing new", engine.tradeTypeInventoryWriteFields(stored, listOf("electrical"))!!.value)
        assertEquals(setOf("trades"), engine.tradeTypeInventoryWriteFields(null, listOf("Roofing"))!!.value!!.keys)
        assertEquals("tradeTypeInventory", engine.textConstant("TRADE_TYPE_INVENTORY_DOCUMENT_ID"))
    }

    @Test fun anEditKeepsAnOperativeAddedElsewhere() = runTest {
        val stored = obj("""{"id":"f1","name":"Bolt","subcontractorType":"Electrical","contacts":[{"id":"c1","name":"Al Ash","webNote":"kept"},{"id":"c2","name":"Cy Cole"}]}""")
        val al = obj("""{"id":"c1","name":"Al Ash","email":"","contactNumber":"","position":"Installer","tradeType":null,"createdAtMs":null}""")
        val firm = JsonObject(obj("""{"id":"f1","name":"Bolt","subcontractorType":"Electrical","website":"","address":""}""") + ("contacts" to kotlinx.serialization.json.JsonArray(listOf(JsonObject(al + ("email" to JsonPrimitive("al@x.test")))))))
        val answer = engine.subcontractorFirmFields(firm, 5_000, stored["contacts"]!!.jsonArray, listOf(al))!!.value!!
        assertEquals(listOf("createdAt", "updatedAt"), answer.timestampFields)
        assertEquals(listOf("createdAt"), answer.contactTimestampFields)
        val write = engine.subcontractorWriteFields(stored, JsonObject(answer.fields - "updatedAt"))!!["set"]!!.jsonObject
        assertEquals(setOf("contacts"), write.keys)
        val rows = write["contacts"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("al@x.test", null), rows.map { it.text("email") })
        assertEquals("kept", rows.first().text("webNote"))
        assertNull("no name, no firm", engine.subcontractorFirmFields(JsonObject(firm + ("name" to JsonPrimitive(" "))), 5_000, null, null)!!.value)
    }
}
