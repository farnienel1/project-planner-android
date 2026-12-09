package us.projectplanner.android.ui.booking

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome

/**
 * A delete with the signed-timesheet warning (known issue #57), no rulebook: the sheets are read while the delete runs,
 * the warning is asked only after a delete that went ahead, and with one the outcome is iOS's "Booking deleted" alert.
 * The warning text stands for `bookingDeleteSignedTimesheetWarning`'s answer.
 */
class BookingDeleteWarningTest {
    private val warningText = "This day is on a signed timesheet."
    private val sheet = JsonObject(mapOf("startDayKey" to JsonPrimitive("2026-11-23"), "endDayKey" to JsonPrimitive("2026-11-29")))
    private fun labour(result: BookingEditResult) = BookingEditRouting.deleteOutcome(result, labour = true)

    @Test fun aDoneDeleteOnASignedTimesheetIsTheBookingDeletedAlert() = runTest {
        var asked: List<JsonObject>? = null
        val shown = BookingDeleteWarning.deleteOutcome(
            delete = { BookingEditResult.Confirmed },
            outcome = ::labour,
            sheets = { listOf(sheet) },
            warning = { asked = it; warningText },
        )
        assertEquals(Outcome.DeletedWithWarning(warningText), shown)
        assertEquals(listOf(sheet), asked)
    }

    @Test fun aQueuedOrDroppedDeleteWarnsToo() = runTest {
        for (result in listOf(BookingEditResult.Queued, BookingEditResult.PendingSync, BookingEditResult.DroppedLocal)) {
            assertEquals(
                Outcome.DeletedWithWarning(warningText),
                BookingDeleteWarning.deleteOutcome({ result }, ::labour, { listOf(sheet) }, { warningText }),
            )
        }
    }

    @Test fun noWarningKeepsTheOutcome() = runTest {
        assertEquals(Outcome.Message(MessageKind.DELETED), BookingDeleteWarning.deleteOutcome({ BookingEditResult.Confirmed }, ::labour, { listOf(sheet) }, { null }))
        // No sheets: the rulebook is not asked.
        var asked = false
        assertEquals(Outcome.Message(MessageKind.DELETED), BookingDeleteWarning.deleteOutcome({ BookingEditResult.Confirmed }, ::labour, { emptyList() }, { asked = true; warningText }))
        assertFalse(asked)
        // No answer for the sheets: the outcome as it is (iOS shows nothing either).
        assertEquals(Outcome.Message(MessageKind.PENDING_SYNC), BookingDeleteWarning.deleteOutcome({ BookingEditResult.Queued }, ::labour, { null }, { warningText }))
    }

    @Test fun aFailedSheetsReadNeverTouchesTheDelete() = runTest {
        var deleted = false
        var asked = false
        val shown = BookingDeleteWarning.deleteOutcome(
            delete = { deleted = true; BookingEditResult.Confirmed },
            outcome = ::labour,
            sheets = { throw IllegalStateException("read failed") },
            warning = { asked = true; warningText },
        )
        assertTrue(deleted)
        assertFalse(asked)
        assertEquals(Outcome.Message(MessageKind.DELETED), shown)
        // A failing rulebook call for the warning: the outcome as it is.
        assertEquals(
            Outcome.Message(MessageKind.PENDING_SYNC),
            BookingDeleteWarning.deleteOutcome({ BookingEditResult.Queued }, ::labour, { listOf(sheet) }, { throw IllegalStateException("no engine") }),
        )
    }

    @Test fun aDeleteThatDidNotHappenNeverWarns() = runTest {
        var asked = false
        val refused = BookingDeleteWarning.deleteOutcome(
            delete = { BookingEditResult.Refused("Only an admin may delete this booking.") },
            outcome = ::labour,
            sheets = { listOf(sheet) },
            warning = { asked = true; warningText },
        )
        assertEquals(Outcome.NotDeleted("Only an admin may delete this booking."), refused)
        assertEquals(
            Outcome.Message(MessageKind.RULES_UNAVAILABLE),
            BookingDeleteWarning.deleteOutcome({ BookingEditResult.RulesUnavailable }, ::labour, { listOf(sheet) }, { asked = true; warningText }),
        )
        assertFalse(asked)
    }

    @Test fun theSheetsAreReadWhileTheDeleteRuns() = runTest {
        val reading = CompletableDeferred<Unit>()
        val shown = BookingDeleteWarning.deleteOutcome(
            // The delete waits until the sheets' read has started: both run at once.
            delete = { reading.await(); BookingEditResult.Confirmed },
            outcome = ::labour,
            sheets = { reading.complete(Unit); listOf(sheet) },
            warning = { warningText },
        )
        assertEquals(Outcome.DeletedWithWarning(warningText), shown)
    }

    @Test fun onlyADeleteThatWentAheadWarns() {
        assertTrue(BookingDeleteWarning.warnsAfter(Outcome.Message(MessageKind.DELETED)))
        assertTrue(BookingDeleteWarning.warnsAfter(Outcome.Message(MessageKind.PENDING_SYNC)))
        assertFalse(BookingDeleteWarning.warnsAfter(Outcome.Message(MessageKind.TEXT, "Connect to the internet")))
        assertFalse(BookingDeleteWarning.warnsAfter(Outcome.NotDeleted(null)))
        assertFalse(BookingDeleteWarning.warnsAfter(Outcome.Silent))
    }
}
