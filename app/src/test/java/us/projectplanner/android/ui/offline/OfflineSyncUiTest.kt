package us.projectplanner.android.ui.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
