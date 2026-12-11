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
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.ui.schedule.PageVisit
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
        /** `PAYRUN_SNAPSHOT_LABEL` for the Payrun card's row; null until the rulebook answered (the screen's own words then, as iOS's fallback). */
        val payrunLabel: String? = null,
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
    private val payrunLabel = MutableStateFlow<String?>(null)
    private val visits = PageVisit(viewModelScope)

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    val ui: StateFlow<WeeklyReportUi> = combine(gate, data, quick, custom, payrunLabel) { g, d, q, c, l -> Pick(g, d, q, c, l) }
        .flatMapLatest { p ->
            when (p.gate) {
                Gate.Asking -> flowOf(WeeklyReportUi.Loading)
                Gate.Unanswered -> flowOf(WeeklyReportUi.RulesUnavailable)
                Gate.Locked -> flowOf(WeeklyReportUi.Locked)
                Gate.Open -> p.data?.ranges()?.map { present(it, p.quick, p.custom, p.payrunLabel) } ?: flowOf(WeeklyReportUi.Loading)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WeeklyReportUi.Loading)

    private data class Pick(val gate: Gate, val data: WeeklyReportData?, val quick: QuickRange, val custom: ReportRange?, val payrunLabel: String?)

    /** Opens the page for the visit [visit] (a token the page keeps with `rememberSaveable`); a new visit starts on this week. */
    fun open(session: Session, shared: SessionDataViewModel, visit: String) {
        val started = visits.start(visit) {
            gate.value = Gate.Asking
            data.value = null
            quick.value = QuickRange.ThisWeek
            custom.value = null
            payrunLabel.value = null
        }
        if (!started) return
        val scope = visits.scope
        scope.launch {
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }) { engine.canOpenWeeklyReport(session.userDocument) }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            data.value = WeeklyReportData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, scope))
            gate.value = Gate.Open
            payrunLabel.value = engine.textConstant("PAYRUN_SNAPSHOT_LABEL")
        }
    }

    fun pick(range: QuickRange) {
        if (range != QuickRange.Custom) quick.value = range
    }

    /** A custom range from the date pickers (organisation day keys); the text is the rulebook's. */
    fun pickCustom(startDayKey: String, endDayKey: String) {
        val source = data.value ?: return
        val (start, end) = customRange(startDayKey, endDayKey)
        visits.scope.launch {
            val text = source.text(start, end)
            if (text == null) {
                gate.value = Gate.Unanswered
                return@launch
            }
            custom.value = ReportRange(start, end, text)
            quick.value = QuickRange.Custom
        }
    }

    companion object {
        /**
         * The custom range as iOS `WeeklyReportView` keeps it: a start after the end moves the end to the start (the end
         * picker only offers days on or after the start). Day keys (`YYYY-MM-DD`) compare as text.
         */
        internal fun customRange(startDayKey: String, endDayKey: String): Pair<String, String> =
            startDayKey to (if (endDayKey < startDayKey) startDayKey else endDayKey)
    }

    private fun present(state: WeeklyReportState, q: QuickRange, c: ReportRange?, payrun: String?): WeeklyReportUi = when (state) {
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
            payrunLabel = payrun,
        )
    }
}
