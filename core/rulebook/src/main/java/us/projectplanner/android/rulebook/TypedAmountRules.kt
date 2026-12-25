package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// Money as a person types it (RULEBOOK §4.2, 1.181.0, P778 and P497; web `lib/canonical/typedMoney.ts`): one reading for every
// pay rate and every amount. iOS has no wrapper yet (three readings: `parseDayRate`, `OperativesView`, the ⚙ sheet). Kotlin only
// passes the text on and tells the three answers apart; null means the engine had no answer.

/** What `typedMoney` made of a typed text. [Nothing] and [Refused] both have no amount, so they are never one null. */
sealed interface TypedAmount {
    data class Amount(val value: Double) : TypedAmount

    /** The box is empty: each form keeps its own rule for that. */
    data object Nothing : TypedAmount

    /** The text cannot be read; [message] says how to type it, and nothing is saved. */
    data class Refused(val message: String) : TypedAmount
}

/**
 * `typedMoney(typed)`. [stored]: the amount a form's box opened with, which `moneyFieldValue(typed, stored)` passes on itself
 * while the box still shows it (18.375 from before stays 18.375); null for a new box.
 */
suspend fun RulebookEngine.typedMoney(typed: String, stored: Double? = null): TypedAmount? =
    typedMoneyOf(if (stored == null) JsonPrimitive(typed) else moneyFieldValue(typed, JsonPrimitive(stored)) ?: return null)

/** `moneyFieldValue(typed, stored)`: [stored] while the box still shows it, else the text. */
internal suspend fun RulebookEngine.moneyFieldValue(typed: String, stored: JsonElement): JsonPrimitive? =
    (call("moneyFieldValue", JsonArray(listOf(JsonPrimitive(typed), stored))).valueOrNull() as? JsonPrimitive)?.takeUnless { it is JsonNull }

/** `typedMoney` of a text, or of the number [moneyFieldValue] passes on: `{ amount, error }`, the error looked at first. */
internal suspend fun RulebookEngine.typedMoneyOf(value: JsonElement): TypedAmount? {
    val answer = call("typedMoney", JsonArray(listOf(value))).valueOrNull() as? JsonObject ?: return null
    val error = answer["error"] as? JsonPrimitive ?: return null
    val amount = answer["amount"] as? JsonPrimitive ?: return null
    return when {
        error.isString -> TypedAmount.Refused(error.content)
        error !is JsonNull -> null
        amount is JsonNull -> TypedAmount.Nothing
        else -> amount.takeUnless { it.isString }?.doubleOrNull?.let(TypedAmount::Amount)
    }
}
