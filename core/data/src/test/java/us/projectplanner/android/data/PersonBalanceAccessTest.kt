package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Who may read and see what for a Team person's balance (parity A63): every answer is the rulebook's, passed through.
 * The engine is canned: `canViewPersonPay` answers [payFor] by viewer id, `canViewAnnualLeaveAdjustments` [adjustFor].
 * The real answers (Mia, line manager: pay no, adjustments yes; Ada, admin: both yes) are checked on the emulator in
 * `PersonLeaveDataTest`.
 */
class PersonBalanceAccessTest {
    private class Canned(val payFor: Map<String, Boolean?>, val adjustFor: Map<String, Boolean?>) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            asked += c.function to c.args
            val viewer = ((c.args[0] as JsonObject)["id"] as JsonPrimitive).content
            val answer = when (c.function) {
                "canViewPersonPay" -> payFor[viewer]
                "canViewAnnualLeaveAdjustments" -> adjustFor[viewer]
                else -> null
            }
            answer?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: RuleAnswer.NoAnswer("canned: ${c.function}")
        }
    }

    private fun obj(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is List<*> -> JsonArray(v.map { JsonPrimitive(it as String) })
            is Boolean -> JsonPrimitive(v)
            else -> JsonPrimitive(v as String)
        }
    })

    private val ollie = obj("id" to "ollie", "email" to "ollie@example.test", "formerUserIds" to listOf("ollie-invite", " "))
    private val users = listOf(obj("id" to "mia"), obj("id" to "ada"), ollie)
    private val engine = Canned(payFor = mapOf("mia" to false, "ada" to true), adjustFor = mapOf("mia" to true, "ada" to true, "ned" to false))

    private suspend fun access(viewer: String, person: JsonObject = ollie, account: JsonObject? = ollie, rulebook: RulebookEngine = engine) =
        PersonBalanceAccess.of(rulebook, obj("id" to viewer), obj("id" to viewer), person, account, users)

    /** A line manager: the same reads as an admin (pay record, adjustments), but the notes do not name the type. */
    @Test fun aLineManagerReadsTheFiguresButNotTheType() = runTest {
        assertEquals(PersonBalanceAccess(listOf("ollie", "ollie-invite"), listOf("ollie"), showsEmploymentType = false), access("mia"))
    }

    @Test fun anAdminSeesTheType() = runTest {
        assertEquals(PersonBalanceAccess(listOf("ollie", "ollie-invite"), listOf("ollie"), showsEmploymentType = true), access("ada"))
    }

    /** `canViewPersonPay` is asked with the profile context (not the timesheet review's). */
    @Test fun payIsAskedForTheProfile() = runTest {
        access("mia")
        val args = engine.asked.first { it.first == "canViewPersonPay" }.second
        assertEquals(JsonObject(mapOf("context" to JsonPrimitive("profile"))), args[3])
    }

    /** Adjustments the rule does not let the viewer see are never read. */
    @Test fun adjustmentsTheViewerMayNotSeeAreNotRead() = runTest {
        val rulebook = Canned(payFor = mapOf("ned" to false), adjustFor = mapOf("ned" to false))
        assertNull(access("ned", rulebook = rulebook)!!.adjustmentIds)
    }

    /** A catalogue person with no account: no pay record and no adjustments; the type wording is still the rule's. */
    @Test fun aCataloguePersonReadsNothing() = runTest {
        val cat = obj("id" to "op-cat", "catalogueOperative" to true)
        assertEquals(PersonBalanceAccess(null, null, showsEmploymentType = true), access("ada", person = cat, account = null))
        assertTrue(engine.asked.none { it.first == "canViewAnnualLeaveAdjustments" })
    }

    /** No answer from either rule: null, so the page says "Couldn't load the rules — try again". */
    @Test fun noAnswerIsNoAccess() = runTest {
        assertNull(access("mia", rulebook = Canned(payFor = mapOf("mia" to null), adjustFor = mapOf("mia" to true))))
        assertNull(access("mia", rulebook = Canned(payFor = mapOf("mia" to false), adjustFor = mapOf("mia" to null))))
    }
}
