package us.projectplanner.android.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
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
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.ReplaceQuestions
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.OwnLeave
import us.projectplanner.android.data.ViewerState
import us.projectplanner.android.data.NagerDateSource
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlatformConfigSnapshot
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionKeyed
import us.projectplanner.android.data.SiteAuditSender
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.LastSynced
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.offline.SessionListsReplayReads
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.ui.nav.OpenPages
import us.projectplanner.android.ui.settings.accountData
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.platformConfigAppPath
import javax.inject.Inject

/**
 * The open organisation's live data for the whole session: one [OrganizationData] (one set of listeners) that Home,
 * Daily Overview, Projects, Small works and the task pages share. It lives in the session's view-model store (`SessionViewModelScope`),
 * so it ends with the session. iOS: the shared stores (`ProjectStore`, `BookingStore`, …).
 *
 * While it lives it is also what the offline replay reads of the open session ([ReplaySessionContext]: iOS's replay
 * reads `JobAccessContext` and `UserStore` the same way).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SessionDataViewModel @Inject constructor(
    @param:ForPages val engine: RulebookEngine,
    val listener: PlannedListener,
    private val config: PlatformConfigRepository,
    nagerDate: NagerDateSource,
    private val parityServer: DataParityServer,
    private val parityLog: DataParityLogStore,
    private val connectivity: Connectivity,
    private val replayContext: ReplaySessionContext,
    private val siteAudits: SiteAuditSender,
    private val lastSynced: LastSynced,
    /** What was not saved and has no page left to say it ("Change not saved", over the app). */
    val lateRefusals: LateRefusals,
    private val replaceQuestions: ReplaceQuestions,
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

    /** The pages open now: which forms read, and which lists start again ([OpenPages]). */
    val openPages = OpenPages(afterwards = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))

    private val requests = MutableStateFlow<Map<String, List<String>>>(emptyMap())

    /** The open session's reads for the offline replay ([ReplaySessionContext]); closed when the session changes or ends. */
    private var replayReads: SessionListsReplayReads? = null

    private val organizations = SessionKeyed { session ->
        // Every screen's needed days together: the bookings download covers them all (`bookingLoadStart`).
        val neededDays = requests.map { all -> all.values.flatten().distinct().sorted() }.distinctUntilChanged()
        val org = OrganizationData(
            engine, listener, session, platformConfig, neededDays, viewModelScope,
            onBookingsFromServer = { lastSynced.mark(session.organizationId) },
            readsOn = Dispatchers.Default,
        )
        replayReads?.let(replayContext::closed)
        val reads = SessionListsReplayReads(
            session = session,
            viewer = org.viewer,
            jobs = org.jobs,
            managers = org.managers,
            profile = { accountData(session, this, config, viewModelScope).profile },
            // Whole, or a notice sent as the app opens could miss a visiting member (known issue #594).
            users = org.wholeRoster,
            // The "Booking cancelled" notice names the booker and the people from the Operatives list (RULEBOOK §13).
            operatives = org.operatives,
            // A queued leave request is checked again against the person's own leave before it is sent (S3), with
            // the server's rows: the cached ones from before the phone came back online can miss leave added since.
            ownLeave = {
                val viewer = org.viewer.first { it !is ViewerState.Loading } as? ViewerState.Ready
                val operatives = org.operatives.first { !(it is Live.Rows && it.fromCache) } as? Live.Rows
                val leave = org.leave.first { it != null && !(it is Live.Rows && it.fromCache) } as? Live.Rows
                if (viewer == null || operatives == null || leave == null) null
                else OwnLeave.records(engine, session, viewer.viewer, operatives.items, leave.items)
            },
        )
        replayContext.opened(reads)
        lateRefusals.opened(session.organizationId)
        // Asked in the session before this one: nothing is replaced there any more.
        replaceQuestions.giveUp()
        replayReads = reads
        // A site audit submitted here before and not sent goes now (RULEBOOK §29).
        siteAudits.sendWaiting(session)
        org
    }

    override fun onCleared() {
        replayReads?.let(replayContext::closed)
        replayReads = null
        replaceQuestions.giveUp()
        super.onCleared()
    }

    /**
     * The session's data, made on first use: one set of listeners (the tasks listener included, known issue #18) for
     * every screen of this person in this organisation; another person or organisation gets a new one.
     */
    fun organization(session: Session): OrganizationData = organizations.get(session)

    private val dataChecks = SessionKeyed { session ->
        val org = organization(session)
        DataParityMonitor(
            engine, org.parity, parityServer, parityLog, connectivity.isOnline, session.organizationId, viewModelScope,
            holdLists = org.parityHolds,
        )
    }

    /**
     * The session's data check (RULEBOOK §27, parity A25) over [organization]'s listeners, made on first use. It runs in
     * this view model's scope, so it ends with the session (a switch never reloads another company's listener). While a
     * check runs it holds the organisation's lists ([OrganizationData.parityHolds]), so it compares even with a page open.
     */
    fun dataCheck(session: Session): DataParityMonitor = dataChecks.get(session)

    /** The phone's connection ([Connectivity.isOnline]), for the Home Warnings chip's wait for the server. */
    val isOnline: Flow<Boolean> get() = connectivity.isOnline

    /** The organisation days [owner] shows; replaces that screen's earlier ones. */
    fun need(owner: String, dayKeys: List<String>) {
        requests.update { it + (owner to dayKeys) }
    }
}
