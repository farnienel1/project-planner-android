package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Booking deletes, tombstones, Replace (online and queued) and their offline replay (RULEBOOK §2 "Conflicts", "Offline
 * delete", "Offline Replace"; §5 Replace). Web lib/canonical/bookingTombstones.ts, bookingReplace.ts, onlineReplace.ts,
 * offlineReplace.ts, offlinePolicy.ts. iOS twins: `CanonicalBusinessEngine` in Rulebook+OfflineDelete.swift, Rulebook+OfflineReplace.swift,
 * Rulebook+OfflineSyncResults.swift, and `bookingTombstonePath` / `bookingTombstoneWriteFields` /
 * `bookingReplaceWrites` beside them. Kotlin only passes inputs and returns answers; a null return means the engine had
 * no answer, and nothing is written or removed on a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())
private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull
private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

/** The collection names the booking rules read. Names only: which may be deleted offline or replaced is the rulebook's. */
object BookingCollection {
    const val LABOUR = "bookings"
    const val MANAGER_SCHEDULE = "managerSiteBookings"
    const val SUBCONTRACTOR = "subcontractorBookings"
}

/** The answers `offlineDeleteReplayDecision` gives (`OFFLINE_DELETE_REPLAY_DECISIONS`). Names only. */
object OfflineDeleteDecision {
    const val APPLY = "apply"
    const val DROP_LOCAL = "dropLocal"
    const val ALREADY_GONE = "alreadyGone"
    const val REFUSE_CHANGED = "refuseChanged"
    const val REFUSE_PERMISSION = "refusePermission"
}

/** The answers `offlineReplaceReplayDecision` gives (`OFFLINE_REPLACE_REPLAY_DECISIONS`). Names only. */
object OfflineReplaceDecision {
    const val APPLY = "apply"
    const val CREATE_ONLY = "createOnly"
    const val ALREADY_APPLIED = "alreadyApplied"
    const val DROP_LOCAL = "dropLocal"
    const val REFUSE_CHANGED = "refuseChanged"
    const val REFUSE_PERMISSION = "refusePermission"
}

/** The answers `onlineReplaceDecision` gives (`ONLINE_REPLACE_DECISIONS`). Names only. */
object OnlineReplaceDecision {
    const val APPLY = "apply"
    const val ALREADY_SAVED = "alreadySaved"
    const val REFUSE_UNUSABLE = "refuseUnusable"
    const val REFUSE_NOT_SHOWN = "refuseNotShown"
    /** Only for a stored booking edited with Replace, which Android has not got. */
    const val REFUSE_BOOKING_GONE = "refuseBookingGone"
    const val REFUSE_ALREADY_GONE = "refuseAlreadyGone"
    const val REFUSE_CHANGED = "refuseChanged"
    const val REFUSE_PERMISSION = "refusePermission"
}

/** The answers `offlineDeleteRefusalDecision` / `offlineReplaceRefusalDecision` give. Names only. */
object OfflineRefusalDecision {
    const val ALREADY_GONE = "alreadyGone"
    const val REFUSE_PERMISSION = "refusePermission"
    const val RETRY = "retry"
}

/** The answers `offlineReplaceOrganizationReadDecision` gives. Names only. */
object OfflineOrganizationReadDecision {
    const val WAIT = "wait"
    const val REFUSE_PERMISSION = "refusePermission"
}

// MARK: - Tombstones

/**
 * `bookingTombstonePath(organizationId, bookingId)` → `organizations/{orgId}/deletedBookings/{bookingId}`;
 * [Answered.value] null when an id is unusable. iOS: `CanonicalBusinessEngine.bookingTombstonePath`.
 */
suspend fun RulebookEngine.bookingTombstonePath(organizationId: String, bookingId: String): Answered<String>? =
    when (val v = answer("bookingTombstonePath", JsonPrimitive(organizationId), JsonPrimitive(bookingId))) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }

/**
 * `bookingTombstoneWriteFields({ bookingId, collection, deletedBy, deletedFrom: 'android' })` → the tombstone's fields
 * (no write metadata; the app adds the server `deletedAt`, RULEBOOK §2). [Answered.value] null when an input is
 * unusable. iOS: `CanonicalBusinessEngine.bookingTombstoneWriteFields(…, deletedFrom: "ios")`.
 */
suspend fun RulebookEngine.bookingTombstoneWriteFields(bookingId: String, collection: String, deletedBy: String): Answered<JsonObject>? =
    when (val v = answer("bookingTombstoneWriteFields", JsonObject(mapOf(
        "bookingId" to JsonPrimitive(bookingId),
        "collection" to JsonPrimitive(collection),
        "deletedBy" to JsonPrimitive(deletedBy),
        "deletedFrom" to JsonPrimitive("android"),
    )))) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonObject)?.let { Answered(it) }
    }

