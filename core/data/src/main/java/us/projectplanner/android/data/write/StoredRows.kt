package us.projectplanner.android.data.write

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Writing a stored value back as it was read. A document read in a transaction comes as rulebook JSON
 * ([us.projectplanner.android.data.FirestoreJson]), where a Firestore Timestamp is `{"seconds": …, "nanoseconds": …}`.
 * Written back as JSON that would become a map. [tokenized] swaps each such object for a token text and gives the
 * Timestamp each token stands for, to pass as a write's `tokens` ([FirestoreValues.convert]), so the Timestamp is written
 * again to the nanosecond. Plumbing only: nothing about the data is decided here.
 *
 * Used where an array must be written whole because Firestore cannot change one element of it: a timesheet's
 * `expenseEntries` / `priceWorkEntries` when a reviewer's decision changes one entry's inline `managerDecision`
 * (RULEBOOK §8: "the inline `managerDecision` … is still written for older builds"; iOS writes the arrays in
 * `TimesheetDraftStore.saveToCloud`).
 */
object StoredRows {
    private const val TOKEN_PREFIX = "\u0000pp-stored-timestamp:"

    /** [value] with every stored Timestamp replaced by a token, and the tokens' Timestamps from [timestamp]. */
    fun tokenized(value: JsonElement, timestamp: (seconds: Long, nanoseconds: Int) -> Any): Pair<JsonElement, Map<String, Any?>> {
        val tokens = LinkedHashMap<String, Any?>()
        fun walk(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> storedInstant(element)?.let { (seconds, nanos) ->
                val token = "$TOKEN_PREFIX${tokens.size}"
                tokens[token] = timestamp(seconds, nanos)
                JsonPrimitive(token)
            } ?: JsonObject(element.mapValues { (_, v) -> walk(v) })
            is JsonArray -> JsonArray(element.map(::walk))
            else -> element
        }
        return walk(value) to tokens
    }

    /** `{seconds, nanoseconds}` and nothing else, both whole numbers: how a stored Timestamp is read. */
    private fun storedInstant(row: JsonObject): Pair<Long, Int>? {
        if (row.keys != setOf("seconds", "nanoseconds")) return null
        val seconds = (row["seconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
        val nanos = (row["nanoseconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return null
        return seconds to nanos
    }
}
