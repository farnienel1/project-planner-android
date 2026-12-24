package us.projectplanner.android.ui.site

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.projectplanner.android.data.DailyOverviewData
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.JobEditor
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PostcodeLookup
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteMapData
import us.projectplanner.android.data.SiteMapJobDay
import us.projectplanner.android.data.SiteMapPage
import us.projectplanner.android.data.SiteMapUnplacedJob
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.siteMapJobDay
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.overview.overviewDaysToLoad
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.Instant
import javax.inject.Inject

/** Why a pin set from the unplaced list was not saved, worded by the screen. */
sealed interface SiteMapPinError {
    /** The rulebook's words (offline, the job deleted elsewhere). */
    data class Message(val text: String) : SiteMapPinError
    data object RulesUnavailable : SiteMapPinError

    /** The rulebook does not take the place as a pin. */
    data object NotUsable : SiteMapPinError
    data object Failed : SiteMapPinError
}

/** The pin being set by hand for a job the map could not place. */
data class SiteMapPinDraft(val job: SiteMapUnplacedJob, val saving: Boolean = false, val error: SiteMapPinError? = null)

/** What the site map shows. */
data class SiteMapUi(
    val page: PageState<SiteMapPage>,
    /** "Show completed jobs"; off by default. */
    val completed: Boolean = false,
    /** The job whose pin was tapped. */
    val selected: String? = null,
    /** Its figures for the day shown. */
    val jobDay: PageState<SiteMapJobDay> = PageState.Loading,
    val pin: SiteMapPinDraft? = null,
)

