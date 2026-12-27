package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.formatPostcodeForDisplay
import us.projectplanner.android.rulebook.jobTypeDisplay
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.BookingPersonPay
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
import us.projectplanner.android.data.BookingSaver
import us.projectplanner.android.data.ScheduleBookingData
import us.projectplanner.android.data.ScheduleBookingSnapshot
import us.projectplanner.android.data.ScheduleBookingState
import us.projectplanner.android.data.ScheduleQuickAddData
import us.projectplanner.android.data.ScheduleQuickAddSource
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.bookingSaveOutcome
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.pageDayKey
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.ui.booking.BookingDeleteWarning
import us.projectplanner.android.ui.booking.BookingEditOptions
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingEditRequest
import us.projectplanner.android.ui.booking.BookingEditTarget
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.BookingLeaveGate
import us.projectplanner.android.data.BookingLeaveCheck
import us.projectplanner.android.data.LeavePeople
import us.projectplanner.android.ui.booking.followDeleteGate
import us.projectplanner.android.ui.booking.followPayeNote
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.di.ForPages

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
     * `openSchedulingBooking` `.emptyDay`): `scheduleQuickAddTarget` books the row's person in a collection
     * `canWriteBooking` lets this viewer write on this job ([QuickAddTiles.people]).
     */
    val quickAdd: Boolean = false,
    /** What TalkBack says on an empty tile of a person's row: the rulebook's `scheduleEmptyDayLabel`. */
    val emptyLabel: String? = null,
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

/** One row of the grid: [role] the pill beside a name, [chip] an unresolved row's words ([GridRow.chip]). */
data class GridRowUi(val key: String, val name: String, val unresolved: Boolean, val tiles: List<GridTileUi>, val role: GridRole? = null, val chip: String? = null)

/** The pill beside a row's name (iOS `ScheduleWeekAccountRole`), from the rulebook's `rosterListKind`; a firm is [Subcontractor]. */
enum class GridRole {
    Admin, Manager, Operative, Subcontractor;

    companion object {
        fun of(listKind: String?): GridRole? = when (listKind) {
            "admins" -> Admin
            "managers" -> Manager
            "operatives" -> Operative
            else -> null
        }
    }
}

sealed interface JobSchedulingUi {
    data object Loading : JobSchedulingUi
    data object RulesUnavailable : JobSchedulingUi
    data object Locked : JobSchedulingUi
    data object NotFound : JobSchedulingUi
    /** It could not be read, so nobody can say that it is not there. */
    data class Unread(val why: NotRead) : JobSchedulingUi

    data class Ready(
        val jobNumber: String,
        val siteName: String,
        val todayKey: String,
        val weekStartKey: String,
        val dayKeys: List<String>,
        val people: List<GridRowUi>,
        val subcontractors: List<GridRowUi>,
        val legend: List<String>,
        val offline: Boolean,
        /** No booking is known and none was read: an empty grid does not say that nobody is booked. */
        val peopleUnread: NotRead? = null,
        /** No firm's booking is known and none was read: said in place of the firms' rows once they could not be read. */
        val subcontractorsUnread: NotRead? = null,
        /**
         * The bank holidays could not be loaded: the leave marks were worked out without them. The page says nothing of it,
         * as the website and the iPhone (Q149, known issue #9).
         */
        val holidaysMissing: Boolean = false,
        /** The day list under the grid (A29; iOS `schedulingDayCard`), one card per day of the week. */
        val days: List<JobDayUi> = emptyList(),
        /** `OFFLINE_PENDING_SYNC_LABEL` when a day list row is pending; null otherwise, or with no rulebook answer (no mark). */
        val pendingLabel: String? = null,
        /**
         * "Book people" opens Schedule booking (iOS `schedulingDualActions`): `canWriteBooking` for a labour booking on
         * this job (iOS `ScheduleGridTapGate.scheduleDay`), when the job may be booked ([NewBookings]). No answer, or no
         * viewer yet: false, for everyone, admins included (RULEBOOK §37, 1.125.0 P198; iOS's admin fallback without an
         * answer is Swift-only and differs).
         */
        val mayBookPeople: Boolean = false,
        /**
         * "Book a sub" opens Schedule subcontractor (S8; iOS `schedulingDualActions`): `canWriteBooking` for a
         * subcontractor booking on this job (iOS `ScheduleGridTapGate.scheduleDay(subcontractor: true)`). No answer, or no
         * viewer yet: false.
         */
        val mayBookSub: Boolean = false,
        /** `canWriteBooking` had no answer for one of the two ([GridEditRouting.bookingUnanswered]): the page says so there. */
        val bookingUnanswered: Boolean = false,
        /** The job may not be booked though this person may write bookings on it ([NewBookings.notBookable]): said where "Book people" would be. */
        val notBookable: Boolean = false,
        /** The client and the place ("Acme · Leeds LS1 4AB", iOS `schedulingClientSubtitle`). */
        val clientLine: String = "",
        /** `jobTypeDisplay`'s label ("CAT A"); empty shows no pill. */
        val typeLabel: String = "",
        /** The rulebook's weekend days (`isWeekendDayKeys`), greyed in the day strip. */
        val weekendDays: Set<String> = emptySet(),
    ) : JobSchedulingUi {
        /** How many rows are booked on [dayKey]; leave alone is not a booking (iOS `schedulingDayHeadcounts`). */
        fun bookedOn(dayKey: String): Int = (people + subcontractors).count { row -> row.tiles.any { it.dayKey == dayKey && it.tone != null } }
    }
}

