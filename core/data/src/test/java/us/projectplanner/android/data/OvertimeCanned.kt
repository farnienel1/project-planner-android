package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
 * what was recorded fails instead of guessing. [silent] functions get no answer on purpose.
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

    private fun answer(function: String, args: JsonArray, constant: Boolean, silent: Set<String>): RuleAnswer {
        if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
        words(function, args)?.let { return RuleAnswer.Value(JsonPrimitive(it)) }
        val hit = calls[key(function, constant, args)] ?: return RuleAnswer.NoAnswer("not canned: $function $args")
        return RuleAnswer.Value(hit["answer"]!!)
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
            "overtimeRequestLineText" -> "$id asks to ${line?.get("action")?.jsonPrimitive?.content}"
            else -> null
        }
    }

    fun engine(silent: Set<String> = emptySet()): RulebookEngine = object : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args, false, silent)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args, it.constant, silent) }
    }
}
