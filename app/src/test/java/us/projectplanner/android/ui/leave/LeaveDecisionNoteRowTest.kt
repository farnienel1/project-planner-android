package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Parity A61: My leave's decision note (the rulebook's `leaveDecisionNoteText` answer, "Manager note: …", passed in) on a
 * record row, for any status, as iOS since 1.133.0 (P159): Kotlin adds no status check.
 */
class LeaveDecisionNoteRowTest {
    private fun record(status: String, cancellation: Boolean = false) = JsonObject(buildMap {
        put("id", JsonPrimitive("h1"))
        put("startDayKey", JsonPrimitive("2026-12-11"))
        put("endDayKey", JsonPrimitive("2026-12-15"))
        put("timeSlot", JsonPrimitive("FULL DAY"))
        put("status", JsonPrimitive(status))
        if (cancellation) put("cancellationRequested", JsonPrimitive(true))
    })

    @Test fun aDecidedRecordShowsItsNote() {
        assertEquals("Too many off that week", AnnualLeaveViewModel.row(record("rejected"), null, 3.0, "Too many off that week").note)
        assertEquals("Enjoy it", AnnualLeaveViewModel.row(record("approved"), null, 3.0, "Enjoy it").note)
        // Approved with a cancellation asked for is still approved on iOS: the note stays.
        val cancelling = AnnualLeaveViewModel.row(record("approved", cancellation = true), null, 3.0, "Enjoy it")
        assertEquals("cancellation", cancelling.status)
        assertEquals("Enjoy it", cancelling.note)
    }

    @Test fun aWaitingRequestShowsTheRulebooksNoteAndNoNoteShowsNone() {
        assertEquals("Left from before", AnnualLeaveViewModel.row(record("pending"), null, 3.0, "Left from before").note)
        assertEquals(null, AnnualLeaveViewModel.row(record("approved"), null, 3.0, null).note)
        assertEquals(null, AnnualLeaveViewModel.row(record("approved"), null, 3.0).note)
    }
}
