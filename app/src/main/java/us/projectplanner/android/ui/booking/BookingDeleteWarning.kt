package us.projectplanner.android.ui.booking

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingEditResult

/**
 * A booking delete with the rulebook's signed-timesheet warning (RULEBOOK 1.33.0 §2; known issue #57), with no
 * rulebook call of its own (JVM-tested). iOS `BookingStore.deleteBooking` / `ManagerScheduleStore.deleteBooking` start
 * `warnIfOnSignedTimesheet` as the delete begins and, when `bookingDeleteSignedTimesheetWarning` answers, show the
 * global "Booking deleted" alert with it (OfflineStatusBanner.swift); the delete goes ahead either way.
 *
 * Here: the person's sheets are read while the delete runs ([sheets]); once the delete is done (or queued, or dropped
 * locally), [warning] asks the rulebook for the booking's day and, with a warning, the outcome becomes iOS's "Booking
 * deleted" alert ([BookingEditRouting.withDeleteWarning]). A delete that did not happen shows its own outcome, with no
 * warning. No sheets or no answer: the outcome as it is (iOS shows nothing either when its read or the rulebook gives
 * nothing). A read or rulebook call that fails counts as no sheets / no warning: it never touches the delete or its
 * outcome (review fix; `supervisorScope`, and the failure is caught where it happens).
 */
object BookingDeleteWarning {
    /**
     * @param delete the delete itself ([us.projectplanner.android.data.BookingEditor.delete]).
     * @param outcome the delete's outcome on this screen ([BookingEditRouting.deleteOutcome] with its labour flag).
     * @param sheets the booked person's timesheets ([us.projectplanner.android.data.SignedTimesheetSheets.sheets]);
     *   null without an answer.
     * @param warning `bookingDeleteSignedTimesheetWarning` for the booking's day
     *   ([us.projectplanner.android.data.BookingEditor.deleteWarning]): the text, or null for none or no answer.
     */
    suspend fun deleteOutcome(
        delete: suspend () -> BookingEditResult,
        outcome: (BookingEditResult) -> BookingEditRouting.Outcome,
        sheets: suspend () -> List<JsonObject>?,
        warning: suspend (List<JsonObject>) -> String?,
    ): BookingEditRouting.Outcome = supervisorScope {
        val found = async { orNull { sheets() } }
        val shown = outcome(delete())
        if (!warnsAfter(shown)) {
            found.cancel()
            return@supervisorScope shown
        }
        // No sheets: nothing to warn about (the rulebook answers null for an empty list), so it is not asked.
        val sheetsFound = found.await()?.takeIf { it.isNotEmpty() } ?: return@supervisorScope shown
        BookingEditRouting.withDeleteWarning(shown, orNull { warning(sheetsFound) })
    }

    /** [block]'s answer, or null when it fails; cancellation still cancels. */
    private suspend fun <T> orNull(block: suspend () -> T?): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /** A delete that went ahead: done, queued, or dropped from the queue ("Booking deleted" / "Pending sync"). */
    fun warnsAfter(outcome: BookingEditRouting.Outcome): Boolean =
        outcome is BookingEditRouting.Outcome.Message &&
            (outcome.kind == BookingEditRouting.MessageKind.DELETED || outcome.kind == BookingEditRouting.MessageKind.PENDING_SYNC)
}
