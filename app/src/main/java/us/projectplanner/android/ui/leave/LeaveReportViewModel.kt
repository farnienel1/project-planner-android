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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.data.LeaveReportData
import us.projectplanner.android.data.LeaveReportState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.platformConfigAppPath
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.PlatformConfigSnapshot
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject

/** One approved leave row of the report: "11 Dec 2026 – 15 Dec 2026" and its days in the rulebook's words ("3 days"). */
data class ReportRow(val id: String, val dates: String, val daysText: String)

/** One leave year pill: "2026" for a calendar year, else "2026/27". */
data class ReportYear(val startDayKey: String, val title: String)

/** The Annual leave report: shown, or not an account on the viewer's Team list. */
sealed interface LeaveReportPage {
    data object NotOnTeam : LeaveReportPage
    /** Their leave settings in this company, which is not their own, could not be read: the rulebook's [message], no days. */
    data class DetailsNotRead(val message: String) : LeaveReportPage
    data class Shown(
        val name: String,
        val email: String?,
        val years: List<ReportYear>,
        val selected: ReportYear?,
        /** The year's total in the rulebook's words, "3 days" (`leaveDaysText`). */
        val totalText: String,
        val rows: List<ReportRow>,
        /** Some bank holidays of the year could not be loaded, so the days were counted without them. The page says nothing of it (#95). */
        val holidaysMissing: Boolean = false,
    ) : LeaveReportPage
}

/** The Annual leave report (iOS `HolidayReportView`), read only. Every figure is [LeaveReportData]'s. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LeaveReportViewModel @Inject constructor(private val config: PlatformConfigRepository) : ViewModel(), StartsAgain {
    private val source = MutableStateFlow<Pair<LeaveReportData, String>?>(null)
    private val year = MutableStateFlow<String?>(null)

    val ui: StateFlow<PageState<LeaveReportPage>> = combine(source, year) { s, y -> s to y }
        .flatMapLatest { (s, y) -> s?.first?.state(s.second, y) ?: flowOf(LeaveReportState.Loading) }
        .map(::present)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, userId: String) {
        if (source.value != null) return
        val engine = shared.engine
        val platformConfig = flow { emit(engine.platformConfigAppPath()) }
            .flatMapLatest { path ->
                // No path from the rules: no config to read (the switches read as off after the wait).
                if (path.isNullOrBlank()) flowOf(PlatformConfigSnapshot(null, fromCache = false, failed = false)) else config.configSnapshots(path)
            }
        // The organisation region's bank holidays (`bankHolidaysForRegion`), as Annual leave's: the report waits for
        // the chosen year's, then counts with them (iOS `OrganizationBankHolidays.dayKeys`).
        source.value = LeaveReportData(engine, shared.organization(session), shared.listener, session, platformConfig, shared.bankHolidays, viewModelScope) to userId
    }

    fun selectYear(startDayKey: String) {
        year.value = startDayKey
    }

    /** iOS `HolidayReportView`: `selectedYearStart` is the view's own (nil: the current leave year). */
    override fun startAgain() {
        year.value = null
    }

    companion object {
        /** "2026" when the leave year starts on 1 January, else "2026/27" (iOS `yearTitle`, display only). */
        internal fun yearTitle(year: JsonObject): ReportYear? {
            val start = year.text("startDayKey") ?: return null
            val end = year.text("endDayKey") ?: return null
            val title = if (start.endsWith("-01-01")) start.take(4) else "${start.take(4)}/${end.drop(2).take(2)}"
            return ReportYear(start, title)
        }

        internal fun present(state: LeaveReportState): PageState<LeaveReportPage> = when (state) {
            LeaveReportState.Loading -> PageState.Loading
            LeaveReportState.RulesUnavailable -> PageState.RulesUnavailable
            LeaveReportState.NotOnTeam -> PageState.Ready(LeaveReportPage.NotOnTeam)
            is LeaveReportState.Unread -> PageState.RecordUnread(state.why)
            is LeaveReportState.DetailsNotRead -> PageState.Ready(LeaveReportPage.DetailsNotRead(state.message))
            is LeaveReportState.Ready -> run {
                val report = state.report
                val years = state.years.map { yearTitle(it) ?: return@run PageState.RulesUnavailable }
                val rows = (report?.get("rows") as? JsonArray).orEmpty().mapIndexed { i, item ->
                    val row = item as? JsonObject ?: return@run PageState.RulesUnavailable
                    val start = AnnualLeaveViewModel.day(row.text("startDayKey") ?: return@run PageState.RulesUnavailable)
                    val end = AnnualLeaveViewModel.day(row.text("endDayKey") ?: return@run PageState.RulesUnavailable)
                    ReportRow(row.text("id").orEmpty(), "$start – $end", state.rowDaysTexts.getOrNull(i) ?: return@run PageState.RulesUnavailable)
                }
                PageState.Ready(
                    LeaveReportPage.Shown(
                        name = AnnualLeaveViewModel.nameOf(state.user).orEmpty(),
                        email = state.user.text("email")?.takeIf(String::isNotBlank),
                        years = years,
                        selected = state.selected?.let(::yearTitle),
                        totalText = state.totalText,
                        rows = rows,
                        holidaysMissing = state.holidaysMissing,
                    ),
                    offline = state.failedSources > 0,
                    unread = state.unread,
                )
            }
        }
    }
}
