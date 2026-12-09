package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * New inbox rows (RULEBOOK §13, 1.9.0 / 1.16.0). Web lib/canonical/recordsDocuments.ts. iOS twins:
 * `CanonicalBusinessEngine.notificationCreateFields` and `notificationRelatedId` (used by `NotificationService`). The
 * booking and leave notices' title, message and row id are Swift-only today (proposal P55). The first Android sender is
 * the overtime reopen notice after a booking edit or delete (`BookingEditor`, slice 3B), whose words are the rulebook's
 * (`overtimeReopenedMessage`).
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

/**
 * `notificationRecipientAccountId(id, roster, catalogue)`: the signed-in account a person id belongs to (an account id,
 * one of its former or same-email ids, or an Operatives row id linked to it or sharing its email, RULEBOOK 1.16.0 §13);
 * [Answered.value] null when no active account does. [roster] is the organisation's people (iOS `RulebookPeople.roster`),
 * [catalogue] the Operatives rows (`{ id, email, userId? }`, iOS `NotificationCataloguePayload.rows`). iOS:
 * `CanonicalBusinessEngine.notificationRecipientAccountId` (`NotificationService.notifyOvertimeLineReopened`).
 */
suspend fun RulebookEngine.notificationRecipientAccountId(id: String, roster: List<JsonObject>, catalogue: List<JsonObject>): Answered<String>? =
    when (val v = call("notificationRecipientAccountId", args(JsonPrimitive(id), JsonArray(roster), JsonArray(catalogue))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { Answered(it) }
    }
