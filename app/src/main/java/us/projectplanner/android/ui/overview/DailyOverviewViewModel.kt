package us.projectplanner.android.ui.overview

import us.projectplanner.android.data.BookingEditResult
import kotlinx.coroutines.async
import us.projectplanner.android.data.followOrganizationDay
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.withFeedback
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.BookingPersonPay
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.JobScheduleData
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.offline.BookingPendingSync
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingRemoveAction
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.parseSubcontractorBookings
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.ui.booking.BookingDeleteWarning
import us.projectplanner.android.ui.booking.BookingEditRequest
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingNotices
import us.projectplanner.android.ui.booking.BookingEditTarget
import us.projectplanner.android.ui.booking.BookingEditOptions
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.BookingLeaveGate
import us.projectplanner.android.ui.booking.followDeleteGate
import us.projectplanner.android.ui.booking.followMoveJobs
import us.projectplanner.android.ui.booking.followPayeNote
import us.projectplanner.android.data.BookedAlready
import us.projectplanner.android.data.BookingLeaveCheck
import us.projectplanner.android.data.BookingMoveJobs
import us.projectplanner.android.data.BookingMovePeople
import us.projectplanner.android.data.LeavePeople
import us.projectplanner.android.data.DailyOverviewData
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.addCalendarDayKeysEach
import us.projectplanner.android.rulebook.dailyOverviewStandardHoursLabel
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.pageDayKey
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.ui.schedulewizard.ScheduleBookingModel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.dates.DayPickerBounds
import us.projectplanner.android.rulebook.overviewDayWords
import us.projectplanner.android.rulebook.homeQuickActionEligible
import us.projectplanner.android.rulebook.homeQuickActionOptions
import java.time.Instant
import javax.inject.Inject
import us.projectplanner.android.ui.booking.PendingChangeUi
import us.projectplanner.android.ui.booking.pendingChange
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.nav.SaysWhatFailed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.ui.booking.lateReason

/** What the Daily Overview screen and Home's today card show. */
sealed interface OverviewUi {
    data object Loading : OverviewUi
    data object RulesUnavailable : OverviewUi
    data class Ready(val view: OverviewView) : OverviewUi
}

/**
 * Whether the person may open Daily Overview: the rulebook's answer for its tile on Home (`homeQuickActionEligible`,
 * `staff-daily`, RULEBOOK §38), so the page and the tile agree. Only the stored level and permissions count for that
 * tile, so the organisation's creator is not waited for as in the menu. The rulebook has no answer of the page's own yet
 * (`canOpenDailyOverview`, proposal P815). Null without an answer.
 */
internal suspend fun mayOpenDailyOverview(engine: RulebookEngine, session: Session): Boolean? = engine.homeQuickActionEligible(
    "staff-daily", session.userDocument, homeQuickActionOptions(profileLoading = false, organizationId = session.organizationId),
)

