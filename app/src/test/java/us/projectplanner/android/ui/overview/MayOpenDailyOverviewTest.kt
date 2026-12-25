package us.projectplanner.android.ui.overview

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Who may open Daily Overview ([mayOpenDailyOverview], known issue #1040) against a fake engine: only ever the rulebook's
 * answer for the page's tile on Home, for the person as stored, and no answer is no answer, never a guess. The real
 * engine's answer for each kind of person is tested on the emulator (`HomeQuickActionRulesTest`).
 */
class MayOpenDailyOverviewTest {
    private class Fake(private val answer: Boolean?) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return answer?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer("none")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    /** Stored the other way round from the answers below, so a decision made here would show. */
    private val stored = JsonObject(mapOf("role" to JsonPrimitive("operative"), "dailyOverview" to JsonPrimitive(false)))

    private val session = Session(
        uid = "u1",
        email = "a@example.com",
        organizationId = "org1",
        organizationName = "Test",
        timeZone = "Europe/London",
        permissionLevel = "operative",
        user = JsonObject(emptyMap()),
        userDocument = stored,
    )

    @Test fun theAnswerIsTheRulebooksForTheTile() = runTest {
        val engine = Fake(true)
        assertEquals(true, mayOpenDailyOverview(engine, session))
        assertEquals(false, mayOpenDailyOverview(Fake(false), session))
        val options = JsonObject(mapOf("profileLoading" to JsonPrimitive(false), "organizationId" to JsonPrimitive("org1")))
        assertEquals(listOf("homeQuickActionEligible" to JsonArray(listOf(JsonPrimitive("staff-daily"), stored, options))), engine.asked)
    }

    @Test fun noAnswerIsNoAnswer() = runTest {
        assertNull(mayOpenDailyOverview(Fake(null), session))
    }
}
