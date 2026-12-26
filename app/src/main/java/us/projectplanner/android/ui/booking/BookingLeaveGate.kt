package us.projectplanner.android.ui.booking

import kotlinx.coroutines.flow.MutableStateFlow
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import us.projectplanner.android.data.BookingLeaveCheck
import us.projectplanner.android.data.LeaveCheck
import us.projectplanner.android.data.LeaveClashRow
import us.projectplanner.android.data.LeavePeople
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** A row's choice on "Check these days" (iOS `BookingConflictDecision`; Replace is for double bookings, not leave). */
enum class LeaveDecision { CONFIRM, DROP }

/** "Check these days" while it is up (iOS `BookingConflictGate.Pending` shown by `BookingConflictSheet`). */
data class LeaveGateUi(
    /** A new id for each question, so a late answer to an earlier one does nothing. */
    val id: Long,
    /** `BOOKING_CONFLICTS_HEADING`. */
    val heading: String,
    val rows: List<LeaveClashRow>,
    /** The legend's `BOOKING_ALREADY_BOOKED_LABEL` ("Already booked"). */
    val bookedLabel: String,
    val decisions: Map<String, LeaveDecision> = emptyMap(),
) {
    /** "Book" is enabled once every row is ticked or dropped (iOS / web `conflictsResolved`). */
    val canBook: Boolean get() = BookingLeaveGate.resolved(rows, decisions)
}

/**
 * The leave clash gate of Edit booking (known issue #56; iOS `BookingConflictGate.runSingle(rows:afterDismiss:save:)`,
 * `BookingConflictRowsView.swift`). The editor has closed; when the booking's slot or times changed, the booked person's
 * leave on that day is checked with the rulebook ([BookingLeaveCheck], `bookingLeaveConflicts`). With nothing to ask the
 * save goes ahead at once; otherwise "Check these days" asks first: each purple row is ticked (book anyway) or ✕ (drop
 * the day), "Book" saves only when no row was dropped (one booking, one day: dropping it saves nothing), "Cancel" saves
 * nothing. A booking moved to another job is asked about every time, and the person's other bookings at that time are
 * orange rows over the leave (web's Daily Overview booking sheet). No rulebook answer: nothing is saved and the screen says "Couldn't load the rules — try again" (iOS saves
 * as if there were no leave; Android never guesses, AGENTS.md rule 3).
 *
 * One save at a time: the gate is busy from the moment the host hands it a save ([hold]) until the check has
 * answered and any question is closed, so no editor opens meanwhile. Only the decision of which rows are answered is made here, as iOS does in Swift
 * (`BookingConflictResolution.resolved` / `droppedPersonDays`); which rows exist and what they say is the rulebook's.
 */
class BookingLeaveGate {
    private val _ui = MutableStateFlow<LeaveGateUi?>(null)

    /** The question on screen, or null. */
    val ui: StateFlow<LeaveGateUi?> = _ui

    private val ids = AtomicLong(0)
    private val onBook = ConcurrentHashMap<Long, () -> Unit>()

    /** True from [hold] until [runSingle] has finished its check (the editor is closed then, but the save is not done). */
    private val checking = AtomicBoolean(false)

    /** Counts the visits of the page ([closeForNewVisit]). */
    private val visits = AtomicLong(0)

    /** The visit the save being checked was made in: its question is asked in that visit only. */
    private val savedIn = AtomicLong(0)

    /**
     * True while a save is being checked or a question is up: the screens open no editor meanwhile (iOS checks
     * `leaveGate.pending`; there the check does not suspend, here it waits on the engine).
     */
    val isOpen: Boolean get() = checking.get() || _ui.value != null

    /**
     * Marks the gate busy at once, before the host launches [runSingle], so a tap in between opens no second editor.
     * [runSingle] clears it when its check is done; the host also calls [release] when its launch completes, in case
     * the launch was cancelled before [runSingle] started.
     */
    fun hold() {
        if (!checking.getAndSet(true)) savedIn.set(visits.get())
    }

    /** The check is over (a question it asked, if any, keeps the gate busy until answered). */
    fun release() {
        checking.set(false)
    }

    /**
     * Asks [rows] under [heading]; [book] runs once if the person presses "Book" with every row ticked. False (nothing
     * asked, [book] never runs) when a question is already up.
     */
    fun ask(heading: String, rows: List<LeaveClashRow>, bookedLabel: String, book: () -> Unit): Boolean {
        val next = LeaveGateUi(ids.incrementAndGet(), heading, rows, bookedLabel)
        onBook[next.id] = book
        if (!_ui.compareAndSet(null, next)) {
            onBook.remove(next.id)
            return false
        }
        // Feedback guide §4 `warningShown` (iOS `BookingConflictGate.runChoices`): the leave list stops this save
        // (haptic only).
        Feedback.play(FeedbackEvent.WARNING_SHOWN)
        return true
    }

