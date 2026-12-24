package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * The platform's toolbox library (parity A54, RULEBOOK §39, iOS `loadPlatformToolboxLibrary`): the first of
 * `TOOLBOX_PLATFORM_LIBRARY_DOC_IDS` with talks. The canned answers copy web lib/canonical toolboxTalkLibrary.ts;
 * core/rulebook ToolboxIssueRulesTest runs the real pack.
 */
class ToolboxPlatformTalksTest {
    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "TOOLBOX_PLATFORM_LIBRARY_DOC_IDS" to { _ -> JsonArray(listOf("toolboxTalkLibrary", "toolboxLibrary", "healthSafetyLibrary").map(::JsonPrimitive)) },
        "toolboxPlatformLibraryTalks" to { a -> a[0].jsonObject["talks"] as? JsonArray ?: JsonArray(emptyList()) },
    )
    private val read = mutableListOf<String>()

    private fun reader(answers: Map<String, DocumentRead>) = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = answers[path].also { read += path } ?: DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = error("not used")
    }

    private fun found(vararg titles: String) = DocumentRead.Found(mapOf("talks" to titles.map { mapOf("title" to it) }), fromCache = false)
    private fun titles(answer: ToolboxPlatformTalks) = (answer as ToolboxPlatformTalks.Ready).talks.map { (it.jsonObject["title"] as JsonPrimitive).content }

    @Test fun theFirstDocumentWithTalksIsUsedAndNoOtherIsRead() = runTest {
        val answer = readPlatformTalks(CannedEngine(rules), reader(mapOf("platformConfig/toolboxTalkLibrary" to found(), "platformConfig/toolboxLibrary" to found("Cold weather"))))
        assertEquals(listOf("Cold weather"), titles(answer))
        assertEquals(false, (answer as ToolboxPlatformTalks.Ready).failed)
        assertEquals(listOf("platformConfig/toolboxTalkLibrary", "platformConfig/toolboxLibrary"), read)
    }

    @Test fun noneStoredIsNotAFailure() = runTest {
        assertEquals(ToolboxPlatformTalks.Ready(JsonArray(emptyList()), failed = false), readPlatformTalks(CannedEngine(rules), reader(emptyMap())))
    }

    /** A document that could not be read may have held the talks: the page says some may be missing. */
    @Test fun aFailedReadIsSaid() = runTest {
        val answer = readPlatformTalks(CannedEngine(rules), reader(mapOf("platformConfig/toolboxTalkLibrary" to DocumentRead.Failed(Exception("offline")), "platformConfig/healthSafetyLibrary" to found("Ladders"))))
        assertEquals(listOf("Ladders"), titles(answer))
        assertEquals(true, (answer as ToolboxPlatformTalks.Ready).failed)
    }

    @Test fun noRulesNoLibrary() = runTest {
        assertEquals(ToolboxPlatformTalks.RulesUnavailable, readPlatformTalks(CannedEngine(rules - "TOOLBOX_PLATFORM_LIBRARY_DOC_IDS"), reader(emptyMap())))
        assertEquals(
            ToolboxPlatformTalks.RulesUnavailable,
            readPlatformTalks(CannedEngine(rules - "toolboxPlatformLibraryTalks"), reader(mapOf("platformConfig/toolboxTalkLibrary" to found("Ladders")))),
        )
    }
}
