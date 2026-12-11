package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// RULEBOOK 1.80.0 §30 (owner decision 24 Nov, option (a)): a sub contractor's Insurance and RAMS documents, uploaded by
// staff on the firm's page (web `lib/canonical/subcontractorDocuments.ts`). Every answer is the packed script's; Kotlin
// only passes inputs and reads the answer. iOS: `Rulebook+SubcontractorDocuments.swift` (`CanonicalBusinessEngine`).
// Who may delete a stored file is §24 `fileDeletePermission` (iOS `FirebaseBackend.deleteVariationEvidenceFile`).

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

/** `SUBCONTRACTOR_DOCUMENT_KINDS` (`insurance`, `rams`). Null without an answer. iOS: `subcontractorDocumentKinds`. */
suspend fun RulebookEngine.subcontractorDocumentKinds(): List<String>? =
    (constant("SUBCONTRACTOR_DOCUMENT_KINDS").valueOrNull() as? JsonArray)?.map { it.asText() ?: return null }

/** `SUBCONTRACTOR_DOCUMENT_LABELS` (kind → "Insurance" / "RAMS"). Null without an answer. iOS: `subcontractorDocumentLabel`. */
suspend fun RulebookEngine.subcontractorDocumentLabels(): Map<String, String>? =
    (constant("SUBCONTRACTOR_DOCUMENT_LABELS").valueOrNull() as? JsonObject)?.mapValues { (_, v) -> v.asText() ?: return null }

/**
 * One stored document as `parseSubcontractorDocuments` reads it: [id] (stored, else derived), the Storage [path] inside
 * the firm's own folder, the [name] shown, its [contentType], [uploadedAtMs] (for `fileDeletePermission`) and
 * [expiresOn] (`YYYY-MM-DD`, organisation day, or null). iOS: `RulebookSubcontractorDocument`.
 */
data class SubcontractorDocument(
    val id: String,
    val path: String,
    val name: String,
    val contentType: String,
    val uploadedAtMs: Long?,
    val uploadedBy: String,
    val expiresOn: String?,
)

/**
 * `parseSubcontractorDocuments(subcontractorId, data, { organizationId })`: kind → the firm's documents of that kind, in
 * stored order. [data] is the stored firm document ([us.projectplanner.android.data.FirestoreJson]). Null without an
 * answer. iOS: `CanonicalBusinessEngine.parseSubcontractorDocuments`.
 */
