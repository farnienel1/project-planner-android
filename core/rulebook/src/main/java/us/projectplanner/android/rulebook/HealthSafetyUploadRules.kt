package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Putting a RAMS, another H&S document or a company's own toolbox talk on a job (parity A54; RULEBOOK §1, §24, P238, P473,
// P709). Web lib/canonical/healthSafetyUploads.ts, jobFilePaths.ts and uploadPolicy.ts. What may be
// uploaded is `uploadAllowed` ([UploadRules]); the save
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

/** One new row of a job's health & safety document. [timestampFields]: its fields that hold epoch milliseconds, each written as a Timestamp. */
data class NewHealthSafetyRow(val row: JsonObject, val timestampFields: List<String>)

private suspend fun RulebookEngine.newHealthSafetyRow(function: String, input: JsonObject): Maybe<NewHealthSafetyRow>? =
    when (val answer = call(function, JsonArray(listOf(input))).valueOrNull()) {
        JsonNull -> Maybe(null)
        is JsonObject -> Maybe(
            NewHealthSafetyRow(
                row = answer["row"] as? JsonObject ?: return null,
                timestampFields = (answer["timestampFields"] as? JsonArray)?.map { it.words() ?: return null } ?: return null,
            ),
        )
        else -> null
    }

private fun JsonElement?.words(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `newRamsDocument({ id, title, nowMs, fileURL, fileName, stored, trade, reviewDateMs, attachedDocTitles })` (1.184.0, P709):
 * the row of a new RAMS, its version counted on from the stored ones with the same title. It asks nobody to sign. `stored`: the
 * job's `ramsDocuments` as they are at the save. [Maybe] of null: a row with that id is stored already. iOS: `addRams`
 * (`ProjectHealthSafetyViewModel`; no wrapper yet).
 */
suspend fun RulebookEngine.newRamsDocument(input: JsonObject): Maybe<NewHealthSafetyRow>? = newHealthSafetyRow("newRamsDocument", input)

/**
 * `newOtherHealthSafetyDocument({ id, title, nowMs, fileURL, fileName, stored, trade, siteWide, issuableToClient })` (1.184.0,
 * P709): the row of another H&S document. `stored`: the job's `otherDocuments`. iOS: `addOtherDoc` (no wrapper yet).
 */
suspend fun RulebookEngine.newOtherHealthSafetyDocument(input: JsonObject): Maybe<NewHealthSafetyRow>? =
    newHealthSafetyRow("newOtherHealthSafetyDocument", input)

/**
 * `newCompanyToolboxTalk({ id, title, nowMs, fileURL, stored, category, general, trades, purpose, keyPoints,
 * ownerOrganizationId })` (1.184.0, P709): the row of a company's own talk, approved at once. `stored`: the job's `talks`.
 * iOS: `addUploadedTalk` (no wrapper yet).
 */
suspend fun RulebookEngine.newCompanyToolboxTalk(input: JsonObject): Maybe<NewHealthSafetyRow>? = newHealthSafetyRow("newCompanyToolboxTalk", input)

/** The status of a stored RAMS as shown: "Active" and the iPhone's "live" are one. */
data class RamsDocumentStatus(val text: String, val active: Boolean)

/** `ramsDocumentStatus(status)` (1.184.0, P709) for each of [statuses]. iOS: `document.status.capitalized` (no wrapper yet). */
suspend fun RulebookEngine.ramsDocumentStatuses(statuses: List<String>): List<RamsDocumentStatus>? =
    batchInTrips(statuses.map { RuleCall("ramsDocumentStatus", JsonArray(listOf(JsonPrimitive(it)))) }).map { answer ->
        val status = answer.valueOrNull() as? JsonObject ?: return null
        RamsDocumentStatus(
            text = status["text"].words() ?: return null,
            active = (status["active"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
        )
    }
