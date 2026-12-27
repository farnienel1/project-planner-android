package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.BookingSaveInput
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.BookingSaving
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.QuickAddPerson
import us.projectplanner.android.data.ScheduleBookingSnapshot
import us.projectplanner.android.data.ScheduleBookingState
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.ScheduleQuickAddSource
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.holding
import us.projectplanner.android.data.lateReason
import us.projectplanner.android.data.quickAddWorkingHours
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.PersonDayHoursLine
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookingAlreadyBookedLabel
import us.projectplanner.android.rulebook.bookingConflictsHeading
import us.projectplanner.android.rulebook.bookingHoursBreakdownDays
import us.projectplanner.android.rulebook.bookingTimeStepMinutes
import us.projectplanner.android.rulebook.bookingReplaceChosenText
import us.projectplanner.android.rulebook.bookingReplaceHelp
import us.projectplanner.android.rulebook.bookingReplaceLabel
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.customHoursTimesError
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.formatClockMinutes
import us.projectplanner.android.rulebook.halfDayWindows
import us.projectplanner.android.rulebook.namedSlotKind
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weekendBookingNotes
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.breakdownOf
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.schedulewizard.WizardConflictRow
import us.projectplanner.android.ui.schedulewizard.planRows

/**
 * One slot chip of Quick Add (iOS `ScheduleQuickAddSheet.slotChip`).
 *
 * @property word the slot word `allowedTimeSlotsOnDay` offers ("FULL DAY", "AM", "PM", "CUSTOM").
 * @property kind `namedSlotKind(word)`: `FULL_DAY`, `AM`, `PM` or `CUSTOM` (picks the chip's title only).
 * @property range the slot's times from `halfDayWindows` + `formatClockMinutes` (start, end); null for Custom ("Set
 *   times") or when the rulebook gives the day no working hours.
 * @property enabled whether it can be picked: a named slot needs its times (iOS `.disabled(clocks == nil)`); Custom
 *   always can.
 */
data class QuickAddChip(val word: String, val kind: String, val range: Pair<String, String>?, val enabled: Boolean)

/** One choice of Custom's Start / End menus: minutes after midnight and the rulebook's "HH:mm" (`formatClockMinutes`). */
data class QuickAddTime(val minutes: Int, val label: String)

/** A line under the sheet (iOS `errorMessage`). */
sealed interface QuickAddMessage {
    /** The rulebook's own words (a times error, the conflicts heading, a refused save's message). */
    data class Text(val text: String) : QuickAddMessage

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : QuickAddMessage
}

/** The clash and leave rows of the quick add (the save plan's rows, iOS `InlineBookingConflicts`) and their words. */
data class QuickAddCheck(
    val rows: List<WizardConflictRow>,
    val heading: String,
    val replaceLabel: String,
    val replaceHelp: String,
    val replaceChosenText: String,
    val replaceEnabled: Boolean,
    val bookedLegend: String,
)

/** How Quick Add closed after a save: the rulebook's outcome words to show on the grid (none when confirmed), and a Replace's warning. */
data class QuickAddClosed(val words: BookingSaveOutcomeText?)

sealed interface QuickAddUi {
    data object Loading : QuickAddUi
    data object RulesUnavailable : QuickAddUi

    /** `scheduleQuickAddTarget` no longer books this person (their account changed while the sheet was opening). */
    data object NotBookable : QuickAddUi

