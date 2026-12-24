package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Who is always on a company's roster (RULEBOOK §1 "Anchored people", 1.11.0; web `lib/canonical/orgRoster.ts`). iOS:
// `Core/Rulebook+OrgRoster.swift`. Kotlin only passes inputs and returns answers.

/**
 * The part of a `rosterMembersForOrganization` answer the app needs before it reads anyone: [anchoredIds] are every key of
 * the company's `members`, its creator, and the signed-in person when they are listed; [unreadIds] those of them with no
 * users document yet, to be read by id.
 */
data class RosterAnchors(val anchoredIds: List<String>, val unreadIds: List<String>)

private fun JsonElement?.ids(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: return null }

/**
 * `rosterMembersForOrganization({ organizationId, users, members, creatorUserId, signedInUserId, missingIds })`. Null: no
 * answer. iOS: `CanonicalBusinessEngine.rosterAnchors`.
 *
 * @param users the users documents read so far, each with its `id` (`organizationId`, `email` and `formerUserIds` are
 *   what the rule reads). @param members the company's `members` map as stored.
 * @param missingIds people whose users document the server says is not there. Never one whose read failed.
 */
suspend fun RulebookEngine.rosterAnchors(
    organizationId: String,
    users: List<JsonObject>,
    members: JsonObject?,
    creatorUserId: String?,
    signedInUserId: String?,
    missingIds: List<String>,
): RosterAnchors? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "users" to JsonArray(users),
        "members" to (members ?: JsonNull),
        "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull),
        "signedInUserId" to (signedInUserId?.let(::JsonPrimitive) ?: JsonNull),
        "missingIds" to JsonArray(missingIds.map(::JsonPrimitive)),
    ))
    val answer = call("rosterMembersForOrganization", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    return RosterAnchors(answer["anchoredIds"].ids() ?: return null, answer["unreadIds"].ids() ?: return null)
}
