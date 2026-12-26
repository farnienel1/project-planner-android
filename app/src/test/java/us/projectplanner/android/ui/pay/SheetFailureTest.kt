package us.projectplanner.android.ui.pay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.PayInputFailed
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.data.SheetNoSignal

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

    /** Known issue #793. Fails without the fix: "Loading bookings…" for ever and nothing to tap. */
    @Test fun withNoSignalThereIsARetryAndNeverLoadingForEver() {
        fun offline(what: SheetNoSignal, labour: SheetLabour = SheetLabour.Waiting("Words", failed = false), signed: Boolean = false) =
            sheetFailure(sheet(labour, signed).copy(noSignal = what))
        assertEquals("the iPhone's words: you may be offline", SheetFailure.BookingCheck, offline(SheetNoSignal.BOOKINGS))
        assertEquals(SheetFailure.BookingCheck, offline(SheetNoSignal.BOOKINGS, signed = true))
        assertEquals("the bookings are here, the pay is not: never its loading words", SheetFailure.Pay(PayInputFailed.PROFILE), offline(SheetNoSignal.PAY_DETAILS))
        assertEquals("only the pay history is not here: its own words", SheetFailure.Pay(PayInputFailed.HISTORY), offline(SheetNoSignal.PAY_HISTORY))
        val shown = SheetLabour.Ready(
            emptyList(), SheetLabourTotals("£255.00", null, "£255.00", extrasLabel = "Extras", priceWork = "£0.00", expenses = "£0.00"), emptyList(), mustSignAgain = false,
        )
        assertEquals("over the last bookings the phone has", SheetFailure.BookingCheck, offline(SheetNoSignal.BOOKINGS, shown.copy(held = SheetLabour.Waiting("Words", failed = false))))
        assertNull("nothing is waited for", offline(SheetNoSignal.BOOKINGS, shown))
    }

    /** What stands where they sign and under a grey "Generate Timesheet": the failure in the place of the words it is behind, never of others. */
    @Test fun theFailureStandsInThePlaceOfTheWordsItIsBehind() {
        val signed = sheet(SheetLabour.Waiting("Loading bookings…", failed = false), signed = true)
        assertNull("still loading", failureBehind(signed, "Loading bookings…"))
        val offline = signed.copy(noSignal = SheetNoSignal.BOOKINGS)
        assertEquals(SheetFailure.BookingCheck, failureBehind(offline, "Loading bookings…"))
        assertNull("other words stay", failureBehind(offline, "This revision is still being prepared."))
        assertNull("the lines could not be worked out", failureBehind(sheet(SheetLabour.Failed("Not worked out")), "Not worked out"))
        val pay = sheet(SheetLabour.Waiting("Loading pay…", failed = false, payFailed = PayInputFailed.PROFILE), signed = true)
        assertEquals(SheetFailure.Pay(PayInputFailed.PROFILE), failureBehind(pay, "Loading pay…"))
    }

    /** The rulebook has its own words for this one (`PAY_NOT_READ_MESSAGE`, 1.189.0): never "loading", nor the words of a refusal. */
    @Test fun payHereThatCouldNotBeReadIsSaidInTheRulebooksWords() {
        for (signed in listOf(false, true)) assertEquals(SheetFailure.Said("Words"), waiting(failed = false, pay = PayInputFailed.NOT_READ, signed = signed))
        assertEquals(SheetFailure.Pay(PayInputFailed.PROFILE), waiting(failed = false, pay = PayInputFailed.PROFILE))
    }

    @Test fun aSignedSheetsBookingCheckComesFirstThenThePayThenTheBookings() {
        assertEquals(SheetFailure.BookingCheck, waiting(failed = true, pay = PayInputFailed.HISTORY, signed = true))
        assertEquals(SheetFailure.Pay(PayInputFailed.HISTORY), waiting(failed = true, pay = PayInputFailed.HISTORY))
        assertEquals(SheetFailure.Pay(PayInputFailed.PROFILE), waiting(failed = false, pay = PayInputFailed.PROFILE, signed = true))
        assertEquals("the rulebook's own words", SheetFailure.Said("Words"), waiting(failed = true))
    }
}
