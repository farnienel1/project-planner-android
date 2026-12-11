package us.projectplanner.android.ui.warnings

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
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.data.ClashApprovals
import us.projectplanner.android.data.ClashBooking
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.WarningRow
import us.projectplanner.android.data.WarningsData
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingRemoveAction
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.ui.booking.BookingDeleteWarning
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.schedule.MyScheduleEditing
import us.projectplanner.android.ui.schedule.PageVisit
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.schedule.askedWhileShown
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

sealed interface WarningsUi {
    data object Loading : WarningsUi
    data object RulesUnavailable : WarningsUi

    /** Not an admin or manager (`canViewStaffWarnings` false). */
    data object Locked : WarningsUi

    data class Ready(
        /** Clash cards and qualification rows, sorted together by `sortWarningsByDate`. */
        val active: List<WarningRow>,
        val approved: List<ClashCard>,
        /** "oldest" or "newest". */
        val direction: String,
        val fallbackNotice: String?,
        val offline: Boolean,
        /** "Approve for weekly report" and "Un-approve" (`offlineAvailability('approvals.clash')`). */
        val approveGate: ActionGate = ActionGate.Enabled,
        /** A clash row's trash: its dismissal is online only (`warnings.dismiss`, proposal P71). */
        val trashGate: ActionGate = ActionGate.Enabled,
        /** Bookings whose clash row shows the trash (`bookingRemoveAction` said `delete`). */
        val removable: Set<String> = emptySet(),
        /** The approved clash being un-approved (iOS `unapprovingKey`): its button spins, the others wait. */
        val unapproving: String? = null,
    ) : WarningsUi
}

