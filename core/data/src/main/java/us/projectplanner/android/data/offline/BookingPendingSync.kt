package us.projectplanner.android.data.offline

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import us.projectplanner.android.data.write.PendingWrites

/**
 * Which bookings still have a change on this phone that the server has not confirmed, for the rows' "Pending sync"
 * mark (`OFFLINE_PENDING_SYNC_LABEL`, RULEBOOK §2). The twin of iOS `BookingPendingSync` / `PendingSyncIndicator`
 * (Core/BookingStore.swift, Core/Offline/OfflinePolicyViews.swift). No rule: it only reports what is queued.
 *
 * - [queued]: the queue holds an entry for the booking (iOS `OfflineOutboxStore.hasPendingSync(entityId:)`, the entry's
 *   entity id is the booking's document id; ids compare without case, as iOS uppercases both).
 * - [isPending]: that, or Firestore holds a write to the booking's document whose confirmation wait ran out
 *   ([PendingWrites], iOS `SDKPendingWrites`).
 *
 * Read from [snapshots], so a row's mark comes and goes as the queue and Firestore's writes change.
 */
data class BookingPendingSync(
    /** The queue's entity ids, trimmed and lower-cased. */
    private val queuedIds: Set<String>,
    /** The lower-cased document paths Firestore still holds a write for. */
    private val heldPaths: Set<String>,
) {
    /** The queue holds a change of the booking [bookingId] (iOS `PendingSyncIndicator(entityId:)`). */
    fun queued(bookingId: String): Boolean = key(bookingId).let { it.isNotEmpty() && it in queuedIds }

    /**
     * [queued], or Firestore holds a write to `organizations/{organizationId}/{collection}/{bookingId}` (iOS
     * `PendingSyncIndicator(booking:)` / `(managerBooking:)`).
     */
    fun isPending(organizationId: String, collection: String, bookingId: String): Boolean =
        queued(bookingId) || key("organizations/$organizationId/$collection/$bookingId") in heldPaths

    companion object {
        val NONE = BookingPendingSync(emptySet(), emptySet())

        private fun key(text: String) = text.trim().lowercase()

        /** Built from the queue's entries and Firestore's held paths. */
        fun of(entries: List<OutboxEntry>, heldPaths: Collection<String>) =
            BookingPendingSync(entries.map { key(it.entityId) }.filter(String::isNotEmpty).toSet(), heldPaths.map(::key).toSet())

        /** Every change of the queue or of Firestore's held writes. */
        fun snapshots(outbox: OutboxStore, writes: PendingWrites): Flow<BookingPendingSync> =
            combine(outbox.entries, writes.paths) { entries, paths -> of(entries, paths.keys) }.distinctUntilChanged()
    }
}
