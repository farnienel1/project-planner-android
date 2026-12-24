package us.projectplanner.android.data.offline

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import us.projectplanner.android.data.write.PendingWrites

/**
 * What a queued change will do to a booking once it is sent. [booking] is the booking after an edit, or the one a Replace
 * puts in its place, as the screen that made the change described it ([SyncSummaryBooking]); null for a delete, or when
 * it was queued without one.
 */
data class QueuedBookingChange(val kind: Kind, val booking: SyncSummaryBooking?) {
    enum class Kind { EDIT, DELETE, REPLACE }
}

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
    /** What the queue will do to each booking, by its id, trimmed and lower-cased ([change]). */
    private val changes: Map<String, QueuedBookingChange> = emptyMap(),
) {
    /**
     * The queue holds a change of the booking [bookingId] (iOS `PendingSyncIndicator(entityId:)`), or a Replace that
     * takes it away (on the iPhone that booking has left the schedule until the Replace is sent or undone).
     */
    fun queued(bookingId: String): Boolean = key(bookingId).let { it.isNotEmpty() && (it in queuedIds || it in changes) }

    /**
     * What the queue will do to the booking [bookingId], which a screen still shows as last synced (RULEBOOK §2: "never
     * recalculated from unsynced local changes"), for the words beside its "Pending sync"; null when nothing is queued
     * for it. The newest queued change wins.
     */
    fun change(bookingId: String): QueuedBookingChange? = changes[key(bookingId)]

    /**
     * [queued], or Firestore holds a write to `organizations/{organizationId}/{collection}/{bookingId}` (iOS
     * `PendingSyncIndicator(booking:)` / `(managerBooking:)`).
     */
    fun isPending(organizationId: String, collection: String, bookingId: String): Boolean =
        queued(bookingId) || key("organizations/$organizationId/$collection/$bookingId") in heldPaths

    companion object {
        val NONE = BookingPendingSync(emptySet(), emptySet())

        private val json = Json { ignoreUnknownKeys = true }

        private inline fun <reified T> payload(entry: OutboxEntry): T? =
            runCatching { json.decodeFromJsonElement<T>(entry.payload) }.getOrNull()

        private fun changes(entries: List<OutboxEntry>): Map<String, QueuedBookingChange> {
            val out = HashMap<String, QueuedBookingChange>()
            for (entry in entries) when (entry.operation) {
                // A create changes no booking a page shows as last synced; its row in the sync list tells of it.
                OutboxOperation.BOOKING_SAVE -> payload<BookingSavePayload>(entry)?.takeUnless { it.isCreate }?.let {
                    out[key(it.documentId)] = QueuedBookingChange(QueuedBookingChange.Kind.EDIT, it.summary)
                }
                OutboxOperation.BOOKING_DELETE -> payload<BookingDeletePayload>(entry)?.let {
                    out[key(it.documentId)] = QueuedBookingChange(QueuedBookingChange.Kind.DELETE, null)
                }
                OutboxOperation.BOOKING_REPLACE -> payload<BookingReplacePayload>(entry)?.let { replace ->
                    for (row in replace.replaced) out[key(row.documentId)] = QueuedBookingChange(QueuedBookingChange.Kind.REPLACE, replace.booking.summary)
                }
            }
            return out - ""
        }

        private fun key(text: String) = text.trim().lowercase()

        /** Built from the queue's entries and Firestore's held paths. */
        fun of(entries: List<OutboxEntry>, heldPaths: Collection<String>) =
            BookingPendingSync(entries.map { key(it.entityId) }.filter(String::isNotEmpty).toSet(), heldPaths.map(::key).toSet(), changes(entries))

        /** Every change of the queue or of Firestore's held writes. */
        fun snapshots(outbox: OutboxStore, writes: PendingWrites): Flow<BookingPendingSync> =
            combine(outbox.entries, writes.paths) { entries, paths -> of(entries, paths.keys) }.distinctUntilChanged()
    }
}
