package us.projectplanner.android.ui.warnings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WarningsData
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.constantText
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.ui.schedule.PageVisit
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.schedule.askedWhileShown
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

sealed interface WarningsUi {
    data object Loading : WarningsUi
    data object RulesUnavailable : WarningsUi

    /** Not an admin or manager (`canViewStaffWarnings` false). */
    data object Locked : WarningsUi

    data class Ready(
        val active: List<ClashCard>,
        val approved: List<ClashCard>,
        /** "oldest" or "newest". */
        val direction: String,
        val fallbackNotice: String?,
        val offline: Boolean,
    ) : WarningsUi
}

/**
 * Warnings, read only: booking clashes from [WarningsData]. Gate: `taskViewerRole` → `canViewStaffWarnings`. The first
 * sort is `DEFAULT_WARNINGS_SORT_DIRECTION`; the rows are sorted by the rulebook (`sortWarningsByDate`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WarningsViewModel @Inject constructor(private val engine: RulebookEngine) : ViewModel() {
    private enum class Gate { Asking, Unanswered, Open, Locked }

    private val gate = MutableStateFlow(Gate.Asking)
    private val data = MutableStateFlow<WarningsData?>(null)
    private val direction = MutableStateFlow<String?>(null)
    private var need: ((List<String>) -> Unit)? = null
    private val visits = PageVisit(viewModelScope)

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    /**
     * The clashes, and while they are shown the scan's booking days (`need("warnings", …)`): the organisation listener,
     * the midnight loop and the bookings window all stop 5 s after the page leaves the screen.
     */
    val ui: StateFlow<WarningsUi> = merge(
        combine(gate, data, direction) { g, d, s -> Triple(g, d, s) }
            .flatMapLatest { (g, d, s) ->
                when (g) {
                    Gate.Asking -> flowOf(WarningsUi.Loading)
                    Gate.Unanswered -> flowOf(WarningsUi.RulesUnavailable)
                    Gate.Locked -> flowOf(WarningsUi.Locked)
                    Gate.Open -> if (d == null || s == null) flowOf(WarningsUi.Loading) else d.clashes(s).map { present(it, s) }
                }
            },
        data.flatMapLatest { d -> d?.scanWindow()?.filterNotNull() ?: emptyFlow() }.askedWhileShown<WarningsUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WarningsUi.Loading)

    /** Opens Warnings for the page visit [visit] (a token the page keeps with `rememberSaveable`). */
    fun open(session: Session, shared: SessionDataViewModel, visit: String) {
        val started = visits.start(visit) {
            gate.value = Gate.Asking
            data.value = null
            direction.value = null
        }
        if (!started) return
        val scope = visits.scope
        scope.launch {
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }) {
                engine.taskViewerRole(session.userDocument)?.let { engine.canViewStaffWarnings(it) }
            }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            val start = engine.constantText("DEFAULT_WARNINGS_SORT_DIRECTION")
            if (start == null) {
                gate.value = Gate.Unanswered
                return@launch
            }
            direction.value = start
            need = { days -> shared.need("warnings", days) }
            data.value = WarningsData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, scope))
            gate.value = Gate.Open
        }
    }

    fun sort(next: String) {
        direction.value = next
    }

    private fun present(state: WarningsState, direction: String): WarningsUi = when (state) {
        WarningsState.Loading -> WarningsUi.Loading
        WarningsState.RulesUnavailable -> WarningsUi.RulesUnavailable
        is WarningsState.Ready -> WarningsUi.Ready(state.active, state.approved, direction, state.fallbackNotice, state.failedSources > 0)
    }
}
