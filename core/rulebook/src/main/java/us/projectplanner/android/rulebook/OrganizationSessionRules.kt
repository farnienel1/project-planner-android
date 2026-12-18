package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Opening another company (RULEBOOK §14 "Opening a company that is not the home company", P46, P264, P265; web
// `lib/canonical/orgSession.ts`: `organizationSessionProfile`, `organizationSessionUser`, `organizationOpenDecision`).
// iOS: `loadDeviceSessionProfile` (FirebaseBackend+OrganizationMembership.swift), which builds the same profile in
// Swift. Kotlin only passes inputs and returns answers. A null return means the engine had no answer: the screen says
// "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun textOrNull(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

/** One `organizationSessionProfile` answer, as read back. iOS: the `AppUser` `loadDeviceSessionProfile` makes. */
data class OrganizationSessionProfile(
    val organizationId: String,
    /** The users document names this company (the person's home company). */
    val home: Boolean,
    /** `organizationLevelFor`: "admin", "manager" or "operative". */
    val level: String,
    val isSuperAdmin: Boolean,
    /** `accountActive` here (the users document's `isActive` in the home company). */
    val isActive: Boolean,
    /** Where the profile came from: "users", "creator", "membership" or "members". */
    val source: String,
    /** The company's toggles, every key of `ORG_MEMBERSHIP_PERMISSION_KEYS`. */
    val permissions: JsonObject,
    /** `organizationSelfManageFlags`. */
    val annualLeaveSelfBook: Boolean,
    val timesheetSelfSign: Boolean,
    /** `organizationLineManagerFields`. */
    val assignedManagerUserIds: List<String>,
    val assignedManagerUserId: String?,
    val hasNoLineManager: Boolean,
)

private fun JsonObject.sessionProfile(): OrganizationSessionProfile? = OrganizationSessionProfile(
    organizationId = this["organizationId"].str() ?: return null,
    home = this["home"].bool() ?: return null,
    level = this["level"].str() ?: return null,
    isSuperAdmin = this["isSuperAdmin"].bool() ?: return null,
    isActive = this["isActive"].bool() ?: return null,
    source = this["source"].str() ?: return null,
    permissions = this["permissions"] as? JsonObject ?: return null,
    annualLeaveSelfBook = this["annualLeaveSelfBook"].bool() ?: return null,
    timesheetSelfSign = this["timesheetSelfSign"].bool() ?: return null,
    assignedManagerUserIds = (this["assignedManagerUserIds"] as? JsonArray)?.map { it.str() ?: return null } ?: return null,
    assignedManagerUserId = when (val single = this["assignedManagerUserId"]) {
        null, JsonNull -> null
        else -> single.str() ?: return null
    },
    hasNoLineManager = this["hasNoLineManager"].bool() ?: return null,
)

/**
 * The inputs every `orgSession.ts` function takes about the person in [organizationId]. [user] is `users/{uid}` as
 * stored; [membership] `users/{uid}/orgMemberships/{organizationId}` when there is one; [membersRole] the
 * organisation's `members[uid]`; [creatorUserId] its `creatorUserId`; [lineManagerRecord]
 * `organizations/{id}/memberLineManagers/{uid}` when there is one; [memberName] `organizations/{id}/memberNames/{uid}`
 * when there is one.
 */
private fun sessionInput(
    organizationId: String,
    userId: String,
    user: JsonObject?,
    membership: JsonObject?,
    membersRole: String?,
    creatorUserId: String?,
    lineManagerRecord: JsonObject? = null,
    memberName: JsonObject? = null,
    membershipRead: String? = null,
): JsonObject = JsonObject(buildMap<String, JsonElement> {
    put("organizationId", JsonPrimitive(organizationId))
    put("userId", JsonPrimitive(userId))
    put("user", user ?: JsonNull)
    put("membership", membership ?: JsonNull)
    put("membersRole", textOrNull(membersRole))
    put("creatorUserId", textOrNull(creatorUserId))
    put("lineManagerRecord", lineManagerRecord ?: JsonNull)
    put("memberName", memberName ?: JsonNull)
    if (membershipRead != null) put("membershipRead", JsonPrimitive(membershipRead))
})

/**
 * `organizationSessionProfile({ organizationId, userId, user, membership, membersRole, creatorUserId,
 * lineManagerRecord })`: the person's level, toggles, active flag, self-manage toggles and line manager in
 * [organizationId] (inputs as [sessionInput]). iOS: `loadDeviceSessionProfile` (Swift, no `CanonicalBusinessEngine`
 * wrapper in the iOS checkout read, 9ca3b11).
 */
suspend fun RulebookEngine.organizationSessionProfile(
    organizationId: String,
    userId: String,
    user: JsonObject?,
    membership: JsonObject?,
    membersRole: String?,
    creatorUserId: String?,
    lineManagerRecord: JsonObject?,
): OrganizationSessionProfile? {
    val input = sessionInput(organizationId, userId, user, membership, membersRole, creatorUserId, lineManagerRecord)
    return (call("organizationSessionProfile", args(input)).valueOrNull() as? JsonObject)?.sessionProfile()
}

/**
 * One `organizationSessionUser` answer: the profile, and [user], the `users/{uid}` document the whole app reads for
 * the person in this company (for the home company the stored document as it is; for another company without the
 * home-company-only fields, `HOME_COMPANY_ONLY_USER_FIELDS`, and with this company's level, toggles, active flag and
 * line manager). iOS: the `AppUser` `loadDeviceSessionProfile` makes.
 */
data class OrganizationSessionUserAnswer(val profile: OrganizationSessionProfile, val user: JsonObject)

/**
 * `organizationSessionUser({ organizationId, userId, user, membership, membersRole, creatorUserId, lineManagerRecord,
 * memberName })` → `{ profile, user }` (RULEBOOK §14, 1.130.0/1.130.1; inputs as [sessionInput]). Only the company's
 * creator is its Super Admin; a membership's `isSuperAdmin` never counts. iOS: `loadDeviceSessionProfile` (Swift, no
 * `CanonicalBusinessEngine` wrapper in the iOS checkout read, 9ca3b11).
 */
suspend fun RulebookEngine.organizationSessionUser(
    organizationId: String,
    userId: String,
    user: JsonObject?,
    membership: JsonObject?,
    membersRole: String?,
    creatorUserId: String?,
    lineManagerRecord: JsonObject?,
    memberName: JsonObject? = null,
): OrganizationSessionUserAnswer? {
    val input = sessionInput(organizationId, userId, user, membership, membersRole, creatorUserId, lineManagerRecord, memberName)
    val answer = call("organizationSessionUser", args(input)).valueOrNull() as? JsonObject ?: return null
    val profile = (answer["profile"] as? JsonObject)?.sessionProfile() ?: return null
    val document = answer["user"] as? JsonObject ?: return null
    return OrganizationSessionUserAnswer(profile, document)
}

/**
 * One `organizationOpenDecision` answer. [decision] is "open", "wait" or "refuse"; [source] "users", "creator",
 * "membership" or "members" when it opens; [stale] when it opens from a copy the server has not confirmed; [message]
 * the rulebook's words when it refuses (`ORGANIZATION_OPEN_REFUSED_MESSAGE` or `ORGANIZATION_NOT_MEMBER_MESSAGE`).
 */
data class OrganizationOpenDecision(val decision: String, val source: String?, val stale: Boolean, val message: String?)

/**
 * `organizationOpenDecision({ organizationId, userId, user, membershipRead, membership, membersRole, creatorUserId })`
 * (RULEBOOK §14, P265): whether [organizationId] may be opened. [membershipRead] is "loaded" (the server answered),
 * "cached" (this phone's copy), "pending" or "failed". The home company's rights are never used in another company.
 * iOS: none; iOS's `loadDeviceSessionProfile` still keeps the home company's rights when the membership read is slow
 * or fails, which the rulebook does not follow.
 */
suspend fun RulebookEngine.organizationOpenDecision(
    organizationId: String,
    userId: String,
    user: JsonObject?,
    membershipRead: String,
    membership: JsonObject?,
    membersRole: String?,
    creatorUserId: String?,
): OrganizationOpenDecision? {
    val input = sessionInput(organizationId, userId, user, membership, membersRole, creatorUserId, membershipRead = membershipRead)
    val answer = call("organizationOpenDecision", args(input)).valueOrNull() as? JsonObject ?: return null
    return OrganizationOpenDecision(
        decision = answer["decision"].str() ?: return null,
        source = when (val source = answer["source"]) {
            null, JsonNull -> null
            else -> source.str() ?: return null
        },
        stale = answer["stale"].bool() ?: return null,
        message = when (val message = answer["message"]) {
            null, JsonNull -> null
            else -> message.str() ?: return null
        },
    )
}

/**
 * `memberLineManagerPath(organizationId, userId)` with its no-path answer kept apart from no answer (UserEditRules.kt has the plain one): `organizations/{org}/memberLineManagers/{uid}`, or null for an id
 * that can't be a path. Null return: no answer. iOS: `CanonicalBusinessEngine.memberLineManagersCollection` in
 * `readMemberLineManagerRecord`.
 */
suspend fun RulebookEngine.memberLineManagerPathAnswer(organizationId: String, userId: String): Answered<String>? =
    when (val v = call("memberLineManagerPath", args(JsonPrimitive(organizationId), JsonPrimitive(userId)), memo = true).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.str()?.let { Answered(it) }
    }
