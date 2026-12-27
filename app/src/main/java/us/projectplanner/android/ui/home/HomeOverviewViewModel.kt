package us.projectplanner.android.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.projectplanner.android.data.HomeChips
import us.projectplanner.android.data.HomeFiguresState
import us.projectplanner.android.data.HomeOverviewData
import us.projectplanner.android.data.HomeStoredChoice
import us.projectplanner.android.data.HomeOverviewState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.homeOverviewChosenMetrics
import us.projectplanner.android.rulebook.homeOverviewMetricsStorageKey
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.SaveFeedback
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * Home's date line, "N active projects", the figures, Heads up / On track and the chips, Up next and the Site map /
 * Maintenance cards ([HomeOverviewData]), on the session's shared listeners. iOS: `HomeView` (`homeGreetingHeader`,
 * `todayOverviewCard`, `homeSecondaryStatusRow`, `upNextSection`, `siteMapHomeCard`, `maintenanceTeaserCompact`) and
 * `AdminHomeOverviewCustomizeSheet` (the ⚙ sheet's draft, kept on this phone only, [HomeMetricsStore]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeOverviewViewModel @Inject constructor(private val metricsStore: HomeMetricsStore) : ViewModel() {
    private val data = MutableStateFlow<HomeOverviewData?>(null)
    private var engine: RulebookEngine? = null

    /** The rulebook's key for this person's figures (`homeOverviewMetricsStorageKey`); null until it answers. */
    private val storageKey = MutableStateFlow<String?>(null)
    private var uid: String? = null

    /** What this phone stored under the rulebook's key; an admin's figures wait until it is loaded. */
    private val stored = MutableStateFlow<HomeStoredChoice>(HomeStoredChoice.Loading)

    val state: StateFlow<HomeOverviewState> = data
        .flatMapLatest { it?.state ?: flowOf(HomeOverviewState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeOverviewState.Loading)

    /** The figures, the status pill and the ⚙ sheet's metrics. */
    val figures: StateFlow<HomeFiguresState> = data
        .flatMapLatest { it?.figures ?: flowOf(HomeFiguresState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeFiguresState.Loading)

    /** The Warnings and Tasks chips, each on its own (iOS `homeSecondaryStatusRow`): "–" where a number has no answer. */
    val chips: StateFlow<HomeChips> = data
        .flatMapLatest { it?.chips ?: flowOf(HomeChips()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeChips())

    /** `homeHeaderDayLabel`: "Wednesday 9 Dec" on the organisation's day. Null until (or without) an answer. */
    val dayLabel: StateFlow<String?> = data
        .flatMapLatest { it?.dayLabel ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _draft = MutableStateFlow<List<String>?>(null)

    /** The ⚙ sheet's draft (iOS `draftAdminOverviewMetricIds`); null while the sheet is closed. */
    val draft: StateFlow<List<String>?> = _draft.asStateFlow()

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = HomeOverviewData(
            shared.engine, shared.organization(session), shared.listener, session, viewModelScope,
            watchHolidays = { organization, years -> shared.bankHolidays.watch(organization, years, asked = shared.listener.retryAsks) },
            chosenMetrics = stored,
            need = { days -> shared.need("home.warnings", days) },
            online = shared.isOnline,
            buildsOn = Dispatchers.Default,
        )
        open(shared.engine, session.uid)
    }

    /** [open]'s part for the figures this phone keeps (tests open it alone). */
    internal fun open(engine: RulebookEngine, uid: String) {
        this.engine = engine
        this.uid = uid
        loadStored()
    }

    /**
     * Reads this person's stored figures under the rulebook's key. Without a key an admin's figures say "Couldn't load
     * the rules — try again" (never the defaults as a guess); "Try again" asks again.
     */
    private fun loadStored() {
        val engine = engine ?: return
        val uid = uid ?: return
        if (stored.value is HomeStoredChoice.Loaded) return
        viewModelScope.launch {
            val key = engine.homeOverviewMetricsStorageKey(uid)
            if (key == null) {
                stored.value = HomeStoredChoice.Unavailable
                return@launch
            }
            storageKey.value = key
            stored.value = HomeStoredChoice.Loaded(metricsStore.get(key))
        }
    }

    /** "Try again" under "Couldn't load the rules": the rulebook is asked again. */
    fun retry() {
        data.value?.retry()
        loadStored()
    }

    /** ⚙: the sheet opens on the figures shown now (iOS copies the saved ids into the draft). */
    fun openCustomise(chosen: List<String>) {
        _draft.value = chosen
    }

    fun closeCustomise() {
        _draft.value = null
    }

    /** One ⊕ at a time, as [us.projectplanner.android.ui.schedule.MultiDayPicker]: two quick ones both count, and Save waits for them. */
    private val turns = Mutex()

    /** ⊕ on a metric: the rulebook keeps the list (`homeOverviewChosenMetrics`: once each, at most its maximum). */
    fun addMetric(id: String) {
        val engine = engine ?: return
        viewModelScope.launch {
            turns.withLock {
                while (true) {
                    val current = _draft.value ?: return@withLock
                    val next = engine.homeOverviewChosenMetrics(current + id) ?: return@withLock
                    // One taken off while the rulebook answered: ask again about the list as it is now.
                    if (_draft.compareAndSet(current, next)) return@withLock
                }
            }
        }
    }

    /** − on a chosen metric. */
    fun removeMetric(id: String) {
        _draft.update { draft -> draft?.filterNot { it == id } }
    }

    /** Save: kept on this phone only (iOS `UserDefaults`), so nothing can fail; the figures follow at once. */
    fun saveCustomise() {
        viewModelScope.launch {
            turns.withLock {
                val ids = _draft.value ?: return@withLock
                val key = storageKey.value ?: return@withLock
                metricsStore.set(key, ids)
                stored.value = HomeStoredChoice.Loaded(ids)
                _draft.value = null
                Feedback.saved(SaveFeedback.SavedHaptic)
            }
        }
    }
}
