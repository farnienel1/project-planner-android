package us.projectplanner.android.ui.booking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import us.projectplanner.android.data.BookingLeaveCheck
import us.projectplanner.android.data.LeaveCheck
import us.projectplanner.android.data.LeaveClashRow
import us.projectplanner.android.data.LeavePeople
import java.util.concurrent.ConcurrentHashMap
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
 * nothing. No rulebook answer: nothing is saved and the screen says "Couldn't load the rules — try again" (iOS saves
 * as if there were no leave; Android never guesses, AGENTS.md rule 3).
 *
 * One question at a time. Only the decision of which rows are answered is made here, as iOS does in Swift
 * (`BookingConflictResolution.resolved` / `droppedPersonDays`); which rows exist and what they say is the rulebook's.
 */
class BookingLeaveGate {
    private val _ui = MutableStateFlow<LeaveGateUi?>(null)

    /** The question on screen, or null. */
    val ui: StateFlow<LeaveGateUi?> = _ui

    private val ids = AtomicLong(0)
    private val onBook = ConcurrentHashMap<Long, () -> Unit>()

    /** True while a question is up (the screens open no editor meanwhile, as iOS checks `leaveGate.pending`). */
    val isOpen: Boolean get() = _ui.value != null

    /**
     * Asks [rows] under [heading]; [book] runs once if the person presses "Book" with every row ticked. False (nothing
     * asked, [book] never runs) when a question is already up.
     */
    fun ask(heading: String, rows: List<LeaveClashRow>, book: () -> Unit): Boolean {
        val next = LeaveGateUi(ids.incrementAndGet(), heading, rows)
        onBook[next.id] = book
        if (!_ui.compareAndSet(null, next)) {
            onBook.remove(next.id)
            return false
        }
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
     * Edit booking's Save through the gate (iOS `saveOperativeBookingEdit` / `saveManagerBookingEdit` /
     * `saveScheduleLabourEdit` / `saveScheduleManagerEdit` / My Schedule's `onSave`, each ending in
     * `leaveGate.runSingle(rows:afterDismiss:)`). [save] runs the write and shows its outcome; [rulesUnavailable] shows
     * "Couldn't load the rules — try again" (nothing is saved). [people] is null when the screen has no leave, roster or
     * catalogue loaded (then nothing is saved either, rather than saving unchecked).
     */
    suspend fun runSingle(
        check: BookingLeaveCheck,
        target: BookingEditTarget,
        request: BookingEditRequest.Save,
        people: LeavePeople?,
        timeZone: String,
        rulesUnavailable: () -> Unit,
        save: () -> Unit,
    ) {
        if (!BookingEditRouting.leaveGateRuns(target.booking.collection, request.next)) return save()
        if (people == null) return rulesUnavailable()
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
        )
        when (answer) {
            LeaveCheck.Clear -> save()
            LeaveCheck.RulesUnavailable -> rulesUnavailable()
            // A question already up (not reachable: no editor opens meanwhile): nothing is saved unasked.
            is LeaveCheck.Ask -> if (!ask(answer.heading, answer.rows, save)) rulesUnavailable()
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
