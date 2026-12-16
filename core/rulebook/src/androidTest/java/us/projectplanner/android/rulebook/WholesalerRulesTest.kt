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
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wholesaler editor wrappers (WholesalerRules.kt, parity A51) answer from the real packed rulebook: RULEBOOK §1
 * (`parseWholesalerDocument`'s primary contact, `mergeStoredRows`, `wholesalerWriteFields`). Each expected value is what
 * the packed `canonical-business.js` 1.125.0 answered under node.
 */
@RunWith(AndroidJUnit4::class)
class WholesalerRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val stored = obj(
        """{"id":"w2","name":"Bolt Trade","address":"1 High Street","primaryContactId":"C1",
           "contacts":[{"id":"C1","name":"Al","email":"al@bolt.test","isPrimary":true,"phone":"07","createdAt":{"seconds":100,"nanoseconds":5},"webNote":"kept"}]}""",
    )

    @Test fun thePrimaryIsTheOneFlaggedElseTheFirst() = runTest {
        val flagged = obj("""{"name":"draft","contacts":[{"id":"a","name":"A","email":"a@x.test","isPrimary":false},{"id":"b","name":"B","email":"b@x.test","isPrimary":true}]}""")
        assertEquals(JsonPrimitive("b"), engine.parseWholesaler("draft", flagged)!!["primaryContactId"])
        val none = obj("""{"name":"draft","contacts":[{"id":"a","name":"A","email":"a@x.test","isPrimary":false},{"id":"b","name":"B","email":"b@x.test","isPrimary":false}]}""")
        assertEquals(JsonPrimitive("a"), engine.parseWholesaler("draft", none)!!["primaryContactId"])
        assertNull("no name: rejected", engine.parseWholesaler("draft", obj("""{"name":""}""")))
    }

    @Test fun aContactKeepsWhatOthersStoredOnIt() = runTest {
        val next = listOf(obj("""{"id":"C1","name":"Al","email":"al@bolt.test","isPrimary":true,"phone":"","createdAt":null}"""))
        val merged = engine.mergeStoredRows(stored["contacts"], next)!!.single()
        assertEquals(JsonPrimitive(""), merged["phone"])
        assertEquals(JsonPrimitive("kept"), merged["webNote"])
        assertEquals(obj("""{"seconds":100,"nanoseconds":5}"""), merged["createdAt"])
    }

    @Test fun onlyWhatChangedIsWrittenAndTheContactsGoWithThePrimary() = runTest {
        val contacts = stored["contacts"] as JsonArray
        val tradeOnly = JsonObject(stored + mapOf("trade" to JsonPrimitive("Electrical"), "address" to JsonNull))
        assertEquals(obj("""{"set":{"trade":"Electrical"},"remove":["address"]}"""), engine.wholesalerWriteFields(stored, tradeOnly))
        val newPrimary = JsonObject(stored + ("primaryContactId" to JsonPrimitive("C9")))
        val write = engine.wholesalerWriteFields(stored, newPrimary) as JsonObject
        assertEquals(JsonObject(mapOf("contacts" to contacts, "primaryContactId" to JsonPrimitive("C9"))), write["set"])
        val created = engine.wholesalerWriteFields(null, obj("""{"id":"w1","name":"Acme","contacts":[],"primaryContactId":null,"trade":null}""")) as JsonObject
        assertEquals(obj("""{"id":"w1","name":"Acme","contacts":[]}"""), created["set"])
    }
}
