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
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PayrunPeriods
import us.projectplanner.android.rulebook.PayrunSnapshotTexts
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canOpenWeeklyReport
import us.projectplanner.android.rulebook.parsePayProfiles
import us.projectplanner.android.rulebook.payProfileReadPlan
import us.projectplanner.android.rulebook.payrunSnapshotPeriods
import us.projectplanner.android.rulebook.payrunSnapshotTexts
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userTimesheetSubjects

/**
 * The Payrun Snapshot (A36, read only): Weekly report → Payrun. iOS `PayrunSnapshotView`, web
 * `components/weekly-report/PayrunSnapshot.tsx`. Opens only for `canOpenWeeklyReport` (admins). Reads, live:
 * every overtime request, review and report, every claim report, price work and expense item (whole collections, as
 * iOS `loadAllOvertimeRecords` / `loadPayrunSnapshotClaims`), the timesheets (`settings`) of everyone on the roster under
 * their id and former ids (as iOS `loadPayrunSnapshotSheetsWithDrafts`), and, while `privatePay` is on, the pay
 * profiles `payProfileReadPlan` names. Bookings and jobs are this phone's loaded ones (`OrganizationData`), as iOS passes
 * its stores' bookings. Writes nothing.
 *
 * @param platformConfig `platformConfig/app` with where it came from, for the `privatePay` switch (as [PeopleData]).
 * @param waitMs how long a cache-only answer waits for the server before it counts as offline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PayrunSnapshotData(
    private val engine: RulebookEngine,
    private val pay: PayData,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val waitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
) {
    private val zone = session.timeZone
    private val orgId = session.organizationId
    val builder = PayrunSnapshotBuilder(engine, zone)

    private fun waited(): Flow<Boolean> = flow { emit(false); delay(waitMs); emit(true) }

    /** Nothing from the server yet and nothing cached: may only mean "offline", never "none". */
    private fun cacheOnlyEmpty(rows: PlannedRows) = rows.fromCache && rows.documents.isEmpty() && rows.failedSources == 0

    val load: Flow<PayrunSnapshotLoad> = flow {
        when (engine.canOpenWeeklyReport(session.userDocument)) {
            null -> emit(PayrunSnapshotLoad.RulesUnavailable)
            false -> emit(PayrunSnapshotLoad.Locked)
            true -> emitAll(open())
        }
    }.distinctUntilChanged()

    private fun open(): Flow<PayrunSnapshotLoad> = pay.base.flatMapLatest { load ->
        when (load) {
            PayLoad.Loading -> flowOf(PayrunSnapshotLoad.Loading)
            PayLoad.RulesUnavailable -> flowOf(PayrunSnapshotLoad.RulesUnavailable)
            is PayLoad.Ready -> flow { emitAll(withBase(load.value)) }
        }
    }

    /** Pay profiles: off, loading, not to be had, or `parsePayProfileDocument` answers by `subjectId`. */
    private sealed interface Profiles {
        data object Off : Profiles
        data object Loading : Profiles
        data object RulesUnavailable : Profiles
        data class Unavailable(val offline: Boolean) : Profiles
        data class Read(val bySubject: Map<String, JsonObject>) : Profiles
    }

    private suspend fun withBase(b: PayData.Base): Flow<PayrunSnapshotLoad> {
        // The payruns and payment runs come from the organisation's settings: never the defaults of an unread document.
        if (!b.organizationLoaded) return flowOf(PayrunSnapshotLoad.RulesUnavailable)
        val unavailable = flowOf<PayrunSnapshotLoad>(PayrunSnapshotLoad.RulesUnavailable)
        val texts = engine.payrunSnapshotTexts() ?: return unavailable
        val organization = builder.organization(b.organization, b.invoicing)
        val periods = engine.payrunSnapshotPeriods(organization, b.today, zone) ?: return unavailable
        val subjects = engine.userTimesheetSubjects(JsonObject(mapOf("viewer" to b.timesheetViewer, "members" to JsonArray(b.members)))) ?: return unavailable
        val collections = listOf(
            "OVERTIME_REQUESTS_COLLECTION", "OVERTIME_REVIEWS_COLLECTION", "OVERTIME_REPORTS_COLLECTION",
            "PAYE_CLAIM_REPORTS_COLLECTION", "PRICE_WORK_ITEMS_COLLECTION", "EXPENSE_ITEMS_COLLECTION",
        ).map { engine.textConstant(it) ?: return unavailable }
        // Every id a roster person's sheets are filed under (iOS: `users.flatMap { [$0.id] + $0.formerUserIds }`).
        val ids = b.users.flatMap { u ->
            listOfNotNull(u.text("id")) + ((u["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
        }.map(String::trim).filter(String::isNotEmpty).distinct()
        val sheets = if (ids.isEmpty()) flowOf(PlannedRows(emptyList(), false, 0))
        else listener.listen(orgId, ids.chunked(10).map { PlannedQuery.Where("settings", "userId", "in", it) })
        val reads: List<Flow<PlannedRows>> = listOf(sheets) + collections.map { listener.listen(orgId, listOf(PlannedQuery.All(it))) }
        val stored: Flow<List<PlannedRows>> = combine(reads.map { it.distinctUntilChanged() }) { it.toList() }
        val loaded: Flow<List<Any?>> = combine(listOf(stored, profiles(b), org.bookings, org.managerBookings, org.jobs)) { it.toList() }
        return loaded.transformLatest { values ->
            @Suppress("UNCHECKED_CAST")
            val rows = values[0] as List<PlannedRows>
            if (rows.any(::cacheOnlyEmpty)) {
                emit(PayrunSnapshotLoad.Loading)
                delay(waitMs)
                emit(build(b, values, texts, periods, organization, subjects, offline = true))
            } else {
                emit(build(b, values, texts, periods, organization, subjects, offline = rows.any { it.failedSources > 0 }))
            }
        }
    }

    private suspend fun build(
        b: PayData.Base, values: List<Any?>, texts: PayrunSnapshotTexts, periods: PayrunPeriods,
        organization: JsonObject, subjects: List<String>, offline: Boolean,
    ): PayrunSnapshotLoad {
        @Suppress("UNCHECKED_CAST")
        val rows = values[0] as List<PlannedRows>
        val profiles = values[1] as Profiles
        val lists = values.subList(2, 5).map { it as Live? }
        if (profiles is Profiles.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return PayrunSnapshotLoad.RulesUnavailable
        if (profiles is Profiles.Loading || lists.any { it == null }) return PayrunSnapshotLoad.Loading
        if (profiles is Profiles.Unavailable) return PayrunSnapshotLoad.PayUnavailable(profiles.offline || b.offline || offline)
        val (labour, site, jobs) = lists.map { it as Live.Rows }
        val bySubject = (profiles as? Profiles.Read)?.bySubject
        val creator = b.organization.text("creatorUserId")
        // The users reader takes the organisation's leave defaults, as iOS (known issue #119).
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(b.organization)
        val people = builder.people(b.users, bySubject, orgId, creator, leaveDefaults) ?: return PayrunSnapshotLoad.RulesUnavailable
        // The signed-in person as a roster row (iOS `userStore.displayUser`): their roster row, else their own users
        // document read the same way (a viewer the roster does not list yet still gets their links).
        val viewer = people.firstOrNull { it.text("id") == session.uid }
            ?: builder.people(listOf(session.user), bySubject, orgId, creator, leaveDefaults)?.singleOrNull()
            ?: return PayrunSnapshotLoad.RulesUnavailable
        val stored = PayrunSnapshotBuilder.Stored(
            sheets = rows[0].documents,
            overtimeRequests = rows[1].documents,
            overtimeReviews = rows[2].documents,
            overtimeReports = rows[3].documents,
            payeClaimReports = rows[4].documents,
            priceWork = rows[5].documents,
            expenses = rows[6].documents,
        )
        val input = builder.input(organization, people, viewer, subjects, stored, labour.items, site.items, jobs.items, b.operatives, orgId)
            ?: return PayrunSnapshotLoad.RulesUnavailable
        // "Last updated" whenever any read is not the server's answer yet: a failed source, or a snapshot served from
        // the phone's cache (the sheets, the six collections, bookings or jobs), as the other pages' `fromCache`.
        val lists3 = listOf(labour, site, jobs)
        val cached = rows.any { it.fromCache || it.failedSources > 0 } || lists3.any { it.fromCache || it.failedSources > 0 }
        return PayrunSnapshotLoad.Ready(PayrunSnapshot(texts, periods, b.today, input), offline = b.offline || offline || cached)
    }

    /**
     * `securitySwitchOn(config, org, "privatePay")`, then, while on, the pay profiles `payProfileReadPlan` names (iOS
     * `UserStore.schedulePrivatePayOverlay`). A cache-only or failed config read waits [waitMs] for the server, then
     * reads as off (as [PeopleData]). Profiles that only the phone's cache or a failed read can give are not to be had
     * (iOS reports them and keeps the rows waiting); they are never read as "no profile".
     */
    private fun profiles(b: PayData.Base): Flow<Profiles> {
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
                Unknown -> flowOf(Profiles.Loading)
                null -> flowOf(Profiles.RulesUnavailable)
                false -> flowOf(Profiles.Off)
                else -> flow { emitAll(readProfiles(b)) }
            }
        }.distinctUntilChanged()
    }

    private sealed interface ConfigRead {
        data object Unread : ConfigRead
        data class Read(val config: JsonObject?) : ConfigRead
    }

    private data object Unknown

    private suspend fun readProfiles(b: PayData.Base): Flow<Profiles> {
        val creator = b.organization.text("creatorUserId")
        // The users reader takes the organisation's leave defaults, as iOS (known issue #119).
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(b.organization)
        val people = builder.people(b.users, null, orgId, creator, leaveDefaults) ?: return flowOf(Profiles.RulesUnavailable)
        val viewer = people.firstOrNull { it.text("id") == session.uid }
            ?: builder.people(listOf(session.user), null, orgId, creator, leaveDefaults)?.singleOrNull()
            ?: return flowOf(Profiles.RulesUnavailable)
        val plan = engine.payProfileReadPlan(viewer, people, people) ?: return flowOf(Profiles.RulesUnavailable)
        val collection = engine.textConstant("PAY_PROFILES_COLLECTION") ?: return flowOf(Profiles.RulesUnavailable)
        val rows: Flow<PlannedRows> = when (plan.text("kind")) {
            "all" -> listener.listen(orgId, listOf(PlannedQuery.All(collection)))
            "documents" -> {
                val ids = (plan["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
                if (ids.isEmpty()) flowOf(PlannedRows(emptyList(), false, 0))
                else listener.listen(orgId, listOf(PlannedQuery.Documents(collection, ids)))
            }
            else -> return flowOf(Profiles.RulesUnavailable)
        }
        return combine(rows.distinctUntilChanged(), waited()) { r, waited -> r to waited }.map { (r, waited) ->
            when {
                r.failedSources > 0 -> Profiles.Unavailable(offline = true)
                r.fromCache -> if (waited) Profiles.Unavailable(offline = true) else Profiles.Loading
                else -> {
                    val parsed = engine.parsePayProfiles(r.documents) ?: return@map Profiles.RulesUnavailable
                    Profiles.Read(parsed.associateBy { it.text("subjectId").orEmpty() })
                }
            }
        }.distinctUntilChanged()
    }
}