/**
 * Daily Overview for the signed-in session (RULEBOOK §6). One per session: it lives in the session's view-model store
 * (`SessionViewModelScope`), so Home's today card and the Daily Overview screen share one set of live listeners.
 *
 * Every figure and text is the rulebook's (`dailyOverviewDay`, `dailyOverviewStandardHoursLabel`, `leaveHalfDayLabel`,
 * `siteMapLeaveSummary`); the days are the organisation's (`dayKeyInOrganizationZone`, `addCalendarDayKeys`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DailyOverviewViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val bookingEditor: BookingEditor,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    private val signedTimesheets: SignedTimesheetSheets,
    private val personPay: BookingPersonPay,
    outbox: OutboxStore,
    pendingWrites: PendingWrites,
    private val lateRefusals: LateRefusals,
) : ViewModel(), SaysWhatFailed {
    /** Which bookings still have a change on this phone the server has not confirmed (the rows' "Pending sync"). */
    private val pending = BookingPendingSync.snapshots(outbox, pendingWrites)

    private val data = MutableStateFlow<Pair<Session, DailyOverviewData>?>(null)
    private val todayKey = MutableStateFlow<String?>(null)
    private val selectedKey = MutableStateFlow<String?>(null)
    private var needDays: (List<String>) -> Unit = {}

    /** Which day flow a day is built for: Home's card (read only), the screen's day, or Date Overview's day. */
    private enum class Slot { TODAY, SELECTED, HISTORIC }

    /**
     * The day shown on the Daily Overview screen (and on Date Overview) as last built, for Edit booking (iOS
     * `RowDocuments`): each screen edits from its own day.
     */
    private val shownNow = MutableStateFlow<Pair<Session, DailyOverviewState.Ready>?>(null)
    private val shownHistoricNow = MutableStateFlow<Pair<Session, DailyOverviewState.Ready>?>(null)
    internal var shown by shownNow::value
    private var shownHistoric by shownHistoricNow::value

    /** Date Overview's days (iOS `HistoricDailyOverviewView`): its calendar's ends and the day it shows. */
    internal val dateDays = DateOverviewDays(engine)

    /**
     * Date Overview while it is open, with the days its calendar offers (the rulebook's: today in the organisation's
     * zone and `dateOverviewPickerRange`, `PickedDay.dateOverviewBounds`). Null: closed.
     */
    val dateOverview: StateFlow<DayPickerBounds?> = dateDays.bounds

    /** Today, always (Home's card). */
    val today: StateFlow<OverviewUi> = dayFlow(todayKey, Slot.TODAY)

    /** The day the Daily Overview screen shows. */
    val selected: StateFlow<OverviewUi> = dayFlow(selectedKey, Slot.SELECTED)

    /** The day the screen is on, known before its bookings are: the header names it at once, as the iPhone. */
    val selectedDay: StateFlow<String?> = selectedKey

    /** Date Overview's day, the same way. */
    val historicDay: StateFlow<String?> = dateDays.day

    /** Date Overview's day (iOS `DailyOverviewView(displayDate:)` under the calendar). */
    val historic: StateFlow<OverviewUi> = dayFlow(dateDays.day, Slot.HISTORIC)

    private val _editor = MutableStateFlow<BookingEditorController?>(null)

    /** Edit booking while it is open (wave 3 slice 3 part C1). */
    val editor: StateFlow<BookingEditorController?> = _editor

    /** "Check these days" after Edit booking's Save, when the slot or times change (known issue #56). */
    val leaveGate = BookingLeaveGate()

    private val leaveCheck = BookingLeaveCheck(engine)

    /** The jobs Edit booking may move a booking to (web's Daily Overview booking sheet). */
    internal var moveJobs: BookingMoveJobs? = null

    private val notices = BookingNotices()

    /**
     * What the last save or delete came to, until the screen has shown it (owner question Q23). Each carries a new id,
     * so the same message twice shows twice.
     */
    val notice: StateFlow<BookingEditRouting.Notice?> = notices.shown

    private fun post(outcome: BookingEditRouting.Outcome) = notices.post(outcome)

    /**
     * What a save or a delete of [session]'s came to, [about] whose booking and which day: the page's to say, or the app's once
     * this view model has been cleared and nothing listens to [failed] any more.
     */
    private fun say(session: Session, outcome: BookingEditRouting.Outcome, about: String) {
        if (viewModelScope.isActive) notices.post(outcome, about)
        else outcome.lateReason(about)?.let { lateRefusals.refusedFor(session, it) }
    }

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = notices.failed(leaveGate)

    override fun failedTold() {
        notices.failedTold(leaveGate)
    }

    /** Its alerts; not "Check these days", which goes with its page as on the iPhone. */
    override val unread: Flow<LateReason?> get() = notices.failed()

    /**
     * Where a booking is saved or deleted: a changed access or another company clears this view model, and the change goes on
     * to its end all the same (as My profile's saves).
     */
    private val sends = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Set while a row's editor is being opened, so two quick taps open one editor. */
    private val opening = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The open editor's own scope, by controller (cancelled when it closes). */
    private val editorScopes = java.util.concurrent.ConcurrentHashMap<BookingEditorController, CoroutineScope>()

    /**
     * Whether this person may open Daily Overview ([mayOpenDailyOverview]). iOS: `UserStore.canViewDailyOverview`. Null
     * while it is worked out, also while the engine has no answer (it is asked again). False: nothing is read, and the page closes ([DailyOverviewGate]).
     */
    private val _canOpen = MutableStateFlow<Boolean?>(null)
    val canOpen: StateFlow<Boolean?> = _canOpen

    /** Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]), for the Edit booking sheet. */
    private var retryAsks: Flow<Unit>? = null
    private var opened = false

    /**
     * Opens the day from the session's shared data once. A new session gets a new view model (`SessionViewModelScope`).
     */
    fun open(session: Session, shared: SessionDataViewModel) {
        if (opened) return
        opened = true
        retryAsks = shared.listener.retryAsks
        viewModelScope.launch {
            // The engine may be restarting: ask again (1 s, 2 s … 30 s) rather than close the page for the session.
            var wait = 1_000L
            var allowed: Boolean? = null
            while (allowed == null) {
                allowed = mayOpenDailyOverview(engine, session)
                if (allowed == null) {
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(30_000)
                }
            }
            _canOpen.value = allowed
            if (!allowed) return@launch
            val org = shared.organization(session)
            needDays = { days -> shared.need("dailyOverview", days) }
            // Bank holidays: the region's, from Nager.Date through `bankHolidaysForRegion` (known issue #9).
            days.withLock {
                // Inside the lock, so a page's day asked for meanwhile ([showDay]) is applied here, never overwritten.
                moveJobs = BookingMoveJobs(engine, session.organizationId, session.timeZone) {
                    BookingMovePeople.of(org.storedRoster.first().rows.documents, org.operatives.first())
                }
                data.value = session to DailyOverviewData(engine, org, shared.listener, session, shared.bankHolidays, viewModelScope, buildsOn = Dispatchers.Default)
                showDayNow(pendingDay)
                pendingDay = null
            }
            followMidnight(session)
        }
    }

    /**
     * At each organisation midnight (`organizationDayStartMs` of tomorrow, never the phone's zone) today moves on; the
     * day shown, and Date Overview's, moves with it when it was today. A phone that slept through midnight shows the new day
     * within a minute of being used again ([followOrganizationDay], known issue #1548).
     */
    internal suspend fun followMidnight(session: Session, nowMs: () -> Long = System::currentTimeMillis) {
        engine.followOrganizationDay(session.timeZone, nowMs, { todayKey.value }) { key ->
            days.withLock {
                if (key == todayKey.value || !dateDays.movesOn(Instant.ofEpochMilli(nowMs()).toString(), session.timeZone)) return@withLock
                if (selectedKey.value == todayKey.value) selectedKey.value = key
                todayKey.value = key
                need()
            }
        }
    }

    /** The day a page asked for before the day was set up ([showDay]); null: today. Read and written under [days]. */
    private var pendingDay: String? = null

    /**
     * Shows the page's `dayKey` argument (Not synced's "Open day", a notification's day), or today when there is none or
     * the rulebook does not read it as a day ([pageDayKey]). iOS: `HomeView` `.dailyOverview` sets `dailyOverviewDay`
     * from `date(fromDayKey:)`, nil (today) otherwise. Called once per visit of the page.
     */
    fun showDay(dayKey: String?) {
        viewModelScope.launch {
            days.withLock {
                // A new visit starts with Date Overview closed (this view model outlives the page: Home's card shares it),
                // and with no booking's editor or leave question of the last visit, as My Schedule: a notification closes the
                // page with them open.
                dateDays.close()
                _editor.value?.cancel()
                leaveGate.closeForNewVisit()
                if (data.value == null) {
                    pendingDay = dayKey
                    return@withLock
                }
                showDayNow(dayKey)
            }
        }
    }

    private suspend fun showDayNow(dayKey: String?) {
        goToTodayNow()
        val day = engine.pageDayKey(dayKey) ?: return
        if (day == selectedKey.value) return
        selectedKey.value = day
        need()
    }

    private fun postRulesUnavailable() = post(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))

    /** Day changes run one after another, so quick taps each move a day. */
    private val days = Mutex()

    /** False: the rulebook did not say which day today is. */
    private suspend fun goToTodayNow(): Boolean {
        val session = data.value?.first ?: return true
        val key = engine.dayKeyInOrganizationZone(Instant.now().toString(), session.timeZone) ?: return false
        todayKey.value = key
        selectedKey.value = key
        need()
        return true
    }

    /** The day before (−1) or after (+1) the one shown. No answer from the rulebook: the day stays and the screen says so. */
    fun shift(days: Int) {
        viewModelScope.launch {
            this@DailyOverviewViewModel.days.withLock {
                val current = selectedKey.value ?: return@withLock
                val next = engine.addCalendarDayKeys(current, days)
                if (next == null) {
                    postRulesUnavailable()
                    return@withLock
                }
                selectedKey.value = next
                need()
            }
        }
    }

    // MARK: - Date Overview (iOS DailyOverviewView `showingPastBookings`, `HistoricDailyOverviewView`)

    /**
     * "View by date" and the day caption open Date Overview (iOS: both set `showingPastBookings`). It opens on today in
     * the organisation's zone, its calendar bounded by the rulebook's days (`PickedDay.dateOverviewBounds`). No answer
     * from the engine: it stays closed and the screen says "Couldn't load the rules — try again".
     */
    fun openDateOverview() {
        viewModelScope.launch {
            days.withLock {
                val session = data.value?.first ?: return@withLock
                if (!dateDays.open(Instant.now().toString(), session.timeZone)) {
                    postRulesUnavailable()
                    return@withLock
                }
                need()
            }
        }
    }

    /**
     * A day picked on Date Overview's calendar: the picker's UTC-midnight millis read as a `YYYY-MM-DD` day in UTC only,
     * then the rulebook's `pageDayKey` (`PickedDay.pick`), kept only inside the calendar's days. Its bookings are added
     * to the download ([need], `bookingLoadStart`; iOS `coverOverviewDay` → `noteScheduleNeedsDate`).
     */
    fun pickHistoricDay(utcMillis: Long) {
        viewModelScope.launch {
            days.withLock {
                if (dateDays.pick(utcMillis)) need()
            }
        }
    }

    /** Done (iOS `historicDailyOverview.done`): Date Overview closes; the Daily Overview day underneath is unchanged. */
    fun closeDateOverview() {
        viewModelScope.launch {
            days.withLock {
                dateDays.close()
                need()
            }
        }
    }

    /** The bookings to download: the day before to the day after each day shown (`bookingLoadStart` picks the start). */
    private suspend fun need() {
        val keys = engine.overviewDaysToLoad(listOfNotNull(todayKey.value, selectedKey.value, dateDays.day.value))
        if (keys.isNotEmpty()) needDays(keys)
    }

    private fun dayFlow(key: StateFlow<String?>, slot: Slot): StateFlow<OverviewUi> =
        combine(data, key) { d, k -> if (d == null || k == null) null else Triple(d.first, d.second, k) }
            .flatMapLatest { triple ->
                if (triple == null) return@flatMapLatest flowOf<OverviewUi>(OverviewUi.Loading)
                val (session, overview, dayKey) = triple
                // The screen's rows show "Pending sync" (iOS `PendingSyncIndicator`); Home's card does not.
                val marks = if (slot != Slot.TODAY) pending else flowOf(BookingPendingSync.NONE)
                dayUi(overview.day(dayKey), marks, retryAsks) { state, queued -> present(session, if (slot == Slot.TODAY) state.onHome() else state, slot, queued) }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OverviewUi.Loading)

    private suspend fun present(session: Session, state: DailyOverviewState, slot: Slot, queued: BookingPendingSync): OverviewUi = when (state) {
        DailyOverviewState.Loading -> OverviewUi.Loading
        DailyOverviewState.RulesUnavailable -> OverviewUi.RulesUnavailable
        is DailyOverviewState.Ready -> {
            val label = engine.dailyOverviewStandardHoursLabel(JsonObject(mapOf(
                "policyOrState" to (state.settings["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: state.settings["payrollPolicy"] ?: JsonNull),
                "dayKey" to JsonPrimitive(state.dayKey),
                "timeZone" to JsonPrimitive(session.timeZone),
                "loaded" to JsonPrimitive(true),
            )))
            // The Half-day unbooked title, the Type chips' words and the initials the day's answer has none for.
            val words = engine.overviewDayWords(OverviewView.namesWithoutInitials(state.day))
            val withEdits = slot != Slot.TODAY
            val editable = if (withEdits) {
                if (slot == Slot.HISTORIC) shownHistoric = session to state else shown = session to state
                editRows.editable(session, state)
            } else emptySet()
            val pendingRows = if (withEdits) pendingRows(session, state, queued) else emptyMap()
            // The mark's words are the rulebook's (`OFFLINE_PENDING_SYNC_LABEL`); with no answer no mark is shown.
            val pendingLabel = if (pendingRows.isEmpty()) null else engine.offlinePendingSyncLabel()
            // No label or no hours texts (`formatOverviewHours` inside `dailyOverviewDay`): "Couldn't load the rules".
            // iOS `canBookLabour` (`canOpenJobScheduling`) and web (owner decision 8 Dec, "Any admin or manager"): the
            // cards' "Book labour" is `canScheduleOperatives`. No answer: no button. A viewer whose warning scope cannot
            // list unbooked labour is told so on the page (`warningScopeListsUnbookedLabour`, 1.146.0).
            val canBookLabour = withEdits && engine.canScheduleOperatives(session.userDocument) == true
            val view = if (label == null || words == null) null else OverviewView.from(state, label, words, editable, if (pendingLabel == null) emptySet() else pendingRows.keys, pendingLabel, canBookLabour)
                ?.copy(pendingChanges = if (pendingLabel == null) emptyMap() else pendingChanges(pendingRows, queued))
            if (view == null) OverviewUi.RulesUnavailable else OverviewUi.Ready(view)
        }
    }

    /**
     * The rows (their `id`, with the booking's) whose stored booking still has a change on this phone the server has not
     * confirmed (RULEBOOK §2 "Pending sync"), as iOS `DailyOverviewView` marks them: By project labour and manager rows
     * (`PendingSyncIndicator(booking:)` / `(managerBooking:)`), and the manager rows of Other and Site survey
     * (`managerBookingRevampRow`). A row whose stored booking is not loaded, or a firm's row, has no mark.
     */
    private fun pendingRows(session: Session, state: DailyOverviewState.Ready, queued: BookingPendingSync): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        fun mark(row: JsonObject, labourToo: Boolean) {
            val rowId = row.text("id") ?: return
            val bookingId = row.text("bookingId") ?: return
            val collection = when (row.text("kind")) {
                "operative" -> BookingCollection.LABOUR.takeIf { labourToo && bookingId in state.labourDocuments }
                "manager" -> BookingCollection.MANAGER_SCHEDULE.takeIf { bookingId in state.managerDocuments }
                else -> null
            } ?: return
            if (queued.isPending(session.organizationId, collection, bookingId)) out[rowId] = bookingId
        }
        for (card in state.day.objects("jobCards")) for (row in card.objects("people")) mark(row, labourToo = true)
        for (group in state.day.objects("otherGroups")) for (row in group.objects("rows")) mark(row, labourToo = false)
        for (row in state.day.objects("siteSurveyRows")) mark(row, labourToo = false)
        return out
    }

    /** What the queue will do to each pending row's booking, by row `id` ([PendingChangeUi]). */
    private suspend fun pendingChanges(rows: Map<String, String>, queued: BookingPendingSync): Map<String, PendingChangeUi> {
        val out = HashMap<String, PendingChangeUi>()
        for ((rowId, bookingId) in rows) engine.pendingChange(queued.change(bookingId))?.let { out[rowId] = it }
        return out
    }

    // MARK: - Edit booking (wave 3 slice 3 part C1; iOS DailyOverviewView.openEditSheet / dailyOverviewEditSheet)

    /** The rows that open Edit booking, each with its booking and its booking's own job. */
    private val editRows = OverviewEditRows(engine, bookingEditor)

    /**
     * Opens Edit booking for the row [rowId] of the day shown. [siteSurveyPlace] is the iPhone's place word for a Site
     * survey row ("Site survey").
     */
    fun openEditor(rowId: String, siteSurveyPlace: String, historic: Boolean = false) {
        // One step: only the first of two quick taps goes on, and never while an editor or the leave question is open.
        if (_editor.value != null || leaveGate.isOpen || !opening.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                open(rowId, siteSurveyPlace, historic)
            } finally {
                opening.set(false)
            }
        }
    }

    private suspend fun open(rowId: String, siteSurveyPlace: String, historic: Boolean) {
        val (session, state) = (if (historic) shownHistoric else shown) ?: return
        val edit = editRows.of(state).firstOrNull { it.row.text("id") == rowId }?.let { it.copy(booking = bookingEditor.withUnsentEdits(session, it.booking)) } ?: return
        val viewer = state.viewer ?: return
        // No answer for the day's rules: the screen says so rather than opening an editor that would guess.
        // The booking's own job, not the row's: a move that still waits to be sent has left the row's.
        val job = bookingEditor.jobOf(edit.booking, session.timeZone, state.jobs, state.twinSmallWorks)
        val access = BookingAccess(viewer, job?.job, state.managers)
        val policy = state.settings["payrollPolicy"] as? JsonObject
        val organization = state.organization
        val dayLabel = engine.timesheetChangeDayLabel(state.dayKey)
        val remove = bookingEditor.removeAction(access, edit.booking, session.timeZone)
        if (job == null || policy == null || organization == null || dayLabel == null) {
            post(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))
            return
        }
        val place = if (job.id == null) siteSurveyPlace else job.place
        val subcontractor = edit.booking.collection == BookingCollection.SUBCONTRACTOR
        // A firm's booking (iOS `SubcontractorBookingEditSheet`): the firm's name in the header, its day as the subtitle
        // (in the organisation's calendar, not the phone's), and its people to tick once the firm is loaded.
        val firm = if (subcontractor) firmOf(edit.booking, state, session.timeZone) else null
        val name = if (subcontractor) firm?.text("name") ?: JobScheduleData.SUBCONTRACTOR else edit.row.text("name").orEmpty()
        val target = BookingEditTarget(
            booking = edit.booking,
            access = access,
            dayKey = state.dayKey,
            personName = name,
            initials = edit.row.text("initials").orEmpty(),
            subtitle = if (subcontractor || place.isEmpty()) dayLabel else if (dayLabel.isEmpty()) place else "$dayLabel · $place",
            place = place,
            policy = policy,
            organization = organization,
            canDelete = remove == BookingRemoveAction.DELETE,
            options = if (subcontractor) BookingEditOptions.SUBCONTRACTOR else BookingEditOptions(),
            firm = firm,
            dayLabel = dayLabel,
        )
        val scope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[kotlinx.coroutines.Job]))
        lateinit var controller: BookingEditorController
        // A firm's booking is deleted with its editor open, which closes only once the booking is gone (iOS
        // `SubcontractorBookingEditSheet.deleteBooking`, `SubcontractorBookingEditSheet.swift:150–166`).
        val deleteInPlace: (suspend () -> BookingEditResult)? = if (target.booking.collection == BookingCollection.SUBCONTRACTOR) {
            { deleteFirmBooking(session, target) { _editor.value === controller } }
        } else {
            null
        }
        // And saved with it open (iOS `SubcontractorBookingEditSheet.saveBooking`): a refusal never loses what was typed.
        val saveInPlace: (suspend (BookingEditRequest.Save) -> BookingEditResult)? = if (target.booking.collection == BookingCollection.SUBCONTRACTOR) {
            { request -> saveFirmBooking(session, target, request, historic) { _editor.value === controller } }
        } else {
            null
        }
        // The day hears a colleague's save while the editor is open.
        val now = (if (historic) shownHistoricNow else shownNow).mapNotNull { day ->
            val documents = day?.second?.let { if (target.booking.collection == BookingCollection.LABOUR) it.labourDocuments else it.managerDocuments }
            documents?.get(target.booking.id)?.let { bookingEditor.withUnsentEdits(session, target.booking.copy(stored = it)) }
        }
        controller = BookingEditorController(engine, target, session.timeZone, scope, deleteInPlace, saveInPlace, asked = retryAsks, stored = now) { request -> finishEdit(controller, session, target, request, historic) }
        editorScopes[controller] = scope
        // Never two editors: if one is already open, this one is dropped with its scope.
        if (!_editor.compareAndSet(null, controller)) {
            editorScopes.remove(controller)
            scope.cancel()
            return
        }
        // An online-only delete (a firm's booking) is greyed out while offline, with the rulebook's message.
        followDeleteGate(scope, engine, offlineGate, connectivity.isOnline, controller)
        followPayeNote(scope, engine, personPay, session, state.users, state.operatives, controller)
        moveJobs?.let { moves -> followMoveJobs(scope, retryAsks, controller, state.jobsUnread) { moves.choices(state, edit.booking) } }
    }

    /**
     * A firm's booking: the firm's row. The booking through its reader (`parseSubcontractorBookingDocument`:
     * `subcontractorId`), the firm matched by `normalizeDocumentId`. Null when the booking does not read or the firm is
     * not loaded.
     */
    private suspend fun firmOf(booking: EditableBooking, state: DailyOverviewState.Ready, zone: String): JsonObject? {
        val row = engine.parseSubcontractorBookings(listOf(StoredDocument(booking.id, booking.stored)), zone)?.firstOrNull() ?: return null
        val wanted = engine.normalizeDocumentId(row.text("subcontractorId") ?: return null) ?: return null
        return state.subcontractors.firstOrNull { f -> f.text("id")?.let { engine.normalizeDocumentId(it) } == wanted }
    }

    /**
     * Deletes a firm's booking while its editor stays open, which says itself what came of it. Closing the editor or the page
     * does not stop it; a refusal with the page left is said over the app, and one with the page opened again meanwhile, or
     * the editor closed ([editorOpen]), as any other booking's: "Booking not deleted".
     */
    internal suspend fun deleteFirmBooking(session: Session, target: BookingEditTarget, editorOpen: () -> Boolean): BookingEditResult = sends.async {
        bookingEditor.delete(session, target.access, target.booking, deleteSummary(target)).withFeedback(FeedbackEvent.BOOKING_DELETED).also { result ->
            val said = BookingEditRouting.deleteOutcome(result, labour = false) as? BookingEditRouting.Outcome.Message
            if (said != null && said.kind in BookingEditRouting.REFUSED + BookingEditRouting.MessageKind.RULES_UNAVAILABLE) {
                say(session, if (editorOpen()) BookingEditRouting.Outcome.NotDeletedInEditor(said) else BookingEditRouting.deleteOutcome(result, labour = true), target.about)
            }
        }
    }.await()

    /**
     * Saves a firm's booking while its editor stays open, which says itself what came of it: as [deleteFirmBooking], a refusal
     * with the editor closed meanwhile ([editorOpen]) is the page's to say, and one with the page left the app's.
     */
    internal suspend fun saveFirmBooking(
        session: Session, target: BookingEditTarget, request: BookingEditRequest.Save, historic: Boolean, editorOpen: () -> Boolean,
    ): BookingEditResult {
        val day = (if (historic) shownHistoric else shown)?.second
        return sends.async {
            saved(session, target, request, day).also { result ->
                say(session, if (editorOpen()) BookingEditRouting.editOutcomeInEditor(result, target) else BookingEditRouting.editOutcome(result, target), target.about)
            }
        }.await()
    }

    /** Edit booking's save itself, with its sound; [day]: the one it was made on. */
    private suspend fun saved(session: Session, target: BookingEditTarget, request: BookingEditRequest.Save, day: DailyOverviewState.Ready?): BookingEditResult {
        val booking = request.booking ?: target.booking
        val access = bookingEditor.accessNow(target.access, target.booking, booking, session.timeZone, day?.jobs.orEmpty(), day?.twinSmallWorks.orEmpty())
            ?: return BookingEditResult.RulesUnavailable
        return bookingEditor.saveEdit(session, access.copy(movedToJob = request.movedTo), booking, request.next, request.rate, request.summary, about = target.about)
            .withFeedback(FeedbackEvent.BOOKING_EDITED)
    }

    /** The sync list's summary of a deleted booking (its day, place and stored times). */
    private fun deleteSummary(target: BookingEditTarget): SyncSummaryBooking {
        val stored = target.booking.stored
        return SyncSummaryBooking(
            dayKey = target.dayKey,
            place = target.place,
            startTime = stored.text("workStartTime"),
            endTime = stored.text("workEndTime"),
            timeSlot = stored.text("timeSlot"),
        )
    }

    /** The editor closed (iOS sets `bookingEditTarget = nil` first), then the save or delete runs and its outcome shows. */
    private fun finishEdit(controller: BookingEditorController, session: Session, target: BookingEditTarget, request: BookingEditRequest?, historic: Boolean) {
        // Only the open editor, once: a late second answer from it (or from one already closed) does nothing.
        if (!_editor.compareAndSet(controller, null)) return
        editorScopes.remove(controller)?.cancel()
        if (request == null) return
        change(session, target, request, historic)
    }

    /** Saves or deletes [target]'s booking, to its end also when the page is left, and says what came of it. */
    internal fun change(session: Session, target: BookingEditTarget, request: BookingEditRequest, historic: Boolean) {
        // Busy before the launch, so no second editor opens while the leave check runs; cleared when it ends, even if
        // the launch is cancelled before it starts.
        if (request is BookingEditRequest.Save) leaveGate.hold()
        val day = (if (historic) shownHistoric else shown)?.second
        sends.launch {
            when (request) {
                // RULEBOOK 1.16.0 §5, §9: when the slot or times change, leave on that day is ticked or dropped first
                // (iOS `saveOperativeBookingEdit` / `saveManagerBookingEdit`, `leaveGate.runSingle`).
                is BookingEditRequest.Save -> leaveGate.runSingle(
                    check = leaveCheck,
                    target = target,
                    request = request,
                    people = leavePeople(session, historic),
                    timeZone = session.timeZone,
                    rulesUnavailable = { say(session, BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE), target.about) },
                    mayAsk = { viewModelScope.isActive },
                    notAsked = { say(session, BookingEditRouting.notAsked(target), target.about) },
                ) {
                    sends.launch { say(session, BookingEditRouting.editOutcome(saved(session, target, request, day), target), target.about) }
                }
                BookingEditRequest.Delete -> {
                    val summary = deleteSummary(target)
                    // A refused labour delete is the "Booking not deleted" alert (iOS `DailyOverviewView.swift:1071–1082`); a
                    // firm's booking never comes here (it is deleted with its editor open, see `deleteInPlace`).
                    // A delete that went ahead on a day of a signed timesheet is iOS's "Booking deleted" alert with
                    // `bookingDeleteSignedTimesheetWarning` (known issue #57).
                    val people = leavePeople(session, historic)
                    say(session, BookingDeleteWarning.deleteOutcome(
                        delete = { bookingEditor.delete(session, target.access, target.booking, summary).withFeedback(FeedbackEvent.BOOKING_DELETED) },
                        outcome = { BookingEditRouting.deleteOutcome(it, labour = target.booking.collection == BookingCollection.LABOUR) },
                        sheets = {
                            people?.let { signedTimesheets.sheets(session.organizationId, target.booking, it.users, it.operatives, session.timeZone) }
                        },
                        warning = { sheets -> bookingEditor.deleteWarning(target.booking, session.timeZone, sheets)?.value },
                    ), target.about)
                }
            }
        }.invokeOnCompletion { if (request is BookingEditRequest.Save) leaveGate.release() }
    }

    /**
     * The organisation's leave, roster and catalogue as the day's live listeners last gave them (iOS `holidayStore.bookings`,
     * `userStore.organizationUsers`, `operativeStore.allOperatives` at Save). Null when no day of this session is loaded.
     */
    private fun leavePeople(session: Session, historic: Boolean): LeavePeople? {
        val (shownSession, state) = (if (historic) shownHistoric else shown) ?: return null
        if (shownSession != session) return null
        return LeavePeople(
            leave = state.holidays, users = state.users, operatives = state.operatives,
            booked = ScheduleBookingModel.workingHours(state.settings)?.let { hours -> BookedAlready(state.labourRows, state.managerRows, state.jobs, state.twinSmallWorks, hours) },
        )
    }

    /** The screen has shown the notice [id] (a newer one stays). */
    fun noticeShown(id: Long) = notices.done(id)
}

