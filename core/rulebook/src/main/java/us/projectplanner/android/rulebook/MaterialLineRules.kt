package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A job's material lines: Add material, Edit material and Delete (parity A48, RULEBOOK §1 "Partial writes only", §28;
// web `lib/canonical/operationsDocuments.ts`, `materialQuantity.ts`, `materialCatalogueImport.ts`). iOS: the
// `CanonicalBusinessEngine` wrappers of the same names (`Rulebook+OperationsDocuments.swift`,
// `Rulebook+MaterialQuantity.swift`), called by `FirebaseBackend.materialLinePayload` / `saveMaterialItem` and
// `MaterialQuantityDraft.validationError`. Kotlin passes the typed values in and returns the answers; it checks no
// value and builds no field itself.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A text answer that may be null (the rule said "nothing wrong"): null = no answer, `.value` null = none. */
private fun JsonElement?.optionalText(): Answered<String>? = when (this) {
    null -> null
    JsonNull -> Answered(null)
    else -> asText()?.let { Answered(it) }
}

/**
 * `materialQuantityError(quantity, orderUnit)`: why a typed quantity cannot be saved (above 0, at most
 * `MATERIAL_QUANTITY_MAX`, whole except Metre), or none. [quantity] is the typed number, or the text as typed when it is
 * not a number (iOS passes `quantity ?? quantityText`). iOS: `CanonicalBusinessEngine.materialQuantityError(quantity:
 * orderUnit:)`.
 */
suspend fun RulebookEngine.materialQuantityError(quantity: JsonPrimitive, orderUnit: String): Answered<String>? =
    call("materialQuantityError", args(quantity, JsonPrimitive(orderUnit)), memo = true).valueOrNull().optionalText()

/**
 * `materialLineFields(input, timeZone)`: a material line's stored fields from the line as typed (quantity, order unit
 * and what is in one with the old `unit` / length fields, name in `material` and `name`, the organisation day as
 * `dayKey` and its start as `date` in epoch milliseconds, status, brand as stored, the blank texts as null, and the
 * adder / editor fields when given). [timeZone] is the organisation's IANA zone. iOS:
 * `CanonicalBusinessEngine.materialLineFields` (in `FirebaseBackend.materialLinePayload`).
 */
suspend fun RulebookEngine.materialLineFields(input: JsonObject, timeZone: String): JsonObject? =
    call("materialLineFields", args(input, JsonPrimitive(timeZone))).valueOrNull() as? JsonObject

/**
 * `materialLineWriteFields(before, next)`: the `{ set, remove }` partial write ([before] null for a new line, else the
 * line as opened; `id`, `addedAt`, `addedBy` and `addedByUserId` are never rewritten, the quantity, name and day groups
 * are written together). iOS: `CanonicalBusinessEngine.peopleDocumentWrite("materialLineWriteFields", before:next:)` (in
 * `FirebaseBackend.saveMaterialItem`). The raw answer; `RulebookWrite.fromAnswer` in core:data reads it.
 */
suspend fun RulebookEngine.materialLineWriteFields(before: JsonObject?, next: JsonObject): JsonElement? =
    call("materialLineWriteFields", args(before ?: JsonNull, next)).valueOrNull()

/**
 * `materialIdentityKey(name, productCode)` for each pair, in trips of [READ_EACH_PER_TRIP]: the key that makes two
 * materials the same item (name and code, trimmed, case and runs of spaces ignored). Used to list a material once in the
 * Add material predictions. iOS: the Swift `MaterialCatalogDuplicateDetection.normalizeName` / `normalizeCode` key in
 * `MaterialsAddWithCatalogueSheet.rebuildSuggestionPool` (no rulebook call there yet).
 */
suspend fun RulebookEngine.materialIdentityKeys(items: List<Pair<String, String>>): List<String>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { (name, code) -> RuleCall("materialIdentityKey", args(JsonPrimitive(name), JsonPrimitive(code))) })
        .map { it.valueOrNull().asText() ?: return null }
}

/**
 * `materialAddedNotices({ organizationId, job, materialName, addedByName, adder, managers, roster })` (P341): "Material
 * added" for the job's managers once a new line is saved, never the person who added it; a job with no managers tells
 * nobody. One `notificationCreateFields` input each; the app makes its `id`. [job] is the job as `parseJobDocument` reads
 * it, [managers] the company's `managers` rows, [addedByName] the line's stored `addedBy`. iOS:
 * `NotificationService.notifyMaterialAdded` (words in Swift).
 */
suspend fun RulebookEngine.materialAddedNotices(
    organizationId: String,
    job: JsonObject,
    materialName: String,
    addedByName: String,
    adderUserId: String,
    managers: List<JsonObject>,
    roster: List<JsonObject>,
): List<JsonObject>? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "job" to JsonObject(job.filterKeys { it in setOf("id", "siteName", "managerIds", "collection") }),
        "materialName" to JsonPrimitive(materialName),
        "addedByName" to JsonPrimitive(addedByName),
        "adder" to JsonPrimitive(adderUserId),
        "managers" to JsonArray(managers),
        "roster" to JsonArray(roster),
    ))
    return (call("materialAddedNotices", args(input)).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }
}
