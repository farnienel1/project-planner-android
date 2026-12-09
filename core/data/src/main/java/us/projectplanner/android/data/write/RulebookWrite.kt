package us.projectplanner.android.data.write

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * One partial update as a rulebook write builder answers it: `set` (field path → value) and `remove` (field paths to
 * delete), the `{ set, remove }` shape of `documentWriteFields` and the other `…WriteFields` builders (RULEBOOK §1
 * "Partial writes only"). Plain data: the values are the rulebook's, never worked out here.
 */
data class RulebookWrite(val set: JsonObject, val remove: List<String> = emptyList()) {
    /** Nothing changed: no write is made (RULEBOOK §1 "Never re-save what you didn't change"). */
    val isEmpty: Boolean get() = set.isEmpty() && remove.isEmpty()

    companion object {
        /**
         * Reads a `{ set, remove }` answer. Null when the answer is not that shape (no answer is never a write).
         * A builder that answers null ("nothing to write") gives null too; the caller treats both as no write.
         */
        fun fromAnswer(answer: JsonElement?): RulebookWrite? {
            val obj = answer as? JsonObject ?: return null
            val set = obj["set"] as? JsonObject ?: return null
            val remove = when (val r = obj["remove"]) {
                null, is JsonNull -> emptyList()
                is JsonArray -> r.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
                else -> return null
            }
            return RulebookWrite(set, remove)
        }
    }
}

/**
 * Turns rulebook JSON into the values Firestore stores. Plain conversion, no business rule: strings, booleans, whole
 * numbers as Long, other numbers as Double, objects as maps, arrays as lists.
 *
 * The packed script cannot hold a Firestore Timestamp, so builders that need a time take a token text (for example
 * `LEGAL_PACK_ACCEPTED_AT_TOKEN`) and every string equal to a key of [tokens] is swapped for its value, as iOS does.
 */
object FirestoreValues {
    fun convert(value: JsonElement, tokens: Map<String, Any?> = emptyMap()): Any? = when (value) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            value.isString -> if (tokens.containsKey(value.content)) tokens[value.content] else value.content
            value.booleanOrNull != null -> value.booleanOrNull
            value.longOrNull != null -> value.longOrNull
            else -> value.doubleOrNull
        }
        is JsonObject -> value.mapValues { (_, v) -> convert(v, tokens) }
        is JsonArray -> value.map { convert(it, tokens) }
    }

    /**
     * The field map of one Firestore `update`: every `set` path with its value, every `remove` path with
     * [deleteValue] (Firestore's delete sentinel). Dotted keys are field paths, so only those fields change.
     */
    fun updateMap(write: RulebookWrite, deleteValue: Any, tokens: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        write.set.forEach { (path, v) -> out[path] = convert(v, tokens) }
        write.remove.forEach { path -> if (!write.set.containsKey(path)) out[path] = deleteValue }
        return out
    }
}
