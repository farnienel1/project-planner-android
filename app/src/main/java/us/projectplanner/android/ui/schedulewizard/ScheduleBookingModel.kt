package us.projectplanner.android.ui.schedulewizard

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.lateReason
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.ui.booking.breakdownOf
import us.projectplanner.android.ui.booking.Timeline
import us.projectplanner.android.ui.booking.Segment
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.rulebook.staffTradeTypes
import us.projectplanner.android.rulebook.StaffTradeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.BookingSaveExisting
import us.projectplanner.android.data.BookingSaveInput
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.BookingSaving
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.SavedHere
import us.projectplanner.android.data.SchedulablePerson
import us.projectplanner.android.data.ScheduleBookingData
import us.projectplanner.android.data.ScheduleBookingSelection
import us.projectplanner.android.data.ScheduleBookingSnapshot
import us.projectplanner.android.data.ScheduleBookingSource
import us.projectplanner.android.data.ScheduleBookingState
import us.projectplanner.android.data.ScheduleDayHours
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.holding
import us.projectplanner.android.data.jobWithId
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.BookingLeaveConflict
import us.projectplanner.android.rulebook.BookingPersonHoursDay
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ScheduleQuickSelectOption
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookingAlreadyBookedLabel
import us.projectplanner.android.rulebook.bookingClashRowText
import us.projectplanner.android.rulebook.bookingConflictsHeading
import us.projectplanner.android.rulebook.bookingOnSiteHours
import us.projectplanner.android.rulebook.bookingPersonHoursText
import us.projectplanner.android.rulebook.canBookStandardDayWindow
import us.projectplanner.android.rulebook.scheduleBookingHoursTotals
import us.projectplanner.android.rulebook.bookingDaysMixWeekdayAndWeekend
import us.projectplanner.android.rulebook.bookingReplaceChosenText
import us.projectplanner.android.rulebook.bookingReplaceHelp
import us.projectplanner.android.rulebook.bookingReplaceLabel
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.formatOverviewHours
import us.projectplanner.android.rulebook.jobTypeDisplay
import us.projectplanner.android.rulebook.multiPersonAlreadyBookedRemoveLabel
import us.projectplanner.android.rulebook.namedSlotKind
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.scheduleQuickSelectDays
import us.projectplanner.android.rulebook.scheduleQuickSelectOptions
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.tidyUkPostcodesInText
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.rulebook.weekendWeekdayMixMessage
import us.projectplanner.android.ui.dates.OrganizationCalendar
import us.projectplanner.android.ui.dates.PickerMonth
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackDecision

/**
 * The time slots on the wizard's control (`allowedTimeSlotsOnDay` words). Names only: which are offered is the rulebook's,
 * and the word custom hours are stored as is `BOOKING_TIME_SLOTS`' (`namedSlotKind` "CUSTOM").
 */
object WizardSlot {
    const val FULL_DAY = "FULL DAY"
    const val CUSTOM = "CUSTOM"
}

/** One row needing a decision, as the main screen and Select people show it (`BookingSavePlanRow` plus names). */
data class WizardConflictRow(
    val requestId: String,
    val personKey: String,
    val personName: String,
    /** `timesheetChangeDayLabel`: "Wed 9 Dec". */
    val dayLabel: String,
    /**
     * An orange row's words, the rulebook's `bookingClashRowText` detail ("Already booked · 07:30–16:00 · C123 Station
     * Rd", 1.125.0 P186); null for a leave row.
     */
    val clashDetail: String?,
    /** The first leave on that day when there is no overlapping booking (a purple row). */
    val leave: BookingLeaveConflict?,
    val replaceOffered: Boolean,
    val resolved: Boolean,
    /** The plan's own answer for the bookings there now (one of [BookingConflictDecision]): what the row shows as chosen. */
    val decision: String? = null,
    /** The bookings it overlaps now: what an answer given on this row is given for ([BookingConflictAnswer]). */
    val clashBookingIds: List<String> = emptyList(),
)

/** One picked person on the main screen (iOS `operativeRow`). */
data class WizardPersonUi(
    val key: String,
    val name: String,
    val role: String,
    /** The days left after the ✕'d ones, as "N" (iOS shows the count beside the hours). */
    val effectiveDays: Int,
    /** `formatOverviewHours` of their paid hours over their effective days, or null with no answer. */
    val hours: String?,
    /** Their rows, in day order. */
    val rows: List<WizardConflictRow>,
    /**
     * Their hours under their name (`bookingPersonHoursText`, 1.127.0 P210; iOS `operativeHoursSubtitle`): "FULL DAY ·
     * 07:30–16:00", "07:00–16:00 · no break · OT 2×", "Varies by day · tap to edit". Null: no line (none to show, or no
     * answer; the role is shown alone).
     */
    val hoursLine: String? = null,
    /** No `bookingPersonHoursText` answer: the line says "Couldn't load the rules — try again" (AGENTS.md rule 3). */
    val hoursLineUnavailable: Boolean = false,
)

/** Why Confirm is greyed out (iOS `confirmDisabledReason`), in iOS's order. The screen words each one. */
enum class ConfirmBlocked {
    /** The job may not be booked at all ([ScheduleBookingSnapshot.bookable]). iOS has no such reason; web blocks its Confirm with it. */
    NOT_BOOKABLE,
    NO_DATES,

    /**
     * Custom is the slot but no hours have been set for it yet (the Hours sheet sets them), or the slot is Full day on
     * days `canBookStandardDayWindow` does not allow it (P195).
     */
    NO_HOURS,
    NO_PEOPLE,
    BOOKING,

    /** The bookings are still downloading back to the chosen days: the plan waits, never runs on what is not there. */
    LOADING,
    PLAN_UNAVAILABLE,
    REMOVE_BOOKED,
    ACKNOWLEDGE,
}

/** The quick-select chips: on once this year's and next year's bank holidays are in, since they skip them. */
enum class QuickChips { READY, LOADING, MISSING }

/** A one-off alert over the screen. */
sealed interface ScheduleAlert {
    /** "Date selection": the rulebook's refusal ([message]). */
    data class DateSelection(val message: String) : ScheduleAlert

    /** "Select dates first": Add people tapped before a day was chosen. */
    data object SelectDatesFirst : ScheduleAlert

    /** "Hours caused clashes": new hours made clashes (once per visit, iOS). */
    data object HoursCausedClashes : ScheduleAlert

    /** The save's outcome alert ([report]). */
    data class Outcome(val report: BookingSaveReport) : ScheduleAlert

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : ScheduleAlert
}

/** A slot on the segmented control: its value, and whether it may be picked now. */
data class WizardSlotUi(val value: String, val enabled: Boolean)

sealed interface ScheduleBookingUi {
    data object Loading : ScheduleBookingUi
    data object RulesUnavailable : ScheduleBookingUi
    data object NotFound : ScheduleBookingUi
    /** It could not be read, so nobody can say that it is not there. */
    data class Unread(val why: NotRead) : ScheduleBookingUi