/**
 * A job's scheduling week. Gate: `canScheduleOperatives` (iOS shows the grid to schedulers only). Rows and tiles are
 * [JobScheduleData]'s; this picks the week, and opens Edit booking from a tile (wave 3 slice 3 part C2): a tile whose
 * booking `canWriteBooking` lets this person edit ([BookingEditor.mayEdit], iOS `ScheduleGridTapGate`) opens the editor,
 * a tile with several bookings the chooser. An empty tile on a person's row opens Quick Add (slice S6) when
 * `scheduleQuickAddTarget` books the person in a collection a new booking is allowed in on this job ([NewBookings]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobSchedulingViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val bookingEditor: BookingEditor,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    private val signedTimesheets: SignedTimesheetSheets,
    private val personPay: BookingPersonPay,
    private val saver: BookingSaver,
    private val outbox: OutboxStore,
    pendingWrites: PendingWrites,
    private val lateRefusals: LateRefusals,
) : ViewModel() {
    /** Which bookings still have a change on this phone the server has not confirmed (the day list's "Pending sync"). */
    private val pending = BookingPendingSync.snapshots(outbox, pendingWrites)

    private enum class Gate { Asking, Unanswered, Open, Locked }

    private val gate = MutableStateFlow(Gate.Asking)
    /** The grid's data and Quick Add's (the Schedule booking wizard's snapshot of the same job). */
    private class Sources(val grid: JobScheduleData, val quick: ScheduleQuickAddSource)

    private val data = MutableStateFlow<Sources?>(null)
    private val week = MutableStateFlow<String?>(null)
    private var jobId = ""
    private var smallWorks = false
    private val collection get() = if (smallWorks) "smallWorks" else "projects"
    private var session: Session? = null
    /** Whether this visit's page is open ([us.projectplanner.android.ui.nav.OpenPages]). */
    private var stillOpen: StateFlow<Boolean> = MutableStateFlow(true)
    private var need: ((List<String>) -> Unit)? = null
    /** Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]), for the Edit booking sheet. */
    private var retryAsks: Flow<Unit>? = null
    private val neededDays = MutableStateFlow<List<String>>(emptyList())
    private val quickAddDays = MutableStateFlow<List<String>>(emptyList())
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
                    Gate.Open -> if (d == null || w == null) flowOf(JobSchedulingUi.Loading) else {
                        // Quick Add's snapshot; while it loads (or has no answer) no tile opens Quick Add.
                        val quick = d.quick.state().map { (it as? ScheduleBookingState.Ready)?.snapshot }.onStart { emit(null) }
                        combine(d.grid.week(jobId, w, collection), pending, quick) { state, marks, snap -> present(state, marks, snap) }
                            .startedAgain(retryAsks) { it is JobSchedulingUi.Ready && it.bookingUnanswered }
                    }
                }
            },
        // The week's days, and while Quick Add is open its day with the day either side (overnight bookings).
        combine(neededDays, quickAddDays) { week, quick -> (week + quick).distinct() }.askedWhileShown<JobSchedulingUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobSchedulingUi.Loading)

    /**
     * Opens [jobId]'s grid for the page visit [visit] (a token the page keeps with `rememberSaveable`). The same visit
     * again (rotation, back from a page above) keeps the week shown; a new visit or another job starts on this week,
     * or on [startDay]'s (a booking notice's day; iOS `applyCatalogueDeepLinkFocus`).
     */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String?, visit: String, startDay: String? = null, pageOpen: Flow<Boolean> = flowOf(true)) {
        if (!startVisit(session, visit, pageOpen)) return
        retryAsks = shared.listener.retryAsks
        this.jobId = jobId
        smallWorks = kind == "smallWorks"
        val scope = visits.scope
        scope.launch {
            val may = askUntilAnswered({ gate.value = Gate.Unanswered }, shared.listener.retryAsks) { engine.canScheduleOperatives(session.userDocument) }
            if (!may) {
                gate.value = Gate.Locked
                return@launch
            }
            val sources = ScheduleSources(engine, shared.organization(session), shared.listener, session, scope, queue = outbox.entries, online = connectivity.isOnline)
            data.value = Sources(
                grid = JobScheduleData(engine, sources, shared.bankHolidays, buildsOn = Dispatchers.Default),
                quick = ScheduleQuickAddData(engine, sources, ScheduleBookingData(engine, sources, shared.bankHolidays, jobId, collection)),
            )
            need = { days -> shared.need("jobScheduling", days) }
            askUntilAnswered({ gate.value = Gate.Unanswered }, shared.listener.retryAsks) {
                (engine.pageDayKey(startDay) ?: engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(System.currentTimeMillis()), session.timeZone))?.let { show(it); true }
            }
            gate.value = Gate.Open
        }
    }

    /** Starts the visit [visit] of a page that is open while [pageOpen] says so. False: it is the one shown already. */
    internal fun startVisit(session: Session, visit: String, pageOpen: Flow<Boolean>): Boolean {
        val started = visits.start(visit) {
            sayUnread()
            gate.value = Gate.Asking
            data.value = null
            week.value = null
            neededDays.value = emptyList()
            quickAddDays.value = emptyList()
            shown = null
            _chooser.value = null
            _quickAdd.value?.let { open -> if (_quickAdd.compareAndSet(open, null)) quickAddScope?.cancel() }
            _editor.value?.let { open -> if (_editor.compareAndSet(open, null)) editorScopes.remove(open)?.cancel() }
            leaveGate.closeForNewVisit()
        }
        if (!started) return false
        this.session = session
        stillOpen = pageOpen.stateIn(visits.scope, SharingStarted.Eagerly, true)
        val open = stillOpen
        visits.scope.launch { open.collect { if (!it) sayUnread() } }
        return true
    }

    /** The page closed over an alert nobody had read (a notification opened over it): what was not saved is said over the app. */
    @Synchronized
    private fun sayUnread() {
        val unread = listOfNotNull(_notice.value) + waiting
        waiting.clear()
        _notice.value = null
        session?.let { session -> unread.mapNotNull { it.late }.forEach { lateRefusals.refusedFor(session, it) } }
    }

    /** Answers, whenever it is asked later, whether the visit open now still is: its page has not closed, nor been opened again. */
    private fun thisVisit(): () -> Boolean {
        val visit = visits.scope
        val open = stillOpen
        return { visit.isActive && open.value }
    }

    /** Shows the week holding [dayKey] (after Schedule booking saved, iOS `onBooked`: the first day booked). */
    fun showWeekOf(dayKey: String) {
        if (session == null) return
        inTurn { show(dayKey) }
    }

    /** Week changes run one after another, as Daily Overview's days, so two quick taps on the arrow move two weeks. */
    private val weekTurns = Mutex()

    private fun inTurn(change: suspend () -> Unit) {
        visits.scope.launch { weekTurns.withLock { change() } }
    }

    /** The week before or after. */
    fun shift(weeks: Int) {
        inTurn {
            val current = week.value ?: return@inTurn
            engine.addCalendarDayKeys(current, 7 * weeks)?.let(::show)
        }
    }

    private fun show(dayKey: String) {
        week.value = dayKey
        val session = session ?: return
        visits.scope.launch {
            val answer = engine.organizationWeek(dayKey, session.timeZone) ?: return@launch
            // Another week may be shown by now: its own days are asked for.
            if (week.value == dayKey) neededDays.value = (answer["dayKeys"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        }
    }

    private suspend fun present(state: JobScheduleState, marks: BookingPendingSync, quick: ScheduleBookingSnapshot?): JobSchedulingUi = when (state) {
        JobScheduleState.Loading -> JobSchedulingUi.Loading
        JobScheduleState.RulesUnavailable -> JobSchedulingUi.RulesUnavailable
        JobScheduleState.NotFound -> JobSchedulingUi.NotFound
        is JobScheduleState.Unread -> JobSchedulingUi.Unread(state.why)
        is JobScheduleState.Ready -> {
            val editable = editableKeys(state)
            val new = NewBookings.of(engine, state, jobId, smallWorks)
            val mayBookSub = GridEditRouting.mayBookPeople(new.sub)
            val organizationId = session?.organizationId
            // iOS `PendingSyncIndicator(booking:)` / `(managerBooking:)` on the day list's rows: the queue or a write
            // Firestore still holds. No organisation yet: no mark.
            val days = JobDayList.days(state.dayList, state.people + state.subcontractors, editable) { collection, id ->
                organizationId != null && marks.isPending(organizationId, collection, id)
            }
            val anyPending = days.any { d -> d.rows.any { it.pending } }
            val mayBookLabour = GridEditRouting.mayBookPeople(new.people)
            // The rows whose empty tiles open Quick Add: `scheduleQuickAddTarget`'s collection, written only where a new
            // booking of it is allowed on this job; no answer, or Quick Add's data still loading: none.
            val quickAddPeople = quick?.let { QuickAddTiles.people(data.value?.quick ?: return@let null, it, state.people, new.quickAdd) }.orEmpty()
            shown = Shown(state, editable, quickAddPeople, mayBookSub, quick, mayBookPeople = mayBookLabour)
            val labels = QuickAddTiles.labels(engine, state.people, quickAddPeople)
            JobSchedulingUi.Ready(
                jobNumber = state.job.text("jobNumber").orEmpty(),
                siteName = state.job.text("siteName").orEmpty(),
                todayKey = state.todayKey,
                weekStartKey = state.weekStartKey,
                dayKeys = state.dayKeys,
                people = state.people.map {
                    row(it, editable, state.weekendDayKeys, quickAdd = it.key in quickAddPeople, emptyLabels = labels[it.key], bookLeave = mayBookLabour)
                },
                subcontractors = state.subcontractors.map { row(it, editable, state.weekendDayKeys, bookEmpty = mayBookSub).copy(role = GridRole.Subcontractor) },
                legend = state.legend,
                offline = state.failedSources > 0,
                peopleUnread = state.peopleUnread,
                subcontractorsUnread = state.subcontractorsUnread,
                holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
                days = days,
                // The mark's words are the rulebook's; with no answer no mark is shown.
                pendingLabel = if (anyPending) engine.offlinePendingSyncLabel() else null,
                mayBookPeople = mayBookLabour,
                mayBookSub = mayBookSub,
                bookingUnanswered = GridEditRouting.bookingUnanswered(state.viewer == null && !state.viewerUnanswered, new.people, new.sub),
                notBookable = new.notBookable,
                clientLine = clientLine(state.job),
                typeLabel = engine.jobTypeDisplay(state.job)?.text("label").orEmpty(),
                weekendDays = state.weekendDayKeys,
            )
        }
    }

    private suspend fun clientLine(job: JsonObject): String {
        val postcode = job.text("postcode")?.let { engine.formatPostcodeForDisplay(it) }
        val place = listOf(job.text("townCity"), postcode).filterNot { it.isNullOrBlank() }.joinToString(" ")
        return listOf((job["client"] as? JsonObject)?.text("name"), place).filterNot { it.isNullOrBlank() }.joinToString(" · ")
    }

    // MARK: - Edit booking (wave 3 slice 3 part C2; iOS ProjectDetailView handleSchedulingCellTap / bookingEditTarget)

    /**
     * The week as last shown, the tile bookings this person may edit (iOS keeps the bookings on the tiles), and whether
     * they may book a firm on this job ([mayBookSub]).
     */
    private data class Shown(
        val state: JobScheduleState.Ready,
        val editable: Set<String>,
        /** [QuickAddTiles.people]: the rows whose empty tiles open Quick Add. */
        val quickAddPeople: Set<String> = emptySet(),
        val mayBookSub: Boolean = false,
        /** Quick Add's snapshot the tiles were worked out on (null while it loads). */
        val quick: ScheduleBookingSnapshot? = null,
        /** A new labour booking is allowed on this job ([NewBookings.people]: "Book people"; a leave day's tile opens Schedule booking). */
        val mayBookPeople: Boolean = false,
    )

    private val _bookSub = MutableStateFlow(0L)

    /**
     * Counts each time an empty day of a firm's row asks for Schedule subcontractor (iOS `openSchedulingBooking`:
     * `scheduleDay(subcontractor: true)` → `showingScheduleSubcontractor`); the screen opens it once per new value.
     */
    val bookSub: StateFlow<Long> = _bookSub

    private val _bookPeople = MutableStateFlow(0L)

    /**
     * Counts each time a person's leave day with no booking asks for Schedule booking (iOS `openSchedulingBooking`:
     * `scheduleDay(subcontractor: false)` → `showingScheduleOperative`); the screen opens it once per new value.
     */
    val bookPeople: StateFlow<Long> = _bookPeople

    private val shownNow = MutableStateFlow<Shown?>(null)
    private var shown by shownNow::value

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

    /** What came while something not saved was still unread: a second booking's answer never takes the first one's reason off the screen. */
    private val waiting = ArrayDeque<GridEditRouting.Notice>()

    /** Shows [outcome], or lets it wait for the OK of what was not saved ([us.projectplanner.android.ui.booking.BookingNotices]). */
    @Synchronized
    private fun post(outcome: GridEditRouting.Outcome, words: BookingSaveOutcomeText? = null, late: LateReason? = null, about: String? = null) {
        val next = GridEditRouting.Notice(noticeIds.incrementAndGet(), outcome, words, late, about)
        if (_notice.value?.late != null) waiting.addLast(next) else _notice.value = next
    }

    /**
     * Where a booking is saved or deleted: a changed access or another company clears this view model, and the change goes on
     * to its end all the same (as My profile's saves).
     */
    private val sends = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * A save's alert, worded by the rulebook (`bookingSaveOutcome` with `edit: true`, 1.125.0 P187 / P188; iOS
     * `ScheduleBookingSaveAlert.forEdit` until it syncs). No answer: the notice carries no words and the screen says
     * "Couldn't load the rules — try again".
     */
    private suspend fun saveWords(outcome: GridEditRouting.Outcome): BookingSaveOutcomeText? =
        GridEditRouting.saveResult(outcome)?.let { engine.bookingSaveOutcome(listOf(it), everyClashingDayDropped = false, edit = true)?.value }

    /** The screen has shown the notice [id] (a newer one stays). */
    @Synchronized
    fun noticeShown(id: Long) {
        if (_notice.value?.id == id) _notice.value = waiting.removeFirstOrNull()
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
        if (QuickAddTiles.opens(_quickAdd.value != null, s.quickAddPeople, row, cell)) {
            openQuickAdd(row, dayKey)
            return
        }
        // A firm's row with no booking that day opens Schedule subcontractor when `canWriteBooking` allows a new firm
        // booking on this job (iOS `openSchedulingBooking`, `ProjectDetailView.swift:1690–1698`).
        if (cell.bookings.isEmpty() && s.mayBookSub && s.state.subcontractors.any { it.key == row.key }) {
            _bookSub.update { it + 1 }
            return
        }
        // A person's leave day with no booking and no figures (iOS `.annualLeave`) opens Schedule booking when a new labour booking is allowed
        // on this job ([NewBookings.people]; iOS `openSchedulingBooking`, `ProjectDetailView.swift:1692–1696`: the tile is `.annualLeave`, not
        // `.empty`, so it skips Quick Add and asks `scheduleDay(subcontractor: false)`).
        if (GridEditRouting.opensScheduleBooking(cell.bookings.isEmpty() && cell.cell == null, cell.leave != null, s.mayBookPeople) && s.state.people.any { it.key == row.key }) {
            _bookPeople.update { it + 1 }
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
     * labour booking standing in a group opens on its own and leaves the group only when its edit is saved
     * (`bookingLeaveGroupWriteFields`; owner, 23 Dec).
     */
    fun tapBooking(rowKey: String, dayKey: String, key: String) {
        if (_editor.value != null || _chooser.value != null || _quickAdd.value != null || leaveGate.isOpen || opening.get()) return
        if (shown?.editable?.contains(key) == true) {
            openEditor(rowKey, dayKey, key, leaveGroup = JobDayList.inGroup(shown?.state?.dayList.orEmpty(), dayKey, key))
        }
    }

    // MARK: - Quick Add (slice S6; iOS ProjectDetailView quickAddRequest / ScheduleQuickAddSheet)

    private val _quickAdd = MutableStateFlow<QuickAddController?>(null)

    /** Quick Add while it is open (an empty tile was tapped). */
    val quickAdd: StateFlow<QuickAddController?> = _quickAdd

    @Volatile private var quickAddScope: CoroutineScope? = null

    /**
     * Opens Quick Add on [row]'s [dayKey] (iOS `openSchedulingBooking(.emptyDay)` → `quickAddRequest`). The sheet reads
     * the job through [ScheduleQuickAddData]; while it is open the day and the day either side are asked for, so its
     * save plan sees every booking that could overlap. A save runs in the page's scope, so it carries on if the sheet
     * closes meanwhile.
     */
    private fun openQuickAdd(row: GridRow, dayKey: String) {
        val session = session ?: return
        val source = data.value?.quick ?: return
        val parent = visits.scope
        val open = stillOpen
        val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]))
        lateinit var controller: QuickAddController
        controller = QuickAddController(
            engine = engine,
            source = source,
            saver = saver,
            session = session,
            personName = row.name,
            personIds = QuickAddTiles.rowIds(row),
            dayKey = dayKey,
            online = connectivity.isOnline,
            scope = scope,
            saveScope = parent,
            asked = retryAsks,
            refusedAfterLeaving = { why -> lateRefusals.refusedFor(session, why) },
            pageOpen = { open.value },
        ) { closed ->
            if (_quickAdd.compareAndSet(controller, null)) {
                scope.cancel()
                quickAddScope = null
                quickAddDays.value = emptyList()
            }
            closed?.let(::quickAddSaved)
        }
        if (!_quickAdd.compareAndSet(null, controller)) {
            scope.cancel()
            return
        }
        quickAddScope = scope
        scope.launch {
            quickAddDays.value = listOfNotNull(engine.addCalendarDayKeys(dayKey, -1), dayKey, engine.addCalendarDayKeys(dayKey, 1))
        }
    }

    /**
     * After a quick add saved: a confirmed save shows nothing (iOS buzzes only); any other outcome shows the rulebook's
     * `bookingSaveOutcome` words on the grid.
     */
    private fun quickAddSaved(closed: QuickAddClosed) {
        closed.words?.let { words ->
            val outcome = when (words.kind) {
                BookingSaveOutcomeText.CONFIRMED, BookingSaveOutcomeText.SAVED_WITH_PROBLEM -> GridEditRouting.Outcome.Saved
                BookingSaveOutcomeText.PENDING_SYNC -> GridEditRouting.Outcome.PendingSync
                else -> GridEditRouting.Outcome.NotSaved(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.NOT_SAVED))
            }
            post(outcome, words, GridEditRouting.lateReason(outcome, words, about = ""))
        }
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

    private fun openEditor(rowKey: String, dayKey: String, key: String, leaveGroup: Boolean = false) {
        if (_editor.value != null || !opening.compareAndSet(false, true)) return
        visits.scope.launch {
            try {
                open(rowKey, dayKey, key, leaveGroup)
            } finally {
                opening.set(false)
            }
        }
    }

    private suspend fun open(rowKey: String, dayKey: String, key: String, leaveGroup: Boolean) {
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
            booking = bookingEditor.withUnsentEdits(session, picked.booking),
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
            firm = row.firm,
            leaveGroup = leaveGroup,
            dayLabel = dayLabel,
        )
        val parent = visits.scope
        val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]))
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
            { request -> saveFirmBooking(session, target, request) { _editor.value === controller } }
        } else {
            null
        }
        // The grid hears a colleague's save while the editor is open.
        val now = shownNow.mapNotNull { week ->
            val bookings = week?.state?.people.orEmpty().asSequence().flatMap { it.cells }.flatMap { it.bookings }
            bookings.firstOrNull { keyOf(it) == key }?.let { bookingEditor.withUnsentEdits(session, it.booking) }
        }
        controller = BookingEditorController(engine, target, session.timeZone, scope, deleteInPlace, saveInPlace, asked = retryAsks, stored = now) { request -> finishEdit(controller, session, target, request) }
        editorScopes[controller] = scope
        if (!_editor.compareAndSet(null, controller)) {
            editorScopes.remove(controller)
            scope.cancel()
            return
        }
        followDeleteGate(scope, engine, offlineGate, connectivity.isOnline, controller)
        followPayeNote(scope, engine, personPay, session, state.users, state.operatives, controller)
    }

    /**
     * Deletes a firm's booking while its editor stays open, which says itself what came of it. Closing the editor or the page,
     * or opening the page again, does not stop it ([sends]); a refusal with the editor closed ([editorOpen]) is said on the page,
     * and with that page left over the app.
     */
    internal suspend fun deleteFirmBooking(session: Session, target: BookingEditTarget, editorOpen: () -> Boolean): BookingEditResult {
        val here = thisVisit()
        return sends.async {
            bookingEditor.delete(session, target.access, target.booking, deleteSummary(target)).withFeedback(FeedbackEvent.BOOKING_DELETED).also { result ->
                val outcome = GridEditRouting.deleteOutcome(result, target.booking.collection)
                GridEditRouting.lateReason(outcome, null, target.about)?.let { late ->
                    if (!here()) lateRefusals.refusedFor(session, late)
                    // As a booking of their own: "Booking not deleted" and why. The plain message is the editor's, which the page does not show.
                    else if (!editorOpen()) post(GridEditRouting.deleteOutcome(result, BookingCollection.LABOUR), null, late, target.about)
                }
            }
        }.await()
    }

    /**
     * Saves a firm's booking while its editor stays open, which says itself why it was refused; one that was saved, or waits on
     * this phone, is said on the grid as any other booking's. With the editor closed meanwhile ([editorOpen]) a refusal is the
     * grid's to say, and with that page left the app's, as [deleteFirmBooking].
     */
    internal suspend fun saveFirmBooking(session: Session, target: BookingEditTarget, request: BookingEditRequest.Save, editorOpen: () -> Boolean): BookingEditResult {
        val here = thisVisit()
        return sends.async {
            saved(session, target, request).also { result ->
                val outcome = GridEditRouting.saveOutcome(result)
                val words = saveWords(outcome)
                val late = GridEditRouting.lateReason(outcome, words, target.about)
                if (!here()) late?.let { lateRefusals.refusedFor(session, it) }
                else if (outcome !is GridEditRouting.Outcome.NotSaved || !editorOpen()) post(outcome, words, late, target.about)
            }
        }.await()
    }

    /** Edit booking's save itself, with its sound. */
    private suspend fun saved(session: Session, target: BookingEditTarget, request: BookingEditRequest.Save): BookingEditResult =
        bookingEditor.saveEdit(session, target.access, request.booking ?: target.booking, request.next, request.rate, request.summary, target.leaveGroup, target.about)
            .withFeedback(FeedbackEvent.BOOKING_EDITED)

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
        change(session, target, request)
    }

    /**
     * Saves or deletes [target]'s booking, and says what came of it: on the grid while the page it was made on is still open,
     * else over the app (known issue 1341). It runs to its end ([sends]), so leaving the page or opening it again never stops
     * it part-way.
     */
    internal fun change(session: Session, target: BookingEditTarget, request: BookingEditRequest) {
        val here = thisVisit()
        fun say(outcome: GridEditRouting.Outcome, words: BookingSaveOutcomeText? = null) {
            val late = GridEditRouting.lateReason(outcome, words, target.about)
            if (here()) post(outcome, words, late, target.about) else late?.let { lateRefusals.refusedFor(session, it) }
        }
        // The week it was made on: the next visit starts with none.
        val people = shown?.state
        // Busy before the launch, so no second editor opens while the leave check runs; cleared when it ends, even if
        // the launch is cancelled before it starts.
        if (request is BookingEditRequest.Save) leaveGate.hold()
        sends.launch {
            val outcome = when (request) {
                // RULEBOOK 1.16.0 §5, §9: when the slot or times change, leave on that day is ticked or dropped first
                // (iOS `saveScheduleLabourEdit` / `saveScheduleManagerEdit`, `leaveGate.runSingle`). The save posts its
                // own alert once it has run.
                is BookingEditRequest.Save -> {
                    leaveGate.runSingle(
                        check = leaveCheck,
                        target = target,
                        request = request,
                        people = people?.let { LeavePeople(leave = it.leave, users = it.users, operatives = it.operatives) },
                        timeZone = session.timeZone,
                        rulesUnavailable = { say(GridEditRouting.Outcome.RulesUnavailable) },
                        mayAsk = here,
                        notAsked = { lateRefusals.refusedFor(session, LateReason.BookingOf(target.about)) },
                    ) {
                        sends.launch {
                            val outcome = GridEditRouting.saveOutcome(saved(session, target, request))
                            say(outcome, saveWords(outcome))
                        }
                    }
                    return@launch
                }
                BookingEditRequest.Delete -> {
                    val summary = deleteSummary(target)
                    // A delete that went ahead on a day of the person's signed timesheet is iOS's "Booking deleted" alert
                    // with `bookingDeleteSignedTimesheetWarning` (known issue #57; the sheets read while the delete runs).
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
            say(outcome)
        }.invokeOnCompletion { if (request is BookingEditRequest.Save) leaveGate.release() }
    }

    companion object {
        internal fun keyOf(b: GridBooking) = GridEditRouting.key(b.booking.collection, b.booking.id)

        /**
         * [weekend]: the week's weekend days as the rulebook gave them ([JobScheduleState.Ready.weekendDayKeys]).
         * [bookEmpty]: an empty tile opens Schedule subcontractor (a firm's row when `canWriteBooking` allows, S8).
         * [quickAdd]: an empty tile opens Quick Add (S6, [QuickAddTiles.people]); [emptyLabels] are its empty tiles'
         * `scheduleEmptyDayLabel`s by day.
         */
        internal fun row(
            row: GridRow,
            editable: Set<String> = emptySet(),
            weekend: Set<String> = emptySet(),
            bookEmpty: Boolean = false,
            quickAdd: Boolean = false,
            emptyLabels: Map<String, String>? = null,
            /** A person's row: a leave day with no booking and no figures opens Schedule booking ([GridEditRouting.opensScheduleBooking]). */
            bookLeave: Boolean = false,
        ) = GridRowUi(
            key = row.key,
            name = row.name,
            unresolved = row.unresolved,
            role = GridRole.of(row.listKind),
            chip = row.chip,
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
                    opens = GridEditRouting.opens(c.bookings.map(::keyOf), editable) || (bookEmpty && c.bookings.isEmpty()) ||
                        GridEditRouting.opensScheduleBooking(c.bookings.isEmpty() && c.cell == null, c.leave != null, bookLeave),
                    weekend = c.dayKey in weekend,
                    quickAdd = quickAdd && !row.unresolved && QuickAddTiles.emptyTile(c),
                    emptyLabel = emptyLabels?.get(c.dayKey),
                )
            },
        )
    }
}
