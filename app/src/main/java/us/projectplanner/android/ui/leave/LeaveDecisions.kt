package us.projectplanner.android.ui.leave

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LeaveDecider
import us.projectplanner.android.data.LeaveDecision
import us.projectplanner.android.data.LeaveDecisionBasis
import us.projectplanner.android.data.LeaveDecisionKind
import us.projectplanner.android.data.LeaveDecisionResult
import us.projectplanner.android.data.LeaveDeciding
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/**
 * Where the decision buttons stand (iOS `.onlineOnly(isOnline:)` on the "Waiting for you" buttons and the pending-day
 * panel): [busyId] the record being decided (every button greyed out meanwhile), [blocked] the rulebook's
 * `OFFLINE_ONLINE_ONLY_MESSAGE` when offline (buttons greyed out, the words under them), [rulesUnavailable] when the
 * rulebook gave no answer for whether a decision may be made now.
 */
data class LeaveDecisionsUi(
    val busyId: String? = null,
    val blocked: String? = null,
    val rulesUnavailable: Boolean = false,
    /**
     * Which decisions each record offers this viewer ([LeaveDeciding.offers]: `leaveDecisionActions`); a null value
     * offers none. A record not answered yet is missing, and draws no buttons.
     */
    val offers: Map<String, LeaveDecisionKind?> = emptyMap(),
    /** Record ids the rulebook gave no answer for: "Couldn't load the rules — try again", asked again on Try again. */
    val undecided: Set<String> = emptySet(),
    /** What stands under the Decline sheet's reason ([LeaveDeciding.noteHint]). */
    val noteHint: String? = null,
) {
    /** A decision may be made now. */
    val enabled: Boolean get() = busyId == null && blocked == null && !rulesUnavailable
}

/** What a decision tells the person once it has its answer. */
sealed interface LeaveDecisionAlert {
    /** Saved: the pending-day panel's toast (iOS "Request approved." / "Request declined."). */
    data class Done(val approved: Boolean) : LeaveDecisionAlert

    /**
     * Saved: a cancellation was accepted and the leave removed. No words, as iOS (`HolidayView.approveRequest` plays
     * `.leaveRemoved` and shows no toast); cleared at once.
     */
    data object Removed : LeaveDecisionAlert

    /** Offline, somebody else decided or changed it first, or the server refused it: [message] the rulebook's words. */
    data class Failed(val message: String) : LeaveDecisionAlert

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : LeaveDecisionAlert
}

/**
 * The Decline sheet (iOS `HolidayView` `declineDraft`): whose request, its dates, and the optional reason typed. [seen]: the
 * request as it was shown when the sheet opened, which is what is declined (`leaveDecisionState`).
 */
data class DeclineDraft(val id: String, val name: String, val dates: String, val reason: String = "", val seen: JsonObject? = null)

/**
 * Approve, Decline, Approve Cancellation and Keep Booking on Annual leave → Team → "Waiting for you" (iOS
 * `teamRequestCard`) and the pending-day panel of a Team person's calendar (iOS
 * `OperativeAnnualLeaveCalendarView.requestPanel`). It keeps what was tapped and typed and passes it to [LeaveDeciding];
 * who may decide, what is written, the requester's notice and online only are the rulebook's, asked there.
 */
