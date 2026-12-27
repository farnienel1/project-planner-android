package us.projectplanner.android.ui.notifications

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.NotificationToggle
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation

/** My notifications' editor state: taps remembered, only changed switches written. */
@OptIn(ExperimentalCoroutinesApi::class)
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

    /**
     * A switch turned on without a signal, whose change never reached the server. Fails without the fix: discarded in "Changes to
     * sync" (or refused), the switch went on showing on until sign-out, and turned off it sprang back.
     */
    @Test fun aQueuedSwitchThatLeftTheQueueShowsWhatIsStored() = runTest {
        fun entry(action: String) = OutboxEntry(action, action, OutboxOperation.PARTIAL_UPDATE, "o1", "u1", "users/u1", JsonObject(emptyMap()), 0L)
        val waiting = MutableStateFlow(listOf(entry("profile.own_fields"), entry(OwnAccountWriter.TOGGLES_ACTION)))
        val edit = MutableStateFlow(NotificationsEdit())
        backgroundScope.launch { edit.followQueue(waiting) }
        edit.value = NotificationsEdit(queued = mapOf("bookedOntoJob" to true), savedOffline = true)
        runCurrent()
        assertTrue("still waiting", edit.value.shown(booked))
        assertTrue(edit.value.savedOffline)
        waiting.value = listOf(entry("profile.own_fields"))
        runCurrent()
        assertFalse(edit.value.shown(booked))
        assertFalse(edit.value.savedOffline)
        // It left while the save that queued it was still answering.
        edit.value = NotificationsEdit(draft = mapOf("leaveDecided" to false), queued = mapOf("bookedOntoJob" to true))
        runCurrent()
        assertEquals(NotificationsEdit(draft = mapOf("leaveDecided" to false)), edit.value)
    }
}
