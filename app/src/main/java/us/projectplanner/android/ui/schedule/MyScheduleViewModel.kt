package us.projectplanner.android.ui.schedule

import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.withFeedback
import androidx.compose.runtime.saveable.listSaver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.followOrganizationDay
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.MyScheduleData
import us.projectplanner.android.data.MyScheduleState
import us.projectplanner.android.data.MyScheduleWeeks
import us.projectplanner.android.data.PricedBooking
import us.projectplanner.android.data.ScheduleLeave
import us.projectplanner.android.data.ScheduleSources
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.WeekBookings
import us.projectplanner.android.data.offline.BookingPendingSync
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingRemoveAction
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.noBookingsText
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.organizationWeekDayKeysOf
import us.projectplanner.android.rulebook.pageDayKey
import us.projectplanner.android.rulebook.scheduleCalendarCopy
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.ui.booking.BookingDeleteWarning
import us.projectplanner.android.ui.booking.BookingEditRequest
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingNotices
import us.projectplanner.android.ui.booking.BookingEditTarget
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.BookingLeaveGate
import us.projectplanner.android.ui.dates.PickedDay
import us.projectplanner.android.data.BookingLeaveCheck
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeavePeople
import us.projectplanner.android.ui.session.SessionDataViewModel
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

/** `myScheduleClashMarkers`' marker for a booking: red while not approved, grey once approved. */
data class ClashMarkerUi(val approved: Boolean, val title: String, val message: String, val actionLabel: String?) {
    companion object {
        /** The open marker, kept while Android draws the page anew (the phone turned). */
        val Saver = listSaver<ClashMarkerUi?, Any?>(
            save = { it?.run { listOf(approved, title, message, actionLabel) }.orEmpty() },
            restore = { (approved, title, message, action) -> ClashMarkerUi(approved as Boolean, title as String, message as String, action as String?) },
        )
    }
}

/**
 * One booking row (iOS `MyScheduleBookingStripeRow`). Read only in operative mode; in the manager view [canEdit] and
 * [canDelete] (the rulebook's `canWriteBooking` and `bookingRemoveAction`) show the "Edit" link and the trash.
 */
data class ScheduleBookingUi(
    val id: String,
    /** "office", "working_from_home", "site_survey", "project", "small_work", "custom", or "labour". Picks the icon. */
    val kind: String,
    val title: String,
    /** Null (both) when the rulebook gives the slot no times that day: the row shows its hours only. */
    val start: String?,
    val end: String?,
    val hoursLabel: String,
    /** `payrollMultipliedHours(...).text`, shown as "OT …". */
    val overtime: String?,
    val marker: ClashMarkerUi?,
    /** `canWriteBooking` said yes (manager view only): the title and "Edit" open Edit booking. */
    val canEdit: Boolean = false,
    /** `bookingRemoveAction` said `delete` (manager view only): the row's trash. */
    val canDelete: Boolean = false,
    /**
     * The queue still holds a change of this booking: the row shows [MyScheduleUi.Ready.pendingLabel] (iOS
     * `MyScheduleBookingStripeRow`'s `PendingSyncIndicator(entityId:)`, in both views).
     */
    val pendingSync: Boolean = false,
    /** What that change will do (known issue #53); null shows the mark alone. */
    val pendingChange: PendingChangeUi? = null,
    /** The booking's note, to read under its times; null: none (blank is none). Only this page shows it to the person booked. */
    val note: String? = null,
)

/**
 * One leave booking of a day: "Full day" / "AM 07:30–11:45" (`leaveHalfDayLabel`), whether it is still pending, and
 * whether it is a morning or an afternoon ([ScheduleLeave.isHalf]).
 */
data class LeaveUi(val slot: String, val pending: Boolean, val half: Boolean = false)

/** A morning or an afternoon (`normalizeHolidayTimeSlot`), not the full day. */
private val ScheduleLeave.isHalf: Boolean get() = slot == "AM" || slot == "PM"