class LeaveDecisionsController(
    private val deciding: LeaveDeciding,
    private val scope: CoroutineScope,
    private val session: Session,
    /** The viewer and roster the decision is judged with ([LeaveDeciding.basis]); null without an answer. */
    private val basis: suspend () -> LeaveDecisionBasis?,
) {
    private val _ui = MutableStateFlow(LeaveDecisionsUi())
    val ui: StateFlow<LeaveDecisionsUi> = _ui.asStateFlow()

    private val _alert = MutableStateFlow<LeaveDecisionAlert?>(null)
    val alert: StateFlow<LeaveDecisionAlert?> = _alert.asStateFlow()

    private val _decline = MutableStateFlow<DeclineDraft?>(null)
    /** Non-null while the Decline sheet is open. */
    val decline: StateFlow<DeclineDraft?> = _decline.asStateFlow()

    init {
        // Whether a decision may be made now, asked again when the connection changes.
        scope.launch { deciding.connection.collectLatest { refreshBlocked() } }
    }

    private suspend fun refreshBlocked() {
        val blocked = deciding.blocked()
        val hint = deciding.noteHint()
        _ui.update {
            it.copy(
                noteHint = hint ?: it.noteHint,
                blocked = (blocked as? LeaveDecisionResult.OnlineOnly)?.message,
                rulesUnavailable = blocked == LeaveDecisionResult.RulesUnavailable,
            )
        }
    }

    /** The records last passed to [check], asked again by [retry]. */
    private var records: Map<String, JsonObject> = emptyMap()

    /**
     * Each record as it was last asked about, kept when it leaves the page: leave approved here can come back under the same id
     * as a request to cancel it, which has other buttons.
     */
    private var asked: Map<String, JsonObject> = emptyMap()

    /** Try again on "Couldn't load the rules — try again": whether a decision may be made now, and unanswered records. */
    fun retry() {
        scope.launch { refreshBlocked() }
        check(records)
    }

    /**
     * Which decisions each of [records] (id → the reader's record) offers ([LeaveDeciding.offers]), for the "Waiting for
     * you" cards and the pending-day panel (iOS `canDecide(booking)`). Asked once per record; one with no answer is
     * asked again on the next call. A record that changed is asked again (its stored answer is for the old copy).
     */
    fun check(records: Map<String, JsonObject>) {
        val changed = records.filter { (id, record) -> asked[id].let { it != null && it != record } }.keys
        this.records = records
        if (changed.isNotEmpty()) _ui.update { it.copy(offers = it.offers - changed) }
        val known = _ui.value.offers.keys
        val asks = records.filterKeys { it !in known }
        if (asks.isEmpty()) return
        asked = asked + asks
        scope.launch {
            val b = basis()
            // An answer about an older copy than the one asked about since is let go.
            val answers = asks.mapValues { (_, record) -> b?.let { deciding.offers(it, record) } }.filterKeys { asked[it] == asks[it] }
            _ui.update { ui ->
                ui.copy(
                    offers = ui.offers + answers.mapNotNull { (id, a) -> a?.let { id to it.value } },
                    undecided = ui.undecided - answers.keys + answers.filterValues { it == null }.keys,
                )
            }
        }
    }

    /** "Approve" (a pending request). */
    fun approve(id: String) = run(id, LeaveDecision.Approve)

    /** "Approve Cancellation" (a request to cancel approved leave): the record is removed. */
    fun approveCancellation(id: String) = run(id, LeaveDecision.ApproveCancellation)

    /** "Keep Booking" (refuse a request to cancel approved leave; iOS `refuseCancellation`): the leave stays approved. */
    fun keepBooking(id: String) = run(id, LeaveDecision.KeepBooking)

    /** The pending-day panel's "Decline" (iOS `declinePending`: no reason asked). */
    fun declineNow(id: String) = run(id, LeaveDecision.Decline())

    /** "Waiting for you" › "Decline": the sheet with an optional reason (iOS `declineDraft`). */
    fun openDecline(id: String, name: String, dates: String) {
        _decline.value = DeclineDraft(id, name, dates, seen = records[id])
    }

    fun changeReason(reason: String) = _decline.update { it?.copy(reason = reason) }

    fun cancelDecline() {
        _decline.value = null
    }

    /**
     * The sheet's "Decline": declines with the reason typed (blank clears the note, the rulebook's rule). The sheet stays, its
     * button grey, until the answer is here ([run]): the reason typed is not lost with a decision that was not saved.
     */
    fun confirmDecline() {
        val draft = _decline.value ?: return
        run(draft.id, LeaveDecision.Decline(draft.reason), draft.seen)
    }

    fun alertShown() {
        _alert.value = null
    }

    /** The page closed: the Decline sheet and "Request approved." go with it; why a decision was not saved is still told. */
    fun startAgain() {
        visit++
        cancelDecline()
        _alert.update { it.takeUnless { said -> said is LeaveDecisionAlert.Done } }
    }

    /** Counts the page's visits: "Request approved." is said on the one it was tapped on, or not at all. */
    private var visit = 0

    /** [seen]: the record as the person saw it when they tapped (`leaveDecisionState`: other days are shown first). */
    private fun run(id: String, decision: LeaveDecision, seen: JsonObject? = records[id]) {
        if (!_ui.value.enabled) return
        val tapped = visit
        _ui.update { it.copy(busyId = id) }
        scope.launch {
            // Runs to its end even if the page closes, so a decision is never left half made.
            val result = try {
                withContext(NonCancellable) {
                    val b = basis() ?: return@withContext LeaveDecisionResult.RulesUnavailable
                    deciding.decide(session, b, id, decision, seen)
                }
            } finally {
                _ui.update { it.copy(busyId = null) }
            }
            Feedback.play(feedback(result, decision))
            // Declined, or no longer to be decided as it was shown: the sheet has nothing left to ask.
            if (result == LeaveDecisionResult.Saved || result is LeaveDecisionResult.Closed) _decline.update { open -> open.takeUnless { it?.id == id } }
            val said = alertFor(result, decision)
            if (visit == tapped || said !is LeaveDecisionAlert.Done) _alert.value = said
        }
    }

    companion object {
        /**
         * iOS `Feedback.play(result, success:)`: `.leaveApproved`, `.leaveDeclined` (also Keep Booking, iOS
         * `refuseCancellation`), `.leaveRemoved`; a refusal's sound otherwise.
         */
        internal fun feedback(result: LeaveDecisionResult, decision: LeaveDecision): FeedbackEvent? = when (result) {
            LeaveDecisionResult.Saved -> when (decision) {
                LeaveDecision.Approve -> FeedbackEvent.LEAVE_APPROVED
                is LeaveDecision.Decline, LeaveDecision.KeepBooking -> FeedbackEvent.LEAVE_DECLINED
                LeaveDecision.ApproveCancellation -> FeedbackEvent.LEAVE_REMOVED
            }
            else -> FeedbackEvent.ACTION_REFUSED
        }

        internal fun alertFor(result: LeaveDecisionResult, decision: LeaveDecision): LeaveDecisionAlert = when (result) {
            LeaveDecisionResult.Saved -> when (decision) {
                LeaveDecision.ApproveCancellation -> LeaveDecisionAlert.Removed
                LeaveDecision.Approve -> LeaveDecisionAlert.Done(approved = true)
                is LeaveDecision.Decline, LeaveDecision.KeepBooking -> LeaveDecisionAlert.Done(approved = false)
            }
            LeaveDecisionResult.RulesUnavailable -> LeaveDecisionAlert.RulesUnavailable
            is LeaveDecisionResult.OnlineOnly -> LeaveDecisionAlert.Failed(result.message)
            is LeaveDecisionResult.Closed -> LeaveDecisionAlert.Failed(result.message)
            is LeaveDecisionResult.Failed -> LeaveDecisionAlert.Failed(result.message)
        }
    }
}

