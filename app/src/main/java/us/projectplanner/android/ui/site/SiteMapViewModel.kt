package us.projectplanner.android.ui.site

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.DailyOverviewData
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.JobEditor
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PostcodeLookup
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.followOrganizationDay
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
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.overview.overviewDaysToLoad
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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

/** A pin that did not go through once its page had closed: the [job] it was for, and why. */
data class SiteMapPinNotSaved(val job: SiteMapUnplacedJob, val error: SiteMapPinError)

/** The pin page while it is open, and a pin whose page had closed that was not saved. */
data class SiteMapPinState(val draft: SiteMapPinDraft? = null, val notSaved: SiteMapPinNotSaved? = null)

/**
 * The pin set by hand (iOS `OrgSitesMapView` `pinPickerJob` and `savePin`). The iPhone's page closes as "Use this pin" is
 * pressed; here it stays with the reason when the pin did not go through, and can be closed meanwhile: the save then
 * carries on, and that it was not saved is still said ([SiteMapPinState.notSaved]).
 */
internal class SiteMapPins(private val scope: CoroutineScope, private val setPin: suspend (SiteMapUnplacedJob, MapPoint) -> JobSaveOutcome) {
    private val _state = MutableStateFlow(SiteMapPinState())
    val state: StateFlow<SiteMapPinState> = _state

    /** The pin that was not saved, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = _state.map { now ->
        now.notSaved?.let { it.error.late(it.job) } ?: now.draft?.run { error?.late(job) }
    }

    /** The alert of a pin whose page was closed, until its OK. */
    val unread: Flow<LateReason?> = _state.map { now -> now.notSaved?.let { it.error.late(it.job) } }

    /** [failed] is said over the app instead. */
    fun failedTold() = _state.update { if (it.notSaved != null) it.copy(notSaved = null) else it.copy(draft = it.draft?.copy(error = null)) }

    /** In the page's own words (`pinErrorText`), under the job. */
    private fun SiteMapPinError.late(job: SiteMapUnplacedJob): LateReason {
        val about = job.siteName.ifEmpty { job.jobNumber }
        return when (this) {
            is SiteMapPinError.Message -> LateReason.Words(text, about)
            SiteMapPinError.RulesUnavailable -> LateReason.NoRules(about)
            SiteMapPinError.NotUsable -> LateReason.Own(R.string.site_map_pin_unusable, about)
            SiteMapPinError.Failed -> LateReason.Own(R.string.site_map_pin_failed, about)
        }
    }

    fun ask(job: SiteMapUnplacedJob) = _state.update { it.copy(draft = SiteMapPinDraft(job)) }

    fun close() = _state.update { it.copy(draft = null) }

    fun dismissNotSaved() = _state.update { it.copy(notSaved = null) }

    fun use(place: MapPoint) {
        val draft = _state.value.draft?.takeIf { !it.saving } ?: return
        val saving = draft.copy(saving = true, error = null)
        _state.update { it.copy(draft = saving) }
        scope.launch {
            // Once started, the save finishes even if the site map closes meanwhile.
            val outcome = withContext(NonCancellable) { setPin(draft.job, place) }
            val error = when (outcome) {
                JobSaveOutcome.Saved, is JobSaveOutcome.PendingSync -> null
                JobSaveOutcome.NothingChanged, is JobSaveOutcome.Incomplete -> SiteMapPinError.NotUsable
                is JobSaveOutcome.Offline -> SiteMapPinError.Message(outcome.message)
                is JobSaveOutcome.Refused -> SiteMapPinError.Message(outcome.message)
                JobSaveOutcome.RulesUnavailable -> SiteMapPinError.RulesUnavailable
                is JobSaveOutcome.Failed -> SiteMapPinError.Failed
            }
            Feedback.saved(error == null)
            _state.update { now ->
                // Its own page, or it was closed meanwhile: one opened since is left alone.
                if (now.draft === saving) now.copy(draft = if (error == null) null else draft.copy(error = error))
                else if (error != null) now.copy(notSaved = SiteMapPinNotSaved(draft.job, error)) else now
            }
        }
    }
}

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
    /** A pin whose page was closed while it was being saved, and that did not go through. */
    val pinNotSaved: SiteMapPinNotSaved? = null,
)

