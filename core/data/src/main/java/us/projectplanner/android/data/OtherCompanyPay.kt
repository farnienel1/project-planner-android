package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.employmentTypesNotChosen
import us.projectplanner.android.rulebook.organizationPayPeople
import us.projectplanner.android.rulebook.payKeptInCompanyProfile
import us.projectplanner.android.rulebook.payKeptInCompanyProfiles
import us.projectplanner.android.rulebook.text

/**
 * The company the account of [person], a row of the open company's roster, names. The signed-in person's own row names the open
 * company there ([homeOrganizationOf]), so theirs is read from their account document.
 */
internal fun ownCompanyOf(session: Session, person: JsonObject): JsonElement? =
    homeOrganizationOf(if (person.text("id") == session.uid) session.userDocument else person)

/**
 * The ids of those of [people] (rows of [organizationId]'s roster, [ownCompany] of each) whose pay that company keeps on its own pay
 * profile (`payKeptInCompanyProfile`): with [privatePay] off, only of people whose own company is another one. Null: no answer.
 */
internal suspend fun RulebookEngine.payKeptHere(organizationId: String, people: List<JsonObject>, privatePay: Boolean, ownCompany: (JsonObject) -> JsonElement?): Set<String>? {
    val byCompany = people.groupBy(ownCompany)
    val answers = payKeptInCompanyProfiles(organizationId, byCompany.keys.toList(), privatePay) ?: return null
    return byCompany.values.filterIndexed { i, _ -> answers[i] }.flatten().mapNotNullTo(LinkedHashSet()) { it.text("id") }
}

/**
 * Whether nobody chose an employment type in [organizationId] for each of [people] (a users row, their own company and the pay profile
 * read for them here, null: none), in order: `employmentTypeNotChosen` with the type `organizationPayPerson` answers. Such a
 * person reads `EMPLOYMENT_TYPE_NOT_SET_LABEL`, never self-employed. Ask only once their pay here was read. Null: no answer.
 */
internal suspend fun RulebookEngine.typesNotChosen(organizationId: String, people: List<Triple<JsonObject, JsonElement?, JsonObject?>>): List<Boolean>? {
    if (people.isEmpty()) return emptyList()
    val paid = organizationPayPeople(organizationId, people.map { (row, own, profile) -> namingOwnCompany(row, own) to profile }) ?: return null
    return employmentTypesNotChosen(organizationId, people.mapIndexed { i, (_, own, _) -> own to paid[i].text("employmentType") })
}

/**
 * The ids of those of [people] (a row of the open company's roster and the pay profile read for them here, null: none) nobody chose
 * an employment type for here ([typesNotChosen]): only ever people whose own company is another one, and nothing is asked when
 * there is nobody like that. Null: no answer.
 */
internal suspend fun RulebookEngine.idsWithoutType(session: Session, people: List<Pair<JsonObject, JsonObject?>>): Set<String>? {
    val elsewhere = payKeptHere(session.organizationId, people.map { it.first }, privatePay = false) { ownCompanyOf(session, it) } ?: return null
    val asked = people.filter { (row, _) -> row.text("id") in elsewhere }
    val answers = typesNotChosen(session.organizationId, asked.map { (row, profile) -> Triple(row, ownCompanyOf(session, row), profile) }) ?: return null
    return asked.filterIndexed { i, _ -> answers[i] }.mapNotNullTo(LinkedHashSet()) { it.first.text("id") }
}

/**
 * [typesNotChosen] of one [person] whose own company is [ownCompany], with the pay read for them here ([profile], null: none).
 * False without a further question when their own company is this one. Null: no answer.
 */
internal suspend fun RulebookEngine.typeNotChosen(organizationId: String, person: JsonObject, ownCompany: JsonElement?, profile: JsonObject?): Boolean? {
    if (!(payKeptInCompanyProfile(organizationId, ownCompany, privatePay = false) ?: return null)) return false
    return typesNotChosen(organizationId, listOf(Triple(person, ownCompany, profile)))?.single()
}
