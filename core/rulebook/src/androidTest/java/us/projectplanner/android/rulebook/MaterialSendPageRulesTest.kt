package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The Send list's wrappers against the real engine (RULEBOOK §28; rulebook 1.147.0 / 1.160.0). */
@RunWith(AndroidJUnit4::class)
class MaterialSendPageRulesTest {
    private val engine get() = TestEngine.engine

    private fun row(name: String, email: String) = JsonObject(mapOf("id" to JsonPrimitive(email), "name" to JsonPrimitive(name), "email" to JsonPrimitive(email)))

    @Test fun aTypedNameAndEmail() = runTest {
        assertEquals(TypedRecipient("One Off" to "one@other.test", needsName = false), engine.materialOneOffRecipient(" One Off ", " one@other.test "))
        assertEquals(TypedRecipient(null, needsName = true), engine.materialOneOffRecipient(" ", "one@other.test"))
        assertEquals(TypedRecipient(null, needsName = false), engine.materialOneOffRecipient("One Off", ""))
        assertEquals("Add a name to include this email.", engine.materialOneOffNeedsNameMessage())
    }

    @Test fun oneOffRows() = runTest {
        val three = listOf(row("A", "a@x.test"), row("B", "b@x.test"), row("C", "c@x.test"))
        val replaced = engine.materialOneOffRecipientsWith(three, row("A2", "A@x.test"), emptyList(), null)!!
        assertNull(replaced.message)
        assertEquals(listOf("B", "C", "A2"), replaced.rows.map { it["name"]!!.jsonPrimitive.content })
        val fourth = engine.materialOneOffRecipientsWith(three, row("D", "d@x.test"), emptyList(), "ada@org.test")!!
        assertEquals(engine.materialOrderTypedRecipientsMessage(), fourth.message)
        assertEquals(three, fourth.rows)
        val saved = engine.materialOneOffRecipientsWith(three, row("Sam", "sam@supplies.test"), listOf("sam@supplies.test"), null)!!
        assertNull(saved.message)
        assertEquals(4, saved.rows.size)
    }

    @Test fun quantityFields() = runTest {
        fun line(unit: String, amount: Double?, measure: String?) = JsonObject(mapOf(
            "quantity" to JsonPrimitive(2), "unit" to JsonPrimitive(unit), "orderUnit" to JsonPrimitive(unit),
            "contentAmount" to (amount?.let(::JsonPrimitive) ?: JsonNull), "contentMeasure" to (measure?.let(::JsonPrimitive) ?: JsonNull),
            "material" to JsonPrimitive("Cable"),
        ))
        val fields = engine.materialSendLineQuantityFields(listOf(line("Drum", 50.0, "m"), line("Box", 100.0, "pcs"), line("Each", null, null)))!!
        assertEquals(listOf("50 m", null, null), fields.map { (it["lengthDisplay"] as? JsonPrimitive)?.contentOrNull })
        assertNull("only the quantity fields", fields.first()["material"])
        assertEquals(emptyList<JsonObject>(), engine.materialSendLineQuantityFields(emptyList()))
    }

    @Test fun tryingAgain() = runTest {
        assertEquals(MaterialSendRetryStep.Retry(500), engine.materialSendRetryStep("connection", isOnline = true, retriesSoFar = 0, hasRequestId = true))
        assertEquals(MaterialSendRetryStep.Retry(1_500), engine.materialSendRetryStep("connection", isOnline = true, retriesSoFar = 1, hasRequestId = true))
        assertEquals(MaterialSendRetryStep.Stop("offline"), engine.materialSendRetryStep("connection", isOnline = true, retriesSoFar = 2, hasRequestId = true))
        assertEquals(MaterialSendRetryStep.Stop("offline"), engine.materialSendRetryStep("connection", isOnline = false, retriesSoFar = 0, hasRequestId = true))
        assertEquals(MaterialSendRetryStep.Retry(500), engine.materialSendRetryStep("unconfirmed", isOnline = true, retriesSoFar = 0, hasRequestId = true))
        assertEquals(MaterialSendRetryStep.Stop("unconfirmed"), engine.materialSendRetryStep("unconfirmed", isOnline = true, retriesSoFar = 1, hasRequestId = true))
        assertEquals(MaterialSendRetryStep.Stop("refused"), engine.materialSendRetryStep("refused", isOnline = true, retriesSoFar = 0, hasRequestId = true))
    }
}
