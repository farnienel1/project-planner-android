package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The profile → own Operatives row copy (RULEBOOK §11, §16; web `lib/canonical/linkedRosterRow.ts`). iOS:
// `Rulebook+LinkedRosterRow.swift`. Which row is the person's own and which of its fields change are the rulebook's;
// Kotlin only passes the documents in and reads the answer. The copy goes profile → row only, never back, and a row is
// never created (a null answer writes nothing).

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Who saved the profile: the person themselves (My Profile) or staff (Edit User). iOS: `RulebookLinkedRosterRowActor`. */
enum class LinkedRowActor(val token: String) {
    SELF("self"),
    STAFF("staff"),
}

/** What `linkedRosterRowFor` answered (iOS `RulebookLinkedRosterRowAnswer`; no answer is a null return). */
sealed interface LinkedRosterRow {
    /** The person's own `operatives` row: its document id. */
    data class Row(val id: String) : LinkedRosterRow

    /** No row is theirs: nothing is written. */
    data object None : LinkedRosterRow
}

/**
 * `linkedRosterRowFor({ organizationId, user, rows, users, emailClaims, actor, signedInEmail, previousEmail })`: the
 * person's own `operatives` row, or none. [user], each of [rows] and each of [users] are `{ id, data }` documents of
 * this organisation; [emailClaims] is `email → userId` from `organizations/{orgId}/userEmails` (null when none could
 * be read: the rule then reads the claim from the users documents). The rule reads the claims with `.get(email)`, so
 * they are passed as a JavaScript `Map` ([callWithMaps]), as iOS passes them.
 *
 * iOS: `CanonicalBusinessEngine.linkedRosterRowFor(...)` (`callJSON(..., mapKeys: ["emailClaims"])`), called from
 * `UserStore.linkedRowCopy`. Null: no answer, so nothing is written.
 */
suspend fun RulebookEngine.linkedRosterRowFor(
    organizationId: String,
    user: JsonObject,
    rows: List<JsonObject>,
    users: List<JsonObject>,
    emailClaims: Map<String, String>?,
    actor: LinkedRowActor,
    signedInEmail: String?,
    previousEmail: String?,
): LinkedRosterRow? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "user" to user,
        "rows" to JsonArray(rows),
        "users" to JsonArray(users),
        "emailClaims" to (emailClaims?.let { claims -> JsonObject(claims.mapValues { JsonPrimitive(it.value) }) } ?: JsonNull),
        "actor" to JsonPrimitive(actor.token),
        "signedInEmail" to (signedInEmail?.let { JsonPrimitive(it) } ?: JsonNull),
        "previousEmail" to (previousEmail?.let { JsonPrimitive(it) } ?: JsonNull),
    ))
    return when (val answer = callWithMaps("linkedRosterRowFor", input, listOf(EMAIL_CLAIMS)).valueOrNull()) {
        null -> null
        JsonNull -> LinkedRosterRow.None
        is JsonObject -> answer["id"].asText()?.takeIf { it.isNotEmpty() }?.let { LinkedRosterRow.Row(it) }
        else -> null
    }
}

/**
 * `linkedRosterRowProfileFields({ user, row, actor, privatePay, kind, organizationId, homeOrganizationId, activeHere })` →
 * `{ set, remove }` for the stored [row] (RULEBOOK §1 partial writes): names, phone and trade; staff also email, active
 * flag and pay (none of the pay keys while [privatePay] is on); a self save only `LINKED_ROW_SELF_FIELDS`. [user] is the
 * profile's data (not `{ id, data }`).
 *
 * 1.179.0 (P796): when [homeOrganizationId], the company the person's account names as it is stored, is another one than
 * [organizationId], the open one, neither the status nor the pay of their account is copied: only [activeHere], the status
 * this save gave them in the open company (null: it did not change it).
 *
 * 1.195.0: of such a person [user] is as [organizationDetailsPerson] gives them here. Without a mobile number here the row
 * keeps its phone, unless that is [previousMobile], the number this save took off.
 *
 * iOS: `CanonicalBusinessEngine.linkedRosterRowProfileFields(user:row:actor:privatePay:kind:)` (`UserStore.linkedRowCopy`).
 * Null: no answer, so nothing is written.
 */
