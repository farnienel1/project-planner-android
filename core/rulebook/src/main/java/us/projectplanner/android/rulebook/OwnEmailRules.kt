package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A person's own sign-in email (parity A56; RULEBOOK §14, 1.13.0). Web lib/canonical/emailChange.ts. iOS twins: the
// `CanonicalBusinessEngine` wrappers of the same names in Rulebook+Release112.swift. Somebody else's email is
// `personIdentityWrites` (PersonIdentityRules.kt).

private fun JsonObject.ownText(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** What `selfEmailChangeAction` answers. */
enum class SelfEmailChangeAction(val token: String) {
    /** The same address, or none typed: nothing about the email. */
    UNCHANGED("unchanged"),

    /** No address: refused with `SELF_EMAIL_INVALID_MESSAGE`. */
    INVALID("invalid"),

    /** Firebase asks them to confirm the new address first. */
    VERIFY_BEFORE_UPDATE("verifyBeforeUpdate"),
}

/** `selfEmailChangeAction({ storedEmail, nextEmail })`: what saving your own page does about the email in its box. Null: no answer. */
suspend fun RulebookEngine.selfEmailChangeAction(storedEmail: String, nextEmail: String): SelfEmailChangeAction? {
    val input = JsonObject(mapOf("storedEmail" to JsonPrimitive(storedEmail), "nextEmail" to JsonPrimitive(nextEmail)))
    val token = (call("selfEmailChangeAction", JsonArray(listOf(input))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
    return SelfEmailChangeAction.entries.firstOrNull { it.token == token }
}

/** `selfEmailChangeSentMessage(nextEmail)`: said once Firebase has sent the link. Null: no answer. */
suspend fun RulebookEngine.selfEmailChangeSentMessage(nextEmail: String): String? =
    (call("selfEmailChangeSentMessage", JsonArray(listOf(JsonPrimitive(nextEmail)))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifBlank { null }

/**
 * What `signInEmailSyncWrites` answers: [userFields] on the person's own record, the company's claim on the new address
 * ([claimPath] with [claimFields]; null without a company) and the one on the old address ([oldClaimPath]), which goes only
 * when it is this person's: the app reads whose it is first.
 */
data class SignInEmailSync(val userFields: JsonObject, val claimPath: String?, val claimFields: JsonObject?, val oldClaimPath: String?)

/**
 * `signInEmailSyncWrites({ userId, organizationId, storedEmail, tokenEmail, tokenEmailVerified })`. `Answered(null)`: nothing
 * to write (the same address, or not confirmed yet). Null: no answer, or one of a shape this app does not know.
 */
suspend fun RulebookEngine.signInEmailSyncWrites(
    userId: String, organizationId: String?, storedEmail: String, tokenEmail: String, tokenEmailVerified: Boolean,
): Answered<SignInEmailSync>? {
    val input = JsonObject(mapOf(
        "userId" to JsonPrimitive(userId), "organizationId" to (organizationId?.let { JsonPrimitive(it) } ?: JsonNull),
        "storedEmail" to JsonPrimitive(storedEmail), "tokenEmail" to JsonPrimitive(tokenEmail), "tokenEmailVerified" to JsonPrimitive(tokenEmailVerified),
    ))
    val plan = when (val answer = call("signInEmailSyncWrites", JsonArray(listOf(input))).valueOrNull()) {
        JsonNull -> return Answered(null)
        else -> answer as? JsonObject ?: return null
    }
    val claim = when (val set = plan["claimSet"]) {
        JsonNull -> null
        else -> set as? JsonObject ?: return null
    }
    return Answered(SignInEmailSync(
        userFields = (plan["userFields"] as? JsonObject)?.takeIf { it.isNotEmpty() } ?: return null,
        claimPath = claim?.let { it.ownText("path") ?: return null },
        claimFields = claim?.let { it["fields"] as? JsonObject ?: return null },
        oldClaimPath = if (plan["claimDelete"] == JsonNull) null else plan.ownText("claimDelete") ?: return null,
    ))
}
