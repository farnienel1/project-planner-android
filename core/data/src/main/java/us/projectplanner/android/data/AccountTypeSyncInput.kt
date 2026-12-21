package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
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
     * [sameEmailUserIds] is the person's other same-email ids, as iOS `AppUser.sameEmailUserIds` (1.132.0 row 5,
     * P165): the rulebook reads the `members` entry under the person's id, else under one of these. The caller takes
     * them from `rosterPeople` ([sameEmailIds]).
     */
    fun subject(user: JsonObject, sameEmailUserIds: JsonArray = JsonArray(emptyList())): JsonObject {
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
            put("sameEmailUserIds", sameEmailUserIds)
        }
        return JsonObject(row)
    }

    /**
     * Each person's `sameEmailUserIds` by id, from the rulebook's fold `rosterPeople(roster).people` (iOS
     * `AppUser.sameEmailUserIds` on its folded roster). A person the fold did not keep has none here.
     */
    fun sameEmailIds(folded: List<JsonObject>): Map<String, JsonArray> =
        folded.mapNotNull { row -> row.text("id")?.let { id -> id to ((row["sameEmailUserIds"] as? JsonArray) ?: JsonArray(emptyList())) } }.toMap()

    /**
     * The `members` input of `accountTypeSyncState`. [roles] null: the organisation document stores no `members` map,
     * passed to the rule as absent (1.132.0 row 5: it then flags nobody; iOS `snapshot.hasMap ? members : nil`).
     */
    data class Members(val roles: Map<String, String>?)

    /**
     * The open organisation's `members` map (uid → role) from its `organizations/{orgId}` document, as iOS
     * `FirebaseBackend.organizationMembersSnapshot`: only text values are kept; no `members` map (missing, or not an
     * object) is [Members.roles] null, passed as absent. Null when there is no organisation document (iOS then shows
     * nothing).
     */
    fun members(organization: JsonObject?): Members? {
        val doc = organization ?: return null
        val raw = doc["members"] as? JsonObject ?: return Members(null)
        return Members(raw.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { key to it } }.toMap())
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
