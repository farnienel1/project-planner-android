package us.projectplanner.android.ui.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.NotificationToggle

/** My notifications' editor state: taps remembered, only changed switches written. */
class NotificationsEditTest {
    private val booked = NotificationToggle("bookedOntoJob", "Booked onto a job", "", on = false)
    private val leave = NotificationToggle("leaveDecided", "Leave decided", "", on = true)
    private val rows = listOf(booked, leave)

    @Test fun aFlipIsADraftAndFlippingBackClearsIt() {
        val once = NotificationsEdit().flipped(booked, true)
        assertTrue(once.shown(booked))
        assertTrue(once.dirty(rows))
        assertEquals(mapOf("bookedOntoJob" to true), once.changes(rows))
        val back = once.flipped(booked, false)
        assertFalse(back.dirty(rows))
        assertTrue(back.changes(rows).isEmpty())
    }

    @Test fun onlySwitchesOnThePageAreWritten() {
        val edit = NotificationsEdit(draft = mapOf("hidden" to true, "leaveDecided" to false))
        assertEquals(mapOf("leaveDecided" to false), edit.changes(rows))
    }

    @Test fun queuedValuesShowUntilTheStoredDocumentHasThem() {
        val edit = NotificationsEdit(queued = mapOf("bookedOntoJob" to true))
        assertTrue(edit.shown(booked))
        assertFalse(edit.dirty(rows))
        assertEquals(edit, edit.settled(rows))
        val stored = listOf(booked.copy(on = true), leave)
        assertTrue(edit.settled(stored).queued.isEmpty())
    }

    @Test fun flippingBackToTheStoredValueOverAQueuedOneIsWritten() {
        // Stored off, queued on (offline, not sent yet), switched off again: off is written, or on is replayed.
        val edit = NotificationsEdit(queued = mapOf("bookedOntoJob" to true)).flipped(booked, false)
        assertFalse(edit.shown(booked))
        assertTrue(edit.dirty(rows))
        assertEquals(mapOf("bookedOntoJob" to false), edit.changes(rows))
        val again = edit.flipped(booked, true)
        assertFalse(again.dirty(rows))
        assertTrue(again.changes(rows).isEmpty())
    }

    @Test fun aFlipClearsTheLastSaveNotes() {
        val edit = NotificationsEdit(alert = "No", rulesUnavailable = true, pendingLabel = "Pending sync", savedOffline = true)
        val next = edit.flipped(booked, true)
        assertEquals(null, next.alert)
        assertFalse(next.rulesUnavailable)
        assertEquals(null, next.pendingLabel)
        assertFalse(next.savedOffline)
    }

    @Test fun discardingDropsTheFlippedSwitchesAndNotesButKeepsWhatWasQueued() {
        val edit = NotificationsEdit(
            draft = mapOf("bookedOntoJob" to true), queued = mapOf("leaveDecided" to false),
            pendingLabel = "Pending sync", savedOffline = true, alert = "x", rulesUnavailable = true,
        )
        assertTrue(edit.dirty(rows))
        assertEquals(NotificationsEdit(queued = mapOf("leaveDecided" to false)), edit.discarded())
        assertFalse(edit.discarded().dirty(rows))
    }
}
