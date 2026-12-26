package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * "N toolbox talks to sign" is `toolboxTalksToSign`'s `openCount`, what the person can sign now. Its `bannerCount` counted a
 * talk still scheduled too until 1.188.0 (point 135) and is the same figure since. The engine is canned; the real counts are the contract's, checked on the
 * emulator (`ToolboxSignRulesTest`).
 */
class ToolboxTalksToSignReaderTest {
    private class Canned(private val answer: JsonObject) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (function == "toolboxTalksToSign") RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("not canned: $function")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private val answer = Json.parseToJsonElement(
        """{"weeks":[],"weekDayKey":null,"title":"Your talks","emptyTitle":"None","emptyMessage":"None yet","rows":[],"assigned":[],"openCount":4,"bannerCount":5}""",
    ).jsonObject

    private suspend fun lists(answer: JsonObject) =
        Canned(answer).toolboxTalksToSign(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), listOf("u1"), null, 0L, "Europe/London")

    @Test fun theCountIsWhatCanBeSignedNow() = runBlocking<Unit> {
        assertEquals(4, lists(answer)!!.openCount)
        assertNull("no count, no answer", lists(JsonObject(answer - "openCount")))
    }
}
