package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
    private class Canned(
        val payFor: Map<String, Boolean?>,
        val adjustFor: Map<String, Boolean?>,
        /** `personIdSet(account, roster)` by the account's id; null: no answer. */
        val idSets: Map<String, List<String>?> = mapOf("ollie" to listOf("ollie", "ollie-invite", "ollie-same-email")),
    ) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            asked += c.function to c.args
            val first = ((c.args[0] as JsonObject)["id"] as JsonPrimitive).content
            val answer: JsonElement? = when (c.function) {
                "canViewPersonPay" -> payFor[first]?.let(::JsonPrimitive)
                "canViewAnnualLeaveAdjustments" -> adjustFor[first]?.let(::JsonPrimitive)
                "personIdSet" -> idSets[first]?.let { ids -> JsonArray(ids.map(::JsonPrimitive)) }
                else -> null
            }
            answer?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("canned: ${c.function}")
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
        PersonBalanceAccess.of(rulebook, obj("id" to viewer), obj("id" to viewer), "org-1", JsonPrimitive("org-2"), person, account, users)

    private val ownerIds = listOf("ollie", "ollie-invite", "ollie-same-email")

    /**
     * A line manager: the same reads as an admin (pay record, adjustments), but the notes do not name the type. The
     * adjustments are read under the account id only (iOS `listen(userIds: [subject.id])`) and kept by every id the
     * person goes by (`personIdSet`, iOS `rows(for: RulebookPeople.ownerIds(…))`).
     */
    @Test fun aLineManagerReadsTheFiguresButNotTheType() = runTest {
        assertEquals(PersonBalanceAccess(listOf("ollie", "ollie-invite"), listOf("ollie"), showsEmploymentType = false, ownerIds = ownerIds), access("mia"))
    }

    @Test fun anAdminSeesTheType() = runTest {
        assertEquals(PersonBalanceAccess(listOf("ollie", "ollie-invite"), listOf("ollie"), showsEmploymentType = true, ownerIds = ownerIds), access("ada"))
    }

    /** `personIdSet` is asked with the account and the whole roster. */
    @Test fun theOwnerIdsAreTheRulebooks() = runTest {
        access("mia")
        val args = engine.asked.first { it.first == "personIdSet" }.second
        assertEquals(ollie, args[0])
        assertEquals(JsonArray(users), args[1])
    }

    /** `canViewPersonPay` is asked with the profile context (not the timesheet review's), the open company and the viewer's own (1.198.0). */
    @Test fun payIsAskedForTheProfile() = runTest {
        access("mia")
        val args = engine.asked.first { it.first == "canViewPersonPay" }.second
        assertEquals(obj("context" to "profile", "organizationId" to "org-1", "viewerHomeOrganizationId" to "org-2"), args[3])
    }

    /** Adjustments the rule does not let the viewer see are never read. */
    @Test fun adjustmentsTheViewerMayNotSeeAreNotRead() = runTest {
        val rulebook = Canned(payFor = mapOf("ned" to false), adjustFor = mapOf("ned" to false))
        val access = access("ned", rulebook = rulebook)!!
        assertNull(access.adjustmentIds)
        assertNull(access.ownerIds)
        assertTrue(rulebook.asked.none { it.first == "personIdSet" })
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
        assertNull(access("mia", rulebook = Canned(payFor = mapOf("mia" to false), adjustFor = mapOf("mia" to true), idSets = mapOf("ollie" to null))))
        // An empty id set is no answer either (the person's own id is always in it).
        assertNull(access("mia", rulebook = Canned(payFor = mapOf("mia" to false), adjustFor = mapOf("mia" to true), idSets = mapOf("ollie" to emptyList()))))
    }
}