data class ScheduleDayUi(
    val dayKey: String,
    val isToday: Boolean,
    /** "Full day" / "AM 07:30–11:45" (`leaveHalfDayLabel`), with whether it is still pending. */
    val leaveSlot: String?,
    val leavePending: Boolean,
    val attendance: List<ScheduleBookingUi>,
    val onSite: List<ScheduleBookingUi>,
    /** The "Total hours" card; null when there is nothing to show it from (tests). */
    val hours: ScheduleHoursUi? = null,
    /** The day's other leave bookings, each a row of its own (iOS `ForEach(holidayBookings)`, in the manager view only). */
    val moreLeave: List<LeaveUi> = emptyList(),
    /** [leaveSlot] is a morning or an afternoon (`normalizeHolidayTimeSlot`), not the full day. */
    val leaveHalf: Boolean = false,
) {
    val hasBookings: Boolean get() = attendance.isNotEmpty() || onSite.isNotEmpty()
    val bookingCount: Int get() = attendance.size + onSite.size
}

sealed interface MyScheduleUi {
    data object Loading : MyScheduleUi
    data object RulesUnavailable : MyScheduleUi

    /** Neither operative mode nor allowed to schedule (iOS lock tile). */
    data object Locked : MyScheduleUi

    data class Ready(
        /** The operative week (operative mode) or the manager view. */
        val operative: Boolean,
        val selectedKey: String,
        val todayKey: String,
        val weekStartKey: String,
        val weekEndKey: String,
        val days: List<ScheduleDayUi>,
        val offline: Boolean,
        /** `OFFLINE_PENDING_SYNC_LABEL` when a row is pending; null otherwise, or with no rulebook answer (no mark then). */
        val pendingLabel: String? = null,
        /**
         * Some of the week's bank holidays could not be loaded: the leave marks were worked out without them. The page says
         * nothing of it, as the website and the iPhone (Q149, known issue #23).
         */
        val holidaysMissing: Boolean = false,
        /**
         * Manager view: "Book more than one day" is on and these days are picked (sorted; empty after Clear), as iOS
         * `isMultiDaySelectionEnabled` / `selectedDates`. Null: off (Book yourself in books the day shown).
         */
        val multiDays: List<String>? = null,
        /** "Add this week to Calendar" (`SCHEDULE_CALENDAR_COPY.button`). Null: no answer, and the page says so in its place. */
        val calendarButton: String? = null,
        /** The week's bookings are still being downloaded ([WeekBookings.Loading]): the button waits and says so. */
        val bookingsLoading: Boolean = false,
        /** The bookings were not read (or the week's are on their way), so a day without one never says that it has none. */
        val bookingsUnread: NotRead? = null,
        /** What an empty day of the operative week says (`JOB_SCHEDULE_NO_BOOKINGS_TEXT`). Null there: no answer, and the day says so in its place. */
        val noBookings: String? = null,
    ) : MyScheduleUi {
        val selected: ScheduleDayUi? get() = days.firstOrNull { it.dayKey == selectedKey }
        /** The header's counts of the rows shown (iOS `managerNavyHeader`, `operativeNavyHeader`): days with a booking, bookings, days of approved leave. */
        val daysBooked: Int get() = days.count { it.hasBookings }
        val weekBookings: Int get() = days.sumOf { it.bookingCount }
        val leaveDays: Int get() = days.count { it.leaveSlot != null && !it.leavePending }
        val isThisWeek: Boolean get() = todayKey in weekStartKey..weekEndKey
    }
}

