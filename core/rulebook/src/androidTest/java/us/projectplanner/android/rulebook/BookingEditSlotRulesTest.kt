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
 * Edit booking's slot wrappers (BookingEditRules.kt) answer from the real packed rulebook (§4.3, 1.144.0, P74, and
 * 1.160.0). Every `editSlotChoices`, `editSlotSave` and `editHoursOnlySave` entry of CrossPlatformContract.json's `ruleCalls` goes through its wrapper and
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

    private fun write(s: EditSlotSave) = JsonObject(mapOf(
        "timeSlot" to json(s.fields.timeSlot),
        "workStartTime" to json(s.fields.workStartTime),
        "workEndTime" to json(s.fields.workEndTime),
        "isBreakRemoved" to JsonPrimitive(s.fields.isBreakRemoved),
        "hoursChanged" to JsonPrimitive(s.hoursChanged),
    ))

    private fun stored(input: JsonObject): EditSlotFields? = (input["stored"] as? JsonObject)?.let {
        EditSlotFields(it.text("timeSlot"), it.text("workStartTime"), it.text("workEndTime"), it.flag("isBreakRemoved") ?: false)
    }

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
            val opened = input["openedTimes"] as? JsonObject
            val got = engine.editSlotSave(
                chip = input.text("chip")!!,
                collection = input.text("collection")!!,
                start = asked.text("workStartTime")!!,
                end = asked.text("workEndTime")!!,
                breakRemoved = asked.flag("isBreakRemoved")!!,
                fullDayBreakRemoved = input.flag("fullDayBreakRemoved"),
                openedStart = opened?.text("start"),
                openedEnd = opened?.text("end"),
                stored = stored(input),
                storedCollection = (input["stored"] as? JsonObject)?.text("collection") ?: input.text("collection")!!,
            )
            val name = e.getValue("name").jsonPrimitive.content
            assertNotNull(name, got)
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(write(got!!)))
        }
    }

    /** 1.188.0 (point 145): what the lunch question is asked about. */
    @Test fun everyContractBreakWarningHoursReadsThroughTheWrapper() = runTest {
        val entries = contract("editSlotBreakWarningHours")
        assertTrue("editSlotBreakWarningHours entries: ${entries.size}", entries.size >= 2)
        for (e in entries) {
            val input = e.getValue("input").jsonObject
            val hours = input.getValue("hours").jsonObject
            val saved = EditSlotSave(
                EditSlotFields(hours.text("timeSlot"), hours.text("workStartTime"), hours.text("workEndTime"), hours.flag("isBreakRemoved")!!),
                input.flag("hoursChanged")!!,
            )
            val name = e.getValue("name").jsonPrimitive.content
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(engine.editSlotBreakWarningHours(input.text("chip")!!, saved)!!))
        }
    }

    @Test fun everyContractHoursOnlySaveReadsThroughTheWrapper() = runTest {
        val entries = contract("editHoursOnlySave")
        assertTrue("editHoursOnlySave entries: ${entries.size}", entries.size >= 2)
        for (e in entries) {
            val input = e.getValue("input").jsonObject
            val asked = input.getValue("times").jsonObject
            val opened = input.getValue("openedTimes").jsonObject
            val got = engine.editHoursOnlySave(asked.text("start")!!, asked.text("end")!!, opened.text("start")!!, opened.text("end")!!, stored(input)!!)
            val name = e.getValue("name").jsonPrimitive.content
            assertNotNull(name, got)
            assertEquals(name, CanonicalJson.write(e["expected"]), CanonicalJson.write(write(got!!)))
        }
    }

    /** What the two hours pages count: a Morning by its slot (4h), the same times as custom hours by the clock (4.5h). */
    @Test fun aHalfDayNobodyChangedIsPaidByItsSlot() = runTest {
        val policy = contract("editSlotChoices").first().getValue("input").jsonObject.getValue("policyState")
        val opened = engine.editSlotChoices("AM", null, null, "2026-12-09", "Europe/London", policy)!!
        val (start, end) = opened.openedStart!! to opened.openedEnd!!
        val saved = engine.editSlotSave("AM", "bookings", start, end, false, false, start, end, EditSlotFields("AM", null, null, false))!!
        assertEquals(EditSlotFields("AM", null, null, false), saved.fields)
        fun asked(h: EditSlotFields) = JsonObject(mapOf(
            "timeSlot" to json(h.timeSlot), "workStartTime" to json(h.workStartTime), "workEndTime" to json(h.workEndTime),
            "isBreakRemoved" to JsonPrimitive(h.isBreakRemoved), "otMultiplierOverride" to JsonNull,
        ))
        val (slot, custom) = engine.payrollHoursResultEach(
            listOf(asked(saved.fields), asked(EditSlotFields("CUSTOM_HOURS", start, end, false))), "2026-12-09", policy, "Europe/London",
        )!!.map { it.getValue("totalPaidHours").jsonPrimitive.content.toDouble() }
        assertEquals("$start to $end", listOf(4.0, 4.5), listOf(slot, custom))
    }
}
