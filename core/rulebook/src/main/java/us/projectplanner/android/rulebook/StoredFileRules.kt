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