/**
 * `bookingDeleteOfflineAction(collection)` → `booking.delete` or `booking.delete_subcontractor` (online only).
 * iOS: `CanonicalBusinessEngine.bookingDeleteOfflineAction`.
 */
suspend fun RulebookEngine.bookingDeleteOfflineAction(collection: String): String? =
    call("bookingDeleteOfflineAction", args(JsonPrimitive(collection)), memo = true).valueOrNull().asText()

/**
 * `bookingDeleteFingerprint(booking, timeZone)`: every field an edit can change, as one text. [booking] is a stored
 * booking as rulebook JSON (Firestore Timestamps as `{seconds, nanoseconds}`) with its `collection`; [timeZone] the
 * organisation's IANA zone. iOS: `CanonicalBusinessEngine.bookingDeleteFingerprint`.
 */
suspend fun RulebookEngine.bookingDeleteFingerprint(booking: JsonObject, timeZone: String): String? =
    answer("bookingDeleteFingerprint", booking, JsonPrimitive(timeZone)).asText()

/**
 * `bookingReplayRefusedIsFinal({ code, isCreate })`: a refused queued booking save is dropped, not retried. iOS:
 * `BookingWritePatch.isRefusedFinal` through `CanonicalBusinessEngine.bookingReplayRefusedIsFinal`.
 */
suspend fun RulebookEngine.bookingReplayRefusedIsFinal(code: String?, isCreate: Boolean): Boolean? =
    call(
        "bookingReplayRefusedIsFinal",
        args(JsonObject(mapOf("code" to str(code), "isCreate" to JsonPrimitive(isCreate)))),
        memo = true,
    ).valueOrNull().asBool()

// MARK: - Offline delete

/** A queued offline delete as the rulebook reads it (`QueuedOfflineDelete`). */
data class QueuedBookingDelete(
    val bookingId: String,
    val collection: String,
    /** `bookingDeleteFingerprint` of the booking as last synced from the server, or as last given to Firestore when that is newer. */
    val fingerprint: String,
    /** True only when the booking's own create was never given to Firestore (RULEBOOK §2, 1.203.3). */
    val createdOffline: Boolean = false,
)

/**
 * `offlineDeleteReplayDecision({ queued, live, tombstoned, mayDelete, timeZone })` → one of [OfflineDeleteDecision].
 * [live] is the stored booking (rulebook JSON) or null when missing; [mayDelete] null when this phone cannot judge it
 * (the security rules decide). iOS: `CanonicalBusinessEngine.offlineDeleteReplayDecision`.
 */
suspend fun RulebookEngine.offlineDeleteReplayDecision(
    queued: QueuedBookingDelete,
    live: JsonObject?,
    tombstoned: Boolean,
    mayDelete: Boolean?,
    timeZone: String,
): String? {
    val input = LinkedHashMap<String, JsonElement>()
    input["queued"] = JsonObject(mapOf(
        "bookingId" to JsonPrimitive(queued.bookingId),
        "collection" to JsonPrimitive(queued.collection),
        "fingerprint" to JsonPrimitive(queued.fingerprint),
        "createdOffline" to JsonPrimitive(queued.createdOffline),
    ))
    input["live"] = live ?: JsonNull
    input["tombstoned"] = JsonPrimitive(tombstoned)
    if (mayDelete != null) input["mayDelete"] = JsonPrimitive(mayDelete)
    input["timeZone"] = JsonPrimitive(timeZone)
    return answer("offlineDeleteReplayDecision", JsonObject(input)).asText()
}

/**
 * `offlineLookIsFinal({ decision, missingWithoutTombstone, ownWritesLanded })` (RULEBOOK §2, 1.203.3, P971): may the phone
 * act on what the replay of a queued delete or Replace read, or can one of its own writes still be on its way? Asked inside
 * the transaction, on each run of it, before anything is written. [decision] is one of [OfflineDeleteDecision] or
 * [OfflineReplaceDecision]; [missingWithoutTombstone] whether a booking the item takes out was read as missing without its
 * tombstone; [ownWritesLanded] whether Firestore had answered every write of this phone before the look began. iOS takes it
 * with its first update after the launch.
 */
