package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Warnings' writes and the rows beside the clashes (RULEBOOK §5, §10, §17; wave 4 slice 2, parity A34). Web
// lib/canonical/acceptedClashes.ts, warningRows.ts, warningSort.ts, recordsDocuments.ts. Each wrapper names the iOS
// wrapper it mirrors. Kotlin only passes inputs and returns answers; a null return means the engine had no answer
// ("Couldn't load the rules — try again").

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/** A builder's `{ documentId, fields }`: the document to write and its fields, exactly as the rulebook gave them. */
data class DocumentWrite(val documentId: String, val fields: JsonObject)

/** `clashApprovalWrites`' answer: each part null when the rulebook gives none (an id missing, the same booking twice). */
data class ClashApprovalWrites(val acceptedClash: DocumentWrite?, val resolution: DocumentWrite?)

/** `clashDocumentsToRemove`' answer: the document ids to delete in each collection. */
data class ClashDocuments(val acceptedClash: List<String>, val resolution: List<String>)

/** `{ documentId, fields }` → [DocumentWrite]; [Answered.value] null for the rulebook's null; null when unreadable. */
private fun documentWrite(value: JsonElement?): Answered<DocumentWrite>? {
    if (value == null) return null
    if (value is JsonNull) return Answered(null)
    val obj = value as? JsonObject ?: return null
    val id = obj["documentId"].asText() ?: return null
    val fields = obj["fields"] as? JsonObject ?: return null
    return Answered(DocumentWrite(id, fields))
}

// MARK: - Approve, un-approve and dismiss (§10)

/**
 * `clashApprovalWrites({ bookingAId, bookingBId, resolutionKey, approvedByUserId })`: `acceptedBookingClashes/{clashPairKey}`
 * (`acceptedClashWriteFields`) and `warningResolutions/{clashResolutionKey}` with status `approved`
 * (`warningResolutionWriteFields`). [resolutionKey] is a manager clash's own `mgr-clash-…` key; null for an operative
 * pair (its key is the pair's `clashResolutionKey`). iOS: `CanonicalBusinessEngine.clashApprovalWrites`
 * (Core/Rulebook+Warnings.swift).
 */
suspend fun RulebookEngine.clashApprovalWrites(
    bookingAId: String,
    bookingBId: String,
    resolutionKey: String?,
    approvedByUserId: String,
): ClashApprovalWrites? {
    val input = JsonObject(buildMap {
        put("bookingAId", JsonPrimitive(bookingAId))
        put("bookingBId", JsonPrimitive(bookingBId))
        resolutionKey?.let { put("resolutionKey", JsonPrimitive(it)) }
        put("approvedByUserId", JsonPrimitive(approvedByUserId))
    })
    val answer = call("clashApprovalWrites", args(input)).valueOrNull() as? JsonObject ?: return null
    val accepted = documentWrite(answer["acceptedClash"] ?: JsonNull) ?: return null
    val resolution = documentWrite(answer["resolution"] ?: JsonNull) ?: return null
    return ClashApprovalWrites(accepted.value, resolution.value)
}

/**
 * `warningResolutionWriteFields({ resolutionKey, status, resolvedByUserId })`: `warningResolutions/{documentId}` with
 * `{ resolutionKey, status, resolvedByUserId }` (no `resolvedAt`: the app adds the time, proposal P62). [status] is
 * `approved` or `dismissed`. [Answered.value] null when the rulebook refuses the input. iOS:
 * `CanonicalBusinessEngine.warningResolutionWriteFields`.
 */
suspend fun RulebookEngine.warningResolutionWriteFields(resolutionKey: String, status: String, resolvedByUserId: String): Answered<DocumentWrite>? =
    documentWrite(
        call(
            "warningResolutionWriteFields",
            args(JsonObject(mapOf(
                "resolutionKey" to JsonPrimitive(resolutionKey),
                "status" to JsonPrimitive(status),
                "resolvedByUserId" to JsonPrimitive(resolvedByUserId),
            ))),
        ).valueOrNull(),
    )

/**
 * `clashResolutionKey({ bookingAId, bookingBId, resolutionKey })`: the row's own key, else the pair's `clashPairKey`;
 * "" when it has neither. iOS: `CanonicalBusinessEngine.clashResolutionKey`.
 */
suspend fun RulebookEngine.clashResolutionKey(bookingAId: String?, bookingBId: String?, resolutionKey: String? = null): String? =
    call(
        "clashResolutionKey",
        args(JsonObject(mapOf("bookingAId" to str(bookingAId), "bookingBId" to str(bookingBId), "resolutionKey" to str(resolutionKey)))),
        memo = true,
    ).valueOrNull().asText()

