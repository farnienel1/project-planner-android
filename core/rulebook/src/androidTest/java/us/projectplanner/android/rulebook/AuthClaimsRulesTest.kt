package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * RULEBOOK 1.32.4 §16, the rulebook half of iOS `AuthClaimsRefreshTests` (`testMarkerPathComesFromTheRulebook`,
 * `testTokenIsStaleComesFromTheRulebook`), through Android's wrappers: `authClaimsMarkerPath`, `authClaimsTokenIsStale`
 * and `parseAuthClaims` (web `lib/canonical/authClaims.ts`). Plus the cases Android leaves to the rulebook that iOS
 * checks in Swift (`AuthClaimsMarkerCoordinator.markerVersion(from:)`): a marker `v` that is not a finite number.
 */
@RunWith(AndroidJUnit4::class)
class AuthClaimsRulesTest {
    private val engine get() = TestEngine.engine

    /** The claims as iOS's test writes them: `pp` with the stamp `s`, one organisation, and the email beside it. */
    private fun tokenClaims(stamp: Long) = JsonObject(mapOf(
        "pp" to JsonObject(mapOf(
            "v" to JsonPrimitive(1),
            "s" to JsonPrimitive(stamp),
            "o" to JsonObject(mapOf("org-a" to JsonArray(listOf(JsonPrimitive("admin"), JsonPrimitive("admin"), JsonPrimitive("c"))))),
            "u" to JsonArray(emptyList()),
        )),
        "email" to JsonPrimitive("test-person@example.com"),
    ))

    @Test fun theMarkerPathComesFromTheRulebook() = runTest {
        assertEquals("users/uid-1/private/authClaims", engine.authClaimsMarkerPath("uid-1"))
        assertEquals("users/uid-1/private/authClaims", engine.authClaimsMarkerPath(" uid-1 "))
        assertNull(engine.authClaimsMarkerPath("  "))
    }

    @Test fun tokenIsStaleComesFromTheRulebook() = runTest {
        val claims = tokenClaims(5)
        assertEquals(true, engine.authClaimsTokenIsStale(JsonPrimitive(6), claims))
        assertEquals(false, engine.authClaimsTokenIsStale(JsonPrimitive(5), claims))
        assertEquals("a token without claims is stale", true, engine.authClaimsTokenIsStale(JsonPrimitive(5), JsonObject(mapOf("email" to JsonPrimitive("x")))))
        assertEquals("unreadable claims are stale", true, engine.authClaimsTokenIsStale(JsonPrimitive(5), null))
    }

    /** A stamp as the Cloud Function writes it (`Date.now()`), and the same number as a double, as an SDK may hand it over. */
    @Test fun aRealStampMatchesWhateverTheNumbersType() = runTest {
        val stamp = 1_765_500_000_123L
        assertEquals(false, engine.authClaimsTokenIsStale(JsonPrimitive(stamp), tokenClaims(stamp)))
        assertEquals(false, engine.authClaimsTokenIsStale(JsonPrimitive(stamp.toDouble()), tokenClaims(stamp)))
        assertEquals(true, engine.authClaimsTokenIsStale(JsonPrimitive(stamp + 1), tokenClaims(stamp)))
    }

    /** iOS reads these as "no marker" in Swift; Android passes them as stored and the rulebook answers false (no refresh). */
    @Test fun aMarkerThatIsNotAFiniteNumberIsNeverStale() = runTest {
        for (v in listOf(JsonPrimitive(true), JsonPrimitive("6"), JsonNull, JsonObject(emptyMap()))) {
            assertEquals("v = $v", false, engine.authClaimsTokenIsStale(v, tokenClaims(5)))
            assertEquals("v = $v, unreadable claims", false, engine.authClaimsTokenIsStale(v, null))
        }
    }

    @Test fun parseAuthClaimsReadsTheStamp() = runTest {
        val parsed = required(engine.parseAuthClaims(tokenClaims(7)))
        assertEquals(7L, parsed["stamp"]?.jsonPrimitive?.longOrNull)
        assertNull("no pp claim", engine.parseAuthClaims(JsonObject(mapOf("email" to JsonPrimitive("x")))))
        assertNull("no claims", engine.parseAuthClaims(null))
    }

    private fun <T : Any> required(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
