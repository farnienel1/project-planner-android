package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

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
 * `organizationLevelFor({ organizationId, userId, user, membership, membersRole, creatorUserId })`: without [membership] as web
 * (`siteAuditStore.ts`) and iOS call it for the roster, with it for somebody whose membership here was read (1.195.0). Null:
 * no answer. iOS: `CanonicalBusinessEngine.organizationLevelFor`.
 *
 * @param membersRole the company's `members[userId]` as stored; [membership] `users/{uid}/orgMemberships/{org}` as stored.
 */
suspend fun RulebookEngine.organizationLevelFor(
    organizationId: String,
    userId: String,
    user: JsonObject,
    membersRole: String?,
    creatorUserId: String?,
    membership: JsonObject? = null,
): OrganizationRosterLevel? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "userId" to JsonPrimitive(userId),
        "user" to user,
        "membersRole" to (membersRole?.let(::JsonPrimitive) ?: JsonNull),
        "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull),
    ) + (if (membership == null) emptyMap() else mapOf("membership" to membership)))
    val answer = call("organizationLevelFor", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    return OrganizationRosterLevel(answer.text("level") ?: return null, answer.flag("isSuperAdmin") ?: return null, answer.text("source") ?: return null)
}

/**
 * Whether [membership]'s role is one that says a level. The rulebook has no function for that alone, but its own answers say it:
 * `organizationLevelFor` reads a role that says none as manager on a membership and as operative on a company's list
 * (`members`), and every other role as the same level in both. Null: no answer.
 */
suspend fun RulebookEngine.membershipRoleSaysLevel(organizationId: String, userId: String, membership: JsonObject): Boolean? {
    val role = membership.text("role")?.ifBlank { null } ?: return false
    val nobody = JsonObject(emptyMap())
    val onMembership = organizationLevelFor(organizationId, userId, nobody, null, null, JsonObject(mapOf("role" to JsonPrimitive(role)))) ?: return null
    val onList = organizationLevelFor(organizationId, userId, nobody, role, null) ?: return null
    return onMembership.level == onList.level
}

/**
 * [membership] as `organizationLevelFor` and `organizationSessionUser` are to be given it (RULEBOOK §11 "Level and toggles",
 * 1.195.0): one whose role names no level ([membershipRoleSaysLevel]), with no toggle that says one (`userMissingLevel`), gets
 * the level of the company's own list as its role, which is what `organizationLevelFor` answers without a membership: the lowest
 * where that names none either. Any other one is itself. Without this the rulebook reads such a membership as a manager's.
 * Null: no answer.
 */
suspend fun RulebookEngine.membershipWithLevel(organizationId: String, userId: String, membership: JsonObject, membersRole: String?): JsonObject? {
    if (membershipRoleSaysLevel(organizationId, userId, membership) ?: return null) return membership
    if (!(userMissingLevel(JsonObject(membership + ("id" to JsonPrimitive(userId)))) ?: return null)) return membership
    val listed = organizationLevelFor(organizationId, userId, JsonObject(emptyMap()), membersRole, null) ?: return null
    return JsonObject(membership + ("role" to JsonPrimitive(listed.level)))
}

/** `ORG_MEMBERSHIP_PERMISSION_KEYS`: the toggles a membership can hold. Null: no answer. */
suspend fun RulebookEngine.orgMembershipPermissionKeys(): List<String>? =
    (constant("ORG_MEMBERSHIP_PERMISSION_KEYS").valueOrNull() as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: return null }

/** The toggles [membership] holds as stored, in its `permissions` or beside it, and no others (web `membershipTogglesHeld`). Null: no answer. */
suspend fun RulebookEngine.membershipTogglesHeld(membership: JsonObject): JsonObject? {
    val nested = membership["permissions"] as? JsonObject
    fun JsonObject?.toggle(key: String) = (this?.get(key) as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull != null }
    return JsonObject((orgMembershipPermissionKeys() ?: return null).mapNotNull { key -> (nested.toggle(key) ?: membership.toggle(key))?.let { key to it } }.toMap())
}

