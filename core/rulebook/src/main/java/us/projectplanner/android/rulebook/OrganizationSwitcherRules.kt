package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The company switcher (RULEBOOK §36 "Company switcher", P47; web `lib/canonical/orgSession.ts`
// `organizationSwitcherRows`, `ORGANIZATION_SWITCHER_TEXT`). iOS: `SwitchOrganisationView` with
// `OrganizationTrialPolicy.membershipSummary` (its Swift rows, which P47 moved into the rulebook). Kotlin only passes
// inputs and returns answers. A null return means the engine had no answer: the screen says "Couldn't load the rules —
// try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/**
 * One company passed to [organizationSwitcherRows]: its id, the `organizations/{id}` document as read (empty when only
 * the id is known), and the person's `users/{uid}/orgMemberships/{id}` document when there is one.
 */
data class SwitcherOrganization(
    val organizationId: String,
    val data: JsonObject?,
    val membership: JsonObject?,
)

/** One `organizationSwitcherRows` row, as read back. iOS: `OrgMembershipSummary` (`membershipRow`). */
data class OrganizationSwitcherRow(
    val organizationId: String,
    /** `displayOrganizationName(parseOrganizationName(data))`. */
    val name: String,
    /** The role as shown ("Admin", "Manager", "Member", else the stored word capitalised). */
    val role: String,
    /** The open company (iOS `isCurrent`, the "Active" row). */
    val current: Boolean,
    /** The "Trial" pill. */
    val isTrial: Boolean,
    /** The "Locked" pill (iOS `trialAccessBlocked`). */
    val trialAccessBlocked: Boolean,
    /** `hasAccess(billing)`. */
    val subscriptionHasAccess: Boolean,
    /** Not blocked and the subscription is open (iOS `canEnter`). */
    val canEnter: Boolean,
    /** The line under the name ("subscription is not active"), or null. */
    val note: String?,
)

private fun JsonObject.switcherRow(): OrganizationSwitcherRow? = OrganizationSwitcherRow(
    organizationId = this["organizationId"].str() ?: return null,
    name = this["name"].str() ?: return null,
    role = this["role"].str() ?: return null,
    current = this["current"].bool() ?: return null,
    isTrial = this["isTrial"].bool() ?: return null,
    trialAccessBlocked = this["trialAccessBlocked"].bool() ?: return null,
    subscriptionHasAccess = this["subscriptionHasAccess"].bool() ?: return null,
    canEnter = this["canEnter"].bool() ?: return null,
    note = when (val note = this["note"]) {
        null, JsonNull -> null
        else -> note.str() ?: return null
    },
)

/**
 * `organizationSwitcherRows({ userId, openOrganizationId, organizations, nowMs })`: one row per company, the open one
 * first, then by name without case; the role from the `members` entry, the creator, the membership, else "Member";
 * enter only when the trial is not blocked and `hasAccess`. [nowMs] is the moment billing is judged at. iOS: the rows
 * `SwitchOrganisationView` draws from `OrganizationTrialPolicy.membershipSummary` (no `CanonicalBusinessEngine`
 * wrapper in the iOS checkout read, 9ca3b11).
 */
suspend fun RulebookEngine.organizationSwitcherRows(
    userId: String,
    openOrganizationId: String?,
    organizations: List<SwitcherOrganization>,
    nowMs: Long,
): List<OrganizationSwitcherRow>? {
    val input = JsonObject(mapOf(
        "userId" to JsonPrimitive(userId),
        "openOrganizationId" to (openOrganizationId?.let(::JsonPrimitive) ?: JsonNull),
        "organizations" to JsonArray(organizations.map { org ->
            JsonObject(mapOf(
                "organizationId" to JsonPrimitive(org.organizationId),
                "data" to (org.data ?: JsonNull),
                "membership" to (org.membership ?: JsonNull),
            ))
        }),
        "nowMs" to JsonPrimitive(nowMs),
    ))
    val rows = call("organizationSwitcherRows", args(input)).valueOrNull() as? JsonArray ?: return null
    return rows.map { (it as? JsonObject)?.switcherRow() ?: return null }
}

/** `ORGANIZATION_SWITCHER_TEXT`: the switcher's words. iOS: the literals in `SwitchOrganisationView`. */
data class OrganizationSwitcherText(
    val title: String,
    val intro: String,
    val sectionHeader: String,
    val empty: String,
    val emptyHelp: String,
    val newOrganizationsNote: String,
    val loading: String,
    val trialPill: String,
    val lockedPill: String,
    val current: String,
    val subscriptionInactive: String,
)

/** Reads `ORGANIZATION_SWITCHER_TEXT`; null when the engine had no answer or a word is missing. */
suspend fun RulebookEngine.organizationSwitcherText(): OrganizationSwitcherText? {
    val t = constant("ORGANIZATION_SWITCHER_TEXT").valueOrNull() as? JsonObject ?: return null
    return OrganizationSwitcherText(
        title = t["title"].str() ?: return null,
        intro = t["intro"].str() ?: return null,
        sectionHeader = t["sectionHeader"].str() ?: return null,
        empty = t["empty"].str() ?: return null,
        emptyHelp = t["emptyHelp"].str() ?: return null,
        newOrganizationsNote = t["newOrganizationsNote"].str() ?: return null,
        loading = t["loading"].str() ?: return null,
        trialPill = t["trialPill"].str() ?: return null,
        lockedPill = t["lockedPill"].str() ?: return null,
        current = t["current"].str() ?: return null,
        subscriptionInactive = t["subscriptionInactive"].str() ?: return null,
    )
}