    data class Ready(
        val jobNumber: String,
        val siteName: String,
        val address: String?,
        /** The client and the job's stored type, "Acme · CAT A" (iOS `bookingHeaderDetail`); the client alone when no type is stored. */
        val jobDetail: String = "",
        val smallWorks: Boolean,
        val todayKey: String,
        /** The month shown (null: no answer for its layout). */
        val month: PickerMonth?,
        val selectedDays: List<String>,
        val quickOptions: List<ScheduleQuickSelectOption>,
        val quickActive: Int?,
        /** Whether the chips can be used (they wait for the bank holidays they skip). */
        val quickChips: QuickChips,
        /** "Mon 14 Dec, Tue 15 Dec" (`timesheetChangeDayLabel` of each day). */
        val selectedDaysText: String?,
        /** The range chip (iOS `selectedDateRangeText`). */
        val range: WizardRange?,
        val slots: List<WizardSlotUi>,
        val slot: String,
        /** The custom hours everyone takes (Custom chosen and set), for the bottom bar's chip; null otherwise. */
        val customTimes: Pair<String, String>?,
        /** Someone has their own hours (iOS `hasAnyOperativeOverrides`): "Mixed / custom" and the amber chip. */
        val mixed: Boolean,
        val weekendNotes: List<String>,
        /** The first day's figures for the slot (iOS shows the first day's tiles); null with no days or no answer. */
        val firstDay: ScheduleDayHours?,
        /** `scheduleBookingHoursTotals`' one per-day figure ("8") when there is one; null otherwise (the bottom bar's chip). */
        val perDay: String?,
        /** `scheduleBookingHoursTotals`' `paidHoursPerDayText`: "8", "Mixed / custom", or "–" with no day chosen. */
        val perDayText: String,
        /** `BOOKING_ALREADY_BOOKED_LABEL`, the orange legend. */
        val bookedLegend: String,
        val people: List<WizardPersonUi>,
        val blocks: List<WizardBlock>?,
        val removeLabel: String,
        val planUnavailable: Boolean,
        /** Every row of the plan, for the clash panel's heading and Replace words. */
        val heading: String,
        val replaceLabel: String,
        val replaceHelp: String,
        val replaceChosenText: String,
        val replaceEnabled: Boolean,
        val unacknowledged: Boolean,
        val shifts: Int,
        /** `scheduleBookingHoursTotals`' `totalText` ("37.5 hours"); null with nothing booked. */
        val totalText: String?,
        /** `formatOverviewHours(total)` ("37.5"), the bar's trailing figure. */
        val totalHours: String?,
        val blocked: ConfirmBlocked?,
        val saving: Boolean,
        val offline: Boolean,
        /**
         * "9h on site" for [firstDay]'s times (`bookingOnSiteHours`, 1.127.0 P211; iOS `bulkHoursConfirmationText`), shown
         * on the green hours line; null leaves it out (no finish after the start, or no answer).
         */
        val firstDayOnSite: String? = null,
        /** No `bookingOnSiteHours` answer: the green line says "Couldn't load the rules — try again" in its place. */
        val firstDayOnSiteUnavailable: Boolean = false,
        /** The first day drawn from 00 to 24 (iOS `PPDayTimelineBar`): its segments and its unpaid break. */
        val timeline: Timeline? = null,
        /** "How the hours add up" when a weekend day is picked, in place of the green line, as iOS. */
        val breakdowns: List<Breakdown> = emptyList(),
    ) : ScheduleBookingUi {
        val readyToReview: Boolean get() = selectedDays.isNotEmpty() && people.isNotEmpty()
    }
}

/**
 * The chosen days for the range chip: the first and last labels (`timesheetChangeDayLabel`), how many, and whether they
 * run on without a gap (`calendarDaysBetween`). One day: [first] alone; else "first – last", or "N dates · first – last".
 */
data class WizardRange(val first: String, val last: String, val count: Int, val consecutive: Boolean)

/** A person to remove (`MultiPersonBookingBlock`) with their days' labels. */
data class WizardBlock(val personKey: String, val name: String, val days: List<String>, val message: String)

/** Select people's filter (iOS `SelectOperativesView.Filter`). */
enum class PeopleFilter { ALL, AVAILABLE, ON_JOB, ANNUAL_LEAVE }

/** One person on Select people. */
data class PickerPersonUi(
    val person: SchedulablePerson,
    val selected: Boolean,
    /** Their rows on the chosen days (a red triangle while one is undecided, orange once all are). */
    val rows: List<WizardConflictRow>,
    /** The days ✕'d for them, as labels ("Dropped from booking: …"). */
    val dropped: List<String>,
)

/** Select people as shown (iOS `SelectOperativesView`). */
data class PickerUi(
    val search: String,
    val filter: PeopleFilter,
    val loading: Boolean,
    val rows: List<PickerPersonUi>,
    val blocks: List<WizardBlock>?,
    val planUnavailable: Boolean,
    /** iOS `canSave`: days chosen, nobody blocked, every row decided. */
    val canSave: Boolean,
    /** `STAFF_TRADE_TYPES`, iOS's "Trade" picker; empty (and no picker) with no answer. */
    val trades: List<StaffTradeType> = emptyList(),
    /** The trade picked; "" for all. */
    val trade: String = "",
    /** There is nobody to choose because the people were not read: not "No matching people". */
    val unread: NotRead? = null,
)

