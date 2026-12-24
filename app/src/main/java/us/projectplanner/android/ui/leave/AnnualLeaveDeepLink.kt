package us.projectplanner.android.ui.leave

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A notice asked for Annual leave's Team page (`annualLeavePending`, `annualLeavePerson`; iOS `openHoliday` with
 * `showRequests`, `HolidayView.onAppear`). Taken once by the page when it shows. Whether the person has a Team page stays
 * the page's own answer (`AnnualLeaveState.teamVisible`): without one, My leave shows. Navigation only, kept in memory.
 */
internal object AnnualLeaveDeepLink {
    private val asked = MutableStateFlow(false)
    val team: StateFlow<Boolean> = asked.asStateFlow()

    fun showTeam() {
        asked.value = true
    }

    fun take() {
        asked.value = false
    }
}
