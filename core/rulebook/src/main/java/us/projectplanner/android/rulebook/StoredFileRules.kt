package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// RULEBOOK §24 "Uploaded files": where a stored file lives and what kind it is. Opening a file (the document and
// attachment viewers, parity A24) asks these; Kotlin never reads a path or a link itself.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * One answer of `storedFileKind(path)`: the kind (`STORED_FILE_KINDS`, e.g. `health_safety`, `task_attachment`,
 * `qualification_certificate`), the organisation the path is under, the object's name and, for a person's own folder,
 * its owner.
 */
data class StoredFileKind(val kind: String, val organizationId: String, val objectName: String, val ownerUserId: String?)

/**
 * `storedFileKind(path)`: what kind of stored file [storagePath] is. Null when the engine had no answer; `.value` null
 * when no rule allows the path (a bare file name, another prefix: Storage refuses those for everyone). iOS:
 * `CanonicalBusinessEngine.storedFileKind` (`Rulebook+StoredFiles.swift`).
 */
suspend fun RulebookEngine.storedFileKind(storagePath: String): Answered<StoredFileKind>? {
    val answer = call("storedFileKind", args(JsonPrimitive(storagePath)), memo = true).valueOrNull() ?: return null
    if (answer == JsonNull) return Answered(null)
    val row = answer as? JsonObject ?: return null
    val kind = row["kind"].asText() ?: return null
    return Answered(
        StoredFileKind(
            kind = kind,
            organizationId = row["organizationId"].asText().orEmpty(),
            objectName = row["objectName"].asText().orEmpty(),
            ownerUserId = row["ownerUserId"].asText(),
        ),
    )
}

/**
 * `fileReportStoragePath(fileRef)`: the Storage object path of a stored file reference (a Firebase or
 * storage.googleapis.com download URL, a `gs://` URL or a bare path). Null when the engine had no answer; `.value` null
 * when the reference names no Storage object. iOS: `CanonicalBusinessEngine.fileReportStoragePath` (used by
 * `StoredFileTarget`).
 */
suspend fun RulebookEngine.fileReportStoragePath(fileRef: String?): Answered<String>? =
    when (val answer = call("fileReportStoragePath", args(str(fileRef)), memo = true).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.asText()?.let { Answered(it.ifEmpty { null }) }
    }

/** How a stored file reference is opened (`storedFileTarget`). */
sealed interface StoredFileTarget {
    /** A web address that opens as it is. */
    data class Url(val url: String) : StoredFileTarget

    /** An object in the app's file storage, opened through a fresh link the signed-in person may ask for. */
    data class Storage(val path: String) : StoredFileTarget
}

private fun storedFileTarget(answer: JsonElement?): Answered<StoredFileTarget>? {
    if (answer == JsonNull) return Answered(null)
    val row = answer as? JsonObject ?: return null
    return when (row["kind"].asText()) {
        "url" -> row["url"].asText()?.let { Answered(StoredFileTarget.Url(it)) }
        "storage" -> row["path"].asText()?.let { Answered(StoredFileTarget.Storage(it)) }
        else -> null
    }
}

/**
 * `storedFileTarget(fileRef)` (1.172.0) for many references: how a viewer opens each one. A saved link without its access
 * key (`token=`), a `gs://` address and a bare path are read through Storage; any other link opens as `safeExternalUrl`
 * allows. A null entry: there is nothing to open. Null for the whole list when the engine had no answer. iOS:
 * `StoredFileTarget.target(for:)`, which decides it in Swift.
 */
suspend fun RulebookEngine.storedFileTargets(fileRefs: List<String?>): List<StoredFileTarget?>? {
    if (fileRefs.isEmpty()) return emptyList()
    return batchInTrips(fileRefs.map { RuleCall("storedFileTarget", args(str(it))) })
        .map { (storedFileTarget(it.valueOrNull()) ?: return null).value }
}

/** [storedFileTargets] of one reference. */
suspend fun RulebookEngine.storedFileTarget(fileRef: String?): Answered<StoredFileTarget>? =
    storedFileTargets(listOf(fileRef))?.let { Answered(it.single()) }

/**
 * `detectUploadContentType(headBytes)`: the content type the rulebook reads in a file's first bytes (magic numbers, §24
 * "What may be uploaded"), e.g. `application/pdf`, `image/png`, `image/heic`; `.value` null for a kind it does not know.
 * Null when the engine had no answer. The viewers use it for the type Share hands over. iOS has no wrapper of its own:
 * it reaches the same export inside `CanonicalBusinessEngine.uploadAllowed` (`Rulebook+UploadPolicy.swift`).
 */
suspend fun RulebookEngine.detectUploadContentType(headBytes: ByteArray): Answered<String>? {
    val bytes = JsonArray(headBytes.map { JsonPrimitive(it.toInt() and 0xFF) })
    return when (val answer = call("detectUploadContentType", args(bytes)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.asText()?.let { Answered(it.ifEmpty { null }) }
    }
}
