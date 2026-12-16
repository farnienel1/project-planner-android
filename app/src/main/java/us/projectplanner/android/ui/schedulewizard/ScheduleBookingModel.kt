package us.projectplanner.android.ui.schedulewizard

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingSaveExisting
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.BookingSaving
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.SchedulablePerson
import us.projectplanner.android.data.ScheduleBookingData
import us.projectplanner.android.data.ScheduleBookingSelection
import us.projectplanner.android.data.ScheduleBookingSnapshot
import us.projectplanner.android.data.ScheduleBookingSource
import us.projectplanner.android.data.ScheduleBookingState
import us.projectplanner.android.data.ScheduleDayHours
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.BookingLeaveConflict
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ScheduleQuickSelectOption
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookingConflictsHeading
import us.projectplanner.android.rulebook.bookingDaysMixWeekdayAndWeekend
import us.projectplanner.android.rulebook.bookingHoursCountText
import us.projectplanner.android.rulebook.bookingReplaceChosenText
import us.projectplanner.android.rulebook.bookingReplaceHelp
import us.projectplanner.android.rulebook.bookingReplaceLabel
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.formatOverviewHours
import us.projectplanner.android.rulebook.multiPersonAlreadyBookedRemoveLabel
import us.projectplanner.android.rulebook.namedSlotKind
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.scheduleQuickSelectDays
import us.projectplanner.android.rulebook.scheduleQuickSelectOptions
import us.projectplanner.android.rulebook.text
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
    /** The overlapping bookings: (their stored times or slot, the job's words or null for "Another job"). */
    val clashLines: List<Pair<String, String?>>,
    /** The first leave on that day when there is no overlapping booking (a purple row). */
    val leave: BookingLeaveConflict?,
    val replaceOffered: Boolean,
    val resolved: Boolean,
)

/** One picked person on the main screen (iOS `operativeRow`). */
data class WizardPersonUi(
    val key: String,
    val name: String,
    val role: String,
    /** The days left after the ✕'d ones, as "N" (iOS shows the count beside the hours). */
    val effectiveDays: Int,
    /** Their hours line (iOS `operativeHoursSubtitle`). */
    val hoursLine: PersonHoursLine,
    /** `formatOverviewHours` of their paid hours over their effective days, or null with no answer. */
    val hours: String?,
    /** Their rows, in day order. */
    val rows: List<WizardConflictRow>,
)

/**
 * STOPGAP pending web proposal P210 (a person hours-line rule); known issue #140.
 *
 * A person's hours line on the main screen (iOS `operativeHoursSubtitle`): which of the three is shown is put together
 * as iOS does, from the hours the booker set (no figure is worked out). iOS's "· no break" and "· OT n×" extras are
 * not shown.
 */
sealed interface PersonHoursLine {
    /** A named slot for every day ([slot]: a [WizardSlot] word). */
    data class Slot(val slot: String) : PersonHoursLine

    /** The same custom hours every day ("07:00–16:00", the times as set). */
    data class Times(val start: String, val end: String) : PersonHoursLine

    /** Different hours on different days: "Varies by day · tap to edit". */
    data object Varies : PersonHoursLine
}

/** Why Confirm is greyed out (iOS `confirmDisabledReason`), in iOS's order. The screen words each one. */
enum class ConfirmBlocked {
    NO_DATES,

    /** Custom is the slot but no hours have been set for it yet: the Hours sheet sets them. */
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

    /** The save's outcome alert ([report]); the Replace warning follows it. */
    data class Outcome(val report: BookingSaveReport) : ScheduleAlert

    /** `bookingDeleteSignedTimesheetWarning` after a Replace (iOS "Booking deleted" notice). */
    data class ReplaceWarning(val message: String) : ScheduleAlert

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : ScheduleAlert
}

/** A slot on the segmented control: its value, and whether it may be picked now. */
data class WizardSlotUi(val value: String, val enabled: Boolean)

