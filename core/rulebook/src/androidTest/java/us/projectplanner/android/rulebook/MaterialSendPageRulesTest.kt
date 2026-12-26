package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /** The contract's own "Draft ready to send" (1.187.0): the nearest day with a draft, only its drafts, and no day chosen. */
    @Test fun everyDraftBannerSampleAnswersAsTheContract() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.contentOrNull == "materialDraftSend" }
        assertTrue("samples: ${samples.size}", samples.size >= 4)
        assertTrue("one has no day chosen", samples.any { it.getValue("input").jsonObject["selectedDayKey"] is JsonNull })
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            val expected = sample.getValue("expected").jsonObject
            assertEquals(
                sample.getValue("name").jsonPrimitive.content,
                MaterialDraftSend(
                    show = expected.getValue("show").jsonPrimitive.boolean,
                    dayKey = expected.getValue("dayKey").jsonPrimitive.content,
                    lineIds = expected.getValue("lineIds").jsonArray.map { it.jsonPrimitive.content },
                ),
                engine.materialDraftSend(input.getValue("lines").jsonArray.map { it.jsonObject }, input["selectedDayKey"]?.jsonPrimitive?.contentOrNull),
            )
        }
    }

    @Test fun theHeadingOfTheLinesWithNoDay() = runTest { assertEquals("No date", engine.materialNoDateText()) }

    /** "Draft ready to send" (1.169.0, P692): a draft on any day shows it, and it goes to that day with only the draft ticked. */
    @Test fun theDraftBannerAndWhatItOpens() = runTest {
        fun line(id: String, day: String, status: String) =
            JsonObject(mapOf("id" to JsonPrimitive(id), "dayKey" to JsonPrimitive(day), "status" to JsonPrimitive(status), "material" to JsonPrimitive("Cable")))
        val draft = listOf(line("m1", "2026-12-08", "ordered"), line("m2", "2026-12-08", "sentForQuote"), line("m3", "2026-12-15", "draft"))
        assertEquals(MaterialDraftSend(true, "2026-12-15", listOf("m3")), engine.materialDraftSend(draft, "2026-12-08"))
        assertEquals(MaterialDraftSend(true, "2026-12-15", listOf("m3")), engine.materialDraftSend(draft, "2026-12-07"))
        // A draft with no day is in no day's list: the chosen day stays and nothing is ticked.
        val undated = JsonObject(line("m4", "", "draft") + ("dayKey" to JsonNull))
        assertEquals(MaterialDraftSend(true, "2026-12-08", emptyList()), engine.materialDraftSend(draft.dropLast(1) + undated, "2026-12-08"))
        assertEquals(false, engine.materialDraftSend(draft.dropLast(1), "2026-12-08")!!.show)
        assertEquals(false, engine.materialDraftSend(emptyList(), "2026-12-08")!!.show)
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
