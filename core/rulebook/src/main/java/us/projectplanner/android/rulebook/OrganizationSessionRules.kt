package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Opening another company (RULEBOOK §36 "Opening another company", P46; web `lib/canonical/orgSession.ts`
// `organizationSessionProfile`). iOS: `loadDeviceSessionProfile` (FirebaseBackend+OrganizationMembership.swift), which
// builds the same profile in Swift. Kotlin only passes inputs and returns answers. A null return means the engine had
// no answer: the screen says "Couldn't load the rules — try again".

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
 * `organizationSessionProfile({ organizationId, userId, user, membership, membersRole, creatorUserId,
 * lineManagerRecord })`: the person's level, toggles, active flag, self-manage toggles and line manager in
 * [organizationId]. [user] is `users/{uid}` as stored; [membership] `users/{uid}/orgMemberships/{organizationId}` when
 * there is one; [membersRole] the organisation's `members[uid]`; [creatorUserId] its `creatorUserId`;
 * [lineManagerRecord] `organizations/{id}/memberLineManagers/{uid}` when there is one. iOS: `loadDeviceSessionProfile`
 * (Swift, no `CanonicalBusinessEngine` wrapper in the iOS checkout read, 9ca3b11).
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
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "userId" to JsonPrimitive(userId),
        "user" to (user ?: JsonNull),
        "membership" to (membership ?: JsonNull),
        "membersRole" to textOrNull(membersRole),
        "creatorUserId" to textOrNull(creatorUserId),
        "lineManagerRecord" to (lineManagerRecord ?: JsonNull),
    ))
    return (call("organizationSessionProfile", args(input)).valueOrNull() as? JsonObject)?.sessionProfile()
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
