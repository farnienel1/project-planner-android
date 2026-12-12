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
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.AnnualLeaveData
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.data.HolidayStatus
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
    /**
     * The manager's decision note as `parseHolidayDecisionNote` gives it, shown as "Note: …" on My leave (iOS
     * `HolidayRowView`), whatever the status: iOS's Swift-only "not pending" check is not copied (known issue #96, P159).
     * Null when there is none.
     */
    val note: String? = null,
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

/**
 * One row of the adjustments card (iOS `AnnualLeaveAdjustmentsCard`), display only. [reason] null shows "No reason
 * given", [date] null "Saving…" (iOS's words for a row with no creation time); [author] only on a Team person's page.
 */
data class AdjustmentRowUi(
    val id: String,
    val reason: String?,
    val amount: String,
    /** The amount takes days off (red), else adds them (green), as iOS colours it by the sign of the days. */
    val takesOff: Boolean,
    val date: String?,
    val author: String?,
)

/**
 * The adjustments card under the balance (iOS `AnnualLeaveAdjustmentsCard`): this leave year's adjustments, oldest first.
 * [notCounted] when the person has no paid allowance (iOS "Kept, but not counted while there is no paid allowance.").
 */
data class AdjustmentsCardUi(val notCounted: Boolean, val rows: List<AdjustmentRowUi>)

/** The balance part of My leave. */
sealed interface BalanceUi {
    /** [adjustments] null: no card (none this leave year, or not the viewer's to see), as iOS draws nothing. */
    data class Shown(val hero: BalanceHero, val adjustments: AdjustmentsCardUi? = null) : BalanceUi
    data object HolidaysMissing : BalanceUi
    data object AdjustmentsFailed : BalanceUi

    /** Waiting for the pay record, the adjustments or the bank holidays (the rest of the page is already shown). */
    data object Loading : BalanceUi

    /** The pay record (or the switch that says whether it is needed) could not be had. */
    data object PayRecordUnavailable : BalanceUi

