package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every `ruleCalls` entry of CrossPlatformContract.json (web lib/canonical/cross-platform-contract.json, mirrored by
 * scripts/sync-rulebook-from-web.sh) runs through the app's own engine and gives exactly the contract's answer, compared
 * with the parity tests' [CanonicalJson]. An entry with `args` passes them positionally; otherwise `input` is the one
 * argument, as web's test "the packed script reproduces every direct rule call" calls them. iOS twin: the same file's
 * `ruleCalls` in `CrossPlatformContractTests` (iOS hand-off v1.123.0 for the 1.123.0 entries).
 */
@RunWith(AndroidJUnit4::class)
class RuleCallsContractTest {
    private val engine get() = TestEngine.engine

    @Test fun everyRuleCallGivesTheContractsAnswer() = runTest {
        val entries = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
        // 73 at rulebook 1.123.0, 114 at 1.124.0; a later sync may add more, never fewer.
        assertTrue("ruleCalls: ${entries.size}", entries.size >= 114)
        // One call at a time, so a slow rule (the unbooked scans) never shares one evaluation's time limit.
        val answers = entries.map { e ->
            engine.call(e.getValue("function").jsonPrimitive.content, e["args"]?.jsonArray ?: JsonArray(listOf(e.getValue("input"))))
        }
        val failures = entries.zip(answers).mapNotNull { (e, answer) ->
            val got = CanonicalJson.of(answer)
            val want = CanonicalJson.write(e["expected"])
            if (got == want) null else "${e["function"]?.jsonPrimitive?.content}: ${e["name"]?.jsonPrimitive?.content}\n  want $want\n  got  $got"
        }
        assertEquals("ruleCalls failures:\n${failures.joinToString("\n")}", 0, failures.size)
        // The 1.123.0 create builders, 1.124.0's manager builder (P52) and the booking save plan are among them (not vacuous).
        val functions = entries.map { it.getValue("function").jsonPrimitive.content }.toSet()
        for (name in listOf(
            "bookingCreateDocument", "subcontractorBookingCreateDocument", "holidayRequestCreateDocument", "isNewDocumentIdForm",
            "managerSiteBookingCreateDocument", "bookingSavePlan",
        )) {
            assertTrue(name, name in functions)
        }
    }
}
