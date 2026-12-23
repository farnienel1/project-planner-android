package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The sign beside Add user's rate boxes (owner's request of 23 Dec 2026). The canned answers are the real rulebook's
 * (1.143.0, run with node): `resolveOrganizationCurrency({ currency: "EUR" })` → "EUR", `({})` → "GBP";
 * `currencySymbol("EUR")` → "€", `("GBP")` → "£".
 */
class AddUserCurrencySymbolTest {
    private class Canned(private val answers: Map<Pair<String, JsonArray>, String>) : RulebookEngine {
        val asked = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function
            return answers[function to args]?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private val euro = JsonObject(mapOf("currency" to JsonPrimitive("EUR")))
    private val plain = JsonObject(emptyMap())
    private fun args(vararg values: kotlinx.serialization.json.JsonElement) = JsonArray(values.toList())

    private val real = Canned(
        mapOf(
            ("resolveOrganizationCurrency" to args(euro)) to "EUR",
            ("resolveOrganizationCurrency" to args(plain)) to "GBP",
            ("currencySymbol" to args(JsonPrimitive("EUR"))) to "€",
            ("currencySymbol" to args(JsonPrimitive("GBP"))) to "£",
        ),
    )

    @Test fun theOrganisationsCurrencyGivesItsSign() = runTest {
        assertEquals("€", real.organizationCurrencySymbolOrBlank(euro))
        assertEquals("£", real.organizationCurrencySymbolOrBlank(plain))
    }

    @Test fun beforeTheOrganisationHasLoadedNoSignAndNoQuestion() = runTest {
        assertEquals("", real.organizationCurrencySymbolOrBlank(null))
        assertEquals(emptyList<String>(), real.asked)
    }

    @Test fun noAnswerShowsNoSignRatherThanAGuess() = runTest {
        assertEquals("", Canned(emptyMap()).organizationCurrencySymbolOrBlank(euro))
        val noSymbol = Canned(mapOf(("resolveOrganizationCurrency" to args(euro)) to "EUR"))
        assertEquals("", noSymbol.organizationCurrencySymbolOrBlank(euro))
    }
}