/**
 * My Schedule. Who sees which view is the rulebook's (`taskViewerRole`'s operative mode, then `canScheduleOperatives`),
 * as iOS `MyScheduleView` routes; every row is [MyScheduleData]'s. This picks the day and, in the manager view, opens
 * Edit booking and deletes from a row (wave 3 slice 3 part C3, as Daily Overview's view model does): `canWriteBooking`
 * and `bookingRemoveAction` through [BookingEditor] decide which rows may; [BookingEditor] saves and deletes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MyScheduleViewModel @Inject constructor(
    @param:ForPages private val engine: RulebookEngine,
    private val bookingEditor: BookingEditor,
    private val signedTimesheets: SignedTimesheetSheets,
    private val outbox: OutboxStore,
    calendarFiles: WeekCalendarWriter,
    connectivity: Connectivity,
    private val lateRefusals: LateRefusals,
) : ViewModel(), SaysWhatFailed {
    /**
     * The queue's bookings, for the rows' "Pending sync" (iOS `PendingSyncIndicator(entityId:)` on My Schedule reads the
     * outbox only, not Firestore's held writes).
     */
    private val queued = outbox.entries.map { BookingPendingSync.of(it, emptyList()) }

    private enum class Mode { Asking, Unanswered, Operative, Manager, Locked }

    private val mode = MutableStateFlow(Mode.Asking)
    private val data = MutableStateFlow<MyScheduleWeeks?>(null)
    private val selected = MutableStateFlow<String?>(null)
    private var session: Session? = null

    /** The organisation's day the page last took for today ([followMidnight]); null: not known yet. Written under [dayTurns]. */
    private var today: String? = null
    private var need: ((List<String>) -> Unit)? = null
    /** Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]), for the Edit booking sheet. */
    private var retryAsks: Flow<Unit>? = null
    private val neededDays = MutableStateFlow<List<String>>(emptyList())
    private val visits = PageVisit(viewModelScope)

    /** The visit shown; the screen shows Loading until its own visit has started. */
    val visit: StateFlow<String?> = visits.visit

    /** "Book more than one day" (manager view; iOS `isMultiDaySelectionEnabled` / `selectedDates`). */
    private val multiDayPicker = MutableStateFlow<MultiDayPicker?>(null)
    private val multiDays = multiDayPicker.flatMapLatest { it?.picked ?: flowOf<List<String>?>(null) }

    /**
     * iOS's "Choose days" alert: `WEEKEND_WEEKDAY_MIX_MESSAGE` when a picked day would mix weekdays and weekend days
     * (`bookingDaysMixWeekdayAndWeekend`), until OK.
     */
    val daysMessage: StateFlow<String?> = multiDayPicker.flatMapLatest { it?.message ?: flowOf<String?>(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val ui: StateFlow<MyScheduleUi> = merge(
        combine(mode, data, selected) { m, d, s -> Triple(m, d, s) }
            .flatMapLatest { (m, d, s) ->
                when (m) {
                    Mode.Asking -> flowOf(MyScheduleUi.Loading)
                    Mode.Unanswered -> flowOf(MyScheduleUi.RulesUnavailable)
                    Mode.Locked -> flowOf(MyScheduleUi.Locked)
                    else -> if (d == null || s == null) flowOf(MyScheduleUi.Loading) else combine(d.week(s, connectivity.isOnline), queued) { week, q -> present(d, week, s, m == Mode.Operative, q) }
                        // The words on "Add to Calendar" and of an empty day, while the rest of the page stands.
                        .startedAgain(retryAsks) { it is MyScheduleUi.Ready && (it.calendarButton == null || it.operative && it.noBookings == null) }
                }
            }
            .combine(multiDays) { page, picked -> if (page is MyScheduleUi.Ready && !page.operative) page.copy(multiDays = picked) else page },
        neededDays.askedWhileShown<MyScheduleUi> { need },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MyScheduleUi.Loading)

    /**
     * Opens My Schedule for the page visit [visit] (a token the page keeps with `rememberSaveable`). The same visit again
     * (rotation, back from Warnings) keeps the day shown; a new visit starts on [dayKey] (the page's argument, a
     * notification's day, read by the rulebook's [pageDayKey]) or, with none or one that is not a day, on today. Web opens
     * `/dashboard/my-schedule?date=` the same way; iOS opens My Schedule on today (known issue #52).
     */
    fun open(session: Session, shared: SessionDataViewModel, visit: String, dayKey: String? = null) =
        open(session, visit, dayKey, need = { days -> shared.need("mySchedule", days) }, asked = shared.listener.retryAsks) { scope ->
            MyScheduleData(engine, ScheduleSources(engine, shared.organization(session), shared.listener, session, scope, queue = outbox.entries), shared.bankHolidays, buildsOn = Dispatchers.Default)
        }

    /** [open] with where the weeks come from, who downloads the days and what the clock says (tests answer for themselves). */
    internal fun open(
        session: Session, visit: String, dayKey: String?, need: (List<String>) -> Unit, asked: Flow<Unit>? = null, nowMs: () -> Long = System::currentTimeMillis,
        weeks: (CoroutineScope) -> MyScheduleWeeks,
    ) {
        val started = visits.start(visit) {
            mode.value = Mode.Asking
            data.value = null
            selected.value = null
            today = null
            neededDays.value = emptyList()
            multiDayPicker.value?.reset()
            // A new visit starts with no editor and nothing of the last visit's week to edit from.
            shown = null
            week = null
            calendar.reset()
            _editor.value?.cancel()
            leaveGate.closeForNewVisit()
        }
        if (!started) return
        this.session = session
        retryAsks = asked
        val scope = visits.scope
        if (multiDayPicker.value == null) {
            multiDayPicker.value = MultiDayPicker(engine, session.timeZone, viewModelScope) {
                post(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))
            }
        }
        scope.launch {
            val operative = askUntilAnswered({ mode.value = Mode.Unanswered }, asked) {
                engine.taskViewerRole(session.userDocument)?.flag("isOperativeMode")
            }
            val next = if (operative) Mode.Operative else {
                val may = askUntilAnswered({ mode.value = Mode.Unanswered }, asked) { engine.canScheduleOperatives(session.userDocument) }
                if (may) Mode.Manager else Mode.Locked
            }
            if (next != Mode.Locked) {
                data.value = weeks(scope)
                this@MyScheduleViewModel.need = need
                // The page's day, else today in the organisation's zone (never the phone's). One `select`, so the week
                // downloaded is the one shown.
                askUntilAnswered({ mode.value = Mode.Unanswered }, asked) {
                    engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone)?.let { key ->
                        show(engine.pageDayKey(dayKey) ?: key)
                        today = key
                        true
                    }
                }
            }
            mode.value = next
            if (next != Mode.Locked) followMidnight(session, operative, nowMs)
        }
    }

    /**
     * The page left open over midnight in the organisation's zone (iOS `onOrganizationDayChange`): the manager view that showed
     * today moves on to the new day, and the operative view to the new day's week when its own held today. A day or a week the
     * person chose stays, and so does an open booking form's day. No answer for the week shown: asked again.
     */
    private suspend fun followMidnight(session: Session, operative: Boolean, nowMs: () -> Long) =
        engine.followOrganizationDay(session.timeZone, nowMs, { today }) { key ->
            dayTurns.withLock {
                val shown = selected.value
                val wasToday = if (!operative || shown == null) shown == today
                else today in (engine.organizationWeek(shown, session.timeZone)?.let(::organizationWeekDayKeysOf) ?: return@withLock)
                if (wasToday) show(key)
                today = key
            }
        }

    /** Day changes run one after another, as Daily Overview's, so two quick taps on the arrow move two days. */
    private val dayTurns = Mutex()

    private fun inTurn(change: suspend () -> Unit) {
        visits.scope.launch { dayTurns.withLock { change() } }
    }

    /** Shows [dayKey] (an organisation day) and downloads its week and the day before. */
    fun select(dayKey: String) = inTurn { show(dayKey) }

    private fun show(dayKey: String) {
        selected.value = dayKey
        val session = session ?: return
        visits.scope.launch {
            val week = engine.organizationWeek(dayKey, session.timeZone) ?: return@launch
            val start = week.text("startDayKey") ?: return@launch
            val before = engine.addCalendarDayKeys(start, -1) ?: return@launch
            val keys = (week["dayKeys"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
            // Another day may have been picked meanwhile: its own week is asked for.
            if (selected.value == dayKey) neededDays.value = (listOf(before) + keys).sorted()
        }
    }

    /**
     * A day picked in "Choose a day" (iOS `MyScheduleView` `applySelectedDay`): the picker's UTC-midnight millis read as
     * a `YYYY-MM-DD` day in UTC only, then through the rulebook's `pageDayKey` ([PickedDay.pick]), then shown like any
     * other day ([show]: its week and the day before go into the booking download, as iOS `coverSchedule` /
     * `noteScheduleNeedsDate`). No answer from the engine: the day shown stays.
     */
    fun pickDay(utcMillis: Long) {
        if (session == null) return
        inTurn { PickedDay.pick(engine, utcMillis)?.let(::show) }
    }

    /**
     * A tile of the week strip tapped: that day is shown; with "Book more than one day" on it is also picked or unpicked
     * (iOS `dayButton`'s tap and its `simultaneousGesture`), as [MultiDayPicker.tap] decides.
     */
    fun tapDay(dayKey: String) {
        select(dayKey)
        multiDayPicker.value?.tap(dayKey)
    }

    /** "Book more than one day" / "Booking N days" (iOS `isMultiDaySelectionEnabled.toggle()`), from the day shown. */
    fun toggleMultiDay() {
        val shownDay = selected.value ?: return
        multiDayPicker.value?.toggle(shownDay)
    }

    /** "Clear" (iOS `selectedDates = []`). */
    fun clearDays() {
        multiDayPicker.value?.clear()
    }

    /** OK on "Choose days". */
    fun daysMessageShown() {
        multiDayPicker.value?.messageShown()
    }

    /** The day before or after (manager view), or the week before or after (operative view: ±7). */
    fun shift(days: Int) {
        inTurn {
            val current = selected.value ?: return@inTurn
            engine.addCalendarDayKeys(current, days)?.let(::show)
        }
    }

    private suspend fun present(data: MyScheduleWeeks, state: MyScheduleState, selectedKey: String, operative: Boolean, queued: BookingPendingSync): MyScheduleUi = when (state) {
        MyScheduleState.Loading -> MyScheduleUi.Loading
        MyScheduleState.RulesUnavailable -> MyScheduleUi.RulesUnavailable
        is MyScheduleState.Ready -> {
            // Operative-mode rows stay read only (iOS shows no actions there).
            val allowed: Map<Pair<Boolean, String>, Allowed> = if (operative) emptyMap() else {
                shown = Shown(data, state)
                allowedOn(state, selectedKey)
            }
            val days = state.days.map { day ->
                ScheduleDayUi(
                    dayKey = day.dayKey,
                    isToday = day.isToday,
                    leaveSlot = day.leave?.slotLabel,
                    leavePending = day.leave?.pending == true,
                    attendance = day.attendance.map { row(it, it.booking.text("locationType") ?: "custom", state, allowed[false to idOf(it)], queued) },
                    // `parseBookingDocument.notes`: only a labour booking has a note, and this page holds the person's own bookings alone.
                    onSite = day.onSite.map { row(it, LABOUR, state, allowed[true to idOf(it)], queued).copy(note = it.booking.text("notes")?.ifBlank { null }) },
                    hours = day.hours?.let { ScheduleHoursUi.of(it, day.hoursFrom, day.leave?.slot) },
                    moreLeave = day.moreLeave.map { LeaveUi(it.slotLabel, it.pending, it.isHalf) },
                    leaveHalf = day.leave?.isHalf == true,
                )
            }
            // The mark's words are the rulebook's (`OFFLINE_PENDING_SYNC_LABEL`); with no answer no mark is shown.
            val anyPending = days.any { d -> (d.attendance + d.onSite).any { it.pendingSync } }
            MyScheduleUi.Ready(
                operative = operative,
                selectedKey = selectedKey,
                todayKey = state.todayKey,
                weekStartKey = state.weekStartKey,
                weekEndKey = state.weekEndKey,
                days = days,
                // As Daily Overview: "Last updated" while a read fails, and while the rows are only the phone's saved ones.
                // Also whenever sharing the week would warn that bookings may be missing, so the page says the same.
                offline = state.failedSources > 0 || state.fromCache || state.bookings == WeekBookings.MayBeMissing,
                pendingLabel = if (anyPending) engine.offlinePendingSyncLabel() else null,
                holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
                calendarButton = engine.scheduleCalendarCopy()?.button,
                bookingsLoading = state.bookings == WeekBookings.Loading,
                bookingsUnread = state.bookingsUnread ?: NotRead.WAITING.takeIf { state.bookings == WeekBookings.Loading },
                noBookings = if (operative) engine.noBookingsText() else null,
            ).also { week = state }
        }
    }

    private suspend fun row(priced: PricedBooking, kind: String, state: MyScheduleState.Ready, allowed: Allowed?, queued: BookingPendingSync): ScheduleBookingUi {
        val id = idOf(priced)
        return ScheduleBookingUi(
            id = id,
            kind = kind,
            title = state.places[id].orEmpty(),
            start = priced.start,
            end = priced.end,
            hoursLabel = priced.hoursLabel,
            overtime = priced.overtime?.text("text"),
            marker = state.markers[id]?.let(::marker),
            canEdit = allowed?.edit == true,
            canDelete = allowed?.delete == true,
            pendingSync = queued.queued(id),
            pendingChange = engine.pendingChange(queued.change(id)),
        )
    }

    // MARK: - Add this week to Calendar (iOS MyScheduleView `addToCalendarButton`, both views)

    /** The week last given to the page, for either view. */
    @Volatile private var week: MyScheduleState.Ready? = null

    private val calendar = WeekCalendarController(engine, viewModelScope, calendarFiles)
    val calendarExport: StateFlow<WeekCalendarUi> = calendar.ui

    /**
     * Shares the week that starts on [weekStartKey], the one on the screen, as an `.ics` file. A press as the page moves
     * to another week does nothing: never the next week's file from this week's page.
     */
    fun addWeekToCalendar(weekStartKey: String) {
        val session = session ?: return
        val week = week?.takeIf { it.weekStartKey == weekStartKey } ?: return
        // No answer for moving the download to this week: ask again too, so "try again" can work.
        if (week.bookings == WeekBookings.RulesUnavailable) data.value?.retryDownload()
        calendar.export(week, session.organizationName, session.timeZone)
    }

    fun calendarShared() = calendar.shared()

    fun calendarShareAnyway() = calendar.shareAnyway()

    fun calendarPageBack() = calendar.pageBack()

    fun calendarNoticeShown() = calendar.noticeShown()

    // MARK: - Edit and delete (wave 3 slice 3 part C3; iOS MyScheduleView manager view)

    /** The week as last built for the manager view, for Edit booking (iOS reads its stores). */
    private data class Shown(val data: MyScheduleWeeks, val state: MyScheduleState.Ready)

    private val shownNow = MutableStateFlow<Shown?>(null)
    private var shown by shownNow::value

    private data class Allowed(val edit: Boolean, val delete: Boolean)

    /** A row of the week with what Edit booking needs: its stored booking, who is asking, its day and place. */
    private data class EditRow(val priced: PricedBooking, val booking: EditableBooking, val access: BookingAccess, val place: String)

    /**
     * [edit] on the job its booking names, when that is another one than the row's: a move to another job (Daily Overview's
     * Edit booking) still waits to be sent. Null: no answer.
     */
    private suspend fun withUnsentMove(session: Session, state: MyScheduleState.Ready, edit: EditRow): EditRow? {
        val now = bookingEditor.jobOf(edit.booking, session.timeZone, state.jobs, state.twinSmallWorks) ?: return null
        return if (now.job == null || now.job == edit.access.job) edit else edit.copy(access = edit.access.copy(job = now.job), place = now.place)
    }

    private fun editRow(state: MyScheduleState.Ready, bookingId: String, labour: Boolean): EditRow? {
        val viewer = state.viewer ?: return null
        val priced = state.days.asSequence()
            .flatMap { (if (labour) it.onSite else it.attendance).asSequence() }
            .firstOrNull { idOf(it) == bookingId } ?: return null
        val stored = (if (labour) state.labourDocuments else state.managerDocuments)[bookingId] ?: return null
        val collection = if (labour) BookingCollection.LABOUR else BookingCollection.MANAGER_SCHEDULE
        return EditRow(
            priced = priced,
            booking = EditableBooking(collection, bookingId, stored),
            access = BookingAccess(viewer, state.bookingJobs[bookingId], state.managers),
            place = state.places[bookingId].orEmpty(),
        )
    }

    /**
     * The selected day's rows that show "Edit" (`canWriteBooking`, [BookingEditor.mayEdit]) and the trash
     * (`bookingRemoveAction` said `delete`), keyed by (labour, id). No answer: neither (never a guess).
     */
    private suspend fun allowedOn(state: MyScheduleState.Ready, dayKey: String): Map<Pair<Boolean, String>, Allowed> {
        val day = state.days.firstOrNull { it.dayKey == dayKey } ?: return emptyMap()
        val zone = session?.timeZone ?: return emptyMap()
        val out = HashMap<Pair<Boolean, String>, Allowed>()
        for ((labour, rows) in listOf(false to day.attendance, true to day.onSite)) {
            for (priced in rows) {
                val edit = editRow(state, idOf(priced), labour) ?: continue
                out[labour to idOf(priced)] = Allowed(
                    edit = bookingEditor.mayEdit(edit.access, edit.booking, zone) == true,
                    delete = bookingEditor.removeAction(edit.access, edit.booking, zone) == BookingRemoveAction.DELETE,
                )
            }
        }
        return out
    }

    private val _editor = MutableStateFlow<BookingEditorController?>(null)

    /** Edit booking while it is open. */
    val editor: StateFlow<BookingEditorController?> = _editor

    /** "Check these days" after Edit booking's Save, when the slot or times change (known issue #56). */
    val leaveGate = BookingLeaveGate()

    private val leaveCheck = BookingLeaveCheck(engine)

    private val notices = BookingNotices()

    /** What the last save or delete came to, until the screen has shown it (owner question Q23); a new id each time. */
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

    /** Bookings whose row delete is running, so a second confirm for the same booking does nothing. */
    private val deleting: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Opens Edit booking for a row of the manager view: [labour] for "Project / small works", else "Bookings" (iOS
     * `operativeBookingEditTarget` / `managerBookingEditTarget`).
     */
    fun openEditor(bookingId: String, labour: Boolean) {
        // One step: only the first of two quick taps goes on, and never while an editor or the leave question is open.
        if (_editor.value != null || leaveGate.isOpen || !opening.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                open(bookingId, labour)
            } finally {
                opening.set(false)
            }
        }
    }

    private suspend fun open(bookingId: String, labour: Boolean) {
        val (data, state) = shown ?: return
        val session = session ?: return
        val row = editRow(state, bookingId, labour) ?: return
        val booking = bookingEditor.withUnsentEdits(session, row.booking)
        val edit = if (booking == row.booking) row else withUnsentMove(session, state, row.copy(booking = booking))
        if (edit == null) {
            post(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))
            return
        }
        val dayKey = edit.priced.dayKey
        // No answer for the day's rules: the screen says so rather than opening an editor that would guess.
        val policy = state.policies[dayKey]
        val organization = state.organization
        // "EEE d MMM" for the manager schedule subtitle: the rulebook's words for the organisation day.
        val dayLabel = if (labour) null else engine.timesheetChangeDayLabel(dayKey)
        val name = data.personName(state, edit.priced.booking, labour)
        val remove = bookingEditor.removeAction(edit.access, edit.booking, session.timeZone)
        if (policy == null || organization == null || name == null || (!labour && dayLabel == null)) {
            post(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))
            return
        }
        val target = MyScheduleEditing.target(
            booking = edit.booking,
            access = edit.access,
            dayKey = dayKey,
            personName = name.value,
            place = edit.place,
            dayLabel = dayLabel,
            policy = policy,
            organization = organization,
            canDelete = remove == BookingRemoveAction.DELETE,
        )
        val scope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
        lateinit var controller: BookingEditorController
        // The week hears a colleague's save while the editor is open.
        val now = shownNow.mapNotNull { week ->
            val documents = week?.state?.let { if (labour) it.labourDocuments else it.managerDocuments }
            documents?.get(bookingId)?.let { bookingEditor.withUnsentEdits(session, target.booking.copy(stored = it)) }
        }
        controller = BookingEditorController(engine, target, session.timeZone, scope, asked = retryAsks, stored = now) { request -> finishEdit(controller, session, target, request) }
        editorScopes[controller] = scope
        // Never two editors: if one is already open, this one is dropped with its scope.
        if (!_editor.compareAndSet(null, controller)) {
            editorScopes.remove(controller)
            scope.cancel()
        }
    }

    /** The editor closed (iOS sets its edit target to nil first), then the save or delete runs and its outcome shows. */
    private fun finishEdit(controller: BookingEditorController, session: Session, target: BookingEditTarget, request: BookingEditRequest?) {
        // Only the open editor, once: a late second answer from it (or from one already closed) does nothing.
        if (!_editor.compareAndSet(controller, null)) return
        editorScopes.remove(controller)?.cancel()
        if (request == null) return
        change(session, target, request)
    }

    /** Saves or deletes [target]'s booking, to its end also when the page is left, and says what came of it. */
    internal fun change(session: Session, target: BookingEditTarget, request: BookingEditRequest) {
        // Busy before the launch, so no second editor opens while the leave check runs; cleared when it ends, even if
        // the launch is cancelled before it starts.
        if (request is BookingEditRequest.Save) leaveGate.hold()
        val week = shown?.state
        sends.launch {
            when (request) {
                // RULEBOOK 1.16.0 §5, §9: when the slot or times change, leave on that day is ticked or dropped first
                // (iOS MyScheduleView `onSave`, `leaveGate.runSingle`).
                is BookingEditRequest.Save -> leaveGate.runSingle(
                    check = leaveCheck,
                    target = target,
                    request = request,
                    people = shown?.state?.let { LeavePeople(leave = it.leave, users = it.users, operatives = it.operatives) },
                    timeZone = session.timeZone,
                    rulesUnavailable = { say(session, BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE), target.about) },
                    mayAsk = { viewModelScope.isActive },
                    notAsked = { say(session, BookingEditRouting.notAsked(target), target.about) },
                ) {
                    sends.launch {
                        val booking = request.booking ?: target.booking
                        val access = bookingEditor.accessNow(target.access, target.booking, booking, session.timeZone, week?.jobs.orEmpty(), week?.twinSmallWorks.orEmpty())
                        say(session, BookingEditRouting.editOutcome(
                            if (access == null) BookingEditResult.RulesUnavailable
                            else bookingEditor.saveEdit(session, access, booking, request.next, request.rate, request.summary, about = target.about)
                                .withFeedback(FeedbackEvent.BOOKING_EDITED),
                            target,
                        ), target.about)
                    }
                }
                // iOS `labourBookingDeleteAction` (`MyScheduleView.swift:839–850`): Edit booking's delete reports a refusal.
                BookingEditRequest.Delete -> say(session, deleteNow(session, target.access, target.booking, target.dayKey, target.place, reportsRefusal = true), target.about)
            }
        }.invokeOnCompletion { if (request is BookingEditRequest.Save) leaveGate.release() }
    }

    /**
     * The row's trash: deletes at once, as iOS (owner decision 14 Dec, Q22). [BookingEditor.delete] asks
     * `canDeleteBooking` itself. iOS's row trash calls `deleteBooking`, not `deleteBookingReportingRefusal`
     * (`MyScheduleView.swift:1928`, :1967): a refusal plays its sound with no alert.
     */
    fun deleteRow(bookingId: String, labour: Boolean) {
        val (_, state) = shown ?: return
        val session = session ?: return
        val edit = editRow(state, bookingId, labour) ?: return
        if (!deleting.add(bookingId)) return
        sends.launch {
            try {
                say(session, deleteNow(session, edit.access, edit.booking, edit.priced.dayKey, edit.place, reportsRefusal = false), edit.place)
            } finally {
                deleting.remove(bookingId)
            }
        }
    }

    /**
     * A delete's outcome: iOS alerts "Booking not deleted" for a labour delete refused from Edit booking
     * ([reportsRefusal]); otherwise its sound only. A delete that went ahead on a day of the person's signed timesheet is
     * iOS's "Booking deleted" alert with `bookingDeleteSignedTimesheetWarning` (known issue #57; the sheets read while
     * the delete runs).
     */
    private suspend fun deleteNow(
        session: Session,
        access: BookingAccess,
        booking: EditableBooking,
        dayKey: String,
        place: String,
        reportsRefusal: Boolean,
    ): BookingEditRouting.Outcome {
        val people = shown?.state
        return BookingDeleteWarning.deleteOutcome(
            delete = { bookingEditor.delete(session, access, booking, MyScheduleEditing.deleteSummary(booking, dayKey, place)).withFeedback(FeedbackEvent.BOOKING_DELETED) },
            outcome = { BookingEditRouting.deleteOutcome(it, labour = booking.collection == BookingCollection.LABOUR, reportsRefusal = reportsRefusal) },
            sheets = { people?.let { signedTimesheets.sheets(session.organizationId, booking, it.users, it.operatives, session.timeZone) } },
            warning = { sheets -> bookingEditor.deleteWarning(booking, session.timeZone, sheets)?.value },
        )
    }

    /** The screen has shown the notice [id] (a newer one stays). */
    fun noticeShown(id: Long) = notices.done(id)

    companion object {
        /** The row kind of the person's own labour bookings ("Project / small works"). */
        internal const val LABOUR = "labour"

        private fun idOf(priced: PricedBooking): String = priced.booking.text("id").orEmpty()

        internal fun marker(m: JsonObject) = ClashMarkerUi(
            approved = m.text("state") == "approved",
            title = m.text("title").orEmpty(),
            message = m.text("message").orEmpty(),
            actionLabel = m.text("actionLabel"),
        )
    }
}
