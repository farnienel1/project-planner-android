package us.projectplanner.android.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * Which save lost something (rulebook 1.190.0, point 41): the phone says "saved" for every other one, and the page goes to the
 * notice for that one. [plan] stands for `timesheetSavePlan`: its `notSaved` is what was shown already and what this save loses.
 */
class TimesheetNotSavedTest {
    private val session = Session("m1", "pat@example.test", "org1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val parking = JsonPrimitive("Parking")
    private val fuel = JsonPrimitive("Fuel")
    private val asked = mutableListOf<JsonObject>()
    private var answers = true

    private val plan: (JsonArray) -> JsonElement = { a ->
        val input = a[0].jsonObject.also(asked::add)
        val own = input.getValue("loses").jsonArray
        val left = input["notSavedShown"]?.jsonArray.orEmpty().filter { it !in own } + own
        if (answers) JsonObject(mapOf("action" to JsonPrimitive("update")) + if (left.isEmpty()) emptyMap() else mapOf("notSaved" to JsonArray(left))) else JsonNull
    }
    private val notSaved = TimesheetNotSaved(CannedEngine(mapOf(
        "timesheetSavePlan" to plan,
        "timesheetNotSavedMessage" to { a -> JsonPrimitive("Not saved: ${a[0].jsonArray.joinToString { (it as JsonPrimitive).content }}") },
    )))

    private suspend fun save(vararg loses: JsonPrimitive) =
        notSaved.saved(session, "sheet1", notSaved.plan(session, "sheet1", mapOf("loses" to JsonArray(loses.toList())))!!)

    private suspend fun notice() = notSaved.notice(session, "sheet1").first()

    @Test fun onlyTheSaveThatLostSomethingIsNotSaidToBeSaved() = runTest {
        save()
        assertFalse(notSaved.lastSaveLost(session, "sheet1"))
        assertNull(notice())
        save(parking)
        assertTrue(notSaved.lastSaveLost(session, "sheet1"))
        assertFalse("another sheet lost nothing", notSaved.lastSaveLost(session, "sheet2"))
        val first = notice()!!
        assertEquals("Not saved: Parking", first.message)
        // Another entry is saved while the first is still said: the page does not move, and that one is saved.
        save()
        assertFalse(notSaved.lastSaveLost(session, "sheet1"))
        assertEquals(first, notice())
        // The same decision lost again: the words are the same, and the page goes to them again.
        save(parking)
        assertTrue(notSaved.lastSaveLost(session, "sheet1"))
        assertEquals("Not saved: Parking", notice()!!.message)
        assertNotEquals(first.loss, notice()!!.loss)
        save(fuel)
        assertEquals("Not saved: Parking, Fuel", notice()!!.message)
        assertTrue(notSaved.lastSaveLost(session, "sheet1"))
        notSaved.close(session, "sheet1")
        assertNull(notice())
        assertFalse(notSaved.lastSaveLost(session, "sheet1"))
    }

    /** The server had it already, so nothing was planned: that save lost nothing, and what is said stays. */
    @Test fun aSaveThatWasThereAlreadyLeavesTheNoticeAsItIs() = runTest {
        save(parking)
        val said = notice()
        notSaved.saved(session, "sheet1", null)
        assertEquals(said, notice())
        assertFalse(notSaved.lastSaveLost(session, "sheet1"))
    }

    /** Asked a second time only when something is shown already and something is left to say. */
    @Test fun theRuleIsAskedAgainOnlyToTellTheLossesApart() = runTest {
        save(parking)
        assertEquals(1, asked.size)
        save()
        assertEquals(listOf(Json.parseToJsonElement("""["Parking"]"""), null), asked.drop(1).map { it["notSavedShown"] })
        answers = false
        assertNull(notSaved.plan(session, "sheet1", mapOf("loses" to JsonArray(emptyList()))))
    }
}
