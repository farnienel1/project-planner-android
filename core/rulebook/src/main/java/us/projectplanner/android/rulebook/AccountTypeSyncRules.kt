package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Half-applied user type (RULEBOOK §11, 1.12.2; web `lib/canonical/permissionLevels.ts` `accountTypeSyncState`,
// `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE`). iOS: `CanonicalBusinessEngine.accountTypeSyncState(person:organizationId:members:
// membershipRole:)` and `CanonicalBusinessEngine.accountTypeOutOfSyncMessage` (`Rulebook+PermissionLevels.swift`).
// Kotlin only passes inputs and returns answers.

/**
 * `accountTypeSyncState` result (iOS `RulebookAccountTypeSyncState`). [level] and [repair] are the rulebook's
 * permission levels ("admin", "manager", "operative"); [repair] is the level to write on every record when the type
 * was only partly saved, null when in sync.
 */
data class AccountTypeSyncState(val inSync: Boolean, val level: String?, val membersRole: String?, val repair: String?)

/**
 * The single argument of `accountTypeSyncState`: `{ person, organizationId, members?, membership? }`, as iOS builds it.
 * [members] null leaves `members` out: the organisation stores no `members` map (1.132.0 row 5: the rule then flags
 * nobody; iOS passes nil). [membershipRole] adds `membership: { role }` only when given (iOS Manage Users passes none).
 * Nothing is decided here.
 */
internal fun accountTypeSyncArgs(person: JsonObject, organizationId: String, members: Map<String, String>?, membershipRole: String? = null): JsonArray {
    val input = buildMap<String, JsonElement> {
        put("person", person)
        put("organizationId", JsonPrimitive(organizationId))
        if (members != null) put("members", JsonObject(members.mapValues { JsonPrimitive(it.value) }))
        if (membershipRole != null) put("membership", JsonObject(mapOf("role" to JsonPrimitive(membershipRole))))
    }
    return JsonArray(listOf(JsonObject(input)))
}

/** Reads one answer; null when it is not the rulebook's `{ inSync, … }` (iOS: `inSync` must be a Bool). */
internal fun accountTypeSyncStateOf(answer: JsonElement?): AccountTypeSyncState? {
    val row = answer as? JsonObject ?: return null
    val inSync = (row["inSync"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    fun text(name: String) = (row[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return AccountTypeSyncState(inSync, text("level"), text("membersRole"), text("repair"))
}

/**
 * `accountTypeSyncState({ person, organizationId, members?, membership? })`: whether the user type on the users
 * document matches `members.{uid}`, or the entry of one of the person's `sameEmailUserIds` (1.132.0), and the
 * membership, when given. [person] is the users document as the rule reads it (iOS `AppUser.accountTypeSubject` with
 * `sameEmailUserIds`); [members] the open organisation's `members` map, null when it stores none. Null when the script
 * did not answer. iOS: `CanonicalBusinessEngine.accountTypeSyncState`.
 */
suspend fun RulebookEngine.accountTypeSyncState(
    person: JsonObject,
    organizationId: String,
    members: Map<String, String>?,
    membershipRole: String? = null,
): AccountTypeSyncState? =
    accountTypeSyncStateOf(call("accountTypeSyncState", accountTypeSyncArgs(person, organizationId, members, membershipRole)).valueOrNull())

/**
 * [accountTypeSyncState] for many people against one `members` map, in order, in trips of [READ_EACH_PER_TRIP]
 * ([batchInTrips]; iOS asks once per person). Null when any had no answer.
 */
suspend fun RulebookEngine.accountTypeSyncStates(persons: List<JsonObject>, organizationId: String, members: Map<String, String>?): List<AccountTypeSyncState>? {
    if (persons.isEmpty()) return emptyList()
    return batchInTrips(persons.map { RuleCall("accountTypeSyncState", accountTypeSyncArgs(it, organizationId, members)) })
        .map { accountTypeSyncStateOf(it.valueOrNull()) ?: return null }
}

/** `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE`. Null with no answer. iOS: `CanonicalBusinessEngine.accountTypeOutOfSyncMessage`. */
suspend fun RulebookEngine.accountTypeOutOfSyncMessage(): String? = textConstant("ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE")
