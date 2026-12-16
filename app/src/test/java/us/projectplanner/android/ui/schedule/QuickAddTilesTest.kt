package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Which empty tiles open Quick Add (slice S6; iOS `saveTarget` + `ScheduleGridTapGate`): a viewer `canWriteBooking`
 * refuses gets none; a pending, inactive or deleted person (`isBookablePerson`) gets none; a manager row stays closed
 * until web proposal P201; a tap while Quick Add is open does nothing. The answers are the packed 1.124.0 rulebook's,
 * generated with node; never edit one by hand.
 */
class QuickAddTilesTest {
    private class Canned(answers: Map<String, String>) : RulebookEngine {
        private val parsed = answers.mapValues { Json.parseToJsonElement(it.value) }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(key: String): RuleAnswer = parsed[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(key)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer("$function $args")
        override suspend fun batch(calls: List<RuleCall>) = calls.map { answer((if (it.constant) "#" else "") + "${it.function} ${it.args}") }
    }

    private val engine = Canned(ANSWERS)
    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private val users = listOf(
            """{"id":"U-1","firstName":"Ann","surname":"Op","role":"operative","status":"active"}""",
            """{"id":"U-2","firstName":"Max","surname":"Mo","role":"manager","status":"active"}""",
            """{"id":"U-3","firstName":"Pat","surname":"Pending","role":"operative","status":"pending"}""",
        ).map(::obj)
    private val operatives = listOf(
            """{"id":"OP-2","name":"Bob Bee","isActive":true}""",
            """{"id":"OP-4","name":"Old Gone","isActive":false}""",
        ).map(::obj)
    private val admin = obj("""{"role":{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false},"ids":["A-1"],"uid":"A-1","email":null}""")
    private val operativeViewer = obj("""{"role":{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true},"ids":["U-1"],"uid":"U-1","email":null}""")
    private val job = obj("""{"id":"J1","jobNumber":"J1"}""")

    private fun row(key: String, accountId: String? = null, operativeId: String? = null, managerId: String? = null, unresolved: Boolean = false) =
        GridRow(key, key, unresolved, listOf(GridCell(DAY, null, null)), accountId = accountId, operativeId = operativeId, managerId = managerId)

    private val rows = listOf(
        row("account:u-1", accountId = "U-1"),
        row("account:u-2", accountId = "U-2"),
        row("account:u-3", accountId = "U-3"),
        row("operative:op-2", operativeId = "OP-2"),
        row("operative:op-4", operativeId = "OP-4"),
        row("manager:m-1", managerId = "M-1"),
        row("id:x", unresolved = true),
    )

    @Test
    fun aViewerTheRulebookDoesNotLetBookGetsNoQuickAdd() = runTest {
        assertTrue(QuickAddTiles.mayBookLabour(engine, admin, job, emptyList(), "J1"))
        assertFalse(QuickAddTiles.mayBookLabour(engine, operativeViewer, job, emptyList(), "J1"))
        assertFalse(QuickAddTiles.mayBookLabour(engine, null, job, emptyList(), "J1"))
        val r = rows.first()
        assertFalse(QuickAddTiles.opens(somethingOpen = false, mayBook = false, people = setOf(r.key), row = r, cell = r.cells.single()))
    }

    @Test
    fun onlyBookableOperativesOpenQuickAdd() = runTest {
        val open = QuickAddTiles.people(engine, rows, users, operatives)
        // U-3 is a pending sign-up and OP-4 inactive (`isBookablePerson` false); U-2 is a manager (P201); M-1 has only a
        // Managers row; the unresolved row is nobody.
        assertEquals(setOf("account:u-1", "operative:op-2"), open)
        val pending = rows[2]
        assertFalse(QuickAddTiles.opens(somethingOpen = false, mayBook = true, people = open!!, row = pending, cell = pending.cells.single()))
    }

    @Test
    fun noAnswerOpensNothing() = runTest {
        assertNull(QuickAddTiles.people(Canned(emptyMap()), rows, users, operatives))
    }

    @Test
    fun aTapWhileQuickAddIsOpenDoesNothing() {
        val r = rows.first()
        assertTrue(QuickAddTiles.opens(somethingOpen = false, mayBook = true, people = setOf(r.key), row = r, cell = r.cells.single()))
        assertFalse(QuickAddTiles.opens(somethingOpen = true, mayBook = true, people = setOf(r.key), row = r, cell = r.cells.single()))
    }

    private companion object {
        const val DAY = "2026-12-16"
        val ANSWERS: Map<String, String> = mapOf(
    """isBookablePerson [{"id":"U-1","firstName":"Ann","surname":"Op","role":"operative","status":"active"}]""" to """true""",
    """taskViewerRole [{"id":"U-1","firstName":"Ann","surname":"Op","role":"operative","status":"active"}]""" to """{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true}""",
    """isBookablePerson [{"id":"U-2","firstName":"Max","surname":"Mo","role":"manager","status":"active"}]""" to """true""",
    """taskViewerRole [{"id":"U-2","firstName":"Max","surname":"Mo","role":"manager","status":"active"}]""" to """{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""",
    """isBookablePerson [{"id":"U-3","firstName":"Pat","surname":"Pending","role":"operative","status":"pending"}]""" to """false""",
    """taskViewerRole [{"id":"U-3","firstName":"Pat","surname":"Pending","role":"operative","status":"pending"}]""" to """{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true}""",
    """labourBookingKind [{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true,"isActive":true}]""" to """"operative"""",
    """labourBookingKind [{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false,"isActive":true}]""" to """"manager"""",
    """labourBookingKind [{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true,"isActive":false}]""" to """null""",
    """isBookablePerson [{"id":"OP-2","name":"Bob Bee","isActive":true}]""" to """true""",
    """isBookablePerson [{"id":"OP-4","name":"Old Gone","isActive":false}]""" to """false""",
    """canWriteBooking [{"role":{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false},"ids":["A-1"],"uid":"A-1","email":null},{"collection":"bookings","projectId":"J1"},{"id":"J1","jobNumber":"J1"},[]]""" to """true""",
    """canWriteBooking [{"role":{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true},"ids":["U-1"],"uid":"U-1","email":null},{"collection":"bookings","projectId":"J1"},{"id":"J1","jobNumber":"J1"},[]]""" to """false""",
        )
    }
}