/**
 * `organizationMemberActive({ organizationId, userId, organization, user, membership }).active` (RULEBOOK §14, §16,
 * 1.12.0): whether [userId] is active in [organizationId]. A person at home in another company is inactive here only when
 * their membership here says so; their account's own `isActive` is that other company's. Null: no answer. iOS and web call
 * it for push notifications only; what the pages show is [isActiveHere], which asks it itself.
 *
 * @param organization the company's document, [user] the person's users document, [membership]
 *   `users/{uid}/orgMemberships/{orgId}` as stored, null when there is none.
 */
suspend fun RulebookEngine.organizationMemberActive(
    organizationId: String,
    userId: String,
    organization: JsonObject?,
    user: JsonObject?,
    membership: JsonObject?,
): Boolean? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "userId" to JsonPrimitive(userId),
        "organization" to (organization ?: JsonNull),
        "user" to (user ?: JsonNull),
        "membership" to (membership ?: JsonNull),
    ))
    return (call("organizationMemberActive", JsonArray(listOf(input))).valueOrNull() as? JsonObject)?.flag("active")
}

/**
 * `isActiveHere({ organizationId, person, membership, staffRows })` (RULEBOOK §11, 1.191.0): whether [person] is active in
 * [organizationId], the open company, for the people lists, the pickers, the profile and Edit user. Somebody whose own company
 * is another one: their [membership] here (`users/{uid}/orgMemberships/{orgId}` as stored; null when there is none or this
 * viewer may not read it), without it [staffRows], this company's own entries for them ([ownStaffRows], as stored). Everybody
 * else, and an account that names no company: the account's own status. iOS: `CanonicalBusinessEngine.isActiveHere`. Null: no answer.
 *
 * @param person the users document with its `id`, naming the person's own company.
 */
suspend fun RulebookEngine.isActiveHere(organizationId: String, person: JsonObject, membership: JsonObject?, staffRows: List<JsonObject>): Boolean? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "person" to person,
        "membership" to (membership ?: JsonNull),
        "staffRows" to JsonArray(staffRows),
    ))
    return JsonObject(mapOf("answer" to (call("isActiveHere", JsonArray(listOf(input))).valueOrNull() ?: return null))).flag("answer")
}

/**
 * `isSuperAdminHere({ organizationId, creatorUserId, person })` (RULEBOOK §11, 1.191.0): whether [person] is Super Admin of the
 * open company. Its creator is; the mark on an account is its own company's, so of somebody whose own company is another one it
 * says nothing here. While [creatorUserId] is not known the mark counts, so nobody is opened up before that is read. iOS:
 * `CanonicalBusinessEngine.isSuperAdminHere`. Null: no answer.
 *
 * @param person as [isActiveHere]'s.
 */
suspend fun RulebookEngine.isSuperAdminHere(organizationId: String, creatorUserId: String?, person: JsonObject): Boolean? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull),
        "person" to person,
    ))
    return JsonObject(mapOf("answer" to (call("isSuperAdminHere", JsonArray(listOf(input))).valueOrNull() ?: return null))).flag("answer")
}

/**
 * `MEMBER_NAMES_COLLECTION` ("memberNames"; RULEBOOK §11 "Names per organisation"): the company's own name for each person,
 * `organizations/{orgId}/memberNames/{uid}`. iOS: `CanonicalBusinessEngine.memberNamesCollection`.
 */
suspend fun RulebookEngine.memberNamesCollection(): String? = textConstant("MEMBER_NAMES_COLLECTION")?.ifBlank { null }

/**
 * `parseMemberNameDocuments([entries])`: this company's own names by lower-case users id, for the rules that take
 * `memberNames`. Null: no answer. iOS: `CanonicalBusinessEngine.parseMemberNames`.
 */
