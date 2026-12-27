package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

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
    return batchInTrips(issues.map { RuleCall("healthSafetyIssueStatus", args(it, all)) }, TripSize.carrying(all)).map { it.valueOrNull().textOrNull() ?: return null }
}

/**
 * One person's signature on one toolbox talk or RAMS issue, as `healthSafetySignatureWriteFields` answers it (RULEBOOK
 * 1.8.0 §1, §13): [value] goes at the field path [fieldPath] (`signatureRecords.{issue}__{user}`, so two signers never
 * overwrite each other) and [arrayRow] is unioned onto the `signatures` array older builds read. Since 1.198.0 the picture is
 * in [value] alone: [arrayRow] is the same row without it.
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
 * removed rows ([signatures]; null: no array row matched, do not write it). [deletePaths] (1.198.0): the pictures kept as
 * documents of their own, under the organisation (`settings/{id}`), to delete in the same save. All empty / null: nothing matched.
 */
data class HealthSafetySignatureRemoval(val removeFieldPaths: List<List<String>>, val signatures: JsonArray?, val deletePaths: List<String> = emptyList())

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
    val pictures = (obj["deletePaths"] as? JsonArray)?.map { it.textOrNull()?.takeIf(String::isNotEmpty) ?: return null } ?: return null
    return HealthSafetySignatureRemoval(paths, signatures, pictures)
}

/**
 * How a signature is drawn to be stored on a toolbox talk or RAMS (RULEBOOK §1, 1.198.0): the ink alone, at most [maxWidth]
 * by [maxHeight] pixels and never made larger, each pixel's strength one of [levels] even steps, at most [maxBase64Length]
 * characters of base64. A timesheet's signature is not one of these.
 */
data class HealthSafetySignatureImageSpec(val maxWidth: Int, val maxHeight: Int, val levels: Int, val maxBase64Length: Int)

/** `healthSafetySignatureImageSpec()` (1.198.0). iOS has no wrapper yet. */
suspend fun RulebookEngine.healthSafetySignatureImageSpec(): HealthSafetySignatureImageSpec? {
    val answer = call("healthSafetySignatureImageSpec", args()).valueOrNull() as? JsonObject ?: return null
    fun number(name: String) = (answer[name] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 }
    return HealthSafetySignatureImageSpec(
        number("maxWidth") ?: return null, number("maxHeight") ?: return null,
        number("levels")?.takeIf { it in 2..256 } ?: return null, number("maxBase64Length") ?: return null,
    )
}

/**
 * Where one signature's picture is (`healthSafetySignaturePicture`, 1.198.0): [base64] when it is on the row, [path] when it is
 * a document of its own under the organisation (its `signatureImageBase64`), neither when there is none.
 */
data class HealthSafetySignaturePicture(val base64: String? = null, val path: String? = null)

/**
 * `healthSafetySignaturePicture(row)` for each of [signatures] (`parseHealthSafetyDocument`'s rows). Only for showing or
 * printing one: whether somebody has signed is the row's `status`. iOS has no wrapper yet.
 */
suspend fun RulebookEngine.healthSafetySignaturePictures(signatures: List<JsonObject>): List<HealthSafetySignaturePicture>? {
    if (signatures.isEmpty()) return emptyList()
    return batchInTrips(signatures.map { row -> RuleCall("healthSafetySignaturePicture", args(JsonObject(row.filterKeys { it in SIGNATURE_PICTURE_FIELDS }))) }).map { answer ->
        val picture = answer.valueOrNull() as? JsonObject ?: return null
        when (picture["state"].textOrNull()) {
            "here" -> HealthSafetySignaturePicture(base64 = picture["base64"].textOrNull() ?: return null)
            "elsewhere" -> HealthSafetySignaturePicture(path = picture["path"].textOrNull() ?: return null)
            "none" -> HealthSafetySignaturePicture()
            else -> return null
        }
    }
}

/** What `healthSafetySignaturePicture` reads of a row. */
private val SIGNATURE_PICTURE_FIELDS = setOf("status", "issueId", "signatureImageBase64", "signatureImageId")

/**
 * `HEALTH_SAFETY_PAGE_FULL_MESSAGE` (1.198.0): said alone, in place of Firestore's words, when a save is refused because the
 * job's Health & Safety document would be over Firestore's limit. iOS has no wrapper yet.
 */
suspend fun RulebookEngine.healthSafetyPageFullMessage(): String? = constant("HEALTH_SAFETY_PAGE_FULL_MESSAGE").valueOrNull().textOrNull()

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

