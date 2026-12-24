package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Why a trial or locked company does not open (RULEBOOK §36, P13, 1.155.0; web `lib/canonical/trialAccess.ts`). iOS:
// `OrganizationTrialPolicy` (OrganizationMembershipSupport.swift), asked on a switch and when the session opens. A null
// return means the engine had no answer: nothing opens on a guess.

/**
 * `organizationIsTrial(orgData)`: `isTrial`, or a trial `subscriptionStatus` / `billingStatus`. iOS:
 * `OrganizationTrialPolicy.isTrialOrganization`.
 */
suspend fun RulebookEngine.organizationIsTrial(orgData: JsonObject): Boolean? =
    (call("organizationIsTrial", JsonArray(listOf(orgData))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull

/** One of the person's companies for [trialLoginBlockMessage]; [createdAt] is the stored value, as read. */
data class TrialMembership(val organizationId: String, val isTrial: Boolean, val createdAt: JsonElement?)

/**
 * `trialLoginBlockMessage({ organizationId, orgData, memberships, membershipsComplete })`: why this company cannot be
 * opened, or `Answered(null)` when it can. A locked company gives its own words; a trial is refused when the person
 * has an earlier one. [complete] false (the list could not be read in full): only a lock refuses. iOS:
 * `OrganizationTrialPolicy.loginBlockMessage(organizationId:orgData:memberships:)`.
 */
suspend fun RulebookEngine.trialLoginBlockMessage(
    organizationId: String,
    orgData: JsonObject,
    memberships: List<TrialMembership>,
    complete: Boolean,
): Answered<String>? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "orgData" to orgData,
        "memberships" to JsonArray(memberships.map { row ->
            JsonObject(mapOf(
                "organizationId" to JsonPrimitive(row.organizationId),
                "isTrial" to JsonPrimitive(row.isTrial),
                "createdAt" to (row.createdAt ?: JsonNull),
            ))
        }),
        "membershipsComplete" to JsonPrimitive(complete),
    ))
    return when (val answer = call("trialLoginBlockMessage", JsonArray(listOf(input))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonPrimitive)?.takeIf { it.isString }?.let { Answered(it.content) }
    }
}
