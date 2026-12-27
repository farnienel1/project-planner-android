package us.projectplanner.android.ui.push

import android.content.Intent
import android.os.BadParcelableException
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.offline.NotSyncedOpener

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

    /** An object Android cannot read here. */
    class Foreign : Parcelable {
        override fun describeContents() = 0
        override fun writeToParcel(dest: Parcel, flags: Int) = dest.writeInt(1)

        companion object {
            @JvmField val CREATOR = object : Parcelable.Creator<Foreign> {
                override fun createFromParcel(source: Parcel) = Foreign().also { source.readInt() }
                override fun newArray(size: Int) = arrayOfNulls<Foreign>(size)
            }
        }
    }

    /** [extras] written and read again, with no way to find [Foreign]. */
    private fun readAgain(extras: Bundle): Bundle {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(extras)
            parcel.setDataPosition(0)
            return parcel.readBundle(object : ClassLoader(null) {})!!
        } finally {
            parcel.recycle()
        }
    }

    /**
     * Extras whose very list cannot be read. Since Android 13 an object like [Foreign] is only met when its own key is asked
     * for, so a reader of one other key gets past it; it does not get past a value of a kind Android has no name for.
     */
    private fun unreadable(): Bundle {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(Bundle().apply { putInt("theirs", 1) })
            parcel.setDataPosition(0)
            // Past its length, the mark every bundle has, how many values there are and the first one's key...
            repeat(3) { parcel.readInt() }
            assertEquals("theirs", parcel.readString())
            // ...comes the kind of that value: one there is none of.
            parcel.writeInt(9_999)
            parcel.setDataPosition(0)
            return parcel.readBundle(null)!!
        } finally {
            parcel.recycle()
        }
    }

    /** Failed before: reading them threw. */
    @Test fun extrasThatCannotBeReadAreNoTap() {
        fun foreign() = readAgain(Bundle().apply { putString("type", "holiday_request_approved"); putParcelable("theirs", Foreign()) })
        @Suppress("DEPRECATION")
        assertThrows(BadParcelableException::class.java) { foreign().let { extras -> extras.keySet().forEach { extras.get(it) } } }
        val inbox = PushTapInbox()
        inbox.offer(foreign())
        assertNull(inbox.taps.value)
        // A tap that waits is not lost to it, and the next one is read as ever.
        inbox.offer(Bundle().apply { putString("type", "a") })
        inbox.offer(foreign())
        assertEquals(mapOf("type" to "a"), inbox.taps.value)
        // Asked first of every launch: such an intent is not the "Not synced" notification's either.
        // `replaceExtras` hands them over unread; `putExtras` would read them here, before Android 13.
        assertThrows(RuntimeException::class.java) { unreadable().getBoolean(NotSyncedOpener.EXTRA_OPEN_NOT_SYNCED) }
        val opener = NotSyncedOpener()
        for (extras in listOf(foreign(), unreadable())) {
            assertFalse(opener.offer(Intent().replaceExtras(extras)))
            assertFalse(opener.requested.value)
        }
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
