package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Two people on one email in a company (parity A55, A56; RULEBOOK §11, 1.186.0, P776, P812). Web
// lib/canonical/sameEmailAccounts.ts, userProfile.ts and memberNames.ts. A null return is "no answer".

/**
 * Who in the company has a person's email: [accounts], every account of the company (`CompanyAccount`), the person's too, and
 * [emailClaimUserId], whose the company's claim on that email is, null for nobody's.
 */
data class AccountsOnEmail(val accounts: List<JsonObject>, val emailClaimUserId: String?) {
    /** The two as the rules take them beside their other input. */
    fun input(): Map<String, JsonElement> =
        mapOf("accounts" to JsonArray(accounts), "emailClaimUserId" to (emailClaimUserId?.let(::JsonPrimitive) ?: JsonNull))
}

/**
 * `otherAccountsOnEmail({ person, email, accounts })`: the ones of [accounts] on [email] besides [personId]. The person's old ids
 * are not given, so an account under one is in the list: `newEmailRefusal` and `personIdentityWrites` know it as theirs.
 */
suspend fun RulebookEngine.otherAccountsOnEmail(personId: String, email: String, accounts: List<JsonObject>): List<JsonObject>? {
    val input = JsonObject(mapOf(
        "person" to JsonObject(mapOf("id" to JsonPrimitive(personId))), "email" to JsonPrimitive(email), "accounts" to JsonArray(accounts),
    ))
    return (call("otherAccountsOnEmail", JsonArray(listOf(input))).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }
}

/** `parseFormerUserIds(data)`: the old ids a stored users document names. */
suspend fun RulebookEngine.parseFormerUserIds(data: JsonObject): JsonArray? =
    call("parseFormerUserIds", JsonArray(listOf(data))).valueOrNull() as? JsonArray

/** `memberNameFor(person, names)`: the company's own name for [person] in [names] ([parseMemberNames]); `Answered(null)`: it has none. */
suspend fun RulebookEngine.memberNameFor(person: JsonObject, names: JsonObject): Answered<JsonObject>? =
    when (val answer = call("memberNameFor", JsonArray(listOf(person, names))).valueOrNull()) {
        JsonNull -> Answered(null)
        is JsonObject -> Answered(answer)
        else -> null
    }