sealed interface ScheduleBookingUi {
    data object Loading : ScheduleBookingUi
    data object RulesUnavailable : ScheduleBookingUi
    data object NotFound : ScheduleBookingUi

    data class Ready(
        val jobNumber: String,
        val siteName: String,
        val address: String?,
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
        /** `formatOverviewHours` per day when every day pays the same; null: "Mixed / custom" (or "–" with no days). */
        val perDay: String?,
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
        val decisions: Map<String, String>,
        val unacknowledged: Boolean,
        val shifts: Int,
        /** `bookingHoursCountText(total)` ("37.5 hours"); null with nothing booked or no answer. */
        val totalText: String?,
        /** `formatOverviewHours(total)` ("37.5"), the bar's trailing figure. */
        val totalHours: String?,
        val blocked: ConfirmBlocked?,
        val saving: Boolean,
        val offline: Boolean,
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
        val decisions: Map<String, String> = emptyMap(),
        val saving: Boolean = false,
    )

    private data class Picking(val selected: List<String>, val search: String = "", val filter: PeopleFilter = PeopleFilter.ALL)

    private val draft = MutableStateFlow(Draft())
    private val picking = MutableStateFlow<Picking?>(null)
    private val _ui = MutableStateFlow<ScheduleBookingUi>(ScheduleBookingUi.Loading)
    private val _picker = MutableStateFlow<PickerUi?>(null)
    private val _alert = MutableStateFlow<ScheduleAlert?>(null)
    private val _confirmed = MutableStateFlow(false)
    private val _sheet = MutableStateFlow<WizardHoursSheet?>(null)
    private val alerts = ArrayDeque<ScheduleAlert>()

    val ui: StateFlow<ScheduleBookingUi> = _ui.asStateFlow()
    val picker: StateFlow<PickerUi?> = _picker.asStateFlow()
    val alert: StateFlow<ScheduleAlert?> = _alert.asStateFlow()

    /** The "Booking Confirmed" sheet is up; its close closes the screen. */
    val confirmed: StateFlow<Boolean> = _confirmed.asStateFlow()

    /** The Hours sheet while it is open (iOS `operativeCustomHoursPick`). */
    val sheet: StateFlow<WizardHoursSheet?> = _sheet.asStateFlow()

