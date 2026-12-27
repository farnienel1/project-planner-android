package us.projectplanner.android.ui.schedulesub

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ScheduleSubcontractorSnapshot
import us.projectplanner.android.data.ScheduleSubcontractorSource
import us.projectplanner.android.data.ScheduleSubcontractorState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorBookingDay
import us.projectplanner.android.data.SubcontractorBookingRequest
import us.projectplanner.android.data.SubcontractorBookingSaver
import us.projectplanner.android.data.SubcontractorBookingSaving
import us.projectplanner.android.data.SubcontractorDayTimes
import us.projectplanner.android.data.SubcontractorSaveReport
import us.projectplanner.android.data.lateReason
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ScheduleQuickSelectOption
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookingDaysMixWeekdayAndWeekend
import us.projectplanner.android.rulebook.bookingWheelTimes
import us.projectplanner.android.rulebook.customHoursTimesError
import us.projectplanner.android.rulebook.scheduleQuickSelectDays
import us.projectplanner.android.rulebook.scheduleQuickSelectOptions
import us.projectplanner.android.rulebook.subcontractorFirmsPage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.tidyUkPostcodesInText
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.rulebook.weekendWeekdayMixMessage
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.dates.OrganizationCalendar
import us.projectplanner.android.ui.dates.PickerMonth
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.schedulewizard.QuickChips
import us.projectplanner.android.ui.schedulewizard.WizardSlot
import us.projectplanner.android.ui.subcontractors.firmUi

/** One firm on the list (iOS `subcontractorRow`): its reader's id, name and trade, and how many people it lists. */
data class SubFirmUi(val id: String, val name: String, val trade: String, val initials: String, val people: Int, val selected: Boolean)

/** One of the picked firm's people (iOS `attendanceSection`'s rows): their id as stored, name and trade, and whether they are ticked. */
data class SubPersonUi(val id: String, val name: String, val trade: String?, val picked: Boolean)

/**
 * One chosen day (iOS `selectedDatesSection`): its label, the slots the rulebook offers that day, the one picked, and a
 * Custom day's start and finish.
 */
data class SubDayUi(val dayKey: String, val label: String, val slots: List<String>, val slot: String, val times: SubDayTimesUi? = null)

/** Why "Confirm booking" is greyed out (iOS `bookingFooter`'s `missing`), plus the rulebook's online-only gate. */
sealed interface SubBlocked {
    data object Saving : SubBlocked
    data object NoFirm : SubBlocked
    data object NoDates : SubBlocked

    /** A Custom day's times cannot be booked: the rulebook's words (`customHoursTimesError`). */
    data class Times(val message: String) : SubBlocked

    /** Offline: `offlineAvailability('booking.create_subcontractor')` keeps it online only (`OFFLINE_ONLINE_ONLY_MESSAGE`). */
    data class OnlineOnly(val message: String) : SubBlocked
}

/**
 * A Custom day's start and finish (P220, owner decision 20 Dec: as web; the same tiles and wheels as Book labour's).
 * [start] and [end] are what is saved ("HH:mm"; null: the rulebook gives none to open on), [startMinutes] and
 * [endMinutes] where the wheels stand (`bookingWheelTimes`), [midnightFinish] its answer of that name, and [error] the
 * rulebook's refusal of these times (`customHoursTimesError`).
 */
data class SubDayTimesUi(
    val start: String?,
    val end: String?,
    val startMinutes: Int,
    val endMinutes: Int,
    val midnightFinish: Boolean = false,
    val openField: TimeField? = null,
    val error: String? = null,
)

/** The slots the chosen days take, for the bottom bar's chip (iOS `summaryLine`). */
enum class SubSlotSummary { NONE, FULL_DAY, CUSTOM, MIXED }

/** A one-off alert over the screen. */
sealed interface SubAlert {
    /** "Date selection": the rulebook's refusal ([message]). */
    data class DateSelection(val message: String) : SubAlert

    /** No rulebook answer before anything was saved: "Couldn't load the rules — try again" (null), or [message]. */
    data class NotSaved(val message: String?) : SubAlert

    /**
     * A save's outcome, in the shared booking save alert's words (`BookingSaveOutcomeAlert`, as Schedule booking). OK
     * closes the screen when [BookingSaveOutcome.closesScreen] (RULEBOOK §37, 1.200.0: not when a day was refused).
     */
    data class Outcome(val outcome: BookingSaveOutcome) : SubAlert

