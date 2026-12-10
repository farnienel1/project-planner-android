package us.projectplanner.android.ui.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OutboxOperation

/** The counts are iOS `OfflineOutboxStore.pendingCount` (every entry) and `failedCount` (a last error is set). */
class OfflineSyncUiTest {
    private fun change(id: String, error: String? = null, stuck: Boolean = false) =
        QueuedChange(id, "profile.own_fields", error, stuck)

    @Test fun everyQueuedChangeIsWaitingAndThoseWithAnErrorFailed() {
        val ui = OfflineSyncUi(changes = listOf(change("a"), change("b", "unavailable", stuck = true), change("c", "x")))
        assertEquals(3, ui.pendingCount)
        assertEquals(2, ui.failedCount)
    }

    @Test fun theBannerShowsOfflineSendingOrWithSomethingQueued() {
        assertFalse(OfflineSyncUi().showsBanner)
        assertTrue(OfflineSyncUi(online = false).showsBanner)
        assertTrue(OfflineSyncUi(syncing = true).showsBanner)
        assertTrue(OfflineSyncUi(changes = listOf(change("a"))).showsBanner)
    }

    /** iOS: Undo delete on a queued booking delete, Undo replace on a queued Replace, nothing else. */
    @Test fun onlyABookingDeleteOrReplaceCanBeUndone() {
        assertTrue(QueuedChange("d", "booking.delete", null, false, OutboxOperation.BOOKING_DELETE, "bookings").undoable)
        assertTrue(QueuedChange("r", "booking.replace", null, false, OutboxOperation.BOOKING_REPLACE, "bookings").undoable)
        assertFalse(QueuedChange("e", "booking.edit", null, false, OutboxOperation.BOOKING_SAVE, "bookings").undoable)
        assertFalse(change("p").undoable)
    }

    /** The "Not synced" banner is its own row: it never turns the offline row on. */
    @Test fun theNotSyncedBannerIsSeparate() {
        assertFalse(OfflineSyncUi(notSyncedCount = 1, notSyncedBanner = "Some changes were not synced.").showsBanner)
    }
}
