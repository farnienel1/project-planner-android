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
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.MyScheduleData
import us.projectplanner.android.data.MyScheduleState
import us.projectplanner.android.data.PricedBooking
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** `myScheduleClashMarkers`' marker for a booking: red while not approved, grey once approved. */
data class ClashMarkerUi(val approved: Boolean, val title: String, val message: String, val actionLabel: String?)

/** One booking row (iOS `MyScheduleBookingStripeRow`), read only. */
data class ScheduleBookingUi(
    val id: String,
    /** "office", "working_from_home", "site_survey", "project", "small_work", "custom", or "labour". Picks the icon. */
    val kind: String,
    val title: String,
    /** Null (both) when the rulebook gives the slot no times that day: the row shows its hours only. */
    val start: String?,
    val end: String?,
    val hoursLabel: String,
    /** `payrollMultipliedHours(...).text`, shown as "OT …". */
    val overtime: String?,
    val marker: ClashMarkerUi?,
)

data class ScheduleDayUi(
    val dayKey: String,
    val isToday: Boolean,
    /** "Full day" / "AM 07:30–11:45" (`leaveHalfDayLabel`), with whether it is still pending. */
    val leaveSlot: String?,
    val leavePending: Boolean,
    val attendance: List<ScheduleBookingUi>,
    val onSite: List<ScheduleBookingUi>,
) {
    val hasBookings: Boolean get() = attendance.isNotEmpty() || onSite.isNotEmpty()
}

sealed interface MyScheduleUi {
    data object Loading : MyScheduleUi
    data object RulesUnavailable : MyScheduleUi

    /** Neither operative mode nor allowed to schedule (iOS lock tile). */
    data object Locked : MyScheduleUi

    data class Ready(
        /** The operative week (operative mode) or the manager view. */
        val operative: Boolean,
        val selectedKey: String,
        val todayKey: String,
        val weekStartKey: String,
        val weekEndKey: String,
        val days: List<ScheduleDayUi>,
        val offline: Boolean,
    ) : MyScheduleUi {
        val selected: ScheduleDayUi? get() = days.firstOrNull { it.dayKey == selectedKey }
        val isThisWeek: Boolean get() = todayKey in weekStartKey..weekEndKey
    }
}

