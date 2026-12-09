package us.projectplanner.android.ui.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSyncUiTest {
    private fun change(id: String, stuck: Boolean) = QueuedChange(id, "profile.own_fields", null, stuck)

    @Test fun waitingAndStoppedChangesAreCountedApart() {
        val ui = OfflineSyncUi(changes = listOf(change("a", false), change("b", true), change("c", false)))
        assertEquals(2, ui.pendingCount)
        assertEquals(1, ui.failedCount)
    }

    @Test fun theBannerShowsOfflineSendingOrWithSomethingQueued() {
        assertFalse(OfflineSyncUi().showsBanner)
        assertTrue(OfflineSyncUi(online = false).showsBanner)
        assertTrue(OfflineSyncUi(syncing = true).showsBanner)
        assertTrue(OfflineSyncUi(changes = listOf(change("a", true))).showsBanner)
    }
}
