package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wholesaler editor wrappers (WholesalerRules.kt, parity A51) answer from the real packed rulebook: RULEBOOK §1
 * (`parseWholesalerDocument`'s primary contact, `wholesalerWriteFields`) and §28 (1.128.0: `wholesalerFields`, P68 a;
 * `canManageWholesalers`, P256). Each expected value is what the packed `canonical-business.js` 1.128.0 answered under
 * node; an edit with the firm as opened (1.174.0) is the contract's own samples.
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

    private fun JsonObject.millis(key: String): Long? = (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong()

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /**
     * `wholesalerFields` with the stored contacts as stored: the complete contacts and a stored one without a name stay,
     * an incomplete new one is dropped, the first ticked is primary, a stored contact keeps its `createdAt` and the field
     * web wrote, a new one gets now, a cleared mobile is ''.
     */
    @Test fun wholesalerFieldsKeepsTheStoredRowsAndPicksThePrimary() = runTest {
        val storedContacts = Json.parseToJsonElement(
            """[{"id":"C1","name":"Al","email":"al@bolt.test","isPrimary":true,"phone":"07","createdAt":{"seconds":100,"nanoseconds":5000000},"webNote":"kept"},
                {"id":"C2","name":"","email":"old@bolt.test","createdAt":{"seconds":200,"nanoseconds":0}}]""",
        )
        val input = obj(
            """{"name":" Bolt ","trade":"","address":" 1 High St ","accountNumber":"","contacts":[
                {"id":"C1","name":"Al","email":"al@bolt.test","phone":"","isPrimary":false},
                {"id":"C2","name":"","email":"old@bolt.test","phone":"","isPrimary":false},
                {"id":"n1","name":"Cy","email":"cy@bolt.test","phone":" 07 ","isPrimary":true},
                {"id":"n2","name":"Di","email":"","phone":"","isPrimary":false}]}""",
        )
        val answer = engine.wholesalerFields(input, storedContacts, "2026-12-17T10:00:00Z")!!
        assertNull(answer.error)
        assertEquals(listOf("createdAt"), answer.contactTimestampFields)
        val fields = answer.fields!!
        assertEquals("Bolt", fields.str("name"))
        assertEquals("1 High St", fields.str("address"))
        assertEquals(JsonNull, fields["trade"])
        assertEquals(JsonNull, fields["accountNumber"])
        assertEquals("n1", fields.str("primaryContactId"))
        val contacts = (fields["contacts"] as JsonArray).map { it as JsonObject }
        assertEquals(listOf("C1", "C2", "n1"), contacts.map { it.str("id") })
        val (al, c2, cy) = contacts
        assertEquals(100_005L, al.millis("createdAt"))
        assertEquals("kept", al.str("webNote"))
        assertEquals("", al.str("phone"))
        assertEquals(JsonPrimitive(false), al["isPrimary"])
        assertEquals(200_000L, c2.millis("createdAt"))
        assertEquals(1_797_501_600_000L, cy.millis("createdAt"))
        assertEquals("07", cy.str("phone"))
        assertEquals(JsonPrimitive(true), cy["isPrimary"])
    }

    @Test fun wholesalerFieldsRefusesInItsOwnWords() = runTest {
        val noName = engine.wholesalerFields(obj("""{"name":" ","contacts":[{"id":"a","name":"A","email":"a@x.test"}]}"""), null, "2026-12-17T10:00:00Z")!!
        assertNull(noName.fields)
        assertEquals("Add the wholesaler’s name.", noName.error)
        val noContact = engine.wholesalerFields(obj("""{"name":"Bolt","contacts":[{"id":"n2","name":"Di","email":"","phone":"","isPrimary":false}]}"""), null, "2026-12-17T10:00:00Z")!!
        assertNull(noContact.fields)
        assertEquals("Add at least one contact with name and email.", noContact.error)
        assertTrue(noContact.contactTimestampFields.isEmpty())
    }

    /**
     * Asked about one contact alone, as the editor asks before it saves (web `wholesalerContactRefusal`, 1.203.0): a stored
     * contact's email cleared, or a new one with no email, is refused in the contact words; one untouched is not, nor one
     * stored without an email from before.
     */
    @Test fun oneContactAloneIsRefusedWhenASaveWouldLeaveItOut() = runTest {
        val al = """{"id":"C1","name":"Al","email":"al@bolt.test","phone":"","isPrimary":true}"""
        val old = """{"id":"C2","name":"Old","email":"","phone":"","isPrimary":false}"""
        val storedRows = Json.parseToJsonElement("[$al,$old]")
        val edit = WholesalerEditContext("w2", obj("""{"name":"Bolt","contacts":[$al,$old]}"""), JsonPrimitive("C1"))
        suspend fun error(contact: String): String? {
            val answer = engine.wholesalerFields(obj("""{"name":"Bolt","contacts":[$contact]}"""), storedRows, "2026-12-27T10:00:00Z", edit)
            assertNotNull(contact, answer)
            return answer!!.error
        }
        val refused = "Add at least one contact with name and email."
        assertEquals(refused, error(al.replace("al@bolt.test", "")))
        assertEquals(refused, error("""{"id":"n1","name":"Bob","email":"","phone":"","isPrimary":false}"""))
        assertNull(error(al))
        assertNull(error(old))
        assertNull("stored without an email, its name changed", error(old.replace("Old", "Older")))
    }

    private fun contractSamples() = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.text("function") == "wholesalerFields" }

    /**
     * Every contract sample of `wholesalerFields` Android can ask, through the wrapper: a new firm's, and an edit's with
     * the firm as opened, its id and the stored primary contact (1.174.0, "both people's changes stay"). Not
     * `contactsOptional` (the iPhone's screens only), nor a `wholesalerId` without `opened`, which Android never sends.
     */
    @Test fun theContractsWholesalerFields() = runTest {
        val samples = contractSamples().filter {
            val context = it.getValue("args").jsonArray[2].jsonObject
            "contactsOptional" !in context && ("wholesalerId" in context) == ("opened" in context)
        }
        assertTrue("the contract has samples of an edit", samples.count { "opened" in it.getValue("args").jsonArray[2].jsonObject } >= 7)
        for (sample in samples) {
            val name = sample.text("name")
            val args = sample.getValue("args").jsonArray
            val context = args[2].jsonObject
            val edit = (context["opened"] as? JsonObject)?.let { WholesalerEditContext(context.str("wholesalerId")!!, it, context["storedPrimaryContactId"]) }
            val answer = engine.wholesalerFields(args[0].jsonObject, args[1], context.str("nowIso")!!, edit)
            assertNotNull(name, answer)
            val expected = sample.getValue("expected").jsonObject
            assertEquals(name, CanonicalJson.write(expected["fields"]), CanonicalJson.write(answer!!.fields))
            assertEquals(name, expected.str("error"), answer.error)
            assertEquals(name, expected.getValue("contactTimestampFields").jsonArray.map { it.jsonPrimitive.content }, answer.contactTimestampFields)
        }
    }

    /**
     * An edit of a contact stored without an id (1.156.0, P290), with the contract's own stored rows: it is found by the id
     * the reader gave it, so its time and the field another app wrote stay, and a contact this sheet did not open stays too.
     */
    @Test fun aContactStoredWithoutAnIdKeepsItsTimeAndFields() = runTest {
        val args = contractSamples().first { it.text("name")!!.startsWith("1.156.0") }.getValue("args").jsonArray
        val input = args[0].jsonObject
        val opened = JsonObject(input + ("contacts" to JsonArray(input.getValue("contacts").jsonArray.map { JsonObject(it.jsonObject - "phone") })))
        val answer = engine.wholesalerFields(input, args[1], "2026-12-22T09:00:00Z", WholesalerEditContext("W1", opened, null))!!
        assertNull(answer.error)
        assertEquals("only the contacts changed", setOf("contacts", "primaryContactId"), answer.fields!!.keys)
        val (sam, al) = (answer.fields!!["contacts"] as JsonArray).map { it as JsonObject }
        assertEquals("DF712060-8DBF-8B1A-8D17-7202D4272CF0", sam.str("id"))
        assertEquals(1_766_000_000_000L, sam.millis("createdAt"))
        assertEquals("1", sam.str("fax"))
        assertEquals("07", sam.str("phone"))
        assertEquals("K2", al.str("id"))
    }

    /** What an edit leaves out is not written: the address a colleague changed stays when only the trade changed here. */
    @Test fun aBoxNobodyHereChangedIsNotWritten() = runTest {
        val changed = JsonObject(stored + mapOf("address" to JsonPrimitive("5 Side Street"), "trade" to JsonPrimitive("Fixings")))
        val opened = obj(
            """{"name":"Bolt Trade","address":"1 High Street","trade":"Fixings","accountNumber":"",
                "contacts":[{"id":"C1","name":"Al","email":"al@bolt.test","phone":"07","isPrimary":true}]}""",
        )
        val edit = WholesalerEditContext("w2", opened, changed["primaryContactId"])
        val fields = engine.wholesalerFields(JsonObject(opened + ("trade" to JsonPrimitive("Electrical"))), changed["contacts"], "2026-12-17T10:00:00Z", edit)!!.fields!!
        assertTrue("address" !in fields)
        assertEquals(JsonPrimitive("Electrical"), (engine.wholesalerWriteFields(changed, fields) as JsonObject)["set"]!!.jsonObject["trade"])
        assertTrue("address" !in (engine.wholesalerWriteFields(changed, fields) as JsonObject)["set"]!!.jsonObject)
    }

    /** Admins and managers outside operative mode, as web `firestore.rules` `isOrgManagerOrAdmin`. */
    @Test fun adminsAndManagersManageWholesalers() = runTest {
        fun role(user: String) = Json.parseToJsonElement(user)
        val admin = engine.taskViewerRole(role("""{"role":"admin"}""") as JsonObject)!!
        val manager = engine.taskViewerRole(JsonObject(emptyMap()))!!
        val operative = engine.taskViewerRole(role("""{"role":"operative"}""") as JsonObject)!!
        assertEquals(true, engine.canManageWholesalers(admin))
        assertEquals(true, engine.canManageWholesalers(manager))
        assertEquals(false, engine.canManageWholesalers(operative))
        assertEquals(false, engine.canManageWholesalers(JsonNull))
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
