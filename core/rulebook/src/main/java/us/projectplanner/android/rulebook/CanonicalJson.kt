package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal

/**
 * JSON text with sorted keys and normalised numbers, so equal values compare equal however they were written
 * (iOS compares with `.sortedKeys`). Used by the parity tests to compare engine answers with the fixtures.
 */
internal object CanonicalJson {
    fun of(text: String?): String = if (text == null) "<no answer>" else write(Json.parseToJsonElement(text))

    fun of(answer: RuleAnswer): String = when (answer) {
        is RuleAnswer.Value -> write(answer.json)
        is RuleAnswer.NoAnswer -> "<no answer: ${answer.reason}>"
    }

    fun write(value: JsonElement?): String = when (value) {
        null, JsonNull -> "null"
        is JsonObject -> value.keys.sorted().joinToString(",", "{", "}") { JsonPrimitive(it).toString() + ":" + write(value[it]) }
        is JsonArray -> value.joinToString(",", "[", "]") { write(it) }
        is JsonPrimitive -> when {
            value.isString -> value.toString()
            value.content == "true" || value.content == "false" -> value.content
            else -> runCatching { BigDecimal(value.content).stripTrailingZeros().toPlainString() }.getOrDefault(value.content)
        }
    }
}
