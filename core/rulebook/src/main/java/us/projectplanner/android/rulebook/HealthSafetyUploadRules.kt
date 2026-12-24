package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Putting a RAMS, another H&S document or a company's own toolbox talk on a job (parity A54; RULEBOOK §24, P238, P473).
// Web lib/canonical/jobFilePaths.ts and uploadPolicy.ts. What may be uploaded is `uploadAllowed` ([UploadRules]); the save
// is `healthSafetyDocumentWriteFields` ([SiteRules]). Kotlin only passes inputs and returns answers.

/** The folder of a job's health & safety file (`HealthSafetyFileCategory`). */
enum class HealthSafetyFolder(val value: String) { TALKS("talks"), RAMS("rams"), OTHER("other") }

/**
 * `healthSafetyFileStoragePath({ organizationId, jobId, category, uid, fileName, nowMs })`: where a job's RAMS, document or
 * talk file goes. Null: no answer, or a part that can't be a folder (nothing is uploaded). iOS:
 * `FirebaseBackend.uploadHealthSafetyFile` (the same path, built in Swift).
 */
suspend fun RulebookEngine.healthSafetyJobFilePath(
    organizationId: String,
    jobId: String,
    folder: HealthSafetyFolder,
    uid: String,
    fileName: String,
    nowMs: Long,
): String? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "jobId" to JsonPrimitive(jobId),
        "category" to JsonPrimitive(folder.value),
        "uid" to JsonPrimitive(uid),
        "fileName" to JsonPrimitive(fileName),
        "nowMs" to JsonPrimitive(nowMs),
    ))
    val path = call("healthSafetyFileStoragePath", JsonArray(listOf(input))).valueOrNull() as? JsonPrimitive
    return path?.takeIf { it.isString }?.content?.ifEmpty { null }
}

/** `UPLOAD_PDF_CONTENT_TYPE`: the type `uploadAllowed` gives a PDF, which a company's own talk has to be (iOS picks `.pdf` only). */
suspend fun RulebookEngine.uploadPdfContentType(): String? =
    (constant("UPLOAD_PDF_CONTENT_TYPE").valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
