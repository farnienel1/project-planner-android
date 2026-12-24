package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RosterAnchors
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.rulebook.organizationSessionUser
import us.projectplanner.android.rulebook.rosterAnchors
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weeklyReportWords

/** What [AnchoredPeople.read] came to. */
sealed interface AnchoredPeopleRead {
    /** The users documents of the anchored people the company's own list does not hold, as this company sees them. */
    data class Read(val documents: List<StoredDocument>) : AnchoredPeopleRead

    /** Somebody could not be read: who is on the roster is not known, and this is what to say. */
    data class Stopped(val message: String) : AnchoredPeopleRead

    data object RulesUnavailable : AnchoredPeopleRead
}

/**
 * RULEBOOK §1 "Anchored people": everyone a company's `members` lists and its creator are on its roster, also while their
 * users document names another company (somebody in two companies who opened the other one last), so
 * [PlannedListener.listenUsers], which asks by `organizationId`, does not give them. Who is missing is the rulebook's
 * (`rosterMembersForOrganization`); each is read by id from the server, as web (`siteAuditStore.ts`) and iPhone
 * (`Rulebook+OrgRoster.swift`) do. A person whose document is confirmed missing is left out; a read that fails is never
 * taken for that ([AnchoredPeopleRead.Stopped]).
 *
 * Their document is given as this company sees them (`organizationSessionUser`): this company's level from its `members`,
 * and none of the other company's pay, so only this company's pay profile gives them a rate. No membership is read, as on
 * web and iPhone. For the Weekly report and the Payrun Snapshot; the other pages do not use it yet (known issue #594).
 *
 * One instance is one opening of a page: what the server answered is kept, so a live change reads only new people.
 */
class AnchoredPeople(private val engine: RulebookEngine, private val reads: UserDeleteReads, private val organizationId: String) {
    /** By id; null for a document that is not there. */
    private val answered = mutableMapOf<String, JsonObject?>()

    /**
     * @param listed the users the company's own list holds, stored or parsed, each with its `id`.
     * @param organization the organisation's document as stored.
     */
    suspend fun read(listed: List<JsonObject>, organization: JsonObject, signedInUserId: String): AnchoredPeopleRead {
        val members = organization["members"] as? JsonObject
        val creator = organization.text("creatorUserId")
        suspend fun anchors(people: List<JsonObject>, missing: List<String>): RosterAnchors? =
            engine.rosterAnchors(organizationId, people.map(::rosterFields), members, creator, signedInUserId, missing)

        val wanted = anchors(listed, emptyList())?.unreadIds ?: return AnchoredPeopleRead.RulesUnavailable
        if (wanted.isEmpty()) return AnchoredPeopleRead.Read(emptyList())
        coroutineScope {
            wanted.filterNot(answered::containsKey).map { id -> async { id to reads.document("users/$id") } }.awaitAll()
        }.forEach { (id, answer) -> if (answer is ServerRead.Found) answered[id] = answer.value }

        val found = wanted.mapNotNull { id -> answered[id]?.let { StoredDocument(id, it) } }
        val missing = wanted.filter { it in answered && answered[it] == null }
        val left = anchors(listed + found.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }, missing) ?: return AnchoredPeopleRead.RulesUnavailable
        if (left.unreadIds.isNotEmpty()) {
            return engine.weeklyReportWords(WeeklyReportWords.GenerateFailed)?.let(AnchoredPeopleRead::Stopped) ?: AnchoredPeopleRead.RulesUnavailable
        }
        return AnchoredPeopleRead.Read(found.map { person ->
            val here = engine.organizationSessionUser(
                organizationId = organizationId, userId = person.id, user = person.data, membership = null,
                membersRole = members?.text(person.id), creatorUserId = creator, lineManagerRecord = null,
            ) ?: return AnchoredPeopleRead.RulesUnavailable
            StoredDocument(person.id, here.user)
        })
    }

    /** What `rosterMembersForOrganization` reads of a person: nobody's pay is passed. */
    private fun rosterFields(person: JsonObject) =
        JsonObject(listOf("id", "organizationId", "email", "formerUserIds").associateWith { person[it] ?: JsonNull })
}
