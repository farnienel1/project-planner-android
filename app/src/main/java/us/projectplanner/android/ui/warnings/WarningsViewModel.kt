package us.projectplanner.android.ui.warnings

import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.ClashApprovals
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.NoticeCards
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WarningDismissals
import us.projectplanner.android.data.WarningRow
import us.projectplanner.android.data.WarningsData
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.data.WarningsWords
import us.projectplanner.android.rulebook.WarningSeverityCounts
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.ui.schedule.PageVisit
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.schedule.askedWhileShown
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

sealed interface WarningsUi {
    data object Loading : WarningsUi

    /**
     * "Couldn't load the rules — try again", with [detail] naming the input or rule that failed in developer words
     * (the small "Details" line), so the owner can say what broke without a device log.
     */
    data class RulesUnavailable(val detail: String? = null) : WarningsUi

    /** Not an admin or manager (`canViewStaffWarnings` false). */
    data object Locked : WarningsUi

    data class Ready(
        /** Clash cards, qualification, unverified-account and material cut-off rows, sorted together by `sortWarningsByDate`. */
        val active: List<WarningRow>,
        val approved: List<ClashCard>,
        /** "oldest" or "newest". */
        val direction: String,
        val fallbackNotice: String?,
        val offline: Boolean,
        /** "Approve for weekly report" and "Un-approve" (`offlineAvailability('approvals.clash')`). */
        val approveGate: ActionGate = ActionGate.Enabled,
        /** Active clashes whose approve is running: their button spins and waits. */
        val approving: Set<String> = emptySet(),
        /** The approved clash being un-approved (iOS `unapprovingKey`): its button spins, the others wait. */
        val unapproving: String? = null,
        /** The checks that could not run this time ([WarningsState.Ready.skipped]): the page says so. */
        val skipped: List<String> = emptyList(),
        /** The checks still loading their own inputs ([WarningsState.Ready.waiting]): "–" on their chips meanwhile. */
        val waiting: List<String> = emptyList(),
        /**
         * The hero's figures (`warningSeverityCounts` over [active], [WarningsState.Ready.counts]). Null only in a list
         * made without them (tests): the hero then shows [active]'s size and no High / Medium / Low.
         */
        val counts: WarningSeverityCounts? = null,
        /** The rulebook's legend and empty-state words ([WarningsState.Ready.words]); null: the page's own copies. */
        val words: WarningsWords? = null,
        /** The rulebook's cards for the rows other than clashes ([WarningsState.Ready.cards]); a row with none is listed plainly. */
        val cards: NoticeCards = NoticeCards(),
        /** Dismiss (`offlineAvailability(`[WarningDismissals.DISMISS_ACTION]`)`). */
        val dismissGate: ActionGate = ActionGate.Enabled,
        /** The expired qualifications being dismissed, by card key: "Dismissing…" on their button. */
        val dismissing: Set<String> = emptySet(),
    ) : WarningsUi {
        /** The hero's and the All chip's figure: the rulebook's total, else the rows listed. */
        val activeCount: Int get() = counts?.total ?: active.size
    }
}

