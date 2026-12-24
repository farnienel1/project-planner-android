package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/*
 * Files, photos and site audits put on a deadline or a task (RULEBOOK §23, §24, §34; web `lib/canonical/deadlineWrites.ts`,
 * `jobFilePaths.ts`, `taskRules.ts`). What may be uploaded is `uploadAllowed` ([UploadRules]); these say where a file goes,
 * what is stored of it, how many a task may hold and the words. Kotlin passes inputs and returns answers; null means no
 * answer ("Couldn't load the rules — try again").
 */

private fun attachArgs(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.attachText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun textOrNull(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun texts(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

private fun JsonElement?.attachTexts(): List<String>? =
    if (this is JsonArray) map { it.attachText() ?: return null } else null

private fun JsonElement?.attachNumber(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

// MARK: - A deadline

/**
 * `deadlineFileAttached(item, { name, url }, by)`: the deadline with the file that is now up and its history line. [url] is
 * the file's download link, never its path. iOS: `DLEditDeadlineScreen` builds it in Swift (no wrapper yet).
 */
suspend fun RulebookEngine.deadlineFileAttached(item: JsonObject, name: String, url: String, by: DeadlineChangeBy): JsonObject? =
    call("deadlineFileAttached", attachArgs(item, JsonObject(mapOf("name" to JsonPrimitive(name), "url" to JsonPrimitive(url))), by.json())).valueOrNull() as? JsonObject

/**
 * `deadlineSiteAuditTitle(audit)` for each audit: its own title, else its type. iOS: `WorkAccess.siteAuditRef`, in Swift
 * (no wrapper yet).
 */
suspend fun RulebookEngine.deadlineSiteAuditTitles(audits: List<JsonObject>): List<String>? =
    if (audits.isEmpty()) emptyList() else batchInTrips(audits.map { RuleCall("deadlineSiteAuditTitle", attachArgs(it)) }).map { it.valueOrNull().attachText() ?: return null }

/**
 * `healthSafetyFileStoragePath({ organizationId, jobId, category, uid, fileName, nowMs })`: where a job's health & safety
 * or deadline file goes ([category] `deadlines`). Null: no answer, or a part that can't be a folder (nothing is
 * uploaded). iOS: `FirebaseBackend.uploadHealthSafetyFile`.
 */
suspend fun RulebookEngine.healthSafetyFileStoragePath(organizationId: String, jobId: String, category: String, uid: String, fileName: String, nowMs: Long): String? =
    call("healthSafetyFileStoragePath", attachArgs(JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId), "jobId" to JsonPrimitive(jobId), "category" to JsonPrimitive(category),
        "uid" to JsonPrimitive(uid), "fileName" to JsonPrimitive(fileName), "nowMs" to JsonPrimitive(nowMs),
    )))).valueOrNull().attachText()?.ifEmpty { null }

// MARK: - A task

/**
 * `taskFileStoragePath({ organizationId, taskId, uid, fileName, nowMs, kind })`: where a task's photo ([image]) or document
 * goes, in the iPhone's folders. Null as above. iOS: `FirebaseBackend.uploadTaskImage` / `uploadTaskFile`.
 */
suspend fun RulebookEngine.taskFileStoragePath(organizationId: String, taskId: String, uid: String, fileName: String, nowMs: Long, image: Boolean): String? =
    call("taskFileStoragePath", attachArgs(JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId), "taskId" to JsonPrimitive(taskId), "uid" to JsonPrimitive(uid),
        "fileName" to JsonPrimitive(fileName), "nowMs" to JsonPrimitive(nowMs), "kind" to JsonPrimitive(if (image) "image" else "file"),
    )))).valueOrNull().attachText()?.ifEmpty { null }

/** `taskAttachmentSources('android')` with `TASK_ATTACHMENT_SOURCE_LABELS`: camera, library, files, site_audit. iOS: `TaskRulebook.iosAttachmentSources`. */
suspend fun RulebookEngine.taskAttachmentSources(): List<Pair<String, String>>? {
    val sources = call("taskAttachmentSources", attachArgs(JsonPrimitive("android")), memo = true).valueOrNull().attachTexts() ?: return null
    val labels = constant("TASK_ATTACHMENT_SOURCE_LABELS").valueOrNull() as? JsonObject ?: return null
    return sources.map { it to (labels[it].attachText() ?: return null) }
}

/** `TASK_ATTACHMENT_HELP`: "Photos (JPG, PNG, WebP, HEIC) or PDF, up to 10 MB each, 10 files max". */
suspend fun RulebookEngine.taskAttachmentHelp(): String? = textConstant("TASK_ATTACHMENT_HELP")

