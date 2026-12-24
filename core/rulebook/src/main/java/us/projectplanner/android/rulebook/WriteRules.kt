package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/*
 * The write discipline (RULEBOOK §1 "Writes carry metadata", "Never re-save what you didn't change", "Partial writes
 * only"). iOS twins: `CanonicalBusinessEngine.callJSON("writeMetadataFields", …)` (Core/RulebookFoundation.swift),
 * `syncWriteAllowed`, `editOfMissingDocumentIsRefused`, `replayRefusedIsFinal` (web lib/canonical/liveSources.ts,
 * writeMetadata.ts).
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())
private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/**
 * The trigger names `syncWriteAllowed` reads (`SYNC_WRITE_TRIGGERS`). Names only: whether a trigger may write is the
 * rulebook's answer, never decided here.
 */
object SyncWriteTrigger {
    /** The person changed this record in this action. */
    const val USER_ACTION = "userAction"

    /** The device replays a queued action of the person's. */
    const val OFFLINE_REPLAY = "offlineReplay"
}

/**
 * `writeMetadataFields(uid, 'android')` → `{ updatedBy, updatedFrom }`. The caller adds the server `updatedAt`.
 * Null with a blank uid or no answer.
 */
suspend fun RulebookEngine.writeMetadataFields(uid: String): JsonObject? =
    call("writeMetadataFields", args(JsonPrimitive(uid), JsonPrimitive("android")), memo = true)
        .valueOrNull() as? JsonObject

/** `syncWriteAllowed(trigger)`: true only for the triggers that may write. Null without an answer. */
suspend fun RulebookEngine.syncWriteAllowed(trigger: String): Boolean? =
    call("syncWriteAllowed", args(JsonPrimitive(trigger)), memo = true).valueOrNull().bool()

/**
 * `editOfMissingDocumentIsRefused({ isCreate, exists, code })`: true when an edit must be refused because the document
 * is gone (never re-created). `code` is the Firestore error code text (`not-found`, `permission-denied`, …).
 */
suspend fun RulebookEngine.editOfMissingDocumentIsRefused(isCreate: Boolean, exists: Boolean? = null, code: String? = null): Boolean? =
    call(
        "editOfMissingDocumentIsRefused",
        args(JsonObject(mapOf(
            "isCreate" to JsonPrimitive(isCreate),
            "exists" to (exists?.let(::JsonPrimitive) ?: JsonNull),
            "code" to (code?.let(::JsonPrimitive) ?: JsonNull),
        ))),
        memo = true,
    ).valueOrNull().bool()

/** `replayRefusedIsFinal({ code, isCreate })`: a refused queued replay is dropped, not retried. */
suspend fun RulebookEngine.replayRefusedIsFinal(code: String?, isCreate: Boolean): Boolean? =
    call(
        "replayRefusedIsFinal",
        args(JsonObject(mapOf(
            "code" to (code?.let(::JsonPrimitive) ?: JsonNull),
            "isCreate" to JsonPrimitive(isCreate),
        ))),
        memo = true,
    ).valueOrNull().bool()

/**
 * `LAST_SEEN_TIMINGS` (P390, RULEBOOK §36 "Last active"): `users/{uid}.lastSeenAt` is refreshed every [intervalMillis] while
 * the app is open and showing, never twice within [minGapMillis] on one phone. iOS: Swift constants in `LastSeenHeartbeat`
 * and `recordCurrentUserLastSeenIfDue`, the same values.
 */
data class LastSeenTimings(val intervalMillis: Long, val minGapMillis: Long)

/** `LAST_SEEN_TIMINGS`; null without an answer or when it does not hold two whole numbers of seconds above 0. */
suspend fun RulebookEngine.lastSeenTimings(): LastSeenTimings? {
    val o = constant("LAST_SEEN_TIMINGS").valueOrNull() as? JsonObject ?: return null
    fun seconds(key: String) = (o[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 }
    return LastSeenTimings(intervalMillis = (seconds("intervalSeconds") ?: return null) * 1000, minGapMillis = (seconds("minGapSeconds") ?: return null) * 1000)
}
