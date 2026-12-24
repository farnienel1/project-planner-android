package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.rosterAnchors
import us.projectplanner.android.rulebook.text

/** Who the organisation's document anchors to its roster: its `members` and its creator, as stored. */
private data class RosterOrganization(val members: JsonObject?, val creatorUserId: String?)

/** [listed] with the anchored people it does not hold ([wanted]; null: the rulebook gave no answer). */
private class RosterStep(val listed: PlannedRows, val organization: RosterOrganization?, val wanted: List<String>?)

/**
 * The company's whole roster, live: the people whose users document names it ([PlannedListener.listenUsers], or [listed]
 * when the caller already has that flow) and everyone RULEBOOK §1 "Anchored people" keeps on it (its `members` and its
 * creator) whose document names another company, because they opened the other one last. Who is missing is
 * `rosterMembersForOrganization`; each is listened to by id ([PlannedListener.listenPeople]) and given this company's level
 * ([atLevelHere]), as web (`siteAuditStore.ts`) and iPhone (`Rulebook+OrgRoster.swift`).
 *
 * - One the server refuses (an admin away from their own home company) or whose document is gone is left out, as on web.
 * - Until each of them has answered the rows say `fromCache`, so nothing is worked out for good on a short list.
 * - The organisation's document not here yet, refused or failed: the listed people, and the last members known.
 * - No answer from the rulebook: the listed people, with one more failed source, so the page says it may be out of date.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun PlannedListener.listenRoster(
    engine: RulebookEngine,
    session: Session,
    listed: Flow<PlannedRows> = listenUsers(session.organizationId),
): Flow<PlannedRows> = flow {
    val organizationId = session.organizationId
    val organization: Flow<RosterOrganization?> = listenOrganization(organizationId)
        .mapNotNull { rows -> rows.documents.firstOrNull()?.data }
        .map<JsonObject, RosterOrganization?> { RosterOrganization(it["members"] as? JsonObject, it.text("creatorUserId")) }
        .onStart { emit(null) }
        .distinctUntilChanged()

    val wanted = MutableStateFlow(emptyList<String>())
    val anchored: Flow<Pair<List<String>, PlannedRows>> = wanted.flatMapLatest { ids ->
        if (ids.isEmpty()) flowOf(ids to PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        else listenPeople(ids).onStart { emit(PlannedRows(emptyList(), fromCache = true, failedSources = 0)) }.map { ids to it }
    }
    val steps = combine(listed, organization) { rows, org -> rows to org }
        .mapLatest { (rows, org) ->
            // A document with neither a `members` map nor a creator anchors nobody: the rule is not asked.
            val ids = if (org == null || (org.members.isNullOrEmpty() && org.creatorUserId == null)) emptyList() else {
                val people = rows.documents.map { rosterFields(JsonObject(it.data + ("id" to JsonPrimitive(it.id)))) }
                engine.rosterAnchors(organizationId, people, org.members, org.creatorUserId, session.uid, emptyList())?.unreadIds
            }
            RosterStep(rows, org, ids)
        }
        .onEach { step -> wanted.value = step.wanted.orEmpty() }

    emitAll(
        combine(steps, anchored) { step, (ids, found) ->
            val rows = step.listed
            when {
                step.wanted == null -> rows.copy(failedSources = rows.failedSources + 1)
                // The people just asked for: their own rows follow.
                step.wanted != ids -> null
                ids.isEmpty() -> rows
                else -> {
                    val people = found.documents.map { engine.atLevelHere(organizationId, it, step.organization?.members?.text(it.id), step.organization?.creatorUserId) }
                    PlannedRows(
                        documents = rows.documents + people.filterNotNull(),
                        fromCache = rows.fromCache || found.fromCache,
                        failedSources = rows.failedSources + found.failedSources + if (null in people) 1 else 0,
                        pendingWrites = rows.pendingWrites,
                        serverAnswered = rows.serverAnswered && found.serverAnswered,
                    )
                }
            }
        }.filterNotNull().distinctUntilChanged(),
    )
}
