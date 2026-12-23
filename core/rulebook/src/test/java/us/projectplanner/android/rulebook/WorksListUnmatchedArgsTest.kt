package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `worksListUnmatchedOperative` gets one object `{ viewer, operatives, jobCount }` (RULEBOOK 1.137.0, P330) and its
 * yes / no is read as given; anything else is no answer. The real answers are checked on the emulator
 * (WorksListUnmatchedRulesTest).
 */
class WorksListUnmatchedArgsTest {
    private class Recording(private val answer: (RuleCall) -> JsonElement?) : RulebookEngine {
        val asked = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            asked += it
            answer(it)?.let { value -> RuleAnswer.Value(value) } ?: RuleAnswer.NoAnswer("test: ${it.function}")
        }
    }

    private val viewer = JsonObject(mapOf("ids" to JsonArray(listOf(JsonPrimitive("u1")))))
    private val row = JsonObject(mapOf("id" to JsonPrimitive("OP1")))

    @Test fun theInputIsOneObjectWithTheJobCount() = runTest {
        val engine = Recording { JsonPrimitive(true) }
        assertEquals(true, engine.worksListUnmatchedOperative(viewer, listOf(row), 3))
        val call = engine.asked.single()
        assertEquals("worksListUnmatchedOperative", call.function)
        assertEquals(
            JsonArray(listOf(JsonObject(mapOf("viewer" to viewer, "operatives" to JsonArray(listOf(row)), "jobCount" to JsonPrimitive(3))))),
            call.args,
        )
    }

    @Test fun onlyAJsonBooleanIsAnAnswer() = runTest {
        assertEquals(false, Recording { JsonPrimitive(false) }.worksListUnmatchedOperative(viewer, emptyList(), 1))
        assertNull(Recording { JsonPrimitive("true") }.worksListUnmatchedOperative(viewer, emptyList(), 1))
        assertNull(Recording { null }.worksListUnmatchedOperative(viewer, emptyList(), 1))
    }

    @Test fun theWordsNeedAllThreeConstants() = runTest {
        val words = mapOf(
            "WORKS_LIST_UNMATCHED_OPERATIVE_TITLE" to "Jobs couldn\u2019t be matched to you",
            "WORKS_LIST_UNMATCHED_OPERATIVE_MESSAGE" to "Your account isn\u2019t matched…",
            "WORKS_LIST_RETRY_LABEL" to "Retry",
        )
        val engine = Recording { c -> words[c.function]?.let(::JsonPrimitive) }
        assertEquals(WorksListUnmatchedWords("Jobs couldn\u2019t be matched to you", "Your account isn\u2019t matched…", "Retry"), engine.worksListUnmatchedWords())
        assertEquals(true, engine.asked.all { it.constant })
        val missing = Recording { c -> words[c.function]?.takeUnless { c.function == "WORKS_LIST_RETRY_LABEL" }?.let(::JsonPrimitive) }
        assertNull(missing.worksListUnmatchedWords())
    }
}
