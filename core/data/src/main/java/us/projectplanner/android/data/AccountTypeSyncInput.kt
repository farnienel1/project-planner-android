package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The inputs of the rulebook's `accountTypeSyncState` for the Manage Users notice (parity A55), built as iOS builds
 * them. Packing only: which people are out of sync is the rulebook's answer.
 */
object AccountTypeSyncInput {
    /**
     * iOS `AppUser.accountTypeSubject` (`Rulebook+PermissionLevels.swift`): `permissionSubject` (every permission toggle
     * at the top level and again under `permissions`, `role` when not empty, `isSuperAdmin`, `employmentType` when not
     * empty) plus `id` and `organizationId`. [user] is the reader's row (`parseUserDocument`), whose `permissions` are
     * the toggles iOS `AppUser.permissions` holds. Only true / false toggles are passed, as iOS `rulebookMap`.
     *
     * Not passed: iOS also adds `organizationSuperAdmin` (its cached `isOrganizationSuperAdmin` answer). `accountTypeSyncState`
     * does not read it (`permissionLevelOf` reads `role`, `isSuperAdmin`, `adminAccess`, `operativeMode`).
     *
     * The person's own id is passed. iOS swaps in a same-email id that is a `members` key when the kept id is not one;
     * that choice is made in Swift, not in the rulebook, so Android does not copy it (known issue #107, P165).
     */
    fun subject(user: JsonObject): JsonObject {
        val toggles = (user["permissions"] as? JsonObject).orEmpty()
            .mapNotNull { (key, value) -> (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull?.let { key to JsonPrimitive(it) } }
            .toMap()
        val row = buildMap<String, JsonElement> {
            putAll(toggles)
            put("permissions", JsonObject(toggles))
            user.text("role")?.takeIf { it.isNotEmpty() }?.let { put("role", JsonPrimitive(it)) }
            put("isSuperAdmin", JsonPrimitive((user["isSuperAdmin"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: false))
            user.text("employmentType")?.takeIf { it.isNotEmpty() }?.let { put("employmentType", JsonPrimitive(it)) }
            put("id", JsonPrimitive(user.text("id").orEmpty()))
            user.text("organizationId")?.let { put("organizationId", JsonPrimitive(it)) }
        }
        return JsonObject(row)
    }

    /**
     * The open organisation's `members` map (uid → role) from its `organizations/{orgId}` document, as iOS
     * `FirebaseBackend.organizationMembersSnapshot`: only text values are kept; no `members` field is an empty map.
     * Null when there is no organisation document (iOS then shows nothing).
     */
    fun members(organization: JsonObject?): Map<String, String>? {
        val doc = organization ?: return null
        val raw = doc["members"] as? JsonObject ?: return emptyMap()
        return raw.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { key to it } }.toMap()
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
