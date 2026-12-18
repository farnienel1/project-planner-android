package us.projectplanner.android.ui.schedule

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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.GridBooking
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.BookingPendingSync
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingRemoveAction
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.data.JobScheduleData
import us.projectplanner.android.data.JobScheduleState
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.bookingSaveOutcome
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.englishDayKeyTexts
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.ui.booking.BookingDeleteWarning
import us.projectplanner.android.ui.booking.BookingEditOptions
import us.projectplanner.android.ui.booking.BookingEditRequest
import us.projectplanner.android.ui.booking.BookingEditTarget
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.BookingLeaveGate
import us.projectplanner.android.data.BookingLeaveCheck
import us.projectplanner.android.data.LeavePeople
import us.projectplanner.android.ui.booking.followDeleteGate
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/** One tile, as `scheduleDayCell` / `subcontractorScheduleCell` / `jobScheduleLeaveMarks` word it. */
data class GridTileUi(
    val dayKey: String,
    /** The rulebook's tone ("standard", "split", "otOnly", "halfDay"…); null on an empty day. Picks the colour. */
    val tone: String?,
    val headline: String?,
    val caption: String?,
    val standardText: String?,
    val overtimeText: String?,
    /** The leave mark's label ("AL", "AL?", "AM AL"…), when the person is on leave. */
    val leave: String?,
    val leavePending: Boolean,
    /** The tile's bookings ([GridEditRouting.key]), in the order iOS lists them. */
    val bookings: List<String> = emptyList(),
    /** A tap opens Edit booking or the chooser ([GridEditRouting.opens], from `canWriteBooking`). */
    val opens: Boolean = false,
    /** The rulebook calls this day a weekend (`isWeekendDayKey`): an empty tile is shaded. Colour only (known issue #116). */
    val weekend: Boolean = false,
    /**
     * An empty tile (no booking, no leave mark) on a person's row that opens Quick Add (slice S6, iOS
     * `openSchedulingBooking` `.emptyDay`): `canWriteBooking` allows a labour booking on this job and the row is one
     * [QuickAddTiles.people] allows (bookable, booked as an operative). Where Quick Add saves has no rule yet (P201), so
     * the sheet's Save stays off.
     */
    val quickAdd: Boolean = false,
    /** The day for TalkBack ("16 Dec 2026", `englishDayKeyText` `dayShortMonthYear`), on a Quick Add tile. */
    val spokenDay: String? = null,
)

/** The chooser for a tile with several bookings (iOS `schedulingDayChooserSheet`). */
data class GridChooserUi(
    val rowKey: String,
    val dayKey: String,
    /** The row's name (the title). */
    val title: String,
    /** The tile's `scheduleDayCell` / `subcontractorScheduleCell` headline (the list's header). */
    val headline: String?,
    val choices: List<GridChoiceUi>,
)

/**
 * One booking in the chooser: [start]–[end] · [hours] from the rulebook's answers (or [hours] alone), its collection for
 * the place line ("Labour · C1 One"), and whether `canWriteBooking` lets this person open it.
 */
data class GridChoiceUi(val key: String, val collection: String, val start: String?, val end: String?, val hours: String, val editable: Boolean)

data class GridRowUi(val key: String, val name: String, val unresolved: Boolean, val tiles: List<GridTileUi>)

sealed interface JobSchedulingUi {
    data object Loading : JobSchedulingUi
    data object RulesUnavailable : JobSchedulingUi
    data object Locked : JobSchedulingUi
    data object NotFound : JobSchedulingUi

