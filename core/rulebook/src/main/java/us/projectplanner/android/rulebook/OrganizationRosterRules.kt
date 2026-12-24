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

/**
 * One `organizationLevelFor` answer: "admin", "manager" or "operative" in the company asked about, and where it came from:
 * "users" (their users document names this company, so its own flags count), "creator", "membership" or "members".
 */
data class OrganizationRosterLevel(val level: String, val isSuperAdmin: Boolean, val source: String)

/**
 * `organizationLevelFor({ organizationId, userId, user, membersRole, creatorUserId })`, with no membership, as web
 * (`siteAuditStore.ts`) and iOS call it for the roster. Null: no answer. iOS: `CanonicalBusinessEngine.organizationLevelFor`.
 *
 * @param membersRole the company's `members[userId]` as stored.
 */
suspend fun RulebookEngine.organizationLevelFor(
    organizationId: String,
    userId: String,
    user: JsonObject,
    membersRole: String?,
    creatorUserId: String?,
): OrganizationRosterLevel? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "userId" to JsonPrimitive(userId),
        "user" to user,
        "membersRole" to (membersRole?.let(::JsonPrimitive) ?: JsonNull),
        "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull),
    ))
    val answer = call("organizationLevelFor", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    return OrganizationRosterLevel(answer.text("level") ?: return null, answer.flag("isSuperAdmin") ?: return null, answer.text("source") ?: return null)
}

/**
 * `MEMBER_NAMES_COLLECTION` ("memberNames"; RULEBOOK §11 "Names per organisation"): the company's own name for each person,
 * `organizations/{orgId}/memberNames/{uid}`. iOS: `CanonicalBusinessEngine.memberNamesCollection`.
 */
suspend fun RulebookEngine.memberNamesCollection(): String? = textConstant("MEMBER_NAMES_COLLECTION")?.ifBlank { null }

/**
 * [people] (`parseUserDocument` rows) with this company's own names laid over them: `parseMemberNameDocuments([entries])`,
 * then `applyMemberNames(people, names)`. A person with no entry keeps the name on their users document. Null: no answer.
 * iOS: `CanonicalBusinessEngine.parseMemberNames` and `memberNamesFor` (`MemberNameOverlay.apply`).
 */
suspend fun RulebookEngine.withMemberNames(people: List<JsonObject>, entries: List<StoredDocument>): List<JsonObject>? {
    val stored = JsonArray(entries.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
    val names = call("parseMemberNameDocuments", JsonArray(listOf(stored))).valueOrNull() as? JsonObject ?: return null
    val named = call("applyMemberNames", JsonArray(listOf(JsonArray(people), names))).valueOrNull() as? JsonArray ?: return null
    return named.map { it as? JsonObject ?: return null }.takeIf { it.size == people.size }
}
