package us.projectplanner.android.ui.overview

import us.projectplanner.android.data.BookingEditResult
import kotlinx.coroutines.async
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
import us.projectplanner.android.ui.booking.BookingEditTarget
import us.projectplanner.android.ui.booking.BookingEditOptions
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.BookingLeaveGate
import us.projectplanner.android.ui.booking.followDeleteGate
import us.projectplanner.android.ui.booking.followPayeNote
import us.projectplanner.android.data.BookingLeaveCheck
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
import us.projectplanner.android.rulebook.leaveHalfDayLabelEach
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.dates.DayPickerBounds
import us.projectplanner.android.rulebook.siteMapLeavePeople
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.effectivePermissions
import java.time.Instant
import javax.inject.Inject
import us.projectplanner.android.ui.booking.PendingChangeUi
import us.projectplanner.android.ui.booking.pendingChange

/** What the Daily Overview screen and Home's today card show. */
sealed interface OverviewUi {
    data object Loading : OverviewUi
    data object RulesUnavailable : OverviewUi
    data class Ready(val view: OverviewView) : OverviewUi
}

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
    private val engine: RulebookEngine,
    private val bookingEditor: BookingEditor,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    private val signedTimesheets: SignedTimesheetSheets,
    private val personPay: BookingPersonPay,
    outbox: OutboxStore,
    pendingWrites: PendingWrites,
) : ViewModel() {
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
    @Volatile private var shown: Pair<Session, DailyOverviewState.Ready>? = null
    @Volatile private var shownHistoric: Pair<Session, DailyOverviewState.Ready>? = null

    /** Date Overview's days (iOS `HistoricDailyOverviewView`): its calendar's ends and the day it shows. */
    private val dateDays = DateOverviewDays(engine)

    /**
     * Date Overview while it is open, with the days its calendar offers (the rulebook's: today in the organisation's
     * zone and `addCalendarDayKeys(today, ∓365)`, `PickedDay.dateOverviewBounds`). Null: closed.
     */
    val dateOverview: StateFlow<DayPickerBounds?> = dateDays.bounds

    /** Today, always (Home's card). */
    val today: StateFlow<OverviewUi> = dayFlow(todayKey, Slot.TODAY)

    /** The day the Daily Overview screen shows. */
    val selected: StateFlow<OverviewUi> = dayFlow(selectedKey, Slot.SELECTED)

    /** Date Overview's day (iOS `DailyOverviewView(displayDate:)` under the calendar). */
    val historic: StateFlow<OverviewUi> = dayFlow(dateDays.day, Slot.HISTORIC)

    private val _editor = MutableStateFlow<BookingEditorController?>(null)

    /** Edit booking while it is open (wave 3 slice 3 part C1). */
    val editor: StateFlow<BookingEditorController?> = _editor

    /** "Check these days" after Edit booking's Save, when the slot or times change (known issue #56). */
    val leaveGate = BookingLeaveGate()

    private val leaveCheck = BookingLeaveCheck(engine)

    private val _notice = MutableStateFlow<BookingEditRouting.Notice?>(null)

    /**
     * What the last save or delete came to, until the screen has shown it (owner question Q23). Each carries a new id,
     * so the same message twice shows twice.
     */
    val notice: StateFlow<BookingEditRouting.Notice?> = _notice

    private val noticeIds = java.util.concurrent.atomic.AtomicLong(0)

    private fun post(outcome: BookingEditRouting.Outcome) {
        _notice.value = BookingEditRouting.Notice(noticeIds.incrementAndGet(), outcome)
    }

    /** Set while a row's editor is being opened, so two quick taps open one editor. */
    private val opening = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The open editor's own scope, by controller (cancelled when it closes). */
    private val editorScopes = java.util.concurrent.ConcurrentHashMap<BookingEditorController, CoroutineScope>()

    /**
     * Whether this person may open Daily Overview: not in operative mode (`taskViewerRole`) and the `dailyOverview`
     * permission in effect (`effectivePermissions`). iOS: `UserStore.canViewDailyOverview`. Null while it is worked out;
     * false when the engine had no answer (the card is hidden rather than guessed).
     */
    private val _canOpen = MutableStateFlow<Boolean?>(null)
    val canOpen: StateFlow<Boolean?> = _canOpen

    private var opened = false

    /**
     * Opens the day from the session's shared data once. A new session gets a new view model (`SessionViewModelScope`).
     */
    fun open(session: Session, shared: SessionDataViewModel) {
        if (opened) return
        opened = true
        viewModelScope.launch {
            // The engine may be restarting: ask again (1 s, 2 s … 30 s) rather than hide the card for the session.
            var wait = 1_000L
            var allowed: Boolean? = null
            while (allowed == null) {
                val role = engine.taskViewerRole(session.userDocument)
                val permissions = engine.effectivePermissions(session.userDocument)
                if (role != null && permissions != null) {
                    allowed = !role.flag("isOperativeMode") && permissions.flag("dailyOverview")
                } else {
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
                data.value = session to DailyOverviewData(engine, org, shared.listener, session, shared.bankHolidays, viewModelScope)
                showDayNow(pendingDay)
                pendingDay = null
            }
            followMidnight(session)
        }
    }

    /**
     * At each organisation midnight (`organizationDayStartMs` of tomorrow, never the phone's zone) today moves on; the
     * day shown moves with it when it was today.
     */
    private suspend fun followMidnight(session: Session) {
        while (true) {
            val today = todayKey.value
            val tomorrow = today?.let { engine.addCalendarDayKeys(it, 1) }
            val startMs = tomorrow?.let { engine.organizationDayStartMs(it, session.timeZone) }
            val now = System.currentTimeMillis()
            delay(((startMs ?: (now + 60_000)) - now).coerceIn(1_000, 25 * 60 * 60 * 1000L))
            val key = engine.dayKeyInOrganizationZone(Instant.now().toString(), session.timeZone) ?: continue
            days.withLock {
                if (key != todayKey.value) {
                    if (selectedKey.value == todayKey.value) selectedKey.value = key
                    todayKey.value = key
                    need()
                }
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
                // A new visit starts with Date Overview closed (this view model outlives the page: Home's card shares it).
                dateDays.close()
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

    /** Back to today, in the organisation's zone. */
    fun goToToday() {
        viewModelScope.launch { days.withLock { goToTodayNow() } }
    }

    /** Day changes run one after another, so quick taps each move a day. */
    private val days = Mutex()

    private suspend fun goToTodayNow() {
        val session = data.value?.first ?: return
        val key = engine.dayKeyInOrganizationZone(Instant.now().toString(), session.timeZone) ?: return
        todayKey.value = key
        selectedKey.value = key
        need()
    }

    /** The day before (−1) or after (+1) the one shown. */
    fun shift(days: Int) {
        viewModelScope.launch {
            this@DailyOverviewViewModel.days.withLock {
                val current = selectedKey.value ?: return@withLock
                selectedKey.value = engine.addCalendarDayKeys(current, days) ?: return@withLock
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
                    post(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))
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
                combine(overview.day(dayKey), marks) { state, queued -> present(session, state, slot, queued) }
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
            // No leave answer: the day still shows, with iOS's "could not be worked out" line in Annual leave.
            val leave = engine.overviewLeaveRows(state, session.timeZone)
            val withEdits = slot != Slot.TODAY
            val editable = if (withEdits) {
                if (slot == Slot.HISTORIC) shownHistoric = session to state else shown = session to state
                editableRows(session, state)
            } else emptySet()
            val pendingRows = if (withEdits) pendingRows(session, state, queued) else emptyMap()
            // The mark's words are the rulebook's (`OFFLINE_PENDING_SYNC_LABEL`); with no answer no mark is shown.
            val pendingLabel = if (pendingRows.isEmpty()) null else engine.offlinePendingSyncLabel()
            // No label or no hours texts (`formatOverviewHours` inside `dailyOverviewDay`): "Couldn't load the rules".
            // iOS `canBookLabour` (`canOpenJobScheduling`) and web (owner decision 8 Dec, "Any admin or manager"): the
            // cards' "Book labour" is `canScheduleOperatives`. No answer: no button. A viewer whose warning scope cannot
            // list unbooked labour is told so on the page (`warningScopeListsUnbookedLabour`, 1.146.0).
            val canBookLabour = withEdits && engine.canScheduleOperatives(session.userDocument) == true
            val view = label?.let { OverviewView.from(state, it, leave, editable, if (pendingLabel == null) emptySet() else pendingRows.keys, pendingLabel, canBookLabour) }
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

    /**
     * A row's stored booking (iOS `RowDocuments`): labour (`op-`), manager schedule (`mgr-`) and subcontractor rows. A
     * subcontractor row carries no `bookingId`; its id is `sub-{booking id}` (`dailyOverviewDay`, iOS DailyOverviewView
     * `openEditSheet` reads it the same way).
     */
    private fun storedBooking(row: JsonObject, state: DailyOverviewState.Ready): EditableBooking? {
        return when (row.text("kind")) {
            "operative" -> row.text("bookingId")?.let { id -> state.labourDocuments[id]?.let { EditableBooking(BookingCollection.LABOUR, id, it) } }
            "manager" -> row.text("bookingId")?.let { id -> state.managerDocuments[id]?.let { EditableBooking(BookingCollection.MANAGER_SCHEDULE, id, it) } }
            "subcontractor" -> row.text("id")?.takeIf { it.startsWith(SUB_ROW_PREFIX) }?.removePrefix(SUB_ROW_PREFIX)?.let { id ->
                state.subcontractorDocuments[id]?.let { EditableBooking(BookingCollection.SUBCONTRACTOR, id, it) }
            }
            else -> null
        }
    }

    /** A row Edit booking can open, with the job its card names (null for Site survey). */
    private data class EditRow(val row: JsonObject, val booking: EditableBooking, val job: JsonObject?, val place: String?)

    /**
     * The By project and Site survey rows that open Edit booking. "Other" rows stay read only, and an "Unknown job" card
     * (no loaded job) too, as iOS.
     */
    private fun editRows(state: DailyOverviewState.Ready): List<EditRow> {
        val out = mutableListOf<EditRow>()
        for (card in state.day.objects("jobCards")) {
            val jobId = card.text("jobId") ?: continue
            val job = state.jobs.firstOrNull { it.text("id") == jobId } ?: continue
            val place = "${card.text("jobNumber").orEmpty()} ${card.text("siteName").orEmpty()}".trim()
            for (row in card.objects("people")) storedBooking(row, state)?.let { out += EditRow(row, it, job, place) }
        }
        for (row in state.day.objects("siteSurveyRows")) storedBooking(row, state)?.let { out += EditRow(row, it, null, null) }
        return out
    }

    /**
     * `canScheduleOperatives` (iOS `canOpenJobScheduling`, `canBookLabour`) and `canWriteBooking` for each row's booking
     * ([BookingEditor.mayEdit]). No answer: not editable (never a guess).
     */
    private suspend fun editableRows(session: Session, state: DailyOverviewState.Ready): Set<String> {
        if (engine.canScheduleOperatives(session.userDocument) != true) return emptySet()
        val viewer = state.viewer ?: return emptySet()
        return editRows(state).filter { r ->
            bookingEditor.mayEdit(BookingAccess(viewer, r.job, state.managers), r.booking, session.timeZone) == true
        }.mapNotNull { it.row.text("id") }.toSet()
    }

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
        val edit = editRows(state).firstOrNull { it.row.text("id") == rowId }?.let { it.copy(booking = bookingEditor.withUnsentEdits(session, it.booking)) } ?: return
        val viewer = state.viewer ?: return
        val access = BookingAccess(viewer, edit.job, state.managers)
        // No answer for the day's rules: the screen says so rather than opening an editor that would guess.
        val policy = state.settings["payrollPolicy"] as? JsonObject
        val organization = state.organization
        val dayLabel = engine.timesheetChangeDayLabel(state.dayKey)
        val remove = bookingEditor.removeAction(access, edit.booking, session.timeZone)
        if (policy == null || organization == null || dayLabel == null) {
            post(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))
            return
        }
        val place = edit.place ?: siteSurveyPlace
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
        )
        val scope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[kotlinx.coroutines.Job]))
        lateinit var controller: BookingEditorController
        // A firm's booking is deleted with its editor open, which closes only once the booking is gone (iOS
        // `SubcontractorBookingEditSheet.deleteBooking`, `SubcontractorBookingEditSheet.swift:150–166`). The delete runs in the
        // screen's scope, so closing the editor meanwhile does not stop it.
        val deleteInPlace: (suspend () -> BookingEditResult)? = if (target.booking.collection == BookingCollection.SUBCONTRACTOR) {
            { viewModelScope.async { bookingEditor.delete(session, target.access, target.booking, deleteSummary(target)).withFeedback(FeedbackEvent.BOOKING_DELETED) }.await() }
        } else {
            null
        }
        controller = BookingEditorController(engine, target, session.timeZone, scope, deleteInPlace) { request -> finishEdit(controller, session, target, request, historic) }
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
        // Busy before the launch, so no second editor opens while the leave check runs; cleared when it ends, even if
        // the launch is cancelled before it starts.
        if (request is BookingEditRequest.Save) leaveGate.hold()
        viewModelScope.launch {
            when (request) {
                // RULEBOOK 1.16.0 §5, §9: when the slot or times change, leave on that day is ticked or dropped first
                // (iOS `saveOperativeBookingEdit` / `saveManagerBookingEdit`, `leaveGate.runSingle`).
                is BookingEditRequest.Save -> leaveGate.runSingle(
                    check = leaveCheck,
                    target = target,
                    request = request,
                    people = leavePeople(session, historic),
                    timeZone = session.timeZone,
                    rulesUnavailable = { post(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE)) },
                ) {
                    viewModelScope.launch {
                        post(BookingEditRouting.saveOutcome(
                            bookingEditor.saveEdit(session, target.access, target.booking, request.next, request.rate, request.summary)
                                .withFeedback(FeedbackEvent.BOOKING_EDITED),
                        ))
                    }
                }
                BookingEditRequest.Delete -> {
                    val summary = deleteSummary(target)
                    // A refused labour delete is the "Booking not deleted" alert (iOS `DailyOverviewView.swift:1071–1082`); a
                    // firm's booking never comes here (it is deleted with its editor open, see `deleteInPlace`).
                    // A delete that went ahead on a day of a signed timesheet is iOS's "Booking deleted" alert with
                    // `bookingDeleteSignedTimesheetWarning` (known issue #57).
                    val people = leavePeople(session, historic)
                    post(BookingDeleteWarning.deleteOutcome(
                        delete = { bookingEditor.delete(session, target.access, target.booking, summary).withFeedback(FeedbackEvent.BOOKING_DELETED) },
                        outcome = { BookingEditRouting.deleteOutcome(it, labour = target.booking.collection == BookingCollection.LABOUR) },
                        sheets = {
                            people?.let { signedTimesheets.sheets(session.organizationId, target.booking, it.users, it.operatives, session.timeZone) }
                        },
                        warning = { sheets -> bookingEditor.deleteWarning(target.booking, session.timeZone, sheets)?.value },
                    ))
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
        return LeavePeople(leave = state.holidays, users = state.users, operatives = state.operatives)
    }

    /** The screen has shown the notice [id] (a newer one stays). */
    fun noticeShown(id: Long) {
        _notice.update { if (it?.id == id) null else it }
    }
}

/** `dailyOverviewDay`'s id prefix for a subcontractor booking row (`sub-{booking id}`). */
private const val SUB_ROW_PREFIX = "sub-"

/** A rulebook answer's boolean field (true only when the rulebook said true). */
private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true"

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

/**
 * The day's annual leave rows: the records `dailyOverviewDay` lists (`holidayIds`), each with the person's name from
 * `siteMapLeaveSummary` (the readers' names) and the slot from `leaveHalfDayLabel` under the day's working hours, every
 * row's slot in one `leaveHalfDayLabelEach` trip. Null when any answer is missing (the day shows "could not be worked
 * out").
 */
internal suspend fun RulebookEngine.overviewLeaveRows(state: DailyOverviewState.Ready, timeZone: String): List<LeaveRow>? {
    val ids = state.day.strings("holidayIds")
    if (ids.isEmpty()) return emptyList()
    val records = state.holidays.filter { it.text("id") in ids }
    // The reader's row whole (former and same-email ids included, for `personIdSet`), with its name as `name`.
    val roster = state.users.map { user -> JsonObject(user + ("name" to (user["displayName"] ?: JsonNull))) }
    val people = siteMapLeavePeople(JsonObject(mapOf(
        "records" to JsonArray(records),
        "dayKey" to JsonPrimitive(state.dayKey),
        "timeZone" to JsonPrimitive(timeZone),
        "nonWorkingDayKeys" to JsonArray(state.bankHolidayDayKeys.map(::JsonPrimitive)),
        "roster" to JsonArray(roster),
        "operatives" to JsonArray(state.operatives),
    ))) ?: return null
    val policy = state.settings["payrollPolicy"] ?: JsonNull
    val listed = ids.mapNotNull { id -> records.firstOrNull { it.text("id") == id }?.let { id to it } }
    val slots = leaveHalfDayLabelEach(listed.map { (_, record) -> record.text("timeSlot") ?: "" }, policy) ?: return null
    return listed.mapIndexed { n, (id, _) ->
        val person = people.firstOrNull { p -> id in p.strings("recordIds") }
        LeaveRow(id = id, name = person?.text("name"), slot = slots[n])
    }
}