suspend fun RulebookEngine.parseSubcontractorDocuments(subcontractorId: String, data: JsonObject, organizationId: String): Map<String, List<SubcontractorDocument>>? {
    val options = JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId)))
    val answer = call("parseSubcontractorDocuments", args(JsonPrimitive(subcontractorId), data, options)).valueOrNull() as? JsonObject ?: return null
    return answer.mapValues { (_, list) ->
        (list as? JsonArray ?: return null).map { row ->
            row as? JsonObject ?: return null
            SubcontractorDocument(
                id = row.text("id") ?: return null,
                path = row.text("path") ?: return null,
                name = row.text("name") ?: return null,
                contentType = row.text("contentType").orEmpty(),
                uploadedAtMs = (row["uploadedAtMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toLong(),
                uploadedBy = row.text("uploadedBy").orEmpty(),
                expiresOn = row.text("expiresOn"),
            )
        }
    }
}

/** `subcontractorDocumentExpiryState(...)`: [state] (`none`, `expired`, `expiresToday`, `expiringSoon`, `valid`) and its [label]. */
data class SubcontractorDocumentExpiry(val state: String, val label: String)

/**
 * `subcontractorDocumentExpiryState(expiresOn, nowMs, timeZone)` on the organisation's day ([timeZone] is
 * `organizationTimeZone`, never the phone's): "No expiry", "Expired", "Expires today", "Expires in N days",
 * "Expires 3 Mar 2027". Null without an answer (iOS shows the stored day instead; Android shows nothing it was not told).
 * iOS: `CanonicalBusinessEngine.subcontractorDocumentExpiryState`.
 */
suspend fun RulebookEngine.subcontractorDocumentExpiryState(expiresOn: String?, nowMs: Long, timeZone: String): SubcontractorDocumentExpiry? {
    val row = call("subcontractorDocumentExpiryState", args(text(expiresOn), JsonPrimitive(nowMs), JsonPrimitive(timeZone))).valueOrNull() as? JsonObject
        ?: return null
    return SubcontractorDocumentExpiry(row.text("state") ?: return null, row.text("label") ?: return null)
}

/**
 * `subcontractorDocumentExpiryDateText(dayKey)`: "3 Mar 2027" for a `YYYY-MM-DD` day (no zone shift), `""` for one that is
 * not a date. Null without an answer. Shows the day picked in the upload and Edit expiry sheets (iOS shows its own
 * `DatePicker` text there).
 */
suspend fun RulebookEngine.subcontractorDocumentExpiryDateText(dayKey: String): String? =
    call("subcontractorDocumentExpiryDateText", args(JsonPrimitive(dayKey))).valueOrNull().asText()

/**
 * `subcontractorDocumentStoragePath({ organizationId, subcontractorId, uid, unixMs, extension })`: a new upload's object,
 * `organizations/{org}/subcontractors/{id}/documents/{uid}_{ms}.{ext}`. Null without an answer; `.value` null when a
 * part cannot be a path. iOS: `CanonicalBusinessEngine.subcontractorDocumentStoragePath`.
 */
suspend fun RulebookEngine.subcontractorDocumentStoragePath(organizationId: String, subcontractorId: String, uid: String, unixMs: Long, extension: String): Answered<String>? {
    val input = JsonObject(
        mapOf(
            "organizationId" to JsonPrimitive(organizationId), "subcontractorId" to JsonPrimitive(subcontractorId),
            "uid" to JsonPrimitive(uid), "unixMs" to JsonPrimitive(unixMs), "extension" to JsonPrimitive(extension),
        ),
    )
    val answer = call("subcontractorDocumentStoragePath", args(input)).valueOrNull() ?: return null
    return Answered(answer.asText())
}

/**
 * One list write of the builders below: [fieldPath] (`documents.insurance` / `documents.rams`) and the list's whole new
 * [value], to write as one field-path update. iOS: `RulebookSubcontractorDocumentWrite`.
 */
data class SubcontractorDocumentWrite(val fieldPath: String, val value: JsonArray)

/** A builder's answer: the [write] (null when nothing changes) and its [outcome] (or the removed path's outcome). */
data class SubcontractorDocumentAnswer(val write: SubcontractorDocumentWrite?, val outcome: String?, val removedPath: String? = null)

private fun writeOf(row: JsonObject): SubcontractorDocumentWrite? {
    val set = row["set"] as? JsonObject ?: return null
    return SubcontractorDocumentWrite(set.text("fieldPath") ?: return null, set["value"] as? JsonArray ?: return null)
}

/** Null when the answer is not `{ set: { fieldPath, value } | null, … }`. */
private fun answerOf(row: JsonElement?, outcomeKey: String?): SubcontractorDocumentAnswer? {
    row as? JsonObject ?: return null
    val write = when (row["set"]) {
        null, JsonNull -> null
        else -> writeOf(row) ?: return null
    }
    val outcome = outcomeKey?.let { row.text(it) ?: return null }
    return SubcontractorDocumentAnswer(write, outcome, row.text("removedPath"))
}

/**
 * `subcontractorDocumentAddWriteFields(stored, { kind, subcontractorId, organizationId, entry })`: linking an uploaded
 * file from the STORED firm (in a transaction). [outcome] `added` (write it), `alreadyLinked` (a first attempt
 * committed: keep the file), `refused` (the list is full: delete the file again) or `invalid`. Null without an answer.
 * iOS: `CanonicalBusinessEngine.subcontractorDocumentAddWriteFields`.
 */
suspend fun RulebookEngine.subcontractorDocumentAddWriteFields(
    stored: JsonObject,
    kind: String,
    subcontractorId: String,
    organizationId: String,
    path: String,
    name: String,
    contentType: String,
    sizeBytes: Long,
    uploadedAtMs: Long,
    uploadedBy: String,
    expiresOn: String?,
): SubcontractorDocumentAnswer? {
    val entry = JsonObject(
        mapOf(
            "path" to JsonPrimitive(path), "name" to JsonPrimitive(name), "contentType" to JsonPrimitive(contentType),
            "sizeBytes" to JsonPrimitive(sizeBytes), "uploadedAtMs" to JsonPrimitive(uploadedAtMs),
            "uploadedBy" to JsonPrimitive(uploadedBy), "expiresOn" to text(expiresOn),
        ),
    )
    val input = JsonObject(
        mapOf(
            "kind" to JsonPrimitive(kind), "subcontractorId" to JsonPrimitive(subcontractorId),
            "organizationId" to JsonPrimitive(organizationId), "entry" to entry,
        ),
    )
    return answerOf(call("subcontractorDocumentAddWriteFields", args(stored, input)).valueOrNull(), "outcome")
}

/**
 * `subcontractorDocumentRemoveWriteFields(stored, { kind, subcontractorId, entryId })`: the list without that entry and
 * the [SubcontractorDocumentAnswer.removedPath] (both null when it is already gone). Null without an answer.
 * iOS: `CanonicalBusinessEngine.subcontractorDocumentRemoveWriteFields`.
 */
suspend fun RulebookEngine.subcontractorDocumentRemoveWriteFields(stored: JsonObject, kind: String, subcontractorId: String, entryId: String): SubcontractorDocumentAnswer? {
    val input = JsonObject(mapOf("kind" to JsonPrimitive(kind), "subcontractorId" to JsonPrimitive(subcontractorId), "entryId" to JsonPrimitive(entryId)))
    return answerOf(call("subcontractorDocumentRemoveWriteFields", args(stored, input)).valueOrNull(), null)
}

/**
 * `subcontractorDocumentExpiryWriteFields(stored, { kind, subcontractorId, entryId, expiresOn })`: one document's expiry
 * ([expiresOn] null clears it). [outcome] `changed`, `unchanged`, `missing` or `invalid`. Null without an answer.
 * iOS: `CanonicalBusinessEngine.subcontractorDocumentExpiryWriteFields`.
 */
suspend fun RulebookEngine.subcontractorDocumentExpiryWriteFields(
    stored: JsonObject,
    kind: String,
    subcontractorId: String,
    entryId: String,
    expiresOn: String?,
): SubcontractorDocumentAnswer? {
    val input = JsonObject(
        mapOf(
            "kind" to JsonPrimitive(kind), "subcontractorId" to JsonPrimitive(subcontractorId),
            "entryId" to JsonPrimitive(entryId), "expiresOn" to text(expiresOn),
        ),
    )
    return answerOf(call("subcontractorDocumentExpiryWriteFields", args(stored, input)).valueOrNull(), "outcome")
}

/**
 * `fileDeletePermission({ storagePath, organizationId, viewerUserId, viewerRole, nowMs, uploadedAtMs })` (§24): whether
 * the viewer may delete the Storage object outright (an admin outside operative mode; else its uploader within the undo
 * window). [viewerRole] is `taskViewerRole(user)` (iOS builds it in Swift, `UserStore.staffAccountRole`; proposal P15).
 * Null without an answer. iOS: `CanonicalBusinessEngine.fileDeletePermission` (`deleteVariationEvidenceFile`).
 */
suspend fun RulebookEngine.fileDeletePermission(
    storagePath: String,
    organizationId: String,
    viewerUserId: String,
    viewerRole: JsonObject,
    nowMs: Long,
    uploadedAtMs: Long?,
): Boolean? {
    val input = JsonObject(
        mapOf(
            "storagePath" to JsonPrimitive(storagePath), "organizationId" to JsonPrimitive(organizationId),
            "viewerUserId" to JsonPrimitive(viewerUserId), "viewerRole" to viewerRole, "nowMs" to JsonPrimitive(nowMs),
            "uploadedAtMs" to (uploadedAtMs?.let(::JsonPrimitive) ?: JsonNull),
        ),
    )
    val row = call("fileDeletePermission", args(input)).valueOrNull() as? JsonObject ?: return null
    return (row["allowed"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
}