    /** ✓ or ✕ on row [rowId] of question [id]. */
    fun decide(id: Long, rowId: String, decision: LeaveDecision) {
        _ui.update { ui ->
            if (ui == null || ui.id != id || ui.rows.none { it.id == rowId }) ui else ui.copy(decisions = ui.decisions + (rowId to decision))
        }
    }

    /** "Book": closes the question once; saves only when every row is answered and none was dropped. */
    fun book(id: Long) {
        val ui = _ui.value ?: return
        if (ui.id != id || !ui.canBook) return
        if (!_ui.compareAndSet(ui, null)) return
        val save = onBook.remove(id) ?: return
        if (!dropsAny(ui.rows, ui.decisions)) save()
    }

    /** "Cancel" (or the sheet dismissed): nothing is saved. */
    fun cancel(id: Long) {
        val ui = _ui.value ?: return
        if (ui.id != id || !_ui.compareAndSet(ui, null)) return
        onBook.remove(id)
    }

    /**
     * The page is opened again: a question its last visit left up goes, and nothing is saved (iOS: `leaveGate` goes with the
     * view). So does one that a check of that visit, still running, would ask (known issue 1314).
     */
    fun closeForNewVisit() {
        visits.incrementAndGet()
        _ui.value?.let { cancel(it.id) }
    }

    /**
     * Edit booking's Save through the gate (iOS `saveOperativeBookingEdit` / `saveManagerBookingEdit` /
     * `saveScheduleLabourEdit` / `saveScheduleManagerEdit` / My Schedule's `onSave`, each ending in
     * `leaveGate.runSingle(rows:afterDismiss:)`). [save] runs the write and shows its outcome; [rulesUnavailable] shows
     * "Couldn't load the rules — try again" (nothing is saved). [people] is null when the screen has no leave, roster or
     * catalogue loaded (then nothing is saved either, rather than saving unchecked). The gate stays busy ([isOpen]) for
     * the whole check, then while any question is up. [notAsked]: there is leave to ask about but the page has been left (its
     * next visit is open, or [mayAsk] says no), so nothing is saved.
     */
    suspend fun runSingle(
        check: BookingLeaveCheck,
        target: BookingEditTarget,
        request: BookingEditRequest.Save,
        people: LeavePeople?,
        timeZone: String,
        rulesUnavailable: () -> Unit,
        mayAsk: () -> Boolean = { true },
        notAsked: () -> Unit = {},
        save: () -> Unit,
    ) {
        hold()
        try {
            runCheck(check, target, request, people, timeZone, rulesUnavailable, mayAsk, notAsked, save)
        } finally {
            // The question (if any) is already up, so the gate stays busy without a gap.
            release()
        }
    }

    private suspend fun runCheck(
        check: BookingLeaveCheck,
        target: BookingEditTarget,
        request: BookingEditRequest.Save,
        people: LeavePeople?,
        timeZone: String,
        rulesUnavailable: () -> Unit,
        mayAsk: () -> Boolean,
        notAsked: () -> Unit,
        save: () -> Unit,
    ) {
        if (!BookingEditRouting.leaveGateRuns(target.booking.collection, request)) return save()
        val moves = request.movedTo != null
        if (people == null || (moves && people.booked == null)) return rulesUnavailable()
        val answer = check.check(
            booking = target.booking,
            personName = target.personName,
            dayKey = target.dayKey,
            timeSlot = request.summary.timeSlot,
            workStartTime = request.summary.startTime,
            workEndTime = request.summary.endTime,
            policy = target.policy,
            people = people,
            timeZone = timeZone,
            booked = people.booked.takeIf { moves },
        )
        when (answer) {
            LeaveCheck.Clear -> save()
            LeaveCheck.RulesUnavailable -> rulesUnavailable()
            // Defensive: a question already up would mean a second save got past the hosts' open guards ([isOpen]).
            // Nothing is saved unasked.
            is LeaveCheck.Ask -> if (savedIn.get() != visits.get() || !mayAsk()) notAsked()
            else if (!ask(answer.heading, answer.rows, answer.bookedLabel, save)) rulesUnavailable()
        }
    }

    companion object {
        /** Every row ticked or dropped (iOS `BookingConflictResolution.resolved`, leave rows only). */
        fun resolved(rows: List<LeaveClashRow>, decisions: Map<String, LeaveDecision>): Boolean = rows.all { decisions[it.id] != null }

        /** Some row was dropped (iOS `runSingle`: `guard dropped.isEmpty()`; one booking, so any drop saves nothing). */
        fun dropsAny(rows: List<LeaveClashRow>, decisions: Map<String, LeaveDecision>): Boolean =
            rows.any { decisions[it.id] == LeaveDecision.DROP }
    }
}