/**
 * The Schedule booking wizard (slice S5; iOS `ScheduleOperativeView` with `SelectOperativesView`), without Android: the
 * days, the hours, the people, the save plan's rows and the save. Every answer is the rulebook's, through
 * [ScheduleBookingSource] and [BookingSaving] (`bookingSavePlan`, `multiPersonBookingBlocks`, the create builders,
 * `bookingPersonIdForWrite`, `offlineAvailability`) and the wrappers named where they are called. With no answer the
 * screen says "Couldn't load the rules — try again"; nothing is saved on a guess.
 *
 * Dates are organisation day keys (`YYYY-MM-DD`, [Session.timeZone]); never the phone's zone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleBookingModel(
    private val engine: RulebookEngine,
    private val source: ScheduleBookingSource,
    private val saver: BookingSaving,
    private val session: Session,
    private val calendar: OrganizationCalendar,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    /** Somebody pressed Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]). */
    private val asked: Flow<Unit>? = null,
    /** Something was not saved and the person has left the page (it was opened again since): the app-wide "Change not saved". */
    private val refusedAfterLeaving: (LateReason) -> Unit = {},
    /** Whether this visit's page is still open ([us.projectplanner.android.ui.nav.OpenPages]): Back closes it, and the save goes on. */
    private val pageOpen: () -> Boolean = { true },
    /** The screen closes; [bookedDays] are the days just booked (the job's week moves to the first), or empty. */
    private val onClose: (bookedDays: List<String>) -> Unit = {},
) {
    private data class Draft(
        val days: List<String> = emptyList(),
        val month: String? = null,
        val quick: Int? = null,
        val slot: String = WizardSlot.FULL_DAY,
        /** The custom hours everyone takes when [slot] is Custom (iOS `sharedBulkChoice`); null until set. */
        val custom: ScheduleHoursChoice? = null,
        /** The kind of days the slot was last reset for ("weekday" / "weekend"; iOS `CustomHoursKindTracker`). */
        val kind: String? = null,
        val people: List<String> = emptyList(),
        /** One person's own hours on a day, by request id (iOS `operativeSlotOverrides`). */
        val overrides: Map<String, ScheduleHoursChoice> = emptyMap(),
        val decisions: Map<String, BookingConflictAnswer> = emptyMap(),
        val saving: Boolean = false,
        /** Who this page has saved before somebody was refused: the next press books only the rest (RULEBOOK §37, 1.199.0). */
        val savedHere: SavedHere? = null,
    )

    /** [opened]: this opening of Select people, so nothing worked out for the last one is shown on it. */
    private data class Picking(val selected: List<String>, val search: String = "", val filter: PeopleFilter = PeopleFilter.ALL, val trade: String = "", val opened: Any = Any())

    private val draft = MutableStateFlow(Draft())
    private val picking = MutableStateFlow<Picking?>(null)

    /** Goes up to have Select people's plan asked for again, after no answer. */
    private val planAgain = MutableStateFlow(0)
    private val _ui = MutableStateFlow<ScheduleBookingUi>(ScheduleBookingUi.Loading)
    private val _picker = MutableStateFlow<PickerUi?>(null)
    private val _alert = MutableStateFlow<ScheduleAlert?>(null)
    private val _confirmed = MutableStateFlow<BookingSaveOutcomeText?>(null)
    private val _sheet = MutableStateFlow<WizardHoursSheet?>(null)
    private val alerts = ArrayDeque<ScheduleAlert>()

    val ui: StateFlow<ScheduleBookingUi> = _ui.asStateFlow()
    val picker: StateFlow<PickerUi?> = _picker.asStateFlow()
    val alert: StateFlow<ScheduleAlert?> = _alert.asStateFlow()

    /** The "Booking Confirmed" sheet's words while it is up (`bookingSaveOutcome`); its close closes the screen. */
    val confirmed: StateFlow<BookingSaveOutcomeText?> = _confirmed.asStateFlow()

    /** The Hours sheet while it is open (iOS `operativeCustomHoursPick`). */
    val sheet: StateFlow<WizardHoursSheet?> = _sheet.asStateFlow()

    /** The bookings, people and jobs as last read. */
    private val stored = MutableStateFlow<ScheduleBookingSnapshot?>(null)
    private val snapshot: ScheduleBookingSnapshot? get() = stored.value
    @Volatile private var lastPlan: BookingSavePlan? = null
    @Volatile private var lastExisting: List<BookingSaveExisting> = emptyList()
    private var hoursAlertShown = false
    private var slotChangedAt: Draft? = null
    private var started: Job? = null
    private var bookedDays: List<String> = emptyList()

    /** Starts reading; once per model. */
    fun start() {
        if (started != null) return
        started = combine(source.state(), draft, online) { state, d, on -> Triple(state, d, on) }
            .mapLatest { (state, d, on) -> present(state, d, on) }
            .startedAgain(asked) { it == ScheduleBookingUi.RulesUnavailable || (it is ScheduleBookingUi.Ready && (it.month == null || it.firstDayOnSiteUnavailable || it.people.any { person -> person.hoursLineUnavailable })) }
            .onEach { _ui.value = it }
            .launchIn(scope)
        // Everybody's plan is asked for when Select people opens and when the bookings or the booking itself change; a tick, a
        // letter of the search and the filters are laid over it, so they show at once.
        var ticked: Ticked? = null
        combine(source.state(), draft, picking.map { it?.opened }.distinctUntilChanged(), planAgain) { state, d, opened, _ -> Triple(state, d, opened) }
            .mapLatest { (state, d, opened) -> opened to if (opened == null) null else everybody(state, d, opened) }
            .combine(picking) { (opened, everybody), p -> Triple(opened, everybody, p) }
            .transformLatest<Triple<Any?, Everybody?, Picking?>, PickerUi?> { (opened, everybody, p) ->
                if (p == null) return@transformLatest emit(null)
                // Opened again: nothing to show before its own answer.
                if (opened !== p.opened) return@transformLatest
                if (everybody == null) return@transformLatest emit(null)
                if (ticked?.everybody?.opened !== opened) ticked = null
                val people = everybody.snap?.people.orEmpty().filter { it.key in p.selected }
                // "Already booked" and Save stay as they were until the ticked people's own plan is there.
                ticked?.let { emit(pickerPage(everybody, p, it)) }
                if (ticked?.everybody !== everybody || ticked?.people != people) {
                    ticked = tickedOf(everybody, people)
                    emit(ticked?.let { pickerPage(everybody, p, it) })
                }
            }
            .onEach { _picker.value = it }
            .launchIn(scope)
    }

    // MARK: - Main screen

    private suspend fun present(state: ScheduleBookingState, d: Draft, on: Boolean): ScheduleBookingUi {
        val snap = when (state) {
            ScheduleBookingState.Loading -> return ScheduleBookingUi.Loading
            ScheduleBookingState.RulesUnavailable -> return ScheduleBookingUi.RulesUnavailable
            ScheduleBookingState.NotFound -> return ScheduleBookingUi.NotFound
            is ScheduleBookingState.Unread -> return ScheduleBookingUi.Unread(state.why)
            is ScheduleBookingState.Ready -> state.snapshot
        }
        stored.value = snap
        val unavailable = ScheduleBookingUi.RulesUnavailable
        val month = calendar.month(monthOf(d, snap))
        val quick = engine.scheduleQuickSelectOptions() ?: return unavailable
        val labels = d.days.associateWith { engine.timesheetChangeDayLabel(it) ?: return unavailable }
        val range = if (d.days.isEmpty()) null else {
            val span = if (d.days.size == 1) 0 else engine.calendarDaysBetween(d.days.first(), d.days.last()) ?: return unavailable
            WizardRange(labels.getValue(d.days.first()), labels.getValue(d.days.last()), d.days.size, consecutive = span == d.days.size - 1)
        }
        val refDay = d.days.firstOrNull() ?: snap.todayKey
        val offered = engine.allowedTimeSlotsOnDay(refDay, session.timeZone) ?: return unavailable
        val shared = shared(d)
        val hours = if (shared == null) emptyList() else source.hours(snap, d.days, shared) ?: return unavailable
        val first = hours.firstOrNull()
        val breakdowns = if (shared == null || d.days.isEmpty()) emptyList() else source.weekendBreakdown(snap, d.days, shared) ?: return unavailable
        // The working-hours state (`PayrollTimePolicyState`): each rule reads the hours in effect on each day from it.
        val policyState = source.settings(snap, listOf(refDay))?.get(refDay)?.let(::workingHours) ?: return unavailable
        // Full day may be booked when the rulebook says so for every chosen day (`canBookStandardDayWindow`, 1.125.0 P195).
        val fullDay = engine.canBookStandardDayWindow(policyState, d.days, session.timeZone) ?: return unavailable
        // Custom is always on (iOS `isEnabled: true`): it opens the Hours sheet.
        val slots = offered.map { WizardSlotUi(it, if (it == WizardSlot.FULL_DAY) fullDay else true) }
        // Full day chosen on days the rulebook does not allow it (weekdays, then a Saturday added): the hours count as
        // not chosen, so Confirm stays off until another slot or Custom hours are picked (P195).
        val slotOff = d.slot == WizardSlot.FULL_DAY && !fullDay
        val notes = source.weekendNotes(snap, d.days) ?: return unavailable
        val replaceAvailability = engine.offlineAvailability(REPLACE_ACTION) ?: return unavailable
        val heading = engine.bookingConflictsHeading() ?: return unavailable
        val replaceLabel = engine.bookingReplaceLabel() ?: return unavailable
        val replaceHelp = engine.bookingReplaceHelp() ?: return unavailable
        val replaceChosen = engine.bookingReplaceChosenText() ?: return unavailable
        val removeLabel = engine.multiPersonAlreadyBookedRemoveLabel() ?: return unavailable
        val bookedLegend = engine.bookingAlreadyBookedLabel() ?: return unavailable

        val picked = d.people.mapNotNull { key -> snap.people.firstOrNull { it.key == key } }
        // One person's own hours on the chosen days (iOS `hasAnyOperativeOverrides`).
        val overrides = overridesOf(d, picked)
        var plan: BookingSavePlan? = null
        var planUnavailable = false
        var waiting = false
        if (picked.isNotEmpty() && d.days.isNotEmpty() && shared != null) {
            when (source.covered(snap, d.days)) {
                null -> planUnavailable = true
                false -> waiting = true
                true -> {
                    val input = source.input(snap, session, ScheduleBookingSelection(d.days, picked, shared, overrides), d.decisions, saver)
                        ?.copy(savedHere = d.savedHere)
                    plan = input?.let { saver.plan(it, session.timeZone) }
                    lastExisting = input?.existing.orEmpty()
                    planUnavailable = plan == null
                }
            }
        }
        lastPlan = plan
        val rows = plan?.let { rowsOf(it, snap, picked, lastExisting, labels, policyState) ?: return unavailable }.orEmpty()
        // The figures are the rulebook's (`scheduleBookingHoursTotals`, 1.125.0 P194): each person on the days left
        // after the ✕'d ones, their own hours where they have some, each day under the working hours in effect on it.
        val totals = engine.scheduleBookingHoursTotals(JsonObject(mapOf(
            "dayKeys" to JsonArray(d.days.map(::JsonPrimitive)),
            "choice" to (shared?.json() ?: JsonNull),
            "people" to JsonArray(picked.map { person ->
                val dropped = plan?.droppedDays.orEmpty().filter { it.requestId.startsWith(person.key + "|") }.map { it.dayKey }.toSet()
                val own = d.days.mapNotNull { day -> overrides[ScheduleBookingData.requestId(person.key, day)]?.let { day to it.json() } }.toMap()
                JsonObject(mapOf(
                    "personId" to JsonPrimitive(person.key),
                    "dayKeys" to JsonArray(d.days.filter { it !in dropped }.map(::JsonPrimitive)),
                    "choiceByDay" to JsonObject(own),
                ))
            }),
            "policy" to policyState,
            "timeZone" to JsonPrimitive(session.timeZone),
        ))) ?: return unavailable
        val shifts = totals.shifts
        // Each person's hours line (`bookingPersonHoursText`, 1.127.0 P210; iOS `operativeHoursSubtitle`): their hours on
        // every chosen day (today with none chosen, as iOS), everyone's where they have none of their own, and Custom
        // with no times set yet as custom hours without times (the rulebook gives no line for those). The rulebook's ""
        // leaves the line out; no answer shows the rules failure on that line (AGENTS.md rule 3), not a guess.
        val lineDays = d.days.ifEmpty { listOf(snap.todayKey) }
        val unsetCustom = if (shared == null) customWord()?.let { ScheduleHoursChoice(it) } else null
        val people = picked.map { person ->
            val theirs = totals.people.firstOrNull { it.personId == person.key } ?: return unavailable
            val lineChoices = lineDays.map { day ->
                val choice = overrides[ScheduleBookingData.requestId(person.key, day)] ?: shared ?: unsetCustom
                choice?.let { BookingPersonHoursDay(day, it.json()) }
            }
            val answer = if (lineChoices.any { it == null }) ""
            else engine.bookingPersonHoursText(lineChoices.filterNotNull(), policyState, session.timeZone)
            val line = answer?.ifEmpty { null }
            WizardPersonUi(
                key = person.key,
                name = person.name,
                role = person.role,
                effectiveDays = theirs.shifts,
                hours = theirs.hoursText,
                rows = rows.filter { it.personKey == person.key },
                hoursLine = line,
                hoursLineUnavailable = answer == null,
            )
        }
        // "9h on site" on the green hours line (`bookingOnSiteHours`, 1.127.0 P211): a null value (no finish after the
        // start) leaves it out; no answer shows the rules failure in its place, as the Hours sheet does.
        val onSiteAnswer = first?.let { engine.bookingOnSiteHours(it.start, it.end) }
        val firstDayOnSite = onSiteAnswer?.value?.text
        val firstDayOnSiteUnavailable = first != null && onSiteAnswer == null
        val blocks = plan?.blocks?.map { b -> WizardBlock(b.personKey, b.name, b.dayKeys.map { engine.timesheetChangeDayLabel(it) ?: return unavailable }, b.message) }
        val unacknowledged = plan != null && plan.unresolvedRequestIds.isNotEmpty()
        val blocked = when {
            snap.bookable == false -> ConfirmBlocked.NOT_BOOKABLE
            d.days.isEmpty() -> ConfirmBlocked.NO_DATES
            shared == null || slotOff -> ConfirmBlocked.NO_HOURS
            picked.isEmpty() -> ConfirmBlocked.NO_PEOPLE
            d.saving -> ConfirmBlocked.BOOKING
            waiting -> ConfirmBlocked.LOADING
            planUnavailable -> ConfirmBlocked.PLAN_UNAVAILABLE
            plan!!.blocks.isNotEmpty() -> ConfirmBlocked.REMOVE_BOOKED
            unacknowledged -> ConfirmBlocked.ACKNOWLEDGE
            else -> null
        }
        // iOS: new hours that cause clashes say so once per visit.
        if (slotChangedAt === d) {
            slotChangedAt = null
            if (unacknowledged && !hoursAlertShown) {
                hoursAlertShown = true
                post(ScheduleAlert.HoursCausedClashes)
            }
        }
        val job = snap.job
        // As the job's own page shows it (iOS `displaySiteAddress`).
        val address = job.text("siteAddress")?.ifBlank { null }?.let { engine.tidyUkPostcodesInText(it) ?: return unavailable }
        return ScheduleBookingUi.Ready(
            jobNumber = job.text("jobNumber").orEmpty(),
            siteName = job.text("siteName").orEmpty(),
            address = address,
            jobDetail = listOf((job["client"] as? JsonObject)?.text("name"), engine.jobTypeDisplay(job)?.text("label")).filterNot { it.isNullOrBlank() }.joinToString(" · "),
            smallWorks = snap.jobCollection == SMALL_WORKS,
            todayKey = snap.todayKey,
            month = month,
            selectedDays = d.days,
            quickOptions = quick,
            quickActive = d.quick,
            quickChips = when (snap.holidayStatus) {
                HolidayStatus.Loaded -> QuickChips.READY
                HolidayStatus.Loading -> QuickChips.LOADING
                HolidayStatus.Missing -> QuickChips.MISSING
            },
            selectedDaysText = if (d.days.isEmpty()) null else d.days.joinToString(", ") { labels.getValue(it) },
            range = range,
            slots = slots,
            slot = d.slot,
            customTimes = shared?.takeIf { d.slot == WizardSlot.CUSTOM }?.let(::timesOf),
            mixed = overrides.isNotEmpty(),
            weekendNotes = notes,
            firstDay = first,
            perDay = totals.paidHoursPerDay?.let { totals.paidHoursPerDayText },
            perDayText = totals.paidHoursPerDayText,
            bookedLegend = bookedLegend,
            people = people,
            blocks = blocks,
            removeLabel = removeLabel,
            planUnavailable = planUnavailable,
            heading = heading,
            replaceLabel = replaceLabel,
            replaceHelp = replaceHelp,
            replaceChosenText = replaceChosen,
            replaceEnabled = on || replaceAvailability == OfflineAvailability.ALLOWED_OFFLINE,
            unacknowledged = unacknowledged,
            shifts = shifts,
            totalText = if (shifts == 0) null else totals.totalText,
            totalHours = if (shifts == 0) null else engine.formatOverviewHours(totals.totalPaidHours) ?: return unavailable,
            blocked = blocked,
            saving = d.saving,
            offline = snap.failedSources > 0,
            firstDayOnSite = firstDayOnSite,
            firstDayOnSiteUnavailable = firstDayOnSiteUnavailable,
            timeline = first?.let(::timelineOf),
            breakdowns = breakdowns.mapNotNull(::breakdownOf),
        )
    }

    /**
     * The plan's rows worded: names, day labels, an orange row's words (`bookingClashRowText` over the bookings it
     * overlaps, with their job when it is loaded and the working-hours state [policyState]), the first leave.
     */
    private suspend fun rowsOf(
        plan: BookingSavePlan,
        snap: ScheduleBookingSnapshot,
        people: List<SchedulablePerson>,
        existing: List<BookingSaveExisting>,
        labels: Map<String, String>,
        policyState: JsonElement,
    ): List<WizardConflictRow>? = planRows(engine, plan, people.associate { it.key to it.name }, existing, snap.jobs, policyState, labels)

    /**
     * One change of the days or the hours at a time, as [us.projectplanner.android.ui.schedule.MultiDayPicker]: each is worked
     * out from them as they are when its turn comes, so a quick second tap never starts from the days before the first, and a
     * late answer never undoes a newer tap. Only the rulebook is waited for inside a turn, and each of its trips has a time limit.
     */
    private val turns = Mutex()

    private fun inTurn(change: suspend () -> Unit) {
        scope.launch { turns.withLock { change() } }
    }

    /** The month before ([delta] -1) or after (+1) the one the calendar is on by then, so two quick taps move two. */
    fun showMonth(delta: Int) = inTurn {
        val snap = snapshot ?: return@inTurn
        val key = monthOf(draft.value, snap)
        val shown = (_ui.value as? ScheduleBookingUi.Ready)?.month
        val month = shown?.takeIf { key in it.firstKey..it.lastKey } ?: calendar.month(key) ?: return@inTurn
        draft.update { it.copy(month = if (delta < 0) month.previousMonthKey else month.nextMonthKey) }
    }

    private fun monthOf(d: Draft, snap: ScheduleBookingSnapshot) = d.month ?: d.days.firstOrNull() ?: snap.todayKey

    /**
     * A day tapped (iOS `toggleDateSelection`): a chosen day is taken off; a new one is refused when the days would mix
     * a weekday and a weekend (`bookingDaysMixWeekdayAndWeekend`, `WEEKEND_WEEKDAY_MIX_MESSAGE`). The decisions clear.
     */
    fun toggleDay(dayKey: String) = inTurn {
        val d = draft.value
        if (dayKey in d.days) {
            draft.update { it.copy(days = it.days - dayKey, quick = null, decisions = emptyMap()) }
            return@inTurn
        }
        val next = (d.days + dayKey).sorted()
        val mixed = engine.bookingDaysMixWeekdayAndWeekend(next, session.timeZone)
        if (mixed == null) {
            post(ScheduleAlert.RulesUnavailable)
            return@inTurn
        }
        if (mixed) {
            post(engine.weekendWeekdayMixMessage()?.let { ScheduleAlert.DateSelection(it) } ?: ScheduleAlert.RulesUnavailable)
            return@inTurn
        }
        val hours = slotFor(next, d) ?: return@inTurn post(ScheduleAlert.RulesUnavailable)
        // The calendar stays on the month shown when a faded day of the next month is picked, as iOS's `currentMonth`.
        val month = d.month ?: (_ui.value as? ScheduleBookingUi.Ready)?.month?.firstKey
        chooseDays(d) { it.copy(days = next, month = month, quick = null, decisions = emptyMap(), slot = hours.slot, custom = hours.custom, kind = hours.kind) }
    }

    /** The new days of a turn that began on [asked]; nothing when a save has ended and cleared the days meanwhile. */
    private fun chooseDays(asked: Draft, change: (Draft) -> Draft) = draft.update { if (it.days == asked.days) change(it) else it }

    /** A quick-select chip (`scheduleQuickSelectDays`: working days from today, bank holidays skipped). */
    fun quickSelect(option: ScheduleQuickSelectOption) = inTurn {
        val snap = snapshot ?: return@inTurn
        // The chips skip bank holidays: until both years are in, a chip could pick one (iOS has no such wait).
        if (snap.holidayStatus != HolidayStatus.Loaded) return@inTurn
        val d = draft.value
        val days = engine.scheduleQuickSelectDays(snap.todayKey, option.days, snap.bankHolidays.dayKeys)
        if (days == null) {
            post(ScheduleAlert.RulesUnavailable)
            return@inTurn
        }
        val hours = slotFor(days, d) ?: return@inTurn post(ScheduleAlert.RulesUnavailable)
        chooseDays(d) { it.copy(days = days.sorted(), quick = option.days, month = days.firstOrNull(), decisions = emptyMap(), slot = hours.slot, custom = hours.custom, kind = hours.kind) }
    }

    private data class SlotHours(val slot: String, val custom: ScheduleHoursChoice?, val kind: String?)

    /**
     * The hours for newly chosen [days], and the kind they were reset for. As iOS `applyCustomHoursPrefillOnKindChange`:
     * when the days turn weekday-only or weekend-only (`customHoursPrefillForDays`' kind) and that is not the kind the
     * hours were last reset for, they reset to that kind's default (weekday: Full day; weekend: custom hours at the
     * prefill's start and finish, break on, the organisation's rate); within the same kind, or for a mix, they stay.
     * Then a slot the rulebook does not offer on the first day (`allowedTimeSlotsOnDay`) becomes the first one offered.
     * Null: no answer.
     */
    private suspend fun slotFor(days: List<String>, d: Draft): SlotHours? {
        val first = days.minOrNull() ?: return SlotHours(d.slot, d.custom, d.kind)
        val snap = snapshot ?: return null
        val prefill = (source.prefill(snap, days) ?: return null).value
        val kind = prefill?.kind
        var slot = d.slot
        var custom = d.custom
        var applied = d.kind
        if ((kind == "weekday" || kind == "weekend") && kind != d.kind) {
            applied = kind
            if (kind == "weekday") {
                slot = WizardSlot.FULL_DAY
                custom = null
            } else {
                slot = WizardSlot.CUSTOM
                custom = ScheduleHoursChoice(customWord() ?: return null, prefill.start, prefill.end)
            }
        }
        val offered = engine.allowedTimeSlotsOnDay(first, session.timeZone) ?: return null
        if (slot !in offered) slot = offered.firstOrNull() ?: slot
        return SlotHours(slot, custom, applied)
    }

    /**
     * A slot picked (iOS segmented control): Custom opens the Hours sheet for everyone (iOS `openBulkHoursSheet`); a
     * named slot is everyone's hours, and the per-person hours and the decisions clear (iOS `applyBulkTimeSlot`).
     */
    fun selectSlot(slot: String) {
        val ready = _ui.value as? ScheduleBookingUi.Ready ?: return
        if (ready.slots.none { it.value == slot && it.enabled }) return
        if (slot == WizardSlot.CUSTOM) return openHours()
        if (slot == ready.slot && !ready.mixed) return
        inTurn {
            // The days may have changed since the page was drawn: a slot that is not offered on them leaves the hours as they are.
            val d = draft.value
            val hours = slotFor(d.days, d.copy(slot = slot, custom = null)) ?: return@inTurn post(ScheduleAlert.RulesUnavailable)
            if (hours.slot != slot) return@inTurn
            draft.update { it.copy(slot = slot, custom = null, overrides = emptyMap(), decisions = emptyMap()) }
            slotChangedAt = draft.value
        }
    }

    /** The hours everyone shares (iOS `sharedBulkChoice`): the slot's, or the custom hours set; null when Custom has none yet. */
    private fun shared(d: Draft): ScheduleHoursChoice? = if (d.slot == WizardSlot.CUSTOM) d.custom else ScheduleHoursChoice(d.slot)

    /** The picked people's own hours on the chosen days (request id → hours). */
    private fun overridesOf(d: Draft, people: List<SchedulablePerson>): Map<String, ScheduleHoursChoice> {
        val ids = people.flatMap { p -> d.days.map { ScheduleBookingData.requestId(p.key, it) } }.toSet()
        return d.overrides.filterKeys { it in ids }
    }

    private var customWordCache: String? = null

    /**
     * The `BOOKING_TIME_SLOTS` word custom hours are stored as: the first whose `namedSlotKind` is "CUSTOM" (iOS
     * `TimeSlot.customHours`). Null: no answer.
     */
    private suspend fun customWord(): String? {
        customWordCache?.let { return it }
        val words = engine.constantStrings(BOOKING_TIME_SLOTS) ?: return null
        for (word in words) if (engine.namedSlotKind(word) == CUSTOM_KIND) return word.also { customWordCache = it }
        return null
    }

    // MARK: - Hours sheet

    /**
     * Opens the Hours sheet (iOS `operativeCustomHoursPick`): [personKey] null for everyone on every chosen day ("Hours",
     * from Custom or the Start / End tiles), else that person's own hours ("Edit booking", from their row). It opens on
     * the hours shown now (everyone's, or the person's on the first day); with no days it opens on today.
     */
    fun openHours(personKey: String? = null) = inTurn {
        if (_sheet.value != null) return@inTurn
        val snap = snapshot ?: return@inTurn
        val d = draft.value
        if (personKey != null && d.days.isEmpty()) return@inTurn post(ScheduleAlert.SelectDatesFirst)
        val person = personKey?.let { key -> snap.people.firstOrNull { it.key == key } ?: return@inTurn }
        val days = d.days.ifEmpty { listOf(snap.todayKey) }
        val word = customWord() ?: return@inTurn post(ScheduleAlert.RulesUnavailable)
        val settings = source.settings(snap, days) ?: return@inTurn post(ScheduleAlert.RulesUnavailable)
        val notes = source.weekendNotes(snap, days) ?: return@inTurn post(ScheduleAlert.RulesUnavailable)
        // The times the sheet opens on when the hours have none (iOS `openingHoursAndMinutes`: `customHoursPrefillForDays`).
        val prefill = (source.prefill(snap, days) ?: return@inTurn post(ScheduleAlert.RulesUnavailable)).value
            ?: return@inTurn post(ScheduleAlert.RulesUnavailable)
        val opening = (prefill.start ?: return@inTurn post(ScheduleAlert.RulesUnavailable)) to
            (prefill.end ?: return@inTurn post(ScheduleAlert.RulesUnavailable))
        val shared = shared(d)
        val initial = if (person == null) shared else d.overrides[ScheduleBookingData.requestId(person.key, days.first())] ?: shared
        val input = WizardHoursSheetInput(
            dayKeys = days,
            policies = days.associateWith { day -> settings[day]?.get("payrollPolicy") as? JsonObject ?: return@inTurn post(ScheduleAlert.RulesUnavailable) },
            policyState = settings[days.first()]?.get("payrollPolicyState") ?: JsonNull,
            organization = snap.organization,
            weekendNotes = notes,
            customWord = word,
            opening = opening,
            initial = initial?.takeIf { it.timeSlot == word },
            personName = person?.name,
        )
        _sheet.value = WizardHoursSheet(engine, session.timeZone, scope, input, asked) { chosen ->
            _sheet.value = null
            if (chosen != null) hoursChosen(person?.key, chosen)
        }
    }

    /**
     * The sheet's Save. Everyone's (iOS `sharedBulkChoice = …`, `operativeSlotOverrides.removeAll()`): Custom with these
     * hours on every day, and nobody keeps their own. One person's (iOS `applyOperativeOverride`): their hours on each
     * chosen day, none kept where they match everyone's. The decisions the change touches clear.
     */
    private fun hoursChosen(personKey: String?, chosen: ScheduleHoursChoice) = inTurn {
        draft.update { d ->
            if (personKey == null) {
                d.copy(slot = WizardSlot.CUSTOM, custom = chosen, overrides = emptyMap(), decisions = emptyMap())
            } else {
                val shared = shared(d)
                val next = d.overrides.toMutableMap()
                for (day in d.days) {
                    val id = ScheduleBookingData.requestId(personKey, day)
                    if (chosen == shared) next.remove(id) else next[id] = chosen
                }
                d.copy(overrides = next, decisions = d.decisions.filterKeys { !it.startsWith("$personKey|") })
            }
        }
        slotChangedAt = draft.value
    }

    /** ✓, ✕ or Replace on a row, with the bookings it showed: the plan asks again when others stand there (§5, 1.200.1). */
    fun decide(requestId: String, answer: BookingConflictAnswer) {
        draft.update { d -> d.copy(decisions = d.decisions + (requestId to answer)) }
    }

    /** A person taken off the booking (the ✕ beside their name, or a block's remove). Their decisions go. */
    fun removePerson(key: String) {
        draft.update { d ->
            d.copy(
                people = d.people - key,
                decisions = d.decisions.filterKeys { !it.startsWith("$key|") },
                // iOS `clearOverrides(for:)`: their own hours go with them.
                overrides = d.overrides.filterKeys { !it.startsWith("$key|") },
            )
        }
        picking.update { p -> p?.copy(selected = p.selected - key) }
    }

    // MARK: - Select people

    /** "Add people": Select people opens, or "Select dates first" with no day chosen. */
    fun openPicker() = inTurn {
        if (draft.value.days.isEmpty()) {
            post(ScheduleAlert.SelectDatesFirst)
            return@inTurn
        }
        picking.value = Picking(draft.value.people)
    }

    /** A tick, a letter or a filter on Select people. While the plan has no answer each one asks for it again. */
    private fun pick(change: (Picking) -> Picking) {
        picking.update { it?.let(change) }
        if (_picker.value?.planUnavailable == true) planAgain.update { it + 1 }
    }

    fun search(text: String) = pick { it.copy(search = text) }

    fun filter(filter: PeopleFilter) = pick { it.copy(filter = filter) }

    /** A trade picked on Select people; "" for "All trades". */
    fun trade(trade: String) = pick { it.copy(trade = trade) }

    /** A person ticked or unticked on Select people. */
    fun togglePicked(key: String) = pick { p ->
        p.copy(selected = if (key in p.selected) p.selected - key else p.selected + key)
    }

    /**
     * Back: Select people closes and the ticked people stay, as on the iPhone, where a tick is the booking's own at once
     * (`SelectOperativesView`'s `$selectedOperatives`). Whoever still has a clash to answer is asked about on the booking page,
     * whose Confirm waits for it.
     */
    fun closePicker() = keepPicked()

    /** "Save" on Select people: the ticked people are the booking's. */
    fun savePicker() {
        if (_picker.value?.canSave == true) keepPicked()
    }

    private fun keepPicked() {
        val p = picking.value ?: return
        draft.update { d -> d.copy(people = p.selected, decisions = d.decisions.filterKeys { id -> id.substringBefore('|') in p.selected }) }
        picking.value = null
    }

    /** What Select people shows whoever is ticked and whatever is searched for: it follows from the bookings and [draft] alone. */
    private class Everybody(
        /** [Picking.opened]. */
        val opened: Any,
        val draft: Draft,
        /** Null: still being read. */
        val snap: ScheduleBookingSnapshot?,
        val trades: List<StaffTradeType> = emptyList(),
        val shared: ScheduleHoursChoice? = null,
        /** Whether the bookings reach the days ([ScheduleBookingSource.covered]). */
        val covered: Boolean? = true,
        /** The days, the hours and the bookings are there to be planned on. */
        val planning: Boolean = false,
        /** Everybody's rows on the chosen days by person; null with nothing planned, or no answer. */
        val rows: Map<String, List<WizardConflictRow>>? = null,
        /** The days ✕'d by person, as labels. */
        val dropped: Map<String, List<String>> = emptyMap(),
    )

    /** The ticked people's own plan: whom to remove, and whether every day of theirs is decided. */
    private class Ticked(
        val everybody: Everybody,
        val people: List<SchedulablePerson>,
        val blocks: List<WizardBlock>?,
        /** Nobody blocked, every row decided (or nothing to plan). */
        val settled: Boolean,
        /** No answer. */
        val unavailable: Boolean,
    )

    /** Null: no answer for the days' names. */
    private suspend fun everybody(state: ScheduleBookingState, d: Draft, opened: Any): Everybody? {
        val snap = (state as? ScheduleBookingState.Ready)?.snapshot ?: return Everybody(opened, d, null)
        val trades = engine.staffTradeTypes().orEmpty()
        val labels = d.days.associateWith { engine.timesheetChangeDayLabel(it) ?: return null }
        val everyone = snap.people
        // No plan before Custom has hours or before the bookings reach the days; no answer says so.
        val shared = shared(d)
        val covered = if (d.days.isEmpty() || shared == null) true else source.covered(snap, d.days)
        val planning = d.days.isNotEmpty() && shared != null && covered == true
        val probe = if (!planning) null else source.input(snap, session, ScheduleBookingSelection(d.days, everyone, shared!!, overridesOf(d, everyone)), d.decisions, saver)
            ?.let { input -> saver.plan(input, session.timeZone)?.let { it to input.existing } }
        val policyState = source.settings(snap, listOf(d.days.firstOrNull() ?: snap.todayKey))?.values?.firstOrNull()?.let(::workingHours)
        // The clash rows need the working hours and `bookingClashRowText`; without an answer nobody is shown as free
        // (the "Available" filter would list double-booked people): the picker says the rules could not be loaded.
        val rows = probe?.let { (plan, existing) -> policyState?.let { rowsOf(plan, snap, everyone, existing, labels, it) } }
        val dropped = probe?.first?.droppedDays.orEmpty()
        return Everybody(
            opened, d, snap, trades, shared, covered, planning, rows?.groupBy { it.personKey },
            if (dropped.isEmpty()) emptyMap() else everyone.associate { person ->
                person.key to dropped.filter { it.requestId.startsWith(person.key + "|") }.mapNotNull { labels[it.dayKey] }
            },
        )
    }

    /** The plan for the ticked [people] alone (the blocks and Save). Null: no answer for a day's name. */
    private suspend fun tickedOf(e: Everybody, people: List<SchedulablePerson>): Ticked? {
        if (e.snap == null || !e.planning || people.isEmpty()) return Ticked(e, people, null, settled = true, unavailable = false)
        val d = e.draft
        val chosen = source.input(e.snap, session, ScheduleBookingSelection(d.days, people, e.shared!!, overridesOf(d, people)), d.decisions, saver)
            ?.let { saver.plan(it.copy(savedHere = d.savedHere), session.timeZone) }
            ?: return Ticked(e, people, null, settled = true, unavailable = true)
        val blocks = chosen.blocks.map { b -> WizardBlock(b.personKey, b.name, b.dayKeys.map { engine.timesheetChangeDayLabel(it) ?: return null }, b.message) }
        return Ticked(e, people, blocks, settled = chosen.blocks.isEmpty() && chosen.unresolvedRequestIds.isEmpty(), unavailable = false)
    }

    /** Select people as [p] asks for it, over [e] and [ticked]. Nothing is waited for here. */
    private fun pickerPage(e: Everybody, p: Picking, ticked: Ticked): PickerUi {
        val snap = e.snap ?: return PickerUi(p.search, p.filter, true, emptyList(), null, false, false)
        val loading = e.covered == false
        val unavailable = e.covered == null || (e.planning && (e.rows == null || ticked.unavailable))
        val needle = p.search.trim().lowercase()
        val shown = snap.people.filter { person ->
            val theirs = e.rows?.get(person.key).orEmpty()
            val matches = needle.isEmpty() || listOfNotNull(person.name, person.email, person.trade).any { it.lowercase().contains(needle) }
            // iOS `tradeLabel == fp || tradeLabel.contains(fp)`.
            val trade = p.trade.isEmpty() || person.trade?.contains(p.trade) == true
            matches && trade && when (p.filter) {
                PeopleFilter.ALL -> true
                // Free only when the rulebook said so: with no clash answer nobody is listed as available. Whoever is ticked
                // stays in the list, to be unticked, as on the iPhone (`SelectOperativesView.filteredPeople`).
                PeopleFilter.AVAILABLE -> (!e.planning || e.rows != null) && (theirs.isEmpty() || person.key in p.selected)
                PeopleFilter.ON_JOB -> person.onJob
                PeopleFilter.ANNUAL_LEAVE -> theirs.any { it.leave != null }
            }
        }.map { person -> PickerPersonUi(person, person.key in p.selected, e.rows?.get(person.key).orEmpty(), e.dropped[person.key].orEmpty()) }
        val canSave = e.draft.days.isNotEmpty() && !unavailable && !loading && ticked.settled
        return PickerUi(p.search, p.filter, loading, shown, ticked.blocks, unavailable, canSave, e.trades, p.trade, snap.peopleUnread)
    }

    // MARK: - Save

    /** "Confirm booking" (iOS `bookOperatives` → `proceedWithBooking`). */
    fun confirm() {
        val ready = _ui.value as? ScheduleBookingUi.Ready ?: return
        if (ready.blocked != null) return
        // A day or hours tapped just before are not answered yet: nothing is booked without them.
        if (turns.isLocked) return
        val d = draft.value
        if (d.saving) return
        // The page is worked out a moment after each change: nobody and no day is booked that it does not show yet.
        val here = d.people.filter { key -> snapshot?.people.orEmpty().any { it.key == key } }
        if (ready.selectedDays != d.days || ready.people.map { it.key } != here) return
        draft.update { it.copy(saving = true) }
        scope.launch {
            // Opened again before its turn, so nothing was saved: no answer of the rulebook's was missing.
            var left = false
            // Once started, every booking is written even if Back is pressed and the page opened again meanwhile, as Book labour.
            val report = withContext(NonCancellable) {
                // Another page's save may still be writing: the bookings are read in this save's turn, once they hold what
                // that one kept, so no day is booked twice.
                saver.save(session) { kept ->
                    // Left before its turn, or while its list was waited for: this page's bookings are no longer kept up to
                    // date, so nothing is saved on them.
                    left = !this@launch.isActive
                    if (left) return@save null
                    val snap = stored.holding(kept) { listOf(it.labour, it.schedule) }
                    left = !this@launch.isActive
                    if (left) return@save null
                    snap?.let { inputOn(it, d) }
                }
            }
            Feedback.play(FeedbackDecision.bookingSave(report))
            // This visit is over, or its page has closed: a page opened since is left alone, and what was not saved is said
            // over the app, with the reason.
            if (!left && isActive && pageOpen()) return@launch finished(report, d)
            (if (left) LateReason.Booking else report.lateReason(engine))?.let(refusedAfterLeaving)
        }
    }

    /** What [d] saves, on the bookings [snap] holds. Null: no answer. */
    private suspend fun inputOn(snap: ScheduleBookingSnapshot, d: Draft): BookingSaveInput? {
        val picked = d.people.mapNotNull { key -> snap.people.firstOrNull { it.key == key } }
        val shared = shared(d) ?: return null
        // Somebody ticked has left the people list since: the rest is booked, and the outcome says so (iOS `resolve`).
        return source.input(snap, session, ScheduleBookingSelection(d.days, picked, shared, overridesOf(d, picked)), d.decisions, saver)
            ?.copy(notListed = NO_LONGER_LISTED.takeIf { picked.size < d.people.size }, savedHere = d.savedHere)
    }

    private fun finished(report: BookingSaveReport, d: Draft) {
        val outcome = report.outcome
        if (outcome is BookingSaveOutcome.NotReady) {
            // The plan changed under the booker: the screen shows its rows again (nothing written).
            draft.update { it.copy(saving = false) }
            return
        }
        bookedDays = if (outcome.clearsSelection) d.days else emptyList()
        draft.update {
            if (outcome.clearsSelection) Draft(month = it.month)
            else {
                // Once the others are saved, whoever has left the people list is told of once: the next press is for the people shown.
                val listed = snapshot?.people.orEmpty().map { person -> person.key }
                val people = if (report.savedHere == null) it.people else it.people.filter { key -> key in listed }
                it.copy(saving = false, savedHere = report.savedHere ?: it.savedHere, people = people)
            }
        }
        val text = (outcome as? BookingSaveOutcome.Finished)?.text
        if (text?.kind == BookingSaveOutcomeText.CONFIRMED) {
            _confirmed.value = text
            return
        }
        post(ScheduleAlert.Outcome(report))
    }

    /** The current alert was dismissed ([closes]: the outcome's OK closes the screen). */
    fun alertDone(closes: Boolean = false) {
        val done = _alert.value
        _alert.value = alerts.removeFirstOrNull()
        val outcome = (done as? ScheduleAlert.Outcome)?.report?.outcome
        if (outcome != null && closes && _alert.value == null) onClose(bookedDays)
    }

    /** "Booking Confirmed" closed: the screen closes (iOS `onDismiss`). */
    fun confirmationClosed() {
        _confirmed.value = null
        onClose(bookedDays)
    }

    private fun post(alert: ScheduleAlert) {
        if (_alert.value == null) _alert.value = alert else alerts.addLast(alert)
    }

    companion object {
        /** iOS `ScheduleBookingSavePeople.noLongerListedMessage`. */
        internal const val NO_LONGER_LISTED = "Someone you picked is no longer on the people list. Pick the people again."
        private const val REPLACE_ACTION = "booking.replace"
        private const val SMALL_WORKS = "smallWorks"
        private const val BOOKING_TIME_SLOTS = "BOOKING_TIME_SLOTS"

        /** `namedSlotKind`'s answer for custom hours. */
        private const val CUSTOM_KIND = "CUSTOM"

        /** The times of custom hours (null for a named slot). */
        private fun timesOf(choice: ScheduleHoursChoice): Pair<String, String>? {
            val start = choice.start ?: return null
            val end = choice.end ?: return null
            return start to end
        }

        /**
         * An existing booking as `bookingClashRowText` takes it (`BookingClashRowBooking`): its day, slot, times, break,
         * place, and its job's number and site when the job is loaded.
         */
        internal fun clashBooking(b: BookingSaveExisting, job: JsonObject?): JsonObject = JsonObject(buildMap {
            put("dayKey", JsonPrimitive(b.dayKey))
            b.timeSlot?.let { put("timeSlot", JsonPrimitive(it)) }
            b.workStartTime?.let { put("workStartTime", JsonPrimitive(it)) }
            b.workEndTime?.let { put("workEndTime", JsonPrimitive(it)) }
            b.isBreakRemoved?.let { put("isBreakRemoved", JsonPrimitive(it)) }
            b.locationType?.let { put("locationType", JsonPrimitive(it)) }
            b.customLocationName?.let { put("customLocationName", JsonPrimitive(it)) }
            job?.let { j -> put("job", JsonObject(mapOf("jobNumber" to (j["jobNumber"] ?: JsonNull), "siteName" to (j["siteName"] ?: JsonNull)))) }
        })

        /**
         * The working hours the wizard's rules read ([day] is `dailyOverviewSettings`' answer for a day): the stored
         * `payrollPolicyState` (the hours in effect on each day), or, for an organisation with none stored, that day's
         * `payrollPolicy` (the organisation's one policy, or the default), as MyScheduleData and WarningsData pass it.
         * Null: neither came back.
         */
        internal fun workingHours(day: JsonObject): JsonElement? =
            day["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: day["payrollPolicy"]

        /** The request id of [personKey] on [dayKey] (as [ScheduleBookingData.requestId]). */
        fun requestId(personKey: String, dayKey: String) = ScheduleBookingData.requestId(personKey, dayKey)

        /** Every decision the rows take ([BookingConflictDecision]). */
        val DECISIONS = listOf(BookingConflictDecision.CONFIRM, BookingConflictDecision.DROP, BookingConflictDecision.REPLACE)
    }
}


/**
 * A save plan's rows worded for the inline rows and "Check these days" (shared by Schedule booking and Book labour):
 * [names] by person key (the request id's part before `|`), `timesheetChangeDayLabel` of each day ([labels] first), an
 * orange row's words (`bookingClashRowText` over the bookings it overlaps from [existing], with their job from [jobs]
 * when it is loaded ([jobWithId]: ids compared as the rulebook does), and the working-hours state [policyState]), and the
 * first leave when nothing overlaps. Null: no answer.
 */
internal suspend fun planRows(
    engine: RulebookEngine,
    plan: BookingSavePlan,
    names: Map<String, String>,
    existing: List<BookingSaveExisting>,
    jobs: List<JsonObject>,
    policyState: JsonElement,
    labels: Map<String, String> = emptyMap(),
): List<WizardConflictRow>? = plan.rows.sortedBy { it.dayKey }.map { row ->
    val personKey = row.requestId.substringBefore('|')
    val clashing = row.clashBookingIds.mapNotNull { id -> existing.firstOrNull { it.id == id } }.map { b ->
        val job = b.locationId?.let { loc -> (engine.jobWithId(jobs, loc) ?: return null).value }
        ScheduleBookingModel.clashBooking(b, job)
    }
    val detail = if (row.clashBookingIds.isEmpty()) null else engine.bookingClashRowText(clashing, policyState)?.detail ?: return null
    WizardConflictRow(
        requestId = row.requestId,
        personKey = personKey,
        personName = names[personKey].orEmpty(),
        dayLabel = labels[row.dayKey] ?: engine.timesheetChangeDayLabel(row.dayKey) ?: return null,
        clashDetail = detail,
        leave = if (row.clashBookingIds.isEmpty()) row.leave.firstOrNull() else null,
        replaceOffered = row.replaceOffered,
        resolved = row.resolved,
        decision = row.decision,
        clashBookingIds = row.clashBookingIds,
    )
}

/** The first day for its drawing: the rulebook's segments and its unpaid break, as minutes from midnight (display only). */
private fun timelineOf(day: ScheduleDayHours): Timeline? {
    fun minutes(clock: String?): Int? = clock?.split(":")?.takeIf { it.size == 2 }?.let { (h, m) -> (h.toIntOrNull() ?: return null) * 60 + (m.toIntOrNull() ?: return null) }
    fun at(name: String): Int? = (day.dayBreak?.get(name) as? JsonPrimitive)?.doubleOrNull?.toInt()
    val segments = day.segments.mapNotNull { s ->
        val start = minutes(s.text("clockStart")) ?: return@mapNotNull null
        val end = minutes(s.text("clockEnd")) ?: return@mapNotNull null
        // Past midnight the rulebook tells the next day's clock: this day's drawing ends at 24:00.
        Segment(start, if (end <= start) 24 * 60 else end, overtime = s.text("kind") != "standardWindow")
    }
    return if (segments.isEmpty()) null else Timeline(segments, at("start"), at("end"))
}
