package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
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
}
