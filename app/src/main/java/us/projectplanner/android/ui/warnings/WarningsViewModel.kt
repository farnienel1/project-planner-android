package us.projectplanner.android.ui.warnings

import us.projectplanner.android.data.offline.watch
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.booking.BookingDeleteWarning
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.feedback.withFeedback
import us.projectplanner.android.ui.schedule.MyScheduleEditing
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.data.ClashApprovals
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.clash
import us.projectplanner.android.data.NoticeCards
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.WarningDismissals
import us.projectplanner.android.data.WarningLinkRules
import us.projectplanner.android.data.WarningLinks
import us.projectplanner.android.data.WarningRow
import us.projectplanner.android.data.WarningsData
import us.projectplanner.android.data.WarningsNotChecked
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.data.WarningsWords
import us.projectplanner.android.rulebook.WarningSeverityCounts
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.WarningsLoadingCopy
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.warningsLoadingCopy
import us.projectplanner.android.rulebook.warningsWeakSignalSeconds
import us.projectplanner.android.ui.schedule.PageVisit
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.schedule.askedWhileShown
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.DecisionsState
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.ui.booking.BookingNotices
import us.projectplanner.android.ui.booking.lateReason
import us.projectplanner.android.ui.nav.SaysWhatFailed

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
        /** What the cards' other buttons may open or delete ([WarningLinkRules]). */
        val links: WarningLinks = WarningLinks(),
        /** No scan could be made, and why ([WarningsState.Ready.notChecked]): the reason stands alone. */
        val notChecked: WarningsNotChecked? = null,
    ) : WarningsUi {
        /** The hero's and the All chip's figure: the rulebook's total, else the rows listed. */
        val activeCount: Int get() = counts?.total ?: active.size
    }
}

