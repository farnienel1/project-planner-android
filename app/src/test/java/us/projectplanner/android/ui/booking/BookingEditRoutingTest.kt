package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.OvertimeRateChoice
import us.projectplanner.android.rulebook.EditSlotFields
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome

/**
 * Edit booking's routing (no rulebook): only the changed fields go to `BookingEditor` as `next`, and each result shows
 * the message the owner's suggested Q23 gives it. The slot words and times here stand for the rulebook's answers (`editSlotSave`);
 * nothing is worked out in the test.
 */
class BookingEditRoutingTest {
    private fun fields(slot: String? = "CUSTOM_HOURS", start: String? = "07:30", end: String? = "16:00", breakRemoved: Boolean = false) =
        EditSlotFields(slot, start, end, breakRemoved)

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            null -> JsonNull
            is String -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            else -> error("unsupported")
        }
    })

    // MARK: - What changed (RULEBOOK §1 "never re-save what you didn't change")

    /** Nothing touched: nothing is sent, whatever the rulebook would store for what is on screen. */
    @Test fun nothingTouchedSendsNothing() {
        assertEquals(obj(), BookingEditRouting.next(fields(), fields(), slotOrTimesChanged = false, breakChanged = false))
        assertEquals(
            obj(),
            BookingEditRouting.next(fields("FULL DAY", "07:00", "15:00", true), fields("FULL DAY", null, null), slotOrTimesChanged = false, breakChanged = false),
        )
    }

    @Test fun onlyTheChangedTimeIsSent() {
        assertEquals(obj("workEndTime" to "18:00"), BookingEditRouting.next(fields(), fields(end = "18:00"), slotOrTimesChanged = true, breakChanged = false))
    }

    /** The break alone moved: the break alone is sent; the slot and its times stay as stored (known issue #490). */
    @Test fun onlyTheBreakIsSentWhenOnlyTheBreakMoved() {
        assertEquals(
            obj("isBreakRemoved" to true),
            BookingEditRouting.next(fields(), fields(breakRemoved = true), slotOrTimesChanged = false, breakChanged = true),
        )
        assertEquals(
            obj("isBreakRemoved" to true),
            BookingEditRouting.next(fields("FULL DAY", "07:00", "15:00"), fields("FULL DAY", null, null, true), slotOrTimesChanged = false, breakChanged = true),
        )
        assertEquals(
            obj("isBreakRemoved" to true),
            BookingEditRouting.next(
                fields("Evening", "18:00", "22:00"), fields("CUSTOM_HOURS", "18:00", "22:00", true), slotOrTimesChanged = false, breakChanged = true,
            ),
        )
        // A named half never takes the break (`editSlotSave`): nothing differs, nothing is sent.
        assertEquals(obj(), BookingEditRouting.next(fields("AM", null, null), fields("AM", null, null), slotOrTimesChanged = false, breakChanged = true))
    }

    @Test fun aNewSlotSendsEveryFieldThatDiffers() {
        assertEquals(
            obj("timeSlot" to "FULL DAY", "workStartTime" to null, "workEndTime" to null),
            BookingEditRouting.next(fields(), fields("FULL DAY", null, null), slotOrTimesChanged = true, breakChanged = false),
        )
        assertEquals(
            obj("timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00"),
            BookingEditRouting.next(fields("FULL DAY", null, null), fields(), slotOrTimesChanged = true, breakChanged = false),
        )
        // The rulebook's break for the new slot goes with it, the switch untouched or not.
        assertEquals(
            obj("timeSlot" to "AM", "workStartTime" to null, "workEndTime" to null, "isBreakRemoved" to false),
            BookingEditRouting.next(fields(breakRemoved = true), fields("AM", null, null), slotOrTimesChanged = true, breakChanged = false),
        )
    }

    @Test fun aSaveThatMovesTheSlotOrTimesSaysSo() {
        assertTrue(BookingEditRouting.timesChanged(obj("workEndTime" to "18:00")))
        assertTrue(BookingEditRouting.timesChanged(obj("timeSlot" to "AM")))
        assertFalse(BookingEditRouting.timesChanged(obj("isBreakRemoved" to true)))
    }

    // MARK: - Rate

    @Test fun theRateFollowsOvertimeMultiplierMoveFields() {
        assertNull(BookingEditRouting.rateToSave(obj()))
        assertEquals(OvertimeRateChoice(null), BookingEditRouting.rateToSave(obj("otMultiplierOverride" to null)))
        assertEquals(OvertimeRateChoice(2.0), BookingEditRouting.rateToSave(obj("otMultiplierOverride" to 2.0)))
        assertNull(BookingEditRouting.rateToSave(obj("otMultiplierOverride" to "2")))
    }

    // MARK: - Outcomes (owner question Q23)

    @Test fun aSavesMessage() {
        assertEquals(Outcome.Message(MessageKind.SAVED), BookingEditRouting.saveOutcome(BookingEditResult.Confirmed))
        assertEquals(Outcome.Message(MessageKind.PENDING_SYNC), BookingEditRouting.saveOutcome(BookingEditResult.PendingSync))
        assertEquals(Outcome.Message(MessageKind.PENDING_SYNC), BookingEditRouting.saveOutcome(BookingEditResult.Queued))
        assertEquals(Outcome.Silent, BookingEditRouting.saveOutcome(BookingEditResult.NothingToSave))
        assertEquals(Outcome.Message(MessageKind.TEXT, "Refused."), BookingEditRouting.saveOutcome(BookingEditResult.Refused("Refused.")))
        assertEquals(Outcome.Message(MessageKind.TEXT, "Offline."), BookingEditRouting.saveOutcome(BookingEditResult.OnlineOnly("Offline.")))
        assertEquals(Outcome.Message(MessageKind.TEXT, "Later."), BookingEditRouting.saveOutcome(BookingEditResult.WaitsForUpdate("Later.")))
        assertEquals(Outcome.Message(MessageKind.TEXT, "Bad rate."), BookingEditRouting.saveOutcome(BookingEditResult.Invalid("Bad rate.")))
        assertEquals(Outcome.Message(MessageKind.TEXT, "Denied"), BookingEditRouting.saveOutcome(BookingEditResult.Failed("Denied", "permission-denied")))
        assertEquals(Outcome.Message(MessageKind.NOT_SAVED), BookingEditRouting.saveOutcome(BookingEditResult.Failed("")))
        assertEquals(Outcome.Message(MessageKind.NOT_ALLOWED), BookingEditRouting.saveOutcome(BookingEditResult.NotAllowed))
        assertEquals(Outcome.Message(MessageKind.UNREADABLE), BookingEditRouting.saveOutcome(BookingEditResult.Unreadable))
        assertEquals(Outcome.Message(MessageKind.RULES_UNAVAILABLE), BookingEditRouting.saveOutcome(BookingEditResult.RulesUnavailable))
        assertEquals(Outcome.Message(MessageKind.NOT_SAVED), BookingEditRouting.saveOutcome(BookingEditResult.CallerError("x")))
    }

    @Test fun aRefusedLabourDeleteIsTheBookingNotDeletedAlert() {
        assertEquals(Outcome.Message(MessageKind.DELETED), BookingEditRouting.deleteOutcome(BookingEditResult.Confirmed, labour = true))
        assertEquals(Outcome.Message(MessageKind.DELETED), BookingEditRouting.deleteOutcome(BookingEditResult.DroppedLocal, labour = true))
        assertEquals(Outcome.Message(MessageKind.PENDING_SYNC), BookingEditRouting.deleteOutcome(BookingEditResult.Queued, labour = true))
        assertEquals(Outcome.NotDeleted("Denied"), BookingEditRouting.deleteOutcome(BookingEditResult.Failed("Denied", "permission-denied"), labour = true))
        assertEquals(Outcome.NotDeleted(null), BookingEditRouting.deleteOutcome(BookingEditResult.NotAllowed, labour = true))
        assertEquals(Outcome.Message(MessageKind.RULES_UNAVAILABLE), BookingEditRouting.deleteOutcome(BookingEditResult.RulesUnavailable, labour = true))
        // A manager schedule delete is feedback only on iOS: a message, not the alert.
        assertEquals(Outcome.Message(MessageKind.TEXT, "Denied"), BookingEditRouting.deleteOutcome(BookingEditResult.Failed("Denied"), labour = false))
        assertEquals(Outcome.Message(MessageKind.NOT_ALLOWED), BookingEditRouting.deleteOutcome(BookingEditResult.NotAllowed, labour = false))
    }

    /**
     * Owner decision 14 Dec (Q22, Q23): My Schedule's row trash is iOS's `deleteBooking` (`MyScheduleView.swift:1928`),
     * not `deleteBookingReportingRefusal`: a refused labour delete there is its sound only, no "Booking not deleted".
     */
    @Test fun aRefusedRowTrashDeleteIsNoAlert() {
        assertEquals(
            Outcome.Message(MessageKind.TEXT, "Denied"),
            BookingEditRouting.deleteOutcome(BookingEditResult.Failed("Denied", "permission-denied"), labour = true, reportsRefusal = false),
        )
        assertEquals(Outcome.Message(MessageKind.NOT_ALLOWED), BookingEditRouting.deleteOutcome(BookingEditResult.NotAllowed, labour = true, reportsRefusal = false))
    }

    /** Owner decision 14 Dec (Q23): only "Couldn't load the rules — try again" is still shown; the rest is iOS's sound only. */
    @Test fun onlyTheRulesMessageIsShown() {
        MessageKind.entries.forEach { kind ->
            assertEquals("$kind", kind == MessageKind.RULES_UNAVAILABLE, BookingEditRouting.shows(Outcome.Message(kind)))
        }
    }

    @Test fun theSignedTimesheetWarningTurnsADeleteIntoTheBookingDeletedAlert() {
        val deleted = BookingEditRouting.deleteOutcome(BookingEditResult.Confirmed, labour = true)
        assertEquals(Outcome.DeletedWithWarning("Signed."), BookingEditRouting.withDeleteWarning(deleted, "Signed."))
        assertEquals(deleted, BookingEditRouting.withDeleteWarning(deleted, null))
        val refused = Outcome.NotDeleted(null)
        assertEquals(refused, BookingEditRouting.withDeleteWarning(refused, "Signed."))
    }
}
