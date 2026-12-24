package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The search over a job's RAMS and Other H&S documents (HealthSafetySearchRules.kt, parity A54; RULEBOOK §24, P748) against
 * the real packed rulebook: every `ruleCalls` entry of CrossPlatformContract.json for it goes through the typed wrapper.
 */
@RunWith(AndroidJUnit4::class)
class HealthSafetySearchRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun theContractsSearchesThroughTheWrapper() = runTest {
        val calls = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "healthSafetyDocumentSearch" }
        assertTrue(calls.isNotEmpty())
        for (call in calls) {
            val input = call.getValue("input").jsonObject
            val kind = HealthSafetySearchKind.entries.single { it.value == input.getValue("kind").jsonPrimitive.content }
            assertEquals(
                call.getValue("name").jsonPrimitive.content,
                call.getValue("expected").jsonArray.map { it.jsonPrimitive.content },
                engine.healthSafetyDocumentSearch(kind, input.getValue("documents").jsonArray.map { it.jsonObject }, input.getValue("search").jsonPrimitive.content),
            )
        }
    }

    @Test fun aListWithNothingInItFindsNothing() = runTest {
        assertEquals(emptyList<String>(), engine.healthSafetyDocumentSearch(HealthSafetySearchKind.RAMS, emptyList(), "roof"))
    }

    @Test fun theWordsAreTheRulebooks() = runTest {
        val message = "Try a different title, trade, or file name."
        assertEquals(HealthSafetySearchWords("Search RAMS…", "No matching RAMS", message), engine.healthSafetyDocumentSearchWords(HealthSafetySearchKind.RAMS))
        assertEquals(HealthSafetySearchWords("Search other documents…", "No matching documents", message), engine.healthSafetyDocumentSearchWords(HealthSafetySearchKind.OTHER))
    }
}