suspend fun RulebookEngine.offlineLookIsFinal(decision: String, missingWithoutTombstone: Boolean, ownWritesLanded: Boolean): Boolean? =
    call("offlineLookIsFinal", args(JsonObject(mapOf(
        "decision" to JsonPrimitive(decision),
        "missingWithoutTombstone" to JsonPrimitive(missingWithoutTombstone),
        "ownWritesLanded" to JsonPrimitive(ownWritesLanded),
    ))), memo = true).valueOrNull().asBool()

/**
 * `offlineDeleteRefusalDecision(code)` → one of [OfflineRefusalDecision]. [code] is the Firestore error code text
 * (`not-found`, `permission-denied`, …). iOS: `CanonicalBusinessEngine.offlineDeleteRefusalDecision`.
 */
suspend fun RulebookEngine.offlineDeleteRefusalDecision(code: String?): String? =
    call("offlineDeleteRefusalDecision", args(str(code)), memo = true).valueOrNull().asText()

// MARK: - Replace

/** One booking a Replace removes, or the booking it saves (`BookingReplaceRef`). */
data class BookingRef(val collection: String, val bookingId: String)

/** One replaced booking's delete in `bookingReplaceWrites`' plan. */
data class BookingReplaceDelete(
    val collection: String,
    val bookingId: String,
    val path: String,
    val tombstonePath: String,
    /** The tombstone's fields; the app adds its server `deletedAt`. */
    val tombstone: JsonObject,
)

/** `bookingReplaceWrites`' answer: the booking's path and each delete with its tombstone. */
data class BookingReplacePlan(val bookingPath: String, val deletes: List<BookingReplaceDelete>)

/**
 * `bookingReplaceWrites({ organizationId, booking, replaced, deletedBy, deletedFrom: 'android' })`: the one batch of a
 * Replace. [Answered.value] null when the rulebook says nothing may be written (an unusable id, nothing replaced, the
 * batch limit). iOS: `CanonicalBusinessEngine.bookingReplaceWrites`.
 */
suspend fun RulebookEngine.bookingReplaceWrites(
    organizationId: String,
    booking: BookingRef,
    replaced: List<BookingRef>,
    deletedBy: String,
): Answered<BookingReplacePlan>? {
    val v = answer("bookingReplaceWrites", JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "booking" to booking.json(),
        "replaced" to JsonArray(replaced.map { it.json() }),
        "deletedBy" to JsonPrimitive(deletedBy),
        "deletedFrom" to JsonPrimitive("android"),
    ))) ?: return null
    if (v is JsonNull) return Answered(null)
    val obj = v as? JsonObject ?: return null
    val bookingPath = obj["bookingPath"].asText() ?: return null
    val deletes = (obj["deletes"] as? JsonArray ?: return null).map { item ->
        val d = item as? JsonObject ?: return null
        BookingReplaceDelete(
            collection = d["collection"].asText() ?: return null,
            bookingId = d["bookingId"].asText() ?: return null,
            path = d["path"].asText() ?: return null,
            tombstonePath = d["tombstonePath"].asText() ?: return null,
            tombstone = d["tombstone"] as? JsonObject ?: return null,
        )
    }
    return Answered(BookingReplacePlan(bookingPath, deletes))
}

private fun BookingRef.json() = JsonObject(mapOf("collection" to JsonPrimitive(collection), "bookingId" to JsonPrimitive(bookingId)))

/** One replaced booking of an online Replace, as its transaction read it (`OnlineReplaceTarget`). */
data class OnlineReplaceTarget(
    val collection: String,
    val bookingId: String,
    /** `bookingDeleteFingerprint` of the booking as the booker was shown it; null when it was not shown. */
    val fingerprint: String?,
    /** The stored booking (rulebook JSON), or null when the read found it missing. */
    val live: JsonObject?,
    val tombstoned: Boolean,
    /** `canDeleteBooking` on the live booking; null when it was not asked (the security rules decide). */
    val mayDelete: Boolean? = null,
)

/** `onlineReplaceDecision`'s answer. */
data class OnlineReplaceResult(
    /** One of [OnlineReplaceDecision]. Only [OnlineReplaceDecision.APPLY] writes. */
    val decision: String,
    /** The replaced bookings to delete with their tombstones (every one, only for `apply`). */
    val deletes: List<BookingRef>,
    /** The refusal's words, else null. */
    val message: String?,
)

/**
 * `onlineReplaceDecision({ booking, replaced, timeZone })` (RULEBOOK §5 "Online", 1.168.0, P712): may a Replace chosen
 * online go on, asked inside its transaction before any write? [booking] is the new booking, [exists] and [tombstoned]
 * what the transaction read of it and its tombstone. `mayCreate` is not passed, as on web: the security rules decide.
 * iOS decides the same in `FirebaseBackend.runReplaceTransaction` until it syncs 1.168.0. A queued Replace asks
 * [offlineReplaceReplayDecision] instead.
 */
