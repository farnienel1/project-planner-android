package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The rulebook's own answers from a test resource made by running web's `lib/canonical` with node: a function, the exact
 * arguments Android must pass and the answer. Only a call whose arguments match is answered ([missed] lists the others),
 * so a test on it also proves what Android passes. The same file is checked against the packed rulebook on the emulator.
 */
internal open class RecordedEngine(resource: String, private val silent: Set<String> = emptySet()) : RulebookEngine {
    private val file: JsonObject = Json.parseToJsonElement(RecordedEngine::class.java.getResource(resource)!!.readText()).jsonObject
    private val recorded = file["calls"]!!.jsonArray.map { it.jsonObject }
    val missed = mutableListOf<String>()

    /** The input documents the answers were made with. */
    fun ref(name: String): JsonElement = file["refs"]!!.jsonObject[name]!!

    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

    private fun answer(function: String, args: JsonArray): RuleAnswer {
        if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
        val given = normal(args)
        recorded.firstOrNull { it["function"]!!.jsonPrimitive.content == function && normal(it["args"]!!) == given }
            ?.let { return RuleAnswer.Value(it["answer"]!!) }
        cannedWriteRules[function]?.let { return RuleAnswer.Value(it(args)) }
        missed += "$function $args"
        return RuleAnswer.NoAnswer("not recorded: $function")
    }

    /** Numbers by value: the packed script writes 4 where Kotlin passes 4.0. */
    private fun normal(value: JsonElement): JsonElement = when (value) {
        is JsonNull -> value
        is JsonPrimitive -> if (value.isString || value.booleanOrNull != null) value else JsonPrimitive(value.content.toDouble())
        is JsonObject -> JsonObject(value.mapValues { normal(it.value) })
        is JsonArray -> JsonArray(value.map(::normal))
    }
}
