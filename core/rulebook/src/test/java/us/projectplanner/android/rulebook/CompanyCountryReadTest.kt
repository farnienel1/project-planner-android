package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Known issue #120: the session's country is `parseCompanyDetails(org)?.text("countryCode")` (`SessionRepository`), the
 * one wrapper of the rule (iOS `CanonicalBusinessEngine.parseCompanyDetails(orgDocument:)`), and gives no country, so no
 * session ("Couldn't load the rules"), exactly when the deleted `companyCountryCode` gave none: no answer, an answer
 * that is not an object, or a country that is not text. The engine here is canned; real answers are on the emulator
 * (`SessionWrappersTest`).
 */
class CompanyCountryReadTest {
    private class CannedEngine(private val answer: RuleAnswer) : RulebookEngine {
        val calls = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            calls += function to args
            return answer
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private val organization = JsonObject(mapOf("countryCode" to JsonPrimitive("ie")))

    private suspend fun country(answer: RuleAnswer): String? =
        CannedEngine(answer).parseCompanyDetails(organization)?.text("countryCode")

    @Test fun theCountryIsTheCompanyDetailsCountry() = runBlocking<Unit> {
        val engine = CannedEngine(RuleAnswer.Value(JsonObject(mapOf("countryCode" to JsonPrimitive("IE")))))
        assertEquals("IE", engine.parseCompanyDetails(organization)?.text("countryCode"))
        // The same one call the deleted wrapper sent.
        assertEquals(listOf("parseCompanyDetails" to JsonArray(listOf(organization))), engine.calls)
    }

    @Test fun noAnswerOrAnUnreadableOneIsNoCountry() = runBlocking<Unit> {
        assertNull(country(RuleAnswer.NoAnswer("canned")))
        assertNull(country(RuleAnswer.Value(JsonPrimitive("IE"))))
        assertNull(country(RuleAnswer.Value(JsonObject(mapOf("countryCode" to JsonPrimitive(353))))))
        assertNull(country(RuleAnswer.Value(JsonObject(emptyMap()))))
    }
}
