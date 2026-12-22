package us.projectplanner.android.ui.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow

/**
 * [BookingToastTracker] against iOS `NotificationService.processBookingToasts`, `primeLocalAlertDedup` and
 * `advanceLastProcessedNotificationDate`. The booking type is the rulebook's `BOOKING_CREATED_NOTICE_TYPE` answer
 * ("booking_created", the fixture value); no rule is worked out here.
 */
class BookingToastTrackerTest {
    private val booked = "booking_created"

    private fun row(id: String, at: Long?, type: String = booked, read: Boolean = false, message: String = "Booked $id") =
        InboxRow(id = id, type = type, title = "You've Been Booked", message = message, detail = null, createdAtMs = at, isRead = read, destination = null)

    @Test fun aBacklogRaisesNoToastWhenNothingWasKeptOnThePhone() {
        val tracker = BookingToastTracker(null)
        assertNull(tracker.onRows(listOf(row("a", 100), row("b", 200)), operativeMode = true, bookingType = booked))
        assertEquals(200L, tracker.cutoffMs)
    }

    @Test fun theFirstListRaisesTheNewestUnreadBookingSinceTheKeptTime() {
        val tracker = BookingToastTracker(150)
        val toast = tracker.onRows(
            listOf(row("old", 100), row("new1", 200), row("new2", 300), row("read", 400, read = true), row("other", 500, type = "task_assigned")),
            operativeMode = true, bookingType = booked,
        )
        assertEquals("Booked new2", toast)
        assertEquals(500L, tracker.cutoffMs)
    }

    @Test fun aBacklogRowIsNeverRaisedLater() {
        val tracker = BookingToastTracker(null)
        tracker.onRows(listOf(row("a", 100)), operativeMode = true, bookingType = booked)
        // The same row again (a cache list, then the server's) raises nothing.
        assertNull(tracker.onRows(listOf(row("a", 100)), operativeMode = true, bookingType = booked))
    }

    @Test fun aNewRowAfterTheFirstListRaisesItsToastOnce() {
        val tracker = BookingToastTracker(null)
        tracker.onRows(listOf(row("a", 100)), operativeMode = true, bookingType = booked)
        assertEquals("Booked b", tracker.onRows(listOf(row("b", 200), row("a", 100)), operativeMode = true, bookingType = booked))
        assertNull(tracker.onRows(listOf(row("b", 200), row("a", 100)), operativeMode = true, bookingType = booked))
        assertEquals(200L, tracker.cutoffMs)
    }

    @Test fun severalNewRowsRaiseOnlyTheNewest() {
        val tracker = BookingToastTracker(null)
        tracker.onRows(emptyList(), operativeMode = true, bookingType = booked)
        assertEquals("Booked c", tracker.onRows(listOf(row("b", 200), row("c", 300)), operativeMode = true, bookingType = booked))
    }

    @Test fun aReadOrOtherNewRowRaisesNothing() {
        val tracker = BookingToastTracker(null)
        tracker.onRows(emptyList(), operativeMode = true, bookingType = booked)
        assertNull(tracker.onRows(listOf(row("r", 200, read = true), row("t", 300, type = "task_assigned")), operativeMode = true, bookingType = booked))
    }

    @Test fun outsideOperativeModeNothingIsRaised() {
        val tracker = BookingToastTracker(50)
        assertNull(tracker.onRows(listOf(row("a", 100)), operativeMode = false, bookingType = booked))
        assertNull(tracker.onRows(listOf(row("a", 100), row("b", 200)), operativeMode = false, bookingType = booked))
        assertEquals(200L, tracker.cutoffMs)
    }

    @Test fun theKeptTimeNeverMovesBack() {
        val tracker = BookingToastTracker(1_000)
        tracker.onRows(listOf(row("a", 100), row("b", null)), operativeMode = true, bookingType = booked)
        assertEquals(1_000L, tracker.cutoffMs)
    }

    /** Operative mode is read at every list, not fixed when the feed starts: a role change takes effect at once. */
    @Test fun aRoleChangeIsReadAtTheNextList() = runTest {
        val inbox = MutableStateFlow<AccountLoad<List<InboxRow>>>(AccountLoad.Ready(emptyList()))
        var operative = false
        val toasts = mutableListOf<String>()
        val kept = mutableListOf<Long>()
        backgroundScope.launch {
            collectBookingToasts(inbox, { operative }, BookingToastTracker(null), booked, onCutoff = { kept += it }, onToast = { toasts += it })
        }
        runCurrent()
        operative = true
        inbox.value = AccountLoad.Ready(listOf(row("a", 100)))
        runCurrent()
        assertEquals(listOf("Booked a"), toasts)
        assertEquals(listOf(100L), kept)
        // Back out of operative mode: the next booking raises nothing.
        operative = false
        inbox.value = AccountLoad.Ready(listOf(row("b", 200), row("a", 100)))
        runCurrent()
        assertEquals(listOf("Booked a"), toasts)
    }
}
