package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Who the Schedule booking wizard lists (S5; iOS `ScheduleOperativeView.schedulablePeople`): catalogue operatives by
 * name with the account that shares their key, then signed-up operatives with no catalogue row, then managers and
 * admins; pending sign-ups and archived people left out; "on this job" from bookings holding a day here. Every
 * decision is the rulebook's ([SCHEDULABLE_PEOPLE_ANSWERS], generated with node from rulebook 1.124.0).
 */
open class SchedulablePeopleTest {
    protected open fun engine(): RulebookEngine = Canned(SCHEDULABLE_PEOPLE_ANSWERS)

    protected class Canned(answers: Map<String, String>) : RulebookEngine {
        private val parsed = answers.mapValues { Json.parseToJsonElement(it.value) }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(key: String): RuleAnswer = parsed[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(key)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer("$function $args")
        override suspend fun batch(calls: List<RuleCall>) = calls.map { answer((if (it.constant) "#" else "") + "${it.function} ${it.args}") }
    }

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            null -> kotlinx.serialization.json.JsonNull
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }
    })

    private val users = listOf(
        obj("id" to "U-1", "email" to "ann@x.test", "displayName" to "Ann Account", "role" to "operative", "status" to "active"),
        obj("id" to "U-2", "email" to "max@x.test", "displayName" to "Max Mo", "role" to "manager", "status" to "active"),
        obj("id" to "U-3", "email" to "pat@x.test", "displayName" to "Pat Pending", "role" to "operative", "status" to "pending"),
        obj("id" to "U-4", "email" to "sol@x.test", "displayName" to "Sol Solo", "role" to "operative", "status" to "active"),
        obj("id" to "U-5", "email" to "ada@x.test", "displayName" to "Ada Admin", "role" to "admin", "status" to "active"),
    )
    private val operatives = listOf(
        obj("id" to "OP-1", "name" to "Ann Ay", "email" to "ann@x.test", "tradeTypePreset" to "Joiner", "isActive" to true),
        obj("id" to "OP-2", "name" to "Bob Bee", "email" to "bob@x.test", "tradeTypeCustom" to "Steel fixer", "isActive" to true),
        obj("id" to "OP-3", "name" to "Pat Pending", "email" to "pat@x.test", "isActive" to true),
        obj("id" to "OP-4", "name" to "Old Archived", "email" to "old@x.test", "isActive" to false, "isArchived" to true),
    )
    private val labour = listOf(
        obj("id" to "B-1", "operativeId" to "OP-1", "projectId" to "job-1", "status" to "confirmed"),
        obj("id" to "B-2", "operativeId" to "OP-2", "projectId" to "job-2", "status" to "confirmed"),
        obj("id" to "B-3", "operativeId" to "U-2", "projectId" to "job-1", "status" to "cancelled"),
    )

    @Test
    fun listsCatalogueThenSignedUpOperativesThenManagersAndAdmins() = runTest {
        val people = engine().schedulablePeople(users, operatives, labour, "job-1")!!
        assertEquals(listOf("Ann Ay", "Bob Bee", "Sol Solo", "Max Mo", "Ada Admin"), people.map { it.name })
        val ann = people[0]
        assertEquals("OP-1", ann.personId)
        assertEquals(true, "U-1" in ann.personIds)
        assertEquals("Joiner", ann.trade)
        assertEquals(true, ann.onJob)
        val bob = people[1]
        assertEquals("Steel fixer", bob.trade)
        assertEquals(false, bob.onJob)
        assertEquals(ScheduleBookingData.OPERATIVE, bob.role)
        val max = people.first { it.name == "Max Mo" }
        assertEquals("U-2", max.personId)
        assertEquals(false, max.onJob)
    }

    @Test
    fun noRulebookAnswerListsNobody() = runTest {
        assertNull(Canned(emptyMap()).schedulablePeople(users, operatives, labour, "job-1"))
    }
}
