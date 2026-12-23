package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Edit booking's slot wrappers (BookingEditRules.kt) answer from the real packed rulebook (§4.3, 1.144.0, P74). Every
 * `editSlotChoices` and `editSlotSave` entry of CrossPlatformContract.json's `ruleCalls` goes through its wrapper and
 * reads back as the contract's answer. iOS twins: none yet (iOS decides these in Swift: `slotOffered`,
 * `OperativeCustomHoursSheet.validateAndSave`).
 */
@RunWith(AndroidJUnit4::class)
class BookingEditSlotRulesTest {
    private val engine get() = TestEngine.engine

    private fun contract(function: String) = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.flag(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
    private fun json(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

    private fun times(start: String?, end: String?): JsonElement =
        if (start == null || end == null) JsonNull else JsonObject(mapOf("start" to json(start), "end" to json(end)))

    private fun write(c: EditSlotChoices) = JsonObject(mapOf(
        "chips" to JsonArray(c.chips.map { JsonObject(mapOf("value" to json(it.value), "label" to json(it.label))) }),
        "selected" to json(c.selected),
        "storedSlotKnown" to JsonPrimitive(c.storedSlotKnown),
        "openedTimes" to times(c.openedStart, c.openedEnd),
    ))

    private fun write(f: EditSlotFields) = JsonObject(mapOf(
        "timeSlot" to json(f.timeSlot),
        "workStartTime" to json(f.workStartTime),
        "workEndTime" to json(f.workEndTime),
        "isBreakRemoved" to JsonPrimitive(f.isBreakRemoved),
    ))

    @Test fun everyContractSlotChoiceReadsThroughTheWrapper() = runTest {
        val entries = contract("editSlotChoices")
        assertTrue("editSlotChoices entries: ${entries.size}", entries.size >= 6)
        for (e in entries) {
            val input = e.getValue("input").jsonObject
            val got = engine.editSlotChoices(
                storedTimeSlot = input.text("storedTimeSlot"),
                workStartTime = input.text("workStartTime"),
                workEndTime = input.text("workEndTime"),
                dayKey = input.text("dayKey")!!,
                timeZone = input.text("timeZone")!!,
                policy = input.getValue("policyState"),
            )
            val name = e.getValue("name").jsonPrimitive.content
            assertNotNull(name, got)
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(write(got!!)))
        }
    }

    @Test fun everyContractSlotSaveReadsThroughTheWrapper() = runTest {
        val entries = contract("editSlotSave")
        assertTrue("editSlotSave entries: ${entries.size}", entries.size >= 7)
        for (e in entries) {
            val input = e.getValue("input").jsonObject
            val asked = input.getValue("times").jsonObject
            // The contract gives the times the screen opened with; the wrapper takes the screen's own "did they move".
            val opened = input["openedTimes"] as? JsonObject
            val moved = opened == null || opened.text("start") != asked.text("workStartTime") || opened.text("end") != asked.text("workEndTime")
            val stored = (input["stored"] as? JsonObject)?.let {
                EditSlotFields(it.text("timeSlot"), it.text("workStartTime"), it.text("workEndTime"), it.flag("isBreakRemoved")!!)
            }
            val got = engine.editSlotSave(
                chip = input.text("chip")!!,
                collection = input.text("collection")!!,
                start = asked.text("workStartTime")!!,
                end = asked.text("workEndTime")!!,
                breakRemoved = asked.flag("isBreakRemoved")!!,
                fullDayBreakRemoved = input.flag("fullDayBreakRemoved"),
                timesChanged = moved,
                stored = stored,
            )
            val name = e.getValue("name").jsonPrimitive.content
            assertNotNull(name, got)
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(write(got!!)))
        }
    }
}