/**
 * Warnings (wave 4 slice 2, parity A34): clash cards and qualification rows from [WarningsData], with
 * "Approve for weekly report", "Un-approve" and a clash row's trash ([ClashApprovals], [BookingEditor]). Gate:
 * `taskViewerRole` → `canViewStaffWarnings`. The sort is this person's ([WarningsSortPreference], iOS
 * `WarningsSortPreference`); the rows are sorted by the rulebook (`sortWarningsByDate`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WarningsViewModel @Inject constructor(
    private val engine: RulebookEngine,
    private val approvals: ClashApprovals,
    private val bookingEditor: BookingEditor,
    private val signedTimesheets: SignedTimesheetSheets,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    sortStore: WarningsSortStore,
) : ViewModel() {
    private enum class Gate { Asking, Unanswered, Open, Locked }

    private val gate = MutableStateFlow(Gate.Asking)
    private val data = MutableStateFlow<WarningsData?>(null)
    private val direction = MutableStateFlow<String?>(null)
    private val unapproving = MutableStateFlow<String?>(null)
    private val sortPreference = WarningsSortPreference(engine, sortStore)
    private var need: ((List<String>) -> Unit)? = null
    private var session: Session? = null
    private val visits = PageVisit(viewModelScope)

    /** The last list shown, for the actions (they act on what the person saw). */
    @Volatile private var shown: WarningsState.Ready? = null

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    private val gates = connectivity.isOnline.mapLatest { online ->
        offlineGate.gate(ClashApprovals.APPROVE_ACTION, online) to offlineGate.gate(ClashApprovals.DISMISS_ACTION, online)
    }

    /**
     * The warnings, and while they are shown the scan's booking days (`need("warnings", …)`): the organisation listener,
     * the midnight loop and the bookings window all stop 5 s after the page leaves the screen.
     */
    val ui: StateFlow<WarningsUi> = merge(
        combine(gate, data, direction) { g, d, s -> Triple(g, d, s) }
            .flatMapLatest { (g, d, s) ->
                when (g) {
                    Gate.Asking -> flowOf(WarningsUi.Loading)
                    Gate.Unanswered -> flowOf(WarningsUi.RulesUnavailable)
                    Gate.Locked -> flowOf(WarningsUi.Locked)
                    Gate.Open -> if (d == null || s == null) flowOf(WarningsUi.Loading) else {
                        combine(d.clashes(s).onEach { shown = it as? WarningsState.Ready }, gates, unapproving) { state, g2, busy -> Triple(state, g2, busy) }
                            .mapLatest { (state, g2, busy) -> present(state, s, g2.first, g2.second, busy) }
                    }
                }
            },
        data.flatMapLatest { d -> d?.scanWindow()?.filterNotNull() ?: emptyFlow() }.askedWhileShown<WarningsUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WarningsUi.Loading)

    private val _message = MutableStateFlow<WarningsMessage?>(null)

    /** What the last approve, un-approve or dismissal came to, until the screen has shown it. */
    val message: StateFlow<WarningsMessage?> = _message

    private val _notice = MutableStateFlow<BookingEditRouting.Notice?>(null)

    /** What the last trash's booking delete came to (the booking screens' own notice). */
    val notice: StateFlow<BookingEditRouting.Notice?> = _notice

    private val ids = java.util.concurrent.atomic.AtomicLong(0)

    /** Bookings whose trash is running, so a second confirm does nothing. */
    private val deleting: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Clashes whose approve is running, so a second tap does nothing. */
    private val approving: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Opens Warnings for the page visit [visit] (a token the page keeps with `rememberSaveable`). */
    fun open(session: Session, shared: SessionDataViewModel, visit: String) {
        val started = visits.start(visit) {
            gate.value = Gate.Asking
            data.value = null
            direction.value = null
            shown = null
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
            data.value = WarningsData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, scope))
            gate.value = Gate.Open
        }
    }

    /** Oldest / Newest, kept for this person (iOS saves it and shows what was saved). */
    fun sort(next: String) {
        val uid = session?.uid
        direction.value = next
        if (uid == null) return
        viewModelScope.launch { sortPreference.save(uid, next)?.let { direction.value = it } }
    }

    /** "Approve for weekly report" on the active clash [key] (iOS `approveClash`). */
    fun approve(key: String) {
        val session = session ?: return
        val card = shown?.active?.firstOrNull { it.key == key } as? ClashCard ?: return
        if (!approving.add(key)) return
        viewModelScope.launch {
            try {
                say(WarningsActions.approveMessage(approvals.approve(session, card)))
            } finally {
                approving.remove(key)
            }
        }
    }

    /** "Un-approve" on the approved clash [key] (iOS `unapproveClash`): one at a time. */
    fun unapprove(key: String) {
        val session = session ?: return
        val state = shown ?: return
        val card = state.approved.firstOrNull { it.key == key } ?: return
        val decisions = state.decisions ?: return
        if (!unapproving.compareAndSet(null, key)) return
        viewModelScope.launch {
            try {
                say(WarningsActions.unapproveMessage(approvals.unapprove(session, card, decisions)))
            } finally {
                unapproving.value = null
            }
        }
    }

    /**
     * A clash row's trash, after "Delete this booking?" (owner Q15; iOS `removeOperativeBooking` /
     * `removeManagerBooking`): the booking delete ([BookingEditor.delete], which asks `canDeleteBooking` itself), then
     * the clash's permanent dismissal ([ClashApprovals.dismissAfterRemove]) once the delete went ahead. No notice.
     */
    fun removeBooking(cardKey: String, bookingId: String) {
        val session = session ?: return
        val state = shown ?: return
        val card = state.active.firstOrNull { it.key == cardKey } as? ClashCard ?: return
        val booking = card.bookings.firstOrNull { it.id == bookingId } ?: return
        val access = state.access ?: return
        val editable = editable(booking) ?: return
        val bookingAccess = BookingAccess(access.viewer, booking.job, access.managers)
        if (!deleting.add(bookingId)) return
        viewModelScope.launch {
            try {
                val (outcome, dismissal) = WarningsActions.removeThenDismiss(
                    delete = {
                        BookingDeleteWarning.deleteOutcome(
                            delete = { bookingEditor.delete(session, bookingAccess, editable, MyScheduleEditing.deleteSummary(editable, card.dayKey, booking.place)) },
                            outcome = { BookingEditRouting.deleteOutcome(it, labour = booking.collection == BookingCollection.LABOUR) },
                            sheets = { signedTimesheets.sheets(session.organizationId, editable, access.users, access.operatives, session.timeZone) },
                            warning = { sheets -> bookingEditor.deleteWarning(editable, session.timeZone, sheets)?.value },
                        )
                    },
                    dismiss = { approvals.dismissAfterRemove(session, card) },
                )
                _notice.value = BookingEditRouting.Notice(ids.incrementAndGet(), outcome)
                dismissal?.let { say(WarningsActions.dismissMessage(it)) }
            } finally {
                deleting.remove(bookingId)
            }
        }
    }

    /** The screen has shown the message [id] (a newer one stays). */
    fun messageShown(id: Long) {
        _message.update { if (it?.id == id) null else it }
    }

    /** The screen has shown the notice [id] (a newer one stays). */
    fun noticeShown(id: Long) {
        _notice.update { if (it?.id == id) null else it }
    }

    private suspend fun say(kind: WarningsMessageKind?) {
        kind ?: return
        if (kind == WarningsMessageKind.ONLINE_ONLY) {
            val text = engine.offlineOnlineOnlyMessage()
            _message.value = if (text == null) WarningsMessage(ids.incrementAndGet(), WarningsMessageKind.RULES_UNAVAILABLE)
            else WarningsMessage(ids.incrementAndGet(), kind, text)
            return
        }
        _message.value = WarningsMessage(ids.incrementAndGet(), kind)
    }

    private fun editable(booking: ClashBooking): EditableBooking? = booking.stored?.let { EditableBooking(booking.collection, booking.id, it) }

    private suspend fun present(state: WarningsState, direction: String, approveGate: ActionGate, trashGate: ActionGate, busy: String?): WarningsUi =
        when (state) {
            WarningsState.Loading -> WarningsUi.Loading
            WarningsState.RulesUnavailable -> WarningsUi.RulesUnavailable
            is WarningsState.Ready -> WarningsUi.Ready(
                active = state.active,
                approved = state.approved,
                direction = direction,
                fallbackNotice = state.fallbackNotice,
                offline = state.failedSources > 0,
                approveGate = approveGate,
                trashGate = trashGate,
                removable = removable(state),
                unapproving = busy,
            )
        }

    /** The clash rows' bookings this person may delete (`bookingRemoveAction`); no answer: no trash (never a guess). */
    private suspend fun removable(state: WarningsState.Ready): Set<String> {
        val access = state.access ?: return emptySet()
        val zone = session?.timeZone ?: return emptySet()
        val out = HashSet<String>()
        for (card in state.active.filterIsInstance<ClashCard>()) {
            for (b in card.bookings) {
                if (b.id in out) continue
                val editable = editable(b) ?: continue
                val action = bookingEditor.removeAction(BookingAccess(access.viewer, b.job, access.managers), editable, zone)
                if (action == BookingRemoveAction.DELETE) out += b.id
            }
        }
        return out
    }
}
