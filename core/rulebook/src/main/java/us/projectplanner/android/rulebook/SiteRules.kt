package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Site audits (RULEBOOK §1 readers, personal site audits), Health & Safety (§13) and the site map (§21). Web
// `lib/canonical/operationsDocuments.ts`, `payeClaims.ts`, `healthSafety.ts`, `siteMap.ts`. iOS: the
// `CanonicalBusinessEngine` wrappers of the same names (`Rulebook+OperationsDocuments.swift`, `Rulebook+PayeClaims.swift`,
// `Rulebook+SiteMapLeave.swift`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun zone(timeZone: String) = JsonObject(mapOf("timeZone" to JsonPrimitive(timeZone)))

// MARK: - Site audits

/** `parseSiteAuditDocument(id, data, { timeZone })` over many documents. iOS: `parseSiteAuditDocument`. */
suspend fun RulebookEngine.parseSiteAudits(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? =
    readEach("parseSiteAuditDocument", documents, listOf(zone(timeZone)), leaveOutOdd = true)

/**
 * `siteAuditsVisibleToViewer(audits, { operativeMode, viewerIds })` (RULEBOOK §29) over the reader's rows: an operative sees
 * the audits marked visible to operatives and the ones they wrote, under any id they go by; everyone else sees them all.
 * iOS: `siteAuditsForCurrentUser` (Swift).
 */
suspend fun RulebookEngine.siteAuditsVisibleToViewer(audits: List<JsonObject>, operativeMode: Boolean, viewerIds: List<String>): List<JsonObject>? {
    val viewer = JsonObject(mapOf("operativeMode" to JsonPrimitive(operativeMode), "viewerIds" to JsonArray(viewerIds.map(::JsonPrimitive))))
    return call("siteAuditsVisibleToViewer", args(JsonArray(audits), viewer)).valueOrNull().objects()
}

/** `PERSONAL_SITE_AUDITS_COLLECTION`. iOS: `payeClaimText("PERSONAL_SITE_AUDITS_COLLECTION")`. */
suspend fun RulebookEngine.personalSiteAuditsCollection(): String? =
    constant("PERSONAL_SITE_AUDITS_COLLECTION").valueOrNull().textOrNull()

/** `PERSONAL_SITE_AUDIT_PRIVATE_NOTE`: "Only you can see your personal site audits." iOS: same constant. */
suspend fun RulebookEngine.personalSiteAuditPrivateNote(): String? =
    constant("PERSONAL_SITE_AUDIT_PRIVATE_NOTE").valueOrNull().textOrNull()

/** `PERSONAL_SITE_AUDIT_SECTION_LABEL`: "Personal". iOS: same constant. */
suspend fun RulebookEngine.personalSiteAuditSectionLabel(): String? =
    constant("PERSONAL_SITE_AUDIT_SECTION_LABEL").valueOrNull().textOrNull()

/** `parsePersonalSiteAuditDocument(id, data, { timeZone })` over many documents. iOS: same name. */
suspend fun RulebookEngine.parsePersonalSiteAudits(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? =
    readEach("parsePersonalSiteAuditDocument", documents, listOf(zone(timeZone)), leaveOutOdd = true)

/** `personalSiteAuditsFor(audits, viewerUserId)`: the owner's own audits, newest first. iOS: same name. */
suspend fun RulebookEngine.personalSiteAuditsFor(audits: List<JsonObject>, viewerUserId: String): List<JsonObject>? =
    call("personalSiteAuditsFor", args(JsonArray(audits), JsonPrimitive(viewerUserId))).valueOrNull().objects()

/** `personalSiteAuditTitle(audit)` for many audits. iOS: same name. */
suspend fun RulebookEngine.personalSiteAuditTitles(audits: List<JsonObject>): List<String>? {
    if (audits.isEmpty()) return emptyList()
    return batchInTrips(audits.map { RuleCall("personalSiteAuditTitle", args(it)) }).map { it.valueOrNull().textOrNull() ?: return null }
}

// MARK: - Health & Safety

/** `healthSafetyDocumentIds(jobId, isSmallWorks)`: the job's `settings` documents, shared copy first. iOS: same name. */
suspend fun RulebookEngine.healthSafetyDocumentIds(jobId: String, isSmallWorks: Boolean): List<String>? =
    (call("healthSafetyDocumentIds", args(JsonPrimitive(jobId), JsonPrimitive(isSmallWorks))).valueOrNull() as? JsonArray)
        ?.map { it.textOrNull() ?: return null }

/** One job a talk may be on: its H&S documents as stored, null where there is none ([healthSafetyIssueJob]). */
data class HealthSafetyJobDocuments(val jobId: String, val collection: String, val documents: List<JsonObject?>)

/**
 * `healthSafetyIssueJob({ issueId, candidates })` (§13): which of [candidates] an older toolbox talk notice is about, by
 * the talk's issue id; `Answered(null)` when none holds it. iOS: `CanonicalBusinessEngine.healthSafetyIssueJob`
 * (`FirebaseBackend.toolboxNoticeJob`).
 */
suspend fun RulebookEngine.healthSafetyIssueJob(issueId: String, candidates: List<HealthSafetyJobDocuments>): Answered<HealthSafetyJobDocuments>? {
    val rows = candidates.map { job ->
        JsonObject(mapOf(
            "jobId" to JsonPrimitive(job.jobId), "collection" to JsonPrimitive(job.collection),
            "documents" to JsonArray(job.documents.map { it ?: JsonNull }),
        ))
    }
    return when (val answer = call("healthSafetyIssueJob", args(JsonObject(mapOf("issueId" to JsonPrimitive(issueId), "candidates" to JsonArray(rows))))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonObject)?.let { found ->
            candidates.firstOrNull { it.jobId == found.text("jobId") && it.collection == found.text("collection") }?.let { Answered(it) }
        }
    }
}

/** `mergeHealthSafetyRowCopies(primary, secondary)`: one row per id, the copy with a file kept. iOS: same name. */
suspend fun RulebookEngine.mergeHealthSafetyRowCopies(primary: JsonArray, secondary: JsonArray): JsonArray? =
    call("mergeHealthSafetyRowCopies", args(primary, secondary)).valueOrNull() as? JsonArray

/** `HEALTH_SAFETY_ARRAY_FIELDS`: the row lists a job's H&S document holds. iOS: the same field list. */
suspend fun RulebookEngine.healthSafetyArrayFields(): List<String>? =
    (constant("HEALTH_SAFETY_ARRAY_FIELDS").valueOrNull() as? JsonArray)?.map { it.textOrNull() ?: return null }

/** `parseHealthSafetyDocument(data, { projectId, timeZone })`. iOS: same name. */
suspend fun RulebookEngine.parseHealthSafetyDocument(data: JsonObject, projectId: String, timeZone: String): JsonObject? =
    call(
        "parseHealthSafetyDocument",
        args(data, JsonObject(mapOf("projectId" to JsonPrimitive(projectId), "timeZone" to JsonPrimitive(timeZone)))),
    ).valueOrNull() as? JsonObject

/** `healthSafetyIssueStatus(issue, signatures)` for many issues: `complete`, `scheduled` or `awaiting`. iOS: same name. */
suspend fun RulebookEngine.healthSafetyIssueStatuses(issues: List<JsonObject>, signatures: List<JsonObject>): List<String>? {
    if (issues.isEmpty()) return emptyList()
    val all = JsonArray(signatures)
    return batchInTrips(issues.map { RuleCall("healthSafetyIssueStatus", args(it, all)) }, tripSizeCarrying(all)).map { it.valueOrNull().textOrNull() ?: return null }
}

/**
 * One person's signature on one toolbox talk or RAMS issue, as `healthSafetySignatureWriteFields` answers it (RULEBOOK
 * 1.8.0 §1, §13): [value] goes at the field path [fieldPath] (`signatureRecords.{issue}__{user}`, so two signers never
 * overwrite each other) and [arrayRow] is unioned onto the `signatures` array older builds read.
 */
data class HealthSafetySignatureWrite(val fieldPath: List<String>, val value: JsonObject, val arrayRow: JsonObject)

/**
 * `healthSafetySignatureWriteFields(input)`: `input` is `{ issueId, userId, signatureId, status, readConfirmed,
 * signatureImageBase64, signedAt, reminderSentAt }` with instants as epoch ms. Null without an answer, and when the
 * rulebook answers null (no issue or user id). iOS: `CanonicalBusinessEngine.healthSafetySignatureWriteFields`
 * (`Rulebook+OperationsDocuments.swift`).
 */
suspend fun RulebookEngine.healthSafetySignatureWriteFields(input: JsonObject): HealthSafetySignatureWrite? {
    val answer = call("healthSafetySignatureWriteFields", args(input)).valueOrNull() as? JsonObject ?: return null
    val path = (answer["fieldPath"] as? JsonArray)?.map { it.textOrNull()?.takeIf(String::isNotEmpty) ?: return null } ?: return null
    if (path.size != 2) return null
    val value = answer["value"] as? JsonObject ?: return null
    val row = answer["arrayRow"] as? JsonObject ?: return null
    return HealthSafetySignatureWrite(path, value, row)
}

/**
 * `healthSafetyDocumentWriteFields(stored, next, { removedIds })` → `{ set, remove }`: a partial update of a job's H&S
 * document that keeps the stored rows' other fields and file links and writes an issue's status in its stored word
 * (`HS_ISSUE_STATUS_STORED`). [stored] is the document as read (null when missing). [removedIds] (RULEBOOK 1.9.0) names,
 * per list, the row ids the person deliberately removed (`{ "issues": ["I1"] }`), so removing the last row still writes
 * the empty list; null sends no options. Null without an answer. iOS: `CanonicalBusinessEngine
 * .healthSafetyDocumentWriteFields(stored:next:removedIds:)`.
 */
suspend fun RulebookEngine.healthSafetyDocumentWriteFields(stored: JsonObject?, next: JsonObject, removedIds: JsonObject? = null): JsonElement? =
    call(
        "healthSafetyDocumentWriteFields",
        if (removedIds == null) args(stored ?: JsonNull, next) else args(stored ?: JsonNull, next, JsonObject(mapOf("removedIds" to removedIds))),
    ).valueOrNull()

/**
 * `healthSafetySignatureRemovalWrites`'s answer (RULEBOOK 1.9.0): the `signatureRecords.{key}` field paths to delete
 * ([removeFieldPaths], each `["signatureRecords", key]` with the key as stored) and the `signatures` array without the
 * removed rows ([signatures]; null: no array row matched, do not write it). Both empty / null: nothing matched.
 */
data class HealthSafetySignatureRemoval(val removeFieldPaths: List<List<String>>, val signatures: JsonArray?)

/**
 * `healthSafetySignatureRemovalWrites(stored, removals)`: removing an issue ([removals] `issueId` to null) or one
 * recipient (`issueId` to `userId`) removes the matching signatures. The rulebook's null ("nothing matches") is an empty
 * [HealthSafetySignatureRemoval]; null only without an answer. iOS: `CanonicalBusinessEngine
 * .healthSafetySignatureRemovalWrites(stored:removals:)` (`FirebaseBackend.saveHealthSafetyData`).
 */
suspend fun RulebookEngine.healthSafetySignatureRemovalWrites(stored: JsonObject?, removals: List<Pair<String, String?>>): HealthSafetySignatureRemoval? {
    val list = JsonArray(removals.map { (issueId, userId) ->
        JsonObject(buildMap {
            put("issueId", JsonPrimitive(issueId))
            if (userId != null) put("userId", JsonPrimitive(userId))
        })
    })
    val answer = call("healthSafetySignatureRemovalWrites", args(stored ?: JsonNull, list)).valueOrNull() ?: return null
    if (answer is JsonNull) return HealthSafetySignatureRemoval(emptyList(), null)
    val obj = answer as? JsonObject ?: return null
    val paths = (obj["removeFieldPaths"] as? JsonArray)?.map { path ->
        (path as? JsonArray)?.map { it.textOrNull() ?: return null } ?: return null
    } ?: return null
    val signatures = when (val rows = obj["signatures"]) {
        null, is JsonNull -> null
        is JsonArray -> rows
        else -> return null
    }
    return HealthSafetySignatureRemoval(paths, signatures)
}

/** `HEALTH_SAFETY_SIGNED_OFFLINE_LABEL`: "Signed — will sync when online". iOS: `ProjectHealthSafetyViewModel.pendingSyncLabel`. */
suspend fun RulebookEngine.healthSafetySignedOfflineLabel(): String? =
    constant("HEALTH_SAFETY_SIGNED_OFFLINE_LABEL").valueOrNull().textOrNull()

// MARK: - Site map

/**
 * `siteMapPins({ jobs, bookings, managerSiteBookings, dayKey, timeZone, people })`: each live job with its booking and
 * people counts on the organisation day. iOS: `CanonicalBusinessEngine.siteMapPins` (`OrgSitesMapView`).
 */
suspend fun RulebookEngine.siteMapPins(input: JsonObject): List<JsonObject>? =
    call("siteMapPins", args(input)).valueOrNull().objects()

// MARK: - Day texts

/**
 * `taskDateText(dayKey)` for many day keys: "11 Dec 2026" (blank for a key that is not one). The rulebook's plain
 * day-key text; site audits and Health & Safety use it for their days. Null when any answer is missing.
 */
suspend fun RulebookEngine.dayKeyTextEach(dayKeys: List<String>): List<String>? {
    if (dayKeys.isEmpty()) return emptyList()
    return batchInTrips(dayKeys.map { RuleCall("taskDateText", args(JsonPrimitive(it))) }).map { it.valueOrNull().textOrNull() ?: return null }
}
