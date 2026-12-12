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
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.PersonLeaveData
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.time.YearMonth
import javax.inject.Inject

/** A Team person's leave page: shown, or not on the viewer's Team list. */
sealed interface PersonLeavePage {
    data object NotOnTeam : PersonLeavePage
    data class Shown(
        val id: String,
        val name: String,
        /** The stored email (iOS shows "Role · email"; the role hint is Swift-only, proposal P20). */
        val email: String?,
        /** The leave report can be opened (an account the viewer may see the leave history of: [PersonLeaveState.Ready.canOpenReport]). */
        val canOpenReport: Boolean,
        val monthTitle: String,
        val leadingBlanks: Int,
        val days: List<LeaveDayCell>,
        val records: List<LeaveRow>,
        /** Some bank holidays of the month or the records could not be loaded, so they are not counted: a notice. */
        val holidaysMissing: Boolean = false,
        /**
         * The person's balance hero (iOS `AnnualLeaveBalanceHero` on `OperativeAnnualLeaveCalendarView`), or why it is not
         * shown; formatted as My leave's ([AnnualLeaveViewModel.balance]). Null shows nothing.
         */
        val balance: BalanceUi? = null,
    ) : PersonLeavePage
}

/** A Team person's leave calendar (iOS `OperativeAnnualLeaveCalendarView`), read only. Every answer is [PersonLeaveData]'s. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PersonLeaveViewModel @Inject constructor() : ViewModel() {
    private val source = MutableStateFlow<Pair<PersonLeaveData, String>?>(null)
    private val monthOffset = MutableStateFlow(0)

    val ui: StateFlow<PageState<PersonLeavePage>> = combine(source, monthOffset) { s, m -> s to m }
        .flatMapLatest { (s, m) -> s?.first?.state(s.second, m) ?: flowOf(PersonLeaveState.Loading) }
        .map(::present)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    fun open(session: Session, shared: SessionDataViewModel, personId: String) {
        if (source.value != null) return
        // The organisation region's bank holidays (`bankHolidaysForRegion`), as Annual leave's: the page shows at once
        // and is counted again as they arrive (iOS `OperativeAnnualLeaveCalendarView`). `platformConfig/app` gives the
        // `privatePay` switch for the balance's pay record, as My leave reads it.
        source.value = PersonLeaveData(
            shared.engine, shared.organization(session), shared.listener, session, shared.bankHolidays, shared.platformConfigSnapshots, viewModelScope,
        ) to personId
    }

    fun moveMonth(by: Int) {
        monthOffset.value += by
    }

    companion object {
        internal fun present(state: PersonLeaveState): PageState<PersonLeavePage> = when (state) {
            PersonLeaveState.Loading -> PageState.Loading
            PersonLeaveState.RulesUnavailable -> PageState.RulesUnavailable
            PersonLeaveState.NotOnTeam -> PageState.Ready(PersonLeavePage.NotOnTeam)
            is PersonLeaveState.Ready -> {
                val month = YearMonth.parse(state.monthKey)
                PageState.Ready(
                    PersonLeavePage.Shown(
                        id = state.person.text("id").orEmpty(),
                        name = AnnualLeaveViewModel.nameOf(state.person).orEmpty(),
                        email = state.person.text("email")?.takeIf(String::isNotBlank),
                        canOpenReport = state.canOpenReport,
                        monthTitle = month.format(AnnualLeaveViewModel.monthFormat),
                        leadingBlanks = month.atDay(1).dayOfWeek.value - 1,
                        days = AnnualLeaveViewModel.dayCells(state.dayKinds, state.todayKey, state.bankHolidays, state.weekendDayKeys),
                        records = state.records.map { AnnualLeaveViewModel.row(it.record, null, it.days) },
                        holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
                        balance = AnnualLeaveViewModel.balance(state.balance),
                    ),
                    offline = state.failedSources > 0,
                )
            }
        }
    }
}