/** `TASK_ATTACHMENT_RULES.upload`: how many go up at once, how long one may send nothing, and how often such a one is tried again. iOS: `TaskRulebook.UploadRules`. */
data class TaskUploadRules(val parallel: Int, val stallTimeoutMs: Long, val maxRetries: Int)

suspend fun RulebookEngine.taskUploadRules(): TaskUploadRules? {
    val upload = (constant("TASK_ATTACHMENT_RULES").valueOrNull() as? JsonObject)?.get("upload") as? JsonObject ?: return null
    return TaskUploadRules(
        parallel = upload["parallel"].attachNumber()?.toInt()?.takeIf { it > 0 } ?: return null,
        stallTimeoutMs = upload["stallTimeoutSeconds"].attachNumber()?.let { (it * 1000).toLong() }?.takeIf { it > 0 } ?: return null,
        maxRetries = upload["maxRetries"].attachNumber()?.toInt()?.takeIf { it >= 0 } ?: return null,
    )
}

/**
 * `taskAttachmentCheck({ name, mime, sizeBytes, existingFiles, existingDocuments })`: may this file go on the task beside
 * what is there and picked? `Answered(null)`: yes; else its message. iOS: `TaskRulebook.attachmentRefusal`.
 */
suspend fun RulebookEngine.taskAttachmentRefusal(name: String, mime: String, sizeBytes: Long, existingFiles: Int, existingDocuments: Int): Answered<String>? {
    val row = call("taskAttachmentCheck", attachArgs(JsonObject(mapOf(
        "name" to JsonPrimitive(name), "mime" to JsonPrimitive(mime), "sizeBytes" to JsonPrimitive(sizeBytes),
        "existingFiles" to JsonPrimitive(existingFiles), "existingDocuments" to JsonPrimitive(existingDocuments),
    )))).valueOrNull() as? JsonObject ?: return null
    return if (row["result"].attachText() == "ok") Answered(null) else row["message"].attachText()?.let { Answered(it) }
}

/** `taskUploadProgressText(done, total, percent)`: "Uploading 1 of 3 · 57%". iOS: a progress bar in Swift (no wrapper). */
suspend fun RulebookEngine.taskUploadProgressText(done: Int, total: Int, percent: Int): String? =
    call("taskUploadProgressText", attachArgs(JsonPrimitive(done), JsonPrimitive(total), JsonPrimitive(percent))).valueOrNull().attachText()

/**
 * `taskAttachmentFields({ imageURLs, file, siteAudit, uploaded })`: the five stored attachment fields of a task, once every
 * file is up: the photos kept then the new ones, a new document in the old one's place, the site audit. iOS:
 * `AddProjectTaskView` sets the same fields in Swift (no wrapper yet).
 */
suspend fun RulebookEngine.taskAttachmentFields(
    imageUrls: List<String>,
    file: Pair<String, String?>?,
    siteAudit: Pair<String, String>?,
    uploadedImages: List<String>,
    uploadedDocument: Pair<String, String>?,
): JsonObject? = call("taskAttachmentFields", attachArgs(JsonObject(mapOf(
    "imageURLs" to texts(imageUrls),
    "file" to (file?.let { JsonObject(mapOf("url" to JsonPrimitive(it.first), "name" to textOrNull(it.second))) } ?: JsonNull),
    "siteAudit" to (siteAudit?.let { JsonObject(mapOf("id" to JsonPrimitive(it.first), "title" to JsonPrimitive(it.second))) } ?: JsonNull),
    "uploaded" to JsonObject(mapOf(
        "images" to texts(uploadedImages),
        "document" to (uploadedDocument?.let { JsonObject(mapOf("url" to JsonPrimitive(it.first), "name" to JsonPrimitive(it.second))) } ?: JsonNull),
    )),
)))).valueOrNull() as? JsonObject

/**
 * `taskProofFields({ task, uploaded, notes, completedItemIds })`: the complete step's stored fields, for Save progress and
 * Complete task: new proof goes after what is stored on [task], never in its place. iOS:
 * `TaskCompletionPopupView` does it in Swift (no wrapper yet).
 */
suspend fun RulebookEngine.taskProofFields(task: JsonObject, uploadedImages: List<String>, uploadedDocuments: List<String>, notes: String, completedItemIds: List<String>): JsonObject? =
    call("taskProofFields", attachArgs(JsonObject(mapOf(
        "task" to JsonObject(mapOf("completionImages" to (task["completionImages"] ?: JsonNull), "completionFiles" to (task["completionFiles"] ?: JsonNull))),
        "uploaded" to JsonObject(mapOf("images" to texts(uploadedImages), "documents" to texts(uploadedDocuments))),
        "notes" to JsonPrimitive(notes),
        "completedItemIds" to texts(completedItemIds),
    )))).valueOrNull() as? JsonObject