    data class Ready(
        val jobNumber: String,
        val siteName: String,
        val smallWorks: Boolean,
        val todayKey: String,
        val weekStartKey: String,
        val dayKeys: List<String>,
        val people: List<GridRowUi>,
        val subcontractors: List<GridRowUi>,
        val legend: List<String>,
        val offline: Boolean,
        /** The bank holidays could not be loaded: the leave marks were worked out without them (a small notice). */
        val holidaysMissing: Boolean = false,
        /** The day list under the grid (A29; iOS `schedulingDayCard`), one card per day of the week. */
        val days: List<JobDayUi> = emptyList(),
        /** `OFFLINE_PENDING_SYNC_LABEL` when a day list row is pending; null otherwise, or with no rulebook answer (no mark). */
        val pendingLabel: String? = null,
        /**
         * "Book people" opens Schedule booking (iOS `schedulingDualActions`): `canWriteBooking` for a labour booking on
         * this job (iOS `ScheduleGridTapGate.scheduleDay`). No answer, or no viewer yet: false, for everyone, admins
         * included (RULEBOOK §37, 1.125.0 P198; iOS's admin fallback without an answer is Swift-only and differs).
         */
        val mayBookPeople: Boolean = false,
        /**
         * "Book a sub" opens Schedule subcontractor (S8; iOS `schedulingDualActions`): `canWriteBooking` for a
         * subcontractor booking on this job (iOS `ScheduleGridTapGate.scheduleDay(subcontractor: true)`). No answer, or no
         * viewer yet: false.
         */
        val mayBookSub: Boolean = false,
    ) : JobSchedulingUi
}

