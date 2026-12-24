package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Known issue #20: which of an organisation's two warning maps is read is `resolveWarningDetectionRaw`'s answer. */
class StoredWarningDetectionTest {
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

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val top = obj("""{"a":1}""")
    private val nested = obj("""{"b":2}""")
    private fun nestedIn(topToo: Boolean) = JsonObject(
        mapOf("settings" to JsonObject(mapOf("warningDetection" to nested))) + if (topToo) mapOf("warningDetection" to top) else emptyMap(),
    )

    @Test fun bothMapsGoToTheRulebookAndItsAnswerIsRead() = runTest {
        val merged = obj("""{"a":1,"b":2}""")
        val engine = Recording(merged)
        assertEquals(merged, engine.storedWarningDetection(nestedIn(topToo = true))?.value)
        assertEquals(merged, engine.storedWarningDetection(nestedIn(topToo = false))?.value)
        assertEquals(
            listOf(
                RuleCall("resolveWarningDetectionRaw", JsonArray(listOf(top, nested))),
                RuleCall("resolveWarningDetectionRaw", JsonArray(listOf(JsonNull, nested))),
            ),
            engine.asked,
        )
    }

    @Test fun withOnePlaceThereIsNothingToAsk() = runTest {
        val engine = Recording(null)
        assertEquals(top, engine.storedWarningDetection(JsonObject(mapOf("warningDetection" to top)))?.value)
        val none = engine.storedWarningDetection(obj("{}"))
        assertTrue(none != null && none.value == null)
        assertTrue(engine.asked.isEmpty())
    }

    @Test fun noAnswerIsNoSettings() = runTest {
        assertNull(Recording(null).storedWarningDetection(nestedIn(topToo = true)))
        assertNull(Recording(null).organizationWarningDetection(nestedIn(topToo = true)))
    }
}
