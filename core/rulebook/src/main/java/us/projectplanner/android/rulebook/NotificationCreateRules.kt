package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * New inbox rows (RULEBOOK §13, 1.9.0 / 1.16.0). Web lib/canonical/recordsDocuments.ts. iOS twins:
 * `CanonicalBusinessEngine.notificationCreateFields` and `notificationRelatedId` (used by `NotificationService`). The
 * booking and leave notices' title, message and row id are Swift-only today (proposal P55), so nothing on Android
 * sends one yet; these wrappers are the write layer's half.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `notificationCreateFields(input, stored)` → `{ set }` for a new row, or [Answered.value] null when the row must not be
 * written (it is already stored, no `userId`, no type). [input] is a `NotificationCreateInput`: pass the server time as
 * a token text in `serverTimestamp` and swap it for Firestore's sentinel when writing (`FirestoreValues` tokens).
 */
suspend fun RulebookEngine.notificationCreateFields(input: JsonObject, stored: JsonObject?): Answered<JsonObject>? =
    when (val v = call("notificationCreateFields", args(input, stored ?: JsonNull)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> ((v as? JsonObject)?.get("set") as? JsonObject)?.let { Answered(it) }
    }

/**
 * `notificationRelatedId(type, input)`: the `relatedId` the type names, from [input] (`{ holidayBookingId, jobId,
 * bookingId, … }`); [Answered.value] null when the type carries none.
 */
suspend fun RulebookEngine.notificationRelatedId(type: String, input: JsonObject): Answered<String>? =
    when (val v = call("notificationRelatedId", args(JsonPrimitive(type), input), memo = true).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { Answered(it) }
    }