suspend fun RulebookEngine.onlineReplaceDecision(
    booking: BookingRef,
    exists: Boolean,
    tombstoned: Boolean,
    replaced: List<OnlineReplaceTarget>,
    timeZone: String,
): OnlineReplaceResult? {
    val obj = answer("onlineReplaceDecision", JsonObject(mapOf(
        "booking" to JsonObject(booking.json() + mapOf("exists" to JsonPrimitive(exists), "tombstoned" to JsonPrimitive(tombstoned))),
        "replaced" to JsonArray(replaced.map {
            val row = LinkedHashMap<String, JsonElement>()
            row["collection"] = JsonPrimitive(it.collection)
            row["bookingId"] = JsonPrimitive(it.bookingId)
            row["fingerprint"] = str(it.fingerprint)
            // Only an explicit null is "missing" to the rule; a read row always has its answer.
            row["live"] = it.live ?: JsonNull
            row["tombstoned"] = JsonPrimitive(it.tombstoned)
            if (it.mayDelete != null) row["mayDelete"] = JsonPrimitive(it.mayDelete)
            JsonObject(row)
        }),
        "timeZone" to JsonPrimitive(timeZone),
    ))) as? JsonObject ?: return null
    return OnlineReplaceResult(
        decision = obj["decision"].asText() ?: return null,
        deletes = (obj["deletes"] as? JsonArray ?: return null).map { item ->
            val d = item as? JsonObject ?: return null
            BookingRef(d["collection"].asText() ?: return null, d["bookingId"].asText() ?: return null)
        },
        message = when (val m = obj["message"]) {
            null, is JsonNull -> null
            else -> m.asText() ?: return null
        },
    )
}

/** One replaced booking as the phone queued it (`QueuedOfflineReplaceTarget`). */
data class QueuedReplaceTarget(
    val collection: String,
    val bookingId: String,
    /** `bookingDeleteFingerprint` as last synced from the server, or as last given to Firestore when that is newer. */
    val fingerprint: String,
    /** As [QueuedBookingDelete.createdOffline]. */
    val createdOffline: Boolean = false,
)

/** What the replay read for one replaced booking (`OfflineReplaceLiveTarget`). */
data class ReplaceLiveTarget(
    val collection: String,
    val bookingId: String,
    /** The stored booking (rulebook JSON), or null when the read found it missing. */
    val live: JsonObject?,
    val tombstoned: Boolean,
    /** `canDeleteBooking` on the live booking; null when this phone cannot judge it (the rules decide). */
    val mayDelete: Boolean?,
)

/** One target's outcome in `offlineReplaceReplayDecision`'s answer. */
data class ReplaceTargetOutcome(val collection: String, val bookingId: String, val outcome: String)

/** `offlineReplaceReplayDecision`'s answer. */
data class OfflineReplaceResult(
    /** One of [OfflineReplaceDecision]. */
    val decision: String,
    /** The replaced bookings to delete with their tombstones (only for `apply`). */
    val deletes: List<BookingRef>,
    val targets: List<ReplaceTargetOutcome>,
    /** The refusal's message (`OFFLINE_REPLACE_CHANGED_MESSAGE` / `_REFUSED_MESSAGE`), else null. */
    val message: String?,
)

/**
 * `offlineReplaceReplayDecision({ queued, newBooking, replaced, mayCreate, timeZone })`. [mayCreate] null when this
 * phone cannot judge it. iOS: `CanonicalBusinessEngine.offlineReplaceReplayDecision` (Rulebook+OfflineReplace.swift).
 */
