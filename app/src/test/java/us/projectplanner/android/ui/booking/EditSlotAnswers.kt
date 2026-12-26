package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The packed rulebook's own answers for `editSlotChoices`, `editSlotSave`, `editSlotBreakWarningHours` and `editHoursOnlySave`
 * (`booking-edit-slots-canned.json`, produced with node), looked up by what was asked. A question that was not produced fails the test: nothing here works
 * an answer out. The real engine is tested on the emulator (`BookingEditSlotRulesTest`).
 */
internal object EditSlotAnswers {
    val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/booking-edit-slots-canned.json")!!.readText()).jsonObject

    private fun JsonObject.key(vararg names: String): String =
        names.joinToString("|") { (this[it] as? JsonPrimitive)?.takeIf { v -> v !is JsonNull }?.content ?: "-" }

    private fun find(section: String, key: String): JsonElement =
        canned[section]!!.jsonObject[key] ?: error("$section was not asked of the packed script for $key")

    /** The answer when [function] is one of the four, else null. */
    fun answer(function: String, args: JsonArray): JsonElement? = when (function) {
        "editSlotChoices" -> find("choices", args[0].jsonObject.key("storedTimeSlot", "workStartTime", "workEndTime", "dayKey"))
        "editSlotSave" -> {
            val input = args[0].jsonObject
            val slot = arrayOf("workStartTime", "workEndTime", "isBreakRemoved")
            find(
                "save",
                listOf(
                    input["stored"]!!.jsonObject.key("collection", "timeSlot", *slot),
                    input.key("chip"),
                    input["times"]!!.jsonObject.key(*slot),
                    input.key("fullDayBreakRemoved"),
                    input["openedTimes"]!!.jsonObject.key("start", "end"),
                ).joinToString("|"),
            )
        }
        "editSlotBreakWarningHours" -> {
            val input = args[0].jsonObject
            find("breakWarningHours", input.key("chip", "hoursChanged") + "|" + input["hours"]!!.jsonObject.key("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"))
        }
        "editHoursOnlySave" -> {
            val input = args[0].jsonObject
            find(
                "hoursOnly",
                listOf(
                    input["stored"]!!.jsonObject.key("timeSlot", "workStartTime", "workEndTime", "isBreakRemoved"),
                    input["openedTimes"]!!.jsonObject.key("start", "end"),
                    input["times"]!!.jsonObject.key("start", "end"),
                ).joinToString("|"),
            )
        }
        else -> null
    }
}

/** The four hours fields of a changed booking as the editor hands them over: always together (RULEBOOK §1). */
internal fun hours(slot: String, start: String?, end: String?, breakRemoved: Boolean = false) = JsonObject(mapOf(
    "timeSlot" to JsonPrimitive(slot),
    "workStartTime" to (start?.let(::JsonPrimitive) ?: JsonNull),
    "workEndTime" to (end?.let(::JsonPrimitive) ?: JsonNull),
    "isBreakRemoved" to JsonPrimitive(breakRemoved),
))