/**
 * A day as its screen shows it, from the day read and what waits to be sent ([marks]). The day can be there and only its words
 * without an answer: [present] is then asked again on each Try again ([asked]), as the day itself is.
 */
internal fun dayUi(
    day: Flow<DailyOverviewState>, marks: Flow<BookingPendingSync>, asked: Flow<Unit>?, present: suspend (DailyOverviewState, BookingPendingSync) -> OverviewUi,
): Flow<OverviewUi> = combine(day, marks) { state, queued -> present(state, queued) }.startedAgain(asked) { it == OverviewUi.RulesUnavailable }

/**
 * The bookings to download for the days shown ([shown]: today, the day picked, Date Overview's day): each day and the day
 * before and after it (`addCalendarDayKeys` ±1), sorted, each once. The steps go in one `addCalendarDayKeysEach` trip
 * (the same JSON per step as the single call); with no answer only the days shown are loaded, as when every single call
 * failed before.
 */
internal suspend fun RulebookEngine.overviewDaysToLoad(shown: List<String>): List<String> {
    val days = shown.distinct()
    val around = addCalendarDayKeysEach(days.flatMap { listOf(it to -1, it to 1) })
    return days.flatMapIndexed { n, key -> if (around == null) listOf(key) else listOf(around[2 * n], key, around[2 * n + 1]) }
        .distinct().sorted()
}
