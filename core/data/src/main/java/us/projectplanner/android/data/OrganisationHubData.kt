package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.documentInstantMs
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.listedRosterUsers
import us.projectplanner.android.rulebook.organisationRoleCountsText
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text

/** The "Owner & Super Admin" line on the Organisation settings header (iOS `ownerLine`). */
data class OwnerLine(val name: String, val isYou: Boolean)

/** What the Organisation settings hub shows besides [OrganisationSettings] (parity A70). */
data class OrganisationHubPeople(
    /** Loading: no line yet. Ready with null: nobody on the roster is the owner (iOS "—"). */
    val owner: AccountLoad<OwnerLine?> = AccountLoad.Loading,
    /** The organisation's day its document was created (`YYYY-MM-DD`), or null when it stores none: no pill. */
    val sinceDayKey: String? = null,
    /** Under "Roles & permissions" ("2 admins · 3 managers · 14 ops"). Loading: the people have not been read yet, no line. */
    val roleCounts: AccountLoad<String> = AccountLoad.Loading,
)

/**
 * The hub's people lines (parity A70), as iOS `OrganisationSettingsHubView`:
 *
 * - the owner: the organisation's creator, else the Super Admin (`isOrganizationSuperAdmin`, asked for the creator
 *   first), named as everywhere else;
 * - since when: the document's `createdAt` (`documentInstantMs`) as an organisation day.
 * - how many of each role: `organisationRoleCounts` over the people Manage users lists (`rosterPeople`, then
 *   `listedRosterUsers` with [claimedEmails], as iOS). It comes by itself: the owner never waits for it. Counted only from
 *   a list the server has sent: a failed read or the phone's own copy, which can be empty or part of it, is no figure, and
 *   leaves the one already shown (known issue #871).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganisationHubData(
    private val engine: RulebookEngine,
    organizationDocument: Flow<Live>,
    users: Flow<Live>,
    private val session: Session,
    claimedEmails: Flow<List<String>?>,
    /** Somebody pressed Try again ([PlannedListener.retryAsks]). */
    asked: Flow<Unit>? = null,
) {
    private val roleCounts: Flow<AccountLoad<String>> = combine(users, claimedEmails) { roster, claims -> roster to claims }
        .mapLatest { (roster, claims) -> roleCounts(roster, claims) }
        .filterNotNull()
        .onStart { emit(AccountLoad.Loading) }
        .distinctUntilChanged()

    val people: Flow<OrganisationHubPeople> = combine(organizationDocument, users, roleCounts) { doc, roster, counts -> Triple(doc, roster, counts) }
        .mapLatest { (doc, roster, counts) ->
            val organization = (doc as? Live.Rows)?.items?.firstOrNull()
            OrganisationHubPeople(
                owner = owner(organization, roster),
                sinceDayKey = organization?.let { since(it) },
                roleCounts = counts,
            )
        }
        .startedAgain(asked) { it.owner == AccountLoad.RulesUnavailable || it.roleCounts == AccountLoad.RulesUnavailable }
        .distinctUntilChanged()

    /** Null: the people have not been read from the server. */
    private suspend fun roleCounts(roster: Live, claimedEmails: List<String>?): AccountLoad<String>? {
        val unavailable = AccountLoad.RulesUnavailable
        if (roster !is Live.Rows) return unavailable
        if (!roster.serverAnswered || roster.failedSources > 0) return null
        val people = engine.rosterPeople(roster.items)?.people ?: return unavailable
        val listed = engine.listedRosterUsers(people, claimedEmails) ?: return unavailable
        return AccountLoad.Ready(engine.organisationRoleCountsText(listed) ?: return unavailable)
    }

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

    private suspend fun since(organization: JsonObject): String? {
        val ms = engine.documentInstantMs(organization["createdAt"] ?: JsonNull)?.value ?: return null
        return engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(ms), session.timeZone)
    }
}
