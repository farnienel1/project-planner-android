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
import us.projectplanner.android.data.LeaveBalance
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
data class LeaveDayCell(
    val dayKey: String,
    val day: Int,
    val kind: String,
    val isToday: Boolean,
    val isWeekend: Boolean,
    /** The bank holiday's name on this day (`bankHolidaysForRegion`), or null. */
    val bankHoliday: String? = null,
)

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
data class TeamDayCell(
    val dayKey: String,
    val day: Int,
    val title: String,
    val off: List<TeamOff>,
    val isToday: Boolean,
    val isWeekend: Boolean,
    val bankHoliday: String? = null,
)

/**
 * The balance hero (iOS `AnnualLeaveBalanceHero`), every figure `annualLeaveBalance`'s, only formatted here.
 * [allowance] is null when this leave year has adjustments: iOS adds them to the allowance in Swift (proposal), so
 * Android leaves that tile out rather than add them itself.
 */
data class BalanceHero(
    val yearLabel: String,
    val hasAllowance: Boolean,
    /** Days left with an allowance (may be below zero), else days taken this leave year. */
    val headline: String,
    val over: Boolean,
    val taken: String,
    val pending: String,
    val allowance: String?,
    val carried: String?,
    val adjusted: String?,
    val notes: List<String>,
)

/** The balance part of My leave. */
sealed interface BalanceUi {
    data class Shown(val hero: BalanceHero) : BalanceUi
    data object HolidaysMissing : BalanceUi
    data object AdjustmentsFailed : BalanceUi
}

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
        val balance: BalanceUi? = null,
        /** Some bank holidays did not load: a small notice under the calendar. */
        val holidaysMissing: Boolean = false,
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
        data.value = AnnualLeaveData(shared.engine, org, shared.listener, session, shared.bankHolidays, shared.platformConfig, viewModelScope)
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
                days = state.dayKinds.map { (key, answer) ->
                    val date = LocalDate.parse(key)
                    LeaveDayCell(
                        dayKey = key,
                        day = date.dayOfMonth,
                        kind = answer.text("kind") ?: "none",
                        isToday = key == state.todayKey,
                        isWeekend = date.dayOfWeek.value >= 6,
                        bankHoliday = state.bankHolidays[key],
                    )
                },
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
                        bankHoliday = state.bankHolidays[key],
                    )
                },
                awayToday = state.awayToday,
                offline = state.failedSources > 0,
                balance = balance(state.balance),
                holidaysMissing = !state.bankHolidaysLoaded,
            )
        }
    }

    companion object {
        private val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        /** A user's `displayName`, a catalogue operative's `name`, else the email (as iOS's Team rows). */
        private fun nameOf(person: JsonObject): String? =
            listOf("displayName", "name", "email").firstNotNullOfOrNull { person.text(it)?.takeIf(String::isNotBlank) }

        private val yearMonthFormat = DateTimeFormatter.ofPattern("MMM yyyy", Locale.UK)

        /** iOS `formatAllowanceDays`: a whole number, else one decimal ("2.5"). Display only. */
        internal fun days(value: Double): String =
            if (kotlin.math.abs(value - Math.rint(value)) < 0.001) Math.rint(value).toLong().toString() else String.format(Locale.UK, "%.1f", value)

        private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

        /** The hero from the rulebook's answer, as iOS `AnnualLeavePolicy.usageSummary` reads it (display only). */
        internal fun balance(balance: LeaveBalance): BalanceUi = when (balance) {
            LeaveBalance.HolidaysMissing -> BalanceUi.HolidaysMissing
            LeaveBalance.AdjustmentsFailed -> BalanceUi.AdjustmentsFailed
            is LeaveBalance.Shown -> {
                val b = balance.balance
                val hasAllowance = (b["hasAllowance"] as? JsonPrimitive)?.content == "true"
                val remaining = b.number("remaining")
                val adjustment = b.number("adjustmentDays") ?: 0.0
                val carried = b.number("carriedForward") ?: 0.0
                val start = b.text("startDayKey")?.let { runCatching { LocalDate.parse(it).format(yearMonthFormat) }.getOrNull() }
                val end = b.text("endDayKey")?.let { runCatching { LocalDate.parse(it).format(yearMonthFormat) }.getOrNull() }
                BalanceUi.Shown(BalanceHero(
                    yearLabel = if (start != null && end != null) "$start – $end" else "—",
                    hasAllowance = hasAllowance,
                    headline = days(if (hasAllowance) remaining ?: 0.0 else b.number("usedThisYear") ?: 0.0),
                    over = hasAllowance && (remaining ?: 0.0) < -0.001,
                    taken = days(b.number("shownTaken") ?: 0.0),
                    pending = days(b.number("shownPending") ?: 0.0),
                    allowance = if (hasAllowance && kotlin.math.abs(adjustment) <= 0.001) days(b.number("allowanceBeforeAdjustments") ?: 0.0) else null,
                    carried = if (hasAllowance && carried > 0.001) days(carried) else null,
                    adjusted = if (hasAllowance) balance.adjustmentLabel else null,
                    notes = listOf("proRata", "notCounted", "noAllowance").mapNotNull { balance.notes.text(it)?.ifBlank { null } },
                ))
            }
        }

        private fun day(key: String?): String = key?.let { runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull() } ?: ""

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
