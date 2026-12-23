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
 * `canOpenClients` and `canOpenJobTypes` (RULEBOOK §35, 1.141.0, P36) send the person and `{ profileLoading }` as the
 * web function takes them, and read only a true or false answer (the real answers are checked against the engine in
 * `ClientsJobTypesRulesTest`).
 */
class ClientsJobTypesArgsTest {
    private data class Asked(val function: String, val args: JsonArray)

    private class Recording(private val answer: JsonElement?) : RulebookEngine {
        val asked = mutableListOf<Asked>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += Asked(function, args)
            return if (answer != null) RuleAnswer.Value(answer) else RuleAnswer.NoAnswer("test: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private val user = Json.parseToJsonElement("""{"id":"u1","role":"manager","organizationSuperAdmin":false}""").jsonObject
    private fun loading(value: Boolean) = Json.parseToJsonElement("""{"profileLoading":$value}""")

    @Test fun clientsSendsThePersonAndWhetherTheyAreStillLoading() = runTest {
        val engine = Recording(JsonPrimitive(true))
        assertEquals(true, engine.canOpenClients(user))
        assertEquals(true, engine.canOpenClients(null, profileLoading = true))
        assertEquals(
            listOf(
                Asked("canOpenClients", JsonArray(listOf(user, loading(false)))),
                Asked("canOpenClients", JsonArray(listOf(JsonNull, loading(true)))),
            ),
            engine.asked,
        )
    }

    @Test fun jobTypesSendsThePersonAndWhetherTheyAreStillLoading() = runTest {
        val engine = Recording(JsonPrimitive(false))
        assertEquals(false, engine.canOpenJobTypes(user))
        assertEquals(listOf(Asked("canOpenJobTypes", JsonArray(listOf(user, loading(false))))), engine.asked)
    }

    @Test fun onlyATrueOrFalseAnswerCounts() = runTest {
        assertNull(Recording(null).canOpenClients(user))
        assertNull(Recording(JsonNull).canOpenClients(user))
        assertNull(Recording(JsonPrimitive("true")).canOpenClients(user))
        assertNull(Recording(JsonPrimitive(1)).canOpenJobTypes(user))
        assertNull(Recording(JsonArray(emptyList())).canOpenJobTypes(user))
    }
}
