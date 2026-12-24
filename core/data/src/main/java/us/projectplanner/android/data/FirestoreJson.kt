package us.projectplanner.android.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.GeoPoint
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Turns Firestore document data into the JSON the rulebook readers take. Shape only, no business meaning:
 *  - Timestamp → `{"seconds": …, "nanoseconds": …}` (the shape the cross-platform contract uses);
 *  - DocumentReference → its path (`organizations/abc`), which `organizationIdFromValue` and friends accept;
 *  - GeoPoint → `{"latitude": …, "longitude": …}`;
 *  - Blob → null (nothing in the rulebook reads binary fields).
 */
object FirestoreJson {
    fun of(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Timestamp -> JsonObject(mapOf("seconds" to JsonPrimitive(value.seconds), "nanoseconds" to JsonPrimitive(value.nanoseconds)))
        is DocumentReference -> JsonPrimitive(value.path)
        is GeoPoint -> JsonObject(mapOf("latitude" to JsonPrimitive(value.latitude), "longitude" to JsonPrimitive(value.longitude)))
        is Blob -> JsonNull
        is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to of(v) })
        is List<*> -> JsonArray(value.map { of(it) })
        is Array<*> -> JsonArray(value.map { of(it) })
        else -> JsonPrimitive(value.toString())
    }

    fun document(data: Map<String, Any?>?): JsonObject = (data?.let { of(it) } as? JsonObject) ?: JsonObject(emptyMap())

    /**
     * A nested map of the organisation document (`billing`, `deletion`) as iOS `OrganizationBillingMap` sends it:
     * Timestamps become `{"seconds": …}` (which the packed `timestampMs` reads), nulls and unknown values are dropped.
     * Null when the field is absent or not a map.
     */
    fun organizationMap(value: Any?): JsonObject? = (value as? Map<*, *>)?.let { safeMap(it) }

    private fun safeMap(map: Map<*, *>): JsonObject =
        JsonObject(map.entries.mapNotNull { (k, v) -> safe(v)?.let { k.toString() to it } }.toMap())

    private fun safe(value: Any?): JsonElement? = when (value) {
        null -> null
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Timestamp -> JsonObject(mapOf("seconds" to JsonPrimitive(value.seconds)))
        is Map<*, *> -> safeMap(value)
        is List<*> -> JsonArray(value.mapNotNull { safe(it) })
        else -> null
    }
}

/** An instant as a stored Firestore Timestamp reads ([FirestoreJson.of]). */
internal fun instant(epochMs: Long) = JsonObject(mapOf(
    "seconds" to JsonPrimitive(Math.floorDiv(epochMs, 1000L)),
    "nanoseconds" to JsonPrimitive(Math.floorMod(epochMs, 1000L) * 1_000_000),
))
