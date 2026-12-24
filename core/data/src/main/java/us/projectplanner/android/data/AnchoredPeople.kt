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
import us.projectplanner.android.rulebook.effectivePermissions
import us.projectplanner.android.rulebook.organizationLevelFor
import us.projectplanner.android.rulebook.rosterAnchors
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weeklyReportWords

/** What [AnchoredPeople.read] came to. */
sealed interface AnchoredPeopleRead {
    /** The users documents of the anchored people the company's own list does not hold, at their level in this company. */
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
 * (`Rulebook+OrgRoster.swift`) do. A person whose document is confirmed missing is left out. So is one the server refuses,
 * as on web, which has no earlier row of them either: the security rules let an admin read these people only for the
 * admin's own home company, so no retry could help. Any other read that fails stops the page ([AnchoredPeopleRead.Stopped]).
 *
 * Their document is given on as stored, as web and iPhone do, with only their level replaced by this company's
 * ([personAtLevelHere]). So `isActive` is the stored one, and so is their rate until the page lays this company's pay profile
 * over it, as over everybody's: with no profile here it is the other company's (P622). For the Weekly report and the
 * Payrun Snapshot, which must be whole; the other pages have these people live from [OrganizationData.users].
 *
 * One instance is one opening of a page: what was read is kept, so a live change reads only new people and refused ones.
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
        val refused = mutableSetOf<String>()
        coroutineScope {
            wanted.filterNot(answered::containsKey).map { id -> async { id to reads.document("users/$id") } }.awaitAll()
        }.forEach { (id, answer) ->
            when (answer) {
                is ServerRead.Found -> answered[id] = answer.value
                is ServerRead.Failed -> if (answer.code == PERMISSION_DENIED) refused += id
            }
        }

        val found = wanted.mapNotNull { id -> answered[id]?.let { StoredDocument(id, it) } }
        val missing = wanted.filter { it in answered && answered[it] == null }
        val left = anchors(listed + found.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }, missing) ?: return AnchoredPeopleRead.RulesUnavailable
        if ((left.unreadIds - refused).isNotEmpty()) {
            return engine.weeklyReportWords(WeeklyReportWords.GenerateFailed)?.let(AnchoredPeopleRead::Stopped) ?: AnchoredPeopleRead.RulesUnavailable
        }
        return AnchoredPeopleRead.Read(found.map { engine.personAtLevelHere(organizationId, it, members?.text(it.id), creator) ?: return AnchoredPeopleRead.RulesUnavailable })
    }

    private companion object {
        /** Firestore's code for a read the security rules refuse. */
        const val PERMISSION_DENIED = "permission-denied"
    }
}

/**
 * [person] at `organizationLevelFor`'s level in [organizationId], as web's `withOrganizationLevel`: the role, the Super Admin
 * flag and that level's `effectivePermissions` over the stored ones. A document that names this company keeps its own. The
 * toggles go in both places a document can hold them, because the rules read the top one first. Null: no answer.
 *
 * @param membersRole the company's `members[id]` as stored.
 */
internal suspend fun RulebookEngine.personAtLevelHere(
    organizationId: String,
    person: StoredDocument,
    membersRole: String?,
    creatorUserId: String?,
): StoredDocument? {
    val named = JsonObject(mapOf("organizationId" to (person.data["organizationId"] ?: JsonNull)))
    val level = organizationLevelFor(organizationId, person.id, named, membersRole, creatorUserId) ?: return null
    if (level.source == "users") return person
    val role = JsonObject(mapOf("role" to JsonPrimitive(level.level), "isSuperAdmin" to JsonPrimitive(level.isSuperAdmin)))
    val toggles = effectivePermissions(role) ?: return null
    val stored = person.data["permissions"] as? JsonObject ?: JsonObject(emptyMap())
    return StoredDocument(person.id, JsonObject(person.data + role + toggles + ("permissions" to JsonObject(stored + toggles))))
}

/** What `rosterMembersForOrganization` reads of a person: nobody's pay is passed. */
internal fun rosterFields(person: JsonObject) =
    JsonObject(listOf("id", "organizationId", "email", "formerUserIds").associateWith { person[it] ?: JsonNull })