    data class Ready(
        /** `englishDayKeyText(day, "weekdayDayShortMonth")`: "Wednesday 16 Dec". */
        val dateText: String,
        /** First row: Full day and AM when offered; second row: PM and Custom when offered (iOS's two `HStack`s). */
        val firstRow: List<QuickAddChip>,
        val secondRow: List<QuickAddChip>,
        /** The chip picked (its word). */
        val selected: String,
        /** `weekendBookingNotes` for the day (none on a weekday). */
        val weekendNotes: List<String>,
        /** Custom is picked: the Start and End menus show. */
        val custom: Boolean = false,
        /** Custom's menu choices (the whole day in `BOOKING_TIME_STEP_MINUTES` steps). */
        val times: List<QuickAddTime> = emptyList(),
        val start: QuickAddTime? = null,
        val end: QuickAddTime? = null,
        /** `bookingHoursBreakdownDays` for the slot and its times; null while they cannot be booked. */
        val breakdown: Breakdown? = null,
        /** `personDayHours`' Existing / New / Total booked lines. */
        val lines: List<PersonDayHoursLine> = emptyList(),
        /** `personDayHours`' shortfall: its label and value, or null when nothing is short. */
        val shortfall: Pair<String, String>? = null,
        /** `scheduleQuickAddTarget.showNotes`: the Notes field (labour bookings). */
        val showNotes: Boolean = false,
        val notes: String = "",
        /** The plan's rows (leave and bookings already that day), or null with none. */
        val check: QuickAddCheck? = null,
        /** The bookings are still downloading back to the day: Save waits. */
        val loadingBookings: Boolean = false,
        val message: QuickAddMessage? = null,
        val saving: Boolean = false,
        /** Save can be tapped (iOS: times to book and nothing running). */
        val canSave: Boolean = false,
        /** The rulebook did not say what the booking clashes with, so Save is off: [message] says so, with Try again. */
        val planUnavailable: Boolean = false,
    ) : QuickAddUi
}

