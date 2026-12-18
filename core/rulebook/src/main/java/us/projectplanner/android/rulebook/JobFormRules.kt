package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/*
 * The job form and the job it saves (rulebook 1.128.0, web P222–P224; RULEBOOK §21 "The job form and the job it
 * saves", web lib/canonical/jobForm.ts): Create project, Create small works and Edit job.
 *
 * iOS twins: none yet (the iPhone is on an older pack). Until it syncs, iOS decides the same in Swift:
 * `CreateProjectView` / `CreateSmallWorksView` `requiredFilledCount` and `createProject` (the checks and their words),
 * `FirebaseBackend.jobDocumentPayload` / `jobSaveFields` (the document and the edit), `EditProjectView.durationBanner`
 * (the duration line) and `NotificationService.notifyProjectCreated` / `notifySmallWorksCreated` (the notices).
 *
 * Kotlin only passes the form and reads the answer back. A null return means the engine had no answer: the screen says
 * "Couldn't load the rules — try again" and nothing is written on a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asInt(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/**
 * `jobFormRequiredProgress`'s answer: the [missing] fields in screen order, how many of the [total] required fields are
 * [filled], the one message to show ([firstError]: the client's or the managers' when only that is missing, else "Fill
 * the 7 required fields to continue", then the dates) and whether the form may be saved ([complete]).
 */
data class JobFormProgress(
    val missing: List<String>,
    val filled: Int,
    val total: Int,
    val firstError: String?,
    val complete: Boolean,
)

/**
 * `jobFormRequiredProgress(input, { editing, collection })`. [input] is the `JobFormInput` of jobForm.ts (`jobNumber`,
 * `siteName`, `client: { id, … }`, `managerIds`, the address lines, `useMapPin` / `latitude` / `longitude`,
 * `startDay` / `endDay`). With [editing] the managers are not required. Null without an answer.
 */
suspend fun RulebookEngine.jobFormRequiredProgress(input: JsonObject, editing: Boolean, collection: String): JobFormProgress? {
    val options = JsonObject(mapOf("editing" to JsonPrimitive(editing), "collection" to JsonPrimitive(collection)))
    val o = call("jobFormRequiredProgress", args(input, options)).valueOrNull() as? JsonObject ?: return null
    val firstError = when (val e = o["firstError"]) {
        null, is JsonNull -> null
        else -> e.asText() ?: return null
    }
    return JobFormProgress(
        missing = o["missing"].asTexts() ?: return null,
        filled = o["filled"].asInt() ?: return null,
        total = o["total"].asInt() ?: return null,
        firstError = firstError,
        complete = o["complete"].asBool() ?: return null,
    )
}

/**
 * `jobFormDefaultEndDay(startDay, collection)`: a new job's end day (`YYYY-MM-DD`), 30 days after [startDay] for a
 * project and 7 for small works (`JOB_FORM_DEFAULT_LENGTH_DAYS`). '' when [startDay] is not a day. Null without an
 * answer.
 */
suspend fun RulebookEngine.jobFormDefaultEndDay(startDay: String, collection: String): String? =
    call("jobFormDefaultEndDay", args(JsonPrimitive(startDay), JsonPrimitive(collection)), memo = true).valueOrNull().asText()

/**
 * `jobDurationText(startDay, endDay)`: Edit job's "2 months, 3 days" (iOS `EditProjectView.durationBanner`, worked out
 * in Swift). '' when either day is not a day or the end is before the start. Null without an answer.
 */
suspend fun RulebookEngine.jobDurationText(startDay: String, endDay: String): String? =
    call("jobDurationText", args(JsonPrimitive(startDay), JsonPrimitive(endDay)), memo = true).valueOrNull().asText()

/**
 * `jobCreateDocument(input, context)`: the whole new `projects` / `smallWorks` document (text trimmed, the postcode as
 * saved, `siteAddress`, the `client` map, `startDate` / `endDate` the first instant of the organisation's day, the type,
 * the legacy `manager` label, the three manager fields, `isLive`, `hiddenOperativeUserIds`, the pin only when there is
 * one, `createdAt`), as a create document: `timestampFields` `startDate`, `endDate`, `createdAt`; the server
 * `updatedAt`; with write metadata. Its `set` carries no `id` field (the document id is `documentId`).
 *
 * [input] is the form ([jobFormRequiredProgress]'s input plus `id`, the new upper-case UUID, `jobTypeName`,
 * `primaryManagerName` and `description`); [context] is `{ organizationId, collection, nowIso, timeZone, managers,
 * accounts }` (the `managers` catalogue's `{ id, email }` rows and the users' `{ id, email, isActive }`, for
 * `managerUserIds`). Refused with `missing_…` / `invalid_dates` when the form is not complete. Null without an answer.
 */
suspend fun RulebookEngine.jobCreateDocument(input: JsonObject, context: JsonObject): CreateDocumentAnswer? =
    readCreateDocumentAnswer(CreateDocumentBuilder.JOB, call(CreateDocumentBuilder.JOB, args(input, context)).valueOrNull())

/**
 * `jobSaveFields`'s answer: the partial update of an edit ([set] / [remove], RULEBOOK §1), which [set] fields are
 * Timestamps ([timestampFields], epoch milliseconds in [set]), which take the server time ([serverTimeFields]) and
 * whether anything [changed].
 */
data class JobSaveWrite(
    val set: JsonObject,
    val remove: List<String>,
    val timestampFields: List<String>,
    val serverTimeFields: List<String>,
    val changed: Boolean,
)

/**
 * `jobSaveFields(stored, input, context)`: an edit's partial update against the job as the editor opened it ([stored]):
 * what reads the same is left exactly as stored, moving from a pin to an address removes the coordinates, and with
 * `mayChangeManagers` false the manager fields and the label are never written. [input] is [jobCreateDocument]'s;
 * [context] is `{ collection, timeZone, mayChangeManagers, managers, accounts }`. Null without an answer.
 */
suspend fun RulebookEngine.jobSaveFields(stored: JsonObject, input: JsonObject, context: JsonObject): JobSaveWrite? {
    val o = call("jobSaveFields", args(stored, input, context)).valueOrNull() as? JsonObject ?: return null
    return JobSaveWrite(
        set = o["set"] as? JsonObject ?: return null,
        remove = o["remove"].asTexts() ?: return null,
        timestampFields = o["timestampFields"].asTexts() ?: return null,
        serverTimeFields = o["serverTimeFields"].asTexts() ?: return null,
        changed = o["changed"].asBool() ?: return null,
    )
}

/**
 * `jobCreatedNotices(job, context)` (§13): the "New Project" / "New Small Works" inbox rows for each active admin but
 * the one who created [job] (`companyActivityRecipients`), each a `notificationCreateDocument` input (`id`, `type`
 * `project_created` / `small_works_created`, `title`, `message`, `userId`, `actorUserId`, `organizationId`,
 * `relatedId`, `catalogue`). [job] is `{ id, jobNumber, siteName }`; [context] is `{ collection, actorName,
 * organizationId, actorUserId, actorEmail, roster }`. Null without an answer.
 */
suspend fun RulebookEngine.jobCreatedNotices(job: JsonObject, context: JsonObject): List<JsonObject>? =
    (call("jobCreatedNotices", args(job, context)).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }
