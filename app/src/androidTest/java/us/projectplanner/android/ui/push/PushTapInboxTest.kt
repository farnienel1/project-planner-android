package us.projectplanner.android.ui.push

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** A tapped push's extras wait in the inbox until the signed-in app takes them. */
@RunWith(AndroidJUnit4::class)
class PushTapInboxTest {
    @Test fun aPushsTextExtrasAreKept() {
        val inbox = PushTapInbox()
        inbox.offer(Bundle().apply {
            putString("type", "holiday_request_approved")
            putString("organizationId", "org1")
            putLong("google.sent_time", 1L)
        })
        assertEquals(mapOf("type" to "holiday_request_approved", "organizationId" to "org1"), inbox.taps.value)
    }

    @Test fun anOrdinaryLaunchLeavesNothing() {
        val inbox = PushTapInbox()
        inbox.offer(null)
        inbox.offer(Bundle())
        assertNull(inbox.taps.value)
    }

    @Test fun aTakenTapIsGoneButANewerOneStays() {
        val inbox = PushTapInbox()
        inbox.offer(Bundle().apply { putString("type", "a") })
        val first = inbox.taps.value!!
        inbox.offer(Bundle().apply { putString("type", "b") })
        inbox.taken(first)
        assertEquals(mapOf("type" to "b"), inbox.taps.value)
        inbox.taken(inbox.taps.value!!)
        assertNull(inbox.taps.value)
    }

    @Test fun aTapKeptForASwitchIsRoutedOnce() {
        // iOS `pendingAfterOrganizationSwitch`: the next session tries it once, then it is gone (no switch loop).
        val inbox = PushTapInbox()
        inbox.routeAfterSwitch("u1", mapOf("type" to "a", "organizationId" to "org2"))
        assertEquals(mapOf("type" to "a", "organizationId" to "org2"), inbox.takeAfterSwitch("u1"))
        assertNull(inbox.takeAfterSwitch("u1"))
    }

    @Test fun aTapKeptForASwitchIsNeverRoutedForAnotherAccount() {
        val inbox = PushTapInbox()
        inbox.routeAfterSwitch("u1", mapOf("type" to "a", "organizationId" to "org2"))
        assertNull(inbox.takeAfterSwitch("u2"))
        // Dropped, not left for u1 either: the tap ended with the account change.
        assertNull(inbox.takeAfterSwitch("u1"))
    }

    @Test fun signingOutDropsATapKeptForASwitch() {
        val inbox = PushTapInbox()
        inbox.routeAfterSwitch("u1", mapOf("type" to "a"))
        inbox.drop()
        assertNull(inbox.takeAfterSwitch("u1"))
        inbox.routeAfterSwitch("u1", mapOf("type" to "a"))
        inbox.dropAfterSwitch()
        assertNull(inbox.takeAfterSwitch("u1"))
    }

    @Test fun aTapWhileSignedOutIsDropped() {
        val inbox = PushTapInbox()
        inbox.offer(Bundle().apply { putString("type", "a") })
        inbox.drop()
        assertNull(inbox.taps.value)
    }
}