/**
 * Quick Add on an empty grid tile (slice S6; iOS `ScheduleQuickAddSheet`, opened by `ProjectDetailView`
 * `openSchedulingBooking`). Every answer is the rulebook's, through [ScheduleQuickAddSource] and [BookingSaving]:
 *
 * - who and where: `scheduleQuickAddTarget` (1.127.0, P201), with Notes when it says `showNotes`;
 * - the day: `englishDayKeyText`, the slots `allowedTimeSlotsOnDay` + `namedSlotKind`, their times `halfDayWindows` +
 *   `formatClockMinutes`, the weekend lines `weekendBookingNotes`;
 * - Custom: opened on `customHoursPrefillForDays`, checked with `customHoursTimesError` (1.126.0, P206) as each time is
 *   picked and before saving, stored as the `BOOKING_TIME_SLOTS` word whose `namedSlotKind` is CUSTOM;
 * - the hours: `bookingHoursBreakdownDays` and `personDayHours` (1.127.0, P202: Existing / New / Total booked and the
 *   shortfall);
 * - the rows and the save: `bookingSavePlan` and the save (the Schedule booking wizard's), its words `bookingSaveOutcome`.
 *
 * With no answer the sheet says "Couldn't load the rules — try again"; nothing is saved on a guess. Display choices
 * copied from iOS (not rules): the chip it opens on (Full day when offered, else Custom).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuickAddController(
    private val engine: RulebookEngine,
    private val source: ScheduleQuickAddSource,
    private val saver: BookingSaving,
    private val session: Session,
    /** The row's name (the grid's, iOS `request.person.name`): kept for the sheet, which does not print it (iOS). */
    val personName: String,
    /** The row's ids (account, Operatives row, manager) `scheduleQuickAddTarget` looks the person up by. */
    private val personIds: List<String>,
    val dayKey: String,
    online: StateFlow<Boolean>,
    scope: CoroutineScope,
    /** Where a save runs: it carries on if the sheet's own [scope] ends while it writes. */
    private val saveScope: CoroutineScope = scope,
    /** Somebody pressed Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]): what had no answer is asked again. */
    asked: Flow<Unit>? = null,
    /** A save that did not go through, or not all of it, once the sheet was closed or its page left: said over the app. */
    private val refusedAfterLeaving: (LateReason) -> Unit = {},
    /** Whether the page under the sheet is still open ([us.projectplanner.android.ui.nav.OpenPages]). */
    private val pageOpen: () -> Boolean = { true },
    /** The sheet closes: null for Cancel (or the only day dropped), else after a save. Called once. */
    private val onClose: (QuickAddClosed?) -> Unit,
) {
    private data class Draft(
        val pick: String? = null,
        val start: Int? = null,
        val end: Int? = null,
        val notes: String = "",
        val decisions: Map<String, BookingConflictAnswer> = emptyMap(),
        val saving: Boolean = false,
        val message: QuickAddMessage? = null,
    ) {
        /** The same slot, times and decisions: what was planned for [other] stands for this one. The save takes the notes as they are then. */
        fun plansAs(other: Draft) = pick == other.pick && start == other.start && end == other.end && decisions == other.decisions
    }

    /** What the last build planned on, for Save. [draft]: the choices it was worked out for. */
    private class Planned(
        val draft: Draft,
        val snapshot: ScheduleBookingSnapshot,
        val person: QuickAddPerson,
        val choice: ScheduleHoursChoice,
        val plan: BookingSavePlan,
        val heading: String,
    )

    private val draft = MutableStateFlow(Draft())
    @Volatile private var planned: Planned? = null

    /** The bookings as last read. */
    @Volatile private var snapshot: ScheduleBookingSnapshot? = null
    @Volatile private var closed = false
    private val zone = session.timeZone

    /** The sheet is worked out from everything but the notes, which change none of its answers: a letter typed there asks for nothing and is only laid over it. */
    val ui: StateFlow<QuickAddUi> = combine(source.state(), draft.map { it.copy(notes = "") }.distinctUntilChanged(), online) { state, d, on -> Triple(state, d, on) }
        .mapLatest { (state, d, on) -> build(state, d, on) ?: QuickAddUi.RulesUnavailable }
        .startedAgain(asked) { it == QuickAddUi.RulesUnavailable || (it is QuickAddUi.Ready && it.planUnavailable) }
        .combine(draft.map { it.notes }.distinctUntilChanged()) { built, notes -> if (built is QuickAddUi.Ready) built.copy(notes = notes) else built }
        .stateIn(scope, SharingStarted.Eagerly, QuickAddUi.Loading)

    /** The sheet for [d], whose notes are left out: [ui] adds them, and [save] takes those typed last. */
    private suspend fun build(state: ScheduleBookingState, d: Draft, online: Boolean): QuickAddUi? {
        val snap = when (state) {
            ScheduleBookingState.Loading -> return QuickAddUi.Loading
            ScheduleBookingState.RulesUnavailable, ScheduleBookingState.NotFound, is ScheduleBookingState.Unread -> return null
            is ScheduleBookingState.Ready -> state.snapshot
        }
        snapshot = snap
        val person = (source.person(snap, session, personIds) ?: return null).value ?: return QuickAddUi.NotBookable
        val settings = source.settings(snap, dayKey) ?: return null
        val policy = settings["payrollPolicy"] ?: return null
        val hours = quickAddWorkingHours(settings)
        val dateText = engine.englishDayKeyText(dayKey, DATE_STYLE)?.takeIf { it.isNotEmpty() } ?: return null
        val offered = engine.allowedTimeSlotsOnDay(dayKey, zone) ?: return null
        val kinds = offered.associateWith { engine.namedSlotKind(it) ?: return null }
        // iOS `slotClocks`: `halfDayWindows` of the day's working hours; none, and the named chips are off.
        val windows = (policy as? JsonObject)?.let { engine.halfDayWindows(it) }
        suspend fun range(kind: String): Pair<String, String>? {
            val name = WINDOW_OF[kind] ?: return null
            val window = windows?.get(name) as? JsonObject ?: return null
            val start = (window["start"] as? JsonPrimitive)?.intOrNull ?: return null
            val end = (window["end"] as? JsonPrimitive)?.intOrNull ?: return null
            return (engine.formatClockMinutes(start) ?: return null) to (engine.formatClockMinutes(end) ?: return null)
        }
        val chips = offered.map { word ->
            val kind = kinds.getValue(word)
            val times = if (kind == CUSTOM) null else range(kind)
            QuickAddChip(word, kind, times, enabled = kind == CUSTOM || times != null)
        }
        fun chip(kind: String) = chips.firstOrNull { it.kind == kind }
        // Exactly the slots the rulebook offers, laid out in iOS's two rows (Full day, AM / PM, Custom).
        val firstRow = listOfNotNull(chip(FULL_DAY), chip(AM))
        val secondRow = listOfNotNull(chip(PM), chip(CUSTOM))
        // The chip it opens on: the rulebook has no default slot, so this is iOS's display choice (Full day when the
        // day offers it, else Custom). A day the rulebook offers nothing on has no sheet.
        val opening = (chip(FULL_DAY)?.takeIf { it.enabled } ?: chip(CUSTOM) ?: chips.firstOrNull())?.word ?: return null
        val selected = d.pick?.takeIf { p -> chips.any { it.word == p && it.enabled } } ?: opening
        val selectedChip = chips.first { it.word == selected }
        val custom = selectedChip.kind == CUSTOM
        val weekendNotes = engine.weekendBookingNotes(hours, listOf(dayKey), zone) ?: return null

        // Custom: opened on `customHoursPrefillForDays`, every time checked with `customHoursTimesError`.
        var times: List<QuickAddTime> = emptyList()
        var start: QuickAddTime? = null
        var end: QuickAddTime? = null
        var timesError: String? = null
        val choice: ScheduleHoursChoice?
        val probe: Pair<String, String>?
        if (custom) {
            val prefill = (source.prefill(snap, dayKey) ?: return null).value
            val startMinutes = d.start ?: BookingEditorController.minutesOf(prefill?.start)
            val endMinutes = d.end ?: BookingEditorController.minutesOf(prefill?.end)
            val step = engine.bookingTimeStepMinutes() ?: return null
            times = (0 until DAY_MINUTES step step).map { QuickAddTime(it, engine.formatClockMinutes(it) ?: return null) }
            start = startMinutes?.let { QuickAddTime(it, engine.formatClockMinutes(it) ?: return null) }
            end = endMinutes?.let { QuickAddTime(it, engine.formatClockMinutes(it) ?: return null) }
            timesError = (engine.customHoursTimesError(start?.label, end?.label) ?: return null).value
            val word = customWord() ?: return null
            probe = if (timesError == null && start != null && end != null) start.label to end.label else null
            choice = probe?.let { ScheduleHoursChoice(word, it.first, it.second) }
        } else {
            probe = selectedChip.range
            choice = probe?.let { ScheduleHoursChoice(selectedChip.word) }
        }
        val newBooking = if (choice == null || probe == null) null else JsonObject(mapOf(
            "dayKey" to JsonPrimitive(dayKey),
            "timeSlot" to JsonPrimitive(choice.timeSlot),
            "workStartTime" to JsonPrimitive(probe.first),
            "workEndTime" to JsonPrimitive(probe.second),
            "isBreakRemoved" to JsonPrimitive(false),
        ))
        val breakdown = newBooking?.let {
            val answer = engine.bookingHoursBreakdownDays(policy, listOf(dayKey), it, zone) ?: return null
            breakdownOf((answer.value?.get("groups") as? JsonArray)?.firstOrNull())
        }
        val dayHours = source.dayHours(snap, person, dayKey, newBooking) ?: return null
        val shortfall = dayHours.shortfall?.let { s -> (s.text("label") ?: return null) to (s.text("value") ?: return null) }

        // The save plan's rows for this booking (leave, and the person's bookings that day), as the wizard plans them.
        var plan: BookingSavePlan? = null
        var input: BookingSaveInput? = null
        var waiting = false
        var planUnavailable = false
        if (choice != null) {
            when (source.covered(snap, dayKey)) {
                null -> planUnavailable = true
                false -> waiting = true
                true -> {
                    input = source.input(snap, session, person, dayKey, choice, notes = null, d.decisions, saver)
                    plan = input?.let { saver.plan(it, zone) }
                    planUnavailable = plan == null
                }
            }
        }
        val heading = engine.bookingConflictsHeading() ?: return null
        val rows = if (plan == null || input == null) emptyList() else {
            planRows(engine, plan, mapOf(person.person.key to person.person.name), input.existing, snap.jobs, hours) ?: return null
        }
        val check = if (rows.isEmpty()) null else QuickAddCheck(
            rows = rows,
            heading = heading,
            replaceLabel = engine.bookingReplaceLabel() ?: return null,
            replaceHelp = engine.bookingReplaceHelp() ?: return null,
            replaceChosenText = engine.bookingReplaceChosenText() ?: return null,
            replaceEnabled = online || engine.offlineAvailability(REPLACE_ACTION) == OfflineAvailability.ALLOWED_OFFLINE,
            bookedLegend = engine.bookingAlreadyBookedLabel() ?: return null,
        )
        planned = if (plan != null && choice != null) Planned(d, snap, person, choice, plan, heading) else null
        val message = d.message
            ?: timesError?.let { QuickAddMessage.Text(it) }
            ?: if (planUnavailable) QuickAddMessage.RulesUnavailable else null
        return QuickAddUi.Ready(
            dateText = dateText,
            firstRow = firstRow,
            secondRow = secondRow,
            selected = selected,
            weekendNotes = weekendNotes,
            custom = custom,
            times = times,
            start = start,
            end = end,
            breakdown = breakdown,
            lines = dayHours.lines,
            shortfall = shortfall,
            showNotes = person.target.showNotes,
            check = check,
            loadingBookings = waiting,
            message = message,
            saving = d.saving,
            canSave = !d.saving && plan != null && plan.blocks.isEmpty(),
            planUnavailable = planUnavailable,
        )
    }

    private var customWordCache: String? = null

    /** The `BOOKING_TIME_SLOTS` word custom hours are stored as: the first whose `namedSlotKind` is "CUSTOM". */
    private suspend fun customWord(): String? {
        customWordCache?.let { return it }
        val words = engine.constantStrings(BOOKING_TIME_SLOTS) ?: return null
        for (word in words) if (engine.namedSlotKind(word) == CUSTOM) return word.also { customWordCache = it }
        return null
    }

    /** A chip tapped (iOS `slot = choice`, `errorMessage = nil`); a chip that is off does nothing. */
    fun select(word: String) {
        val ready = ui.value as? QuickAddUi.Ready ?: return
        if ((ready.firstRow + ready.secondRow).none { it.word == word && it.enabled }) return
        draft.update { it.copy(pick = word, decisions = emptyMap(), message = null) }
    }

    /** Custom's Start picked (iOS `timeMenu`). */
    fun pickStart(minutes: Int) = draft.update { it.copy(start = minutes, decisions = emptyMap(), message = null) }

    /** Custom's End picked. */
    fun pickEnd(minutes: Int) = draft.update { it.copy(end = minutes, decisions = emptyMap(), message = null) }

    /** The Notes field changed. */
    fun notes(text: String) = draft.update { it.copy(notes = text) }

    /** ✓, ✕ or Replace on a row, with the bookings it showed: the plan asks again when others stand there (§5, 1.200.1). */
    fun decide(requestId: String, answer: BookingConflictAnswer) =
        draft.update { it.copy(decisions = it.decisions + (requestId to answer), message = null) }

    /** "Cancel" (iOS `onCancel`): the sheet closes, nothing is written. */
    fun cancel() = close(null)

    /**
     * Save (iOS `saveButton`): an undecided row says the rulebook's heading; the only day ✕'d closes without booking;
     * otherwise the plan's save runs and the sheet closes on the rulebook's outcome, or shows why it did not save.
     */
    fun save() {
        val ready = ui.value as? QuickAddUi.Ready ?: return
        if (!ready.canSave) return
        val p = planned ?: return
        val d = draft.value
        // One save at a time: a second tap before the sheet rebuilds does nothing (as the wizard's `confirm`).
        if (d.saving) return
        // The sheet is worked out a moment after each tap: no slot, time or decision is saved that was not the one tapped last.
        if (!d.plansAs(p.draft)) return
        if (p.plan.unresolvedRequestIds.isNotEmpty()) {
            Feedback.play(FeedbackEvent.ACTION_REFUSED)
            draft.update { it.copy(message = QuickAddMessage.Text(p.heading)) }
            return
        }
        // iOS: the only day was dropped, so nothing is booked.
        if (p.plan.droppedDays.isNotEmpty()) return cancel()
        if (!draft.compareAndSet(d, d.copy(saving = true, message = null))) return
        saveScope.launch {
            // Once started, the booking is written even if the page is left and opened again meanwhile, as Schedule booking.
            var left = false
            val report = withContext(NonCancellable) {
                // A booking page left while it was saving may still be writing: the bookings are read in this save's turn, once they
                // hold what that one kept, so no day is booked twice. Read here, as the sheet (and its own list) may have closed.
                saver.save(session) { kept ->
                    // Opened again before its turn: this visit's bookings are no longer kept up to date, so nothing is saved on them.
                    left = !this@launch.isActive
                    if (left) return@save null
                    val heard = if (kept.isEmpty()) null else {
                        source.state().map { (it as? ScheduleBookingState.Ready)?.snapshot }.holding(kept) { listOf(it.labour, it.schedule) }
                    }
                    left = !this@launch.isActive
                    if (left) return@save null
                    source.input(heard ?: snapshot ?: p.snapshot, session, p.person, dayKey, p.choice, d.notes, d.decisions, saver)
                }
            }
            Feedback.play(FeedbackDecision.bookingSave(report))
            if (!left && !closed && isActive && pageOpen()) return@launch finished(report)
            // The sheet was cancelled or its page left: what was not saved is said over the app, with the reason.
            (if (left) LateReason.Booking else report.lateReason(engine))?.let(refusedAfterLeaving)
            close(null)
        }
    }

    private fun finished(report: BookingSaveReport) {
        when (val outcome = report.outcome) {
            // The plan changed under the booker: the rows show again, nothing written.
            is BookingSaveOutcome.NotReady -> draft.update { it.copy(saving = false) }
            is BookingSaveOutcome.Finished -> {
                val text = outcome.text
                val confirmed = text.kind == BookingSaveOutcomeText.CONFIRMED
                if (confirmed || text.closesScreen || text.kind == BookingSaveOutcomeText.PENDING_SYNC) {
                    // iOS closes the sheet and only buzzes on a confirmed save; any other outcome shows its words on
                    // the grid (the rulebook's `bookingSaveOutcome`).
                    close(QuickAddClosed(if (confirmed) null else text))
                } else {
                    val shown = if (outcome.rulesUnavailable) QuickAddMessage.RulesUnavailable else QuickAddMessage.Text(text.message)
                    draft.update { it.copy(saving = false, message = shown) }
                }
            }
            else -> draft.update { it.copy(saving = false, message = QuickAddMessage.RulesUnavailable) }
        }
    }

    private fun close(outcome: QuickAddClosed?) {
        if (closed) return
        closed = true
        onClose(outcome)
    }

    companion object {
        const val FULL_DAY = "FULL_DAY"
        const val AM = "AM"
        const val PM = "PM"
        const val CUSTOM = "CUSTOM"

        /** `englishText.ts` style "Tuesday 17 Nov" (iOS `weekday(.wide).day().month(.abbreviated)`). */
        const val DATE_STYLE = "weekdayDayShortMonth"

        private const val BOOKING_TIME_SLOTS = "BOOKING_TIME_SLOTS"
        private const val REPLACE_ACTION = "booking.replace"

        /** A day of the Start / End menus, 00:00 to 23:45: the step between two times is the rulebook's (`BOOKING_TIME_STEP_MINUTES`). */
        private const val DAY_MINUTES = 24 * 60

        /** Which `halfDayWindows` window a named slot shows (iOS `slotClocks`: day, am, pm). */
        private val WINDOW_OF = mapOf(FULL_DAY to "day", AM to "am", PM to "pm")
    }
}
