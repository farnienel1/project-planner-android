package us.projectplanner.android.ui.switchorg

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.MembershipList
import us.projectplanner.android.data.MembershipRow
import us.projectplanner.android.data.OrganizationMemberships
import us.projectplanner.android.data.OrganizationSwitcher
import us.projectplanner.android.data.ReadRetries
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
    /** The server did not say which companies the person belongs to ([MembershipList.Ready.complete]): no [rows] is then not "none". */
    val notRead: Boolean = false,
)

/**
 * iOS `SwitchOrganisationView`: the companies the person belongs to ([OrganizationMemberships], known ones painted
 * first), and a tap starts the switch through [OrganizationSwitcher] (iOS `queueOrganizationSwitch`). Online only: the
 * rulebook's `offlineAvailability("account.switch_organization")`. Every decision is a rulebook answer; this only
 * draws them.
 */
@HiltViewModel
class SwitchOrganisationViewModel internal constructor(
    private val memberships: OrganizationMemberships,
    /** [OrganizationSwitcher.request]. */
    private val request: suspend (uid: String, organizationId: String) -> SwitchCheck,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    private val unread: UnreadSwitchRefusal,
    /** [ReadRetries.asked]. */
    asked: Flow<Unit> = emptyFlow(),
) : ViewModel() {
    @Inject constructor(
        memberships: OrganizationMemberships, switcher: OrganizationSwitcher, offlineGate: OfflineGate, connectivity: Connectivity, unread: UnreadSwitchRefusal, retries: ReadRetries,
    ) : this(memberships, switcher::request, offlineGate, connectivity, unread, retries.asked)

    private val state = MutableStateFlow(SwitchOrganisationUi())
    val ui: StateFlow<SwitchOrganisationUi> = state.asStateFlow()

    private var uid: String? = null
    private var openName: String? = null
    private var excluded: String? = null
    private var loading: Job? = null
    private var visit: String? = null

    /** The page is in sight, so a refusal is read there ([left]). */
    private var onScreen = false

    /** The switch being asked about ([choose]). */
    private var asking: Job? = null
    private var online = true

    init {
        // Try again on the rules' own page over the app is enough for this list too.
        viewModelScope.launch { asked.collect { if (state.value.rulesUnavailable) refresh() } }
    }

    /**
     * Starts the page. [activeOrganizationId] / [activeName]: the organisation open now (or the gate's).
     * [excludedOrganizationId]: left off the list (iOS `excludedOrganizationId`, the deactivated gate's company).
     * [visit]: kept by the page while it is open, so a turned phone changes nothing: a refusal stays to be read, and the
     * row being switched to keeps its spinner.
     */
    fun open(visit: String, uid: String, activeOrganizationId: String?, activeName: String?, excludedOrganizationId: String? = null) {
        onScreen = true
        if (this.visit == visit) return
        this.visit = visit
        // Shown again (a gate's sheet reopened): read the list again, as iOS `.task` does on every appearance.
        if (this.uid != null) {
            // One switch at a time, as iOS (`isSwitchingOrganization`): one still being asked about keeps its row.
            state.value = state.value.copy(switchingId = state.value.switchingId.takeIf { asking?.isActive == true }, error = null, refusal = null)
            return reload(paintKnown = false)
        }
        this.uid = uid
        openName = activeName
        excluded = excludedOrganizationId?.trim()?.ifEmpty { null }
        state.value = state.value.copy(activeOrganizationId = activeOrganizationId)
        viewModelScope.launch {
            connectivity.isOnline.collectLatest { isOnline ->
                online = isOnline
                askGate(isOnline)
            }
        }
        reload(paintKnown = true)
    }

    /** [visit]'s page has gone: a refusal still to come is said over the app ([UnreadSwitchRefusal]), as the iPhone's alert is. */
    fun left(visit: String) {
        if (this.visit == visit) onScreen = false
    }

    /** Which of the page's two rulebook questions had no answer: either one leaves the page without its rows. */
    private var gateUnanswered = false
    private var listUnanswered = false

    private suspend fun askGate(isOnline: Boolean) {
        val gate = offlineGate.gate(SWITCH_ACTION, isOnline)
        gateUnanswered = gate == ActionGate.RulesUnavailable
        state.value = state.value.copy(offlineMessage = (gate as? ActionGate.Disabled)?.message, rulesUnavailable = gateUnanswered || listUnanswered)
    }

    /**
     * iOS pull to refresh (`.refreshable { await reloadMemberships() }`), and Try again: the list is read again, the indicator
     * shows meanwhile. A question the rulebook had no answer for is put to it again.
     */
    fun refresh() = reload(paintKnown = false, pulled = true)

    private fun reload(paintKnown: Boolean, pulled: Boolean = false) {
        val uid = uid ?: return
        val active = state.value.activeOrganizationId
        loading?.cancel()
        // A reload that replaces a pulled one still ends the indicator when it finishes.
        if (pulled) state.value = state.value.copy(refreshing = true)
        loading = viewModelScope.launch {
            state.value = state.value.copy(error = null, refusal = null)
            if (gateUnanswered) askGate(online)
            if (paintKnown) {
                (memberships.known(uid, active, openName) as? MembershipList.Ready)?.let { known ->
                    excluding(known.rows).takeIf { it.isNotEmpty() }
                        ?.let { state.value = state.value.copy(rows = it, text = known.text) }
                }
            }
            val list = memberships.load(uid, active, openName)
            listUnanswered = list is MembershipList.RulesUnavailable
            state.value = when (list) {
                is MembershipList.Ready -> state.value.copy(rows = excluding(list.rows), text = list.text, rulesUnavailable = gateUnanswered, refreshing = false, notRead = !list.complete)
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
        unread.read()
        asking = viewModelScope.launch {
            val check = request(uid, row.id)
            if (!onScreen && check !is SwitchCheck.Allowed) unread.say(uid, check)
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
