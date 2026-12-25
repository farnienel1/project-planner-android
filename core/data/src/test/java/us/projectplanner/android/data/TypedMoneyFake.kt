package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive

internal const val TYPED_MONEY_UNCLEAR = "Type the amount like 1250, 1,250 or 1,250.50."

/** `typedMoney` (1.181.0) for the texts these tests type; the real one is asked on the emulator (`TypedAmountRulesTest`). */
internal val cannedTypedMoney: Pair<String, (JsonArray) -> JsonElement> = "typedMoney" to { a: JsonArray ->
    val amount = mapOf("250.00" to "250", "£1,250" to "1250", "10" to "10", "5" to "5", "0" to "0")
    val answer = when (val typed = a[0].jsonPrimitive.content) {
        "" -> """{"amount":null,"error":null}"""
        "1,25", "ten", "-3" -> """{"amount":null,"error":"$TYPED_MONEY_UNCLEAR"}"""
        else -> """{"amount":${amount.getValue(typed)},"error":null}"""
    }
    Json.parseToJsonElement(answer)
}
