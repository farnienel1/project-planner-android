package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Known issues #112 and #113: what the one `resolveOrganizationCurrency` wrapper and `activePaymentRunSummary` send to
 * the rulebook, and that they hand its answer back unchanged.
 */
class CurrencyAndPaymentRunArgsTest {
    /** Answers every call with [answer] (null: no answer) and records what was sent. */
    private class Recording(private val answer: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            asked += it
            if (answer != null) RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("test: ${it.function}")
        }
    }

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    // #112: the same JSON the deleted `organizationCurrencyCode` (VariationRules.kt) sent: `[organization]`, or `[{}]`.
    @Test fun theCurrencyWrapperSendsTheOrganisationDocument() = runTest {
        val engine = Recording(JsonPrimitive("EUR"))
        val organization = obj("""{"currencyCode":"eur","countryCode":"IE"}""")
        assertEquals("EUR", engine.resolveOrganizationCurrency(organization))
        assertEquals(RuleCall("resolveOrganizationCurrency", JsonArray(listOf(organization))), engine.asked.single())
    }

    @Test fun noOrganisationDocumentIsSentAsAnEmptyObject() = runTest {
        val engine = Recording(JsonPrimitive("GBP"))
        assertEquals("GBP", engine.resolveOrganizationCurrency(null))
        assertEquals(JsonArray(listOf(JsonObject(emptyMap()))), engine.asked.single().args)
    }

    @Test fun noCurrencyAnswerIsNull() = runTest {
        assertNull(Recording(null).resolveOrganizationCurrency(obj("{}")))
        assertNull(Recording(JsonNull).resolveOrganizationCurrency(obj("{}")))
    }

    // #113: now goes as ISO-8601 UTC, as iOS `isoString(from: now)` (Rulebook+OrganisationSettings.swift :223).
    @Test fun thePaymentRunIsAskedWithNowAsAnIsoString() = runTest {
        val summary = obj(
            """{"notConfigured":false,"start":"2026-12-01","end":"2026-12-15","payDate":"2026-12-20","label":"Tue 1 Dec – Tue 15 Dec · paid Sun 20 Dec"}""",
        )
        val engine = Recording(summary)
        val invoicing = obj("""{"paymentRunMode":"date_ranges","paymentRunDateRanges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}]}""")
        assertEquals(summary, engine.activePaymentRunSummary(invoicing, "2026-12-12T10:00:00Z", "Europe/London"))
        assertEquals(
            RuleCall(
                "activePaymentRunSummary",
                JsonArray(listOf(invoicing, JsonPrimitive("2026-12-12T10:00:00Z"), JsonPrimitive("Europe/London"))),
            ),
            engine.asked.single(),
        )
        val now = engine.asked.single().args[1] as JsonPrimitive
        assertEquals(true, now.isString)
    }

    @Test fun noInvoicingIsSentAsNullAndNoAnswerIsNull() = runTest {
        val engine = Recording(null)
        assertNull(engine.activePaymentRunSummary(null, "2026-12-12T10:00:00Z", "Europe/London"))
        assertEquals(JsonArray(listOf(JsonNull, JsonPrimitive("2026-12-12T10:00:00Z"), JsonPrimitive("Europe/London"))), engine.asked.single().args)
    }
}
