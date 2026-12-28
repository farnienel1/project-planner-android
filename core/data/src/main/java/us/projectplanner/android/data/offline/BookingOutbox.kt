package us.projectplanner.android.data.offline

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.CreateDocumentFields
import us.projectplanner.android.rulebook.CreateDocument

/*
 * The payloads of queued booking and leave changes (RULEBOOK §2 "Allowed offline", "Offline delete", "Offline
 * Replace"). The twins of iOS `OfflineSaveBookingPayload`, `OfflineDeleteBookingPayload`, `OfflineReplacedBooking`,
 * `OfflineReplaceBookingPayload` (Core/OfflineOutboxStore.swift). Plain data: the fields are the rulebook builders'
 * answers and the rulebook's fingerprints, kept as they were when the person made the change.
 */

/**
 * A booking as the "Not synced" page shows it (`OfflineSyncBooking` of `offlineSyncResultRows`): display only, filled
 * by the screen that queued the change. [place] is that screen's label for the job or place. iOS
 * `OfflineSyncSummaryBooking`.
 */
@Serializable
data class SyncSummaryBooking(
    val dayKey: String? = null,
    val place: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val timeSlot: String? = null,
) {
    /** As `offlineSyncResultRows` reads it: absent parts are left out. */
    fun json(): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        dayKey?.let { out["dayKey"] = JsonPrimitive(it) }
        place?.let { out["place"] = JsonPrimitive(it) }
        startTime?.let { out["startTime"] = JsonPrimitive(it) }
        endTime?.let { out["endTime"] = JsonPrimitive(it) }
        timeSlot?.let { out["timeSlot"] = JsonPrimitive(it) }
        return JsonObject(out)
    }
}

/** [stored] as a partial update leaves it: the [remove] fields gone, the [set] fields as given. No rule is applied. */
internal fun storedAfter(stored: JsonObject, set: JsonObject, remove: List<String>): JsonObject =
    JsonObject(stored.filterKeys { it !in remove } + set)

private val queueJson = Json { ignoreUnknownKeys = true }

/**
 * [stored] with this account's unsent edits of the booking in it, oldest first: the booking as the person last saved it
 * on this phone, for Edit booking to open on and to compare with (iOS opens the sheet from its store, which holds the
 * edit). Each edit is applied as it will be written ([storedAfter]); no rule is applied and nothing is worked out from
 * it. [stored] unchanged when none is queued.
 */
fun List<OutboxEntry>.withUnsentEdits(
    organizationId: String,
    userId: String,
    collection: String,
    documentId: String,
    stored: JsonObject,
): JsonObject = fold(stored) { booking, entry ->
    if (entry.operation != OutboxOperation.BOOKING_SAVE || entry.organizationId != organizationId || entry.userId != userId) return@fold booking
    val edit = runCatching { queueJson.decodeFromJsonElement(BookingSavePayload.serializer(), entry.payload) }.getOrNull()
    if (edit == null || edit.isCreate || edit.collection != collection || !edit.documentId.equals(documentId, ignoreCase = true)) booking
    else storedAfter(booking, edit.set, edit.remove)
}

