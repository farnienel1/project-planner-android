package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.documentInstantMs
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.text

/** The "Owner & Super Admin" line on the Organisation settings header (iOS `ownerLine`). */
data class OwnerLine(val name: String, val isYou: Boolean)

/** iOS `roleCountsSubtitle`: how many people are on each of Manage users' lists, deactivated people left out. */
data class RoleCounts(val admins: Int, val managers: Int, val operatives: Int)

/** What the Organisation settings hub shows besides [OrganisationSettings] (parity A70). */
data class OrganisationHubPeople(
    /** Loading: no line yet. Ready with null: nobody on the roster is the owner (iOS "—"). */
    val owner: AccountLoad<OwnerLine?> = AccountLoad.Loading,
    val roles: AccountLoad<RoleCounts> = AccountLoad.Loading,
    /** The organisation's day its document was created (`YYYY-MM-DD`), or null when it stores none: no pill. */
    val sinceDayKey: String? = null,
)

/**
 * The hub's people lines (parity A70), as iOS `OrganisationSettingsHubView`:
 *
 * - the owner: the organisation's creator, else the Super Admin (`isOrganizationSuperAdmin`, asked for the creator
 *   first), named as everywhere else;
 * - the role counts: the lists Manage users shows ([PeopleData.rosterLists]: `rosterListFor`, `rosterSegment`), so the
 *   figures match the page the row opens;
 * - since when: the document's `createdAt` (`documentInstantMs`) as an organisation day.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganisationHubData(
    private val engine: RulebookEngine,
    organizationDocument: Flow<Live>,
    users: Flow<Live>,
    rosterLists: Flow<PeopleState>,
    private val session: Session,
) {
    val people: Flow<OrganisationHubPeople> = combine(organizationDocument, users, rosterLists) { doc, roster, lists -> Triple(doc, roster, lists) }
        .mapLatest { (doc, roster, lists) ->
            val organization = (doc as? Live.Rows)?.items?.firstOrNull()
            OrganisationHubPeople(
                owner = owner(organization, roster),
                roles = roles(lists),
                sinceDayKey = organization?.let { since(it) },
            )
        }
        .distinctUntilChanged()

    private suspend fun owner(organization: JsonObject?, roster: Live): AccountLoad<OwnerLine?> {
        if (roster !is Live.Rows) return AccountLoad.RulesUnavailable
        if (organization == null) return AccountLoad.Loading
        val creator = organization.text("creatorUserId")?.trim()?.ifEmpty { null }
        // The creator first, then whoever is flagged: iOS shows the creator whenever they are on the roster.
        for (person in roster.items.sortedByDescending { creator != null && it.text("id") == creator }) {
            val id = person.text("id") ?: continue
            val flagged = (person["isSuperAdmin"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true
            if (id != creator && !flagged) continue
            val isOwner = engine.isOrganizationSuperAdmin(id, flagged, person.text("organizationId"), session.organizationId, creator)
                ?: return AccountLoad.RulesUnavailable
            if (isOwner) return AccountLoad.Ready(OwnerLine(person.text("displayName")?.trim()?.ifEmpty { null } ?: person.text("email").orEmpty(), isYou = id == session.uid))
        }
        return AccountLoad.Ready(null)
    }

    private fun roles(state: PeopleState): AccountLoad<RoleCounts> = when (state) {
        is PeopleState.Ready -> {
            fun count(kind: String) = state.lists[kind].orEmpty().count { it.segment != INACTIVE }
            AccountLoad.Ready(RoleCounts(count("admins"), count("managers"), count("operatives")))
        }
        PeopleState.RulesUnavailable -> AccountLoad.RulesUnavailable
        else -> AccountLoad.Loading
    }

    private suspend fun since(organization: JsonObject): String? {
        val ms = engine.documentInstantMs(organization["createdAt"] ?: JsonNull)?.value ?: return null
        return engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(ms), session.timeZone)
    }

    private companion object {
        /** `rosterSegment`'s deactivated people. */
        const val INACTIVE = "inactive"
    }
}
