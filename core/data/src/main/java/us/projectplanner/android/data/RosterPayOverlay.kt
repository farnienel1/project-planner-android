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
     */
    data class Read(val bySubject: Map<String, JsonObject>, val answered: Set<String>? = null) : RosterPayProfiles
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
 * @param unreadSwitchIsOff false: a switch nobody could read is [RosterPayProfiles.Unavailable], never "off" (web
 *   `ownPayState`: `failed`; iOS `SecuritySwitchContext.hasRead`), for a page that decides on somebody's pay type.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RosterPayOverlay(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val waitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
    private val unreadSwitchIsOff: Boolean = true,
) {
    private val orgId = session.organizationId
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
                false -> flowOf(RosterPayProfiles.Off)
                else -> flow { emit(RosterPayProfiles.Loading); emitAll(readProfiles(users, organization, only)) }
            }
        }.distinctUntilChanged()
    }

    private sealed interface ConfigRead {
        data class Unread(val failed: Boolean) : ConfigRead
        data class Read(val config: JsonObject?) : ConfigRead
    }

    private data object Unknown

    private suspend fun readProfiles(users: List<JsonObject>, organization: JsonObject, only: Set<String>?): Flow<RosterPayProfiles> {
        val creator = organization.text("creatorUserId")
        // The users reader takes the organisation's leave defaults, as iOS (known issue #119).
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(organization)
        val people = builder.people(users, null, orgId, creator, leaveDefaults) ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val viewer = people.firstOrNull { it.text("id") == session.uid }
            ?: builder.people(listOf(session.user), null, orgId, creator, leaveDefaults)?.singleOrNull()
            ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val plan = engine.payProfileReadPlan(viewer, if (only == null) people else people.filter { it.text("id") in only }, people) ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        val collection = engine.textConstant("PAY_PROFILES_COLLECTION") ?: return flowOf(RosterPayProfiles.RulesUnavailable)
        // One document each, in the order [PlannedRows.sources] answers for them; null: the whole collection.
        val ids = when (plan.text("kind")) {
            "all" -> null
            "documents" -> (plan["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().filter { it.isNotEmpty() && '/' !in it }
            else -> return flowOf(RosterPayProfiles.RulesUnavailable)
        }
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