    /** The server has not said whether it was saved, and refused no day: the rulebook's words, no title, and everything picked stays to confirm again. */
    data class NotKnown(val message: String) : SubAlert
}

sealed interface ScheduleSubcontractorUi {
    data object Loading : ScheduleSubcontractorUi
    data object RulesUnavailable : ScheduleSubcontractorUi
    data object NotFound : ScheduleSubcontractorUi
    /** It could not be read, so nobody can say that it is not there. */
    data class Unread(val why: NotRead) : ScheduleSubcontractorUi

    data class Ready(
        val jobNumber: String,
        val siteName: String,
        /** The job's client (iOS `PPJobHeaderBlock` detail). */
        val clientName: String?,
        val address: String?,
        val smallWorks: Boolean,
        val search: String,
        /** The trade chips after "All trades", as the firms store them. */
        val trades: List<String>,
        /** The trade chip on (null: "All trades"). */
        val trade: String?,
        /** No firm at all ("No sub contractors available. Add one first."). */
        val noFirms: Boolean,
        val firms: List<SubFirmUi>,
        /** The firm picked (iOS shows "Who's attending" once one is). */
        val firmName: String?,
        /** The firm-wide "(General)" switch (iOS `useGeneralAttendance`): on until the booker turns it off. */
        val general: Boolean,
        /** The picked firm's people to tick, in the firm's order; empty while [general] is on, or when it lists nobody. */
        val people: List<SubPersonUi>,
        val todayKey: String,
        val month: PickerMonth?,
        val selectedDays: List<String>,
        val quickOptions: List<ScheduleQuickSelectOption>,
        val quickActive: Int?,
        val quickChips: QuickChips,
        val days: List<SubDayUi>,
        val slotSummary: SubSlotSummary,
        val blocked: SubBlocked?,
        val saving: Boolean,
        val offline: Boolean,
        /** [noFirms] because the firms were not read: not "No sub contractors available". */
        val firmsUnread: NotRead? = null,
        /** The firm picked, by its record: two firms may have one name. */
        val firmId: String? = null,
    ) : ScheduleSubcontractorUi
}