/** A place on the map: `{ latitude, longitude }`, as the rulebook's `SiteMapPoint`. */
data class MapPoint(val latitude: Double, val longitude: Double) {
    fun json(): JsonObject = JsonObject(mapOf("latitude" to JsonPrimitive(latitude), "longitude" to JsonPrimitive(longitude)))

    companion object {
        /** The point in [value], or null when it is not one. */
        fun of(value: JsonElement?): MapPoint? {
            val point = value as? JsonObject ?: return null
            val latitude = (point["latitude"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
            val longitude = (point["longitude"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
            return MapPoint(latitude, longitude)
        }
    }
}

/**
 * Where a job goes on the map (`siteMapPlacement`'s answer): [kind] `stored`, `addressCoordinates`, `postcode`, `pending`,
 * `postcodeNotFound`, `lookupFailed`, `noPostcode` or `noAddress`; the [point] when it is placed; the [postcode] looked up.
 */
data class SiteMapPlacement(val kind: String, val point: MapPoint?, val postcode: String?) {
    internal fun json(): JsonObject = JsonObject(buildMap {
        put("kind", JsonPrimitive(kind))
        point?.let { put("coordinates", it.json()) }
        postcode?.let { put("postcode", JsonPrimitive(it)) }
    })
}

/** The fields `siteMapPlacement` and `siteMapPostcode` read of a job, as `parseJobDocument` gave them. */
private fun siteMapSite(job: JsonObject) = JsonObject(
    listOf("latitude", "longitude", "addressLine1", "addressLine2", "townCity", "postcode", "siteAddress", "usesMapPinForLocation")
        .associateWith { job[it] ?: JsonNull },
)

/**
 * `siteMapPostcode(job)` for many jobs, in order: the UK postcode to look up ("SW1X 9HR"), null inside [Answered] for a
 * job without one. Null when any answer is missing. iOS: `SiteMapPlacementRules.postcode`.
 */
suspend fun RulebookEngine.siteMapPostcodeEach(jobs: List<JsonObject>): List<Answered<String>>? {
    if (jobs.isEmpty()) return emptyList()
    return batchInTrips(jobs.map { RuleCall("siteMapPostcode", args(siteMapSite(it))) }).map { answer ->
        when (val value = answer.valueOrNull()) {
            is JsonNull -> Answered(null)
            else -> Answered(value.textOrNull() ?: return null)
        }
    }
}

/** One job to place: its row, the postcode [siteMapPostcodeEach] gave, and what the lookup knows of that postcode. */
data class SiteMapSite(val job: JsonObject, val postcode: String?, val lookup: PostcodeAnswer?)

/** What is known of a looked-up postcode. */
sealed interface PostcodeAnswer {
    data class Found(val point: MapPoint) : PostcodeAnswer

    /** postcodes.io does not know it. */
    data object NotFound : PostcodeAnswer

    /** The lookup could not be reached. */
    data object Failed : PostcodeAnswer
}

/**
 * `siteMapPlacement(site, postcodes, failedPostcodes)` for many jobs, in order (each call carries only its own job's
 * lookup, which is all the rule reads). Null when any answer is missing. iOS: `SiteMapPlacementRules.placement`.
 */
suspend fun RulebookEngine.siteMapPlacementEach(sites: List<SiteMapSite>): List<SiteMapPlacement>? {
    if (sites.isEmpty()) return emptyList()
    return batchInTrips(
        sites.map { site ->
            val known = when (val lookup = site.lookup.takeIf { site.postcode != null }) {
                is PostcodeAnswer.Found -> mapOf(site.postcode.orEmpty() to lookup.point.json())
                PostcodeAnswer.NotFound -> mapOf(site.postcode.orEmpty() to JsonNull)
                PostcodeAnswer.Failed, null -> emptyMap()
            }
            val failed = listOfNotNull(site.postcode.takeIf { site.lookup is PostcodeAnswer.Failed }).map(::JsonPrimitive)
            RuleCall("siteMapPlacement", args(siteMapSite(site.job), JsonObject(known), JsonArray(failed)))
        },
    ).map { answer ->
        val placed = answer.valueOrNull() as? JsonObject ?: return null
        SiteMapPlacement(placed["kind"].textOrNull() ?: return null, MapPoint.of(placed["coordinates"]), placed["postcode"].textOrNull())
    }
}

/** `siteMapPlacementUnplaced(placement)` for many: true for a job listed for a pin set by hand. iOS: `SiteMapPlacementRules`. */
suspend fun RulebookEngine.siteMapPlacementUnplacedEach(placements: List<SiteMapPlacement>): List<Boolean>? {
    if (placements.isEmpty()) return emptyList()
    return batchInTrips(placements.map { RuleCall("siteMapPlacementUnplaced", args(it.json())) })
        .map { (it.valueOrNull() as? JsonPrimitive)?.booleanOrNull ?: return null }
}

/** `siteMapUnplacedReason(placement)` for many: "No postcode in the address". iOS: `SiteMapPlacementRules.unplacedReason`. */
suspend fun RulebookEngine.siteMapUnplacedReasonEach(placements: List<SiteMapPlacement>): List<String>? {
    if (placements.isEmpty()) return emptyList()
    return batchInTrips(placements.map { RuleCall("siteMapUnplacedReason", args(it.json())) }).map { it.valueOrNull().textOrNull() ?: return null }
}

/**
 * `siteMapJobShown(job, { includeCompleted, dayKey, timeZone, bookedThatDay })` for many jobs, each with whether someone is
 * booked on it that day (`siteMapPins`). iOS: `SiteMapPlacementRules.jobShown`.
 */
suspend fun RulebookEngine.siteMapJobShownEach(jobs: List<Pair<JsonObject, Boolean>>, includeCompleted: Boolean, dayKey: String, timeZone: String): List<Boolean>? {
    if (jobs.isEmpty()) return emptyList()
    return batchInTrips(
        jobs.map { (job, booked) ->
            RuleCall("siteMapJobShown", args(job, JsonObject(mapOf(
                "includeCompleted" to JsonPrimitive(includeCompleted),
                "dayKey" to JsonPrimitive(dayKey),
                "timeZone" to JsonPrimitive(timeZone),
                "bookedThatDay" to JsonPrimitive(booked),
            ))))
        },
    ).map { (it.valueOrNull() as? JsonPrimitive)?.booleanOrNull ?: return null }
}

/**
 * `siteMapUnplacedText(count, lookupFailedCount)`: "2 jobs could not be placed on the map.", null inside [Answered] when
 * every job is placed. iOS: `SiteMapPlacementRules.unplacedText`.
 */
suspend fun RulebookEngine.siteMapUnplacedText(count: Int, lookupFailedCount: Int): Answered<String>? =
    when (val value = call("siteMapUnplacedText", args(JsonPrimitive(count), JsonPrimitive(lookupFailedCount))).valueOrNull()) {
        is JsonNull -> Answered(null)
        else -> value.textOrNull()?.let { Answered(it) }
    }

/**
 * `parsePostcodesIoBulk(data)`: each postcode postcodes.io answered for, with its point or [PostcodeAnswer.NotFound].
 * iOS: `PostcodeLookupService`.
 */
suspend fun RulebookEngine.parsePostcodesIoBulk(data: JsonElement): Map<String, PostcodeAnswer>? =
    (call("parsePostcodesIoBulk", args(data)).valueOrNull() as? JsonObject)?.mapValues { (_, value) ->
        if (value is JsonNull) PostcodeAnswer.NotFound else PostcodeAnswer.Found(MapPoint.of(value) ?: return null)
    }

/** `POSTCODES_IO_BULK_URL`: where postcodes are looked up. iOS: `PostcodeLookupService`. */
suspend fun RulebookEngine.postcodesIoBulkUrl(): String? = constant("POSTCODES_IO_BULK_URL").valueOrNull().textOrNull()

/** `POSTCODES_IO_BULK_LIMIT`: the most postcodes in one request. iOS: `PostcodeLookupService`. */
suspend fun RulebookEngine.postcodesIoBulkLimit(): Int? =
    (constant("POSTCODES_IO_BULK_LIMIT").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 }

// MARK: - Day texts

/**
 * `taskDateText(dayKey)` for many day keys: "11 Dec 2026" (blank for a key that is not one). The rulebook's plain
 * day-key text; site audits and Health & Safety use it for their days. Null when any answer is missing.
 */
suspend fun RulebookEngine.dayKeyTextEach(dayKeys: List<String>): List<String>? {
    if (dayKeys.isEmpty()) return emptyList()
    return batchInTrips(dayKeys.map { RuleCall("taskDateText", args(JsonPrimitive(it))) }).map { it.valueOrNull().textOrNull() ?: return null }
}
