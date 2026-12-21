package us.projectplanner.android.ui.leave

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.LeaveChangeResult
import us.projectplanner.android.ui.feedback.FeedbackEvent

/**
 * Your own leave changes' display choices (web P57): which day tap opens the slot editor (iOS `dayCell`:
 * `.approvedHalf(b)` / `.pendingHalf(b)` → `halfDayBookingEditor = b`), that no row offers "Request cancellation" until
 * P272, and what an outcome shows and plays.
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

    /** A row offers "Request cancellation" only when `ownLeaveRowAction` says so (P272): Kotlin never decides who may ask. */
    @Test fun noRowOffersCancellationUnlessTheRulebookSays() {
        assertFalse(LeaveRow("H1", null, "21 Dec 2026", "AM", "approved", 0.5).canRequestCancellation)
        assertFalse(LeaveRow("H1", null, "21 Dec 2026", "AM", "approved", 0.5).canRemove)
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

    /** iOS `Feedback.play(result, success: .leaveRemoved)` after removing your own leave (1.133.0, P300). */
    @Test fun aRemovalPlaysAsTheIPhones() {
        assertEquals(FeedbackEvent.LEAVE_REMOVED, OwnLeaveChanges.removalFeedbackFor(LeaveChangeResult.Saved(pendingSync = false)))
        assertEquals(FeedbackEvent.SAVED_OFFLINE, OwnLeaveChanges.removalFeedbackFor(LeaveChangeResult.Saved(pendingSync = true)))
        assertEquals(FeedbackEvent.ACTION_REFUSED, OwnLeaveChanges.removalFeedbackFor(LeaveChangeResult.Failed("refused: permission-denied")))
        assertEquals(FeedbackEvent.ACTION_REFUSED, OwnLeaveChanges.removalFeedbackFor(LeaveChangeResult.OnlineOnly("Offline")))
    }
}
