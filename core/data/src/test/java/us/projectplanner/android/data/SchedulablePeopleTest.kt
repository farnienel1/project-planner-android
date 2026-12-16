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
 * Who the Schedule booking wizard lists (S5; iOS `ScheduleBookablePersonBuilder.build`, a STOPGAP until web packs
 * `schedulablePeople`): catalogue operatives by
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
            is JsonObject -> v
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }
    })

    private val users = listOf(
        obj("id" to "U-1", "email" to "ann@x.test", "firstName" to "Ann", "surname" to "Account", "role" to "operative", "status" to "active"),
        obj("id" to "U-2", "email" to "max@x.test", "firstName" to "Max", "surname" to "Mo", "role" to "manager", "status" to "active"),
        obj("id" to "U-3", "email" to "pat@x.test", "firstName" to "Pat", "surname" to "Pending", "role" to "operative", "status" to "pending"),
        obj("id" to "U-4", "email" to "sol@x.test", "firstName" to "Sol", "surname" to "Solo", "role" to "operative", "status" to "active"),
        obj("id" to "U-5", "email" to "ada@x.test", "firstName" to "Ada", "surname" to "Admin", "role" to "admin", "status" to "active"),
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

    // MARK: - iOS `ScheduleBookablePersonBuilder` step by step (STOPGAP until web packs `schedulablePeople`)

    private fun names(people: List<SchedulablePerson>) = people.map { it.name }

    @Test
    fun theRulebookLevelNotAManagerToggleDecidesWhoIsAnOperative() = runTest {
        // An operative-role account with the manager toggle: its level (`permissionLevelOf`, through `taskViewerRole`)
        // is operative, so `labourBookingKind` says "operative" and it is merged into the rows under its own id, in
        // name order. (iOS `labourKind` reads the toggle in Swift and lists it with the managers, after the rows: PR #208
        // "Where iOS and the rulebook differ".) A manager-role account is listed after the rows.
        val users = listOf(
            obj("id" to "U-21", "email" to "aaron@x.test", "firstName" to "Aaron", "surname" to "Both", "role" to "operative", "status" to "active"),
            obj("id" to "U-22", "email" to "abby@x.test", "firstName" to "Abby", "surname" to "Boss", "role" to "manager", "status" to "active"),
        ).map { u -> JsonObject(u + ("permissions" to obj("manager" to true))) }
        val operatives = listOf(obj("id" to "OP-21", "name" to "Zed Zee", "email" to "zed@x.test", "isActive" to true))
        val people = engine().schedulablePeople(users, operatives, emptyList(), "job-1")!!
        assertEquals(listOf("Aaron Both", "Zed Zee", "Abby Boss"), names(people))
        assertEquals("U-21", people[0].personId)
        assertEquals("U-22", people[2].personId)
    }

    @Test
    fun aCatalogueRowFindsItsAccountByEmailElseByTheSameIdNeverByLinkedUserId() = runTest {
        val users = listOf(
            obj("id" to "U-7", "firstName" to "Mo", "surname" to "Account", "role" to "manager", "status" to "active"),
            obj("id" to "U-8", "firstName" to "Lina", "surname" to "Account", "role" to "manager", "status" to "active"),
        )
        val operatives = listOf(
            obj("id" to "U-7", "name" to "Mo Match", "isActive" to true),
            obj("id" to "OP-9", "name" to "Lin Ked", "linkedUserId" to "U-8", "isActive" to true),
        )
        val people = engine().schedulablePeople(users, operatives, emptyList(), "job-1")!!
        // Mo's row has the account whose id is the row's id: its role, and Mo is listed once.
        // Lin's row is not matched through `linkedUserId`: "Operative", and Lina is listed apart, under her account.
        assertEquals(listOf("Lin Ked", "Mo Match", "Lina Account"), names(people))
        assertEquals(listOf("Operative", "Manager", "Manager"), people.map { it.role })
        assertEquals("U-8", people[2].personId)
    }

    @Test
    fun operativeAccountsWithNoCatalogueRowAreSortedInAmongTheRows() = runTest {
        // Abe's row is named "first surname" as iOS `operativeRecord` names it, not by the stored displayName.
        val users = listOf(obj("id" to "U-31", "email" to "abe@x.test", "displayName" to "Abe Stored", "firstName" to "Abe", "surname" to "Early", "role" to "operative", "status" to "active"))
        val operatives = listOf(
            obj("id" to "OP-31", "name" to "Bea Bee", "email" to "bea@x.test", "isActive" to true),
            obj("id" to "OP-32", "name" to "Ann Ay", "email" to "ann@x.test", "isActive" to true),
        )
        val people = engine().schedulablePeople(users, operatives, emptyList(), "job-1")!!
        assertEquals(listOf("Abe Early", "Ann Ay", "Bea Bee"), names(people))
        assertEquals("U-31", people[0].personId)
    }

    @Test
    fun anAccountTheRulebookCannotFileABookingUnderIsSkipped() = runTest {
        // A blank account id: `bookingOperativeId` has nothing to file the booking under, so the account is left out.
        val users = listOf(
            obj("id" to " ", "email" to "blank@x.test", "firstName" to "Blank", "surname" to "Manager", "role" to "manager", "status" to "active"),
            obj("id" to "  ", "email" to "blank2@x.test", "firstName" to "Blank", "surname" to "Operative", "role" to "operative", "status" to "active"),
            obj("id" to "U-41", "email" to "kim@x.test", "firstName" to "Kim", "surname" to "Kept", "role" to "manager", "status" to "active"),
        )
        val people = engine().schedulablePeople(users, emptyList(), emptyList(), "job-1")!!
        assertEquals(listOf("Kim Kept"), names(people))
    }

    @Test
    fun noRulebookAnswerListsNobody() = runTest {
        assertNull(Canned(emptyMap()).schedulablePeople(users, operatives, labour, "job-1"))
    }
}