suspend fun RulebookEngine.linkedRosterRowProfileFields(
    user: JsonObject,
    row: JsonObject,
    actor: LinkedRowActor,
    privatePay: Boolean,
    organizationId: String,
    homeOrganizationId: JsonElement?,
    activeHere: Boolean? = null,
    kind: String = "operatives",
    previousMobile: String? = null,
): JsonObject? =
    call(
        "linkedRosterRowProfileFields",
        args(JsonObject(listOfNotNull(previousMobile?.let { "previousMobile" to JsonPrimitive(it) }).toMap() + mapOf(
            "user" to user,
            "row" to row,
            "actor" to JsonPrimitive(actor.token),
            "privatePay" to JsonPrimitive(privatePay),
            "kind" to JsonPrimitive(kind),
            "organizationId" to JsonPrimitive(organizationId),
            "homeOrganizationId" to (homeOrganizationId ?: JsonNull),
            "activeHere" to JsonPrimitive(activeHere),
        ))),
    ).valueOrNull() as? JsonObject

/**
 * `LINKED_ROW_SELF_FIELDS`: the only row fields a person's own save may write (the security rules' own-row keys). iOS:
 * `CanonicalBusinessEngine.linkedRowSelfFields`. Null: no answer.
 */
suspend fun RulebookEngine.linkedRowSelfFields(): List<String>? {
    val fields = constant(LINKED_ROW_SELF_FIELDS).valueOrNull() as? JsonArray ?: return null
    return fields.map { it.asText() ?: return null }
}

private const val EMAIL_CLAIMS = "emailClaims"
private const val LINKED_ROW_SELF_FIELDS = "LINKED_ROW_SELF_FIELDS"

/** An entry of this company's `operatives` or `managers` list as stored: what [ownStaffRows] and [staffRowsActiveWrites] look at. */
data class StaffRow(val collection: String, val document: StoredDocument)

/**
 * What of the open company [ownStaffRows] and [staffRowsActiveWrites] need beside the person: every entry of the `operatives`
 * and `managers` lists, the users documents that name this company, and the email claims (`userEmails`) as email to users id
 * (null: they could not be read).
 */
data class CompanyStaff(val rows: List<StaffRow>, val users: List<StoredDocument>, val emailClaims: Map<String, String>?)

private fun StoredDocument.asRow(collection: String? = null) = JsonObject(buildMap {
    collection?.let { put("collection", JsonPrimitive(it)) }
    put("id", JsonPrimitive(id))
    put("data", data)
})

private fun staffInput(organizationId: String, user: StoredDocument, staff: CompanyStaff): Map<String, JsonElement> = mapOf(
    "organizationId" to JsonPrimitive(organizationId),
    "user" to user.asRow(),
    "rows" to JsonArray(staff.rows.map { it.document.asRow(it.collection) }),
    "users" to JsonArray(staff.users.map { it.asRow() }),
    "emailClaims" to (staff.emailClaims?.let { claims -> JsonObject(claims.mapValues { JsonPrimitive(it.value) }) } ?: JsonNull),
)

/**
 * `ownStaffRows({ organizationId, user, rows, users, emailClaims })` (RULEBOOK §11, 1.191.0): the entries of the open company's
 * Operatives and Managers lists that are [user]'s, the ones that are on first. One linked or claimed by another account is never
 * theirs, whatever its email. iOS: `CanonicalBusinessEngine.ownStaffRows`. Null: no answer.
 */
suspend fun RulebookEngine.ownStaffRows(organizationId: String, user: StoredDocument, staff: CompanyStaff): List<StaffRow>? {
    val rows = call("ownStaffRows", args(JsonObject(staffInput(organizationId, user, staff)))).valueOrNull() as? JsonArray ?: return null
    return rows.map { row ->
        val one = row as? JsonObject ?: return null
        StaffRow(one["collection"].asText() ?: return null, StoredDocument(one["id"].asText() ?: return null, one["data"] as? JsonObject ?: return null))
    }
}

/** One entry [staffRowsActiveWrites] turns on or off. */
data class StaffRowActive(val collection: String, val id: String, val isActive: Boolean)

/** `staffRowsActiveWrites`' answer: [entries], and in the same batch [set] and [remove] on the person's membership here. */
data class StaffRowsActive(val entries: List<StaffRowActive>, val set: JsonObject, val remove: List<String>)

/**
 * `staffRowsActiveWrites({ organizationId, homeOrganizationId, user, rows, users, emailClaims, membership, isActive, level })`
 * (RULEBOOK §11, 1.191.0): what turning somebody whose own company is another one on or off here writes on this company's own
 * entries for them, so that a manager, who may not read their membership, sees it. Which entries went off is noted on the
 * membership (`entriesTurnedOff`), so that turning them on again brings back those and no others. For everybody else nothing.
 * iOS: `CanonicalBusinessEngine.staffRowsActiveWrites`. Null: no answer.
 *
 * @param membership their membership here as stored; null when there is none or it may not be read: the entries only.
 * @param level their level in the open company.
 */
