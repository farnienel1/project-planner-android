package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.LeaveRequestResult
import us.projectplanner.android.data.offline.BookingPendingSync
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation

/**
 * Book time off's display choices in [AnnualLeaveViewModel]: what a day tap does (iOS `dayCell`, with
 * `AnnualLeaveCalendarRules.blockReason` first), what stays picked after a save (iOS `clearSelection()`), and which leave
 * rows say "Pending sync" (iOS `PendingSyncIndicator(leave:)`).
 */
class BookTimeOffPresentTest {
    private fun cell(
        kind: String = "none",
        isWeekend: Boolean = false,
        bankHoliday: String? = null,
        isLocked: Boolean = false,
    ) = LeaveDayCell(dayKey = "2026-12-26", day = 26, kind = kind, isToday = false, isWeekend = isWeekend, bankHoliday = bankHoliday, isLocked = isLocked, colours = LeaveDayColours("none", "selected"))

    @Test fun aBankHolidayOnAWeekendShowsItsNameAsTheIPhoneDoes() {
        assertEquals(DayTooltip.BankHoliday("Boxing Day"), AnnualLeaveViewModel.tap(cell(isWeekend = true, bankHoliday = "Boxing Day")))
        assertFalse(AnnualLeaveViewModel.picksTheDay(cell(isWeekend = true, bankHoliday = "Boxing Day")))
    }

    @Test fun aWeekendSaysItCannotBeBooked() {
        assertEquals(DayTooltip.Weekend, AnnualLeaveViewModel.tap(cell(isWeekend = true)))
        assertFalse(AnnualLeaveViewModel.picksTheDay(cell(isWeekend = true)))
    }

    @Test fun aFullDayOfLeaveIsAlreadyBooked() {
        assertEquals(DayTooltip.AlreadyBooked, AnnualLeaveViewModel.tap(cell(kind = "approvedFull", isLocked = true)))
        assertEquals(DayTooltip.AlreadyBooked, AnnualLeaveViewModel.tap(cell(kind = "pendingFull", isLocked = true)))
    }

    @Test fun aFreeDayIsPickedAndAHalfDayIsLeftForTheSlotEditor() {
        assertNull(AnnualLeaveViewModel.tap(cell()))
        assertTrue(AnnualLeaveViewModel.picksTheDay(cell()))
        assertNull(AnnualLeaveViewModel.tap(cell(kind = "pendingHalf")))
        assertFalse(AnnualLeaveViewModel.picksTheDay(cell(kind = "pendingHalf")))
    }

    private val picks = mapOf("2026-12-14" to "FULL DAY", "2026-12-15" to "FULL DAY", "2026-12-17" to "AM")

    @Test fun aSaveClearsEveryPick() {
        assertEquals(emptyMap<String, String>(), AnnualLeaveViewModel.picksAfter(LeaveRequestResult.Sent(selfBooked = false, pendingSync = false), picks))
        assertEquals(emptyMap<String, String>(), AnnualLeaveViewModel.picksAfter(LeaveRequestResult.Sent(selfBooked = true, pendingSync = true), picks))
    }

    @Test fun aPartSaveClearsOnlyTheSavedDays() {
        val part = LeaveRequestResult.PartlySent(false, false, setOf("2026-12-14", "2026-12-15"), LeaveRequestResult.Failed("x"))
        assertEquals(mapOf("2026-12-17" to "AM"), AnnualLeaveViewModel.picksAfter(part, picks))
    }

    @Test fun nothingSavedKeepsEveryPick() {
        listOf(LeaveRequestResult.Refused("taken"), LeaveRequestResult.Failed(null), LeaveRequestResult.RulesUnavailable, LeaveRequestResult.OnlineOnly("x"), LeaveRequestResult.LeaveNotRead)
            .forEach { assertEquals(it.toString(), picks, AnnualLeaveViewModel.picksAfter(it, picks)) }
    }

    private fun entry(entityId: String) = OutboxEntry("q1", "annual_leave.request", OutboxOperation.LEAVE_CREATE, "o1", "u1", entityId, JsonObject(emptyMap()), 0L)

    @Test fun aRowIsPendingWhenQueuedOrHeldByFirestore() {
        val sync = BookingPendingSync.of(listOf(entry("H-QUEUED")), listOf("organizations/o1/holidayBookings/H-HELD"))
        val marks = AnnualLeaveViewModel.PendingMarks(sync, "Pending sync", "o1")
        assertEquals("Pending sync", marks.labelFor("h-queued", queued = false))
        assertEquals("Pending sync", marks.labelFor("H-HELD", queued = false))
        assertEquals("Pending sync", marks.labelFor("H-LOCAL", queued = true))
        assertNull(marks.labelFor("H-SAVED", queued = false))
        // Another organisation's held write is not this row's.
        assertNull(AnnualLeaveViewModel.PendingMarks(sync, "Pending sync", "o2").labelFor("H-HELD", queued = false))
    }

    /** iOS `PendingSyncIndicator(entityId:)` reads the queue by id alone: no organisation is needed for it. */
    @Test fun aQueuedRowIsPendingBeforeTheOrganisationIsKnown() {
        val sync = BookingPendingSync.of(listOf(entry("H-QUEUED")), listOf("organizations/o1/holidayBookings/H-HELD"))
        val marks = AnnualLeaveViewModel.PendingMarks(sync, "Pending sync", null)
        assertEquals("Pending sync", marks.labelFor("h-queued", queued = false))
        // Firestore's held write still needs the organisation's path.
        assertNull(marks.labelFor("H-HELD", queued = false))
        assertNull(marks.labelFor("H-SAVED", queued = false))
    }

    @Test fun withoutTheRulebooksWordNoBadgeIsShown() {
        val sync = BookingPendingSync.of(listOf(entry("H1")), emptyList())
        assertNull(AnnualLeaveViewModel.PendingMarks(sync, null, "o1").labelFor("H1", queued = true))
    }
}