/**
 * A queued booking create or edit ([OutboxOperation.BOOKING_SAVE]).
 *
 * @property collection `bookings` or `managerSiteBookings`.
 * @property documentId the stored document id (a create's new id, made by the screen that queued it).
 * @property isCreate true for a new booking: replayed whole through
 *   [us.projectplanner.android.data.write.FirestoreWriter.createDocument], never a merge (a labour booking's
 *   `bookingCreateDocument`, a manager schedule booking's `managerSiteBookingCreateDocument` since 1.124.0, web P52);
 *   false for an edit, replayed as a partial
 *   update.
 * @property set a create's whole document (`bookingCreateDocument` `set`), or an edit's changed fields
 *   (`bookingUpdateWriteFields` `set`).
 * @property remove an edit's removed fields (`bookingUpdateWriteFields` `remove`).
 * @property timeZone the organisation's IANA zone when the change was made (the zone [baselineFingerprint] was taken in).
 * @property baselineFingerprint an edit's `bookingDeleteFingerprint` of the booking as last synced, before this edit;
 *   a later delete or Replace of the booking keeps it (RULEBOOK §2: "never the unsynced edit").
 * @property previous an edit's copy of the booking as last synced (rulebook JSON), for the overtime reopen notice the
 *   replay sends ([us.projectplanner.android.data.OvertimeReopenNotices]; iOS `previousBooking`).
 * @property summary the booking after the change, for "Not synced".
 * @property timestampFields a create's `timestampFields` (fields in [set] holding epoch milliseconds, written as
 *   Timestamps). Empty for an edit.
 * @property withWriteMetadata a create's `withWriteMetadata`. An edit always carries the write metadata.
 * @property builder a create's [CreateDocument.builder] (rulebook 1.123.0). A create queued without it (an older entry,
 *   the known issue #49 shape: numbers in its date fields and no `timestampFields`) is never written: [createDocument]
 *   is null and the replay counts it as a failed try.
 */
@Serializable
data class BookingSavePayload(
    val collection: String,
    val documentId: String,
    val isCreate: Boolean,
    val set: JsonObject,
    val remove: List<String> = emptyList(),
    val serverTimeFields: List<String> = emptyList(),
    val timeZone: String,
    val baselineFingerprint: String? = null,
    val previous: JsonObject? = null,
    val summary: SyncSummaryBooking? = null,
    val timestampFields: List<String> = emptyList(),
    val withWriteMetadata: Boolean = true,
    val builder: String? = null,
) {
    /** The stored booking once this save lands: its [previous] copy (none for a create) with [remove] and [set] applied. */
    fun landed(): JsonObject = storedAfter(if (isCreate) JsonObject(emptyMap()) else previous ?: JsonObject(emptyMap()), set, remove)

    /** A create as the rulebook's create builder gave it, for the writer's `createDocument`; null without its [builder]. */
    fun createDocument(): CreateDocument? =
        builder?.let { CreateDocument(it, documentId, set, timestampFields, serverTimeFields, withWriteMetadata) }

    companion object {
        /**
         * A queued create of [document] (a `bookingCreateDocument` or `managerSiteBookingCreateDocument` answer) in
         * [collection] of [organizationId], taken in [timeZone]. Null, nothing to queue, when the writer would never
         * write it there ([CreateDocumentFields.problem]: another builder's collection, an id mismatch, a Timestamp field
         * that is not a number, a dotted key; plan 1.123.0 #203 L3): queued, it would only fail at the replay.
         */
        fun create(
            organizationId: String,
            collection: String,
            document: CreateDocument,
            timeZone: String,
            summary: SyncSummaryBooking? = null,
        ): BookingSavePayload? {
            val path = "organizations/${organizationId.trim()}/$collection/${document.documentId}"
            if (CreateDocumentFields.problem(document, path) != null) return null
            return BookingSavePayload(
                collection = collection,
                documentId = document.documentId,
                isCreate = true,
                set = document.set,
                serverTimeFields = document.serverTimeFields,
                timeZone = timeZone,
                summary = summary,
                timestampFields = document.timestampFields,
                withWriteMetadata = document.withWriteMetadata,
                builder = document.builder,
            )
        }
    }
}

/**
 * A queued booking delete with its tombstone ([OutboxOperation.BOOKING_DELETE]). Only `bookings` and
 * `managerSiteBookings` are ever queued (`bookingDeleteOfflineAction`).
 *
 * @property fingerprint `bookingDeleteFingerprint` of the booking as last synced from the server, taken in [timeZone].
 * @property summary the booking as it was, for "Not synced".
 * @property stored the document as the person saw it, to tell on "Not synced" that it was moved to another job or place
 *   meanwhile (iOS keeps the whole booking); null in an older entry, which then says nothing about the place.
 * @property taken the booking's own create, when it had been handed to Firestore ([OutboxEntry.handedOver]) and its answer
 *   was never heard, with the edits queued after it: they go back in the queue when the person undoes the delete.
 */
