package us.projectplanner.android.data.offline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The schedules' local overlay of this phone's queued booking changes (RULEBOOK §2 "Pending sync"; parity A81, known
 * issue #53): a booking created or edited offline shows as queued until the replay sends it, and a booking queued to be
 * deleted (or removed by a queued Replace) stays hidden. The twin of iOS `OfflineOutboxStore.pendingLabourBookings` /
 * `pendingDeletedBookingIds` with `BookingStore.overlayingPendingOutbox` and `ManagerScheduleStore.withoutQueuedDeletes`.
 *
 * iOS does this merge in Swift, not through the rulebook (there is no rulebook export for it), so this is the same
 * simple merge: queued saves over (or added to) the stored copies, queued deletes left out. It decides nothing about a
 * booking: the merged documents then go through the rulebook's booking readers like any other.
 *
 * Android queues an edit as its changed fields (`bookingUpdateWriteFields` `set` / `remove`), where iOS queues the whole
 * booking: the edit is shown over the stored copy as Firestore would apply it (its `previous` copy when the stored one
 * is not loaded), the same way [OutboxStore.bookingChangesInFlight] works out a landed copy.
 *
 * @property saves each booking's queued saves in queue order, by lower-case document id.
 * @property hidden lower-case ids of bookings queued to be deleted.
 */
data class QueuedBookingOverlay(
    private val saves: Map<String, List<BookingSavePayload>>,
    private val hidden: Set<String>,
) {
    val isEmpty: Boolean get() = saves.isEmpty() && hidden.isEmpty()

    /** The stored [documents] with the queued saves over them and the queued deletes left out (iOS order: stored, then new). */
    fun apply(documents: List<StoredDocument>): List<StoredDocument> {
        if (isEmpty) return documents
        val seen = HashSet<String>()
        val out = ArrayList<StoredDocument>(documents.size)
        for (doc in documents) {
            val key = key(doc.id)
            seen += key
            if (key in hidden) continue
            val queued = saves[key]
            out += queued?.let { landed(doc.data, it) }?.let { StoredDocument(doc.id, it) } ?: doc
        }
        for ((key, queued) in saves) {
            if (key in seen || key in hidden) continue
            val data = landed(null, queued) ?: continue
            out += StoredDocument(queued.last().documentId, data)
        }
        return out
    }

    companion object {
        val NONE = QueuedBookingOverlay(emptyMap(), emptySet())

        private val json = Json { ignoreUnknownKeys = true }

        private fun key(id: String) = id.trim().lowercase()

        /**
         * The overlay for [collection] (`bookings` or `managerSiteBookings`) of [organizationId] from the queue's
         * [entries] (oldest first). As iOS, the organisation is the only filter (the queue is cleared at every sign-out).
         * An entry that can't be read is left out, never guessed at.
         */
        fun of(entries: List<OutboxEntry>, organizationId: String, collection: String): QueuedBookingOverlay {
            val org = organizationId.trim()
            val saves = LinkedHashMap<String, MutableList<BookingSavePayload>>()
            val hidden = HashSet<String>()
            for (entry in entries) {
                if (entry.organizationId.trim() != org) continue
                when (entry.operation) {
                    OutboxOperation.BOOKING_SAVE -> decode<BookingSavePayload>(entry)
                        ?.takeIf { it.collection == collection }
                        ?.let { saves.getOrPut(key(it.documentId)) { mutableListOf() } += it }
                    OutboxOperation.BOOKING_DELETE -> decode<BookingDeletePayload>(entry)
                        ?.takeIf { it.collection == collection }
                        ?.let { hidden += key(it.documentId) }
                    // RULEBOOK 1.86.0: a queued Replace's new booking shows; the bookings it replaces stay gone.
                    OutboxOperation.BOOKING_REPLACE -> decode<BookingReplacePayload>(entry)?.let { replace ->
                        val booking = replace.booking
                        if (booking.collection == collection) saves.getOrPut(key(booking.documentId)) { mutableListOf() } += booking
                        replace.replaced.filter { it.collection == collection }.forEach { hidden += key(it.documentId) }
                    }
                }
            }
            if (saves.isEmpty() && hidden.isEmpty()) return NONE
            return QueuedBookingOverlay(saves, hidden)
        }

        /**
         * The document once [queued] land, in order, over [stored]: a create's `set` is the whole document; an edit
         * removes its `remove` fields and writes its `set` over the stored copy (its `previous` copy when there is no
         * stored one). Null when an edit has nothing to land on.
         */
        private fun landed(stored: JsonObject?, queued: List<BookingSavePayload>): JsonObject? {
            var current: Map<String, JsonElement>? = stored
            for (save in queued) {
                val base = if (save.isCreate) emptyMap() else current ?: save.previous ?: return null
                val next = LinkedHashMap(base)
                save.remove.forEach { next.remove(it) }
                next.putAll(save.set)
                current = next
            }
            return current?.let(::JsonObject)
        }

        private inline fun <reified T> decode(entry: OutboxEntry): T? =
            runCatching { json.decodeFromJsonElement<T>(entry.payload) }.getOrNull()
    }
}