    @Volatile private var snapshot: ScheduleBookingSnapshot? = null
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
            .onEach { _ui.value = it }
            .launchIn(scope)
        combine(source.state(), draft, picking) { state, d, p -> Triple(state, d, p) }
            .mapLatest { (state, d, p) -> if (p == null) null else presentPicker(state, d, p) }
            .onEach { _picker.value = it }
            .launchIn(scope)
    }

    // MARK: - Main screen

    private suspend fun present(state: ScheduleBookingState, d: Draft, on: Boolean): ScheduleBookingUi {
        val snap = when (state) {
            ScheduleBookingState.Loading -> return ScheduleBookingUi.Loading
            ScheduleBookingState.RulesUnavailable -> return ScheduleBookingUi.RulesUnavailable
            ScheduleBookingState.NotFound -> return ScheduleBookingUi.NotFound
            is ScheduleBookingState.Ready -> state.snapshot
        }
        snapshot = snap
        val unavailable = ScheduleBookingUi.RulesUnavailable
        val month = calendar.month(d.month ?: d.days.firstOrNull() ?: snap.todayKey)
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
        // Full day needs the organisation's standard window (iOS `canBookStandardDayWindow`): the rulebook gives the
        // slot its times only when there is one.
        // STOPGAP pending web proposal `canBookStandardDayWindow`; owner decision required. "Both times present" is
        // read here as iOS reads it, until the rulebook answers whether Full day may be booked (PR #208).
        val window = source.hours(snap, listOf(refDay), ScheduleHoursChoice(WizardSlot.FULL_DAY))?.firstOrNull() ?: return unavailable
        // Custom is always on (iOS `isEnabled: true`): it opens the Hours sheet.
        val slots = offered.map { WizardSlotUi(it, if (it == WizardSlot.FULL_DAY) window.start != null && window.end != null else true) }
        val notes = source.weekendNotes(snap, d.days) ?: return unavailable
        val replaceAvailability = engine.offlineAvailability(REPLACE_ACTION) ?: return unavailable
        val heading = engine.bookingConflictsHeading() ?: return unavailable
        val replaceLabel = engine.bookingReplaceLabel() ?: return unavailable
        val replaceHelp = engine.bookingReplaceHelp() ?: return unavailable
        val replaceChosen = engine.bookingReplaceChosenText() ?: return unavailable
        val removeLabel = engine.multiPersonAlreadyBookedRemoveLabel() ?: return unavailable

        val picked = d.people.mapNotNull { key -> snap.people.firstOrNull { it.key == key } }
        // One person's own hours on the chosen days (iOS `hasAnyOperativeOverrides`).
        val overrides = overridesOf(d, picked)
        // iOS `paidHoursPerDay`: one figure only when everyone takes the shared hours and every day pays the same.
        val perDayTexts = hours.map { engine.formatOverviewHours(it.paidHours) ?: return unavailable }
        val perDay = if (overrides.isNotEmpty()) null else perDayTexts.distinct().singleOrNull()
        // Each person's own hours priced on the days they take them.
        val ownHours = HashMap<Pair<ScheduleHoursChoice, String>, ScheduleDayHours>()
        for ((choice, days) in overrides.entries.groupBy({ it.value }, { it.key.substringAfterLast('|') })) {
            for (h in source.hours(snap, days.distinct().sorted(), choice) ?: return unavailable) ownHours[choice to h.dayKey] = h
        }
        var plan: BookingSavePlan? = null
        var planUnavailable = false
        var waiting = false
        if (picked.isNotEmpty() && d.days.isNotEmpty() && shared != null) {
            when (source.covered(snap, d.days)) {
                null -> planUnavailable = true
                false -> waiting = true
                true -> {
                    val input = source.input(snap, session, ScheduleBookingSelection(d.days, picked, shared, overrides), d.decisions, saver)
                    plan = input?.let { saver.plan(it, session.timeZone) }
                    lastExisting = input?.existing.orEmpty()
                    planUnavailable = plan == null
                }
            }
        }
        lastPlan = plan
        val rows = plan?.let { rowsOf(it, snap, picked, lastExisting, labels) ?: return unavailable }.orEmpty()
        val hoursByDay = hours.associateBy { it.dayKey }
        var total = 0.0
        var shifts = 0
        val people = picked.map { person ->
            val dropped = plan?.droppedDays.orEmpty().filter { it.requestId.startsWith(person.key + "|") }.map { it.dayKey }.toSet()
            val days = d.days.filter { it !in dropped }
            // STOPGAP pending web proposal `scheduleBookingHoursTotals`; owner decision required. The per-day paid hours
            // are the rulebook's (`totalPaidHours` from ScheduleSources.price); adding them up per person and
            // for the glance total is done here as iOS adds them, until the rulebook sums them (PR #208).
            var theirs = 0.0
            for (day in days) {
                val own = overrides[ScheduleBookingData.requestId(person.key, day)]
                theirs += (if (own != null) ownHours[own to day] else hoursByDay[day])?.paidHours ?: 0.0
            }
            total += theirs
            shifts += days.size
            val choices = d.days.map { day -> overrides[ScheduleBookingData.requestId(person.key, day)] ?: shared }.distinct()
            val line = when {
                choices.size > 1 -> PersonHoursLine.Varies
                else -> choices.singleOrNull()?.let(::timesOf)?.let { (start, end) -> PersonHoursLine.Times(start, end) }
                    ?: PersonHoursLine.Slot(d.slot)
            }
            WizardPersonUi(
                key = person.key,
                name = person.name,
                role = person.role,
                effectiveDays = days.size,
                hoursLine = line,
                hours = engine.formatOverviewHours(theirs) ?: return unavailable,
                rows = rows.filter { it.personKey == person.key },
            )
        }
        val blocks = plan?.blocks?.map { b -> WizardBlock(b.personKey, b.name, b.dayKeys.map { engine.timesheetChangeDayLabel(it) ?: return unavailable }, b.message) }
        val unacknowledged = plan != null && plan.unresolvedRequestIds.isNotEmpty()
        val blocked = when {
            d.days.isEmpty() -> ConfirmBlocked.NO_DATES
            shared == null -> ConfirmBlocked.NO_HOURS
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
        return ScheduleBookingUi.Ready(
            jobNumber = job.text("jobNumber").orEmpty(),
            siteName = job.text("siteName").orEmpty(),
            address = job.text("siteAddress")?.ifBlank { null },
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
            perDay = perDay,
            people = people,
            blocks = blocks,
            removeLabel = removeLabel,
            planUnavailable = planUnavailable,
            heading = heading,
            replaceLabel = replaceLabel,
            replaceHelp = replaceHelp,
            replaceChosenText = replaceChosen,
            replaceEnabled = on || replaceAvailability == OfflineAvailability.ALLOWED_OFFLINE,
            decisions = d.decisions,
            unacknowledged = unacknowledged,
            shifts = shifts,
            totalText = if (shifts == 0) null else engine.bookingHoursCountText(total),
            totalHours = if (shifts == 0) null else engine.formatOverviewHours(total),
            blocked = blocked,
            saving = d.saving,
            offline = snap.failedSources > 0,
        )
    }

    /** The plan's rows worded: names, day labels, the overlapping bookings' times and jobs, the first leave. */
    private suspend fun rowsOf(
        plan: BookingSavePlan,
        snap: ScheduleBookingSnapshot,
        people: List<SchedulablePerson>,
        existing: List<BookingSaveExisting>,
        labels: Map<String, String>,
    ): List<WizardConflictRow>? {
        val byKey = people.associateBy { it.key }
        return plan.rows.sortedBy { it.dayKey }.map { row ->
            val personKey = row.requestId.substringBefore('|')
            val person = byKey[personKey]
            val lines = row.clashBookingIds.mapNotNull { id -> existing.firstOrNull { it.id == id } }.map { b ->
                // STOPGAP pending web proposal `bookingClashLabel`; owner decision required. The clash line's times are
                // put together as iOS puts them, until the rulebook gives the label (PR #208).
                val times = if (!b.workStartTime.isNullOrBlank() && !b.workEndTime.isNullOrBlank()) "${b.workStartTime}–${b.workEndTime}" else b.timeSlot.orEmpty()
                val job = b.locationId?.let { loc -> snap.jobs.firstOrNull { it.text("id") == loc } }
                times to job?.let { j -> listOf(j.text("jobNumber").orEmpty(), j.text("siteName").orEmpty()).filter(String::isNotBlank).joinToString(" ").ifBlank { null } }
            }
            WizardConflictRow(
                requestId = row.requestId,
                personKey = personKey,
                personName = person?.name.orEmpty(),
                dayLabel = labels[row.dayKey] ?: engine.timesheetChangeDayLabel(row.dayKey) ?: return null,
                clashLines = lines,
                leave = if (row.clashBookingIds.isEmpty()) row.leave.firstOrNull() else null,
                replaceOffered = row.replaceOffered,
                resolved = row.resolved,
            )
        }
    }

    /** The month before ([delta] -1) or after (+1). */
    fun showMonth(delta: Int) {
        val ready = _ui.value as? ScheduleBookingUi.Ready ?: return
        val month = ready.month ?: return
        draft.update { it.copy(month = if (delta < 0) month.previousMonthKey else month.nextMonthKey) }
    }

    /**
     * A day tapped (iOS `toggleDateSelection`): a chosen day is taken off; a new one is refused when the days would mix
     * a weekday and a weekend (`bookingDaysMixWeekdayAndWeekend`, `WEEKEND_WEEKDAY_MIX_MESSAGE`). The decisions clear.
     */
    fun toggleDay(dayKey: String) {
        scope.launch {
            val d = draft.value
            if (dayKey in d.days) {
                draft.update { it.copy(days = it.days - dayKey, quick = null, decisions = emptyMap()) }
                return@launch
            }
            val next = (d.days + dayKey).sorted()
            val mixed = engine.bookingDaysMixWeekdayAndWeekend(next, session.timeZone)
            if (mixed == null) {
                post(ScheduleAlert.RulesUnavailable)
                return@launch
            }
            if (mixed) {
                post(engine.weekendWeekdayMixMessage()?.let { ScheduleAlert.DateSelection(it) } ?: ScheduleAlert.RulesUnavailable)
                return@launch
            }
            val hours = slotFor(next, d) ?: return@launch post(ScheduleAlert.RulesUnavailable)
            draft.update { it.copy(days = next, quick = null, decisions = emptyMap(), slot = hours.slot, custom = hours.custom, kind = hours.kind) }
        }
    }

    /** A quick-select chip (`scheduleQuickSelectDays`: working days from today, bank holidays skipped). */
    fun quickSelect(option: ScheduleQuickSelectOption) {
        val snap = snapshot ?: return
        // The chips skip bank holidays: until both years are in, a chip could pick one (iOS has no such wait).
        if (snap.holidayStatus != HolidayStatus.Loaded) return
        scope.launch {
            val days = engine.scheduleQuickSelectDays(snap.todayKey, option.days, snap.bankHolidays.dayKeys)
            if (days == null) {
                post(ScheduleAlert.RulesUnavailable)
                return@launch
            }
            val hours = slotFor(days, draft.value) ?: return@launch post(ScheduleAlert.RulesUnavailable)
            draft.update { it.copy(days = days.sorted(), quick = option.days, month = days.firstOrNull(), decisions = emptyMap(), slot = hours.slot, custom = hours.custom, kind = hours.kind) }
        }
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
        draft.update { it.copy(slot = slot, custom = null, overrides = emptyMap(), decisions = emptyMap()) }
        slotChangedAt = draft.value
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
    fun openHours(personKey: String? = null) {
        if (_sheet.value != null) return
        val snap = snapshot ?: return
        val d = draft.value
        if (personKey != null && d.days.isEmpty()) return post(ScheduleAlert.SelectDatesFirst)
        val person = personKey?.let { key -> snap.people.firstOrNull { it.key == key } ?: return }
        scope.launch {
            val days = d.days.ifEmpty { listOf(snap.todayKey) }
            val word = customWord() ?: return@launch post(ScheduleAlert.RulesUnavailable)
            val settings = source.settings(snap, days) ?: return@launch post(ScheduleAlert.RulesUnavailable)
            val notes = source.weekendNotes(snap, days) ?: return@launch post(ScheduleAlert.RulesUnavailable)
            // The times the sheet opens on when the hours have none (iOS `openingHoursAndMinutes`: `customHoursPrefillForDays`).
            val prefill = (source.prefill(snap, days) ?: return@launch post(ScheduleAlert.RulesUnavailable)).value
                ?: return@launch post(ScheduleAlert.RulesUnavailable)
            val opening = (prefill.start ?: return@launch post(ScheduleAlert.RulesUnavailable)) to
                (prefill.end ?: return@launch post(ScheduleAlert.RulesUnavailable))
            val shared = shared(d)
            val initial = if (person == null) shared else d.overrides[ScheduleBookingData.requestId(person.key, days.first())] ?: shared
            val input = WizardHoursSheetInput(
                dayKeys = days,
                policies = days.associateWith { day -> settings[day]?.get("payrollPolicy") as? JsonObject ?: return@launch post(ScheduleAlert.RulesUnavailable) },
                policyState = settings[days.first()]?.get("payrollPolicyState") ?: JsonNull,
                organization = snap.organization,
                weekendNotes = notes,
                customWord = word,
                opening = opening,
                initial = initial?.takeIf { it.timeSlot == word },
                personName = person?.name,
            )
            _sheet.value = WizardHoursSheet(engine, session.timeZone, scope, input) { chosen ->
                _sheet.value = null
                if (chosen != null) hoursChosen(person?.key, chosen)
            }
        }
    }

    /**
     * The sheet's Save. Everyone's (iOS `sharedBulkChoice = …`, `operativeSlotOverrides.removeAll()`): Custom with these
     * hours on every day, and nobody keeps their own. One person's (iOS `applyOperativeOverride`): their hours on each
     * chosen day, none kept where they match everyone's. The decisions the change touches clear.
     */
    private fun hoursChosen(personKey: String?, chosen: ScheduleHoursChoice) {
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

    /** ✓, ✕ or Replace on a row (`BookingConflictDecision`). */
    fun decide(requestId: String, decision: String) {
        draft.update { d -> d.copy(decisions = d.decisions + (requestId to decision)) }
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
    fun openPicker() {
        if (draft.value.days.isEmpty()) {
            post(ScheduleAlert.SelectDatesFirst)
            return
        }
        picking.value = Picking(draft.value.people)
    }

    fun search(text: String) = picking.update { it?.copy(search = text) }

    fun filter(filter: PeopleFilter) = picking.update { it?.copy(filter = filter) }

    /** A person ticked or unticked on Select people. */
    fun togglePicked(key: String) = picking.update { p ->
        p?.copy(selected = if (key in p.selected) p.selected - key else p.selected + key)
    }

    /** Back: Select people closes, nothing changes. */
    fun closePicker() {
        picking.value = null
    }

    /** "Save" on Select people: the ticked people are the booking's. */
    fun savePicker() {
        val p = picking.value ?: return
        if (_picker.value?.canSave != true) return
        draft.update { d -> d.copy(people = p.selected, decisions = d.decisions.filterKeys { id -> id.substringBefore('|') in p.selected }) }
        picking.value = null
    }

    private suspend fun presentPicker(state: ScheduleBookingState, d: Draft, p: Picking): PickerUi? {
        val snap = (state as? ScheduleBookingState.Ready)?.snapshot ?: return PickerUi(p.search, p.filter, true, emptyList(), null, false, false)
        val labels = d.days.associateWith { engine.timesheetChangeDayLabel(it) ?: return null }
        // Every listed person on the chosen days (their rows), and the ticked ones (the blocks and Save).
        val everyone = snap.people
        val ticked = everyone.filter { it.key in p.selected }
        // No plan before Custom has hours or before the bookings reach the days; no answer says so.
        val shared = shared(d)
        val covered = if (d.days.isEmpty() || shared == null) true else source.covered(snap, d.days)
        val planning = d.days.isNotEmpty() && shared != null && covered == true
        val probe = if (!planning) null else source.input(snap, session, ScheduleBookingSelection(d.days, everyone, shared!!, overridesOf(d, everyone)), d.decisions, saver)
            ?.let { input -> saver.plan(input, session.timeZone)?.let { it to input.existing } }
        val chosen = if (!planning || ticked.isEmpty()) null else source.input(snap, session, ScheduleBookingSelection(d.days, ticked, shared!!, overridesOf(d, ticked)), d.decisions, saver)
            ?.let { saver.plan(it, session.timeZone) }
        val loading = covered == false
        val unavailable = covered == null || (planning && (probe == null || (ticked.isNotEmpty() && chosen == null)))
        val rows = probe?.let { (plan, existing) -> rowsOf(plan, snap, everyone, existing, labels) }.orEmpty()
        val needle = p.search.trim().lowercase()
        val shown = everyone.filter { person ->
            val theirs = rows.filter { it.personKey == person.key }
            val matches = needle.isEmpty() || listOfNotNull(person.name, person.email, person.trade).any { it.lowercase().contains(needle) }
            matches && when (p.filter) {
                PeopleFilter.ALL -> true
                PeopleFilter.AVAILABLE -> theirs.isEmpty()
                PeopleFilter.ON_JOB -> person.onJob
                PeopleFilter.ANNUAL_LEAVE -> theirs.any { it.leave != null }
            }
        }.map { person ->
            val dropped = probe?.first?.droppedDays.orEmpty().filter { it.requestId.startsWith(person.key + "|") }.mapNotNull { labels[it.dayKey] }
            PickerPersonUi(person, person.key in p.selected, rows.filter { it.personKey == person.key }, dropped)
        }
        val blocks = chosen?.blocks?.map { b -> WizardBlock(b.personKey, b.name, b.dayKeys.map { engine.timesheetChangeDayLabel(it) ?: return null }, b.message) }
        val canSave = d.days.isNotEmpty() && !unavailable && !loading && (chosen == null || (chosen.blocks.isEmpty() && chosen.unresolvedRequestIds.isEmpty()))
        return PickerUi(p.search, p.filter, loading, shown, blocks, unavailable, canSave)
    }

    // MARK: - Save

    /** "Confirm booking" (iOS `bookOperatives` → `proceedWithBooking`). */
    fun confirm() {
        val ready = _ui.value as? ScheduleBookingUi.Ready ?: return
        if (ready.blocked != null) return
        val snap = snapshot ?: return
        val d = draft.value
        if (d.saving) return
        draft.update { it.copy(saving = true) }
        scope.launch {
            val picked = d.people.mapNotNull { key -> snap.people.firstOrNull { it.key == key } }
            val shared = shared(d)
            val input = shared?.let { source.input(snap, session, ScheduleBookingSelection(d.days, picked, it, overridesOf(d, picked)), d.decisions, saver) }
            val report = if (input == null) BookingSaveReport(BookingSaveOutcome.RulesUnavailable) else saver.save(session, input)
            Feedback.play(FeedbackDecision.bookingSave(report.outcome))
            finished(report, d)
        }
    }

    private fun finished(report: BookingSaveReport, d: Draft) {
        val outcome = report.outcome
        if (outcome is BookingSaveOutcome.NotReady) {
            // The plan changed under the booker: the screen shows its rows again (nothing written).
            draft.update { it.copy(saving = false) }
            return
        }
        bookedDays = if (outcome.clearsSelection) d.days else emptyList()
        draft.update { if (outcome.clearsSelection) Draft(month = it.month) else it.copy(saving = false) }
        if (outcome == BookingSaveOutcome.Confirmed && report.replaceWarning == null) {
            _confirmed.value = true
            return
        }
        post(ScheduleAlert.Outcome(report))
        report.replaceWarning?.let { post(ScheduleAlert.ReplaceWarning(it)) }
    }

    /** The current alert was dismissed ([closes]: the outcome's OK closes the screen). */
    fun alertDone(closes: Boolean = false) {
        val done = _alert.value
        _alert.value = alerts.removeFirstOrNull()
        val outcome = (done as? ScheduleAlert.Outcome)?.report?.outcome
        if (outcome != null && closes && _alert.value == null) onClose(bookedDays)
        if (done is ScheduleAlert.ReplaceWarning && bookedDays.isNotEmpty() && _alert.value == null) onClose(bookedDays)
    }

    /** "Booking Confirmed" closed: the screen closes (iOS `onDismiss`). */
    fun confirmationClosed() {
        _confirmed.value = false
        onClose(bookedDays)
    }

    private fun post(alert: ScheduleAlert) {
        if (_alert.value == null) _alert.value = alert else alerts.addLast(alert)
    }

    companion object {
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

        /** The request id of [personKey] on [dayKey] (as [ScheduleBookingData.requestId]). */
        fun requestId(personKey: String, dayKey: String) = ScheduleBookingData.requestId(personKey, dayKey)

        /** Every decision the rows take ([BookingConflictDecision]). */
        val DECISIONS = listOf(BookingConflictDecision.CONFIRM, BookingConflictDecision.DROP, BookingConflictDecision.REPLACE)
    }
}
