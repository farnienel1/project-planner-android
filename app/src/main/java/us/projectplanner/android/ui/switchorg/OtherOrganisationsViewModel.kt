package us.projectplanner.android.ui.switchorg

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.MembershipList
import us.projectplanner.android.data.OrganizationMemberships
import javax.inject.Inject

/**
 * Whether the person belongs to a company other than the gate's (iOS `AccountDeactivatedView.reloadOtherOrganisations`,
 * `OrganizationDeletedView` `hasAnotherOrganisation`): decides whether the gate offers Switch organisation. Null while
 * loading; false without a rulebook answer (the gate still offers Sign Out).
 */
@HiltViewModel
class OtherOrganisationsViewModel @Inject constructor(
    private val memberships: OrganizationMemberships,
) : ViewModel() {
    private val state = MutableStateFlow<Boolean?>(null)
    val hasOther: StateFlow<Boolean?> = state.asStateFlow()

    fun load(uid: String, gateOrganizationId: String) {
        viewModelScope.launch {
            val known = memberships.known(uid, gateOrganizationId, null)
            if (known is MembershipList.Ready && others(known, gateOrganizationId)) state.value = true
            val full = memberships.load(uid, gateOrganizationId, null)
            state.value = full is MembershipList.Ready && others(full, gateOrganizationId)
        }
    }

    private suspend fun others(list: MembershipList.Ready, gateOrganizationId: String): Boolean =
        list.rows.any { !memberships.sameOrganization(it.id, gateOrganizationId) }
}
