package us.projectplanner.android.ui.schedule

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
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.data.JobScheduleData
import us.projectplanner.android.data.JobScheduleState
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** One tile, as `scheduleDayCell` / `subcontractorScheduleCell` / `jobScheduleLeaveMarks` word it. */
data class GridTileUi(
    val dayKey: String,
    /** The rulebook's tone ("standard", "split", "overtime", "halfDay"…); null on an empty day. Picks the colour. */
    val tone: String?,
    val headline: String?,
    val caption: String?,
    val standardText: String?,
    val overtimeText: String?,
    /** The leave mark's label ("AL", "AL?", "AM AL"…), when the person is on leave. */
    val leave: String?,
    val leavePending: Boolean,
)

data class GridRowUi(val key: String, val name: String, val unresolved: Boolean, val tiles: List<GridTileUi>)

sealed interface JobSchedulingUi {
    data object Loading : JobSchedulingUi
    data object RulesUnavailable : JobSchedulingUi
    data object Locked : JobSchedulingUi
    data object NotFound : JobSchedulingUi

    data class Ready(
        val jobNumber: String,
        val siteName: String,
        val smallWorks: Boolean,
        val todayKey: String,
        val weekStartKey: String,
        val dayKeys: List<String>,
        val people: List<GridRowUi>,
        val subcontractors: List<GridRowUi>,
        val legend: List<String>,
        val offline: Boolean,
        /** The bank holidays could not be loaded: the leave marks were worked out without them (a small notice). */
        val holidaysMissing: Boolean = false,
    ) : JobSchedulingUi
}

/**
 * A job's scheduling week, read only. Gate: `canScheduleOperatives` (iOS shows the grid to schedulers only). Rows and
 * tiles are [JobScheduleData]'s; this only picks the week.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobSchedulingViewModel @Inject constructor(private val engine: RulebookEngine) : ViewModel() {
    private enum class Gate { Asking, Unanswered, Open, Locked }

    private val gate = MutableStateFlow(Gate.Asking)
    private val data = MutableStateFlow<JobScheduleData?>(null)
    private val week = MutableStateFlow<String?>(null)
    private var jobId = ""
    private var smallWorks = false
    private var session: Session? = null
    private var need: ((List<String>) -> Unit)? = null
    private val neededDays = MutableStateFlow<List<String>>(emptyList())
    private val visits = PageVisit(viewModelScope)

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    val ui: StateFlow<JobSchedulingUi> = merge(
        combine(gate, data, week) { g, d, w -> Triple(g, d, w) }
            .flatMapLatest { (g, d, w) ->
                when (g) {
                    Gate.Asking -> flowOf(JobSchedulingUi.Loading)
                    Gate.Unanswered -> flowOf(JobSchedulingUi.RulesUnavailable)
                    Gate.Locked -> flowOf(JobSchedulingUi.Locked)
                    Gate.Open -> if (d == null || w == null) flowOf(JobSchedulingUi.Loading) else d.week(jobId, w).map(::present)
                }
            },
        neededDays.askedWhileShown<JobSchedulingUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobSchedulingUi.Loading)

    /**
     * Opens [jobId]'s grid for the page visit [visit] (a token the page keeps with `rememberSaveable`). The same visit
     * again (rotation, back from a page above) keeps the week shown; a new visit or another job starts on this week.
     */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String?, visit: String) {
        val started = visits.start(visit) {
            gate.value = Gate.Asking
            data.value = null
            week.value = null
            neededDays.value = emptyList()
        }
        if (!started) return
        this.session = session
        this.jobId = jobId
        smallWorks = kind == "smallWorks"
        val scope = visits.scope
        scope.launch {
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }) { engine.canScheduleOperatives(session.userDocument) }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            data.value = JobScheduleData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, scope), shared.bankHolidays)
            need = { days -> shared.need("jobScheduling", days) }
            askUntilAnswered({ gate.value = Gate.Unanswered }) {
                engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(System.currentTimeMillis()), session.timeZone)?.let { show(it); true }
            }
            gate.value = Gate.Open
        }
    }

    /** The week before or after. */
    fun shift(weeks: Int) {
        val current = week.value ?: return
        visits.scope.launch { engine.addCalendarDayKeys(current, 7 * weeks)?.let(::show) }
    }

    private fun show(dayKey: String) {
        week.value = dayKey
        val session = session ?: return
        visits.scope.launch {
            val answer = engine.organizationWeek(dayKey, session.timeZone) ?: return@launch
            neededDays.value = (answer["dayKeys"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        }
    }

    private fun present(state: JobScheduleState): JobSchedulingUi = when (state) {
        JobScheduleState.Loading -> JobSchedulingUi.Loading
        JobScheduleState.RulesUnavailable -> JobSchedulingUi.RulesUnavailable
        JobScheduleState.NotFound -> JobSchedulingUi.NotFound
        is JobScheduleState.Ready -> JobSchedulingUi.Ready(
            jobNumber = state.job.text("jobNumber").orEmpty(),
            siteName = state.job.text("siteName").orEmpty(),
            smallWorks = smallWorks,
            todayKey = state.todayKey,
            weekStartKey = state.weekStartKey,
            dayKeys = state.dayKeys,
            people = state.people.map(::row),
            subcontractors = state.subcontractors.map(::row),
            legend = state.legend,
            offline = state.failedSources > 0,
            holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
        )
    }

    companion object {
        internal fun row(row: GridRow) = GridRowUi(
            key = row.key,
            name = row.name,
            unresolved = row.unresolved,
            tiles = row.cells.map { c ->
                GridTileUi(
                    dayKey = c.dayKey,
                    tone = c.cell?.text("tone"),
                    headline = c.cell?.text("headline")?.ifBlank { null },
                    caption = c.cell?.text("caption"),
                    standardText = c.cell?.text("standardText"),
                    overtimeText = c.cell?.text("overtimeText"),
                    leave = c.leave?.text("label"),
                    leavePending = (c.leave?.get("pending") as? JsonPrimitive)?.content == "true",
                )
            },
        )
    }
}
