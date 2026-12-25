package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The wholesaler editor (parity A51: Add Wholesaler, Edit Wholesaler, Delete Wholesaler; RULEBOOK §1 "Document readers"
// and "Partial writes only"; web `lib/canonical/operationsDocuments.ts`). iOS: the `CanonicalBusinessEngine` wrappers
// `parseWholesalerDocument` and `peopleDocumentWrite("wholesalerWriteFields", before:next:)`, which
// `FirebaseBackend.saveWholesaler` / `wholesalerPayload` call (iOS also lays its rows over the stored ones with
// `mergeStoredRows`; Android's `wholesalerFields` does that now, so the `mergeStoredRows` wrapper is gone). Rulebook 1.128.0 (RULEBOOK §28 "Saving a wholesaler",
// P68 a, P256) adds `wholesalerFields` and `canManageWholesalers`, which iOS does not wrap yet (its `canSave` and
// `wholesalerPayload` still decide in Swift). Kotlin passes the typed values in and returns the answers; it picks no
// primary contact, checks no form and builds no stored field itself.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/**
 * `canManageWholesalers(role)`: whether this person may add, edit and delete wholesalers (admins and super admins, and
 * managers outside operative mode, as web `firestore.rules` `isOrgManagerOrAdmin`). [role] is the rulebook's role
 * (`taskViewerRole`). iOS: no wrapper yet (every iPhone user who reaches Wholesalers sees "+" and Edit; known issue
 * #165). Null without an answer.
 */
suspend fun RulebookEngine.canManageWholesalers(role: JsonElement): Boolean? =
    call("canManageWholesalers", args(role)).valueOrNull().asBool()

/**
 * `wholesalerFields`' answer.
 *
 * @param fields the firm's fields to save (`name`, `address`, `trade`, `accountNumber`, `contacts`,
 *   `primaryContactId`; on an edit a box this person did not change is left out), null when refused.
 * @param contactTimestampFields the fields of each contact that are moments (epoch milliseconds in [fields]) and are
 *   stored as Firestore Timestamps.
 * @param error the rulebook's words when refused ("Add the wholesaler’s name.", "Add at least one contact with name
 *   and email."), null when [fields] is the answer.
 */
data class WholesalerFieldsAnswer(val fields: JsonObject?, val contactTimestampFields: List<String>, val error: String?)

/**
 * What `wholesalerFields` is told of an edit (1.174.0, RULEBOOK §1 "Two people edit one document", §28), so what a
 * colleague saved meanwhile stays.
 *
 * @param wholesalerId the firm's document id: a contact stored without an id is found by the one the reader gives it
 *   (1.156.0, P290).
 * @param opened the firm as the editor opened it, in the shape of the input.
 * @param storedPrimaryContactId the stored document's `primaryContactId`, read with the save; null when there is none.
 */
data class WholesalerEditContext(val wholesalerId: String, val opened: JsonObject, val storedPrimaryContactId: JsonElement?)

/**
 * `wholesalerFields(input, storedContacts, { nowIso })` (1.128.0, P68 a), and for an edit `{ nowIso, wholesalerId, opened,
 * storedPrimaryContactId }` ([edit], 1.174.0): the form check (a name and a contact with a
 * name and an email), which contacts are kept, the primary contact (the first ticked, else the first) and each
 * contact's stored id and `createdAt` (a new contact gets [nowIso]). [input] is the sheet as typed (`name`, `trade`,
 * `address`, `accountNumber`, `contacts` of `id`, `name`, `email`, `phone`, `isPrimary`); [storedContacts] the stored
 * document's `contacts` exactly as stored (null for a new firm), so a field another app wrote on a contact is kept.
 * [nowIso] is an ISO-8601 UTC moment. iOS: no wrapper yet (`WholesalerEditorSheet.canSave` / `save` and
 * `FirebaseBackend.wholesalerPayload` in Swift). Null without an answer, or when the answer has neither fields nor an
 * error.
 *
 * With [edit] the answer holds the name, address, trade and account number only when this person changed them; of a
 * contact they changed, only the changed boxes are laid over the stored row; a contact added on another device stays, one
 * removed there comes back only as the rulebook says; and the primary contact is the stored one unless this person ticked
 * another. `contactsOptional` (the iPhone's screens only) is never sent: Android refuses a wholesaler with no contact, as
 * the website.
 */
suspend fun RulebookEngine.wholesalerFields(
    input: JsonObject,
    storedContacts: JsonElement?,
    nowIso: String,
    edit: WholesalerEditContext? = null,
): WholesalerFieldsAnswer? {
    val context = JsonObject(buildMap {
        put("nowIso", JsonPrimitive(nowIso))
        if (edit != null) {
            put("wholesalerId", JsonPrimitive(edit.wholesalerId))
            put("opened", edit.opened)
            put("storedPrimaryContactId", edit.storedPrimaryContactId ?: JsonNull)
        }
    })
    val answer = call("wholesalerFields", args(input, storedContacts ?: JsonArray(emptyList()), context)).valueOrNull() as? JsonObject ?: return null
    val fields = answer["fields"] as? JsonObject
    val error = (answer["error"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if ((fields == null) == (error == null)) return null
    val timestamps = (answer["contactTimestampFields"] as? JsonArray).orEmpty().map {
        (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null
    }
    return WholesalerFieldsAnswer(fields, timestamps, error)
}

/**
 * `parseWholesalerDocument(id, data)` for one document: the firm as every app reads it, with exactly one primary contact
 * (`primaryContactId` when it is one of the contacts, else the first contact flagged, else the first). The editor asks
 * it which contact is primary for what was typed (iOS `ensurePrimary` before `save`). Null without an answer, or when
 * the reader rejects the document (no name).
 */
suspend fun RulebookEngine.parseWholesaler(id: String, data: JsonObject): JsonObject? =
    call("parseWholesalerDocument", args(JsonPrimitive(id), data)).valueOrNull() as? JsonObject

/**
 * `wholesalerWriteFields(before, next)`: the `{ set, remove }` partial write of `wholesalers/{id}` ([before] null for a
 * new firm, else the stored document); the contacts and the primary contact are written together, `id` and `createdAt`
 * never rewritten. iOS: `CanonicalBusinessEngine.peopleDocumentWrite("wholesalerWriteFields", before:next:)` (in
 * `FirebaseBackend.writeOperationsDocument`). The raw answer; `RulebookWrite.fromAnswer` in core:data reads it.
 */
suspend fun RulebookEngine.wholesalerWriteFields(before: JsonObject?, next: JsonObject): JsonElement? =
    call("wholesalerWriteFields", args(before ?: JsonNull, next)).valueOrNull()
