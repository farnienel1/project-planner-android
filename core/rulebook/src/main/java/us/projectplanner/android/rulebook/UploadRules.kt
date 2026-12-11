package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// RULEBOOK §24 "What may be uploaded": the kind's size cap, the types it takes and the type read from a file's first
// bytes. Every upload asks these before a byte leaves the phone; Kotlin never compares a size or a type itself.
// iOS: `Rulebook+UploadPolicy.swift` (`CanonicalBusinessEngine.uploadAllowed`, `uploadRefusalMessage`,
// `imageDimensionsFromHeader`, `photoPrepareRefusal`, `uploadHeadBytes`, `uploadDimensionHeadBytes`).

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun bytes(head: ByteArray): JsonArray = JsonArray(head.map { JsonPrimitive(it.toInt() and 0xFF) })

/**
 * One answer of `uploadAllowed`: [allowed], else the [reason] (`too_large`, `type`, `content`, …) and the rulebook's
 * [message]; [contentType] is the type to upload with (the one read from the bytes when it could be read).
 */
data class UploadCheck(val allowed: Boolean, val reason: String?, val message: String?, val contentType: String?)

/**
 * `uploadAllowed({ kind, fileName, contentType, sizeBytes, headBytes })`: the kind (`STORED_FILE_KINDS`, e.g.
 * `paye_claim_evidence`), the size (above 0, at most the kind's cap: 10 MB for claim evidence), the claimed type and
 * extension, then the type read from [headBytes] (the first `UPLOAD_HEAD_BYTES` of the file as it will be uploaded).
 * Null when the engine had no answer. iOS: `CanonicalBusinessEngine.uploadAllowed`.
 */
suspend fun RulebookEngine.uploadAllowed(kind: String, fileName: String?, contentType: String?, sizeBytes: Long, headBytes: ByteArray?): UploadCheck? {
    val input = buildMap<String, JsonElement> {
        put("kind", JsonPrimitive(kind))
        put("fileName", JsonPrimitive(fileName.orEmpty()))
        put("contentType", JsonPrimitive(contentType.orEmpty()))
        put("sizeBytes", JsonPrimitive(sizeBytes))
        if (headBytes != null) put("headBytes", bytes(headBytes))
    }
    val row = call("uploadAllowed", args(JsonObject(input))).valueOrNull() as? JsonObject ?: return null
    val allowed = (row["allowed"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    return UploadCheck(allowed, row["reason"].asText(), row["message"].asText(), row["contentType"].asText())
}

/** `uploadRefusalMessage(kind, reason)`: the words for a refused upload. iOS: `CanonicalBusinessEngine.uploadRefusalMessage`. */
suspend fun RulebookEngine.uploadRefusalMessage(kind: String, reason: String): String? =
    call("uploadRefusalMessage", args(JsonPrimitive(kind), JsonPrimitive(reason)), memo = true).valueOrNull().asText()

/** `UPLOAD_HEAD_BYTES`: how many first bytes [uploadAllowed] reads. iOS: `CanonicalBusinessEngine.uploadHeadBytes`. */
suspend fun RulebookEngine.uploadHeadBytes(): Int? = (constant("UPLOAD_HEAD_BYTES").valueOrNull() as? JsonPrimitive)?.intOrNull

/** `UPLOAD_DIMENSION_HEAD_BYTES`: how many first bytes [imageDimensionsFromHeader] reads. iOS: `uploadDimensionHeadBytes`. */
suspend fun RulebookEngine.uploadDimensionHeadBytes(): Int? =
    (constant("UPLOAD_DIMENSION_HEAD_BYTES").valueOrNull() as? JsonPrimitive)?.intOrNull

/**
 * `imageDimensionsFromHeader(bytes)`: a photo's width and height read from its header without decoding it. Null when
 * the engine had no answer; `.value` null when the header does not say. iOS: `CanonicalBusinessEngine.imageDimensionsFromHeader`.
 */
suspend fun RulebookEngine.imageDimensionsFromHeader(head: ByteArray): Answered<Pair<Int, Int>>? {
    val answer = call("imageDimensionsFromHeader", args(bytes(head))).valueOrNull() ?: return null
    val row = answer as? JsonObject ?: return Answered(null)
    val width = (row["width"] as? JsonPrimitive)?.intOrNull
    val height = (row["height"] as? JsonPrimitive)?.intOrNull
    return Answered(if (width != null && height != null) width to height else null)
}

/**
 * `photoPrepareRefusal({ sizeBytes, width, height })`: the message when a photo is over `UPLOAD_PHOTO_PICK_MAX_BYTES`
 * or `UPLOAD_PHOTO_MAX_PIXELS`. Null when the engine had no answer; `.value` null when the photo may be used.
 * iOS: `CanonicalBusinessEngine.photoPrepareRefusal`.
 */
suspend fun RulebookEngine.photoPrepareRefusal(sizeBytes: Long, width: Int?, height: Int?): Answered<String>? {
    val input = buildMap<String, JsonElement> {
        put("sizeBytes", JsonPrimitive(sizeBytes))
        if (width != null) put("width", JsonPrimitive(width))
        if (height != null) put("height", JsonPrimitive(height))
    }
    val answer = call("photoPrepareRefusal", args(JsonObject(input))).valueOrNull() ?: return null
    if (answer == JsonNull) return Answered(null)
    return (answer as? JsonObject)?.get("message").asText()?.let { Answered(it) }
}

/**
 * `uploadFileExtension(fileName)`: the lower-case extension of a picked file's name (`""` when it has none). iOS names
 * its objects by the detected type instead (known issue #71).
 */
suspend fun RulebookEngine.uploadFileExtension(fileName: String): String? =
    call("uploadFileExtension", args(JsonPrimitive(fileName))).valueOrNull().asText()
