package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Warnings' annual-leave wrappers (WarningRowsRules.kt, rulebook 1.148.0, P166, known issue #108) answer from the real
 * packed rulebook with the contract's own samples (`ruleCalls` "leaveCoverageRowsForDays"), and the batched
 * `labourHolidayInput` and `isWarningRowInScope` give the single calls' answers in order. iOS main cd9b924 calls
 * `leaveCoverageRows` after building the people in Swift (`WarningsComputation.leaveRows`).
 */
@RunWith(AndroidJUnit4::class)
class LeaveCoverageRowsRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }

    @Test fun everyLeaveRowsSampleAnswersAsTheContract() = runTest {
        val all = samples("leaveCoverageRowsForDays")
        assertTrue("the contract has samples", all.size >= 8)
        all.forEach { sample ->
            val name = sample.getValue("name").jsonPrimitive.content
            assertEquals(name, sample.getValue("expected").jsonArray.map { it.jsonObject }, engine.leaveCoverageRowsForDays(sample.getValue("input").jsonObject))
        }
    }

    @Test fun aBadInputIsNoAnswer() = runTest {
        assertNull(engine.leaveCoverageRowsForDays(JsonObject(mapOf("bookings" to JsonPrimitive(3)))))
    }

    @Test fun theBatchedHolidayInputsAreTheSingleAnswersInOrder() = runTest {
        val records = listOf(
            Json.parseToJsonElement("""{"id":"h1","userId":"u1","operativeId":null,"startDayKey":"2026-12-08","endDayKey":"2026-12-08","timeSlot":"FULL DAY","status":"approved","approved":true}""").jsonObject,
            Json.parseToJsonElement("""{"id":"h2","userId":"u2","operativeId":"op2","startDayKey":"2026-12-09","endDayKey":"2026-12-10","timeSlot":"AM","status":"pending","approved":false}""").jsonObject,
        )
        assertEquals(records.map { engine.labourHolidayInput(it) }, engine.labourHolidayInputs(records))
        assertEquals(emptyList<JsonObject>(), engine.labourHolidayInputs(emptyList()))
        // As web `holidayRecordLabourInput`: the record's ids, days, slot and approval.
        assertEquals(
            Json.parseToJsonElement("""{"id":"h1","userId":"u1","operativeId":null,"startDayKey":"2026-12-08","endDayKey":"2026-12-08","timeSlot":"FULL DAY","approved":true}"""),
            engine.labourHolidayInputs(records)!!.first(),
        )
    }

    @Test fun theBatchedScopeChecksAreTheSingleAnswersInOrder() = runTest {
        val scope = Json.parseToJsonElement("""{"kind":"manager","jobIds":["job-1"],"personIds":["u-mia"],"personEmails":["mia@site.test"]}""").jsonObject
        val rows = listOf(
            // Ids compared without case, as the rule does.
            JsonObject(mapOf("jobIds" to JsonArray(listOf(JsonPrimitive("JOB-1"))), "personIds" to JsonArray(emptyList()))),
            JsonObject(mapOf("jobIds" to JsonArray(emptyList()), "personIds" to JsonArray(listOf(JsonPrimitive("U-MIA"))))),
            JsonObject(mapOf("jobIds" to JsonArray(listOf(JsonPrimitive("job-9"))), "personIds" to JsonArray(listOf(JsonPrimitive("u-olly"))))),
        )
        assertEquals(rows.map { engine.isWarningRowInScope(scope, it) }, engine.isWarningRowInScopeEach(scope, rows))
        assertEquals(listOf(true, true, false), engine.isWarningRowInScopeEach(scope, rows))
        assertEquals(emptyList<Boolean>(), engine.isWarningRowInScopeEach(scope, emptyList()))
    }
}