suspend fun RulebookEngine.offlineReplaceReplayDecision(
    booking: BookingRef,
    queuedReplaced: List<QueuedReplaceTarget>,
    newBookingDeleted: Boolean,
    newBookingExists: Boolean,
    newBookingTombstoned: Boolean,
    replaced: List<ReplaceLiveTarget>,
    mayCreate: Boolean?,
    timeZone: String,
): OfflineReplaceResult? {
    val input = LinkedHashMap<String, JsonElement>()
    input["queued"] = JsonObject(mapOf(
        "booking" to booking.json(),
        "replaced" to JsonArray(queuedReplaced.map {
            JsonObject(mapOf(
                "bookingId" to JsonPrimitive(it.bookingId),
                "collection" to JsonPrimitive(it.collection),
                "fingerprint" to JsonPrimitive(it.fingerprint),
                "createdOffline" to JsonPrimitive(it.createdOffline),
            ))
        }),
        "newBookingDeleted" to JsonPrimitive(newBookingDeleted),
    ))
    input["newBooking"] = JsonObject(mapOf(
        "exists" to JsonPrimitive(newBookingExists),
        "tombstoned" to JsonPrimitive(newBookingTombstoned),
    ))
    input["replaced"] = JsonArray(replaced.map {
        val row = LinkedHashMap<String, JsonElement>()
        row["bookingId"] = JsonPrimitive(it.bookingId)
        row["collection"] = JsonPrimitive(it.collection)
        // Only an explicit null is "missing" to the rule; a read row always has its answer.
        row["live"] = it.live ?: JsonNull
        row["tombstoned"] = JsonPrimitive(it.tombstoned)
        if (it.mayDelete != null) row["mayDelete"] = JsonPrimitive(it.mayDelete)
        JsonObject(row)
    })
    if (mayCreate != null) input["mayCreate"] = JsonPrimitive(mayCreate)
    input["timeZone"] = JsonPrimitive(timeZone)
    val obj = answer("offlineReplaceReplayDecision", JsonObject(input)) as? JsonObject ?: return null
    val decision = obj["decision"].asText() ?: return null
    val deletes = (obj["deletes"] as? JsonArray ?: return null).map { item ->
        val d = item as? JsonObject ?: return null
        BookingRef(d["collection"].asText() ?: return null, d["bookingId"].asText() ?: return null)
    }
    val targets = (obj["targets"] as? JsonArray ?: return null).map { item ->
        val t = item as? JsonObject ?: return null
        ReplaceTargetOutcome(
            t["collection"].asText() ?: return null,
            t["bookingId"].asText() ?: return null,
            t["outcome"].asText() ?: return null,
        )
    }
    val message = when (val m = obj["message"]) {
        null, is JsonNull -> null
        else -> m.asText() ?: return null
    }
    return OfflineReplaceResult(decision, deletes, targets, message)
}

/**
 * `offlineReplaceRefusalDecision(code)` → one of [OfflineRefusalDecision]. iOS:
 * `CanonicalBusinessEngine.offlineReplaceRefusalDecision`.
 */
suspend fun RulebookEngine.offlineReplaceRefusalDecision(code: String?): String? =
    call("offlineReplaceRefusalDecision", args(str(code)), memo = true).valueOrNull().asText()

/**
 * `offlineReplaceOrganizationReadDecision({ code, exists })` → one of [OfflineOrganizationReadDecision]: whether a
 * queued Replace for another company waits for that company's settings. iOS:
 * `CanonicalBusinessEngine.offlineReplaceOrganizationReadDecision`.
 */
suspend fun RulebookEngine.offlineReplaceOrganizationReadDecision(code: String?, exists: Boolean?): String? {
    val input = LinkedHashMap<String, JsonElement>()
    if (code != null) input["code"] = JsonPrimitive(code)
    if (exists != null) input["exists"] = JsonPrimitive(exists)
    return call("offlineReplaceOrganizationReadDecision", args(JsonObject(input)), memo = true).valueOrNull().asText()
}

/**
 * `offlinePendingBookingOverlay({ stored, queue, collection, organizationId, userId })` (1.170.0, P152 / P689; RULEBOOK §2
 * "Who is free, on the phone that made the change"): [stored], the server's rows of [collection], with this phone's
 * waiting changes laid over them. [queue] is oldest first, each `{ operation: save | delete | replace, organizationId,
 * userId, collection, bookingId, booking?, replaced?: [{ collection, bookingId }] }`. The rows no waiting change touches
 * come back as they went in, then the waiting bookings, each under the server's spelling of its id. Null without an answer.
 * iOS: `BookingStore.overlayingPendingOutbox` and `ManagerScheduleStore.withoutQueuedDeletes` (Swift, until it calls this).
 */
suspend fun RulebookEngine.offlinePendingBookingOverlay(
    stored: List<JsonObject>,
    queue: List<JsonObject>,
    collection: String,
    organizationId: String,
    userId: String?,
): List<JsonObject>? {
    val rows = answer(
        "offlinePendingBookingOverlay",
        JsonObject(mapOf(
            "stored" to JsonArray(stored), "queue" to JsonArray(queue), "collection" to str(collection),
            "organizationId" to str(organizationId), "userId" to str(userId),
        )),
    ) as? JsonArray ?: return null
    return rows.map { it as? JsonObject ?: return null }
}
