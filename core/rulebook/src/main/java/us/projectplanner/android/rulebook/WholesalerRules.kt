package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The wholesaler editor (parity A51: Add Wholesaler, Edit Wholesaler, Delete Wholesaler; RULEBOOK §1 "Document readers"
// and "Partial writes only"; web `lib/canonical/operationsDocuments.ts`). iOS: the `CanonicalBusinessEngine` wrappers
// `parseWholesalerDocument`, `mergeStoredRows` and `peopleDocumentWrite("wholesalerWriteFields", before:next:)`, which
// `FirebaseBackend.saveWholesaler` / `wholesalerPayload` call. Kotlin passes the typed values in and returns the
// answers; it picks no primary contact and builds no stored field itself.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `parseWholesalerDocument(id, data)` for one document: the firm as every app reads it, with exactly one primary contact
 * (`primaryContactId` when it is one of the contacts, else the first contact flagged, else the first). The editor asks
 * it which contact is primary for what was typed (iOS `ensurePrimary` before `save`). Null without an answer, or when
 * the reader rejects the document (no name).
 */
suspend fun RulebookEngine.parseWholesaler(id: String, data: JsonObject): JsonObject? =
    call("parseWholesalerDocument", args(JsonPrimitive(id), data)).valueOrNull() as? JsonObject

/**
 * `mergeStoredRows(stored, next)`: each row of [next] laid over the stored row with the same id, so fields another app
 * wrote on a contact are kept (a null in [next] keeps the stored value). iOS: `CanonicalBusinessEngine.mergeStoredRows`
 * (in `FirebaseBackend.wholesalerPayload`). Null without an answer.
 */
suspend fun RulebookEngine.mergeStoredRows(stored: JsonElement?, next: List<JsonObject>): List<JsonObject>? =
    (call("mergeStoredRows", args(stored ?: JsonNull, JsonArray(next))).valueOrNull() as? JsonArray)
        ?.map { it as? JsonObject ?: return null }

/**
 * `wholesalerWriteFields(before, next)`: the `{ set, remove }` partial write of `wholesalers/{id}` ([before] null for a
 * new firm, else the stored document); the contacts and the primary contact are written together, `id` and `createdAt`
 * never rewritten. iOS: `CanonicalBusinessEngine.peopleDocumentWrite("wholesalerWriteFields", before:next:)` (in
 * `FirebaseBackend.writeOperationsDocument`). The raw answer; `RulebookWrite.fromAnswer` in core:data reads it.
 */
suspend fun RulebookEngine.wholesalerWriteFields(before: JsonObject?, next: JsonObject): JsonElement? =
    call("wholesalerWriteFields", args(before ?: JsonNull, next)).valueOrNull()