/**
 * Warnings (wave 4 slice 2, parity A34): clash cards and the rulebook's unbooked, leave, material, qualification and
 * unverified-account cards from [WarningsData], with "Approve for weekly report" and "Un-approve" ([ClashApprovals]),
 * Dismiss on every card ([WarningDismissModel]) and the trash on a clash's booking ([BookingEditor.delete]: that booking
 * only, and never a dismissal of the clash, owner 20 Dec), and Refresh ([WarningsRefreshModel]). Gate:
 * `taskViewerRole` → `canViewStaffWarnings`. The sort is this person's ([WarningsSortPreference], iOS
 * `WarningsSortPreference`); the rows are sorted by the rulebook (`sortWarningsByDate`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WarningsViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val approvals: ClashApprovals,
    dismissals: WarningDismissals,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    sortStore: WarningsSortStore,
    private val bookingEditor: BookingEditor,
    private val signedTimesheets: SignedTimesheetSheets,
    private val readRetries: ReadRetries,
    private val lateRefusals: LateRefusals,
) : ViewModel(), WarningsCommands, SaysWhatFailed {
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

    /** A new scan with its own reads attached afresh; null until the page may show one. */
    private var newScan: (() -> WarningsData)? = null

    /** The last answer of the scan on screen, "loading" included, for Refresh. */
    private val scanned = MutableStateFlow<Pair<WarningsData, WarningsState>?>(null)
    private val refreshModel = WarningsRefreshModel(
        online = { connectivity.isOnline.value },
        rescan = {
            newScan?.invoke()?.let { next ->
                // The reads that failed and wait for their next try are asked now; the ones that work stay attached.
                readRetries.ask()
                data.value = next
                WarningsRefreshModel.Scan(scanned.filter { it?.first === next }.mapNotNull { it?.second }, next::scanDays)
            }
        },
        waitSeconds = engine::warningsWeakSignalSeconds,
        say = { kind, updated -> _message.value = messageOf(kind).copy(updated = updated, ofRefresh = true) },
    )

    /** Refresh is running: its button spins. */
    val refreshing: StateFlow<Boolean> = refreshModel.refreshing
    internal var session: Session? = null
    private val visits = PageVisit(viewModelScope)

    /** The last list shown, for the actions (they act on what the person saw) and for the note over it. */
    private val onScreen = MutableStateFlow<WarningsState.Ready?>(null)
    private var shown: WarningsState.Ready? by onScreen::value

    /** `WARNINGS_LOADING_COPY`. */
    private val loadingWords = MutableStateFlow<WarningsLoadingCopy?>(null)

    /** The clash bookings whose delete is running: a second tap does nothing. */
    private val deleting = java.util.Collections.synchronizedSet(HashSet<String>())
    private val notices = BookingNotices()

    /** What the trash came to, one at a time, until the screen has shown it (iOS shows only the signed-timesheet alert). */
    val bookingNotice: StateFlow<BookingEditRouting.Notice?> = notices.shown

    /**
     * Where an approve, an un-approve, a dismissal and the trash run: a changed access or another company clears this view
     * model, and the change goes on to its end all the same (as My profile's saves).
     */
    private val sends = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    private val approveGate = offlineGate.watch(ClashApprovals.APPROVE_ACTION, connectivity.isOnline, readRetries.asked)

    private val dismissGate = offlineGate.watch(WarningDismissals.DISMISS_ACTION, connectivity.isOnline, readRetries.asked)

    internal val dismissModel = WarningDismissModel(
        dismissals,
        message = { kind, text -> messageOf(kind, text) },
        show = ::tell,
        dismissed = { result, remaining -> Feedback.play(FeedbackOutcomes.warningDismissal(result, remaining)) },
        qualificationDismissed = { result -> Feedback.saved(FeedbackOutcomes.qualificationDismissal(result)) },
    )

    /** The Dismiss question on screen; null when none is open. */
    val question: StateFlow<DismissQuestion?> = dismissModel.question.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]): a message, the trash's notice, or why the question's dismissal failed. */
    override val failed: Flow<LateReason?>
        get() = combine(_message, notices.failed(), dismissModel.question) { said, trash, question -> said?.lateReason() ?: trash ?: question?.late() }

    override fun failedTold() {
        if (_message.value?.lateReason() != null) _message.value = null
        else if (!notices.failedTold()) dismissModel.problemTold()
    }

    override val unread: Flow<LateReason?> get() = failed

    /** Why this question's dismissal failed, under the warning it asked about. */
    private fun DismissQuestion.late(): LateReason? = problem?.copy(about = detail)?.lateReason()

    /** The page's to say, or the app's once this view model has been cleared and nothing listens to [failed] any more. */
    private fun tell(message: WarningsMessage) {
        if (viewModelScope.isActive) _message.value = message
        else message.lateReason()?.let { why -> session?.let { lateRefusals.refusedFor(it, why) } }
    }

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
                        combine(linked(d, s), gates, busy) { state, g2, b -> Triple(state, g2, b) }
                            .mapLatest { (state, g2, b) -> present(state.first, s, g2, b, state.second) }
                    }
                }
            },
        data.flatMapLatest { d -> d?.scanWindow()?.filterNotNull() ?: emptyFlow() }.askedWhileShown<WarningsUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WarningsUi.Loading)

    /** The words while the scan has not finished, and the note about it ([WarningsWaitNotes]); a refresh starts the wait anew. */
    val waiting: StateFlow<WarningsWaiting> = combine(
        loadingWords,
        data.flatMapLatest { d ->
            val zone = session?.timeZone
            if (d == null || zone == null) flowOf(null)
            else WarningsWaitNotes(engine, zone).of(
                combine(scanned, onScreen, connectivity.isOnline, refreshing) { scan, list, online, busy -> WarningsWait.of(scan?.takeIf { it.first === d }?.second, list, online, busy) },
            )
        },
    ) { words, note -> WarningsWaiting(words, note) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WarningsWaiting())

    /** The list with what its buttons may open or delete, asked again when the accounts change. */
    private fun linked(data: WarningsData, direction: String): Flow<Pair<WarningsState, WarningLinks>> = combine(
        data.clashes(direction, connectivity.isOnline, cards = true)
            .onEach { scanned.value = data to it }
            .let(refreshModel::keepingTheList)
            .onEach { shown = it as? WarningsState.Ready },
        data.storedUsers.onStart { emit(emptyList()) },
    ) { state, users -> state to users }.mapLatest { (state, users) ->
        val session = session
        if (state !is WarningsState.Ready || session == null) state to WarningLinks()
        else state to linkRules(session).links(state, users, session.userDocument, session.uid, session.organizationId)
    }.flowOn(Dispatchers.Default)

    private fun linkRules(session: Session) =
        WarningLinkRules(engine, removeAction = { access, booking -> bookingEditor.removeAction(access, booking, session.timeZone) })

    /** What the last approve, un-approve or dismissal came to, until the screen has shown it. */
    val message: StateFlow<WarningsMessage?> = _message

    /** Opens Warnings for the page visit [visit] (a token the page keeps with `rememberSaveable`). */
    fun open(session: Session, shared: SessionDataViewModel, visit: String) {
        val started = visits.start(visit) {
            gate.value = Gate.Asking
            data.value = null
            newScan = null
            scanned.value = null
            direction.value = null
            shown = null
            _message.update { it?.forNextVisit() }
            dismissModel.reset()
        }
        if (!started) return
        this.session = session
        val scope = visits.scope
        scope.launch {
            if (loadingWords.value == null) loadingWords.value = askUntilAnswered({ gate.value = Gate.Unanswered }, shared.listener.retryAsks) { engine.warningsLoadingCopy() }
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }, shared.listener.retryAsks) {
                engine.taskViewerRole(session.userDocument)?.let { engine.canViewStaffWarnings(it) }
            }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            // This person's saved sort, else the rulebook's default (iOS `WarningsSortPreference.direction`). No answer:
            // asked again, at once on Try again (it stopped here, and Try again did nothing until the page was left).
            direction.value = askUntilAnswered({ gate.value = Gate.Unanswered }, shared.listener.retryAsks) { sortPreference.direction(session.uid) }
            need = { days -> shared.need("warnings", days) }
            val scan = {
                WarningsData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, scope)) { organization, years -> shared.bankHolidays.watch(organization, years) }
            }
            newScan = scan
            data.value = scan()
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

    /** Refresh (iOS `startManualRefresh`): the last message goes, and the list on screen stays until the new one is in. */
    override fun refresh() {
        if (refreshing.value) return
        _message.value = null
        visits.scope.launch { refreshModel.refresh() }
    }

    /** "Approve for weekly report" on the active clash [key] ([ClashCard.cardId]; iOS `approveClash`). */
    override fun approve(key: String) {
        val session = session ?: return
        val card = shown?.active?.clash(key) ?: return
        // One approve per clash at a time (the button spins meanwhile).
        while (true) {
            val running = approving.value
            if (key in running) return
            if (approving.compareAndSet(running, running + key)) break
        }
        // The other active warnings on screen, for `allWarningsClear` (iOS counts its list after the approve).
        val remaining = shown?.active?.count { (it as? ClashCard)?.cardId != key } ?: 0
        approve(session, card, remaining)
    }

    /** Approves [card] and says what came of it; [remaining]: the other active warnings. */
    internal fun approve(session: Session, card: ClashCard, remaining: Int) {
        sends.launch {
            try {
                // At once, as the iPhone (`approveClash`): the card is already under Approved clashes. A refusal is said when it comes.
                var answered = false
                val result = approvals.approve(session, card) {
                    answered = true
                    Feedback.play(FeedbackOutcomes.clashApproval(ClashApprovalResult.Saved, remaining))
                }
                if (!answered || !result.stands) Feedback.play(FeedbackOutcomes.clashApproval(result, remaining))
                say(WarningsActions.approveMessage(result), card)
            } finally {
                approving.update { it - card.cardId }
            }
        }
    }

    /** "Un-approve" on the approved clash [key] ([ClashCard.cardId]; iOS `unapproveClash`): one at a time. */
    override fun unapprove(key: String) {
        val session = session ?: return
        val state = shown ?: return
        val card = state.approved.clash(key) ?: return
        val decisions = state.decisions ?: return
        if (!unapproving.compareAndSet(null, key)) return
        unapprove(session, card, decisions)
    }

    /** Un-approves [card] and says what came of it. */
    internal fun unapprove(session: Session, card: ClashCard, decisions: DecisionsState.Ready) {
        sends.launch {
            try {
                val result = approvals.unapprove(session, card, decisions)
                // iOS `Feedback.saved(error:)`: saved → the success haptic, otherwise the refusal.
                Feedback.saved(FeedbackOutcomes.clashUnapproval(result))
                say(WarningsActions.unapproveMessage(result), card)
            } finally {
                unapproving.value = null
            }
        }
    }

    /**
     * The trash on a booking of the clash [key]: deletes it at once, as the iPhone ([BookingEditor.delete] asks
     * `canDeleteBooking` itself). A refusal says why at the foot of the page; a delete on a day of the person's signed
     * timesheet is iOS's "Booking deleted" alert. The clash is never dismissed: it goes when it is no longer one.
     */
    override fun deleteBooking(key: String, bookingId: String) {
        val session = session ?: return
        val state = shown ?: return
        val context = state.context ?: return
        val card = state.active.clash(key) ?: return
        val row = card.bookings.firstOrNull { it.id == bookingId } ?: return
        val (booking, access) = context.booking(row) ?: return
        if (!deleting.add(bookingId)) return
        // The last clash's last pair: nothing is left (iOS `playClashBookingDeleted`).
        val success = if (card.bookings.size == 2 && state.active.size == 1) FeedbackEvent.ALL_WARNINGS_CLEAR else FeedbackEvent.BOOKING_DELETED
        val place = listOfNotNull(row.jobNumber, row.title).joinToString(" ")
        deleteBooking(session, card, booking, access, place, success) { signedTimesheets.sheets(session.organizationId, booking, context.users, context.operatives, session.timeZone) }
    }

    /** Deletes [booking] of the clash [card] and says what came of it; [sheets]: the person's timesheets, for the signed one's warning. */
    internal fun deleteBooking(
        session: Session, card: ClashCard, booking: EditableBooking, access: BookingAccess, place: String, success: FeedbackEvent, sheets: suspend () -> List<JsonObject>?,
    ) {
        sends.launch {
            try {
                val outcome = BookingDeleteWarning.deleteOutcome(
                    delete = { bookingEditor.delete(session, access, booking, MyScheduleEditing.deleteSummary(booking, card.dayKey, place)).withFeedback(success) },
                    outcome = { BookingEditRouting.deleteOutcome(it, labour = booking.collection == BookingCollection.LABOUR, reportsRefusal = false) },
                    sheets = sheets,
                    warning = { sheets -> bookingEditor.deleteWarning(booking, session.timeZone, sheets)?.value },
                )
                // A refusal says why at the foot of the page (iOS `playClashBookingDeleted`: `refreshMessage = message`).
                val refused = (outcome as? BookingEditRouting.Outcome.Message)?.takeIf { it.kind in BookingEditRouting.REFUSED }
                if (refused != null) tell(messageOf(WarningsMessageKind.BOOKING_NOT_DELETED, refused.text).copy(about = card.about))
                else if (viewModelScope.isActive) notices.post(outcome, card.about)
                else outcome.lateReason(card.about)?.let { lateRefusals.refusedFor(session, it) }
            } finally {
                deleting.remove(booking.id)
            }
        }
    }

    /** The screen has shown the trash's notice [id]. */
    fun bookingNoticeShown(id: Long) = notices.done(id)

    /** Dismiss on the card [key]: asks first, or dismisses an expired qualification straight away (iOS). */
    override fun dismiss(key: String) {
        val session = session ?: return
        val state = shown ?: return
        val (card, qualification) = dismissModel.press(state, key) ?: return
        sends.launch { dismissModel.qualification(session, card, qualification, state.cards.copy?.failed) }
    }

    /** "Keep warning". */
    override fun keepWarning() = dismissModel.keep()

    /** "Dismiss permanently". */
    override fun confirmDismiss() {
        val session = session ?: return
        sends.launch {
            dismissModel.confirm(session) { shown }
            // No page left to keep the question open on: the app says why it failed.
            if (viewModelScope.isActive) return@launch
            dismissModel.question.first()?.late()?.let { lateRefusals.refusedFor(session, it) }
            dismissModel.problemTold()
        }
    }

    /** The screen has shown the message [id] (a newer one stays). */
    override fun messageShown(id: Long) {
        _message.update { if (it?.id == id) null else it }
    }

    /** Whose clash and which day ("Pat Lee, Tue 17 Nov"). */
    private val ClashCard.about: String get() = listOfNotNull(personName, dayText).filter { it.isNotBlank() }.joinToString(", ")

    private suspend fun say(kind: WarningsMessageKind?, card: ClashCard) {
        tell(messageOf(kind ?: return).copy(about = card.about))
    }

    /** [kind] with the rulebook's text: its offline words, or [text]. */
    private suspend fun messageOf(kind: WarningsMessageKind, text: String? = null): WarningsMessage {
        if (kind != WarningsMessageKind.ONLINE_ONLY) return WarningsMessage(ids.incrementAndGet(), kind, text)
        val offline = engine.offlineOnlineOnlyMessage() ?: return WarningsMessage(ids.incrementAndGet(), WarningsMessageKind.RULES_UNAVAILABLE)
        return WarningsMessage(ids.incrementAndGet(), kind, offline)
    }

    private fun present(state: WarningsState, direction: String, gates: Pair<ActionGate, ActionGate>, busy: Triple<Set<String>, String?, Set<String>>, links: WarningLinks): WarningsUi =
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
                links = links,
                notChecked = state.notChecked,
            )
        }

    /** The approval stands: the server has it, or Firestore keeps it until the server does. */
    private val ClashApprovalResult.stands: Boolean get() = this == ClashApprovalResult.Saved || this == ClashApprovalResult.PendingSync
}
