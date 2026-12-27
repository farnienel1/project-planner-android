package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Deleting a person from Manage users / Edit user (parity A55, A56; RULEBOOK §11 "Deleting a person" 1.10.0, 1.31.0,
// 1.59.0 "Former people on old bookings"). Web lib/canonical/userDelete.ts (`userDeleteRefusal`, `canDeleteUser`,
// `userDeleteWrites`, `userDeleteRefusalText`) and formerPeople.ts (`formerPersonRecordNeeded`,
// `formerPersonRecordFields`, `FORMER_PERSON_RECORD_SKIPPED_MESSAGE`).
//
// iOS twins: `UserStore.userDeleteRefusalMessage` (calls `userDeleteRefusal`),
// `UserStore.deleteUser` (calls `userDeleteWrites`), `CanonicalBusinessEngine.formerPersonRecordNeeded`,
// `CanonicalBusinessEngine.formerPersonRecordFields` and `CanonicalBusinessEngine.formerPersonRecordSkippedMessage`
// (`Rulebook+FormerPeopleWrites.swift`). Kotlin passes the inputs and reads the answers back; a null return is "no
// answer".

private fun JsonElement?.udText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.udBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.udTexts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

/**
 * `userDeleteRefusal(actor, target, { roster, creatorUserId, actorManagesOperatives, organizationId })`: the refusal code
 * ("not_admin", "self", "super_admin", "creator", "other_company", "admin_needs_super_admin", "operatives_only"), or
 * `Answered(null)` when the delete may go ahead (`canDeleteUser`). [actor] and [target] are `UserDeletePerson`s
 * ([userDeletePerson]); [roster] the organisation's parsed users; [organizationId] the open company, for "other_company"
 * (1.179.0, P796). Null without an answer. iOS: `UserStore.userDeleteRefusalMessage`.
 */
suspend fun RulebookEngine.userDeleteRefusal(
    actor: JsonObject,
    target: JsonObject,
    roster: List<JsonObject>,
    creatorUserId: String?,
    actorManagesOperatives: Boolean,
    organizationId: String,
): Answered<String>? {
    val options = JsonObject(mapOf(
        "roster" to JsonArray(roster),
        "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull),
        "actorManagesOperatives" to JsonPrimitive(actorManagesOperatives),
        "organizationId" to JsonPrimitive(organizationId),
    ))
    return when (val answer = call("userDeleteRefusal", JsonArray(listOf(actor, target, options))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonPrimitive -> if (answer.isString) Answered(answer.content) else null
        else -> null
    }
}

/**
 * `userDeleteRefusalText(refusal, firstName)` (1.179.0, P796): what a screen says for a [userDeleteRefusal] code, with the
 * person's first name where the sentence has it. Null without an answer. iOS: `UserStore.userDeleteRefusalMessage`.
 */
suspend fun RulebookEngine.userDeleteRefusalText(refusal: String, firstName: String?): String? =
    call("userDeleteRefusalText", JsonArray(listOf(JsonPrimitive(refusal), JsonPrimitive(firstName)))).valueOrNull().udText()

/**
 * A `UserDeletePerson { id, email, role, formerUserIds, sameEmailUserIds, ghost, homeOrganizationId, passwordSet }` from the person as `parseUserDocument`
 * reads them ([person], with its `id`) and the rulebook's role for their stored document ([role]: `taskViewerRole`'s
 * `{ isSuperAdmin, isAdmin, isManager, isOperativeMode }`). Only the reader's values are copied; the rulebook reads them
 * (`personIdSet`). [homeOrganizationId]: the company their account names, as it is stored, for the person being deleted;
 * [passwordSet]: whether they have signed in, as stored, for `userDeleteWrites` (1.186.0).
 * iOS: `UserStore.userDeletePerson` (from `AppUser`, the iOS reader's person).
 */
fun userDeletePerson(
    person: JsonObject, role: JsonObject, homeOrganizationId: JsonElement? = null, passwordSet: JsonElement? = null,
): JsonObject = JsonObject(mapOf(
    "id" to (person["id"] ?: JsonNull),
    "email" to (person["email"] ?: JsonPrimitive("")),
    "role" to role,
    "formerUserIds" to (person["formerUserIds"] as? JsonArray ?: JsonArray(emptyList())),
    "sameEmailUserIds" to (person["sameEmailUserIds"] as? JsonArray ?: JsonArray(emptyList())),
    "ghost" to JsonPrimitive(person["ghost"].udBool() == true),
    "homeOrganizationId" to (homeOrganizationId ?: JsonNull),
    "passwordSet" to (passwordSet?.udBool()?.let { JsonPrimitive(it) } ?: JsonNull),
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
 * roster, bookings, managerSiteBookings, operativeRows, managerRows, invitations, accounts, emailClaimUserId,
 * listedInMembers, actorManagesOperatives, nowIso, tz, formerPerson, formerRows }`, as iOS `UserStore.userDeleteInput`
 * builds it. `accounts` and `emailClaimUserId` (1.186.0, P812): [AccountsOnEmail]; the rows with their names, so that somebody
 * else on the same email keeps what is theirs. An empty list is the rulebook's "nothing can be deleted" (an unusable organisation or person id). Null without an
 * answer, or when any write has a shape this app does not know. iOS: `UserStore.deleteUser`.
 */
suspend fun RulebookEngine.userDeleteWrites(input: JsonObject): List<UserDeleteStep>? {
    val steps = call("userDeleteWrites", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return steps.map { raw ->
        val step = raw as? JsonObject ?: return null
        val writes = step["writes"] as? JsonArray ?: return null
        UserDeleteStep(
            step = step["step"].udText() ?: return null,
            writes = writes.map { deleteWrite(it) ?: return null },
        )
    }
}

private fun deleteWrite(raw: JsonElement): UserDeleteWrite? {
    val write = raw as? JsonObject ?: return null
    val op = write["op"].udText() ?: return null
    val path = write["path"].udText()?.takeIf { it.isNotBlank() } ?: return null
    val optional = write["optional"].udBool() == true
    return when (op) {
        UserDeleteWrite.DELETE -> UserDeleteWrite(op, path, optional = optional)
        UserDeleteWrite.UPDATE -> UserDeleteWrite(op, path, deleteFields = write["deleteFields"].udTexts() ?: return null, optional = optional)
        UserDeleteWrite.SET -> UserDeleteWrite(
            op, path,
            fields = write["fields"] as? JsonObject ?: return null,
            serverTimestampFields = write["serverTimestampFields"]?.let { it.udTexts() ?: return null }.orEmpty(),
            optional = optional,
        )
        else -> null
    }
}

// MARK: - A step whose answer was lost (1.186.0, web lib/canonical/lostAnswer.ts)

/** [write] as the rulebook gave it. */
private fun deleteWriteJson(write: UserDeleteWrite) = JsonObject(buildMap {
    put("op", JsonPrimitive(write.op))
    put("path", JsonPrimitive(write.path))
    if (write.op == UserDeleteWrite.UPDATE) put("deleteFields", JsonArray(write.deleteFields.map(::JsonPrimitive)))
    if (write.op == UserDeleteWrite.SET) {
        put("fields", write.fields)
        put("serverTimestampFields", JsonArray(write.serverTimestampFields.map(::JsonPrimitive)))
    }
    if (write.optional) put("optional", JsonPrimitive(true))
})

/**
 * One document of a step as the server has it: [state], and its [fields] when it was found. [unsent]: this phone still holds a
 * write of its own to it, so what is read may be that write and not the server's copy (`ServerCopy.unsent`).
 */
data class UserDeleteLook(val write: UserDeleteWrite, val state: State, val fields: JsonObject? = null, val unsent: Boolean = false) {
    /** [REFUSED]: the security rules do not show it, as they often do for one that is gone. [UNREACHED]: no answer. */
    enum class State(val token: String) { FOUND("found"), MISSING("missing"), REFUSED("refused"), UNREACHED("unreached") }
}

/** What became of a step: [DONE], [NOT_DONE] (the server refused it) or [UNKNOWN]. */
enum class UserDeleteStepOutcome(val token: String) { DONE("done"), NOT_DONE("notDone"), UNKNOWN("unknown") }

/** `userDeleteLookBack(writes)`: the documents to look at on the server after a step of [writes] was refused or got no answer. */
suspend fun RulebookEngine.userDeleteLookBack(writes: List<UserDeleteWrite>): List<UserDeleteWrite>? =
    (call("userDeleteLookBack", JsonArray(listOf(JsonArray(writes.map(::deleteWriteJson))))).valueOrNull() as? JsonArray)?.map { deleteWrite(it) ?: return null }

/** `userDeleteStepOutcome(looked)`: what became of the step, from what was found for each write of [userDeleteLookBack]. */
suspend fun RulebookEngine.userDeleteStepOutcome(looked: List<UserDeleteLook>): UserDeleteStepOutcome? {
    val input = JsonArray(looked.map { look ->
        val read = JsonObject(mapOf("state" to JsonPrimitive(look.state.token)) + look.fields?.let { mapOf("fields" to it) }.orEmpty() +
            if (look.unsent) mapOf("unsent" to JsonPrimitive(true)) else emptyMap())
        JsonObject(mapOf("write" to deleteWriteJson(look.write), "read" to read))
    })
    val token = call("userDeleteStepOutcome", JsonArray(listOf(input))).valueOrNull().udText()
    return UserDeleteStepOutcome.entries.firstOrNull { it.token == token }
}

/**
 * `userDeleteLeftMessage({ name, gone, left, outcome, reason, canPressAgain })`: what is said when the plan did not get to its
 * end. [gone]: the account is known to be deleted; [left]: the step that stopped and those after it; [canPressAgain]: the page
 * still has their Delete button. `Answered(null)`: nothing is left. Null without an answer.
 */
suspend fun RulebookEngine.userDeleteLeftMessage(
    name: String, gone: Boolean, left: List<String>, outcome: UserDeleteStepOutcome, reason: String?, canPressAgain: Boolean,
): Answered<String>? {
    val input = JsonObject(mapOf(
        "name" to JsonPrimitive(name), "gone" to JsonPrimitive(gone), "left" to JsonArray(left.map(::JsonPrimitive)),
        "outcome" to JsonPrimitive(outcome.token), "reason" to JsonPrimitive(reason), "canPressAgain" to JsonPrimitive(canPressAgain),
    ))
    return when (val answer = call("userDeleteLeftMessage", JsonArray(listOf(input))).valueOrNull()) {
        JsonNull -> Answered(null)
        else -> answer.udText()?.let { Answered(it) }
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
 * `deleteUserQuestion(person, { actorManagesOperatives, ownCompanyIsAnother })` (1.178.0, P483; the bookings since 1.181.0):
 * "Delete user?" with the person's name, what happens to their bookings and, since 1.201.0, that they lose their access in any
 * other company too; the same on Edit user, Manage users and Operatives. [person] is a parsed users document, asked with its
 * `firstName`, `surname` and `email` only. [actorManagesOperatives] is what `userDeleteWrites` is given: that delete leaves
 * today's bookings. [ownCompanyIsAnother] is that rule's answer for the person: they only leave this company, so the sentence
 * about other companies is not said. Null without an answer. iOS: none, it asks in its own words (`ManageUsersView`).
 */
suspend fun RulebookEngine.deleteUserQuestion(person: JsonObject, actorManagesOperatives: Boolean, ownCompanyIsAnother: Boolean): DeleteUserQuestion? {
    val name = JsonObject(person.filterKeys { it == "firstName" || it == "surname" || it == "email" })
    val options = JsonObject(mapOf("actorManagesOperatives" to JsonPrimitive(actorManagesOperatives), "ownCompanyIsAnother" to JsonPrimitive(ownCompanyIsAnother)))
    val question = call("deleteUserQuestion", JsonArray(listOf(name, options))).valueOrNull() as? JsonObject ?: return null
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

// MARK: - The person's Operatives and Managers rows (1.178.0, P480)

/** One query of a [PersonRosterRowsReadPlan]: the rows whose [field] is one of [values]. */
data class PersonRosterRowsQuery(val field: String, val values: List<String>)

/** How a person's rows are read, in `operatives` and again in `managers`: the [queries], then the document under each of [documentIds]. */
data class PersonRosterRowsReadPlan(val queries: List<PersonRosterRowsQuery>, val documentIds: List<String>)

/**
 * `personRosterRowsReadPlan({ ids, emails })`: [ids] the users id and the stored `formerUserIds`, [emails] the one on screen and
 * the stored one. Null without an answer, or when a query is of a kind this app does not know. iOS: `UserStore.deleteUser`'s
 * `rowsFor` with `PersonRosterRows.emailQueryValues` / `idSpellings` (Swift until it calls this).
 */
suspend fun RulebookEngine.personRosterRowsReadPlan(ids: List<String>, emails: List<String>): PersonRosterRowsReadPlan? {
    val input = JsonObject(mapOf("ids" to JsonArray(ids.map(::JsonPrimitive)), "emails" to JsonArray(emails.map(::JsonPrimitive))))
    val plan = call("personRosterRowsReadPlan", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    val queries = (plan["queries"] as? JsonArray ?: return null).map { raw ->
        val query = raw as? JsonObject ?: return null
        if (query["op"].udText() != "in") return null
        PersonRosterRowsQuery(query["field"].udText() ?: return null, query["values"].udTexts()?.takeIf { it.isNotEmpty() } ?: return null)
    }
    return PersonRosterRowsReadPlan(queries, plan["documentIds"].udTexts() ?: return null)
}

/** A `PersonRosterRowCandidate { id, data }`: a stored `operatives` / `managers` document. */
private fun rosterRowCandidate(row: StoredDocument) = JsonObject(mapOf("id" to JsonPrimitive(row.id), "data" to row.data))

/**
 * `personRosterRowBelongs(row, { ids, email, accounts, emailClaimUserId })`: whether [row] goes with the person: it has their
 * email, or one of their [ids] and no email. A row linked to them on somebody else's email stays, and so does one of somebody
 * else on the same email ([onEmail], 1.186.0; null: nobody else is on it). [ownAccountDelete]: they delete their own account,
 * so only what is somebody else's stays. Null without an answer. iOS: `PersonRosterRows.belongs`.
 */
suspend fun RulebookEngine.personRosterRowBelongs(
    row: StoredDocument, ids: List<String>, email: String, onEmail: AccountsOnEmail? = null, ownAccountDelete: Boolean = false,
): Boolean? {
    val person = JsonObject(
        mapOf("ids" to JsonArray(ids.map(::JsonPrimitive)), "email" to JsonPrimitive(email)) + onEmail?.input().orEmpty() +
            if (ownAccountDelete) mapOf("ownAccountDelete" to JsonPrimitive(true)) else emptyMap(),
    )
    return call("personRosterRowBelongs", JsonArray(listOf(rosterRowCandidate(row), person))).valueOrNull().udBool()
}

/**
 * `personRosterRowLink(row)`: the account [row] is linked to (the `userId` of a `userDeleteWrites` row), "" for none. Null without
 * an answer. iOS: `PersonRosterRows.link`.
 */
suspend fun RulebookEngine.personRosterRowLink(row: StoredDocument): String? =
    call("personRosterRowLink", JsonArray(listOf(rosterRowCandidate(row)))).valueOrNull().udText()

// MARK: - "Operative deleted" (1.178.0, P481)

/** The admins' "Operative deleted": its words and who gets a row of it ([userIds]), each under a new id of the app's own. */
data class OperativeDeletedNotice(val type: String, val title: String, val message: String, val relatedId: String?, val userIds: List<String>)

/**
 * `operativeDeletedNotice({ person, actor, roster })`: [person] is `{ id, firstName, surname, email, role }` as they were before
 * the delete. `Answered(null)`: no notice (they were no operative). 1.188.0 (point 81): every deletion is a new notice, so its
 * rows never have an id; it is asked once for each deletion, after the account is gone. Null without an answer. iOS:
 * `NotificationService.notifyOperativeDeleted`.
 */
suspend fun RulebookEngine.operativeDeletedNotice(person: JsonObject, actor: JsonObject, roster: List<JsonObject>): Answered<OperativeDeletedNotice>? {
    val input = JsonObject(mapOf("person" to person, "actor" to actor, "roster" to JsonArray(roster)))
    return when (val answer = call("operativeDeletedNotice", JsonArray(listOf(input))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(OperativeDeletedNotice(
            type = answer["type"].udText() ?: return null,
            title = answer["title"].udText() ?: return null,
            message = answer["message"].udText() ?: return null,
            relatedId = answer["relatedId"].udText(),
            userIds = (answer["rows"] as? JsonArray ?: return null).map { (it as? JsonObject)?.get("userId").udText() ?: return null },
        ))
        else -> null
    }
}
