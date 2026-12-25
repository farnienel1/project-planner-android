package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Deleting a person from Manage users / Edit user (parity A55, A56; RULEBOOK §11 "Deleting a person" 1.10.0, 1.31.0,
// 1.59.0 "Former people on old bookings"). Web lib/canonical/userDelete.ts (`userDeleteRefusal`, `canDeleteUser`,
// `userDeleteWrites`, `USER_DELETE_REFUSAL_MESSAGES`) and formerPeople.ts (`formerPersonRecordNeeded`,
// `formerPersonRecordFields`, `FORMER_PERSON_RECORD_SKIPPED_MESSAGE`).
//
// iOS twins: `UserStore.userDeleteRefusalMessage` (calls `userDeleteRefusal`, reads `USER_DELETE_REFUSAL_MESSAGES`),
// `UserStore.deleteUser` (calls `userDeleteWrites`), `CanonicalBusinessEngine.formerPersonRecordNeeded`,
// `CanonicalBusinessEngine.formerPersonRecordFields` and `CanonicalBusinessEngine.formerPersonRecordSkippedMessage`
// (`Rulebook+FormerPeopleWrites.swift`). Kotlin passes the inputs and reads the answers back; a null return is "no
// answer".

private fun JsonElement?.udText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.udBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.udTexts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

/**
 * `userDeleteRefusal(actor, target, { roster, creatorUserId, actorManagesOperatives })`: the refusal code ("not_admin",
 * "self", "super_admin", "creator", "admin_needs_super_admin", "operatives_only"), or `Answered(null)` when the delete
 * may go ahead (`canDeleteUser`). [actor] and [target] are `UserDeletePerson`s ([userDeletePerson]); [roster] the
 * organisation's parsed users. Null without an answer. iOS: `UserStore.userDeleteRefusalMessage`.
 */
suspend fun RulebookEngine.userDeleteRefusal(
    actor: JsonObject,
    target: JsonObject,
    roster: List<JsonObject>,
    creatorUserId: String?,
    actorManagesOperatives: Boolean,
): Answered<String>? {
    val options = JsonObject(mapOf(
        "roster" to JsonArray(roster),
        "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull),
        "actorManagesOperatives" to JsonPrimitive(actorManagesOperatives),
    ))
    return when (val answer = call("userDeleteRefusal", JsonArray(listOf(actor, target, options))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonPrimitive -> if (answer.isString) Answered(answer.content) else null
        else -> null
    }
}

/** `USER_DELETE_REFUSAL_MESSAGES`: the words of each [userDeleteRefusal] code. iOS reads the same constant. */
suspend fun RulebookEngine.userDeleteRefusalMessages(): Map<String, String>? {
    val map = constant("USER_DELETE_REFUSAL_MESSAGES").valueOrNull() as? JsonObject ?: return null
    return map.mapValues { (_, value) -> value.udText() ?: return null }
}

/**
 * A `UserDeletePerson { id, email, role, formerUserIds, sameEmailUserIds, ghost }` from the person as `parseUserDocument`
 * reads them ([person], with its `id`) and the rulebook's role for their stored document ([role]: `taskViewerRole`'s
 * `{ isSuperAdmin, isAdmin, isManager, isOperativeMode }`). Only the reader's values are copied; the rulebook reads them
 * (`personIdSet`). iOS: `UserStore.userDeletePerson` (from `AppUser`, the iOS reader's person).
 */
fun userDeletePerson(person: JsonObject, role: JsonObject): JsonObject = JsonObject(mapOf(
    "id" to (person["id"] ?: JsonNull),
    "email" to (person["email"] ?: JsonPrimitive("")),
    "role" to role,
    "formerUserIds" to (person["formerUserIds"] as? JsonArray ?: JsonArray(emptyList())),
    "sameEmailUserIds" to (person["sameEmailUserIds"] as? JsonArray ?: JsonArray(emptyList())),
    "ghost" to JsonPrimitive(person["ghost"].udBool() == true),
))

/** One write of a [userDeleteWrites] step: `delete`, `update` (only `deleteFields`) or `set` (fields + server times). */
data class UserDeleteWrite(
    val op: String,
    val path: String,
    val fields: JsonObject = JsonObject(emptyMap()),
    val serverTimestampFields: List<String> = emptyList(),
    val deleteFields: List<String> = emptyList(),
    /** The rulebook's `optional`: dropped (the batch run again without it) when the security rules refuse the batch. */
    val optional: Boolean = false,
) {
    companion object {
        const val DELETE = "delete"
        const val UPDATE = "update"
        const val SET = "set"
    }
}

/** One step of the plan ("account", "bookings", "rosterRows", "invitations"): one batch, in order. */
data class UserDeleteStep(val step: String, val writes: List<UserDeleteWrite>)

/**
 * `userDeleteWrites(input)`: the ordered delete plan (RULEBOOK §11). [input] is `{ orgId, user, actorUserId, platform,
 * roster, bookings, managerSiteBookings, operativeRows, managerRows, invitations, listedInMembers,
 * actorManagesOperatives, nowIso, tz, formerPerson, formerRows }`, as iOS `UserStore.userDeleteInput` builds it. An
 * empty list is the rulebook's "nothing can be deleted" (an unusable organisation or person id). Null without an
 * answer, or when any write has a shape this app does not know. iOS: `UserStore.deleteUser`.
 */
suspend fun RulebookEngine.userDeleteWrites(input: JsonObject): List<UserDeleteStep>? {
    val steps = call("userDeleteWrites", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return steps.map { raw ->
        val step = raw as? JsonObject ?: return null
        val writes = step["writes"] as? JsonArray ?: return null
        UserDeleteStep(
            step = step["step"].udText() ?: return null,
            writes = writes.map { w ->
                val write = w as? JsonObject ?: return null
                val op = write["op"].udText() ?: return null
                val path = write["path"].udText()?.takeIf { it.isNotBlank() } ?: return null
                val optional = write["optional"].udBool() == true
                when (op) {
                    UserDeleteWrite.DELETE -> UserDeleteWrite(op, path, optional = optional)
                    UserDeleteWrite.UPDATE -> UserDeleteWrite(op, path, deleteFields = write["deleteFields"].udTexts() ?: return null, optional = optional)
                    UserDeleteWrite.SET -> UserDeleteWrite(
                        op, path,
                        fields = write["fields"] as? JsonObject ?: return null,
                        serverTimestampFields = write["serverTimestampFields"]?.let { it.udTexts() ?: return null }.orEmpty(),
                        optional = optional,
                    )
                    else -> return null
                }
            },
        )
    }
}

/**
 * `formerPersonRecordNeeded(counts)`: whether the person has records that keep a former-person record. [counts] maps
 * `bookings`, `managerSiteBookings`, `leaveRecords`, `payHistoryRows`, `timesheets` to a count, or null when that read
 * failed ("may have records"). Null without an answer. iOS: `CanonicalBusinessEngine.formerPersonRecordNeeded` (iOS keeps
 * the record without an answer; Android stops the delete instead, never a guess).
 */
suspend fun RulebookEngine.formerPersonRecordNeeded(counts: Map<String, Int?>): Boolean? {
    val input = JsonObject(counts.mapValues { (_, n) -> n?.let(::JsonPrimitive) ?: JsonNull })
    return call("formerPersonRecordNeeded", JsonArray(listOf(input))).valueOrNull().udBool()
}

/**
 * `formerPersonRecordFields({ person, deletedBy })` → `{ fields, serverTimestampFields }` as one JSON object (passed on to
 * [userDeleteWrites] as `formerPerson` / a `formerRows` entry), or `Answered(null)` when no record can be built (an
 * unusable id, no deleter). [person] is the `FormerPersonSource` of the deleted document. Null without an answer. iOS:
 * `CanonicalBusinessEngine.formerPersonRecordFields`.
 */
suspend fun RulebookEngine.formerPersonRecordFields(person: JsonObject, deletedBy: String): Answered<JsonObject>? {
    val input = JsonObject(mapOf("person" to person, "deletedBy" to JsonPrimitive(deletedBy)))
    return when (val answer = call("formerPersonRecordFields", JsonArray(listOf(input))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> if (answer["fields"] is JsonObject) Answered(answer) else null
        else -> null
    }
}

/**
 * The `FormerPersonSource` of a deleted `users` document ([id] and its stored fields), as web `deleteUser` and iOS
 * `CanonicalBusinessEngine.formerPersonUserSource` build it: only what the document itself carries. The rulebook reads
 * every field (a value that is not text reads as blank, a list that is not a list as none).
 */
fun formerPersonUserSource(id: String, data: JsonObject): JsonObject = JsonObject(buildMap {
    put("id", JsonPrimitive(id))
    for (key in listOf("firstName", "surname", "lastName", "displayName", "name", "email", "formerUserIds", "sameEmailUserIds")) {
        data[key]?.let { put(key, it) }
    }
})

/**
 * The `FormerPersonSource` of a deleted `operatives` / `managers` row: its own names and email, and its account links
 * (`linkedUserId`, `userId`, `uid`) as `linkedIds`, as web and iOS `CanonicalBusinessEngine.formerPersonRowSource` build it.
 */
fun formerPersonRowSource(id: String, data: JsonObject): JsonObject = JsonObject(buildMap {
    put("id", JsonPrimitive(id))
    for (key in listOf("firstName", "lastName", "surname", "displayName", "name", "email")) {
        data[key]?.let { put(key, it) }
    }
    put("linkedIds", JsonArray(listOf("linkedUserId", "userId", "uid").map { data[it] ?: JsonNull }))
})

/** The question before a person is deleted: its title, its sentence and its two buttons. */
data class DeleteUserQuestion(val title: String, val message: String, val cancel: String, val confirm: String)

/**
 * `deleteUserQuestion(person)` (1.178.0, P483): "Delete user?" with the person's name, the same on Edit user and Manage users.
 * [person] is a parsed users document, asked with its `firstName` and `surname` only. Null without an answer. iOS: none, it
 * asks in its own words (`ManageUsersView`).
 */
suspend fun RulebookEngine.deleteUserQuestion(person: JsonObject): DeleteUserQuestion? {
    val name = JsonObject(person.filterKeys { it == "firstName" || it == "surname" })
    val question = call("deleteUserQuestion", JsonArray(listOf(name))).valueOrNull() as? JsonObject ?: return null
    return DeleteUserQuestion(
        title = question["title"].udText() ?: return null,
        message = question["message"].udText() ?: return null,
        cancel = question["cancel"].udText() ?: return null,
        confirm = question["confirm"].udText() ?: return null,
    )
}

/**
 * `invitationListConstraints({ organizationId, email, senderIds, actorManagesOperatives })`: the equality constraints of
 * each `invitations` query that finds a person's pending invitations in this organisation (an admin's: `organizationId` +
 * `email`, each spelling; an Operatives manager's also `invitedBy`, one of [senderIds]). Each query is a list of
 * `(field, value)` pairs. Null without an answer. iOS: `InvitationDocument.lookups` (`InvitationLookup.swift`).
 */
suspend fun RulebookEngine.invitationListConstraints(
    organizationId: String,
    email: String,
    senderIds: List<String>,
    actorManagesOperatives: Boolean,
): List<List<Pair<String, String>>>? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "email" to JsonPrimitive(email),
        "senderIds" to JsonArray(senderIds.map(::JsonPrimitive)),
        "actorManagesOperatives" to JsonPrimitive(actorManagesOperatives),
    ))
    val queries = call("invitationListConstraints", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return queries.map { query ->
        (query as? JsonArray ?: return null).map { pair ->
            val parts = pair as? JsonArray ?: return null
            if (parts.size != 2) return null
            (parts[0].udText() ?: return null) to (parts[1].udText() ?: return null)
        }
    }
}

/**
 * `invitationReadErrorIsSkippable(code)`: an invitation query the security rules refused is skipped; any other failure
 * stops the clean-up. Null without an answer. iOS: `InvitationDocument.readErrorIsSkippable`.
 */
suspend fun RulebookEngine.invitationReadErrorIsSkippable(code: String?): Boolean? =
    call("invitationReadErrorIsSkippable", JsonArray(listOf(code?.let(::JsonPrimitive) ?: JsonNull))).valueOrNull().udBool()