/** The decisions of the page it is opened on (Annual leave's Team page, or a Team person's leave page). */
@HiltViewModel
class LeaveDecisionsViewModel @Inject constructor(private val decider: LeaveDecider) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val _controller = MutableStateFlow<LeaveDecisionsController?>(null)
    /** Null until the page is open. */
    val controller: StateFlow<LeaveDecisionsController?> = _controller.asStateFlow()

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    @OptIn(ExperimentalCoroutinesApi::class)
    override val failed: Flow<LateReason?>
        get() = _controller.flatMapLatest { it?.alert ?: flowOf(null) }.map { alert ->
            when (alert) {
                is LeaveDecisionAlert.Failed -> LateReason.Words(alert.message)
                LeaveDecisionAlert.RulesUnavailable -> LateReason.NoRules()
                is LeaveDecisionAlert.Done, LeaveDecisionAlert.Removed, null -> null
            }
        }

    override fun failedTold() {
        _controller.value?.alertShown()
    }

    /** iOS `HolidayView.declineDraft` and the calendar's toast: the view's own. */
    override fun startAgain() {
        _controller.value?.startAgain()
    }

    fun open(session: Session, shared: SessionDataViewModel) {
        if (_controller.value != null) return
        val org = shared.organization(session)
        _controller.value = LeaveDecisionsController(decider, viewModelScope, session) { decider.basis(session, org) }
    }
}
