package us.projectplanner.android.ui.dates

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The rulebook's own day answers for the day pickers' tests: `day-picker-canned.json`, produced by running the packed
 * `canonical-business.js` with node (`dayKeyInOrganizationZone`, `addCalendarDayKeys`). Anything not canned, a thrown
 * call (JSON null in the file) or [silent] gives no answer, as the engine does. Nothing here works a date out.
 */
class CannedDays(private val silent: Boolean = false) : RulebookEngine {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/day-picker-canned.json")!!.readText()).jsonObject

    /** Each call, as "function(arg|arg)". */
    val asked = mutableListOf<String>()

    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
        val key = args.joinToString("|") { (it as? JsonPrimitive)?.content ?: "null" }
        asked += "$function($key)"
        if (silent) return RuleAnswer.NoAnswer("silent")
        val value = (canned[function] as? JsonObject)?.get(key)
        return if (value == null || value is JsonNull) RuleAnswer.NoAnswer("not canned: $function($key)") else RuleAnswer.Value(value)
    }
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
}
