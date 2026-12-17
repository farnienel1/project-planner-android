package us.projectplanner.android.ui.leave

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LeaveChangeResult
import us.projectplanner.android.ui.feedback.FeedbackEvent

/**
 * Your own leave changes' display choices (web P57): which day tap opens the slot editor (iOS `dayCell`:
 * `.approvedHalf(b)` / `.pendingHalf(b)` → `halfDayBookingEditor = b`), which row offers "Request cancellation" (iOS
 * `leaveRowAction(for:)`), and what an outcome shows and plays.
 */
class OwnLeaveChangesPresentTest {
    private fun cell(kind: String, recordId: String? = "H1", isWeekend: Boolean = false, bankHoliday: String? = null, isLocked: Boolean = false) =
        LeaveDayCell("2026-12-21", 21, kind, isToday = false, isWeekend = isWeekend, bankHoliday = bankHoliday, isLocked = isLocked, recordId = recordId)

    @Test fun aHalfDayOpensItsRecordsEditor() {
        assertEquals("H1", AnnualLeaveViewModel.editsTheSlot(cell("approvedHalf")))
        assertEquals("H1", AnnualLeaveViewModel.editsTheSlot(cell("pendingHalf")))
        assertFalse(AnnualLeaveViewModel.picksTheDay(cell("pendingHalf")))
    }

    @Test fun nothingElseOpensTheEditor() {
        assertNull(AnnualLeaveViewModel.editsTheSlot(cell("none", recordId = null)))
        assertNull(AnnualLeaveViewModel.editsTheSlot(cell("approvedFull", isLocked = true)))
        assertNull(AnnualLeaveViewModel.editsTheSlot(cell("approvedHalf", recordId = null)))
        // A weekend or bank holiday says so first, as iOS.
        assertNull(AnnualLeaveViewModel.editsTheSlot(cell("approvedHalf", isWeekend = true)))
        assertNull(AnnualLeaveViewModel.editsTheSlot(cell("approvedHalf", bankHoliday = "Boxing Day")))
    }

    private fun row(status: String) = LeaveRow("H1", null, "21 Dec 2026", "AM", status, 0.5)

    @Test fun onlyApprovedLeaveOfAPersonWhoRequestsOffersCancellation() {
        assertTrue(AnnualLeaveViewModel.offersCancellation(row("approved"), selfBooks = false))
        assertFalse(AnnualLeaveViewModel.offersCancellation(row("approved"), selfBooks = true))
        assertFalse(AnnualLeaveViewModel.offersCancellation(row("cancellation"), selfBooks = false))
        assertFalse(AnnualLeaveViewModel.offersCancellation(row("pending"), selfBooks = false))
        assertFalse(AnnualLeaveViewModel.offersCancellation(row("rejected"), selfBooks = false))
    }

    @Test fun anOutcomesAlertCarriesTheRulebooksOrTheServersWords() {
        assertEquals(LeaveChangeMessage.Error("Too few days"), OwnLeaveChanges.errorFor(LeaveChangeResult.Refused("Too few days")))
        assertEquals(LeaveChangeMessage.Error("Connect to the internet to change this"), OwnLeaveChanges.errorFor(LeaveChangeResult.OnlineOnly("Connect to the internet to change this")))
        assertEquals(LeaveChangeMessage.Error("refused: permission-denied"), OwnLeaveChanges.errorFor(LeaveChangeResult.Failed("refused: permission-denied")))
        assertEquals(LeaveChangeMessage.Error(null), OwnLeaveChanges.errorFor(LeaveChangeResult.RulesUnavailable))
    }

    @Test fun anOutcomePlaysAsTheIPhones() {
        assertEquals(FeedbackEvent.LEAVE_EDITED, OwnLeaveChanges.feedbackFor(LeaveChangeResult.Saved(pendingSync = false)))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, OwnLeaveChanges.feedbackFor(LeaveChangeResult.Saved(pendingSync = true)))
        assertNull(OwnLeaveChanges.feedbackFor(LeaveChangeResult.NothingToChange))
        assertEquals(FeedbackEvent.ACTION_REFUSED, OwnLeaveChanges.feedbackFor(LeaveChangeResult.Refused("No")))
        assertEquals(FeedbackEvent.ACTION_REFUSED, OwnLeaveChanges.feedbackFor(LeaveChangeResult.OnlineOnly("Offline")))
        assertEquals(FeedbackEvent.ACTION_REFUSED, OwnLeaveChanges.feedbackFor(LeaveChangeResult.RulesUnavailable))
    }
}