/**
 * Warnings (wave 4 slice 2, parity A34): clash cards and the rulebook's unbooked, leave, material, qualification and
 * unverified-account cards from [WarningsData], with "Approve for weekly report" and "Un-approve" ([ClashApprovals]) and
 * Dismiss on every card ([WarningDismissModel]). No trash on a clash row yet: the booking delete and
 * its notices are ready ([us.projectplanner.android.data.BookingEditor.delete]); the button is not built (known issue
 * #67). Gate:
 * `taskViewerRole` → `canViewStaffWarnings`. The sort is this person's ([WarningsSortPreference], iOS
 * `WarningsSortPreference`); the rows are sorted by the rulebook (`sortWarningsByDate`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WarningsViewModel @Inject constructor(
    private val engine: RulebookEngine,
    private val approvals: ClashApprovals,
    dismissals: WarningDismissals,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    sortStore: WarningsSortStore,
) : ViewModel(), WarningsCommands {
    private enum class Gate { Asking, Unanswered, Open, Locked }

    private val gate = MutableStateFlow(Gate.Asking)
    private val data = MutableStateFlow<WarningsData?>(null)
    private val direction = MutableStateFlow<String?>(null)
    private val unapproving = MutableStateFlow<String?>(null)
    private val approving = MutableStateFlow<Set<String>>(emptySet())
    private val sortPreference = WarningsSortPreference(engine, sortStore)
    private val _message = MutableStateFlow<WarningsMessage?>(null)
    private val ids = java.util.concurrent.atomic.AtomicLong(0)
    private var need: ((List<String>) -> Unit)? = null
    private var session: Session? = null
    private val visits = PageVisit(viewModelScope)

    /** The last list shown, for the actions (they act on what the person saw). */
    @Volatile private var shown: WarningsState.Ready? = null

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    private val approveGate = connectivity.isOnline.mapLatest { online -> offlineGate.gate(ClashApprovals.APPROVE_ACTION, online) }

    private val dismissGate = connectivity.isOnline.mapLatest { online -> offlineGate.gate(WarningDismissals.DISMISS_ACTION, online) }

    private val dismissModel = WarningDismissModel(
        dismissals,
        message = { kind, text -> messageOf(kind, text) },
        show = { _message.value = it },
        dismissed = { result, remaining -> Feedback.play(FeedbackOutcomes.warningDismissal(result, remaining)) },
        qualificationDismissed = { result -> Feedback.saved(FeedbackOutcomes.qualificationDismissal(result)) },
    )

    /** The Dismiss question on screen; null when none is open. */
    val question: StateFlow<DismissQuestion?> = dismissModel.question.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The busy states together: the approves, the un-approve and the qualification dismissals running. */
    private val busy = combine(approving, unapproving, dismissModel.busyCards) { a, u, d -> Triple(a, u, d) }

    /** The two write gates together: approving, and dismissing. */
    private val gates = combine(approveGate, dismissGate) { a, d -> a to d }

    /**
     * The warnings, and while they are shown the scan's booking days (`need("warnings", …)`): the organisation listener,
     * the midnight loop and the bookings window all stop 5 s after the page leaves the screen.
     */
    val ui: StateFlow<WarningsUi> = merge(
        combine(gate, data, direction) { g, d, s -> Triple(g, d, s) }
            .flatMapLatest { (g, d, s) ->
                when (g) {
                    Gate.Asking -> flowOf(WarningsUi.Loading)
                    Gate.Unanswered -> flowOf(WarningsUi.RulesUnavailable(WarningsDiagnostics.logged(WarningsDiagnostics.GATE)))
                    Gate.Locked -> flowOf(WarningsUi.Locked)
                    Gate.Open -> if (d == null || s == null) flowOf(WarningsUi.Loading) else {
                        combine(d.clashes(s, connectivity.isOnline, cards = true).onEach { shown = it as? WarningsState.Ready }, gates, busy) { state, g2, b -> Triple(state, g2, b) }
                            .mapLatest { (state, g2, b) -> present(state, s, g2, b) }
                    }
                }
            },
        data.flatMapLatest { d -> d?.scanWindow()?.filterNotNull() ?: emptyFlow() }.askedWhileShown<WarningsUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WarningsUi.Loading)

    /** What the last approve, un-approve or dismissal came to, until the screen has shown it. */
    val message: StateFlow<WarningsMessage?> = _message

    /** Opens Warnings for the page visit [visit] (a token the page keeps with `rememberSaveable`). */
    fun open(session: Session, shared: SessionDataViewModel, visit: String) {
        val started = visits.start(visit) {
            gate.value = Gate.Asking
            data.value = null
            direction.value = null
            shown = null
            dismissModel.reset()
        }
        if (!started) return
        this.session = session
        val scope = visits.scope
        scope.launch {
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }) {
                engine.taskViewerRole(session.userDocument)?.let { engine.canViewStaffWarnings(it) }
            }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            // This person's saved sort, else the rulebook's default (iOS `WarningsSortPreference.direction`).
            val start = sortPreference.direction(session.uid)
            if (start == null) {
                gate.value = Gate.Unanswered
                return@launch
            }
            direction.value = start
            need = { days -> shared.need("warnings", days) }
            data.value = WarningsData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, scope)) { organization, years -> shared.bankHolidays.watch(organization, years) }
            gate.value = Gate.Open
        }
    }

    /**
     * Oldest / Newest, kept for this person: the page shows the direction once it is saved (iOS shows what
     * `WarningsSortPreference.save` stored). No answer from the rulebook: the order stays as it was.
     */
    override fun sort(next: String) {
        val uid = session?.uid ?: return
        viewModelScope.launch { sortPreference.save(uid, next)?.let { direction.value = it } }
    }

    /** "Approve for weekly report" on the active clash [key] ([ClashCard.cardId]; iOS `approveClash`). */
    override fun approve(key: String) {
        val session = session ?: return
        val card = shown?.active?.firstOrNull { (it as? ClashCard)?.cardId == key } as? ClashCard ?: return
        // One approve per clash at a time (the button spins meanwhile).
        while (true) {
            val running = approving.value
            if (key in running) return
            if (approving.compareAndSet(running, running + key)) break
        }
        // The other active warnings on screen, for `allWarningsClear` (iOS counts its list after the approve).
        val remaining = shown?.active?.count { (it as? ClashCard)?.cardId != key } ?: 0
        viewModelScope.launch {
            try {
                val result = approvals.approve(session, card)
                Feedback.play(FeedbackOutcomes.clashApproval(result, remaining))
                say(WarningsActions.approveMessage(result))
            } finally {
                approving.update { it - key }
            }
        }
    }

    /** "Un-approve" on the approved clash [key] ([ClashCard.cardId]; iOS `unapproveClash`): one at a time. */
    override fun unapprove(key: String) {
        val session = session ?: return
        val state = shown ?: return
        val card = state.approved.firstOrNull { it.cardId == key } ?: return
        val decisions = state.decisions ?: return
        if (!unapproving.compareAndSet(null, key)) return
        viewModelScope.launch {
            try {
                val result = approvals.unapprove(session, card, decisions)
                // iOS `Feedback.saved(error:)`: saved → the success haptic, otherwise the refusal.
                Feedback.saved(FeedbackOutcomes.clashUnapproval(result))
                say(WarningsActions.unapproveMessage(result))
            } finally {
                unapproving.value = null
            }
        }
    }

    /** Dismiss on the card [key]: asks first, or dismisses an expired qualification straight away (iOS). */
    override fun dismiss(key: String) {
        val session = session ?: return
        val state = shown ?: return
        val (card, qualification) = dismissModel.press(state, key) ?: return
        viewModelScope.launch { dismissModel.qualification(session, card, qualification, state.cards.copy?.failed) }
    }

    /** "Keep warning". */
    override fun keepWarning() = dismissModel.keep()

    /** "Dismiss permanently". */
    override fun confirmDismiss() {
        val session = session ?: return
        viewModelScope.launch { dismissModel.confirm(session) { shown } }
    }

    /** The screen has shown the message [id] (a newer one stays). */
    override fun messageShown(id: Long) {
        _message.update { if (it?.id == id) null else it }
    }

    private suspend fun say(kind: WarningsMessageKind?) {
        _message.value = messageOf(kind ?: return)
    }

    /** [kind] with the rulebook's text: its offline words, or [text]. */
    private suspend fun messageOf(kind: WarningsMessageKind, text: String? = null): WarningsMessage {
        if (kind != WarningsMessageKind.ONLINE_ONLY) return WarningsMessage(ids.incrementAndGet(), kind, text)
        val offline = engine.offlineOnlineOnlyMessage() ?: return WarningsMessage(ids.incrementAndGet(), WarningsMessageKind.RULES_UNAVAILABLE)
        return WarningsMessage(ids.incrementAndGet(), kind, offline)
    }

    private fun present(state: WarningsState, direction: String, gates: Pair<ActionGate, ActionGate>, busy: Triple<Set<String>, String?, Set<String>>): WarningsUi =
        when (state) {
            WarningsState.Loading -> WarningsUi.Loading
            is WarningsState.RulesUnavailable -> WarningsUi.RulesUnavailable(WarningsDiagnostics.logged(state.failed))
            is WarningsState.Ready -> WarningsUi.Ready(
                active = state.active,
                approved = state.approved,
                direction = direction,
                fallbackNotice = state.fallbackNotice,
                // A failed input, or a list from this phone's cache alone (offline, or the wait for the server ran out).
                offline = state.failedSources > 0 || state.cacheOnly,
                approveGate = gates.first,
                approving = busy.first,
                unapproving = busy.second,
                skipped = WarningsDiagnostics.loggedSkipped(state.skipped),
                waiting = state.waiting,
                counts = state.counts,
                words = state.words,
                cards = state.cards,
                dismissGate = gates.second,
                dismissing = busy.third,
            )
        }
}
