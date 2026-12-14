package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.BookingEditResult
import us.projectplanner.android.data.OvertimeRateChoice
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome

/**
 * Edit booking's routing (no rulebook): only the changed fields go to `BookingEditor` as `next`, and each result shows
 * the message the owner's suggested Q23 gives it. The slot words, kinds and times here stand for the rulebook's answers;
 * nothing is worked out in the test.
 */
class BookingEditRoutingTest {
    private fun stored(
        kind: String = BookingEditRouting.CUSTOM,
        slot: String? = "CUSTOM_HOURS",
        start: String? = "07:30",
        end: String? = "16:00",
        breakRemoved: Boolean = false,
        rate: Double? = null,
    ) = BookingEditRouting.Stored(kind, slot, start, end, breakRemoved, rate)

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            null -> JsonNull
            is String -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            else -> error("unsupported")
        }
    })

    private fun opened(slot: String = BookingEditRouting.CUSTOM, start: String = "07:30", end: String = "16:00", breakRemoved: Boolean = false) =
        BookingEditRouting.Opened(slot, start, end, breakRemoved)

    private val custom = BookingEditRouting.CUSTOM
    private val fullDay = BookingEditRouting.FULL_DAY

    // MARK: - Custom hours

    @Test fun anUnchangedCustomBookingSendsNothing() {
        assertEquals(obj(), BookingEditRouting.next(stored(), opened(), custom, "07:30", "16:00", false, "CUSTOM_HOURS"))
    }

    @Test fun onlyTheChangedTimeIsSent() {
        assertEquals(
            obj("workEndTime" to "18:00"),
            BookingEditRouting.next(stored(), opened(), custom, "07:30", "18:00", false, "CUSTOM_HOURS"),
        )
    }

    @Test fun theBreakSwitchSendsIsBreakRemovedOnlyWhenItMoved() {
        // ON = deducted; Save writes isBreakRemoved = !on.
        assertEquals(
            obj("isBreakRemoved" to true),
            BookingEditRouting.next(stored(), opened(), custom, "07:30", "16:00", true, "CUSTOM_HOURS"),
        )
        assertEquals(
            obj(),
            BookingEditRouting.next(stored(breakRemoved = true), opened(breakRemoved = true), custom, "07:30", "16:00", true, "CUSTOM_HOURS"),
        )
    }

    /**
     * Reviewer's case (RULEBOOK §1 "never re-save what you didn't change"): a stored 09:10–17:20 opens on the wheels'
     * 08:00–16:30 (iOS `clampToQuarterHour`); toggling only the break sends only the break.
     */
    @Test fun untouchedWheelsNeverReSaveTheTimes() {
        val offQuarter = stored(start = "09:10", end = "17:20")
        assertEquals(
            obj("isBreakRemoved" to true),
            BookingEditRouting.next(offQuarter, opened(start = "08:00", end = "16:30"), custom, "08:00", "16:30", true, "CUSTOM_HOURS"),
        )
        // Moved: the whole slot group as the wheels show it.
        assertEquals(
            obj("workStartTime" to "08:00", "workEndTime" to "17:00"),
            BookingEditRouting.next(offQuarter, opened(start = "08:00", end = "16:30"), custom, "08:00", "17:00", false, "CUSTOM_HOURS"),
        )
    }

    @Test fun aSlotTheRulebookDoesNotOfferOpensAsCustomAndKeepsItsSlotUntouched() {
        // A stored Evening (no chip) opens as Custom on its own times; untouched, its slot and times stay.
        val evening = stored(kind = "EVENING", slot = "Evening", start = "17:00", end = "21:00")
        val open = opened(start = "17:00", end = "21:00")
        assertEquals(obj(), BookingEditRouting.next(evening, open, custom, "17:00", "21:00", false, "CUSTOM_HOURS"))
        assertEquals(obj("isBreakRemoved" to true), BookingEditRouting.next(evening, open, custom, "17:00", "21:00", true, "CUSTOM_HOURS"))
        assertEquals(
            obj("timeSlot" to "CUSTOM_HOURS", "workEndTime" to "22:00"),
            BookingEditRouting.next(evening, open, custom, "17:00", "22:00", false, "CUSTOM_HOURS"),
        )
    }

    @Test fun aFullDayMovedToCustomWritesTheCustomWordAndTimes() {
        val stored = stored(kind = fullDay, slot = "FULL DAY", start = null, end = null)
        assertEquals(
            obj("timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "16:00"),
            BookingEditRouting.next(stored, opened(slot = fullDay), custom, "07:30", "16:00", false, "CUSTOM_HOURS"),
        )
    }

    // MARK: - Named slots

    @Test fun choosingFullDayClearsTheClockTimes() {
        assertEquals(
            obj("timeSlot" to "FULL DAY", "workStartTime" to null, "workEndTime" to null),
            BookingEditRouting.next(stored(), opened(), fullDay, "07:30", "16:00", false, "FULL DAY"),
        )
        // A manager schedule booking's own word for the slot.
        assertEquals(
            obj("timeSlot" to "FULL_DAY", "workStartTime" to null, "workEndTime" to null),
            BookingEditRouting.next(stored(), opened(), fullDay, "07:30", "16:00", false, "FULL_DAY"),
        )
    }

    @Test fun theSlotItOpenedOnSavedAgainSendsOnlyTheBreak() {
        val stored = stored(kind = fullDay, slot = "FULL DAY", start = "07:30", end = "16:00")
        assertEquals(obj(), BookingEditRouting.next(stored, opened(slot = fullDay), fullDay, "07:30", "16:00", false, "FULL DAY"))
        assertEquals(obj("isBreakRemoved" to true), BookingEditRouting.next(stored, opened(slot = fullDay), fullDay, "07:30", "16:00", true, "FULL DAY"))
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