/**
 * `clashDocumentsToRemove(clash, { acceptedClashes, resolutions })`: every stored approval document of the clash in
 * both collections (matched ignoring case and the order of its two booking ids), plus the ids the apps write now.
 * [acceptedClashes] are `acceptedBookingClashes` rows `{ id, bookingAId, bookingBId }`; [resolutions] are
 * `warningResolutions` rows `{ id, resolutionKey }` (`parseWarningResolutionDocument`). iOS:
 * `CanonicalBusinessEngine.clashDocumentsToRemove` (Core/Rulebook+Release153.swift).
 */
suspend fun RulebookEngine.clashDocumentsToRemove(
    bookingAId: String,
    bookingBId: String,
    resolutionKey: String?,
    acceptedClashes: List<JsonObject>,
    resolutions: List<JsonObject>,
): ClashDocuments? {
    val clash = JsonObject(mapOf("bookingAId" to JsonPrimitive(bookingAId), "bookingBId" to JsonPrimitive(bookingBId), "resolutionKey" to str(resolutionKey)))
    val docs = JsonObject(mapOf("acceptedClashes" to JsonArray(acceptedClashes), "resolutions" to JsonArray(resolutions)))
    val answer = call("clashDocumentsToRemove", args(clash, docs)).valueOrNull() as? JsonObject ?: return null
    return ClashDocuments(answer["acceptedClash"].asStrings() ?: return null, answer["resolution"].asStrings() ?: return null)
}

/**
 * `parseWarningResolutionDocument(id, data, { timeZone })`: `{ id, resolutionKey, storedKey, isLegacyKey, status,
 * resolvedByUserId, resolvedAtMs }`, the key in its shared form (`sharedWarningResolutionKey`). [Answered.value] null
 * for a document the rulebook does not read. iOS: `CanonicalBusinessEngine.parseWarningResolutionDocument`
 * (Core/Rulebook+OperationsDocuments.swift).
 */
suspend fun RulebookEngine.parseWarningResolutionDocument(id: String, data: JsonObject, timeZone: String): Answered<JsonObject>? {
    val value = call(
        "parseWarningResolutionDocument",
        args(JsonPrimitive(id), data, JsonObject(mapOf("timeZone" to JsonPrimitive(timeZone)))),
    ).valueOrNull() ?: return null
    if (value is JsonNull) return Answered(null)
    return Answered(value as? JsonObject ?: return null)
}

// MARK: - Sort (§5)

/**
 * `parseWarningsSortDirection(value)`: `newest`, else `oldest` (also for nothing saved). iOS:
 * `CanonicalBusinessEngine.parseWarningsSortDirection` through `WarningsSortPreference`.
 */
suspend fun RulebookEngine.parseWarningsSortDirection(value: String?): String? =
    call("parseWarningsSortDirection", args(str(value)), memo = true).valueOrNull().asText()

// MARK: - Qualification rows (§5)

/**
 * `assignedQualificationExpiries(row)`: one `{ qualificationId, name, expiryIso }` per assigned qualification with an
 * expiry, from an operatives row as `parseOperativeDocument` read it. iOS: `Operative.rulebookAssignedQualificationExpiries`.
 */
suspend fun RulebookEngine.assignedQualificationExpiries(row: JsonObject): List<JsonObject>? =
    call("assignedQualificationExpiries", args(row)).valueOrNull().objects()

/** [assignedQualificationExpiries] of each of [rows], in order, in trips ([batchInTrips]); null when any had no answer. */
suspend fun RulebookEngine.assignedQualificationExpiriesEach(rows: List<JsonObject>): List<List<JsonObject>>? =
    batchInTrips(rows.map { RuleCall("assignedQualificationExpiries", args(it)) }).map { it.valueOrNull().objects() ?: return null }

/**
 * `withoutDismissedQualificationRows(rows, dismissedKeys)`: `qualificationExpiryRows` without the expired rows whose
 * `dismissKey` is a `dismissedWarnings` document id. iOS: `CanonicalBusinessEngine.withoutDismissedQualificationRows`.
 */
suspend fun RulebookEngine.withoutDismissedQualificationRows(rows: List<JsonObject>, dismissedKeys: List<String>): List<JsonObject>? =
    call("withoutDismissedQualificationRows", args(JsonArray(rows), JsonArray(dismissedKeys.map(::JsonPrimitive)))).valueOrNull().objects()
