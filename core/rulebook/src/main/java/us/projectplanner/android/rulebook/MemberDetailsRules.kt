package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Every company's own details of a person (RULEBOOK §11, §14, §4.4; 1.195.0; web lib/canonical/memberDetails.ts): the mobile
// number, photo, trade, start date, annual leave settings and Timesheets switch of somebody whose own company is another one
// are this company's own, on `organizations/{orgId}/memberDetails/{uid}`. Of everybody else they stay on `users/{uid}`.
// iOS has no wrapper yet (web's note `docs/ios-handoff/v1.195.0.md`, steps 1 to 6). A null return is "no answer".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asFlag(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/** `MemberDetailsRead`: how far the read of a record is. A server's answer that there is none is [Loaded] too. */
enum class MemberDetailsRead(val token: String) { Loading("loading"), Loaded("loaded"), Failed("failed") }

/**
 * What the open company keeps of one person whose own company is another one: [record], the data of `organizations/{orgId}/
 * memberDetails/{uid}` as stored (null: none, or not read), and how far its read is. Only [read] tells "nothing set here"
 * from "not read".
 */
data class MemberDetailsHere(val record: JsonObject?, val read: MemberDetailsRead) {
    companion object {
        val Loading = MemberDetailsHere(null, MemberDetailsRead.Loading)
        val Failed = MemberDetailsHere(null, MemberDetailsRead.Failed)
    }
}

/** `MEMBER_DETAILS_COLLECTION` ("memberDetails"), under `organizations/{orgId}`. */
suspend fun RulebookEngine.memberDetailsCollection(): String? = textConstant("MEMBER_DETAILS_COLLECTION")?.ifBlank { null }

/** `MEMBER_DETAIL_FIELDS`: every detail a record may hold, by the name `users/{uid}` has for it. */
suspend fun RulebookEngine.memberDetailFields(): List<String>? = constant("MEMBER_DETAIL_FIELDS").valueOrNull().asTexts()

/** `MEMBER_DETAIL_OWN_FIELDS`: the ones a person writes for themselves (mobile number and photo). */
suspend fun RulebookEngine.memberDetailOwnFields(): List<String>? = constant("MEMBER_DETAIL_OWN_FIELDS").valueOrNull().asTexts()

/** `MEMBER_DETAILS_NOT_LOADED_MESSAGE`: said where the details are needed and could not be read; nothing of them can be changed then. */
suspend fun RulebookEngine.memberDetailsNotLoadedMessage(): String? = textConstant("MEMBER_DETAILS_NOT_LOADED_MESSAGE")?.ifBlank { null }

/** `MEMBER_DETAILS_FROM_INVITATION_MESSAGE`: said on Edit user while what [memberDetailsFromInvitation] filled in is not saved. */
suspend fun RulebookEngine.memberDetailsFromInvitationMessage(): String? = textConstant("MEMBER_DETAILS_FROM_INVITATION_MESSAGE")?.ifBlank { null }

/** `memberDetailsPath(organizationId, userId)`; [Answered.value] null when either is blank or holds a slash: nothing is read or written. */
suspend fun RulebookEngine.memberDetailsPath(organizationId: String, userId: String): Answered<String>? =
    when (val path = call("memberDetailsPath", args(JsonPrimitive(organizationId), JsonPrimitive(userId))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> path.asText()?.let { Answered(it) }
    }

/**
 * `detailsKeptHere({ organizationId, homeOrganizationId })` for each of [homeOrganizationIds], the companies people's accounts
 * name (as stored; null: none), in order: whether [organizationId] keeps their details on its own record.
 */
suspend fun RulebookEngine.detailsKeptHere(organizationId: String, homeOrganizationIds: List<JsonElement?>): List<Boolean>? {
    if (homeOrganizationIds.isEmpty()) return emptyList()
    val answers = batchInTrips(homeOrganizationIds.map { home ->
        RuleCall("detailsKeptHere", args(JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to (home ?: JsonNull)))))
    })
    if (answers.size != homeOrganizationIds.size) return null
    return answers.map { it.valueOrNull().asFlag() ?: return null }
}

/** [detailsKeptHere] of one person. */
suspend fun RulebookEngine.detailsKeptHere(organizationId: String, homeOrganizationId: JsonElement?): Boolean? =
    detailsKeptHere(organizationId, listOf(homeOrganizationId))?.single()

/** `parseMemberDetails(data)`: the known details of a record, each in its own type; empty without a record. */
suspend fun RulebookEngine.parseMemberDetails(data: JsonObject?): JsonObject? =
    call("parseMemberDetails", args(data ?: JsonNull)).valueOrNull() as? JsonObject

/**
 * One person for [organizationDetailsPeople]: [person], a users document as stored; [homeOrganizationId], the company their
 * account names where [person]'s own `organizationId` is not it (the signed-in person's copy in a second company); null: it is.
 */
data class PersonForDetails(val person: JsonObject, val details: MemberDetailsHere, val homeOrganizationId: JsonElement? = null)

/**
 * `organizationDetailsPerson({ organizationId, person, homeOrganizationId, record, read })` for each of [people], in order:
 * the person as [organizationId] sees them, to be read as any users document is. Of somebody whose details are kept here
 * every detail of the account is gone, and those of the record are there once it is read; anybody else is unchanged. It goes
 * after `organizationPayPerson` and the level here, once.
 */