/**
 * A job's scheduling week. Gate: `canScheduleOperatives` (iOS shows the grid to schedulers only). Rows and tiles are
 * [JobScheduleData]'s; this picks the week, and opens Edit booking from a tile (wave 3 slice 3 part C2): a tile whose
 * booking `canWriteBooking` lets this person edit ([BookingEditor.mayEdit], iOS `ScheduleGridTapGate`) opens the editor,
 * a tile with several bookings the chooser. An empty tile on a person's row opens Quick Add (slice S6) when
 * `canWriteBooking` allows a labour booking on this job; its Save waits on web proposal P201 (known issue #140).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobSchedulingViewModel @Inject constructor(
    private val engine: RulebookEngine,
    private val bookingEditor: BookingEditor,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    private val signedTimesheets: SignedTimesheetSheets,
    outbox: OutboxStore,
    pendingWrites: PendingWrites,
) : ViewModel() {
    /** Which bookings still have a change on this phone the server has not confirmed (the day list's "Pending sync"). */
    private val pending = BookingPendingSync.snapshots(outbox, pendingWrites)

    private enum class Gate { Asking, Unanswered, Open, Locked }

    private val gate = MutableStateFlow(Gate.Asking)
    private val data = MutableStateFlow<JobScheduleData?>(null)
    private val week = MutableStateFlow<String?>(null)
    private var jobId = ""
    private var smallWorks = false
    private var session: Session? = null
    private var need: ((List<String>) -> Unit)? = null
    private val neededDays = MutableStateFlow<List<String>>(emptyList())
    private val visits = PageVisit(viewModelScope)

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    val ui: StateFlow<JobSchedulingUi> = merge(
        combine(gate, data, week) { g, d, w -> Triple(g, d, w) }
            .flatMapLatest { (g, d, w) ->
                when (g) {
                    Gate.Asking -> flowOf(JobSchedulingUi.Loading)
                    Gate.Unanswered -> flowOf(JobSchedulingUi.RulesUnavailable)
                    Gate.Locked -> flowOf(JobSchedulingUi.Locked)
                    Gate.Open -> if (d == null || w == null) flowOf(JobSchedulingUi.Loading) else combine(d.week(jobId, w), pending) { state, marks -> present(state, marks) }
                }
            },
        neededDays.askedWhileShown<JobSchedulingUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobSchedulingUi.Loading)

    /**
     * Opens [jobId]'s grid for the page visit [visit] (a token the page keeps with `rememberSaveable`). The same visit
     * again (rotation, back from a page above) keeps the week shown; a new visit or another job starts on this week.
     */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String?, visit: String) {
        val started = visits.start(visit) {
            gate.value = Gate.Asking
            data.value = null
            week.value = null
            neededDays.value = emptyList()
            shown = null
            _chooser.value = null
            _quickAdd.value = null
            _notice.value = null
            _editor.value?.let { open -> if (_editor.compareAndSet(open, null)) editorScopes.remove(open)?.cancel() }
        }
        if (!started) return
        this.session = session
        this.jobId = jobId
        smallWorks = kind == "smallWorks"
        val scope = visits.scope
        scope.launch {
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }) { engine.canScheduleOperatives(session.userDocument) }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            data.value = JobScheduleData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, scope), shared.bankHolidays)
            need = { days -> shared.need("jobScheduling", days) }
            askUntilAnswered({ gate.value = Gate.Unanswered }) {
                engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(System.currentTimeMillis()), session.timeZone)?.let { show(it); true }
            }
            gate.value = Gate.Open
        }
    }

    /** Shows the week holding [dayKey] (after Schedule booking saved, iOS `onBooked`: the first day booked). */
    fun showWeekOf(dayKey: String) {
        if (session == null) return
        show(dayKey)
    }

    /** The week before or after. */
    fun shift(weeks: Int) {
        val current = week.value ?: return
        visits.scope.launch { engine.addCalendarDayKeys(current, 7 * weeks)?.let(::show) }
    }

    private fun show(dayKey: String) {
        week.value = dayKey
        val session = session ?: return
        visits.scope.launch {
            val answer = engine.organizationWeek(dayKey, session.timeZone) ?: return@launch
            neededDays.value = (answer["dayKeys"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        }
    }

    private suspend fun present(state: JobScheduleState, marks: BookingPendingSync): JobSchedulingUi = when (state) {
        JobScheduleState.Loading -> JobSchedulingUi.Loading
        JobScheduleState.RulesUnavailable -> JobSchedulingUi.RulesUnavailable
        JobScheduleState.NotFound -> JobSchedulingUi.NotFound
        is JobScheduleState.Ready -> {
            val editable = editableKeys(state)
            val mayBookSub = mayBook(state, BookingCollection.SUBCONTRACTOR)
            val organizationId = session?.organizationId
            // iOS `PendingSyncIndicator(booking:)` / `(managerBooking:)` on the day list's rows: the queue or a write
            // Firestore still holds. No organisation yet: no mark.
            val days = JobDayList.days(state.dayKeys, state.todayKey, state.people, state.subcontractors, editable) { collection, id ->
                organizationId != null && marks.isPending(organizationId, collection, id)
            }
            val anyPending = days.any { d -> d.rows.any { it.pending } }
            val mayBook = mayBook(state, BookingCollection.LABOUR)
            // The rows whose empty tiles open Quick Add (`isBookablePerson`, `labourBookingKind`); no answer: none.
            val quickAddPeople = if (mayBook) QuickAddTiles.people(engine, state.people, state.users, state.operatives).orEmpty() else emptySet()
            shown = Shown(state, editable, mayBook, quickAddPeople, mayBookSub)
            val spoken = if (quickAddPeople.isNotEmpty()) engine.englishDayKeyTexts(state.dayKeys, SPOKEN_DAY_STYLE)?.let { state.dayKeys.zip(it).toMap() } else null
            JobSchedulingUi.Ready(
                jobNumber = state.job.text("jobNumber").orEmpty(),
                siteName = state.job.text("siteName").orEmpty(),
                smallWorks = smallWorks,
                todayKey = state.todayKey,
                weekStartKey = state.weekStartKey,
                dayKeys = state.dayKeys,
                people = state.people.map { row(it, editable, state.weekendDayKeys, spoken = spoken.takeIf { _ -> it.key in quickAddPeople }) },
                subcontractors = state.subcontractors.map { row(it, editable, state.weekendDayKeys, bookEmpty = mayBookSub) },
                legend = state.legend,
                offline = state.failedSources > 0,
                holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
                days = days,
                // The mark's words are the rulebook's; with no answer no mark is shown.
                pendingLabel = if (anyPending) engine.offlinePendingSyncLabel() else null,
                mayBookPeople = mayBook,
                mayBookSub = mayBookSub,
            )
        }
    }

    /**
     * `canWriteBooking` for a new booking of [collection] on this job (iOS `ScheduleGridTapGate.scheduleDay`). No answer, or
     * no viewer yet: false for everyone, admins included ([GridEditRouting.mayBookPeople], RULEBOOK §37, 1.125.0 P198).
     */
    private suspend fun mayBook(state: JobScheduleState.Ready, collection: String): Boolean =
        GridEditRouting.mayBookPeople(state.viewer?.let { viewer ->
            val booking = JsonObject(mapOf("collection" to JsonPrimitive(collection), "projectId" to JsonPrimitive(jobId)))
            engine.canWriteBooking(viewer, booking, state.job, state.managers)
        })

    // MARK: - Edit booking (wave 3 slice 3 part C2; iOS ProjectDetailView handleSchedulingCellTap / bookingEditTarget)

    /**
     * The week as last shown, the tile bookings this person may edit (iOS keeps the bookings on the tiles), and whether
     * they may book a firm on this job ([mayBookSub]).
     */
    private data class Shown(
        val state: JobScheduleState.Ready,
        val editable: Set<String>,
        val mayBook: Boolean = false,
        /** [QuickAddTiles.people]: the rows whose empty tiles open Quick Add. */
        val quickAddPeople: Set<String> = emptySet(),
        val mayBookSub: Boolean = false,
    )

    private val _bookSub = MutableStateFlow(0L)

    /**
     * Counts each time an empty day of a firm's row asks for Schedule subcontractor (iOS `openSchedulingBooking`:
     * `scheduleDay(subcontractor: true)` → `showingScheduleSubcontractor`); the screen opens it once per new value.
     */
    val bookSub: StateFlow<Long> = _bookSub

    @Volatile private var shown: Shown? = null

    private val _editor = MutableStateFlow<BookingEditorController?>(null)

    /** Edit booking while it is open. */
    val editor: StateFlow<BookingEditorController?> = _editor

    /** "Check these days" after Edit booking's Save, when the slot or times change (known issue #56). */
    val leaveGate = BookingLeaveGate()

    private val leaveCheck = BookingLeaveCheck(engine)

    private val _chooser = MutableStateFlow<GridChooserUi?>(null)

    /** The chooser while it is open (a tile with several bookings). */
    val chooser: StateFlow<GridChooserUi?> = _chooser

    private val _notice = MutableStateFlow<GridEditRouting.Notice?>(null)

    /** What the last save or delete came to, until the screen has shown it. */
    val notice: StateFlow<GridEditRouting.Notice?> = _notice

    private val noticeIds = AtomicLong(0)
    private val opening = AtomicBoolean(false)
    private val editorScopes = ConcurrentHashMap<BookingEditorController, CoroutineScope>()

    private fun post(outcome: GridEditRouting.Outcome, words: BookingSaveOutcomeText? = null) {
        _notice.value = GridEditRouting.Notice(noticeIds.incrementAndGet(), outcome, words)
    }

    /**
     * A save's alert, worded by the rulebook (`bookingSaveOutcome` with `edit: true`, 1.125.0 P187 / P188; iOS
     * `ScheduleBookingSaveAlert.forEdit` until it syncs). No answer: the notice carries no words and the screen says
     * "Couldn't load the rules — try again".
     */
    private suspend fun postSave(outcome: GridEditRouting.Outcome) {
        val result = GridEditRouting.saveResult(outcome)
        val words = result?.let { engine.bookingSaveOutcome(listOf(it), everyClashingDayDropped = false, edit = true)?.value }
        post(outcome, words)
    }

    /** The screen has shown the notice [id] (a newer one stays). */
    fun noticeShown(id: Long) {
        _notice.update { if (it?.id == id) null else it }
    }

    /**
     * `canWriteBooking` for every booking on the week's tiles ([BookingEditor.mayEdit]; iOS `ScheduleGridTapGate`).
     * No answer, or no viewer yet: not editable (never a guess; iOS's admin fallback without an answer is Swift-only).
     */
    private suspend fun editableKeys(state: JobScheduleState.Ready): Set<String> {
        val viewer = state.viewer ?: return emptySet()
        val zone = session?.timeZone ?: return emptySet()
        val access = BookingAccess(viewer, state.job, state.managers)
        val out = HashSet<String>()
        for (row in state.people + state.subcontractors) for (cell in row.cells) for (b in cell.bookings) {
            if (bookingEditor.mayEdit(access, b.booking, zone) == true) out += keyOf(b)
        }
        return out
    }

    private fun find(rowKey: String, dayKey: String): Triple<Shown, GridRow, us.projectplanner.android.data.GridCell>? {
        val s = shown ?: return null
        val row = (s.state.people + s.state.subcontractors).firstOrNull { it.key == rowKey } ?: return null
        val cell = row.cells.firstOrNull { it.dayKey == dayKey } ?: return null
        return Triple(s, row, cell)
    }

    /** A tile was tapped (iOS `handleSchedulingCellTap`). */
    fun tapTile(rowKey: String, dayKey: String) {
        // An editor already opening (its rules still loading) or open, or the chooser up: one at a time.
        if (_editor.value != null || _chooser.value != null || _quickAdd.value != null || leaveGate.isOpen || opening.get()) return
        val (s, row, cell) = find(rowKey, dayKey) ?: return
        if (QuickAddTiles.opens(_quickAdd.value != null, s.mayBook, s.quickAddPeople, row, cell)) {
            openQuickAdd(s, row, dayKey)
            return
        }
        // A firm's row with no booking that day opens Schedule subcontractor when `canWriteBooking` allows a new firm
        // booking on this job (iOS `openSchedulingBooking`, `ProjectDetailView.swift:1690–1698`).
        if (cell.bookings.isEmpty() && s.mayBookSub && s.state.subcontractors.any { it.key == row.key }) {
            _bookSub.update { it + 1 }
            return
        }
        when (val tap = GridEditRouting.tap(cell.bookings.map(::keyOf), s.editable)) {
            GridEditRouting.Tap.Nothing -> Unit
            is GridEditRouting.Tap.Open -> openEditor(rowKey, dayKey, tap.key)
            is GridEditRouting.Tap.Choose -> _chooser.value = GridChooserUi(
                rowKey = rowKey,
                dayKey = dayKey,
                title = row.name,
                headline = cell.cell?.text("headline")?.ifBlank { null },
                choices = cell.bookings.map { b ->
                    GridChoiceUi(keyOf(b), b.booking.collection, b.start, b.end, b.hours, keyOf(b) in s.editable)
                },
            )
        }
    }

    /**
     * A day list row was tapped (iOS `schedulingOperativeBookingRow` / `schedulingManagerBookingRow` /
     * `schedulingSubcontractorBookingRow`): its Edit booking opens when `canWriteBooking` lets this person edit it; a
     * labour booking booked with others opens on its own, as the grid's tile does (iOS detaches it from its group first:
     * known issue #92, P157).
     */
    fun tapBooking(rowKey: String, dayKey: String, key: String) {
        if (_editor.value != null || _chooser.value != null || _quickAdd.value != null || leaveGate.isOpen || opening.get()) return
        if (shown?.editable?.contains(key) == true) openEditor(rowKey, dayKey, key)
    }

    // MARK: - Quick Add (slice S6; iOS ProjectDetailView quickAddRequest / ScheduleQuickAddSheet)

    private val _quickAdd = MutableStateFlow<QuickAddController?>(null)

    /** Quick Add while it is open (an empty tile was tapped). */
    val quickAdd: StateFlow<QuickAddController?> = _quickAdd

    private fun openQuickAdd(s: Shown, row: GridRow, dayKey: String) {
        val session = session ?: return
        // The day's working hours in effect (`dailyOverviewSettings.payrollPolicy`); none: say so, never a guess.
        val policy = s.state.policies[dayKey] ?: return post(GridEditRouting.Outcome.RulesUnavailable)
        lateinit var controller: QuickAddController
        controller = QuickAddController(engine, row.name, dayKey, policy, session.timeZone, visits.scope) {
            _quickAdd.compareAndSet(controller, null)
        }
        _quickAdd.compareAndSet(null, controller)
    }

    /** "Cancel" on the chooser. */
    fun closeChooser() {
        _chooser.value = null
    }

    /** A booking picked in the chooser: the chooser closes, then its editor opens (gated again, as iOS). */
    fun choose(key: String) {
        val chooser = _chooser.value ?: return
        _chooser.value = null
        if (shown?.editable?.contains(key) == true) openEditor(chooser.rowKey, chooser.dayKey, key)
    }

    private fun openEditor(rowKey: String, dayKey: String, key: String) {
        if (_editor.value != null || !opening.compareAndSet(false, true)) return
        visits.scope.launch {
            try {
                open(rowKey, dayKey, key)
            } finally {
                opening.set(false)
            }
        }
    }

    private suspend fun open(rowKey: String, dayKey: String, key: String) {
        val session = session ?: return
        val (s, row, cell) = find(rowKey, dayKey) ?: return
        val picked = cell.bookings.firstOrNull { keyOf(it) == key } ?: return
        if (key !in s.editable) return
        val state = s.state
        val viewer = state.viewer ?: return
        val access = BookingAccess(viewer, state.job, state.managers)
        val collection = picked.booking.collection
        val policy = state.policies[dayKey] as? JsonObject
        val organization = state.organization
        val dayLabel = engine.timesheetChangeDayLabel(dayKey)
        val remove = bookingEditor.removeAction(access, picked.booking, session.timeZone)
        // No answer for the day's rules: say so rather than open an editor that would guess.
        if (policy == null || organization == null || dayLabel == null || remove == null) {
            post(GridEditRouting.Outcome.RulesUnavailable)
            return
        }
        val place = listOf(state.job.text("jobNumber").orEmpty(), state.job.text("siteName").orEmpty()).filter(String::isNotBlank).joinToString(" ")
        val subcontractor = collection == BookingCollection.SUBCONTRACTOR
        val target = BookingEditTarget(
            booking = picked.booking,
            access = access,
            dayKey = dayKey,
            personName = row.name,
            // iOS `PlannerUIInitials.from(name)`, as My Schedule (display only).
            initials = MyScheduleEditing.initials(row.name),
            // iOS `bookingEditSubtitle`: "Wed 9 Dec · C1 One"; a firm's booking shows its day only (in the organisation's
            // calendar, `timesheetChangeDayLabel`, never the phone's).
            subtitle = if (subcontractor || place.isEmpty()) dayLabel else if (dayLabel.isEmpty()) place else "$dayLabel · $place",
            place = place,
            policy = policy,
            organization = organization,
            canDelete = remove == BookingRemoveAction.DELETE,
            options = when (collection) {
                BookingCollection.LABOUR -> BookingEditOptions.GRID_LABOUR
                BookingCollection.MANAGER_SCHEDULE -> BookingEditOptions.GRID_MANAGER
                else -> BookingEditOptions.SUBCONTRACTOR
            },
        )
        val parent = visits.scope
        val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]))
        lateinit var controller: BookingEditorController
        // A firm's booking is deleted with its editor open, which closes only once the booking is gone (iOS
        // `SubcontractorBookingEditSheet.deleteBooking`, `SubcontractorBookingEditSheet.swift:150–166`). The delete runs in the
        // screen's scope, so closing the editor meanwhile does not stop it.
        val deleteInPlace: (suspend () -> BookingEditResult)? = if (target.booking.collection == BookingCollection.SUBCONTRACTOR) {
            { visits.scope.async { bookingEditor.delete(session, target.access, target.booking, deleteSummary(target)).withFeedback(FeedbackEvent.BOOKING_DELETED) }.await() }
        } else {
            null
        }
        controller = BookingEditorController(engine, target, session.timeZone, scope, deleteInPlace) { request -> finishEdit(controller, session, target, request) }
        editorScopes[controller] = scope
        if (!_editor.compareAndSet(null, controller)) {
            editorScopes.remove(controller)
            scope.cancel()
            return
        }
        followDeleteGate(scope, engine, offlineGate, connectivity.isOnline, controller)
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

    /** The editor closed, then the save or delete runs and its alert shows (iOS `afterBookingEditDismiss`). */
    private fun finishEdit(controller: BookingEditorController, session: Session, target: BookingEditTarget, request: BookingEditRequest?) {
        if (!_editor.compareAndSet(controller, null)) return
        editorScopes.remove(controller)?.cancel()
        if (request == null) return
        // Busy before the launch, so no second editor opens while the leave check runs; cleared when it ends, even if
        // the launch is cancelled before it starts.
        if (request is BookingEditRequest.Save) leaveGate.hold()
        visits.scope.launch {
            val outcome = when (request) {
                // RULEBOOK 1.16.0 §5, §9: when the slot or times change, leave on that day is ticked or dropped first
                // (iOS `saveScheduleLabourEdit` / `saveScheduleManagerEdit`, `leaveGate.runSingle`). The save posts its
                // own alert once it has run.
                is BookingEditRequest.Save -> {
                    leaveGate.runSingle(
                        check = leaveCheck,
                        target = target,
                        request = request,
                        people = shown?.state?.let { LeavePeople(leave = it.leave, users = it.users, operatives = it.operatives) },
                        timeZone = session.timeZone,
                        rulesUnavailable = { post(GridEditRouting.Outcome.RulesUnavailable) },
                    ) {
                        visits.scope.launch {
                            postSave(GridEditRouting.saveOutcome(
                                bookingEditor.saveEdit(session, target.access, target.booking, request.next, request.rate, request.summary)
                                .withFeedback(FeedbackEvent.BOOKING_EDITED),
                            ))
                        }
                    }
                    return@launch
                }
                BookingEditRequest.Delete -> {
                    val summary = deleteSummary(target)
                    // A delete that went ahead on a day of the person's signed timesheet is iOS's "Booking deleted" alert
                    // with `bookingDeleteSignedTimesheetWarning` (known issue #57; the sheets read while the delete runs).
                    val people = shown?.state
                    GridEditRouting.Outcome.Deleted(BookingDeleteWarning.deleteOutcome(
                        delete = { bookingEditor.delete(session, target.access, target.booking, summary).withFeedback(FeedbackEvent.BOOKING_DELETED) },
                        outcome = { GridEditRouting.deleted(it, target.booking.collection) },
                        sheets = {
                            people?.let { signedTimesheets.sheets(session.organizationId, target.booking, it.users, it.operatives, session.timeZone) }
                        },
                        warning = { sheets -> bookingEditor.deleteWarning(target.booking, session.timeZone, sheets)?.value },
                    ))
                }
            }
            post(outcome)
        }.invokeOnCompletion { if (request is BookingEditRequest.Save) leaveGate.release() }
    }

    companion object {
        internal fun keyOf(b: GridBooking) = GridEditRouting.key(b.booking.collection, b.booking.id)

        /** `englishText.ts` style "17 Nov 2026" (iOS's tile label uses the abbreviated date). */
        private const val SPOKEN_DAY_STYLE = "dayShortMonthYear"

        /**
         * [weekend]: the week's weekend days as the rulebook gave them ([JobScheduleState.Ready.weekendDayKeys]).
         * [bookEmpty]: an empty tile opens Schedule subcontractor (a firm's row when `canWriteBooking` allows, S8).
         */
        internal fun row(
            row: GridRow,
            editable: Set<String> = emptySet(),
            weekend: Set<String> = emptySet(),
            bookEmpty: Boolean = false,
            spoken: Map<String, String>? = null,
        ) = GridRowUi(
            key = row.key,
            name = row.name,
            unresolved = row.unresolved,
            tiles = row.cells.map { c ->
                GridTileUi(
                    dayKey = c.dayKey,
                    tone = c.cell?.text("tone"),
                    headline = c.cell?.text("headline")?.ifBlank { null },
                    caption = c.cell?.text("caption"),
                    standardText = c.cell?.text("standardText"),
                    overtimeText = c.cell?.text("overtimeText"),
                    leave = c.leave?.text("label"),
                    leavePending = (c.leave?.get("pending") as? JsonPrimitive)?.content == "true",
                    bookings = c.bookings.map(::keyOf),
                    opens = GridEditRouting.opens(c.bookings.map(::keyOf), editable) || (bookEmpty && c.bookings.isEmpty()),
                    weekend = c.dayKey in weekend,
                    quickAdd = spoken?.get(c.dayKey) != null && !row.unresolved && QuickAddTiles.emptyTile(c),
                    spokenDay = spoken?.get(c.dayKey),
                )
            },
        )
    }
}
