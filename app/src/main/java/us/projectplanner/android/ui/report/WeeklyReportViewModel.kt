package us.projectplanner.android.ui.report

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.data.ReportRange
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WeeklyReportData
import us.projectplanner.android.data.WeeklyReportState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canOpenWeeklyReport
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** Which quick range is picked, if any. */
enum class QuickRange { ThisWeek, LastWeek, Invoicing, Custom }

sealed interface WeeklyReportUi {
    data object Loading : WeeklyReportUi
    data object RulesUnavailable : WeeklyReportUi

    /** `canOpenWeeklyReport` false: the page closes. */
    data object Locked : WeeklyReportUi

    data class Ready(
        val thisWeek: ReportRange,
        val lastWeek: ReportRange,
        val invoicingPeriod: ReportRange,
        val quick: QuickRange,
        /** The chosen range, its text from `weeklyReportDatesText`. */
        val selected: ReportRange,
        val offline: Boolean,
    ) : WeeklyReportUi
}

/** The Weekly report's launch page, read only: quick ranges and a custom range. Generating the files comes later. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WeeklyReportViewModel @Inject constructor(private val engine: RulebookEngine) : ViewModel() {
    private enum class Gate { Asking, Unanswered, Open, Locked }

    private val gate = MutableStateFlow(Gate.Asking)
    private val data = MutableStateFlow<WeeklyReportData?>(null)
    private val quick = MutableStateFlow(QuickRange.ThisWeek)
    private val custom = MutableStateFlow<ReportRange?>(null)
    private var opened = false

    val ui: StateFlow<WeeklyReportUi> = combine(gate, data, quick, custom) { g, d, q, c -> Pick(g, d, q, c) }
        .flatMapLatest { p ->
            when (p.gate) {
                Gate.Asking -> flowOf(WeeklyReportUi.Loading)
                Gate.Unanswered -> flowOf(WeeklyReportUi.RulesUnavailable)
                Gate.Locked -> flowOf(WeeklyReportUi.Locked)
                Gate.Open -> p.data?.ranges()?.map { present(it, p.quick, p.custom) } ?: flowOf(WeeklyReportUi.Loading)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WeeklyReportUi.Loading)

    private data class Pick(val gate: Gate, val data: WeeklyReportData?, val quick: QuickRange, val custom: ReportRange?)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (opened) return
        opened = true
        viewModelScope.launch {
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }) { engine.canOpenWeeklyReport(session.userDocument) }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            data.value = WeeklyReportData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, viewModelScope))
            gate.value = Gate.Open
        }
    }

    fun pick(range: QuickRange) {
        if (range != QuickRange.Custom) quick.value = range
    }

    /** A custom range from the date pickers (organisation day keys); the text is the rulebook's. */
    fun pickCustom(startDayKey: String, endDayKey: String) {
        val source = data.value ?: return
        viewModelScope.launch {
            val text = source.text(startDayKey, endDayKey)
            if (text == null) {
                gate.value = Gate.Unanswered
                return@launch
            }
            custom.value = ReportRange(startDayKey, endDayKey, text)
            quick.value = QuickRange.Custom
        }
    }

    private fun present(state: WeeklyReportState, q: QuickRange, c: ReportRange?): WeeklyReportUi = when (state) {
        WeeklyReportState.Loading -> WeeklyReportUi.Loading
        WeeklyReportState.RulesUnavailable -> WeeklyReportUi.RulesUnavailable
        is WeeklyReportState.Ready -> WeeklyReportUi.Ready(
            thisWeek = state.thisWeek,
            lastWeek = state.lastWeek,
            invoicingPeriod = state.invoicingPeriod,
            quick = if (q == QuickRange.Custom && c == null) QuickRange.ThisWeek else q,
            selected = when (q) {
                QuickRange.ThisWeek -> state.thisWeek
                QuickRange.LastWeek -> state.lastWeek
                QuickRange.Invoicing -> state.invoicingPeriod
                QuickRange.Custom -> c ?: state.thisWeek
            },
            offline = state.offline,
        )
    }
}