suspend fun RulebookEngine.organizationDetailsPeople(organizationId: String, people: List<PersonForDetails>): List<JsonObject>? {
    if (people.isEmpty()) return emptyList()
    val answers = batchInTrips(people.map { one ->
        RuleCall("organizationDetailsPerson", args(JsonObject(buildMap {
            put("organizationId", JsonPrimitive(organizationId))
            put("person", one.person)
            // Left out, never null: null says that the account names no company.
            one.homeOrganizationId?.let { put("homeOrganizationId", it) }
            put("record", one.details.record ?: JsonNull)
            put("read", JsonPrimitive(one.details.read.token))
        })))
    })
    if (answers.size != people.size) return null
    return answers.map { it.valueOrNull() as? JsonObject ?: return null }
}

/** [organizationDetailsPeople] of one person. */
suspend fun RulebookEngine.organizationDetailsPerson(
    organizationId: String,
    person: JsonObject,
    details: MemberDetailsHere,
    homeOrganizationId: JsonElement? = null,
): JsonObject? = organizationDetailsPeople(organizationId, listOf(PersonForDetails(person, details, homeOrganizationId)))?.single()

/** `memberDetailText(value, read)`: "…" while it is read, "Not loaded" when it could not be, else the value or "Not set". */
suspend fun RulebookEngine.memberDetailText(value: JsonElement?, read: MemberDetailsRead): String? =
    call("memberDetailText", args(value ?: JsonNull, JsonPrimitive(read.token)), memo = true).valueOrNull().asText()

/**
 * `memberLeaveCarriesOver({ keptHere, stored, companyDefault })`: whether unused leave goes into the next leave year. [stored]
 * is what is stored (`annualLeaveStored.carriesOver`; null: nothing), [companyDefault] this company's `annualLeaveDefaults.carriesOver`.
 */
suspend fun RulebookEngine.memberLeaveCarriesOver(keptHere: Boolean, stored: JsonElement?, companyDefault: JsonElement?): Boolean? =
    call("memberLeaveCarriesOver", args(JsonObject(mapOf(
        "keptHere" to JsonPrimitive(keptHere),
        "stored" to (stored ?: JsonNull),
        "companyDefault" to (companyDefault ?: JsonNull),
    )))).valueOrNull().asFlag()

/**
 * `memberDetailsFromInvitation({ organizationId, invitation, record })`: the details typed when the person was invited, for an
 * admin to look over and save; empty for another company's invitation, or once an admin has set a detail on [record].
 */
suspend fun RulebookEngine.memberDetailsFromInvitation(organizationId: String, invitation: JsonObject?, record: JsonObject?): JsonObject? =
    call("memberDetailsFromInvitation", args(JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "invitation" to (invitation ?: JsonNull),
        "record" to (record ?: JsonNull),
    )))).valueOrNull() as? JsonObject

/** A partial write as `memberDetailsWrites` gives it. Nothing in it: that document is not written, its metadata neither. */
data class MemberDetailsPart(val set: JsonObject, val remove: List<String>, val serverTimeFields: List<String>) {
    val isEmpty: Boolean get() = set.isEmpty() && remove.isEmpty() && serverTimeFields.isEmpty()
}

/**
 * `memberDetailsWrites`' answer. [account]: what is left for `users/{uid}`. [record]: a merge at [recordPath] (it is made when
 * there is none), its `updatedBy`, `updatedFrom` and `updatedAt` in it; both null when no detail changes here. [refused]:
 * the details this writer may not change here; with any, nothing of the save is written.
 */
data class MemberDetailsWrites(val account: MemberDetailsPart, val recordPath: String?, val record: MemberDetailsPart?, val refused: List<String>)

/**
 * `memberDetailsWrites({ organizationId, homeOrganizationId, userId, set, remove, serverTimeFields, writer })`: a partial update
 * of `users/{userId}` made in [organizationId], split into the account's part and this company's record.
 * [homeOrganizationId] is the company the account names, read now. The writer is always this app (`platform: 'android'`).
 */
suspend fun RulebookEngine.memberDetailsWrites(
    organizationId: String,
    homeOrganizationId: JsonElement?,
    userId: String,
    set: JsonObject,
    remove: List<String>,
    serverTimeFields: List<String>,
    writerUserId: String,
    writerIsAdmin: Boolean,
): MemberDetailsWrites? = memberDetailsWrites(JsonObject(mapOf(
    "organizationId" to JsonPrimitive(organizationId),
    "homeOrganizationId" to (homeOrganizationId ?: JsonNull),
    "userId" to JsonPrimitive(userId),
    "set" to set,
    "remove" to JsonArray(remove.map(::JsonPrimitive)),
    "serverTimeFields" to JsonArray(serverTimeFields.map(::JsonPrimitive)),
    "writer" to JsonObject(mapOf("userId" to JsonPrimitive(writerUserId), "isAdmin" to JsonPrimitive(writerIsAdmin), "platform" to JsonPrimitive("android"))),
)))

internal suspend fun RulebookEngine.memberDetailsWrites(input: JsonObject): MemberDetailsWrites? {
    val answer = call("memberDetailsWrites", args(input)).valueOrNull() as? JsonObject ?: return null
    val account = (answer["account"] as? JsonObject)?.asPart() ?: return null
    val refused = answer["refused"].asTexts() ?: return null
    return when (val record = answer["record"]) {
        JsonNull -> MemberDetailsWrites(account, null, null, refused)
        is JsonObject -> MemberDetailsWrites(account, record["path"].asText()?.ifBlank { null } ?: return null, record.asPart() ?: return null, refused)
        else -> null
    }
}

private fun JsonObject.asPart(): MemberDetailsPart? =
    MemberDetailsPart(this["set"] as? JsonObject ?: return null, this["remove"].asTexts() ?: return null, this["serverTimeFields"].asTexts() ?: return null)
