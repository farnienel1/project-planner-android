package us.projectplanner.android.ui.switchorg

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.MembershipList
import us.projectplanner.android.data.MembershipRow
import us.projectplanner.android.data.OrganizationMemberships
import us.projectplanner.android.data.OrganizationSwitcher
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.OrganizationSwitcherText
import javax.inject.Inject

/** What the Switch organisation page shows. */
data class SwitchOrganisationUi(
    /** Null while the first list is loading. The rulebook's `organizationSwitcherRows`, in its order. */
    val rows: List<MembershipRow>? = null,
    /** The rulebook's `ORGANIZATION_SWITCHER_TEXT` (the Trial / Locked pills, "Active"), with the rows. */
    val text: OrganizationSwitcherText? = null,
    val rulesUnavailable: Boolean = false,
    /** The organisation open now (the "Active" row), if any. */
    val activeOrganizationId: String? = null,
    /** The row being switched to (its spinner). */
    val switchingId: String? = null,
    /** iOS `errorMessage` under the list. */
    @StringRes val error: Int? = null,
    /** The rulebook's own words for a refusal (a locked company, a second trial, no subscription); shown as [error] is. */
    val refusal: String? = null,
    /** The rulebook's online-only message while offline (iOS `.onlineOnly`); rows can't be tapped. */
    val offlineMessage: String? = null,
    /** A pull to refresh is reading the list again (the pull indicator). */
    val refreshing: Boolean = false,
)

/**
 * iOS `SwitchOrganisationView`: the companies the person belongs to ([OrganizationMemberships], known ones painted
 * first), and a tap starts the switch through [OrganizationSwitcher] (iOS `queueOrganizationSwitch`). Online only: the
 * rulebook's `offlineAvailability("account.switch_organization")`. Every decision is a rulebook answer; this only
 * draws them.
 */
@HiltViewModel
class SwitchOrganisationViewModel @Inject constructor(
    private val memberships: OrganizationMemberships,
    private val switcher: OrganizationSwitcher,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
) : ViewModel() {
    private val state = MutableStateFlow(SwitchOrganisationUi())
    val ui: StateFlow<SwitchOrganisationUi> = state.asStateFlow()

    private var uid: String? = null
    private var openName: String? = null
    private var excluded: String? = null
    private var loading: Job? = null
    private var online = true

    /**
     * Starts the page. [activeOrganizationId] / [activeName]: the organisation open now (or the gate's).
     * [excludedOrganizationId]: left off the list (iOS `excludedOrganizationId`, the deactivated gate's company).
     */
    fun open(uid: String, activeOrganizationId: String?, activeName: String?, excludedOrganizationId: String? = null) {
        // Shown again (a gate's sheet reopened): read the list again, as iOS `.task` does on every appearance.
        if (this.uid != null) {
            state.value = state.value.copy(switchingId = null, error = null, refusal = null)
            return reload(paintKnown = false)
        }
        this.uid = uid
        openName = activeName
        excluded = excludedOrganizationId?.trim()?.ifEmpty { null }
        state.value = state.value.copy(activeOrganizationId = activeOrganizationId)
        viewModelScope.launch {
            connectivity.isOnline.collectLatest { isOnline ->
                online = isOnline
                val gate = offlineGate.gate(SWITCH_ACTION, isOnline)
                state.value = when (gate) {
                    ActionGate.Enabled -> state.value.copy(offlineMessage = null)
                    is ActionGate.Disabled -> state.value.copy(offlineMessage = gate.message)
                    ActionGate.RulesUnavailable -> state.value.copy(rulesUnavailable = true)
                }
            }
        }
        reload(paintKnown = true)
    }

    /** iOS pull to refresh (`.refreshable { await reloadMemberships() }`): the list is read again, the indicator shows meanwhile. */
    fun refresh() = reload(paintKnown = false, pulled = true)

    private fun reload(paintKnown: Boolean, pulled: Boolean = false) {
        val uid = uid ?: return
        val active = state.value.activeOrganizationId
        loading?.cancel()
        // A reload that replaces a pulled one still ends the indicator when it finishes.
        if (pulled) state.value = state.value.copy(refreshing = true)
        loading = viewModelScope.launch {
            state.value = state.value.copy(error = null, refusal = null)
            if (paintKnown) {
                (memberships.known(uid, active, openName) as? MembershipList.Ready)?.let { known ->
                    excluding(known.rows).takeIf { it.isNotEmpty() }
                        ?.let { state.value = state.value.copy(rows = it, text = known.text) }
                }
            }
            state.value = when (val list = memberships.load(uid, active, openName)) {
                is MembershipList.Ready -> state.value.copy(rows = excluding(list.rows), text = list.text, refreshing = false)
                MembershipList.RulesUnavailable -> state.value.copy(rulesUnavailable = true, refreshing = false)
            }
        }
    }

    /** iOS `excluding`: the excluded company is left off (the comparison is the rulebook's `organizationIdsMatch`). */
    private suspend fun excluding(rows: List<MembershipRow>): List<MembershipRow> {
        val id = excluded ?: return rows
        return rows.filterNot { memberships.sameOrganization(it.id, id) }
    }

    /** A tap on [row]: iOS `switchToOrganisation`. The session reopens in that organisation, or the refusal is shown. */
    fun choose(row: MembershipRow) {
        val uid = uid ?: return
        val s = state.value
        if (s.switchingId != null || s.offlineMessage != null || !online || !row.canBeChosen()) return
        state.value = s.copy(switchingId = row.id, error = null, refusal = null)
        viewModelScope.launch {
            val check = switcher.request(uid, row.id)
            state.value = state.value.copy(
                // Allowed: the app root reopens the session and this page leaves the screen; the spinner stays.
                switchingId = if (check is SwitchCheck.Allowed) row.id else null,
                error = errorFor(check),
                refusal = (check as? SwitchCheck.Refused)?.message,
            )
        }
    }

    companion object {
        /** The rulebook's `OFFLINE_ACTIONS` id for switching (`onlineOnly`). */
        const val SWITCH_ACTION = "account.switch_organization"

        @StringRes
        fun errorFor(check: SwitchCheck): Int? = when (check) {
            is SwitchCheck.Allowed, is SwitchCheck.Refused -> null
            SwitchCheck.NotFound -> R.string.switch_org_not_found
            SwitchCheck.NotAMember -> R.string.switch_org_not_a_member
            SwitchCheck.Unreadable -> R.string.account_unreadable
            SwitchCheck.RulesUnavailable -> R.string.engine_failed
        }
    }
}

/**
 * iOS `canEnter` and `!isCurrent`: not the open company, and the rulebook's `canEnter` (`organizationSwitcherRows`: the
 * trial is not blocked and `hasAccess`). Another company opens with the rights `organizationSessionProfile` gives (P46).
 */
fun MembershipRow.canBeChosen(): Boolean = !isOpen && canEnter
