package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Two people on one email in a company (RULEBOOK §11, 1.186.0, P812). Web lib/canonical/sameEmailAccounts.ts.

/**
 * Who in the company has a person's email: [accounts], every account of the company (`CompanyAccount`), the person's too, and
 * [emailClaimUserId], whose the company's claim on that email is, null for nobody's.
 */
data class AccountsOnEmail(val accounts: List<JsonObject>, val emailClaimUserId: String?) {
    /** The two as the rules take them beside their other input. */
    fun input(): Map<String, JsonElement> =
        mapOf("accounts" to JsonArray(accounts), "emailClaimUserId" to (emailClaimUserId?.let(::JsonPrimitive) ?: JsonNull))
}
