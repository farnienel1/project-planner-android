package us.projectplanner.android.ui.booking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

    @Synchronized
    fun post(outcome: BookingEditRouting.Outcome) {
        val next = BookingEditRouting.Notice(++lastId, outcome)
        if (_shown.value?.outcome.isAlert()) waiting.addLast(next) else _shown.value = next
    }

    /** The screen has shown the notice [id] (a newer one stays). */
    @Synchronized
    fun done(id: Long) {
        if (_shown.value?.id == id) _shown.value = waiting.removeFirstOrNull()
    }

    private fun BookingEditRouting.Outcome?.isAlert(): Boolean = when (this) {
        is BookingEditRouting.Outcome.NotSaved, is BookingEditRouting.Outcome.NotDeleted, is BookingEditRouting.Outcome.DeletedWithWarning -> true
        is BookingEditRouting.Outcome.Message, BookingEditRouting.Outcome.Silent, null -> false
    }
}