    /** The rulebook's answer lacked a figure: "Couldn't load the rules — try again", never a made-up number. */
    data object RulesUnavailable : BalanceUi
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
        data.value = AnnualLeaveData(shared.engine, org, shared.listener, session, shared.bankHolidays, shared.platformConfigSnapshots, viewModelScope)
    }

    /** Pull to refresh: the bank holiday years that could not be had are asked for again ([AnnualLeaveData.askBankHolidaysAgain]). */
    fun askBankHolidaysAgain() {
        data.value?.askBankHolidaysAgain()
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
                days = dayCells(state.dayKinds, state.todayKey, state.bankHolidays, state.weekendDayKeys),
                yearTitle = "${day(state.yearStartKey)} – ${day(state.yearEndKey)}",
                mine = state.mine.map { row(it.record, null, it.days, it.note) },
                waiting = state.waiting.map { row(it, names[it.text("userId")] ?: names[it.text("operativeId")], state.waitingDays[it.text("id")]) },
                people = state.teamPeople.map { person -> TeamPersonRow(person.text("id").orEmpty(), nameOf(person).orEmpty(), person.text("role")) },
                teamEmptyMessage = state.teamEmptyMessage,
                teamMonthTitle = YearMonth.parse(state.teamMonthKey).format(monthFormat),
                teamLeadingBlanks = YearMonth.parse(state.teamMonthKey).atDay(1).dayOfWeek.value - 1,
                teamDays = teamCells(state),
                awayToday = state.awayToday,
                offline = state.failedSources > 0,
                balance = balance(state.balance),
                holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
            )
        }
    }

    companion object {
        internal val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        /** A user's `displayName`, a catalogue operative's `name`, else the email (as iOS's Team rows). */
        internal fun nameOf(person: JsonObject): String? =
            listOf("displayName", "name", "email").firstNotNullOfOrNull { person.text(it)?.takeIf(String::isNotBlank) }

        private val yearMonthFormat = DateTimeFormatter.ofPattern("MMM yyyy", Locale.UK)

        /** iOS `formatAllowanceDays`: a whole number, else one decimal ("2.5"). Display only. */
        internal fun days(value: Double): String =
            if (kotlin.math.abs(value - Math.rint(value)) < 0.001) Math.rint(value).toLong().toString() else String.format(Locale.UK, "%.1f", value)

        private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

        /**
         * The hero from the rulebook's answer, as iOS `AnnualLeavePolicy.usageSummary` reads it (display only). A figure
         * the answer lacks is never filled in: the balance then says the rules could not be loaded.
         */
        internal fun balance(balance: LeaveBalance): BalanceUi = when (balance) {
            LeaveBalance.HolidaysMissing -> BalanceUi.HolidaysMissing
            LeaveBalance.AdjustmentsFailed -> BalanceUi.AdjustmentsFailed
            LeaveBalance.Loading -> BalanceUi.Loading
            LeaveBalance.PayRecordUnavailable -> BalanceUi.PayRecordUnavailable
            is LeaveBalance.Shown -> hero(balance) ?: BalanceUi.RulesUnavailable
        }

        private fun hero(balance: LeaveBalance.Shown): BalanceUi.Shown? {
            val b = balance.balance
            val hasAllowance = (b["hasAllowance"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
            val headline = (if (hasAllowance) b.number("remaining") else b.number("usedThisYear")) ?: return null
            val taken = b.number("shownTaken") ?: return null
            val pending = b.number("shownPending") ?: return null
            val adjustment = b.number("adjustmentDays") ?: return null
            val carried = b.number("carriedForward") ?: return null
            val allowance = if (hasAllowance && kotlin.math.abs(adjustment) <= 0.001) days(b.number("allowanceBeforeAdjustments") ?: return null) else null
            val start = b.text("startDayKey")?.let { runCatching { LocalDate.parse(it).format(yearMonthFormat) }.getOrNull() } ?: return null
            val end = b.text("endDayKey")?.let { runCatching { LocalDate.parse(it).format(yearMonthFormat) }.getOrNull() } ?: return null
            val card = balance.adjustments.takeIf { it.isNotEmpty() }?.let { rows ->
                AdjustmentsCardUi(
                    notCounted = !hasAllowance,
                    rows = rows.map { row ->
                        AdjustmentRowUi(row.id, row.reason.ifBlank { null }, row.label, takesOff = row.days < 0, date = row.dayText, author = row.author)
                    },
                )
            }
            return BalanceUi.Shown(BalanceHero(
                yearLabel = "$start – $end",
                hasAllowance = hasAllowance,
                headline = days(headline),
                over = hasAllowance && headline < -0.001,
                taken = days(taken),
                pending = days(pending),
                allowance = allowance,
                carried = if (hasAllowance && carried > 0.001) days(carried) else null,
                adjusted = if (hasAllowance) balance.adjustmentLabel else null,
                notes = listOf("proRata", "notCounted", "noAllowance").mapNotNull { balance.notes.text(it)?.ifBlank { null } },
            ), card)
        }

        internal fun day(key: String?): String = key?.let { runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull() } ?: ""

        /** The month's cells for `leaveDayKind`'s answers (display only: the day of the month from the day key). */
        internal fun dayCells(
            dayKinds: Map<String, JsonObject>,
            todayKey: String,
            /** The region's bank holidays (day key → name), for the day's label. */
            bankHolidays: Map<String, String> = emptyMap(),
            /** The days the rulebook calls a weekend (`isWeekendDayKey`, [AnnualLeaveState.Ready.weekendDayKeys]): shading only. */
            weekendDayKeys: Set<String> = emptySet(),
        ): List<LeaveDayCell> = dayKinds.map { (key, answer) ->
            val date = LocalDate.parse(key)
            LeaveDayCell(
                dayKey = key,
                day = date.dayOfMonth,
                kind = answer.text("kind") ?: "none",
                isToday = key == todayKey,
                isWeekend = key in weekendDayKeys,
                bankHoliday = bankHolidays[key],
            )
        }

        /** The Team month's cells: who is off each day, and the rulebook's weekend days ([AnnualLeaveState.Ready.weekendDayKeys]) for shading. */
        internal fun teamCells(state: AnnualLeaveState.Ready): List<TeamDayCell> = state.teamDays.map { (key, entries) ->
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
                isWeekend = key in state.weekendDayKeys,
                bankHoliday = state.bankHolidays[key],
            )
        }

        internal fun row(record: JsonObject, name: String?, days: Double?, note: String? = null): LeaveRow {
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
                // The rulebook's note as given; no status check in Kotlin (known issue #96, P159).
                note = note,
            )
        }
    }
}
