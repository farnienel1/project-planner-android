package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The signed-out email forms (parity A2 Login, A3 Reset password; RULEBOOK §14, P12, 1.157.0). The checks and their
// words are the rulebook's; they never say whether an account exists. Neither call is memoised: what was typed (the
// password above all) stays out of the engine's cache.

/**
 * `signInFormMessages({ email, password })`: every message the sign-in form shows, the email's first; empty when it may
 * be sent. iOS: `AuthFormValidation.loginMessages(email:password:)`. Null: no answer.
 */
suspend fun RulebookEngine.signInFormMessages(email: String, password: String): List<String>? {
    val input = JsonObject(mapOf("email" to JsonPrimitive(email), "password" to JsonPrimitive(password)))
    val answer = call("signInFormMessages", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return answer.map { (it as? JsonPrimitive)?.takeIf { text -> text.isString }?.content ?: return null }
}

/**
 * `signInEmailMessage(email)`: what is wrong with the typed email (spaces around it ignored), or `Answered(null)` when
 * it is fine. iOS: `AuthFormValidation.emailMessage(for:)`. Null: no answer, so nothing is sent.
 */
suspend fun RulebookEngine.signInEmailMessage(email: String): Answered<String>? =
    when (val answer = call("signInEmailMessage", JsonArray(listOf(JsonPrimitive(email)))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonPrimitive)?.takeIf { it.isString }?.let { Answered(it.content) }
    }