/**
 * The site map for a day ([SiteMapData]), starting on the organisation's today (`dayKeyInOrganizationZone`) and moved a
 * day at a time by `addCalendarDayKeys`; the tapped job's figures ([siteMapJobDay]); and a pin set by hand
 * ([JobEditor.setPin]). The day's bookings are asked for through the shared data (`need`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SiteMapViewModel @Inject constructor(
    private val editor: JobEditor,
    private val lookup: PostcodeLookup,
    private val retries: ReadRetries,
) : ViewModel(), StartsAgain {
    private class Source(val engine: RulebookEngine, val org: OrganizationData, val map: SiteMapData, val session: Session, val newOverview: () -> DailyOverviewData)

    private val source = MutableStateFlow<Source?>(null)

    /** Where the tapped job's figures come from; a new one when "Try again" finds them without an answer ([retry]). */
    private val overview = MutableStateFlow<DailyOverviewData?>(null)
    private val day = MutableStateFlow<String?>(null)
    private val noDay = MutableStateFlow(false)
    private val completed = MutableStateFlow(false)
    private val selected = MutableStateFlow<String?>(null)
    private val pin = MutableStateFlow<SiteMapPinDraft?>(null)
    private var shared: SessionDataViewModel? = null
    private val days = Mutex()

    private val page: Flow<SiteState<SiteMapPage>> = combine(source, noDay) { s, failed -> s to failed }
        .flatMapLatest { (s, failed) -> if (failed) flowOf(SiteState.RulesUnavailable) else s?.map?.page ?: flowOf(SiteState.Loading) }

    /** The tapped job's figures: only worked out while a job is chosen (they are the whole Daily Overview's). */
    private val jobDay: Flow<PageState<SiteMapJobDay>> = combine(overview.filterNotNull(), selected, day) { overview, id, key -> Triple(overview, id, key) }
        .distinctUntilChanged()
        .flatMapLatest { (overview, id, key) ->
            val s = source.value
            if (s == null || id == null || key == null) return@flatMapLatest flowOf(PageState.Loading)
            combine(overview.day(key), s.org.jobs, s.org.managers) { state, jobs, managers -> Triple(state, jobs, managers) }
                .mapLatest { (state, jobs, managers) -> figures(s, id, state, jobs, managers) }
                .onStart { emit(PageState.Loading) }
        }

    val ui: StateFlow<SiteMapUi> = combine(page, completed, selected, jobDay.onStart { emit(PageState.Loading) }, pin) { p, done, id, figures, draft ->
        SiteMapUi(p.asPage(), done, id, figures, draft)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteMapUi(PageState.Loading))

    private suspend fun figures(s: Source, id: String, state: DailyOverviewState, jobs: Live?, managers: Live?): PageState<SiteMapJobDay> {
        if (state is DailyOverviewState.RulesUnavailable || jobs is Live.RulesUnavailable || managers is Live.RulesUnavailable) return PageState.RulesUnavailable
        if (state !is DailyOverviewState.Ready || jobs !is Live.Rows || managers !is Live.Rows) return PageState.Loading
        val job = jobs.items.firstOrNull { it.idText() == id } ?: return PageState.Loading
        return s.engine.siteMapJobDay(state, job, managers.items, s.session)?.let { PageState.Ready(it) } ?: PageState.RulesUnavailable
    }

    /** This visit has been taken to today. */
    private var placed = false

    fun open(session: Session, shared: SessionDataViewModel) {
        if (source.value == null) start(session, shared)
        if (placed) return
        placed = true
        goToToday()
    }

    private fun goToToday() {
        val s = source.value ?: return
        viewModelScope.launch {
            days.withLock {
                val today = s.engine.dayKeyInOrganizationZone(Instant.now().toString(), s.session.timeZone)
                noDay.value = today == null
                today?.let { show(it) }
            }
        }
    }

    /**
     * "Try again": what failed is read again, and each question the rulebook had no answer for is put to it again
     * ([ReadRetries]): where the booking download starts (as My Schedule's `retryDownload`), the map's own, the card's
     * figures (worked out from the start; figures that did come, offline say, stay as they are), and which day today is.
     */
    fun retry() {
        retries.ask()
        if (ui.value.jobDay is PageState.RulesUnavailable) source.value?.let { overview.value = it.newOverview() }
        if (noDay.value) goToToday()
    }

    private fun start(session: Session, shared: SessionDataViewModel) {
        this.shared = shared
        val org = shared.organization(session)
        val from = Source(
            engine = shared.engine,
            org = org,
            map = SiteMapData(shared.engine, org, shared.listener, session, day, completed, lookup, viewModelScope, shared.isOnline),
            session = session,
            newOverview = { DailyOverviewData(shared.engine, org, shared.listener, session, shared.bankHolidays, viewModelScope) },
        )
        source.value = from
        overview.value = from.newOverview()
        // Back online: the postcodes that could not be looked up are asked for again (as web).
        viewModelScope.launch { lookup.retryWheneverOnline(shared.isOnline) }
    }

    /**
     * iOS `OrgSitesMapView`: the day, "Show completed jobs", the tapped job and the pin being set are the view's own, so each
     * visit opens on today with none of them. A pin that is being saved keeps its page until its answer has come.
     */
    override fun startAgain() {
        placed = false
        completed.value = false
        selected.value = null
        closePin()
    }

    /** The day before (−1) or after (+1) the one shown. */
    fun shift(by: Int) {
        val engine = shared?.engine ?: return
        viewModelScope.launch {
            days.withLock {
                val current = day.value ?: return@withLock
                show(engine.addCalendarDayKeys(current, by) ?: return@withLock)
            }
        }
    }

    fun showCompleted(on: Boolean) { completed.value = on }
    fun select(id: String?) { selected.value = id }
    fun retryLookups() = lookup.retryFailed()
    fun askPin(job: SiteMapUnplacedJob) { pin.value = SiteMapPinDraft(job) }
    fun closePin() { pin.update { if (it?.saving == true) it else null } }

    /** "Use this pin": saved to the job (iOS `savePin`); the job then moves onto the map by itself. */
    fun usePin(place: MapPoint) {
        val s = source.value ?: return
        val draft = pin.value?.takeIf { !it.saving } ?: return
        // Null when the job was deleted while its pin was being set: the editor says so.
        val job = s.map.job(draft.job.id, draft.job.kind)
        pin.value = draft.copy(saving = true, error = null)
        viewModelScope.launch {
            val outcome = editor.setPin(s.session, job, draft.job.kind, place.latitude, place.longitude)
            val error = when (outcome) {
                JobSaveOutcome.Saved, is JobSaveOutcome.PendingSync -> null
                JobSaveOutcome.NothingChanged, is JobSaveOutcome.Incomplete -> SiteMapPinError.NotUsable
                is JobSaveOutcome.Offline -> SiteMapPinError.Message(outcome.message)
                is JobSaveOutcome.Refused -> SiteMapPinError.Message(outcome.message)
                JobSaveOutcome.RulesUnavailable -> SiteMapPinError.RulesUnavailable
                is JobSaveOutcome.Failed -> SiteMapPinError.Failed
            }
            Feedback.saved(error == null)
            pin.value = if (error == null) null else draft.copy(error = error)
        }
    }

    /** Shows [key], and asks for its bookings: the day before and after too, as Daily Overview, whose figures the card shows. */
    private suspend fun show(key: String) {
        day.value = key
        shared?.run { need("siteMap", engine.overviewDaysToLoad(listOf(key))) }
    }
}
