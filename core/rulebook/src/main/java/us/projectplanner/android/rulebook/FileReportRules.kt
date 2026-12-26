package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// "Report a problem with this file", web `lib/canonical/fileReports.ts`: the link's words, the reasons and
// their copy, the details limit, the sent message, the surfaces and the report document. "Report this file" (parity A24,
// iOS `FileReportSheet`) asks these; Kotlin keeps no list, limit or sentence of its own.

private fun reportArgs(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.reportText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * The input of `fileReportWriteFields` (`FileReportInput` in the script), field for field as iOS
 * `CanonicalBusinessEngine.CanonicalFileReportInput` sends it. [storagePath] is `fileReportStoragePath`'s answer for the
 * stored reference; [fileName] may be empty (the rulebook then takes the path's last part).
 */
data class FileReportInput(
    val organizationId: String,
    val storagePath: String,
    val surface: String,
    val parentId: String,
    val fileName: String,
    val reason: String,
    val details: String,
    val reportedByUserId: String,
) {
    fun toJson(): JsonObject = JsonObject(
        mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "storagePath" to JsonPrimitive(storagePath),
            "surface" to JsonPrimitive(surface),
            "parentId" to JsonPrimitive(parentId),
            "fileName" to JsonPrimitive(fileName),
            "reason" to JsonPrimitive(reason),
            "details" to JsonPrimitive(details),
            "reportedByUserId" to JsonPrimitive(reportedByUserId),
        ),
    )
}

/** What `fileReportWriteFields` answered. iOS: `CanonicalBusinessEngine.CanonicalFileReportWrite`. */
sealed interface FileReportWrite {
    /**
     * The `organizations/{orgId}/fileReports/{id}` document's fields, exactly as the rulebook gives them (no `createdAt`:
     * the app adds the server's time, as iOS does; proposal P62 asks web to list it).
     */
    data class Fields(val fields: JsonObject) : FileReportWrite

    /** The rulebook refused the input; [code] is its reason (`bad_path`, `bad_surface`, `bad_reason`, `missing_parent`…). */
    data class Refused(val code: String) : FileReportWrite
}

/**
 * `fileReportWriteFields(input)`: the report document's fields, or the rulebook's refusal. Null when the engine had no
 * answer. iOS: `CanonicalBusinessEngine.fileReportWriteFields` (Canonical/CanonicalBusinessEngine.swift, "File reports").
 */
suspend fun RulebookEngine.fileReportWriteFields(input: FileReportInput): FileReportWrite? {
    val answer = call("fileReportWriteFields", reportArgs(input.toJson())).valueOrNull() as? JsonObject ?: return null
    val ok = (answer["ok"] as? JsonPrimitive)?.takeIf { !it.isString }?.content
    if (ok == "true") {
        val fields = answer["fields"] as? JsonObject ?: return null
        return FileReportWrite.Fields(fields)
    }
    // As iOS: anything but `ok: true` with fields is a refusal, with the script's code ("" when it gave none).
    return FileReportWrite.Refused(answer["error"].reportText().orEmpty())
}

/**
 * `fileReportCollectionPath(organizationId)`: `organizations/{orgId}/fileReports`. Null when the engine had no answer.
 * iOS: `CanonicalBusinessEngine.fileReportCollectionPath(organizationId:)`.
 */
suspend fun RulebookEngine.fileReportCollectionPath(organizationId: String): String? =
    call("fileReportCollectionPath", reportArgs(JsonPrimitive(organizationId)), memo = true).valueOrNull().reportText()?.ifEmpty { null }

/**
 * `fileReportReasonCopy(reason)`: the words a reason code shows ("Wrong file or wrong job"). Null when the engine had no
 * answer. iOS: `CanonicalBusinessEngine.fileReportReasonCopy`.
 */
suspend fun RulebookEngine.fileReportReasonCopy(reason: String): String? =
    call("fileReportReasonCopy", reportArgs(JsonPrimitive(reason)), memo = true).valueOrNull().reportText()

/**
 * `fileReportAllowed({ surface, viewerUserId, uploadedByUserId, ownerUserId, uploading })` (1.172.0, 1.187.0): whether the
 * viewer may report this file: any known surface, but not variation evidence they uploaded themselves, a certificate only
 * when it is known whose it is ([ownerUserId] the person's sign-in id; since 1.187.0 one's own too), and nothing that is
 * still [uploading]. Null when the engine had no answer. iOS decides them in its views (`VariationDetailView`,
 * `OperativeQualificationsEditorView`).
 */
suspend fun RulebookEngine.fileReportAllowed(
    surface: String,
    viewerUserId: String?,
    uploadedByUserId: String? = null,
    ownerUserId: String? = null,
    uploading: Boolean = false,
): Boolean? {
    val input = buildMap {
        put("surface", JsonPrimitive(surface))
        viewerUserId?.let { put("viewerUserId", JsonPrimitive(it)) }
        uploadedByUserId?.let { put("uploadedByUserId", JsonPrimitive(it)) }
        ownerUserId?.let { put("ownerUserId", JsonPrimitive(it)) }
        if (uploading) put("uploading", JsonPrimitive(true))
    }
    return (call("fileReportAllowed", reportArgs(JsonObject(input)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()
}

/** `FILE_REPORT_REASONS`, in the script's order. Null when the engine had no answer. iOS: `fileReportReasons`. */
suspend fun RulebookEngine.fileReportReasons(): List<String>? {
    val list = constant("FILE_REPORT_REASONS").valueOrNull() as? JsonArray ?: return null
    return list.map { it.reportText() ?: return null }
}

/** `FILE_REPORT_DETAILS_MAX` (characters). Null when the engine had no answer. iOS: `fileReportDetailsMax`. */
suspend fun RulebookEngine.fileReportDetailsMax(): Int? =
    (constant("FILE_REPORT_DETAILS_MAX").valueOrNull() as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.toInt()

/** `FILE_REPORT_LINK_LABEL` ("Report a problem with this file"). Null when the engine had no answer. iOS: `fileReportLinkLabel`. */
suspend fun RulebookEngine.fileReportLinkLabel(): String? =
    constant("FILE_REPORT_LINK_LABEL").valueOrNull().reportText()?.ifEmpty { null }

/** `FILE_REPORT_SENT_COPY` ("Thanks — an admin will review this."). Null when the engine had no answer. iOS: `fileReportSentCopy`. */
suspend fun RulebookEngine.fileReportSentCopy(): String? =
    constant("FILE_REPORT_SENT_COPY").valueOrNull().reportText()?.ifEmpty { null }
