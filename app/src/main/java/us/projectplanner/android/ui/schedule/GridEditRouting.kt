package us.projectplanner.android.ui.schedule

import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingSaveResultInput
import us.projectplanner.android.rulebook.BookingSaveResultStatus
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.lateReason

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
     * "Couldn't load the rules — try again" stands where "Book people" / "Book a sub" would: `canWriteBooking` gave no
     * answer for one of them ([people], [sub]). While the viewer still loads ([viewerLoading]) nothing is said.
     */
    fun bookingUnanswered(viewerLoading: Boolean, people: Boolean?, sub: Boolean?): Boolean = !viewerLoading && (people == null || sub == null)

    /**
     * A person's tile opens Schedule booking when it holds no booking and no figures but a leave mark (`jobScheduleLeaveMarks`) and
     * [mayBookPeople] is on (iOS `openSchedulingBooking`: a `.annualLeave` tile → `ScheduleGridTapGate.scheduleDay`). An
     * empty tile without leave is Quick Add's; a tile with a booking opens its editor.
     */
    fun opensScheduleBooking(noBooking: Boolean, onLeave: Boolean, mayBookPeople: Boolean): Boolean = noBooking && onLeave && mayBookPeople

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
        /** Saved (also when nothing had changed, as iOS `forEdit` does); the words are the rulebook's ([Notice.words]). */
        data object Saved : Outcome

        /** Queued on the phone: Pending sync, in the rulebook's words ([Notice.words]). */
        data object PendingSync : Outcome

        /** Refused: the rulebook's title, with [reason]'s own text when it has one ([Notice.words]). */
        data class NotSaved(val reason: BookingEditRouting.Outcome.Message) : Outcome

        /**
         * Edit booking could not open: a rule it needs gave no answer. A short "Couldn't load the rules — try again"
         * message, with no save title (nothing was saved or refused).
         */
        data object RulesUnavailable : Outcome

        /** A delete's outcome, shown as on Daily Overview (a message, or the "Booking not deleted" alert). */
        data class Deleted(val outcome: BookingEditRouting.Outcome) : Outcome
    }

    /**
     * One outcome to show once (a new [id] each time). [words] is a save's alert as the rulebook words it
     * (`bookingSaveOutcome` with `edit: true`, 1.125.0 P187 / P188); null for a delete, or when the rulebook did not answer
     * (the screen then says "Couldn't load the rules — try again"). [late]: what the app says instead when the page closes
     * before it was read; null when nothing failed. [about]: whose booking and which day, over the words of a refusal.
     */
    data class Notice(val id: Long, val outcome: Outcome, val words: BookingSaveOutcomeText? = null, val late: LateReason? = null, val about: String? = null)

    /**
     * What a save's [outcome] tells `bookingSaveOutcome`: saved, queued, or refused with the result's own words when it
     * had some. Null for an outcome that is not a save's.
     */
    fun saveResult(outcome: Outcome): BookingSaveResultInput? = when (outcome) {
        Outcome.Saved -> BookingSaveResultInput(BookingSaveResultStatus.SAVED)
        Outcome.PendingSync -> BookingSaveResultInput(BookingSaveResultStatus.QUEUED)
        is Outcome.NotSaved -> BookingSaveResultInput(
            BookingSaveResultStatus.REFUSED,
            outcome.reason.text?.takeIf { outcome.reason.kind == BookingEditRouting.MessageKind.TEXT },
        )
        else -> null
    }

    /**
     * What the app says of [outcome] once the grid's page has closed, in the words the grid would have had ([Notice.words]
     * for a save); [about]: whose booking and which day. Null: it went through.
     */
    fun lateReason(outcome: Outcome, words: BookingSaveOutcomeText?, about: String): LateReason? = when (outcome) {
        Outcome.Saved, Outcome.PendingSync -> null
        Outcome.RulesUnavailable -> LateReason.NoRules(about)
        is Outcome.NotSaved -> when {
            words == null -> LateReason.NoRules(about)
            outcome.reason.kind == BookingEditRouting.MessageKind.NOT_SAVED || outcome.reason.kind == BookingEditRouting.MessageKind.TEXT -> LateReason.Words(words.message, about)
            else -> BookingEditRouting.Outcome.NotSaved(about, outcome.reason).lateReason(about)
        }
        is Outcome.Deleted -> outcome.outcome.lateReason(about)
    }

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