suspend fun RulebookEngine.parseMemberNames(entries: List<StoredDocument>): JsonObject? {
    val stored = JsonArray(entries.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
    return call("parseMemberNameDocuments", JsonArray(listOf(stored))).valueOrNull() as? JsonObject
}

/**
 * [people] (`parseUserDocument` rows) with this company's own names laid over them: [parseMemberNames], then
 * `applyMemberNames(people, names)`. A person with no entry keeps the name on their users document. Null: no answer.
 * iOS: `CanonicalBusinessEngine.parseMemberNames` and `memberNamesFor` (`MemberNameOverlay.apply`).
 */
suspend fun RulebookEngine.withMemberNames(people: List<JsonObject>, entries: List<StoredDocument>): List<JsonObject>? {
    val names = parseMemberNames(entries) ?: return null
    val named = call("applyMemberNames", JsonArray(listOf(JsonArray(people), names))).valueOrNull() as? JsonArray ?: return null
    return named.map { it as? JsonObject ?: return null }.takeIf { it.size == people.size }
}

/**
 * Whether a person's own users document is the one that counts in [organizationId]: `organizationLineManagerFields({
 * organizationId, user }).source` is "users", which the rulebook answers at home here and also for a document that stores
 * no company at all (web and iPhone read such a document as this company's too: web `fetchOrganisationRoster`, iOS
 * `getOrganizationUsers`' `fieldMissing`). False: another company is their home. Null: no answer. iOS:
 * `CanonicalBusinessEngine.organizationLineManagerFields`.
 *
 * @param storedOrganizationId the document's `organizationId` as stored.
 */
suspend fun RulebookEngine.ownDocumentCountsIn(organizationId: String, storedOrganizationId: JsonElement?): Boolean? {
    val user = JsonObject(mapOf("organizationId" to (storedOrganizationId ?: JsonNull)))
    val input = JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "user" to user, "record" to JsonNull))
    val fields = call("organizationLineManagerFields", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    return (fields["source"] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.let { it == "users" }
}

/**
 * `documentOrganizationId(raw)` for each of [stored], the `organizationId` of users documents as stored, in order: the id of the
 * company it names, null for one that names none (what `accountNamesNoCompany` on a person's row says; RULEBOOK §11, 1.197.0).
 * Null for the whole list: no answer. iOS: no wrapper yet.
 */
suspend fun RulebookEngine.documentOrganizationIds(stored: List<JsonElement?>): List<String?>? =
    batchInTrips(stored.map { RuleCall("documentOrganizationId", JsonArray(listOf(it ?: JsonNull))) }).map { answer ->
        val id = answer.valueOrNull() ?: return null
        if (id == JsonNull) null else (id as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: return null
    }

/**
 * `MEMBER_LINE_MANAGERS_COLLECTION` ("memberLineManagers"; RULEBOOK §8, §11, 1.88.0): this company's own line manager for a
 * member whose home is another company, `organizations/{orgId}/memberLineManagers/{uid}`. iOS:
 * `CanonicalBusinessEngine.memberLineManagersCollection`.
 */
suspend fun RulebookEngine.memberLineManagersCollection(): String? = textConstant("MEMBER_LINE_MANAGERS_COLLECTION")?.ifBlank { null }

/**
 * [people] (users documents) with this company's line manager laid over each: `parseMemberLineManagerDocuments([records])`,
 * then `withOrganizationLineManager(person, { organizationId, record, homeOrganizationId })`, home being the company the
 * document names. Somebody at home here is unchanged; a visitor with no record has no line manager here. Null: no answer.
 * iOS: `CanonicalBusinessEngine.parseMemberLineManagerDocuments` and `OrgLineManagerOverlay.apply`.
 */
suspend fun RulebookEngine.withOrganizationLineManagers(people: List<StoredDocument>, organizationId: String, records: List<StoredDocument>): List<StoredDocument>? {
    if (people.isEmpty()) return people
    val stored = JsonArray(records.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
    val parsed = call("parseMemberLineManagerDocuments", JsonArray(listOf(stored))).valueOrNull() as? JsonObject ?: return null
    val answers = batch(people.map { person ->
        RuleCall("withOrganizationLineManager", JsonArray(listOf(person.data, JsonObject(mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "record" to (parsed[person.id.trim().lowercase()] ?: JsonNull),
            "homeOrganizationId" to (person.data["organizationId"] ?: JsonNull),
        )))))
    })
    return people.mapIndexed { i, person -> StoredDocument(person.id, answers[i].valueOrNull() as? JsonObject ?: return null) }
}

/**
 * `organisationRoleCounts(users).text` (P23, §11): "2 admins · 3 managers · 14 ops" on Organisation settings. [users]: one row
 * a person (`rosterPeople`, then `listedRosterUsers`); the rule leaves the inactive out. iOS counts in Swift
 * (`OrganisationSettingsHubView`). Null: no answer.
 */
suspend fun RulebookEngine.organisationRoleCountsText(users: List<JsonObject>): String? =
    (call("organisationRoleCounts", JsonArray(listOf(JsonArray(users)))).valueOrNull() as? JsonObject)?.text("text")
