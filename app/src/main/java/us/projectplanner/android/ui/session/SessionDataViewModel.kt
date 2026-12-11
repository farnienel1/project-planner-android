package us.projectplanner.android.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BankHolidays
import us.projectplanner.android.data.DataParityLogStore
import us.projectplanner.android.data.DataParityMonitor
import us.projectplanner.android.data.DataParityServer
import us.projectplanner.android.data.NagerDateSource
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlatformConfigSnapshot
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.offline.SessionListsReplayReads
import us.projectplanner.android.ui.settings.accountData
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.platformConfigAppPath
import javax.inject.Inject

/**
 * The open organisation's live data for the whole session: one [OrganizationData] (one set of listeners) that Home,
 * Daily Overview, Projects and Small works share. It lives in the session's view-model store (`SessionViewModelScope`),
 * so it ends with the session. iOS: the shared stores (`ProjectStore`, `BookingStore`, …).
 *
 * While it lives it is also what the offline replay reads of the open session ([ReplaySessionContext]: iOS's replay
 * reads `JobAccessContext` and `UserStore` the same way), and the schedules show the queue's booking changes over the
 * server copies ([OrganizationData.scheduleBookings]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SessionDataViewModel @Inject constructor(
    val engine: RulebookEngine,
    val listener: PlannedListener,
    private val config: PlatformConfigRepository,
    nagerDate: NagerDateSource,
    private val parityServer: DataParityServer,
    private val parityLog: DataParityLogStore,
    private val connectivity: Connectivity,
    private val outbox: OutboxStore,
    private val replayContext: ReplaySessionContext,
) : ViewModel() {
    /** The organisation region's bank holidays (Nager.Date through the rulebook's region filter). */
    val bankHolidays = BankHolidays(engine, nagerDate)

    /** `platformConfig/app` at the rulebook's path (`PLATFORM_CONFIG_APP_PATH`), for the security switches. */
    val platformConfig: Flow<JsonObject?> = flow { emit(engine.platformConfigAppPath()) }
        .flatMapLatest { path -> if (path.isNullOrBlank()) flowOf(null) else config.config(path) }

    /**
     * The same document with where each answer came from ([PlatformConfigRepository.configSnapshots]): a cache-only
     * "no document" is not the server's answer (Annual leave's
     * `privatePay`: unknown, never "off", until the server answers).
     */
    val platformConfigSnapshots: Flow<PlatformConfigSnapshot> = flow { emit(engine.platformConfigAppPath()) }
        .flatMapLatest { path -> if (path.isNullOrBlank()) flowOf(PlatformConfigSnapshot(null, fromCache = false, failed = false)) else config.configSnapshots(path) }

    private val requests = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private var opened: Pair<String, OrganizationData>? = null

    /** The session's data, made on first use. */
    fun organization(session: Session): OrganizationData {
        val key = "${session.uid}/${session.organizationId}"
        opened?.takeIf { it.first == key }?.let { return it.second }
        // Every screen's needed days together: the bookings download covers them all (`bookingLoadStart`).
        val neededDays = requests.map { all -> all.values.flatten().distinct().sorted() }.distinctUntilChanged()
        val org = OrganizationData(engine, listener, session, platformConfig, neededDays, viewModelScope, queued = outbox.entries)
        opened = key to org
        replayReads?.let(replayContext::closed)
        val reads = SessionListsReplayReads(
            session = session,
            viewer = org.viewer,
            jobs = org.jobs,
            managers = org.managers,
            profile = { accountData(session, this, config, viewModelScope).profile },
        )
        replayContext.opened(reads)
        replayReads = reads
        return org
    }

    private var replayReads: SessionListsReplayReads? = null

    override fun onCleared() {
        replayReads?.let(replayContext::closed)
        replayReads = null
        super.onCleared()
    }

    private var dataCheck: Pair<String, DataParityMonitor>? = null

    /**
     * The session's data check (RULEBOOK §27, parity A25) over [organization]'s listeners, made on first use. It runs in
     * this view model's scope, so it ends with the session (a switch never reloads another company's listener). While a
     * check runs it holds the organisation's lists ([OrganizationData.parityHolds]), so it compares even with a page open.
     */
    fun dataCheck(session: Session): DataParityMonitor {
        val key = "${session.uid}/${session.organizationId}"
        dataCheck?.takeIf { it.first == key }?.let { return it.second }
        val org = organization(session)
        val monitor = DataParityMonitor(
            engine, org.parity, parityServer, parityLog, connectivity.isOnline, session.organizationId, viewModelScope,
            holdLists = org.parityHolds,
        )
        dataCheck = key to monitor
        return monitor
    }

    /** The organisation days [owner] shows; replaces that screen's earlier ones. */
    fun need(owner: String, dayKeys: List<String>) {
        requests.update { it + (owner to dayKeys) }
    }
}