/**
 * My Schedule, read only. Who sees which view is the rulebook's (`taskViewerRole`'s operative mode, then
 * `canScheduleOperatives`), as iOS `MyScheduleView` routes; every row is [MyScheduleData]'s. This only picks the day.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MyScheduleViewModel @Inject constructor(private val engine: RulebookEngine) : ViewModel() {
    private enum class Mode { Asking, Unanswered, Operative, Manager, Locked }

    private val mode = MutableStateFlow(Mode.Asking)
    private val data = MutableStateFlow<MyScheduleData?>(null)
    private val selected = MutableStateFlow<String?>(null)
    private var session: Session? = null
    private var need: ((List<String>) -> Unit)? = null
    private val neededDays = MutableStateFlow<List<String>>(emptyList())
    private val visits = PageVisit(viewModelScope)

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    val ui: StateFlow<MyScheduleUi> = merge(
        combine(mode, data, selected) { m, d, s -> Triple(m, d, s) }
            .flatMapLatest { (m, d, s) ->
                when (m) {
                    Mode.Asking -> flowOf(MyScheduleUi.Loading)
                    Mode.Unanswered -> flowOf(MyScheduleUi.RulesUnavailable)
                    Mode.Locked -> flowOf(MyScheduleUi.Locked)
                    else -> if (d == null || s == null) flowOf(MyScheduleUi.Loading) else d.week(s).map { present(it, s, m == Mode.Operative) }
                }
            },
        neededDays.askedWhileShown<MyScheduleUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MyScheduleUi.Loading)

    /**
     * Opens My Schedule for the page visit [visit] (a token the page keeps with `rememberSaveable`). The same visit again
     * (rotation, back from Warnings) keeps the day shown; a new visit starts on today.
     */
    fun open(session: Session, shared: SessionDataViewModel, visit: String) {
        val started = visits.start(visit) {
            mode.value = Mode.Asking
            data.value = null
            selected.value = null
            neededDays.value = emptyList()
        }
        if (!started) return
        this.session = session
        val scope = visits.scope
        scope.launch {
            val operative = askUntilAnswered({ mode.value = Mode.Unanswered }) {
                engine.taskViewerRole(session.userDocument)?.flag("isOperativeMode")
            }
            val next = if (operative) Mode.Operative else {
                val may = askUntilAnswered({ mode.value = Mode.Unanswered }) { engine.canScheduleOperatives(session.userDocument) }
                if (may) Mode.Manager else Mode.Locked
            }
            if (next != Mode.Locked) {
                val sources = ScheduleSources(engine, shared.organization(session), shared.listener, session, scope)
                data.value = MyScheduleData(engine, sources)
                need = { days -> shared.need("mySchedule", days) }
                // Today in the organisation's zone (never the phone's).
                askUntilAnswered({ mode.value = Mode.Unanswered }) {
                    engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(System.currentTimeMillis()), session.timeZone)?.let { select(it); true }
                }
            }
            mode.value = next
        }
    }

    /** Shows [dayKey] (an organisation day) and downloads its week and the day before. */
    fun select(dayKey: String) {
        selected.value = dayKey
        val session = session ?: return
        visits.scope.launch {
            val week = engine.organizationWeek(dayKey, session.timeZone) ?: return@launch
            val start = week.text("startDayKey") ?: return@launch
            val before = engine.addCalendarDayKeys(start, -1) ?: return@launch
            val keys = (week["dayKeys"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
            neededDays.value = (listOf(before) + keys).sorted()
        }
    }

    /** The day before or after (manager view), or the week before or after (operative view: ±7). */
    fun shift(days: Int) {
        val current = selected.value ?: return
        visits.scope.launch { engine.addCalendarDayKeys(current, days)?.let(::select) }
    }

    private fun present(state: MyScheduleState, selectedKey: String, operative: Boolean): MyScheduleUi = when (state) {
        MyScheduleState.Loading -> MyScheduleUi.Loading
        MyScheduleState.RulesUnavailable -> MyScheduleUi.RulesUnavailable
        is MyScheduleState.Ready -> MyScheduleUi.Ready(
            operative = operative,
            selectedKey = selectedKey,
            todayKey = state.todayKey,
            weekStartKey = state.weekStartKey,
            weekEndKey = state.weekEndKey,
            days = state.days.map { day ->
                ScheduleDayUi(
                    dayKey = day.dayKey,
                    isToday = day.isToday,
                    leaveSlot = day.leave?.slotLabel,
                    leavePending = day.leave?.pending == true,
                    attendance = day.attendance.map { row(it, it.booking.text("locationType") ?: "custom", state) },
                    onSite = day.onSite.map { row(it, "labour", state) },
                )
            },
            offline = state.failedSources > 0,
        )
    }

    private fun row(priced: PricedBooking, kind: String, state: MyScheduleState.Ready): ScheduleBookingUi {
        val id = priced.booking.text("id").orEmpty()
        return ScheduleBookingUi(
            id = id,
            kind = kind,
            title = state.places[id].orEmpty(),
            start = priced.start,
            end = priced.end,
            hoursLabel = priced.hoursLabel,
            overtime = priced.overtime?.text("text"),
            marker = state.markers[id]?.let(::marker),
        )
    }

    companion object {
        internal fun marker(m: JsonObject) = ClashMarkerUi(
            approved = m.text("state") == "approved",
            title = m.text("title").orEmpty(),
            message = m.text("message").orEmpty(),
            actionLabel = m.text("actionLabel"),
        )
    }
}
