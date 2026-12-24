package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.PendingWrites

/**
 * The rows' "Pending sync" (RULEBOOK §2; iOS `BookingPendingSync`): a booking is pending while the queue holds an entry
 * for it (ids without case, as iOS), or while Firestore holds a write to its document; no rule is applied.
 */
class BookingPendingSyncTest {
    @Test fun aQueuedChangeMarksItsBookingOnly() {
        val pending = BookingPendingSync.of(listOf(deleteEntry(documentId = "B-1")), emptyList())
        assertTrue(pending.queued("b-1"))
        assertTrue(pending.queued(" B-1 "))
        assertFalse(pending.queued("b-2"))
        assertFalse(pending.queued(""))
        assertTrue(pending.isPending("o1", "bookings", "b-1"))
    }

    @Test fun aWriteFirestoreHoldsMarksTheBookingWhenAskedWithItsPath() {
        val pending = BookingPendingSync.of(emptyList(), listOf("organizations/o1/managerSiteBookings/m1"))
        assertTrue(pending.isPending("o1", "managerSiteBookings", "M1"))
        assertFalse(pending.isPending("o1", "bookings", "m1"))
        // My Schedule reads the queue only (iOS `PendingSyncIndicator(entityId:)`).
        assertFalse(pending.queued("m1"))
    }

    @Test fun theMarksFollowTheQueueAndTheHeldWrites() = runTest {
        val store = OutboxStore(CannedEngine(cannedBookingRules), MemoryOutboxFile(), Dispatchers.Unconfined)
        val writes = PendingWrites()
        val snapshots = BookingPendingSync.snapshots(store, writes)
        assertFalse(snapshots.first().queued("b1"))
        store.enqueueBookingDelete(deleteEntry(documentId = "b1"))
        assertTrue(snapshots.first().queued("b1"))
        writes.mark("organizations/o1/bookings/b2")
        assertTrue(snapshots.first().isPending("o1", "bookings", "b2"))
        writes.settle("organizations/o1/bookings/b2")
        assertFalse(snapshots.first().isPending("o1", "bookings", "b2"))
    }

    // MARK: - What the queued change will do (known issue #53)

    @Test fun eachQueuedChangeSaysWhatItWillDoToItsBooking() {
        val pending = BookingPendingSync.of(
            listOf(
                saveEntry(savePayload(documentId = "E-1")),
                deleteEntry(documentId = "d1"),
                replaceEntry(newId = "new1", replaced = listOf(ReplacedBookingPayload("bookings", "Old-1", "fp1"))),
                saveEntry(savePayload(documentId = "c1", isCreate = true)),
            ),
            emptyList(),
        )
        assertEquals(QueuedBookingChange(QueuedBookingChange.Kind.EDIT, SyncSummaryBooking(dayKey = "2026-11-24", timeSlot = "AM")), pending.change("e-1"))
        assertEquals(QueuedBookingChange(QueuedBookingChange.Kind.DELETE, null), pending.change("d1"))
        assertEquals(QueuedBookingChange(QueuedBookingChange.Kind.REPLACE, SyncSummaryBooking(dayKey = "2026-11-24", timeSlot = "FULL DAY")), pending.change("old-1"))
        // A booking a queued Replace takes away is waiting too.
        assertTrue(pending.queued("old-1"))
        assertTrue(pending.isPending("o1", "bookings", "OLD-1"))
        // A new booking stands on no schedule yet: only the sync list tells of it.
        assertNull(pending.change("c1"))
        assertNull(pending.change("new1"))
        assertNull(pending.change("other"))
    }
}
