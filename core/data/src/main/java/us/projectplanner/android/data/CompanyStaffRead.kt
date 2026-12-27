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
 * samples): `organizationId` is the open company and `homeOrganizationId` theirs. Since 1.192.0 the rules find the same entries
 * for the account as it is stored.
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
    val claimed = claims?.let { emailClaimsOf(it) ?: return null }
    return CompanyStaff(
        rows = operatives.map { StaffRow(STAFF_OPERATIVES, it) } + managers.map { StaffRow(STAFF_MANAGERS, it) },
        users = users,
        emailClaims = claimed,
    )
}

/** The `userEmails` documents as email (trimmed, lower case) to the users id each names (`parseUserEmailClaim`). Null: no answer. */
internal suspend fun RulebookEngine.emailClaimsOf(claims: List<StoredDocument>): Map<String, String>? {
    val owners = parseUserEmailClaims(claims.map(StoredDocument::data)) ?: return null
    return claims.zip(owners) { claim, owner -> claim.id.trim().lowercase() to owner.value.orEmpty() }.toMap()
}

/**
 * Whose each email is in the open company, for whose an Operatives entry is (RULEBOOK §11, 1.199.0; web `emailClaimsHere`):
 * somebody of another company can have an entry on an email this company gave them, not on the one of their account.
 */
sealed interface CompanyClaims {
    /** What the rules take as `emailClaims`. Null: not read, and their answer is the one without them. */
    val byEmail: Map<String, String>? get() = null

    /**
     * The server has not said yet, or the read failed and is tried again. No page waits for it, but nobody gets a new entry before
     * it has ([qualificationsOf]).
     */
    data object Loading : CompanyClaims

    /** They are not asked for: an operative makes no entry, and is sent to an admin. */
    data object Unread : CompanyClaims

    /** The rulebook could not say whose they are. */
    data object RulesUnavailable : CompanyClaims
    data class Read(override val byEmail: Map<String, String>) : CompanyClaims
}

/** Those of [people] whose own company is not another one than [organizationId]: this company's own. [own]: the company an account names. Null: no answer. */
internal suspend fun RulebookEngine.ownPeople(
    organizationId: String, people: List<StoredDocument>, own: (StoredDocument) -> JsonElement? = { homeOrganizationOf(it.data) },
): List<StoredDocument>? {
    val another = people.map(own).distinct().associateWith { ownCompanyIsAnother(organizationId, it) ?: return null }
    return people.filter { another[own(it)] == false }
}
