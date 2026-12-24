package us.projectplanner.android.ui.pay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.PayInputFailed
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour

/** Which words stand over a timesheet's Retry, in the iPhone's order (`MyTimesheetView`'s two `PayInputsFailureBanner`s). */
class SheetFailureTest {
    private fun sheet(labour: SheetLabour?, signed: Boolean = false) = SheetDetail(
        documentId = "timesheet_sam_1", personName = "Sam Self", startDayKey = "2026-12-01", endDayKey = "2026-12-15", revisionLabel = "",
        exists = true, bucket = "unsigned", operativeSigned = signed, operativeSignedBy = "", operativeSignedDayKey = null,
        managerSigned = false, managerSignedBy = "", managerSignedDayKey = null, payVisible = true, priceWork = emptyList(),
        expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null, labour = labour,
    )

    private fun waiting(failed: Boolean, pay: PayInputFailed? = null, signed: Boolean = false) = sheetFailure(sheet(SheetLabour.Waiting("Words", failed, pay), signed))

    @Test fun nothingFailedHasNoRetry() {
        assertNull(waiting(failed = false))
        assertNull("signed, and still loading", waiting(failed = false, signed = true))
        assertNull(sheetFailure(sheet(labour = null)))
    }

    @Test fun aSignedSheetsBookingCheckComesFirstThenThePayThenTheBookings() {
        assertEquals(SheetFailure.BookingCheck, waiting(failed = true, pay = PayInputFailed.HISTORY, signed = true))
        assertEquals(SheetFailure.Pay(PayInputFailed.HISTORY), waiting(failed = true, pay = PayInputFailed.HISTORY))
        assertEquals(SheetFailure.Pay(PayInputFailed.PROFILE), waiting(failed = false, pay = PayInputFailed.PROFILE, signed = true))
        assertEquals("the rulebook's own words", SheetFailure.Said("Words"), waiting(failed = true))
    }
}
