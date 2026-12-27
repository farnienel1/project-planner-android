package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.runningFold
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewPeoplePay
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.parsePayProfiles
import us.projectplanner.android.rulebook.payProfileReadPlan
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/** The roster's pay profiles: `privatePay` off, loading, not to be had, or `parsePayProfileDocument` answers by `subjectId`. */
sealed interface RosterPayProfiles {
    /** `privatePay` is off: the pay is on the users documents. */
    data object Off : RosterPayProfiles

    /** `privatePay` itself is still being read, so it may be on or off. Only where `unreadSwitchIsOff` is false. */
    data object SwitchLoading : RosterPayProfiles
    data object Loading : RosterPayProfiles

    /** The engine had no answer. */
    data object RulesUnavailable : RosterPayProfiles

    /**
     * Only the phone's cache, or a failed read, could give them: never read as "no profile", and nothing is priced or
     * signed from it. [cached]: the profiles the phone holds, for a page that only shows (iOS `answeredFromCache`).
     * [phoneOnly]: the server gave no answer at all (the phone is offline), rather than an error or a refusal.
     */
    data class Unavailable(val offline: Boolean, val cached: Map<String, JsonObject> = emptyMap(), val phoneOnly: Boolean = false) : RosterPayProfiles

    /**
     * [answered] null: every profile of the company was read, so somebody who is not in [bySubject] has none. Else this viewer
     * may see only some people's pay and each was asked for alone: these are the ids the server answered for. Nobody else's pay
     * is known, whether it was refused, did not arrive or was never asked for, and none of that is "no profile".
     * [kept] null: this company keeps everybody's pay on its own profiles (`privatePay` is on). Else the switch is off and these
     * are the only people whose pay it keeps there, the ones whose own company is another one (`payKeptInCompanyProfile`):
     * everybody else's is on their users document ([offFor]). [waiting]: the server may still answer for some of them.
     * [planned]: of those, the ids this viewer's plan names. Nobody else's pay is theirs to ask for (RULEBOOK §8).
     */
    data class Read(
        val bySubject: Map<String, JsonObject>, val answered: Set<String>? = null, val kept: Set<String>? = null, val waiting: Boolean = false,
        val planned: Set<String> = emptySet(),
    ) : RosterPayProfiles
}

/** Whether the pay of the person [id] is on their users document, as this company keeps none for them on a pay profile. */
internal fun RosterPayProfiles.offFor(id: String?): Boolean =
    this == RosterPayProfiles.Off || this is RosterPayProfiles.Read && kept != null && id !in kept

