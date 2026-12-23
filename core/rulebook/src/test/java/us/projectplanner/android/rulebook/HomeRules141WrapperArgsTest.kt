package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The 1.141.0 Home wrappers (P35, P301) send what the rulebook takes and read its answer, nothing more:
 * `onboardingTeamCount({ roster, creatorUserId, userIdAliases })`, `homeQuickActionOrderStorageKey(uid)`,
 * `homeQuickActionHintStorageKey(uid)`. The real engine runs them on the emulator (`HomeRules141Test`).
 */
class HomeRules141WrapperArgsTest {
    private class Recording(private val answer: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return if (answer != null) RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("test: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun j(text: String) = Json.parseToJsonElement(text)

    @Test fun theTeamCountSendsOneInputWithTheRosterTheCreatorAndTheFold() = runTest {
        val engine = Recording(JsonPrimitive(1))
        val answer = engine.onboardingTeamCount(listOf(j("""{"id":"UID-SAM"}""").jsonObject), "UID-PAT", j("""{"a":"b"}""").jsonObject)
        assertEquals(Answered(1), answer)
        assertEquals(
            "onboardingTeamCount" to JsonArray(listOf(j("""{"roster":[{"id":"UID-SAM"}],"creatorUserId":"UID-PAT","userIdAliases":{"a":"b"}}"""))),
            engine.asked.single(),
        )
    }

    @Test fun aRosterNotLoadedIsSentAsNullAndItsNullAnswerIsKept() = runTest {
        val engine = Recording(JsonNull)
        assertEquals(Answered<Int>(null), engine.onboardingTeamCount(null, null, null))
        assertEquals(j("""[{"roster":null,"creatorUserId":null,"userIdAliases":null}]"""), engine.asked.single().second)
    }

    @Test fun noAnswerOrNotANumberIsNoAnswer() = runTest {
        assertNull(Recording(null).onboardingTeamCount(emptyList(), "U", null))
        assertNull(Recording(JsonPrimitive("1")).onboardingTeamCount(emptyList(), "U", null))
        assertNull(Recording(j("""{"count":1}""")).onboardingTeamCount(emptyList(), "U", null))
    }

    @Test fun theDeviceKeysSendTheUidAndReadText() = runTest {
        val order = Recording(JsonPrimitive("homeQuickActionOrder.u1"))
        assertEquals("homeQuickActionOrder.u1", order.homeQuickActionOrderStorageKey("u1"))
        assertEquals("homeQuickActionOrderStorageKey" to JsonArray(listOf(JsonPrimitive("u1"))), order.asked.single())
        val hint = Recording(JsonPrimitive("homeQuickActionCustomizeHint.u1"))
        assertEquals("homeQuickActionCustomizeHint.u1", hint.homeQuickActionHintStorageKey("u1"))
        assertEquals("homeQuickActionHintStorageKey" to JsonArray(listOf(JsonPrimitive("u1"))), hint.asked.single())
        assertNull(Recording(null).homeQuickActionOrderStorageKey("u1"))
        assertNull(Recording(JsonPrimitive(3)).homeQuickActionHintStorageKey("u1"))
    }
}
