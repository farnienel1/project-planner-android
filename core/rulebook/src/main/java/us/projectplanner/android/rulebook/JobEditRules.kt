package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Create project, Create small works, Edit job and the Assigned managers editor (RULEBOOK §1 "Partial writes only",
 * §11 "Job managers", §16 / §17 "Jobs and bookings", §21 "Job edits", §36 "Job location"; parity A40).
 *
 * iOS twins: `CanonicalBusinessEngine.canChangeJobManagers` / `canEditJob` (Rulebook+JobAccess.swift),
 * `jobManagerCandidates` / `jobManagerAssignments` (Rulebook+JobManagers.swift), `jobManagerRequiredError`,
 * `jobManagerUserIds`, `jobWriteKeysWithoutManagerList` and the `jobWriteFields` builder named by
 * `FirebaseBackend.saveJobDocument`; `UKPostcodeText.inputValue` / `.display` for the postcode helpers.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

/** `canChangeJobManagers(viewer, kind)`: the manager picker on a job (create and edit). [kind] is `projects` or `smallWorks`. */
suspend fun RulebookEngine.canChangeJobManagers(viewer: JsonObject, kind: String): Boolean? =
    call("canChangeJobManagers", args(viewer, JsonPrimitive(kind))).valueOrNull().asBool()

/**
 * `canEditJob(viewer, job, kind, managers)`: the Edit control on a job's page. [managers] is the `managers` catalogue
 * (`{ id, email }` rows), which `isJobManager` reads for a manager without the toggle.
 */
suspend fun RulebookEngine.canEditJob(viewer: JsonObject, job: JsonObject, kind: String, managers: List<JsonObject>): Boolean? =
    call("canEditJob", args(viewer, job, JsonPrimitive(kind), JsonArray(managers))).valueOrNull().asBool()

/** [canEditJob] for each of [jobs] (with its kind), in order, in trips sized by the managers each call carries; null when any had no answer. */
suspend fun RulebookEngine.canEditJobEach(viewer: JsonObject, jobs: List<Pair<JsonObject, String>>, managers: List<JsonObject>): List<Boolean>? {
    val all = JsonArray(managers)
    return batchInTrips(jobs.map { (job, kind) -> RuleCall("canEditJob", args(viewer, job, JsonPrimitive(kind), all)) }, TripSize.carrying(all))
        .map { it.valueOrNull().asBool() ?: return null }
}

/** One `jobManagerCandidates` row: the person's live users document [id], every id they go by, email, name, level. */
data class JobManagerCandidate(val id: String, val userIds: List<String>, val email: String, val name: String, val level: String)

private fun JsonElement?.candidate(): JobManagerCandidate? {
    val row = this as? JsonObject ?: return null
    return JobManagerCandidate(
        id = row["id"].asText() ?: return null,
        userIds = row["userIds"].asTexts() ?: return null,
        email = row["email"].asText() ?: return null,
        name = row["name"].asText() ?: return null,
        level = row["level"].asText() ?: return null,
    )
}

/**
 * `jobManagerCandidates(roster)`: who the picker lists (active admins, super admins and managers, one per person, by
 * name). [roster] is every users document of the organisation as `parseUserDocument` reads it (never the email fold).
 */
suspend fun RulebookEngine.jobManagerCandidates(roster: List<JsonObject>): List<JobManagerCandidate>? =
    (call("jobManagerCandidates", args(JsonArray(roster))).valueOrNull() as? JsonArray)?.map { it.candidate() ?: return null }

/**
 * One `jobManagerAssignments` row: the id as stored on the job, `current` / `former` / `unknown`, the candidate when
 * current, the person's name ('' when unknown) and the former-manager note (`JOB_MANAGER_FORMER_NOTES`).
 */
data class JobManagerAssignment(
    val storedId: String,
    val state: String,
    val candidate: JobManagerCandidate?,
    val name: String,
    val note: String?,
)

/**
 * `jobManagerAssignmentsOnRoster(job, roster)`: each manager stored on the job as it reads now. [roster] is
 * [jobManagerRoster] (the `managers` catalogue, every users document, the organisation id), the same roster the job
 * cards and the job page name managers from.
 */
suspend fun RulebookEngine.jobManagerAssignmentsOnRoster(job: JsonObject, roster: JsonObject): List<JobManagerAssignment>? =
    (call("jobManagerAssignmentsOnRoster", args(job, roster)).valueOrNull() as? JsonArray)?.map { element ->
        val row = element as? JsonObject ?: return null
        val candidate = row["candidate"]
        JobManagerAssignment(
            storedId = row["storedId"].asText() ?: return null,
            state = row["state"].asText() ?: return null,
            candidate = if (candidate == null || candidate is JsonNull) null else candidate.candidate() ?: return null,
            name = row["name"].asText() ?: return null,
            note = row["note"].asText(),
        )
    }

/**
 * `jobManagerRequiredError(managerIds)`: `JOB_MANAGER_REQUIRED_MESSAGE` ("Please assign at least one manager") when a
 * new job has no manager; [Answered.value] null when it has one. Null without an answer.
 */
