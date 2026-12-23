package us.projectplanner.android.data.write

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * A `timesheetSavePlan` update as the write layer writes it (RULEBOOK §8 1.139.0). Plain conversion, no business rule:
 *
 * - every `timestampFields` path ("the written key, then the way into its value", e.g. `expenseEntries.0.date`) holds
 *   epoch milliseconds, or `{ seconds, nanoseconds }` in a row kept as stored; each becomes a token whose value is the
 *   SDK Timestamp (web `withTimestamps`);
 * - `deleteKeys` are deleted; `serverTimestampFields` are written as the server time.
 *
 * Null when a path does not lead to an instant: the plan is not written (no answer is never a write).
 */
data class SavePlanWrite(val write: RulebookWrite, val tokens: Map<String, Any?>, val serverTimeFields: List<String>) {
    companion object {
        private const val TOKEN_PREFIX = "\u0000pp-plan-timestamp:"

        fun from(
            plan: JsonObject,
            epochMs: (Long) -> Any,
            stored: (seconds: Long, nanoseconds: Int) -> Any,
        ): SavePlanWrite? {
            val update = plan["update"] as? JsonObject ?: return null
            val paths = plan.strings("timestampFields") ?: return null
            val deleteKeys = plan.strings("deleteKeys") ?: return null
            val serverTime = plan.strings("serverTimestampFields") ?: return null
            val tokens = LinkedHashMap<String, Any?>()
            val out = LinkedHashMap<String, JsonElement>(update)
            for (path in paths) {
                // The written key may itself be dotted (`extraEntryReviews.{id}`): the longest key the path starts with.
                val key = update.keys.filter { path == it || path.startsWith("$it.") }.maxByOrNull { it.length } ?: return null
                val steps = path.removePrefix(key).removePrefix(".").split('.').filter(String::isNotEmpty)
                val token = "$TOKEN_PREFIX${tokens.size}"
                val value = valueAt(out.getValue(key), steps) ?: return null
                tokens[token] = instantOf(value, epochMs, stored) ?: return null
                out[key] = replaced(out.getValue(key), steps, JsonPrimitive(token)) ?: return null
            }
            return SavePlanWrite(RulebookWrite(JsonObject(out), deleteKeys), tokens, serverTime)
        }

        private fun child(element: JsonElement, step: String): JsonElement? = when (element) {
            is JsonObject -> element[step]
            is JsonArray -> step.toIntOrNull()?.let(element::getOrNull)
            else -> null
        }

        private fun valueAt(element: JsonElement, steps: List<String>): JsonElement? =
            steps.fold<String, JsonElement?>(element) { at, step -> at?.let { child(it, step) } }

        /** [element] with the value at [steps] swapped for [with]; null when the path does not exist. */
        private fun replaced(element: JsonElement, steps: List<String>, with: JsonElement): JsonElement? {
            if (steps.isEmpty()) return with
            val step = steps.first()
            val inner = replaced(child(element, step) ?: return null, steps.drop(1), with) ?: return null
            return when (element) {
                is JsonObject -> JsonObject(element + (step to inner))
                is JsonArray -> JsonArray(element.toMutableList().also { it[step.toInt()] = inner })
                else -> null
            }
        }

        private fun instantOf(value: JsonElement, epochMs: (Long) -> Any, stored: (Long, Int) -> Any): Any? = when (value) {
            is JsonPrimitive -> value.takeUnless { it.isString }?.longOrNull?.let(epochMs)
            is JsonObject -> {
                val seconds = (value["seconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
                val nanos = (value["nanoseconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                if (seconds != null && nanos != null && value.keys == setOf("seconds", "nanoseconds")) stored(seconds, nanos) else null
            }
            else -> null
        }

        private fun JsonObject.strings(name: String): List<String>? = (this[name] as? JsonArray)?.map {
            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null
        }
    }
}