/**
 * The private-pay overlay of the whole roster (iOS `UserStore.schedulePrivatePayOverlay` /
 * `FirebaseBackend.overlayRosterPayIfPrivateResult`): `securitySwitchOn(config, org, "privatePay")`, then, while on, the
 * pay profiles `payProfileReadPlan` names, read with `parsePayProfiles`. One reader for the Payrun Snapshot (A36) and the
 * Manage Users pay-rate notice (A55). A cache-only or failed config read waits [waitMs] for the server, then reads as off
 * (as [PeopleData]). Profiles that only the phone's cache or a failed read can give are [RosterPayProfiles.Unavailable]
 * (iOS reports them and keeps the rows waiting); they are never read as "no profile". Writes nothing.
 *
 * @param platformConfig `platformConfig/app` with where it came from, for the `privatePay` switch.
 * @param unreadSwitchIsOff false: a switch nobody could read is [RosterPayProfiles.Unavailable], never "off" (web
 *   `ownPayState`: `failed`; iOS `SecuritySwitchContext.hasRead`), for a page that decides on somebody's pay type.
 * @param visitorsToo also with `privatePay` off, read the pay this company keeps for people whose own company is another one
 *   ([RosterPayProfiles.Read.kept]; RULEBOOK §8, 1.189.0). False: a caller that does not take [offFor] into account yet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RosterPayOverlay(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val waitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
    private val unreadSwitchIsOff: Boolean = true,
    private val visitorsToo: Boolean = false,
) {
    private val orgId = session.organizationId

    /** The company the viewer's own account names. */
    private val home = homeOrganizationOf(session.userDocument)
    private val builder = PayrunSnapshotBuilder(engine, session.timeZone)

    private fun waited(): Flow<Boolean> = flow { emit(false); delay(waitMs); emit(true) }

    /**
     * The profiles for [users] (parsed `users` rows) of the open organisation ([organization], its document, `{}` when
     * none), live. [only]: the ids of the people whose pay is wanted, so a viewer who may not see everybody's asks for no more
     * than theirs; null: everybody `payProfileReadPlan` names.
     */
    fun profiles(users: List<JsonObject>, organization: JsonObject, only: Set<String>? = null): Flow<RosterPayProfiles> {
        val switch: Flow<Any?> = combine(
            platformConfig.runningFold<PlatformConfigSnapshot, ConfigRead>(ConfigRead.Unread(failed = false)) { held, snap ->
                when {
                    !snap.failed && (snap.config != null || !snap.fromCache) -> ConfigRead.Read(snap.config)
                    held is ConfigRead.Read -> held
                    else -> ConfigRead.Unread(snap.failed)
                }
            },
            waited(),
        ) { read, waited ->
            when {
                read is ConfigRead.Read -> read
                waited -> if (unreadSwitchIsOff) ConfigRead.Read(null) else RosterPayProfiles.Unavailable(offline = true, phoneOnly = !(read as ConfigRead.Unread).failed)
                else -> Unknown
            }
        }.distinctUntilChanged()
            .mapLatest { read -> if (read is ConfigRead.Read) engine.securitySwitchOn(read.config, orgId, "privatePay") else read }
            .distinctUntilChanged()
        return switch.flatMapLatest { on ->
            when (on) {
                Unknown -> flowOf(if (unreadSwitchIsOff) RosterPayProfiles.Loading else RosterPayProfiles.SwitchLoading)
                is RosterPayProfiles.Unavailable -> flowOf(on)
                null -> flowOf(RosterPayProfiles.RulesUnavailable)
                false -> if (visitorsToo) readVisitors(users, organization, only) else flowOf(RosterPayProfiles.Off)
                else -> flow { emit(RosterPayProfiles.Loading); emitAll(readProfiles(users, organization, only)) }
            }
        }.distinctUntilChanged()
    }

    private sealed interface ConfigRead {
        data class Unread(val failed: Boolean) : ConfigRead
        data class Read(val config: JsonObject?) : ConfigRead
    }

    private data object Unknown

    /** The profiles collection, and the ids the viewer's plan names there: null for the whole collection. */
    private class ProfilePlan(val collection: String, val ids: List<String>?)

    /**
     * `payProfileReadPlan` of the viewer for [only] of [users] (null: everybody), with this company's line managers on the rows. Null: no answer.
     *
     * The plan is not told which company is open, so for a viewer whose own company is another one it would also name the operatives an
     * Operatives manager sees at home. `canViewPersonPay` is told, and leaves them out here (1.198.0): the server refuses those
     * profiles, and their pay would read as not loaded.
     */
    private suspend fun plan(users: List<JsonObject>, organization: JsonObject, only: Set<String>?): ProfilePlan? {
        val creator = organization.text("creatorUserId")
        // The users reader takes the organisation's leave defaults, as iOS (known issue #119).
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(organization)
        val people = builder.people(users, null, orgId, creator, leaveDefaults) ?: return null
        val viewer = people.firstOrNull { it.text("id") == session.uid }
            ?: builder.people(listOf(session.user), null, orgId, creator, leaveDefaults)?.singleOrNull()
            ?: return null
        val wanted = if (only == null) people else people.filter { it.text("id") in only }
        var plan = engine.payProfileReadPlan(viewer, wanted, people) ?: return null
        if (plan.text("kind") == "documents" && wanted.isNotEmpty() && (engine.ownCompanyIsAnother(orgId, home) ?: return null)) {
            val shown = engine.canViewPeoplePay(viewer, wanted, people, "timesheetReview", orgId, home) ?: return null
            if (false in shown) plan = engine.payProfileReadPlan(viewer, wanted.filterIndexed { i, _ -> shown[i] }, people) ?: return null
        }
        val collection = engine.textConstant("PAY_PROFILES_COLLECTION") ?: return null
        return when (plan.text("kind")) {
            "all" -> ProfilePlan(collection, null)
            "documents" -> ProfilePlan(collection, (plan["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().filter { it.isNotEmpty() && '/' !in it })
            else -> null
        }
    }

    /**
     * `privatePay` is off, so everybody's pay is on their users document, but for the people whose own company is another one
     * (`payKeptInCompanyProfile`): what this company pays them is on its own profiles. Only theirs are read, one document
     * each, the ones the viewer's plan names; nobody else waits for them. Nobody like that: [RosterPayProfiles.Off].
     */
    private suspend fun readVisitors(users: List<JsonObject>, organization: JsonObject, only: Set<String>?): Flow<RosterPayProfiles> {
        // The person signed in as well, also when the list of people has not got them.
        val everybody = if (users.any { it.text("id") == session.uid }) users else users + session.user
        val asked = if (only == null) everybody else everybody.filter { it.text("id") in only }
        val kept = engine.payKeptHere(orgId, asked, privatePay = false) { ownCompanyOf(session, it) } ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        if (kept.isEmpty()) return flowOf(RosterPayProfiles.Off)
        val plan = plan(users, organization, kept) ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val ids = plan.ids?.filter { it in kept } ?: kept.filter { it.isNotEmpty() && '/' !in it }
        if (ids.isEmpty()) return flowOf(RosterPayProfiles.Read(emptyMap(), answered = emptySet(), kept = kept))
        return flow {
            emit(RosterPayProfiles.Read(emptyMap(), answered = emptySet(), kept = kept, waiting = true, planned = ids.toSet()))
            emitAll(combine(listener.listen(orgId, listOf(PlannedQuery.Documents(plan.collection, ids))).distinctUntilChanged(), waited()) { rows, waited ->
                val answered = ids.filterIndexedTo(LinkedHashSet()) { i, _ -> rows.source(i) == SourceAnswer.Server }
                val found = engine.parsePayProfiles(rows.documents.filter { it.id in answered }) ?: return@combine RosterPayProfiles.RulesUnavailable
                val waiting = !waited && ids.indices.any { rows.source(it) == SourceAnswer.Waiting }
                RosterPayProfiles.Read(found.associateBy { it.text("subjectId").orEmpty() }, answered, kept, waiting, planned = ids.toSet())
            })
        }
    }

    private suspend fun readProfiles(users: List<JsonObject>, organization: JsonObject, only: Set<String>?): Flow<RosterPayProfiles> {
        val plan = plan(users, organization, only) ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val collection = plan.collection
        // One document each, in the order [PlannedRows.sources] answers for them; null: the whole collection.
        val ids = plan.ids
        val rows: Flow<PlannedRows> = when {
            ids == null -> listener.listen(orgId, listOf(PlannedQuery.All(collection)))
            ids.isEmpty() -> flowOf(PlannedRows(emptyList(), false, 0))
            else -> listener.listen(orgId, listOf(PlannedQuery.Documents(collection, ids)))
        }
        return combine(rows.distinctUntilChanged(), waited()) { r, waited -> r to waited }.map { (r, waited) ->
            suspend fun parsed() = engine.parsePayProfiles(r.documents)?.associateBy { it.text("subjectId").orEmpty() }
            when {
                r.failedSources > 0 -> RosterPayProfiles.Unavailable(offline = true)
                !r.fromCache -> parsed()?.let { found ->
                    RosterPayProfiles.Read(found, answered = ids?.filterIndexed { i, _ -> r.source(i) == SourceAnswer.Server }?.toSet())
                } ?: RosterPayProfiles.RulesUnavailable
                !waited -> RosterPayProfiles.Loading
                else -> parsed()?.let { RosterPayProfiles.Unavailable(offline = true, cached = it, phoneOnly = true) } ?: RosterPayProfiles.RulesUnavailable
            }
        }.distinctUntilChanged()
    }
}