suspend fun RulebookEngine.staffRowsActiveWrites(
    organizationId: String,
    homeOrganizationId: JsonElement?,
    user: StoredDocument,
    staff: CompanyStaff,
    membership: JsonObject?,
    isActive: Boolean,
    level: String,
): StaffRowsActive? {
    val input = staffInput(organizationId, user, staff) + mapOf(
        "homeOrganizationId" to (homeOrganizationId ?: JsonNull),
        "membership" to (membership ?: JsonNull),
        "isActive" to JsonPrimitive(isActive),
        "level" to JsonPrimitive(level),
    )
    val plan = call("staffRowsActiveWrites", args(JsonObject(input))).valueOrNull() as? JsonObject ?: return null
    val note = plan["membership"] as? JsonObject ?: return null
    return StaffRowsActive(
        entries = (plan["entries"] as? JsonArray ?: return null).map { entry ->
            val one = entry as? JsonObject ?: return null
            StaffRowActive(one["collection"].asText() ?: return null, one["id"].asText() ?: return null, one.flag("isActive") ?: return null)
        },
        set = note["set"] as? JsonObject ?: return null,
        remove = (note["remove"] as? JsonArray ?: return null).map { it.asText() ?: return null },
    )
}

/** The step after a saved profile that failed ([profileSaveStepFailedText]). */
enum class ProfileSaveStep(val token: String) {
    OPERATIVES_RECORD("operativesRecord"),
    ACTIVE("active"),
    JOBS("jobs"),
}

/**
 * `profileSaveStepFailedText({ step, actor, name, reason })` (web's words, P585): what the page says when the profile was
 * saved but [step] after it failed. [name] is the person's (`personSignatureName`; a self save names nobody); [reason] the
 * server's own words, or null. iOS has no wrapper: it ignores the failure (`syncStaffTradeFromUserToRoster`). Null: no answer.
 */
suspend fun RulebookEngine.profileSaveStepFailedText(step: ProfileSaveStep, actor: LinkedRowActor, name: String?, reason: String?): String? =
    call(
        "profileSaveStepFailedText",
        args(JsonObject(mapOf(
            "step" to JsonPrimitive(step.token),
            "actor" to JsonPrimitive(actor.token),
            "name" to (name?.let { JsonPrimitive(it) } ?: JsonNull),
            "reason" to (reason?.let { JsonPrimitive(it) } ?: JsonNull),
        ))),
    ).valueOrNull().asText()?.takeIf { it.isNotBlank() }

/**
 * `userEmailClaimPath(organizationId, email)` (P61, §14): where the claim of [email] in a company is kept
 * (`organizations/{orgId}/userEmails/{email}`). `Answered(null)`: there is no such claim (no company or email, or a "/" in
 * one). Null: no answer. iOS and web build the same path in their own code (`FirebaseBackend.linkedRowEmailClaims`).
 */
suspend fun RulebookEngine.userEmailClaimPath(organizationId: String, email: String): Answered<String>? =
    textOrNull("userEmailClaimPath", args(JsonPrimitive(organizationId), JsonPrimitive(email)))

/**
 * `parseUserEmailClaim(data)` (P61, §14): whose email the claim document [data] says it is (null: no document).
 * `Answered(null)`: nobody's. Null: no answer. iOS and web read its `userId` in their own code.
 */
suspend fun RulebookEngine.parseUserEmailClaim(data: JsonObject?): Answered<String>? =
    textOrNull("parseUserEmailClaim", args(data ?: JsonNull))

/** [parseUserEmailClaim] of each of [documents], in order. Null: no answer. */
suspend fun RulebookEngine.parseUserEmailClaims(documents: List<JsonObject>): List<Answered<String>>? =
    batchInTrips(documents.map { RuleCall("parseUserEmailClaim", args(it)) }).map { answer ->
        when (val value = answer.valueOrNull()) {
            null -> return null
            is JsonNull -> Answered(null)
            else -> Answered(value.asText() ?: return null)
        }
    }

private suspend fun RulebookEngine.textOrNull(function: String, args: JsonArray): Answered<String>? =
    when (val value = call(function, args).valueOrNull()) {
        null -> null
        is JsonNull -> Answered(null)
        else -> value.asText()?.let { Answered(it) }
    }
