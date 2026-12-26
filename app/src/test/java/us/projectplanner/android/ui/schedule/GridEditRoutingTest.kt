package us.projectplanner.android.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingSaveResultInput
import us.projectplanner.android.rulebook.BookingSaveResultStatus
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome

/** The job grid's tile routing and its alerts (iOS `handleSchedulingCellTap`, `ScheduleBookingSaveAlert.forEdit`). */
class GridEditRoutingTest {
    private val a = GridEditRouting.key(BookingCollection.LABOUR, "a")
    private val b = GridEditRouting.key(BookingCollection.MANAGER_SCHEDULE, "a")

    @Test fun keysKeepCollectionsApart() {
        assertEquals("bookings/a", a)
        assertTrue(a != b)
    }

    @Test fun anEmptyTileDoesNothing() {
        assertEquals(GridEditRouting.Tap.Nothing, GridEditRouting.tap(emptyList(), emptySet()))
        assertFalse(GridEditRouting.opens(emptyList(), emptySet()))
    }

    @Test fun oneBookingOpensOnlyWhenTheRulebookLetsYouEditIt() {
        assertEquals(GridEditRouting.Tap.Open(a), GridEditRouting.tap(listOf(a), setOf(a)))
        assertEquals(GridEditRouting.Tap.Nothing, GridEditRouting.tap(listOf(a), emptySet()))
        assertFalse(GridEditRouting.opens(listOf(a), emptySet()))
    }

    @Test fun severalBookingsAlwaysOpenTheChooser() {
        assertEquals(GridEditRouting.Tap.Choose(listOf(a, b)), GridEditRouting.tap(listOf(a, b), emptySet()))
        assertTrue(GridEditRouting.opens(listOf(a, b), setOf(b)))
    }

    @Test fun aSaveIsSavedPendingOrNotSaved() {
        assertEquals(GridEditRouting.Outcome.Saved, GridEditRouting.saveOutcome(BookingEditResult.Confirmed))
        // iOS `forEdit`: nothing to save still says "Booking saved".
        assertEquals(GridEditRouting.Outcome.Saved, GridEditRouting.saveOutcome(BookingEditResult.NothingToSave))
        assertEquals(GridEditRouting.Outcome.PendingSync, GridEditRouting.saveOutcome(BookingEditResult.PendingSync))
        assertEquals(GridEditRouting.Outcome.PendingSync, GridEditRouting.saveOutcome(BookingEditResult.Queued))
        assertEquals(
            GridEditRouting.Outcome.NotSaved(Outcome.Message(MessageKind.TEXT, "Missing or insufficient permissions.")),
            GridEditRouting.saveOutcome(BookingEditResult.Failed("Missing or insufficient permissions.", "permission-denied")),
        )
        assertEquals(
            GridEditRouting.Outcome.NotSaved(Outcome.Message(MessageKind.RULES_UNAVAILABLE)),
            GridEditRouting.saveOutcome(BookingEditResult.RulesUnavailable),
        )
        assertEquals(
            GridEditRouting.Outcome.NotSaved(Outcome.Message(MessageKind.TEXT, "Connect to the internet to change this")),
            GridEditRouting.saveOutcome(BookingEditResult.OnlineOnly("Connect to the internet to change this")),
        )
    }

    /** What each save's alert asks `bookingSaveOutcome` (1.125.0, `edit: true`): the rulebook words it from these. */
    @Test fun aSavesOutcomeIsAskedOfTheRulebookAsSavedQueuedOrRefused() {
        assertEquals(BookingSaveResultInput(BookingSaveResultStatus.SAVED), GridEditRouting.saveResult(GridEditRouting.Outcome.Saved))
        assertEquals(BookingSaveResultInput(BookingSaveResultStatus.QUEUED), GridEditRouting.saveResult(GridEditRouting.Outcome.PendingSync))
        assertEquals(
            BookingSaveResultInput(BookingSaveResultStatus.REFUSED, "Missing or insufficient permissions."),
            GridEditRouting.saveResult(GridEditRouting.Outcome.NotSaved(Outcome.Message(MessageKind.TEXT, "Missing or insufficient permissions."))),
        )
        // A refusal with no words of its own: the rulebook's `BOOKING_NOT_SAVED_MESSAGE`.
        assertEquals(
            BookingSaveResultInput(BookingSaveResultStatus.REFUSED),
            GridEditRouting.saveResult(GridEditRouting.Outcome.NotSaved(Outcome.Message(MessageKind.NOT_SAVED))),
        )
        assertEquals(null, GridEditRouting.saveResult(GridEditRouting.Outcome.RulesUnavailable))
        assertEquals(null, GridEditRouting.saveResult(GridEditRouting.Outcome.Deleted(Outcome.Message(MessageKind.DELETED))))
    }

    /** Only labour's refusal is the alert; a firm's refusal is no alert (iOS keeps its sheet open, `SubcontractorBookingEditSheet.swift:150–166`). */
    @Test fun aRefusedLabourDeleteIsTheBookingNotDeletedAlertAndAFirmsIsNot() {
        assertEquals(
            GridEditRouting.Outcome.Deleted(Outcome.Message(MessageKind.TEXT, "Connect to the internet to change this")),
            GridEditRouting.deleteOutcome(BookingEditResult.OnlineOnly("Connect to the internet to change this"), BookingCollection.SUBCONTRACTOR),
        )
        assertEquals(
            GridEditRouting.Outcome.Deleted(Outcome.NotDeleted("Not yours.")),
            GridEditRouting.deleteOutcome(BookingEditResult.NotAllowed("Not yours."), BookingCollection.LABOUR),
        )
    }

    @Test fun aManagerDeleteRefusalIsAMessage() {
        assertEquals(
            GridEditRouting.Outcome.Deleted(Outcome.Message(MessageKind.TEXT, "Not yours.")),
            GridEditRouting.deleteOutcome(BookingEditResult.NotAllowed("Not yours."), BookingCollection.MANAGER_SCHEDULE),
        )
        assertEquals(
            GridEditRouting.Outcome.Deleted(Outcome.Message(MessageKind.DELETED)),
            GridEditRouting.deleteOutcome(BookingEditResult.Confirmed, BookingCollection.MANAGER_SCHEDULE),
        )
    }

    /** The grid header uses My Schedule's initials (iOS `PlannerUIInitials`): one word gives its first two letters. */
    @Test fun theHeaderInitialsAreIOSs() {
        assertEquals("OO", MyScheduleEditing.initials("Ollie op"))
        assertEquals("AC", MyScheduleEditing.initials("Acme"))
        assertEquals("?", MyScheduleEditing.initials(""))
    }

    @Test fun bookPeopleIsOffWithoutTheRulebooksYes() {
        // RULEBOOK §37 (1.125.0 P198): no answer keeps "Book people" off for everyone, admins included.
        assertTrue(GridEditRouting.mayBookPeople(true))
        assertFalse(GridEditRouting.mayBookPeople(false))
        assertFalse(GridEditRouting.mayBookPeople(null))
    }

    @Test fun thePageSaysSoWhenTheRulebookHadNoAnswerAboutBooking() {
        assertTrue(GridEditRouting.bookingUnanswered(viewerLoading = false, people = null, sub = null))
        assertTrue(GridEditRouting.bookingUnanswered(viewerLoading = false, people = true, sub = null))
        // A no is an answer, and a viewer still loading is not a failure.
        assertFalse(GridEditRouting.bookingUnanswered(viewerLoading = false, people = false, sub = false))
        assertFalse(GridEditRouting.bookingUnanswered(viewerLoading = true, people = null, sub = null))
    }
}
