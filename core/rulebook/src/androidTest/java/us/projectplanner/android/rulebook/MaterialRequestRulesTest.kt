package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The materials quote and order wrappers (MaterialRequestRules.kt, parity A49) answer from the real packed rulebook:
 * who may send (`canSendMaterialOrders`), to whom (`materialOrderRecipientCheck`, `MATERIAL_ORDER_TYPED_RECIPIENTS_MAX`
 * and its message), the line's next status (`materialSendStatusUpdate`) and the stored send record
 * (`materialSendRecordCreateDocument`), each with the fields stored as Timestamps. iOS twins: the `CanonicalBusinessEngine` wrappers of the same names
 * (`Rulebook+MaterialOrderAccess.swift`, `Rulebook+OperationsDocuments.swift`).
 */
@RunWith(AndroidJUnit4::class)
class MaterialRequestRulesTest {
    private val engine get() = TestEngine.engine

    private fun role(admin: Boolean = false, manager: Boolean = false, operative: Boolean = false) = JsonObject(
        mapOf(
            "isSuperAdmin" to JsonPrimitive(false), "isAdmin" to JsonPrimitive(admin), "isManager" to JsonPrimitive(manager),
            "isOperativeMode" to JsonPrimitive(operative),
        ),
    )

    @Test fun adminsAndManagersSendOperativesDoNot() = runTest {
        assertEquals(true, engine.canSendMaterialOrders(role(admin = true)))
        assertEquals(true, engine.canSendMaterialOrders(role(manager = true)))
        assertEquals(false, engine.canSendMaterialOrders(role(operative = true)))
        assertEquals("Only admins and managers can send quotes and orders.", engine.materialOrderSendRefusedMessage())
    }

    @Test fun theRecipientCheckGivesTheAddressesOnceAndNeverTheSender() = runTest {
        val check = engine.materialOrderRecipientCheck(
            recipients = listOf(" Sam@Supplies.test ", "one@other.test", "sam@supplies.test", "ada@org.test"),
            savedContactEmails = listOf("sam@supplies.test"),
            senderEmail = "Ada@org.test",
        )!!
        assertTrue(check.ok)
        assertEquals(listOf("sam@supplies.test"), check.saved)
        assertEquals(listOf("one@other.test"), check.typed)
        assertTrue(check.self)
        assertEquals(listOf("sam@supplies.test", "one@other.test"), check.to)
    }

    /** The two addresses of one person are one key, as the send record leaves a refused address out. */
    @Test fun anAddressIsOneRecipientInAnySpelling() = runTest {
        assertEquals(listOf("one@other.test", "one@other.test", ""), engine.materialRecipientEmailKeys(listOf(" One@Other.test ", "one@other.test", " ")))
        assertEquals(emptyList<String>(), engine.materialRecipientEmailKeys(emptyList()))
    }

    @Test fun theRecipientCheckRefusesInItsOwnWords() = runTest {
        val max = engine.materialOrderTypedRecipientsMax()!!
        assertEquals(3, max)
        val tooMany = engine.materialOrderRecipientCheck((0..max).map { "p$it@x.test" }, emptyList(), null)!!
        assertFalse(tooMany.ok)
        assertEquals("too_many_typed", tooMany.reason)
        assertEquals(engine.materialOrderTypedRecipientsMessage(), tooMany.message)
        val none = engine.materialOrderRecipientCheck(emptyList(), emptyList(), "ada@org.test")!!
        assertEquals("Choose a wholesaler contact or add an email address.", none.message)
        assertEquals(none.message, engine.materialOrderNoRecipientMessage())
        val invalid = engine.materialOrderRecipientCheck(listOf("not an email"), emptyList(), null)!!
        assertEquals("invalid", invalid.reason)
    }

    @Test fun anOrderMakesALineOrderedAndAQuoteNeverDowngradesIt() = runTest {
        val now = 1796900000000L
        assertEquals("ordered", engine.materialSendStatusUpdate("draft", "order", now)!!.set["status"]!!.jsonPrimitive.content)
        assertEquals("sentForQuote", engine.materialSendStatusUpdate("draft", "quote", now)!!.set["status"]!!.jsonPrimitive.content)
        val quoted = engine.materialSendStatusUpdate("ordered", "quote", now)!!
        assertEquals(setOf("status", "lastSentRequestType", "lastSentAt"), quoted.set.keys)
        assertEquals("ordered", quoted.set["status"]!!.jsonPrimitive.content)
        assertEquals("Quote", quoted.set["lastSentRequestType"]!!.jsonPrimitive.content)
        assertEquals(now, quoted.set["lastSentAt"]!!.jsonPrimitive.content.toDouble().toLong())
        assertEquals(listOf("lastSentAt"), quoted.timestampFields)
    }

    @Test fun theSendRecordKeepsADeliveryOnlyOnAnOrder() = runTest {
        fun input(type: String) = JsonObject(
            mapOf(
                "id" to JsonPrimitive("r1"), "projectId" to JsonPrimitive("j1"), "requestType" to JsonPrimitive(type),
                "sentAt" to JsonPrimitive(1796900000000L), "sentBy" to JsonPrimitive("Ada Admin"),
                "recipients" to JsonArray(listOf(JsonObject(mapOf(
                    "name" to JsonPrimitive("One Off"), "email" to JsonPrimitive("one@other.test"), "wholesalerName" to JsonNull,
                )))),
                "lines" to JsonArray(listOf(JsonObject(mapOf(
                    "materialId" to JsonPrimitive("m1"), "name" to JsonPrimitive("Pipe"), "quantity" to JsonPrimitive(2),
                    "unit" to JsonPrimitive("Length"), "brand" to JsonPrimitive("Custom"), "quantityText" to JsonPrimitive("2no lengths"),
                )))),
                "materialsDate" to JsonPrimitive(1796860800000L), "deliveryRequiredAt" to JsonPrimitive(1796976000000L),
            ),
        )
        val written = engine.materialSendRecordCreateDocument(input("order"))!!
        assertEquals(listOf("sentAt", "materialsDate", "deliveryRequiredAt"), written.timestampFields)
        val order = written.set
        assertEquals("Order", order["requestType"]!!.jsonPrimitive.content)
        assertEquals(1796976000000L, order["deliveryRequiredAt"]!!.jsonPrimitive.content.toDouble().toLong())
        val writtenQuote = engine.materialSendRecordCreateDocument(input("quote"))!!
        assertEquals(listOf("sentAt", "materialsDate"), writtenQuote.timestampFields)
        val quote = writtenQuote.set
        assertEquals("Quote", quote["requestType"]!!.jsonPrimitive.content)
        assertNull(quote["deliveryRequiredAt"])
        // No wholesaler for a one-off, and the legacy "Custom" brand is none.
        val recipient = (quote["recipients"] as JsonArray).single() as JsonObject
        assertNull(recipient["wholesalerName"])
        val line = (quote["lines"] as JsonArray).single() as JsonObject
        assertNull(line["brand"])
        assertEquals("2no lengths", line["quantityText"]!!.jsonPrimitive.content)
    }
}
