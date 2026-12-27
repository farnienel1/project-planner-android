package us.projectplanner.android.ui.switchorg

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.MembershipList
import us.projectplanner.android.data.OrganizationMemberships
import us.projectplanner.android.data.ReadRetries
import javax.inject.Inject

/**
 * Whether the person belongs to a company other than the gate's (iOS `AccountDeactivatedView.reloadOtherOrganisations`,
 * `OrganizationDeletedView` `hasAnotherOrganisation`): decides whether the gate offers Switch organisation. Null while
 * loading; false without a rulebook answer (the gate still offers Sign Out), until one comes on Try again.
 */
@HiltViewModel
class OtherOrganisationsViewModel @Inject constructor(
    private val memberships: OrganizationMemberships,
    retries: ReadRetries,
) : ViewModel() {
    private val state = MutableStateFlow<Boolean?>(null)
    val hasOther: StateFlow<Boolean?> = state.asStateFlow()

    private var loading: Job? = null
    private var again: () -> Unit = {}

    init {
        // "None" is also what is said without a rulebook answer, so it is asked again on Try again.
        viewModelScope.launch { retries.asked.collect { if (state.value == false) again() } }
    }

    /** Reads the list again; a read still running is cancelled first (as [SwitchOrganisationViewModel]'s reload). */
    fun load(uid: String, gateOrganizationId: String) {
        again = { load(uid, gateOrganizationId) }
        loading?.cancel()
        loading = viewModelScope.launch {
            val known = memberships.known(uid, gateOrganizationId, null)
            if (known is MembershipList.Ready && memberships.hasAnotherToOpen(known, gateOrganizationId)) state.value = true
            state.value = memberships.belongsElsewhere(uid, gateOrganizationId)
        }
    }
}