suspend fun RulebookEngine.jobManagerRequiredError(managerIds: List<String>): Answered<String>? =
    when (val v = call("jobManagerRequiredError", args(strings(managerIds))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }

/**
 * `jobManagerUserIds(job, managers, accounts)`: the `managerUserIds` written beside `managerIds` (§16). [job] carries
 * `managerIds` / `managerId`; [managers] the catalogue rows (`{ id, email }`); [accounts] the users documents
 * (`{ id, email, isActive }`). For a notice they keep their `formerUserIds` (1.188.0, point 78), so a manager stored under an
 * old login is told; never for a save, as the stored ids may change the job.
 */
suspend fun RulebookEngine.jobManagerUserIds(job: JsonObject, managers: List<JsonObject>, accounts: List<JsonObject>): List<String>? =
    call("jobManagerUserIds", args(job, JsonArray(managers), JsonArray(accounts))).valueOrNull().asTexts()

/** `jobTypeStoredFields(name, collection)` → `{ jobType, customJobType }` (the picker's type as stored, §21). */
suspend fun RulebookEngine.jobTypeStoredFields(name: String, collection: String): JsonObject? =
    call("jobTypeStoredFields", args(JsonPrimitive(name), JsonPrimitive(collection))).valueOrNull() as? JsonObject

/**
 * `jobWriteFields(before, next)` → `{ set, remove }`: the partial write of a job (manager ids, the address lines and
 * the map pin each written together; `id`, `createdAt`, `organizationId` on create only). [before] null is a create.
 * The raw answer, read by the write layer's `RulebookWrite.fromAnswer`.
 */
suspend fun RulebookEngine.jobWriteFields(before: JsonObject?, next: JsonObject): JsonElement? =
    call("jobWriteFields", args(before ?: JsonNull, next)).valueOrNull()

/** `jobWriteWithoutManagerList(fields)`: [fields] without `JOB_MANAGER_LIST_FIELDS` (a save by someone who may not change them). */
suspend fun RulebookEngine.jobWriteWithoutManagerList(fields: JsonObject): JsonObject? =
    call("jobWriteWithoutManagerList", args(fields)).valueOrNull() as? JsonObject

/** `postcodeInputValue(text)`: the postcode field while typing (x look-alikes become x, letters upper case). */
suspend fun RulebookEngine.postcodeInputValue(text: String): String? =
    call("postcodeInputValue", args(JsonPrimitive(text)), memo = true).valueOrNull().asText()

/** `formatPostcodeForSave(text)`: the postcode as a job save stores it ("SW1X 9HR"). */
suspend fun RulebookEngine.formatPostcodeForSave(text: String): String? =
    call("formatPostcodeForSave", args(JsonPrimitive(text)), memo = true).valueOrNull().asText()

/** `formatSiteAddress(job)`: the one-line address of the lines (`siteAddress`, kept for older builds). */
suspend fun RulebookEngine.formatSiteAddress(job: JsonObject): String? =
    call("formatSiteAddress", args(job)).valueOrNull().asText()

/** [formatSiteAddress] of each of [jobs], in order, in trips ([batchInTrips]); null when any had no answer. */
suspend fun RulebookEngine.formatSiteAddressEach(jobs: List<JsonObject>): List<String>? =
    batchInTrips(jobs.map { RuleCall("formatSiteAddress", args(it)) }).map { it.valueOrNull().asText() ?: return null }

/**
 * `openMapsForProject(job)` (jobLocation.ts, P49, owner decision 14 Dec: the website's rule): the link a job's Maps
 * buttons open — the stored pin when the job uses one (`https://www.google.com/maps?q=lat,lng`), else a Google Maps
 * search for `formatSiteAddress` when `isMappableSiteAddress` says it can be mapped. [Answered.value] null: nothing to
 * map (the buttons are hidden). Null without an answer. [job] is the job as `parseJobDocument` reads it. iOS has no
 * wrapper yet: `ProjectDetailView.openInGoogleMaps` / `openInAppleMaps` / `hasValidLocation` decide in Swift.
 */
suspend fun RulebookEngine.openMapsForProject(job: JsonObject): Answered<String>? =
    when (val v = call("openMapsForProject", args(job)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }

/**
 * `tidyUkPostcodesInText(text)`: a stored address with every UK postcode in it shown as "SW1X 9HR" (an x look-alike
 * read as x), the rest as stored. Display only. iOS twin: `UKPostcodeText.tidyAddress` (`Project.displaySiteAddress`).
 */
suspend fun RulebookEngine.tidyUkPostcodesInText(text: String): String? =
    call("tidyUkPostcodesInText", args(JsonPrimitive(text)), memo = true).valueOrNull().asText()

/** [tidyUkPostcodesInText] of each of [texts], in order (a page's addresses in one go). Null if any answer is missing. */
suspend fun RulebookEngine.tidyUkPostcodesInTexts(texts: List<String>): List<String>? {
    val answers = batchInTrips(texts.map { RuleCall("tidyUkPostcodesInText", args(JsonPrimitive(it))) })
    return answers.map { it.valueOrNull().asText() ?: return null }.takeIf { it.size == texts.size }
}

/** `formatPostcodeForDisplay(text)`: a stored postcode as the Edit form opens with it (iOS `UKPostcodeText.display`). */
suspend fun RulebookEngine.formatPostcodeForDisplay(text: String): String? =
    call("formatPostcodeForDisplay", args(JsonPrimitive(text)), memo = true).valueOrNull().asText()