/**
 * The site map for a day ([SiteMapData]), starting on the organisation's today (`dayKeyInOrganizationZone`) and moved a
 * day at a time by `addCalendarDayKeys`; the tapped job's figures ([siteMapJobDay]); and a pin set by hand
 * ([JobEditor.setPin]). The day's bookings are asked for through the shared data (`need`).
 */
/**
 * What was last worked out for one question: it stands while the same is worked out again after the app was away for some
 * seconds (known issue #1241), never for another question nor over "Couldn't load the rules".
 */
internal class LastAnswer<K : Any, T> {
    private val kept = AtomicReference<Pair<K, PageState<T>>?>(null)

    fun of(question: K): PageState<T> = kept.get()?.takeIf { it.first == question }?.second ?: PageState.Loading

    fun over(question: K, answers: Flow<PageState<T>>): Flow<PageState<T>> = answers
        .onStart { emit(PageState.Loading) }
        .map { next -> if (next == PageState.Loading) of(question) else next.also { kept.set((question to it).takeIf { next is PageState.Ready }) } }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SiteMapViewModel @Inject constructor(
    private val editor: JobEditor,
    private val lookup: PostcodeLookup,
    private val retries: ReadRetries,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private class Source(val engine: RulebookEngine, val org: OrganizationData, val map: SiteMapData, val session: Session, val newOverview: () -> DailyOverviewData)

    private val source = MutableStateFlow<Source?>(null)

    /** Where the tapped job's figures come from; a new one when "Try again" finds them without an answer ([retry]). */
    private val overview = MutableStateFlow<DailyOverviewData?>(null)
    internal val day = MutableStateFlow<String?>(null)

    /** The organisation's day the map last took for today ([followMidnight]); null: not known yet. Written under [days]. */
    internal var today: String? = null
    private val noDay = MutableStateFlow(false)
    private val completed = MutableStateFlow(false)
    private val selected = MutableStateFlow<String?>(null)
    private val pins = SiteMapPins(viewModelScope) { job, place ->
        val s = source.value ?: return@SiteMapPins JobSaveOutcome.RulesUnavailable
        // Null when the job was deleted while its pin was being set: the editor says so.
        editor.setPin(s.session, s.map.job(job.id, job.kind), job.kind, place.latitude, place.longitude)
    }

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = pins.failed
    override val unread: Flow<LateReason?> get() = pins.unread
    override fun failedTold() = pins.failedTold()

    private var shared: SessionDataViewModel? = null
    private val days = Mutex()

    private val _notice = MutableStateFlow<BookingEditRouting.Notice?>(null)
    private val noticeIds = AtomicLong(0)

    /** "Couldn't load the rules — try again" for a move to another day, as Daily overview says it. */
    val notice: StateFlow<BookingEditRouting.Notice?> = _notice

    private val page: Flow<SiteState<SiteMapPage>> = combine(source, noDay) { s, failed -> s to failed }
        .flatMapLatest { (s, failed) -> if (failed) flowOf(SiteState.RulesUnavailable) else s?.map?.page ?: flowOf(SiteState.Loading) }

    private val lastDay = LastAnswer<Any, SiteMapJobDay>()

    /** The tapped job's figures: only worked out while a job is chosen (they are the whole Daily Overview's). */
    private val jobDay: Flow<PageState<SiteMapJobDay>> = combine(overview.filterNotNull(), selected, day) { overview, id, key -> Triple(overview, id, key) }
        .distinctUntilChanged()
        .flatMapLatest { (overview, id, key) ->
            val s = source.value
            if (s == null || id == null || key == null) return@flatMapLatest flowOf(PageState.Loading)
            lastDay.over(Triple(overview, id, key), combine(overview.day(key), s.org.jobs, s.org.managers) { state, jobs, managers -> Triple(state, jobs, managers) }
                .mapLatest { (state, jobs, managers) -> figures(s, id, state, jobs, managers) })
        }

    val ui: StateFlow<SiteMapUi> = combine(page, completed, selected, jobDay.onStart { emit(lastDay.of(Triple(overview.value, selected.value, day.value))) }, pins.state) { p, done, id, figures, pin ->
        SiteMapUi(p.asPage(), done, id, figures, pin.draft, pin.notSaved)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteMapUi(PageState.Loading))

    private suspend fun figures(s: Source, id: String, state: DailyOverviewState, jobs: Live?, managers: Live?): PageState<SiteMapJobDay> {
        if (state is DailyOverviewState.RulesUnavailable || jobs is Live.RulesUnavailable || managers is Live.RulesUnavailable) return PageState.RulesUnavailable
        if (state !is DailyOverviewState.Ready || !state.mayPublish || jobs !is Live.Rows || managers !is Live.Rows) return PageState.Loading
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
                val key = s.engine.dayKeyInOrganizationZone(Instant.now().toString(), s.session.timeZone)
                noDay.value = key == null
                key?.let {
                    today = it
                    show(it)
                }
            }
        }
    }

    /**
     * The map left open over midnight in the organisation's zone: when it showed today it moves on to the new day, a day
     * chosen with the arrows stays (iOS `OrgSitesMapView`, `OrganizationDayWatch.shownDay`).
     */
    internal suspend fun followMidnight(engine: RulebookEngine, timeZone: String, nowMs: () -> Long = System::currentTimeMillis) =
        engine.followOrganizationDay(timeZone, nowMs, { today }) { key ->
            days.withLock {
                // Not known yet: the visit's own opening, or its Try again, takes the map to today.
                val before = today ?: return@withLock
                if (day.value == before) show(key)
                today = key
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
            newOverview = { DailyOverviewData(shared.engine, org, shared.listener, session, shared.bankHolidays, viewModelScope, buildsOn = Dispatchers.Default) },
        )
        source.value = from
        overview.value = from.newOverview()
        viewModelScope.launch { followMidnight(from.engine, session.timeZone) }
        // Back online: the postcodes that could not be looked up are asked for again (as web).
        viewModelScope.launch { lookup.retryWheneverOnline(shared.isOnline) }
    }

    /**
     * iOS `OrgSitesMapView`: the day, "Show completed jobs", the tapped job and the pin being set are the view's own, so each
     * visit opens on today with none of them. A pin that is being saved carries on.
     */
    override fun startAgain() {
        placed = false
        completed.value = false
        selected.value = null
        _notice.value = null
        closePin()
    }

    /** The day before (−1) or after (+1) the one shown. No answer from the rulebook: the day stays and the page says so ([notice]). */
    fun shift(by: Int) {
        val engine = shared?.engine ?: return
        viewModelScope.launch {
            days.withLock {
                val current = day.value ?: return@withLock
                val next = engine.addCalendarDayKeys(current, by)
                if (next != null) show(next)
                else _notice.value = BookingEditRouting.Notice(noticeIds.incrementAndGet(), BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))
            }
        }
    }

    /** The page has shown the notice [id] (a newer one stays). */
    fun noticeShown(id: Long) = _notice.update { if (it?.id == id) null else it }

    fun showCompleted(on: Boolean) { completed.value = on }
    fun select(id: String?) { selected.value = id }
    fun retryLookups() = lookup.retryFailed()
    fun askPin(job: SiteMapUnplacedJob) = pins.ask(job)
    fun closePin() = pins.close()

    fun dismissPinNotSaved() = pins.dismissNotSaved()

    /** "Use this pin": saved to the job (iOS `savePin`); the job then moves onto the map by itself. */
    fun usePin(place: MapPoint) {
        if (source.value != null) pins.use(place)
    }

    /** Shows [key], and asks for its bookings: the day before and after too, as Daily Overview, whose figures the card shows. */
    private suspend fun show(key: String) {
        day.value = key
        shared?.run { need("siteMap", engine.overviewDaysToLoad(listOf(key))) }
    }
}