/**
 * Schedule subcontractor (slice S8; iOS `ScheduleSubcontractorView.swift`) without Android: the firm, who from it is
 * attending (the whole firm, or the people ticked: 1.144.0, P75 and P218), the days and each day's slot, and the save.
 * Every answer is the rulebook's: the days on offer and their slots (`allowedTimeSlotsOnDay`),
 * the weekday and weekend mix (`bookingDaysMixWeekdayAndWeekend`, `WEEKEND_WEEKDAY_MIX_MESSAGE`), the quick chips
 * (`SCHEDULE_QUICK_SELECT_OPTIONS`, `scheduleQuickSelectDays`), the day labels (`timesheetChangeDayLabel`), the
 * online-only gate (`offlineAvailability`), the save ([SubcontractorBookingSaver]) and what its outcome does
 * ([BookingSaveOutcome.closesScreen] / [BookingSaveOutcome.clearsSelection], RULEBOOK §37 P187). With no answer the screen says "Couldn't load the rules — try again".
 *
 * Where iOS decides in Swift and the rulebook says otherwise, the rulebook wins: the quick chips skip bank holidays,
 * Saturday and Sunday may be booked together (iOS's "Book Saturday and Sunday separately" refusal is not a rule,
 * RULEBOOK §36 P54), `bookedBy` is the booker's name, and a save that kept nothing keeps the screen and says why (iOS
 * dismisses after every save). A Custom day has its own start and finish (P220, owner decision 20 Dec, as web; iOS
 * asks for none yet): opened on `customHoursPrefillForDays` for that day, checked with `customHoursTimesError`, saved as
 * `customHoursBookingFields` gives them.
 *
 * Dates are organisation day keys (`YYYY-MM-DD`, [Session.timeZone]); never the phone's zone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleSubcontractorModel(
    private val engine: RulebookEngine,
    private val source: ScheduleSubcontractorSource,
    private val saver: SubcontractorBookingSaving,
    private val session: Session,
    private val calendar: OrganizationCalendar,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val gate: OfflineGate = OfflineGate(engine),
    /** Somebody pressed Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]). */
    private val asked: Flow<Unit>? = null,
    /** Something was not saved and the person has left the page (it was opened again since): the app-wide "Change not saved". */
    private val refusedAfterLeaving: (LateReason) -> Unit = {},
    /** Whether this visit's page is still open ([us.projectplanner.android.ui.nav.OpenPages]): Back closes it, and the save goes on. */
    private val pageOpen: () -> Boolean = { true },
    /** The screen closes; [bookedDays] are the days kept (the job's week moves to the first), or empty. */
    private val onClose: (bookedDays: List<String>) -> Unit = {},
) {
    private data class Draft(
        val firmId: String? = null,
        /** iOS `useGeneralAttendance`. */
        val general: Boolean = true,
        /** The ids ticked, in the order they were ticked (iOS `selectedContactIds`). */
        val people: List<String> = emptyList(),
        val search: String = "",
        val trade: String? = null,
        /** Each chosen day's slot (iOS `dateTimeSlots`). */
        val days: Map<String, String> = emptyMap(),
        /** The start and finish picked on a Custom day; one not picked is the day's prefill. */
        val times: Map<String, SubcontractorDayTimes> = emptyMap(),
        /** The day and tile whose wheel is open. */
        val clock: Pair<String, TimeField>? = null,
        val month: String? = null,
        val quick: Int? = null,
        val saving: Boolean = false,
    )

    private val draft = MutableStateFlow(Draft())
    private val _ui = MutableStateFlow<ScheduleSubcontractorUi>(ScheduleSubcontractorUi.Loading)
    private val _alert = MutableStateFlow<SubAlert?>(null)

    val ui: StateFlow<ScheduleSubcontractorUi> = _ui.asStateFlow()
    val alert: StateFlow<SubAlert?> = _alert.asStateFlow()

    @Volatile private var snapshot: ScheduleSubcontractorSnapshot? = null
    private var started: Job? = null

    /** Starts reading; once per model. */
    fun start() {
        if (started != null) return
        started = combine(source.state(), draft, online) { state, d, on -> Triple(state, d, on) }
            .mapLatest { (state, d, on) -> present(state, d, on) }
            .startedAgain(asked) { it == ScheduleSubcontractorUi.RulesUnavailable || (it is ScheduleSubcontractorUi.Ready && it.month == null) }
            .onEach { _ui.value = it }
            .launchIn(scope)
    }

    private suspend fun present(state: ScheduleSubcontractorState, d: Draft, on: Boolean): ScheduleSubcontractorUi {
        val snap = when (state) {
            ScheduleSubcontractorState.Loading -> return ScheduleSubcontractorUi.Loading
            ScheduleSubcontractorState.RulesUnavailable -> return ScheduleSubcontractorUi.RulesUnavailable
            ScheduleSubcontractorState.NotFound -> return ScheduleSubcontractorUi.NotFound
            is ScheduleSubcontractorState.Unread -> return ScheduleSubcontractorUi.Unread(state.why)
            is ScheduleSubcontractorState.Ready -> state.snapshot
        }
        // Who is booking is not read yet: the saver would refuse them ("could not be saved") for no fault of theirs.
        if (snap.viewer == null) return ScheduleSubcontractorUi.Loading
        snapshot = snap
        val unavailable = ScheduleSubcontractorUi.RulesUnavailable
        val quick = engine.scheduleQuickSelectOptions() ?: return unavailable
        val month = calendar.month(monthOf(d, snap))
        val sorted = d.days.keys.sorted()
        val days = sorted.map { day ->
            SubDayUi(
                times = if (d.days.getValue(day) == WizardSlot.CUSTOM) timesUi(snap, day, d) ?: return unavailable else null,
                dayKey = day,
                label = engine.timesheetChangeDayLabel(day) ?: return unavailable,
                slots = engine.allowedTimeSlotsOnDay(day, session.timeZone) ?: return unavailable,
                slot = d.days.getValue(day),
            )
        }
        val gateAnswer = gate.gate(SubcontractorBookingSaver.CREATE_ACTION, on)
        if (gateAnswer == ActionGate.RulesUnavailable) return unavailable
        // The trade chips, the search and the order are the rulebook's, as the Sub contractors page (RULEBOOK §30).
        val list = engine.subcontractorFirmsPage(snap.firms, d.trade, d.search) ?: return unavailable
        val picked = snap.firm(d.firmId)?.let(::firmOf)
        val shown = list.firms.map(::firmOf).map { it.copy(selected = it.id == d.firmId) }
        val slots = d.days.values.toSet()
        val job = snap.job
        // As the job's own page shows it (iOS `displaySiteAddress`).
        val address = job.text("siteAddress")?.ifBlank { null }?.let { engine.tidyUkPostcodesInText(it) ?: return unavailable }
        return ScheduleSubcontractorUi.Ready(
            jobNumber = job.text("jobNumber").orEmpty(),
            siteName = job.text("siteName").orEmpty(),
            clientName = (job["client"] as? JsonObject)?.text("name")?.ifBlank { null },
            address = address,
            smallWorks = snap.jobCollection == SMALL_WORKS,
            search = d.search,
            trades = list.trades,
            trade = d.trade,
            noFirms = snap.firms.isEmpty(),
            firms = shown,
            firmName = picked?.name,
            general = d.general,
            people = if (d.general) emptyList() else snap.firm(d.firmId)?.let(::firmUi)?.people.orEmpty()
                .map { SubPersonUi(it.id, it.name, it.trade, picked = it.id in d.people) },
            todayKey = snap.todayKey,
            month = month,
            selectedDays = sorted,
            quickOptions = quick,
            quickActive = d.quick,
            quickChips = when (snap.holidayStatus) {
                HolidayStatus.Loaded -> QuickChips.READY
                HolidayStatus.Loading -> QuickChips.LOADING
                else -> QuickChips.MISSING
            },
            days = days,
            slotSummary = when {
                slots.isEmpty() -> SubSlotSummary.NONE
                slots.size > 1 -> SubSlotSummary.MIXED
                slots.single() == WizardSlot.FULL_DAY -> SubSlotSummary.FULL_DAY
                else -> SubSlotSummary.CUSTOM
            },
            blocked = when {
                d.saving -> SubBlocked.Saving
                picked == null -> SubBlocked.NoFirm
                d.days.isEmpty() -> SubBlocked.NoDates
                gateAnswer is ActionGate.Disabled -> SubBlocked.OnlineOnly(gateAnswer.message)
                else -> days.firstNotNullOfOrNull { it.times?.error }?.let(SubBlocked::Times)
            },
            saving = d.saving,
            offline = snap.failedSources > 0,
            firmsUnread = snap.firmsUnread,
            firmId = d.firmId,
        )
    }

    /** [dayKey]'s start and finish: those picked, else the day's prefill. Null: no answer. */
    private suspend fun timesOf(snap: ScheduleSubcontractorSnapshot, dayKey: String, d: Draft): SubcontractorDayTimes? {
        val own = d.times[dayKey]
        if (own?.start != null && own.end != null) return own
        val prefill = (source.prefill(snap, dayKey) ?: return null).value
        return SubcontractorDayTimes(own?.start ?: prefill?.start, own?.end ?: prefill?.end)
    }

    private suspend fun timesUi(snap: ScheduleSubcontractorSnapshot, dayKey: String, d: Draft): SubDayTimesUi? {
        val times = timesOf(snap, dayKey, d) ?: return null
        val error = engine.customHoursTimesError(times.start, times.end) ?: return null
        val wheels = engine.bookingWheelTimes(times.start, times.end) ?: return null
        // A day that opened on 24:00 keeps offering it after another finish is picked, as Book labour.
        val opened = if (d.times[dayKey]?.end == null) wheels else {
            val prefill = (source.prefill(snap, dayKey) ?: return null).value
            engine.bookingWheelTimes(prefill?.start, prefill?.end) ?: return null
        }
        return SubDayTimesUi(
            start = times.start,
            end = times.end,
            startMinutes = BookingEditorController.minutesOf(wheels.start) ?: return null,
            endMinutes = BookingEditorController.finishMinutes(wheels) ?: return null,
            midnightFinish = wheels.midnightFinish || opened.midnightFinish,
            openField = d.clock?.takeIf { it.first == dayKey }?.second,
            error = error.value,
        )
    }

    /** The firm with this id, as its reader gave it. */
    private fun ScheduleSubcontractorSnapshot.firm(id: String?): JsonObject? = id?.let { wanted -> firms.firstOrNull { it.text("id") == wanted } }

    private fun firmOf(firm: JsonObject): SubFirmUi {
        val name = firm.text("name").orEmpty()
        return SubFirmUi(
            id = firm.text("id").orEmpty(),
            name = name,
            trade = firm.text("subcontractorType").orEmpty(),
            initials = initials(name),
            people = (firm["contacts"] as? JsonArray)?.size ?: 0,
            selected = false,
        )
    }

    /**
     * One change of the firm, the days or their times at a time, as [us.projectplanner.android.ui.schedule.MultiDayPicker]:
     * each is worked out from the days as they are when its turn comes, so a weekday and a weekend day tapped quickly are never
     * each checked alone, and a late answer never undoes a newer tap. Only the rulebook is waited for inside a turn, and each
     * of its trips has a time limit.
     */
    private val turns = Mutex()

    private fun inTurn(change: suspend () -> Unit) {
        scope.launch { turns.withLock { change() } }
    }

    /** [inTurn] for what is booked: nothing of it changes while it is being saved. */
    private fun choose(change: suspend () -> Unit) = inTurn { if (!draft.value.saving) change() }

    // MARK: - Firm

    fun search(text: String) = draft.update { it.copy(search = text) }

    /** A trade chip; null is "All trades". */
    fun trade(trade: String?) = draft.update { it.copy(trade = trade) }

    /**
     * A firm tapped (iOS `selectSubcontractor`): the same firm again clears the firm and the days; another firm is
     * picked and the days become the organisation's today alone, with the first slot the rulebook offers that day.
     * Either way the "(General)" switch is on again and nobody is ticked.
     */
    fun selectFirm(id: String) = choose {
        if (draft.value.firmId == id) {
            draft.update { it.copy(firmId = null, general = true, people = emptyList(), days = emptyMap(), times = emptyMap(), clock = null, quick = null) }
            return@choose
        }
        val today = snapshot?.todayKey ?: return@choose
        val slot = defaultSlot(today) ?: return@choose post(SubAlert.NotSaved(null))
        draft.update { it.copy(firmId = id, general = true, people = emptyList(), days = mapOf(today to slot), times = emptyMap(), clock = null, quick = null, month = today) }
    }

    // MARK: - Who's attending

    /** The "(General)" switch (iOS `useGeneralAttendance`). The ticks are kept while it is on, as on the iPhone, but never saved with it on. */
    fun setGeneral(on: Boolean) {
        if (draft.value.saving) return
        draft.update { it.copy(general = on) }
    }

    /** One of the firm's people ticked or unticked. */
    fun togglePerson(id: String) {
        val ready = _ui.value as? ScheduleSubcontractorUi.Ready ?: return
        if (draft.value.saving || ready.people.none { it.id == id }) return
        draft.update { it.copy(people = if (id in it.people) it.people - id else it.people + id) }
    }

    // MARK: - Dates

    /** The month before ([delta] -1) or after (+1) the one the calendar is on by then, so two quick taps move two. */
    fun showMonth(delta: Int) = inTurn {
        val snap = snapshot ?: return@inTurn
        val key = monthOf(draft.value, snap)
        val shown = (_ui.value as? ScheduleSubcontractorUi.Ready)?.month
        val month = shown?.takeIf { key in it.firstKey..it.lastKey } ?: calendar.month(key) ?: return@inTurn
        draft.update { it.copy(month = if (delta < 0) month.previousMonthKey else month.nextMonthKey) }
    }

    private fun monthOf(d: Draft, snap: ScheduleSubcontractorSnapshot) = d.month ?: d.days.keys.minOrNull() ?: snap.todayKey

    /**
     * A day tapped (iOS `dayButton`): a chosen day is taken off; a new one is refused when the days would mix a weekday
     * and a weekend (`bookingDaysMixWeekdayAndWeekend`, the "Date selection" alert with `WEEKEND_WEEKDAY_MIX_MESSAGE`),
     * else added with the first slot the rulebook offers that day.
     */
    fun toggleDay(dayKey: String) = choose {
        val d = draft.value
        if (dayKey in d.days) {
            draft.update { it.without(dayKey).copy(quick = null) }
            return@choose
        }
        val next = (d.days.keys + dayKey).sorted()
        val mixed = engine.bookingDaysMixWeekdayAndWeekend(next, session.timeZone) ?: return@choose post(SubAlert.NotSaved(null))
        if (mixed) {
            post(engine.weekendWeekdayMixMessage()?.let { SubAlert.DateSelection(it) } ?: SubAlert.NotSaved(null))
            return@choose
        }
        val slot = defaultSlot(dayKey) ?: return@choose post(SubAlert.NotSaved(null))
        // The calendar stays on the month shown when a faded day of the next month is picked, as iOS's `currentMonth`.
        val month = d.month ?: (_ui.value as? ScheduleSubcontractorUi.Ready)?.month?.firstKey
        draft.update { it.copy(days = it.days + (dayKey to slot), month = month, quick = null) }
    }

    /** ✕ on a chosen day. */
    fun removeDay(dayKey: String) = choose { draft.update { it.without(dayKey) } }

    /** A quick-select chip (`scheduleQuickSelectDays`: working days from today, bank holidays skipped); each day's slot resets. */
    fun quickSelect(option: ScheduleQuickSelectOption) = choose {
        val snap = snapshot ?: return@choose
        // The chips skip bank holidays: until both years are in, a chip could pick one (iOS has no such wait).
        if (snap.holidayStatus != HolidayStatus.Loaded) return@choose
        val days = engine.scheduleQuickSelectDays(snap.todayKey, option.days, snap.bankHolidays.dayKeys)
            ?: return@choose post(SubAlert.NotSaved(null))
        val slots = days.associateWith { defaultSlot(it) ?: return@choose post(SubAlert.NotSaved(null)) }
        draft.update { it.copy(days = slots, times = emptyMap(), clock = null, quick = option.days, month = days.minOrNull()) }
    }

    private fun Draft.without(dayKey: String) =
        copy(days = days - dayKey, times = times - dayKey, clock = clock?.takeIf { it.first != dayKey })

    /** A day's slot picked on its segmented control (only a slot the rulebook offers that day). Its times go with Custom, as web. */
    fun selectSlot(dayKey: String, slot: String) {
        val ready = _ui.value as? ScheduleSubcontractorUi.Ready ?: return
        val day = ready.days.firstOrNull { it.dayKey == dayKey } ?: return
        if (slot !in day.slots) return
        choose {
            draft.update {
                when {
                    dayKey !in it.days || it.days[dayKey] == slot -> it
                    else -> it.without(dayKey).copy(days = it.days + (dayKey to slot))
                }
            }
        }
    }

    /** A Custom day's Start or End tile: opens its wheel, or closes it (as Book labour). */
    fun timeField(dayKey: String, field: TimeField) = changeCustom(dayKey) { d ->
        val tapped = dayKey to field
        d.copy(clock = tapped.takeIf { d.clock != tapped })
    }

    fun setStart(dayKey: String, minutes: Int) = setTimes(dayKey) { it.copy(start = BookingEditorController.clock(minutes)) }

    fun setEnd(dayKey: String, minutes: Int) = setTimes(dayKey) { it.copy(end = BookingEditorController.clock(minutes)) }

    private fun setTimes(dayKey: String, change: (SubcontractorDayTimes) -> SubcontractorDayTimes) = changeCustom(dayKey) { d ->
        d.copy(times = d.times + (dayKey to change(d.times[dayKey] ?: SubcontractorDayTimes(null, null))))
    }

    private fun changeCustom(dayKey: String, change: (Draft) -> Draft) =
        choose { draft.update { if (it.days[dayKey] != WizardSlot.CUSTOM) it else change(it) } }

    /** The first slot `allowedTimeSlotsOnDay` offers on [dayKey] (iOS `defaultPickerSlot`: Full day, else Custom). */
    private suspend fun defaultSlot(dayKey: String): String? = engine.allowedTimeSlotsOnDay(dayKey, session.timeZone)?.firstOrNull()

    // MARK: - Save

    /** "Confirm booking" (iOS `save`). */
    fun confirm() {
        val ready = _ui.value as? ScheduleSubcontractorUi.Ready ?: return
        if (ready.blocked != null) return
        // A firm, a day or times tapped just before are not answered yet: nothing is booked without them.
        if (turns.isLocked) return
        val snap = snapshot ?: return
        val d = draft.value
        val firmId = d.firmId ?: return
        if (d.saving) return
        // The page is worked out a moment after each change: no firm, day or time is booked that it does not show yet.
        if (!ready.shows(d, snap)) return
        draft.update { it.copy(saving = true) }
        scope.launch {
            // Each day with its slot, and a Custom day's start and finish as last set.
            val days = d.days.toSortedMap().map { (dayKey, slot) ->
                val times = if (slot != WizardSlot.CUSTOM) null else timesOf(snap, dayKey, d) ?: run {
                    draft.update { it.copy(saving = false) }
                    return@launch post(SubAlert.NotSaved(null))
                }
                SubcontractorBookingDay(dayKey, slot, times)
            }
            val firm = snap.firm(firmId)
            // Only the people the firm still lists: what is ticked on the screen is what is saved.
            val listed = firm?.let(::firmUi)?.people.orEmpty().map { it.id }.toSet()
            val people = if (d.general) emptyList() else d.people.filter { it in listed }
            val request = SubcontractorBookingRequest(firmId, snap.job, snap.jobCollection, days, snap.viewer, snap.managers, people, firm)
            // Once started, every day is saved even if Back is pressed and the page opened again meanwhile, as Book labour.
            val report = withContext(NonCancellable) { saver.save(session, request) }
            Feedback.play(FeedbackDecision.bookingSave(report))
            // This visit is over, or its page has closed: a page opened since is left alone (its own days stay, and it does
            // not close), and what was not saved is said over the app, with the reason.
            if (isActive && pageOpen()) finished(report) else report.lateReason(engine)?.let(refusedAfterLeaving)
        }
    }

    /** Whether the page shows the firm of [d], its days with their slots, and the times picked on them. */
    private fun ScheduleSubcontractorUi.Ready.shows(d: Draft, snap: ScheduleSubcontractorSnapshot): Boolean =
        firmId == d.firmId && firmName == snap.firm(d.firmId)?.let(::firmOf)?.name && days.associate { it.dayKey to it.slot } == d.days &&
            days.all { day -> d.times[day.dayKey].let { own -> own == null || ((own.start == null || own.start == day.times?.start) && (own.end == null || own.end == day.times?.end)) } }

    /** Days kept by the last save, for [onClose] once its alert is closed. */
    private var bookedDays: List<String> = emptyList()

    /**
     * What a save's outcome does: the rulebook's `bookingSaveOutcome` (RULEBOOK §37, 1.125.0 P187) through
     * [BookingSaveOutcome.clearsSelection] / [BookingSaveOutcome.closesScreen]. Its `confirmed` kind closes at once
     * (iOS's sound only); any other outcome shows its alert first. A save that kept nothing (not saved, online only, no
     * rulebook answer) or had a day refused (1.200.0) keeps the screen and the picks. So does a day without an answer
     * ([SubAlert.NotKnown]).
     */
    private fun finished(report: SubcontractorSaveReport) {
        val outcome = report.outcome
        // With another day refused the outcome says both, each under its day: which was refused and why, and that this one is not known.
        val saysBoth = outcome is BookingSaveOutcome.Finished && outcome.leavesSomethingUnsaved
        report.notKnown?.takeUnless { saysBoth }?.let { words ->
            draft.update { it.copy(saving = false) }
            return post(SubAlert.NotKnown(words))
        }
        if (!outcome.clearsSelection) {
            draft.update { it.copy(saving = false) }
            post(SubAlert.Outcome(outcome))
            return
        }
        bookedDays = report.keptDays
        // The search stays, as its field does, behind the alert that closes the page.
        draft.update { Draft(search = it.search) }
        if (outcome.kind == BookingSaveOutcomeText.CONFIRMED) onClose(bookedDays) else post(SubAlert.Outcome(outcome))
    }

    /** The alert was dismissed; a save outcome's OK closes the screen when [BookingSaveOutcome.closesScreen]. */
    fun alertDone() {
        val done = _alert.value
        _alert.value = null
        if (done is SubAlert.Outcome && done.outcome.closesScreen) onClose(bookedDays)
    }

    private fun post(alert: SubAlert) {
        _alert.value = alert
    }

    companion object {
        private const val SMALL_WORKS = "smallWorks"

        /** iOS initials: the first letters of the first two words, "SC" when none. Display only. */
        fun initials(name: String): String =
            name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().toString() }.ifEmpty { "SC" }
    }
}
