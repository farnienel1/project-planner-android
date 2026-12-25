package us.projectplanner.android.ui.people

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
 * Who has "+" on Operatives and "Add" on Manage Users ([mayAddPeople], known issue #1350) against a fake engine: whoever the
 * rulebook gives "Add user" in the menu, for the person as stored in the company that is open, never a decision made here. The
 * real engine's answers are tested on the emulator (`HomeQuickActionRulesTest`).
 */
class MayAddPeopleTest {
    private class Fake(private val answers: Map<String, Boolean>) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return answers[function]?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer("none")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    /** An Operatives manager of org1 who has org2 open. */
    private val visiting = JsonObject(mapOf(
        "role" to JsonPrimitive("manager"), "manager" to JsonPrimitive(true), "operatives" to JsonPrimitive(true),
        "organizationId" to JsonPrimitive("org2"), "homeOrganizationId" to JsonPrimitive("org1"),
    ))
    private val session = Session(
        uid = "m1", email = "mia@example.com", organizationId = "org2", organizationName = "Test", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = visiting,
    )

    /** The bug: the "+" asked `canManageOperatives` alone, which does not know whose company is open. */
    @Test fun itIsTheMenusAnswerForAddUserInTheOpenCompany() = runTest {
        val engine = Fake(mapOf("canManageOperatives" to true, "homeQuickActionEligible" to false))
        assertEquals(false, mayAddPeople(engine, session))
        val options = JsonObject(mapOf("profileLoading" to JsonPrimitive(false), "organizationId" to JsonPrimitive("org2")))
        assertEquals(listOf("homeQuickActionEligible" to JsonArray(listOf(JsonPrimitive("staff-add-user"), visiting, options))), engine.asked)
        assertEquals(true, mayAddPeople(Fake(mapOf("homeQuickActionEligible" to true)), session))
    }

    @Test fun noAnswerIsNoAnswer() = runTest {
        assertNull(mayAddPeople(Fake(mapOf("canManageOperatives" to true)), session))
    }
}
