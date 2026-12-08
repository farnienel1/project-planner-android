package us.projectplanner.android.ui.leave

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
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.AnnualLeaveData
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.data.Session
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** The two pages (iOS `AnnualLeavePage`). */
enum class LeavePage { Mine, Team }

/** One calendar cell: a day of the month and its `leaveDayKind` answer (`approvedFull`, `pendingHalf`, `none`…). */
data class LeaveDayCell(val dayKey: String, val day: Int, val kind: String, val isToday: Boolean, val isWeekend: Boolean)

/** One leave record as the iPhone's `HolidayRowView` writes it. Display only. */
data class LeaveRow(
    val id: String,
    val name: String?,
    val dates: String,
    val timeSlot: String,
    /** The rulebook's status (`pending`, `approved`, `rejected`), or `cancellation` when one was asked for. */
    val status: String,
    val days: Double?,
)

/** One person off on a Team calendar day (iOS `TeamLeaveEntry`): name, "Full day" / "AM" / "PM", pending or approved. */
data class TeamOff(val name: String, val slot: String, val pending: Boolean)

/** One Team calendar cell. */
data class TeamDayCell(val dayKey: String, val day: Int, val title: String, val off: List<TeamOff>, val isToday: Boolean, val isWeekend: Boolean)

/** A person on the Team list. */
data class TeamPersonRow(val id: String, val name: String, val role: String?)

sealed interface LeaveUi {
    data object Loading : LeaveUi
    data object RulesUnavailable : LeaveUi
    data class Ready(
        val page: LeavePage,
        val teamVisible: Boolean,
        val waitingCount: Int,
        val monthTitle: String,
        /** Blank cells before the 1st (weeks start on Monday, as the iPhone's UK calendar). */
        val leadingBlanks: Int,
        val days: List<LeaveDayCell>,
        val yearTitle: String,
        val mine: List<LeaveRow>,
        val waiting: List<LeaveRow>,
        val people: List<TeamPersonRow>,
        val teamEmptyMessage: String,
        val teamMonthTitle: String,
        val teamLeadingBlanks: Int,
        val teamDays: List<TeamDayCell>,
        val awayToday: Int,
        val offline: Boolean,
    ) : LeaveUi
}

/**
 * Annual leave, read only. Every answer is the rulebook's ([AnnualLeaveData]); this only formats day keys and picks
 * the page and month the person is looking at.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnnualLeaveViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<AnnualLeaveData?>(null)
    private val monthOffset = MutableStateFlow(0)
    private val teamMonthOffset = MutableStateFlow(0)
    private val page = MutableStateFlow(LeavePage.Mine)

    val ui: StateFlow<LeaveUi> = combine(data, monthOffset, teamMonthOffset) { d, offset, team -> Triple(d, offset, team) }
        .flatMapLatest { (d, offset, team) -> d?.state(offset, team) ?: flowOf(AnnualLeaveState.Loading) }
        .let { state -> combine(state, page) { s, p -> present(s, p) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LeaveUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        val org = shared.organization(session)
        // Known issue #9 / proposal P18: no bank holidays until the rulebook shares the region filter.
        data.value = AnnualLeaveData(shared.engine, org, shared.listener, session, flowOf(emptyList()), viewModelScope)
    }

    fun show(next: LeavePage) {
        page.value = next
    }

    fun moveMonth(by: Int) {
        monthOffset.value += by
    }

    fun moveTeamMonth(by: Int) {
        teamMonthOffset.value += by
    }

    private fun present(state: AnnualLeaveState, chosen: LeavePage): LeaveUi = when (state) {
        AnnualLeaveState.Loading -> LeaveUi.Loading
        AnnualLeaveState.RulesUnavailable -> LeaveUi.RulesUnavailable
        is AnnualLeaveState.Ready -> {
            val month = YearMonth.parse(state.monthKey)
            val names = state.users.associate { (it.text("id") ?: "") to nameOf(it) }
            LeaveUi.Ready(
                page = if (state.teamVisible) chosen else LeavePage.Mine,
                teamVisible = state.teamVisible,
                waitingCount = state.waiting.size,
                monthTitle = month.format(monthFormat),
                leadingBlanks = month.atDay(1).dayOfWeek.value - 1,
                days = dayCells(state.dayKinds, state.todayKey),
                yearTitle = "${day(state.yearStartKey)} – ${day(state.yearEndKey)}",
                mine = state.mine.map { row(it.record, null, it.days) },
                waiting = state.waiting.map { row(it, names[it.text("userId")] ?: names[it.text("operativeId")], null) },
                people = state.teamPeople.map { person -> TeamPersonRow(person.text("id").orEmpty(), nameOf(person).orEmpty(), person.text("role")) },
                teamEmptyMessage = state.teamEmptyMessage,
                teamMonthTitle = YearMonth.parse(state.teamMonthKey).format(monthFormat),
                teamLeadingBlanks = YearMonth.parse(state.teamMonthKey).atDay(1).dayOfWeek.value - 1,
                teamDays = state.teamDays.map { (key, entries) ->
                    val date = LocalDate.parse(key)
                    TeamDayCell(
                        dayKey = key,
                        day = date.dayOfMonth,
                        title = date.format(dayFormat),
                        off = entries.map { entry ->
                            val full = entry.kind == "approvedFull" || entry.kind == "pendingFull"
                            // As iOS: a half day shows its record's own slot, PM or else AM.
                            TeamOff(nameOf(entry.person).orEmpty(), if (full) "Full day" else if (entry.timeSlot.equals("PM", ignoreCase = true)) "PM" else "AM", entry.kind.startsWith("pending"))
                        },
                        isToday = key == state.todayKey,
                        isWeekend = date.dayOfWeek.value >= 6,
                    )
                },
                awayToday = state.awayToday,
                offline = state.failedSources > 0,
            )
        }
    }

    companion object {
        internal val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        /** A user's `displayName`, a catalogue operative's `name`, else the email (as iOS's Team rows). */
        internal fun nameOf(person: JsonObject): String? =
            listOf("displayName", "name", "email").firstNotNullOfOrNull { person.text(it)?.takeIf(String::isNotBlank) }

        internal fun day(key: String?): String = key?.let { runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull() } ?: ""

        /** The month's cells for `leaveDayKind`'s answers (display only: weekday from the day key). */
        internal fun dayCells(dayKinds: Map<String, JsonObject>, todayKey: String): List<LeaveDayCell> = dayKinds.map { (key, answer) ->
            val date = LocalDate.parse(key)
            LeaveDayCell(
                dayKey = key,
                day = date.dayOfMonth,
                kind = answer.text("kind") ?: "none",
                isToday = key == todayKey,
                isWeekend = date.dayOfWeek.value >= 6,
            )
        }

        internal fun row(record: JsonObject, name: String?, days: Double?): LeaveRow {
            val start = day(record.text("startDayKey"))
            val end = day(record.text("endDayKey"))
            val cancellation = (record["cancellationRequested"] as? JsonPrimitive)?.content == "true"
            return LeaveRow(
                id = record.text("id").orEmpty(),
                name = name,
                dates = if (start == end) start else "$start – $end",
                timeSlot = record.text("timeSlot").orEmpty(),
                status = if (cancellation) "cancellation" else record.text("status").orEmpty(),
                days = days,
            )
        }
    }
}
