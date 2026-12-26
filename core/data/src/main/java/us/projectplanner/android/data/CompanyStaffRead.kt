package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.CompanyStaff
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StaffRow
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.parseUserEmailClaims

/*
 * What says on this company's own records whether somebody whose own company is another one is active here (RULEBOOK §11,
 * 1.191.0 `isActiveHere`, `ownStaffRows`, `staffRowsActiveWrites`). The people list ([OrganizationData]) and Deactivate and
 * Reactivate ([UserEditor]) give the rules the same three things, so both mean the same entries.
 */

internal const val STAFF_OPERATIVES = "operatives"
internal const val STAFF_MANAGERS = "managers"
internal const val STAFF_EMAIL_CLAIMS = "userEmails"

/**
 * [person], whose own company is another one, as `ownStaffRows` and `staffRowsActiveWrites` take them (the contract's
 * samples): `organizationId` is the open company and `homeOrganizationId` theirs. An entry with their link, or an email claim
 * of theirs, counts only for an account of the open company, so with their own company there only the same email would find it.
 */
internal fun asStaffOf(organizationId: String, person: StoredDocument) = StoredDocument(
    person.id,
    JsonObject(person.data + mapOf("organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to (homeOrganizationOf(person.data) ?: JsonNull))),
)

/**
 * The two lists' entries and the company's own people and email claims as the rules take them. [claims]: the `userEmails`
 * documents (whose each is says `parseUserEmailClaim`), null when they could not be read. Null: no answer.
 */
internal suspend fun RulebookEngine.companyStaff(
    operatives: List<StoredDocument>,
    managers: List<StoredDocument>,
    users: List<StoredDocument>,
    claims: List<StoredDocument>?,
): CompanyStaff? {
    val owners = claims?.let { parseUserEmailClaims(it.map(StoredDocument::data)) ?: return null }
    return CompanyStaff(
        rows = operatives.map { StaffRow(STAFF_OPERATIVES, it) } + managers.map { StaffRow(STAFF_MANAGERS, it) },
        users = users,
        emailClaims = claims?.let { read -> read.zip(owners.orEmpty()) { claim, owner -> claim.id.trim().lowercase() to owner.value.orEmpty() }.toMap() },
    )
}

/** Those of [people] whose own company is not another one than [organizationId]: this company's own. [own]: the company an account names. Null: no answer. */
internal suspend fun RulebookEngine.ownPeople(
    organizationId: String, people: List<StoredDocument>, own: (StoredDocument) -> JsonElement? = { homeOrganizationOf(it.data) },
): List<StoredDocument>? {
    val another = people.map(own).distinct().associateWith { ownCompanyIsAnother(organizationId, it) ?: return null }
    return people.filter { another[own(it)] == false }
}
