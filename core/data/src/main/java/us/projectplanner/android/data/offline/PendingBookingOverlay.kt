package us.projectplanner.android.data.offline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.instant
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.offlinePendingBookingOverlay
import us.projectplanner.android.rulebook.text

/*
 * This phone's waiting booking changes, as `offlinePendingBookingOverlay` takes them (RULEBOOK §2 "Who is free, on the
 * phone that made the change", 1.170.0). iOS lays the same queue over its bookings itself
 * (`BookingStore.overlayingPendingOutbox`). Shape only: which change counts, and what the list then is, is the rulebook's.
 */

private val queueJson = Json { ignoreUnknownKeys = true }

private val BOOKING_OPERATIONS = setOf(OutboxOperation.BOOKING_SAVE, OutboxOperation.BOOKING_DELETE, OutboxOperation.BOOKING_REPLACE)

/** The entries of the queue that change a booking, oldest first. */
internal fun List<OutboxEntry>.bookingChanges(): List<OutboxEntry> = filter { it.operation in BOOKING_OPERATIONS }

/**
 * [entries] (oldest first) as the rule's `queue`: `{ operation, organizationId, userId, collection, bookingId, booking?,
 * replaced? }`. `booking` is the whole booking as it will be once that change is sent, in the shape of [stored], the
 * server's documents of [collection]: a create's own document, or the server's copy (the copy the edit was made on when it
 * is not loaded) with every waiting edit up to that one in it. Null: an entry could not be read, so nothing may be said.
 */
internal fun pendingBookingItems(entries: List<OutboxEntry>, stored: List<StoredDocument>, collection: String): List<JsonObject>? {
    val server = stored.associate { key(it.id) to it.data }
    // Each account's own edits build on each other; another account's never join them.
    val edited = HashMap<List<String>, JsonObject>()
    return entries.bookingChanges().map { entry ->
        when (entry.operation) {
            OutboxOperation.BOOKING_SAVE -> {
                val save = entry.read<BookingSavePayload>() ?: return null
                // Only this collection's copies are at hand; a change of the other one is not asked about here.
                val at = listOf(entry.organizationId, entry.userId, key(save.documentId))
                val booking = if (save.collection == collection) save.waitingDocument(edited[at] ?: server[at.last()]) else null
                booking?.let { edited[at] = it }
                entry.item("save", save.collection, save.documentId, booking)
            }
            OutboxOperation.BOOKING_DELETE -> {
                val delete = entry.read<BookingDeletePayload>() ?: return null
                entry.item("delete", delete.collection, delete.documentId)
            }
            else -> {
                val replace = entry.read<BookingReplacePayload>() ?: return null
                val replaced = JsonArray(replace.replaced.map {
                    JsonObject(mapOf("collection" to JsonPrimitive(it.collection), "bookingId" to JsonPrimitive(it.documentId)))
                })
                entry.item("replace", replace.booking.collection, replace.booking.documentId, replace.booking.waitingDocument(null), replaced)
            }
        }
    }
}

/**
 * [server], the rows of [collection] as the server has them, with this phone's waiting [entries] laid over them
 * (`offlinePendingBookingOverlay`), for the pages that decide who is free or whether a booking may be saved. [parse] is the
 * collection's reader, for the waiting bookings. What says how far the list may be trusted (its download, cache and failed
 * reads) stays the server's. Nothing waiting: [server], and nothing is asked. Null: no answer.
 */
internal suspend fun RulebookEngine.withPendingBookings(
    server: Live.Rows,
    entries: List<OutboxEntry>,
    collection: String,
    organizationId: String,
    userId: String,
    parse: suspend (List<StoredDocument>) -> List<JsonObject>?,
): Live.Rows? {
    if (entries.bookingChanges().isEmpty()) return server
    val queue = pendingBookingItems(entries, server.stored, collection) ?: return null
    // The server's rows go in by id alone: the ones that come back that way are untouched, the others are the waiting ones.
    val rows = offlinePendingBookingOverlay(
        server.stored.map { JsonObject(mapOf("id" to JsonPrimitive(it.id))) }, queue, collection, organizationId, userId,
    ) ?: return null
    val (untouched, waiting) = rows.partition { it.size == 1 }
    val kept = untouched.mapTo(HashSet()) { it.text("id") }
    val documents = waiting.map { row -> StoredDocument(row.text("id") ?: return null, row) }
    val left = server.stored.filter { it.id in kept }
    // The reader's rows carry the id trimmed; one it left out of the server's list stays left out.
    val gone = server.stored.filter { it.id !in kept }.mapTo(HashSet()) { it.id.trim() }
    return server.copy(items = server.items.filter { it.text("id") !in gone } + (parse(documents) ?: return null), stored = left + documents)
}

/** The booking as it will be stored: a create's whole document, or [copy] (else the copy it was made on) with the edit in it. Null: an edit of a booking not at hand. */
private fun BookingSavePayload.waitingDocument(copy: JsonObject?): JsonObject? {
    if (!isCreate) return (copy ?: previous)?.let { storedAfter(it, set, remove) }
    // The queue keeps a create's Timestamp fields as epoch milliseconds; a stored document reads them as Timestamps.
    return JsonObject(set.mapValues { (field, value) ->
        if (field !in timestampFields) value else (value as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { instant(it.toLong()) } ?: value
    })
}

private fun OutboxEntry.item(operation: String, collection: String, bookingId: String, booking: JsonObject? = null, replaced: JsonArray? = null): JsonObject {
    val out = LinkedHashMap<String, JsonElement>()
    out["operation"] = JsonPrimitive(operation)
    out["organizationId"] = JsonPrimitive(organizationId)
    out["userId"] = JsonPrimitive(userId)
    out["collection"] = JsonPrimitive(collection)
    out["bookingId"] = JsonPrimitive(bookingId)
    booking?.let { out["booking"] = it }
    replaced?.let { out["replaced"] = it }
    return JsonObject(out)
}

private inline fun <reified T> OutboxEntry.read(): T? = runCatching { queueJson.decodeFromJsonElement<T>(payload) }.getOrNull()

private fun key(id: String) = id.trim().lowercase()
