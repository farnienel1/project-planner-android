package us.projectplanner.android.ui.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.AppUpdateWords
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/** The update screen (parity A82): when it shows, and whose words it has (rulebook 1.185.0, P148). The page: `GateScreensTest`. */
class ForcedUpdateTest {
    private class Canned(private val answers: Map<String, JsonElement>) : RulebookEngine {
        override val state = MutableStateFlow<EngineState>(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answers[function]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun rules(required: Boolean) = mapOf<String, JsonElement>(
        "PLATFORM_CONFIG_APP_PATH" to JsonPrimitive("platformConfig/app"),
        "appUpdateRequired" to JsonPrimitive(required),
        "APP_UPDATE_REQUIRED_TITLE" to JsonPrimitive("Rulebook title"),
        "APP_UPDATE_REQUIRED_MESSAGE" to JsonPrimitive("Rulebook message"),
    )

    private suspend fun update(rules: Map<String, JsonElement>): ForcedUpdate? {
        val paths = mutableListOf<String>()
        val update = forcedUpdate(Canned(rules), build = 1) { path -> paths += path; flowOf(JsonObject(emptyMap())) }.first()
        assertEquals(listOf("platformConfig/app"), paths)
        return update
    }

    @Test fun theWordsAreTheRulebooks() = runTest {
        assertEquals(ForcedUpdate(AppUpdateWords("Rulebook title", "Rulebook message")), update(rules(required = true)))
        assertEquals("not asked to update", null, update(rules(required = false)))
    }

    /** Without its words the version is still too old: the screen shows, with the app's own copy. */
    @Test fun withoutTheWordsTheScreenStillShows() = runTest {
        assertEquals(ForcedUpdate(null), update(rules(required = true) - "APP_UPDATE_REQUIRED_MESSAGE"))
    }
}
