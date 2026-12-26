package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.OvertimeRateChoice
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EditSlotFields
import us.projectplanner.android.rulebook.EditSlotSave
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome

/**
 * Edit booking's routing (no rulebook): changed hours go to `BookingEditor` as `next`, all four together, and each result shows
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

    private fun changed(fields: EditSlotFields) = EditSlotSave(fields, hoursChanged = true)

    /** The rulebook says nobody changed the hours: nothing is sent, whatever fields it gives back with that. */
    @Test fun hoursNobodyChangedSendNothing() {
        assertEquals(obj(), BookingEditRouting.next(fields(), EditSlotSave(fields(), hoursChanged = false)))
        assertEquals(
            obj(),
            BookingEditRouting.next(fields("FULL DAY", "07:00", "15:00", true), EditSlotSave(fields("FULL DAY", null, null), hoursChanged = false)),
        )
    }

    private fun four(slot: String?, start: String?, end: String?, breakRemoved: Boolean) =
        obj("timeSlot" to slot, "workStartTime" to start, "workEndTime" to end, "isBreakRemoved" to breakRemoved)

    /**
     * RULEBOOK §1: "the slot with its clock times and break … written together". Opened 10:00-14:00, a colleague saves
     * 12:00-18:00, the finish is moved to 15:00: with the finish alone the booking came to 12:00-15:00, hours nobody chose.
     */
    @Test fun aChangedTimeIsSentWithTheSlotTheOtherTimeAndTheBreak() {
        assertEquals(
            four("CUSTOM_HOURS", "10:00", "15:00", false),
            BookingEditRouting.next(fields(start = "10:00", end = "14:00"), changed(fields(start = "10:00", end = "15:00"))),
        )
    }

    /** The break alone moved: the rulebook gives the stored slot and times back with the new break, and they go together. */
    @Test fun aChangedBreakIsSentWithItsSlotAndTimes() {
        assertEquals(four("CUSTOM_HOURS", "07:30", "16:00", true), BookingEditRouting.next(fields(), changed(fields(breakRemoved = true))))
        assertEquals(
            four("FULL DAY", "07:00", "15:00", true),
            BookingEditRouting.next(fields("FULL DAY", "07:00", "15:00"), changed(fields("FULL DAY", "07:00", "15:00", true))),
        )
        // A named half never takes the break (`editSlotSave`): nothing differs, nothing is sent.
        assertEquals(obj(), BookingEditRouting.next(fields("AM", null, null), changed(fields("AM", null, null))))
    }

    @Test fun aNewSlotSendsAllFour() {
        assertEquals(
            four("FULL DAY", null, null, false),
            BookingEditRouting.next(fields(), changed(fields("FULL DAY", null, null))),
        )
        assertEquals(
            four("CUSTOM_HOURS", "07:30", "16:00", false),
            BookingEditRouting.next(fields("FULL DAY", null, null), changed(fields())),
        )
        // The rulebook's break for the new slot goes with it, the switch untouched or not.
        assertEquals(
            four("AM", null, null, false),
            BookingEditRouting.next(fields(breakRemoved = true), changed(fields("AM", null, null))),
        )
    }

    @Test fun aSaveThatMovesTheSlotOrTimesSaysSo() {
        assertTrue(BookingEditRouting.timesChanged(fields(), changed(fields(end = "18:00"))))
        assertTrue(BookingEditRouting.timesChanged(fields("FULL DAY", null, null), changed(fields("AM", null, null))))
        assertFalse("the break alone", BookingEditRouting.timesChanged(fields(), changed(fields(breakRemoved = true))))
        assertFalse("hours nobody changed", BookingEditRouting.timesChanged(fields(), EditSlotSave(fields("FULL DAY", null, null), hoursChanged = false)))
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
        assertEquals("the rulebook's own words", Outcome.Message(MessageKind.TEXT, "Not yours."), BookingEditRouting.saveOutcome(BookingEditResult.NotAllowed("Not yours.")))
        assertEquals("refused, and only the words had no answer: never \"Couldn't load the rules\"", Outcome.Message(MessageKind.NOT_ALLOWED), BookingEditRouting.saveOutcome(BookingEditResult.NotAllowed(null)))
        assertEquals(Outcome.Message(MessageKind.NOT_ALLOWED), BookingEditRouting.saveOutcome(BookingEditResult.AccountChanged))
        assertEquals(Outcome.Message(MessageKind.UNREADABLE), BookingEditRouting.saveOutcome(BookingEditResult.Unreadable))
        assertEquals(Outcome.Message(MessageKind.RULES_UNAVAILABLE), BookingEditRouting.saveOutcome(BookingEditResult.RulesUnavailable))
        assertEquals(Outcome.Message(MessageKind.NOT_SAVED), BookingEditRouting.saveOutcome(BookingEditResult.CallerError("x")))
    }

    @Test fun aRefusedLabourDeleteIsTheBookingNotDeletedAlert() {
        assertEquals(Outcome.Message(MessageKind.DELETED), BookingEditRouting.deleteOutcome(BookingEditResult.Confirmed, labour = true))
        assertEquals(Outcome.Message(MessageKind.DELETED), BookingEditRouting.deleteOutcome(BookingEditResult.DroppedLocal, labour = true))
        assertEquals(Outcome.Message(MessageKind.PENDING_SYNC), BookingEditRouting.deleteOutcome(BookingEditResult.Queued, labour = true))
        assertEquals(Outcome.NotDeleted("Denied"), BookingEditRouting.deleteOutcome(BookingEditResult.Failed("Denied", "permission-denied"), labour = true))
        assertEquals(Outcome.NotDeleted("Not yours."), BookingEditRouting.deleteOutcome(BookingEditResult.NotAllowed("Not yours."), labour = true))
        assertEquals(Outcome.NotDeleted(null), BookingEditRouting.deleteOutcome(BookingEditResult.NotAllowed(null), labour = true))
        assertEquals(Outcome.Message(MessageKind.NOT_ALLOWED), BookingEditRouting.deleteOutcome(BookingEditResult.NotAllowed(null), labour = false))
        assertEquals("no words: Android's own", Outcome.NotDeleted(null), BookingEditRouting.deleteOutcome(BookingEditResult.CallerError("x"), labour = true))
        assertEquals(Outcome.Message(MessageKind.RULES_UNAVAILABLE), BookingEditRouting.deleteOutcome(BookingEditResult.RulesUnavailable, labour = true))
        // A manager schedule delete is feedback only on iOS: a message, not the alert.
        assertEquals(Outcome.Message(MessageKind.TEXT, "Denied"), BookingEditRouting.deleteOutcome(BookingEditResult.Failed("Denied"), labour = false))
        assertEquals(Outcome.Message(MessageKind.TEXT, "Not yours."), BookingEditRouting.deleteOutcome(BookingEditResult.NotAllowed("Not yours."), labour = false))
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
        assertEquals(Outcome.Message(MessageKind.TEXT, "Not yours."), BookingEditRouting.deleteOutcome(BookingEditResult.NotAllowed("Not yours."), labour = true, reportsRefusal = false))
    }

    /**
     * The iPhone's 24 Dec version says why a refused edit was not saved, after whose booking and which day (iOS
     * `BookingNotSavedOnceUncovered.text`); a save that went through, or that the rulebook gave no answer for, is as before.
     */
    @Test fun aRefusedEditIsTheBookingNotSavedAlert() {
        val target = BookingEditTarget(
            booking = EditableBooking(BookingCollection.LABOUR, "b1", JsonObject(emptyMap())),
            access = BookingAccess(JsonObject(emptyMap()), null, emptyList()),
            dayKey = "2026-12-09", personName = "Sam Lee", initials = "SL", subtitle = "", place = "",
            policy = JsonObject(emptyMap()), organization = JsonObject(emptyMap()), canDelete = false, dayLabel = "Wed 9 Dec",
        )
        val about = "Sam Lee, Wed 9 Dec"
        assertEquals(
            Outcome.NotSaved(about, Outcome.Message(MessageKind.TEXT, "Missing or insufficient permissions.")),
            BookingEditRouting.editOutcome(BookingEditResult.Refused("Missing or insufficient permissions."), target),
        )
        assertEquals(Outcome.NotSaved(about, Outcome.Message(MessageKind.TEXT, "Not yours.")), BookingEditRouting.editOutcome(BookingEditResult.NotAllowed("Not yours."), target))
        assertEquals(Outcome.NotSaved("Sam Lee", Outcome.Message(MessageKind.TEXT, "Not yours.")), BookingEditRouting.editOutcome(BookingEditResult.NotAllowed("Not yours."), target.copy(dayLabel = "")))
        assertEquals(Outcome.Message(MessageKind.SAVED), BookingEditRouting.editOutcome(BookingEditResult.Confirmed, target))
        assertEquals(Outcome.Message(MessageKind.PENDING_SYNC), BookingEditRouting.editOutcome(BookingEditResult.Queued, target))
        assertEquals(Outcome.Silent, BookingEditRouting.editOutcome(BookingEditResult.NothingToSave, target))
        assertEquals(Outcome.Message(MessageKind.RULES_UNAVAILABLE), BookingEditRouting.editOutcome(BookingEditResult.RulesUnavailable, target))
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
