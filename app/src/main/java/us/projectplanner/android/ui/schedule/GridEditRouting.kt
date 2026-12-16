package us.projectplanner.android.ui.schedule

import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.ui.booking.BookingEditRouting

/**
 * The job grid's Edit booking routing, with no rulebook call (JVM-tested): what a tile tap opens, and which alert a
 * finished save or delete shows. Who may edit a booking is the rulebook's (`canWriteBooking`, worked out by the view
 * model); this only reads that answer.
 *
 * iOS: `ProjectDetailView.handleSchedulingCellTap` / `openSchedulingBooking` (`ScheduleGridTapGate`) and
 * `ScheduleBookingSaveAlert.forEdit` (ScheduleBookingSaveOutcome.swift).
 */
object GridEditRouting {
    /** A tile booking's key: its collection and document id (ids are unique only within a collection). */
    fun key(collection: String, id: String) = "$collection/$id"

    /** What a tile tap does. */
    sealed interface Tap {
        /** Nothing: an empty tile (quick add is a later slice), or one booking the rulebook does not let this person edit. */
        data object Nothing : Tap

        /** Edit booking for the tile's one booking. */
        data class Open(val key: String) : Tap

        /** Several bookings: the chooser lists them all (RULEBOOK §21, iOS `schedulingDayChooser`). */
        data class Choose(val keys: List<String>) : Tap
    }

    /**
     * "Book people" is on only when `canWriteBooking` answered yes for a labour booking on the job ([answer]). No answer
     * (the rules could not run, or no viewer yet) keeps it off for everyone, admins included (RULEBOOK §37, 1.125.0
     * P198).
     */
    fun mayBookPeople(answer: Boolean?): Boolean = answer == true

    /**
     * [bookings] are the tile's booking keys in order; [editable] the keys `canWriteBooking` allows (iOS
     * `ScheduleGridTapGate`: `.edit` or `.none`). Several bookings always open the chooser, as iOS, and each pick is gated
     * again.
     */
    fun tap(bookings: List<String>, editable: Set<String>): Tap = when {
        bookings.size > 1 -> Tap.Choose(bookings)
        bookings.size == 1 && bookings[0] in editable -> Tap.Open(bookings[0])
        else -> Tap.Nothing
    }

    /** Whether the tile reacts to a tap at all (it shows as a button only then). */
    fun opens(bookings: List<String>, editable: Set<String>): Boolean = tap(bookings, editable) != Tap.Nothing

    /** What the grid shows once Edit booking has closed and its save or delete has run. */
    sealed interface Outcome {
        /** "Booking saved" / "Booking saved." (also when nothing had changed, as iOS `forEdit` does). */
        data object Saved : Outcome

        /** "Booking saved — Pending sync" with the pending-sync message. */
        data object PendingSync : Outcome

        /** "Booking not saved" with [reason]'s text (the result's own, or a fixed one). */
        data class NotSaved(val reason: BookingEditRouting.Outcome.Message) : Outcome

        /**
         * Edit booking could not open: a rule it needs gave no answer. A short "Couldn't load the rules — try again"
         * message, with no save title (nothing was saved or refused).
         */
        data object RulesUnavailable : Outcome

        /** A delete's outcome, shown as on Daily Overview (a message, or the "Booking not deleted" alert). */
        data class Deleted(val outcome: BookingEditRouting.Outcome) : Outcome
    }

    /** One outcome to show once (a new [id] each time). */
    data class Notice(val id: Long, val outcome: Outcome)

    /** iOS `ScheduleBookingSaveAlert.forEdit(result)`. */
    fun saveOutcome(result: BookingEditResult): Outcome = when (val shown = BookingEditRouting.saveOutcome(result)) {
        BookingEditRouting.Outcome.Silent -> Outcome.Saved
        is BookingEditRouting.Outcome.Message -> when (shown.kind) {
            BookingEditRouting.MessageKind.SAVED -> Outcome.Saved
            BookingEditRouting.MessageKind.PENDING_SYNC -> Outcome.PendingSync
            else -> Outcome.NotSaved(shown)
        }
        else -> Outcome.NotSaved(BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.NOT_SAVED))
    }

    /**
     * A delete's outcome: a refused labour delete is the "Booking not deleted" alert (iOS `ProjectDetailView.swift:1992–2003`);
     * a manager schedule delete is a message, as on Daily Overview; a firm's booking is a message too, but the screen deletes
     * it with its editor open instead, which stays open on a refusal with the refusal sound only (iOS
     * `SubcontractorBookingEditSheet.swift:150–166`).
     */
    fun deleteOutcome(result: BookingEditResult, collection: String): Outcome = Outcome.Deleted(deleted(result, collection))

    /** What [deleteOutcome] carries (before the signed-timesheet warning is added, `BookingDeleteWarning`). */
    fun deleted(result: BookingEditResult, collection: String): BookingEditRouting.Outcome =
        BookingEditRouting.deleteOutcome(result, labour = collection == BookingCollection.LABOUR)
}
