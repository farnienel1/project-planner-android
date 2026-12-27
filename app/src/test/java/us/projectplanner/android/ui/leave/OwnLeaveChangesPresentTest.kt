package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.LeaveChangeResult
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.ui.feedback.FeedbackEvent

/**
 * Your own leave changes' display choices (web P57): which day tap opens the slot editor (iOS `dayCell`:
 * `.approvedHalf(b)` / `.pendingHalf(b)` → `halfDayBookingEditor = b`), and what an outcome shows and plays. What a row
 * offers is [OwnLeaveListsPresentTest]'s.
 */
class OwnLeaveChangesPresentTest {
    private fun cell(kind: String, recordId: String? = "H1", isWeekend: Boolean = false, bankHoliday: String? = null, isLocked: Boolean = false) =
        LeaveDayCell("2026-12-21", 21, kind, isToday = false, isWeekend = isWeekend, bankHoliday = bankHoliday, isLocked = isLocked, recordId = recordId, colours = LeaveDayColours("none", "selected"))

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

    /** 1.198.0 (P956, RULEBOOK §9): a half day whose part may not be changed answers as a day that is booked. */
    @Test fun aHalfDayThatMayNotBeChangedIsAlreadyBooked() {
        fun half(kind: String, id: String) = JsonObject(mapOf("kind" to JsonPrimitive(kind), "recordId" to JsonPrimitive(id), "isLocked" to JsonPrimitive(false)))
        val colours = LeaveDayColours("approvedHalf", "selected")
        val (fixed, open) = AnnualLeaveViewModel.dayCells(
            mapOf("2026-12-21" to half("approvedHalf", "H1"), "2026-12-22" to half("pendingHalf", "H2")), "2026-12-08",
            mapOf("2026-12-21" to colours, "2026-12-22" to colours), fixedSlotRecordIds = setOf("H1"),
        )
        assertEquals(DayTooltip.AlreadyBooked, AnnualLeaveViewModel.tap(fixed))
        assertNull(AnnualLeaveViewModel.editsTheSlot(fixed))
        assertNull(AnnualLeaveViewModel.tap(open))
        assertEquals("H2", AnnualLeaveViewModel.editsTheSlot(open))
    }

    @Test fun anOutcomesAlertCarriesTheRulebooksOrTheServersWords() {
        assertEquals(LeaveChangeMessage.Error("Too few days"), OwnLeaveChanges.errorFor(LeaveChangeResult.Refused("Too few days")))
        assertEquals(LeaveChangeMessage.Error("Connect to the internet to change this"), OwnLeaveChanges.errorFor(LeaveChangeResult.OnlineOnly("Connect to the internet to change this")))
        assertEquals(LeaveChangeMessage.Error("refused: permission-denied"), OwnLeaveChanges.errorFor(LeaveChangeResult.Failed("refused: permission-denied")))
        assertEquals(LeaveChangeMessage.Error(null), OwnLeaveChanges.errorFor(LeaveChangeResult.RulesUnavailable))
        assertEquals(LeaveChangeMessage.Error(null, R.string.leave_figures_loading), OwnLeaveChanges.errorFor(LeaveChangeResult.FiguresLoading))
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
