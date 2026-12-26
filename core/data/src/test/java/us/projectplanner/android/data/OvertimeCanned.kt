package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The rulebook's answers for the overtime tests. `overtime-canned.json` was produced by running these same tests against
 * the packed `canonical-business.js` 1.122.2 with node: every call they make, with its exact arguments and the
 * rulebook's answer. A call that is not canned gets no answer, as an engine that is down, so a test that drifts from
 * what was recorded fails instead of guessing. [silent] functions get no answer on purpose; [given] ones a test's own.
 */
internal object OvertimeCanned {
    private val calls: Map<String, JsonObject> by lazy {
        val doc = Json.parseToJsonElement(javaClass.getResource("/overtime-canned.json")!!.readText()).jsonObject
        doc["calls"]!!.jsonArray.associate { raw ->
            val c = raw.jsonObject
            key(c["function"]!!.jsonPrimitive.content, (c["constant"] as? JsonPrimitive)?.content == "true", c["args"]!!.jsonArray) to c
        }
    }

    private fun key(function: String, constant: Boolean, args: JsonArray) = "$function|$constant|$args"

    private fun answer(function: String, args: JsonArray, constant: Boolean, silent: Set<String>, given: Map<String, (JsonArray) -> JsonElement>): RuleAnswer {
        if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
        given[function]?.let { return RuleAnswer.Value(it(args)) }
        figureDateAnswers[function]?.let { return RuleAnswer.Value(it(args)) }
        if (function == "overtimePendingRequests") return RuleAnswer.Value(waiting(args))
        words(function, args)?.let { return RuleAnswer.Value(JsonPrimitive(it)) }
        val hit = calls[key(function, constant, args)] ?: return RuleAnswer.NoAnswer("not canned: $function $args")
        return RuleAnswer.Value(hit["answer"]!!)
    }

    /**
     * The requests that wait (1.175.0, after the recording): a stand-in that leaves out the answered ones only. Which days count
     * and the order are checked against the packed rulebook in `PayePagesRulesTest`.
     */
    fun waiting(args: JsonArray) = JsonArray(args[0].jsonArray.filter { it.jsonObject["status"] == JsonPrimitive("pending") })

    /**
     * `overtimeReportCheck` (1.194.2): a stand-in that only says how far the lists it was given had come. What makes a report out of
     * date is asked of the packed rulebook in `OvertimeSendReturnReportWrappersTest`.
     */
    fun howFarRead(args: JsonArray): JsonElement {
        val reads = args[0].jsonObject.getValue("reads").jsonObject.values.map { it.jsonPrimitive.content }
        return JsonPrimitive(if ("failed" in reads) "unread" else if ("reading" in reads) "checking" else "upToDate")
    }

    /**
     * The words under a line (1.172.0, after the recording): stand-ins that only say which line and slot were asked about.
     * The real words are checked against the packed rulebook in `PayePagesRulesTest`.
     */
    private fun words(function: String, args: JsonArray): String? {
        val line = args.firstOrNull() as? JsonObject
        val id = line?.get("bookingId")?.jsonPrimitive?.content
        return when (function) {
            "overtimeLineDetailText" -> "detail of $id, slot ${args[1].jsonPrimitive.content}"
            // Which stored shift was put into words: a line with no times never shows the stored word itself.
            "bookingShiftLabel" -> "words of ${args[0].jsonPrimitive.content}"
            "overtimeRequestLineText" -> "$id asks to ${line?.get("action")?.jsonPrimitive?.content}"
            // The totals recorded here are whole and half hours; the real words: `MyProfileRulesTest`.
            "formatOverviewHours" -> args[0].jsonPrimitive.content.removeSuffix(".0")
            else -> null
        }
    }

    fun engine(silent: Set<String> = emptySet(), given: Map<String, (JsonArray) -> JsonElement> = emptyMap()): RulebookEngine = object : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args, false, silent, given)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args, it.constant, silent, given) }
    }
}