@Serializable
data class BookingDeletePayload(
    val collection: String,
    val documentId: String,
    val fingerprint: String,
    val timeZone: String,
    val summary: SyncSummaryBooking? = null,
    val stored: JsonObject? = null,
    val taken: List<OutboxEntry> = emptyList(),
)

/**
 * One booking a queued Replace removes (iOS `OfflineReplacedBooking`).
 *
 * @property fingerprint `bookingDeleteFingerprint` as last synced from the server (a queued edit's baseline).
 * @property createdOffline its own create was still queued when Replace was chosen: it is never sent
 *   (`offlineReplaceReplayDecision` target `dropLocal`). False when that create had been handed to Firestore
 *   ([OutboxEntry.handedOver]): it is then deleted as a stored booking.
 * @property taken the oldest queued create or edit of this booking that the Replace took out of the queue; it goes
 *   back in the queue if the Replace is undone, discarded or refused, so nothing the person did offline is lost.
 * @property alsoTaken the booking's later queued saves the Replace took too (edits that could not join the first, for
 *   example a field inside another field); they go back with [taken].
 * @property stored the document as the booker saw it, for "Not synced" as [BookingDeletePayload.stored].
 */
@Serializable
data class ReplacedBookingPayload(
    val collection: String,
    val documentId: String,
    val fingerprint: String,
    val createdOffline: Boolean = false,
    val taken: OutboxEntry? = null,
    val summary: SyncSummaryBooking? = null,
    val alsoTaken: List<OutboxEntry> = emptyList(),
    val stored: JsonObject? = null,
) {
    /** Every queued save this row took, oldest first. */
    fun allTaken(): List<OutboxEntry> = listOfNotNull(taken) + alsoTaken
}

/**
 * A Replace chosen offline ([OutboxOperation.BOOKING_REPLACE]): the new booking (a create) and each replaced
 * booking's delete with its tombstone, replayed as one transaction through `offlineReplaceReplayDecision`.
 */
@Serializable
data class BookingReplacePayload(
    val booking: BookingSavePayload,
    val replaced: List<ReplacedBookingPayload>,
)

/**
 * A new document queued whole ([OutboxOperation.LEAVE_CREATE]): a leave request, as `holidayRequestCreateDocument`
 * gave it. Replayed through [us.projectplanner.android.data.write.FirestoreWriter.createDocument].
 *
 * @property timestampFields the create builder's `timestampFields` (written as Timestamps).
 * @property builder the [CreateDocument.builder] that made it. Without it (an older entry) it is never written:
 *   [createDocument] is null and the replay counts it as a failed try.
 */
@Serializable
data class DocumentCreatePayload(
    val documentPath: String,
    val set: JsonObject,
    val withMetadata: Boolean = true,
    val serverTimeFields: List<String> = emptyList(),
    val timestampFields: List<String> = emptyList(),
    val builder: String? = null,
) {
    /** The document id: [documentPath]'s last part. */
    val documentId: String get() = documentPath.trim().trimEnd('/').substringAfterLast('/')

    /** The create as the rulebook's create builder gave it, for the writer's `createDocument`; null without its [builder]. */
    fun createDocument(): CreateDocument? =
        builder?.let { CreateDocument(it, documentId, set, timestampFields, serverTimeFields, withMetadata) }

    companion object {
        /**
         * A queued create of [document] (a `holidayRequestCreateDocument` answer) at [documentPath]. Null, nothing to
         * queue, when the writer would never write it there ([CreateDocumentFields.problem]; plan 1.123.0 #203 L3).
         */
        fun of(documentPath: String, document: CreateDocument): DocumentCreatePayload? {
            if (CreateDocumentFields.problem(document, documentPath) != null) return null
            return DocumentCreatePayload(
                documentPath = documentPath,
                set = document.set,
                withMetadata = document.withWriteMetadata,
                serverTimeFields = document.serverTimeFields,
                timestampFields = document.timestampFields,
                builder = document.builder,
            )
        }
    }
}
