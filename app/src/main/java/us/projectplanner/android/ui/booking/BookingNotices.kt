package us.projectplanner.android.ui.booking

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import us.projectplanner.android.data.LateReason
import kotlinx.coroutines.flow.flowOf

/**
 * What the saves and deletes of Edit booking came to, one at a time, each with a new id. An alert ("Booking not saved",
 * "Booking not deleted", "Booking deleted") stays until its OK; what comes meanwhile waits for it, so a second booking's answer
 * never takes the first one's reason off the screen (iOS `BookingNotSavedOnceUncovered.due`).
 */
class BookingNotices {
    private var lastId = 0L
    private val waiting = ArrayDeque<BookingEditRouting.Notice>()
    private val _shown = MutableStateFlow<BookingEditRouting.Notice?>(null)

    /** The one to show now. */
    val shown: StateFlow<BookingEditRouting.Notice?> = _shown

    /** [about]: whose booking and which day, when [outcome] is what a save or a delete came to ([BookingEditRouting.Notice.about]). */
    @Synchronized
    fun post(outcome: BookingEditRouting.Outcome, about: String? = null) {
        val next = BookingEditRouting.Notice(++lastId, outcome, about)
        if (_shown.value?.outcome.isAlert()) waiting.addLast(next) else _shown.value = next
    }

    /** The screen has shown the notice [id] (a newer one stays). */
    @Synchronized
    fun done(id: Long) {
        if (_shown.value?.id == id) _shown.value = waiting.removeFirstOrNull()
    }

    /**
     * What a save or a delete could not do, or warns of, for the app to say once the page has closed
     * ([us.projectplanner.android.ui.nav.SaysWhatFailed]). "Check these days" ([gate]) asked with nobody there to answer it
     * saves nothing either: `LATE_REFUSAL_MESSAGE`. Null: the page asks no such question.
     */
    fun failed(gate: BookingLeaveGate? = null): Flow<LateReason?> = combine(_shown, gate?.ui ?: flowOf(null)) { notice, question ->
        notice?.about?.let { notice.outcome.lateReason(it) } ?: question?.let { LateReason.Booking }
    }

    /** The app has said [failed]: what waits behind it and says the same is said with it. False: it was not one of these notices. */
    @Synchronized
    fun failedTold(gate: BookingLeaveGate? = null): Boolean {
        val told = _shown.value?.takeIf { notice -> notice.about?.let { notice.outcome.lateReason(it) } != null }
        if (told == null) {
            gate?.ui?.value?.let { gate.cancel(it.id) }
            return false
        }
        var next = waiting.removeFirstOrNull()
        while (next != null && next.outcome == told.outcome && next.about == told.about) next = waiting.removeFirstOrNull()
        _shown.value = next
        return true
    }

    private fun BookingEditRouting.Outcome?.isAlert(): Boolean = when (this) {
        is BookingEditRouting.Outcome.NotSaved, is BookingEditRouting.Outcome.NotDeleted, is BookingEditRouting.Outcome.DeletedWithWarning -> true
        is BookingEditRouting.Outcome.Message, is BookingEditRouting.Outcome.NotDeletedInEditor, is BookingEditRouting.Outcome.NotSavedInEditor, BookingEditRouting.Outcome.Silent, null -> false
    }
}
