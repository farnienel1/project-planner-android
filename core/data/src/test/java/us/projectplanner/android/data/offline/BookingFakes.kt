package us.projectplanner.android.data.offline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * Stand-ins for the booking queue's tests and [us.projectplanner.android.data.BookingSaver]'s. The canned answers copy
 * what web lib/canonical (bookingTombstones.ts, bookingReplace.ts, onlineReplace.ts, offlineReplace.ts, offlinePolicy.ts,
 * offlineSyncResults.ts) answers for the cases used here, checked with node against the packed canonical-business.js
 * (`onlineReplaceDecision` was read from web's source). They are simplified in one way: a stored booking's fingerprint is
 * its `fp` field (the real `bookingDeleteFingerprint` reads every editable field). The real rulebook is tested on the
 * emulator (core/rulebook BookingOfflineRulesTest, core/data BookingReplayEngineTest).
 */

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonElement?.flag(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/** `offlineDeleteRefusalDecision` / `offlineReplaceRefusalDecision`. */
private fun refusal(code: String?) = JsonPrimitive(
    when (code) {
        "not-found" -> "alreadyGone"
        "permission-denied" -> "refusePermission"
        else -> "retry"
    },
)

/**
 * The target outcome `offlineReplaceReplayDecision` gives one queued replaced booking, in the JS order: the new
 * booking itself → `refusePermission`; created offline → `dropLocal`; no read row → `refuseChanged`; tombstoned or read
 * as missing (`live: null`) → `alreadyGone`; not read (`live` absent) → `refuseChanged`; then permission, fingerprint.
 */
private fun targetOutcome(queued: JsonObject, live: JsonObject?, newBookingId: String?): String {
    if (newBookingId != null && queued["bookingId"].text().equals(newBookingId, ignoreCase = true)) return "refusePermission"
    if (queued["createdOffline"].flag() == true) return "dropLocal"
    if (live == null) return "refuseChanged"
    val stored = live["live"]
    if (live["tombstoned"].flag() == true || stored is JsonNull) return "alreadyGone"
    if (stored == null) return "refuseChanged"
    if (live["mayDelete"].flag() == false) return "refusePermission"
    if ((stored as JsonObject)["fp"].text() != queued["fingerprint"].text()) return "refuseChanged"
    return "delete"
}

internal const val REPLACE_CHANGED = "Changed on another device — not replaced"
internal const val REPLACE_REFUSED =
    "Not replaced — you can no longer remove the existing booking, so both bookings are as they were"

/** The words of `onlineReplaceDecision`'s refusals (web bookingSaveText.ts `BOOKING_REPLACE_*_MESSAGE`). */
private val ONLINE_REPLACE_WORDS = mapOf(
    "refuseUnusable" to "This booking could not replace the existing one. Nothing was saved.",
    "refuseNotShown" to "The existing booking is no longer on this phone — refresh and try again. Nothing was saved.",
    "refuseAlreadyGone" to "The existing booking was already removed on another device — not replaced.",
    "refuseChanged" to "Changed on another device — not replaced.",
    "refusePermission" to "Not replaced — you can no longer remove the existing booking.",
)

internal val cannedBookingRules: Map<String, (JsonArray) -> JsonElement> = cannedOfflineRules + mapOf(
    // The 1.124.0 pack's answers (node run, 14 Dec) for these ids.
    "offlineAvailability" to { a ->
        JsonPrimitive(
            when (a[0].jsonPrimitive.content) {
                "profile.own_fields", "notifications.own_toggles", "booking.create", "booking.edit", "booking.delete",
                "booking.replace", "annual_leave.request", "works.my_list", "notifications.mark_read" -> "allowedOffline"
                "annual_leave.cancel_request", "annual_leave.change_slot" -> "onlineOnly"
                else -> "onlineOnly"
            },
        )
    },
    "bookingTombstonePath" to { a ->
        val org = a[0].jsonPrimitive.content
        val id = a[1].jsonPrimitive.content
        if (org.isBlank() || id.isBlank()) JsonNull else JsonPrimitive("organizations/$org/deletedBookings/$id")
    },
    "bookingTombstoneWriteFields" to { a -> a[0].jsonObject },
    "bookingDeleteOfflineAction" to { a ->
        JsonPrimitive(if (a[0].jsonPrimitive.content == "subcontractorBookings") "booking.delete_subcontractor" else "booking.delete")
    },
    // node: not-found final for an edit only; permission-denied final for both; anything else retried.
    "bookingReplayRefusedIsFinal" to { a ->
        val o = a[0].jsonObject
        val code = o["code"].text()
        val isCreate = o["isCreate"].flag() == true
        JsonPrimitive(code == "permission-denied" || (code == "not-found" && !isCreate))
    },
    "offlineDeleteRefusalDecision" to { a -> refusal(a[0].text()) },
    "offlineReplaceRefusalDecision" to { a -> refusal(a[0].text()) },
    "offlineDeleteReplayDecision" to { a ->
        val o = a[0].jsonObject
        val queued = o["queued"]!!.jsonObject
        val live = o["live"]
        JsonPrimitive(
            when {
                queued["createdOffline"].flag() == true -> "dropLocal"
                o["tombstoned"].flag() == true || live == null || live is JsonNull -> "alreadyGone"
                o["mayDelete"].flag() == false -> "refusePermission"
                (live as JsonObject)["fp"].text() != queued["fingerprint"].text() -> "refuseChanged"
                else -> "apply"
            },
        )
    },
    // web offlineReplace.ts 1.203.3, in its order.
    "offlineLookIsFinal" to { a ->
        val o = a[0].jsonObject
        JsonPrimitive(
            o["ownWritesLanded"].flag() == true || when (o["decision"].text()) {
                "dropLocal", "alreadyApplied", "refusePermission" -> true
                "alreadyGone", "createOnly", "apply" -> o["missingWithoutTombstone"].flag() == false
                else -> false
            },
        )
    },
    "offlineReplaceReplayDecision" to { a ->
        val o = a[0].jsonObject
        val queued = o["queued"]!!.jsonObject
        val newBooking = o["newBooking"]!!.jsonObject
        val rows = o["replaced"]!!.jsonArray.map { it.jsonObject }
        fun result(decision: String, deletes: List<JsonObject> = emptyList(), targets: List<JsonObject> = emptyList(), message: String? = null) =
            JsonObject(mapOf(
                "decision" to JsonPrimitive(decision),
                "deletes" to JsonArray(deletes),
                "targets" to JsonArray(targets),
                "message" to (message?.let(::JsonPrimitive) ?: JsonNull),
            ))
        when {
            queued["newBookingDeleted"].flag() == true -> result("dropLocal")
            newBooking["exists"].flag() == true || newBooking["tombstoned"].flag() == true -> result("alreadyApplied")
            else -> {
                val targets = queued["replaced"]!!.jsonArray.map { it.jsonObject }.map { q ->
                    val live = rows.firstOrNull {
                        it["collection"].text() == q["collection"].text() &&
                            it["bookingId"].text().equals(q["bookingId"].text(), ignoreCase = true)
                    }
                    JsonObject(mapOf(
                        "collection" to q["collection"]!!,
                        "bookingId" to q["bookingId"]!!,
                        "outcome" to JsonPrimitive(targetOutcome(q, live, queued["booking"]?.jsonObject?.get("bookingId").text())),
                    ))
                }
                val outcomes = targets.map { it["outcome"].text() }
                val ref = { t: JsonObject -> JsonObject(mapOf("collection" to t["collection"]!!, "bookingId" to t["bookingId"]!!)) }
                when {
                    "refusePermission" in outcomes || o["mayCreate"].flag() == false ->
                        result("refusePermission", targets = targets, message = REPLACE_REFUSED)
                    "refuseChanged" in outcomes -> result("refuseChanged", targets = targets, message = REPLACE_CHANGED)
                    "delete" in outcomes -> result("apply", targets.filter { it["outcome"].text() == "delete" }.map(ref), targets)
                    else -> result("createOnly", targets = targets)
                }
            }
        }
    },
    // web onlineReplace.ts for a new booking, in its order (`mayCreate` is never passed; Android edits none with Replace).
    "onlineReplaceDecision" to { a ->
        val o = a[0].jsonObject
        val booking = o["booking"]!!.jsonObject
        val rows = o["replaced"]!!.jsonArray.map { it.jsonObject }
        fun gone(row: JsonObject) = row["tombstoned"].flag() == true || row["live"] is JsonNull
        fun changed(row: JsonObject) = (row["live"] as? JsonObject)?.get("fp").text() != row["fingerprint"].text()
        val stopped = rows.firstOrNull { gone(it) || changed(it) }
        val decision = when {
            rows.isEmpty() || rows.any { it["bookingId"].text().equals(booking["bookingId"].text(), ignoreCase = true) } -> "refuseUnusable"
            booking["exists"].flag() == true || booking["tombstoned"].flag() == true ->
                if (rows.all { gone(it) }) "alreadySaved" else "refuseUnusable"
            booking["exists"].flag() != false -> "refuseUnusable"
            rows.any { it["fingerprint"].text().isNullOrBlank() } -> "refuseNotShown"
            stopped != null -> if (gone(stopped)) "refuseAlreadyGone" else "refuseChanged"
            rows.any { it["mayDelete"].flag() == false } -> "refusePermission"
            else -> "apply"
        }
        val deletes = if (decision != "apply") emptyList<JsonObject>() else
            rows.map { JsonObject(mapOf("collection" to it["collection"]!!, "bookingId" to it["bookingId"]!!)) }
        JsonObject(mapOf(
            "decision" to JsonPrimitive(decision),
            "deletes" to JsonArray(deletes),
            "message" to (ONLINE_REPLACE_WORDS[decision]?.let(::JsonPrimitive) ?: JsonNull),
        ))
    },
    "bookingReplaceWrites" to { a ->
        val o = a[0].jsonObject
        val org = o["organizationId"].text()!!
        val booking = o["booking"]!!.jsonObject
        val replaced = o["replaced"]!!.jsonArray.map { it.jsonObject }
        if (replaced.isEmpty()) JsonNull else JsonObject(mapOf(
            "bookingPath" to JsonPrimitive("organizations/$org/${booking["collection"].text()}/${booking["bookingId"].text()}"),
            "deletes" to JsonArray(replaced.map { r ->
                val c = r["collection"].text()
                val id = r["bookingId"].text()
                JsonObject(mapOf(
                    "collection" to JsonPrimitive(c),
                    "bookingId" to JsonPrimitive(id),
                    "path" to JsonPrimitive("organizations/$org/$c/$id"),
                    "tombstonePath" to JsonPrimitive("organizations/$org/deletedBookings/$id"),
                    "tombstone" to JsonObject(mapOf(
                        "bookingId" to JsonPrimitive(id),
                        "collection" to JsonPrimitive(c),
                        "deletedBy" to o["deletedBy"]!!,
                        "deletedFrom" to o["deletedFrom"]!!,
                    )),
                ))
            }),
        ))
    },
    "offlineSyncResultNotificationText" to { a ->
        val n = a[0].jsonPrimitive.content.toInt()
        JsonObject(mapOf(
            "title" to JsonPrimitive("Some changes were not synced"),
            "body" to JsonPrimitive(
                if (n == 1) "1 change from this phone was not saved. Tap to see what happened."
                else "$n changes from this phone were not saved. Tap to see what happened.",
            ),
        ))
    },
    // 1.198.0 (P953), from offlineSyncResults.ts and offlineReplace.ts, run with node.
    "offlineReplaceOrganizationReadDecision" to { a ->
        val read = a[0].jsonObject
        JsonPrimitive(if (read["code"].text() in setOf("permission-denied", "not-found") || read["exists"].flag() == false) "refusePermission" else "wait")
    },
    "offlineBookingRefusedReason" to { a ->
        val read = a[0].jsonObject
        JsonPrimitive(if (read["member"].flag() == false) "leftCompany" else if (read["tombstoned"].flag() == true) "missing" else "permission")
    },
    "offlineSyncResultRows" to { a ->
        JsonArray(a[0].jsonArray.map { it.jsonObject }.map { r ->
            val elsewhere = r["organizationId"].text() != a[2].text()
            JsonObject(mapOf(
                "id" to r.getValue("id"),
                "title" to JsonPrimitive(if (r["kind"].text() == "create") "You tried to book" else "You tried to change"),
                "detail" to JsonPrimitive(when (r["reason"].text()) {
                    "leftCompany" -> "You are no longer in that company"
                    "missing" -> "Deleted on another device"
                    "permission" -> "You no longer have permission"
                    else -> "Changed on another device"
                }),
                "whenText" to JsonPrimitive(r["timeZone"].text() ?: a[1].text()!!),
                "dayKey" to (r["attempted"]?.jsonObject?.get("dayKey")?.takeUnless { elsewhere } ?: JsonNull),
                "openDayLabel" to JsonPrimitive("Open day"),
                "dismissLabel" to JsonPrimitive("Got it"),
            ))
        })
    },
    "BOOKING_REPLAY_REFUSED_MESSAGE" to { _ -> JsonPrimitive("This booking was cancelled or deleted on another device.") },
    "OFFLINE_DELETE_CHANGED_MESSAGE" to { _ -> JsonPrimitive("Changed on another device — not deleted") },
    "OFFLINE_DELETE_REFUSED_MESSAGE" to { _ ->
        JsonPrimitive("Not deleted — you can no longer delete this booking, so it is back on the schedule")
    },
    "OFFLINE_REPLACE_CHANGED_MESSAGE" to { _ -> JsonPrimitive(REPLACE_CHANGED) },
    "OFFLINE_REPLACE_REFUSED_MESSAGE" to { _ -> JsonPrimitive(REPLACE_REFUSED) },
)

/**
 * `offlinePendingBookingOverlay` as web `offlinePendingBookings.ts` answers it (rulebook 1.170.0): this company's and
 * account's waiting saves over the stored rows, the newest copy whole, whatever is deleted or replaced gone, each row
 * under the server's spelling of its id. The real rule is tested on the emulator (core/rulebook BookingOfflineRulesTest).
 */
internal val cannedPendingBookingOverlay: (JsonArray) -> JsonElement = { a ->
    val ask = a[0].jsonObject
    fun key(e: JsonElement?) = e.text().orEmpty().trim().lowercase()
    val saves = LinkedHashMap<String, JsonObject>()
    val removed = mutableSetOf<String>()
    for (item in ask.getValue("queue").jsonArray.map { it.jsonObject }) {
        if (key(item["organizationId"]) != key(ask["organizationId"]) || key(item["userId"]) != key(ask["userId"])) continue
        val id = key(item["bookingId"])
        val here = key(item["collection"]) == key(ask["collection"])
        if (item["operation"].text() == "delete" && here) removed += id
        for (row in (item["replaced"] as? JsonArray).orEmpty()) {
            if (key(row.jsonObject["collection"]) == key(ask["collection"])) removed += key(row.jsonObject["bookingId"])
        }
        val booking = item["booking"] as? JsonObject
        if (here && booking != null) {
            saves -= id
            saves[id] = JsonObject(booking + ("id" to item.getValue("bookingId")))
        }
    }
    val stored = ask.getValue("stored").jsonArray.map { it.jsonObject }
    val spelling = stored.associate { key(it["id"]) to it.getValue("id") }
    JsonArray(
        stored.filter { key(it["id"]) !in saves && key(it["id"]) !in removed } +
            saves.filterKeys { it !in removed }.map { (id, row) -> JsonObject(row + ("id" to (spelling[id] ?: row.getValue("id")))) },
    )
}

private val bookingJson = Json { encodeDefaults = true }
private var nextBookingId = 0

internal fun bookingEntry(operation: String, actionId: String, payload: JsonObject, id: String, createdAtMs: Long, userId: String = "u1") =
    OutboxEntry(
        id = id,
        actionId = actionId,
        operation = operation,
        organizationId = "o1",
        userId = userId,
        entityId = payload["documentId"].text() ?: id,
        payload = payload,
        createdAtMs = createdAtMs,
    )

internal fun deleteEntry(
    documentId: String = "b1",
    fingerprint: String = "fp1",
    collection: String = "bookings",
    id: String = "d${nextBookingId++}",
    createdAtMs: Long = 10L,
    summary: SyncSummaryBooking? = SyncSummaryBooking(dayKey = "2026-11-24", timeSlot = "FULL DAY"),
    stored: JsonObject? = null,
) = bookingEntry(
    OutboxOperation.BOOKING_DELETE, "booking.delete",
    bookingJson.encodeToJsonElement(BookingDeletePayload(collection, documentId, fingerprint, "Europe/London", summary, stored)) as JsonObject,
    id, createdAtMs,
)

/**
 * A queued save. A create's `set` holds its `id`, as every create builder's does (`bookingCreateDocument`), and
 * [timestamps] (field → epoch milliseconds) are its `timestampFields`, and [builder] the create builder it came from
 * (null: an entry queued before rulebook 1.123.0).
 */
internal fun savePayload(
    documentId: String = "b1",
    isCreate: Boolean = false,
    set: Map<String, String> = mapOf("timeSlot" to "AM"),
    remove: List<String> = emptyList(),
    baseline: String? = "fp1",
    collection: String = "bookings",
    timestamps: Map<String, Long> = emptyMap(),
    builder: String? = "bookingCreateDocument",
) = BookingSavePayload(
    collection = collection,
    documentId = documentId,
    isCreate = isCreate,
    set = JsonObject(
        (if (isCreate) mapOf("id" to JsonPrimitive(documentId)) else emptyMap()) +
            set.mapValues { JsonPrimitive(it.value) } + timestamps.mapValues { JsonPrimitive(it.value) },
    ),
    remove = remove,
    serverTimeFields = if (isCreate) listOf("updatedAt") else emptyList(),
    timeZone = "Europe/London",
    baselineFingerprint = if (isCreate) null else baseline,
    summary = SyncSummaryBooking(dayKey = "2026-11-24", timeSlot = set["timeSlot"]),
    timestampFields = timestamps.keys.toList(),
    builder = if (isCreate) builder else null,
)

internal fun saveEntry(
    payload: BookingSavePayload = savePayload(),
    id: String = "s${nextBookingId++}",
    createdAtMs: Long = 10L,
) = bookingEntry(
    OutboxOperation.BOOKING_SAVE, if (payload.isCreate) "booking.create" else "booking.edit",
    bookingJson.encodeToJsonElement(payload) as JsonObject, id, createdAtMs,
)

internal fun replaceEntry(
    newId: String = "new1",
    replaced: List<ReplacedBookingPayload> = listOf(ReplacedBookingPayload("bookings", "old1", "fp1")),
    id: String = "r${nextBookingId++}",
    createdAtMs: Long = 20L,
    collection: String = "bookings",
    /** The new booking's create: the 1.123.0 shape by default; an older entry's when [legacy] (no builder, numbers). */
    legacy: Boolean = false,
) = bookingEntry(
    OutboxOperation.BOOKING_REPLACE, "booking.replace",
    bookingJson.encodeToJsonElement(
        BookingReplacePayload(
            if (legacy) {
                legacyCreate(newId, collection)
            } else {
                savePayload(
                    documentId = newId, isCreate = true, set = mapOf("timeSlot" to "FULL DAY"), collection = collection,
                    timestamps = mapOf("date" to 1_797_206_400_000L, "createdAt" to 1_765_700_000_000L),
                )
            },
            replaced,
        ),
    ) as JsonObject,
    id, createdAtMs,
)

/**
 * A create queued before rulebook 1.123.0 (known issue #49's shape): the older builder's millisecond numbers in `date`
 * and `createdAt`, no `timestampFields` and no builder. It must never be written.
 */
internal fun legacyCreate(documentId: String, collection: String = "bookings") = savePayload(
    documentId = documentId, isCreate = true, set = mapOf("timeSlot" to "FULL DAY"), collection = collection,
    timestamps = mapOf("date" to 1_797_206_400_000L, "createdAt" to 1_765_700_000_000L), builder = null,
).copy(timestampFields = emptyList())

internal fun OutboxEntry.deletePayload(): BookingDeletePayload = Json.decodeFromJsonElement(BookingDeletePayload.serializer(), payload)
internal fun OutboxEntry.replacePayload(): BookingReplacePayload =
    Json { ignoreUnknownKeys = true }.decodeFromJsonElement(BookingReplacePayload.serializer(), payload)
internal fun OutboxEntry.savePayload(): BookingSavePayload =
    Json { ignoreUnknownKeys = true }.decodeFromJsonElement(BookingSavePayload.serializer(), payload)

/** A stored booking as the fake sink's transaction reads it; `fp` stands for its fingerprint (see above). */
internal fun storedBooking(fp: String = "fp1") = JsonObject(mapOf("fp" to JsonPrimitive(fp), "timeSlot" to JsonPrimitive("FULL DAY")))
