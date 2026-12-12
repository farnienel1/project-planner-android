package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.parsePayProfiles
import us.projectplanner.android.rulebook.payProfileReadPlan
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/** The roster's pay profiles: `privatePay` off, loading, not to be had, or `parsePayProfileDocument` answers by `subjectId`. */
sealed interface RosterPayProfiles {
    /** `privatePay` is off: the pay is on the users documents. */
    data object Off : RosterPayProfiles
    data object Loading : RosterPayProfiles

    /** The engine had no answer. */
    data object RulesUnavailable : RosterPayProfiles

    /** Only the phone's cache, or a failed read, could give them: never read as "no profile". */
    data class Unavailable(val offline: Boolean) : RosterPayProfiles
    data class Read(val bySubject: Map<String, JsonObject>) : RosterPayProfiles
}

/**
 * The private-pay overlay of the whole roster (iOS `UserStore.schedulePrivatePayOverlay` /
 * `FirebaseBackend.overlayRosterPayIfPrivateResult`): `securitySwitchOn(config, org, "privatePay")`, then, while on, the
 * pay profiles `payProfileReadPlan` names, read with `parsePayProfiles`. One reader for the Payrun Snapshot (A36) and the
 * Manage Users pay-rate notice (A55). A cache-only or failed config read waits [waitMs] for the server, then reads as off
 * (as [PeopleData]). Profiles that only the phone's cache or a failed read can give are [RosterPayProfiles.Unavailable]
 * (iOS reports them and keeps the rows waiting); they are never read as "no profile". Writes nothing.
 *
 * @param platformConfig `platformConfig/app` with where it came from, for the `privatePay` switch.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RosterPayOverlay(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val waitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
) {
    private val orgId = session.organizationId
    private val builder = PayrunSnapshotBuilder(engine, session.timeZone)

    private fun waited(): Flow<Boolean> = flow { emit(false); delay(waitMs); emit(true) }

    /**
     * The profiles for [users] (parsed `users` rows) of the open organisation ([organization], its document, `{}` when
     * none), live.
     */
    fun profiles(users: List<JsonObject>, organization: JsonObject): Flow<RosterPayProfiles> {
        val switch: Flow<Any?> = combine(
            platformConfig
                .map<PlatformConfigSnapshot, ConfigRead?> { snap -> if (snap.failed || (snap.config == null && snap.fromCache)) null else ConfigRead.Read(snap.config) }
                .filterNotNull()
                .onStart { emit(ConfigRead.Unread) },
            waited(),
        ) { read, waited ->
            when {
                read is ConfigRead.Read -> read.config to true
                waited -> null to true
                else -> null to false
            }
        }.distinctUntilChanged()
            .mapLatest { (config, known) -> if (!known) Unknown else engine.securitySwitchOn(config, orgId, "privatePay") }
            .distinctUntilChanged()
        return switch.flatMapLatest { on ->
            when (on) {
                Unknown -> flowOf(RosterPayProfiles.Loading)
                null -> flowOf(RosterPayProfiles.RulesUnavailable)
                false -> flowOf(RosterPayProfiles.Off)
                else -> flow { emitAll(readProfiles(users, organization)) }
            }
        }.distinctUntilChanged()
    }

    private sealed interface ConfigRead {
        data object Unread : ConfigRead
        data class Read(val config: JsonObject?) : ConfigRead
    }

    private data object Unknown

    private suspend fun readProfiles(users: List<JsonObject>, organization: JsonObject): Flow<RosterPayProfiles> {
        val creator = organization.text("creatorUserId")
        // The users reader takes the organisation's leave defaults, as iOS (known issue #119).
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(organization)
        val people = builder.people(users, null, orgId, creator, leaveDefaults) ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val viewer = people.firstOrNull { it.text("id") == session.uid }
            ?: builder.people(listOf(session.user), null, orgId, creator, leaveDefaults)?.singleOrNull()
            ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val plan = engine.payProfileReadPlan(viewer, people, people) ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val collection = engine.textConstant("PAY_PROFILES_COLLECTION") ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val rows: Flow<PlannedRows> = when (plan.text("kind")) {
            "all" -> listener.listen(orgId, listOf(PlannedQuery.All(collection)))
            "documents" -> {
                val ids = (plan["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
                if (ids.isEmpty()) flowOf(PlannedRows(emptyList(), false, 0))
                else listener.listen(orgId, listOf(PlannedQuery.Documents(collection, ids)))
            }
            else -> return flowOf(RosterPayProfiles.RulesUnavailable)
        }
        return combine(rows.distinctUntilChanged(), waited()) { r, waited -> r to waited }.map { (r, waited) ->
            when {
                r.failedSources > 0 -> RosterPayProfiles.Unavailable(offline = true)
                r.fromCache -> if (waited) RosterPayProfiles.Unavailable(offline = true) else RosterPayProfiles.Loading
                else -> {
                    val parsed = engine.parsePayProfiles(r.documents) ?: return@map RosterPayProfiles.RulesUnavailable
                    RosterPayProfiles.Read(parsed.associateBy { it.text("subjectId").orEmpty() })
                }
            }
        }.distinctUntilChanged()
    }
}
