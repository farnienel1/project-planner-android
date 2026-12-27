package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// PAYE price work and expenses: adding, editing, evidence, review and the claim report (RULEBOOK §26; web
// `lib/canonical/payeClaims.ts`, `payeClaimReviews.ts`, `payeClaimReport.ts`, `claimEvidence.ts`). iOS: the
// `CanonicalBusinessEngine` wrappers of the same names in `Rulebook+PayeClaims.swift`. The read-only list wrappers
// (`canViewPayeClaims`, `payeClaimsInRange`, …) are in `PayRules.kt`. Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.textValue(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.boolValue(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.textList(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

/** A text answer that may be `null` (no message): outer null = no answer. */
private fun JsonElement?.optionalText(): Answered<String>? = when (this) {
    null -> null
    JsonNull -> Answered(null)
    else -> textValue()?.let { Answered(it) }
}

/** An object answer that may be `null` (refused): outer null = no answer. */
private fun JsonElement?.optionalObject(): Answered<JsonObject>? = when (this) {
    null -> null
    JsonNull -> Answered(null)
    else -> (this as? JsonObject)?.let { Answered(it) }
}

// MARK: - Who may write and review

/** `canWritePayeClaim(viewerId, { userId })`: only the person writes their own items. iOS: `canWritePayeClaim(viewerId:itemUserId:)`. */
suspend fun RulebookEngine.canWritePayeClaim(viewerId: String, itemUserId: String): Boolean? =
    call("canWritePayeClaim", args(JsonPrimitive(viewerId), options("userId" to JsonPrimitive(itemUserId)))).valueOrNull().boolValue()

/** `canEditPayeClaim(viewerId, item)` for every item, in trips of [READ_EACH_PER_TRIP]. iOS: `PayeClaimDetailSheet` (`canEditPayeClaim`). */
suspend fun RulebookEngine.canEditPayeClaims(viewerId: String, items: List<JsonObject>): List<Boolean>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("canEditPayeClaim", args(JsonPrimitive(viewerId), it)) })
        .map { (it as? RuleAnswer.Value)?.json.boolValue() ?: return null }
}

/** `canReviewPayeClaims(viewer, subject, roster)`: the person's active line managers and admins. iOS: `canReviewPayeClaims`. */
suspend fun RulebookEngine.canReviewPayeClaims(viewer: JsonObject, subject: JsonObject, roster: List<JsonObject>): Boolean? =
    call("canReviewPayeClaims", args(viewer, subject, JsonArray(roster))).valueOrNull().boolValue()

/**
 * `payeClaimReviewWrites({ items, decisions, reviews, subjectUserId, personIds, reviewerId })`: `{ writes: [{ docId,
 * fields }], outcomes, approved, rejected, message }`, the plan Approve saves. iOS: `payeClaimReviewWrites`.
 */
suspend fun RulebookEngine.payeClaimReviewWrites(
    items: List<JsonObject>,
    decisions: Map<String, String>,
    reviews: List<JsonObject>,
    subjectUserId: String,
    personIds: List<String>,
    reviewerId: String,
): JsonObject? = call(
    "payeClaimReviewWrites",
    args(
        options(
            "items" to JsonArray(items),
            "decisions" to JsonObject(decisions.mapValues { JsonPrimitive(it.value) }),
            "reviews" to JsonArray(reviews),
            "subjectUserId" to JsonPrimitive(subjectUserId),
            "personIds" to JsonArray(personIds.map(::JsonPrimitive)),
            "reviewerId" to JsonPrimitive(reviewerId),
        ),
    ),
).valueOrNull() as? JsonObject

/** `payeClaimReviewOutcomeLabel(outcome)`, e.g. "Not theirs — left out."; `.value` null for none. iOS: `payeClaimReviewOutcomeLabel`. */
suspend fun RulebookEngine.payeClaimReviewOutcomeLabel(outcome: String?): Answered<String>? =
    call("payeClaimReviewOutcomeLabel", args(str(outcome)), memo = true).valueOrNull().optionalText()

/**
 * `payeClaimsLaterText(items, { start, end })` (1.201.0, RULEBOOK §26): the line under a range's list about price work that ends
 * after it and so counts in a later payrun. [items]: every item of the person, not only the range's. `.value` null: no line.
 */
suspend fun RulebookEngine.payeClaimsLaterText(items: List<JsonObject>, start: String, end: String): Answered<String>? =
    call("payeClaimsLaterText", args(JsonArray(items), options("start" to JsonPrimitive(start), "end" to JsonPrimitive(end)))).valueOrNull().optionalText()

// MARK: - The form

/**
 * `priceWorkApproverCandidates(person, roster, { organizationId })`: `[{ id, name, level }]`, the admins and managers
 * who may approve price work. iOS: `priceWorkApproverCandidates(person:roster:organizationId:)`.
 */
suspend fun RulebookEngine.priceWorkApproverCandidates(person: JsonObject, roster: List<JsonObject>, organizationId: String): List<JsonObject>? =
    call("priceWorkApproverCandidates", args(person, JsonArray(roster), options("organizationId" to JsonPrimitive(organizationId))))
        .valueOrNull().objects()

/** `priceWorkValidationError(draft, { person, roster, organizationId })`; `.value` null when valid. iOS: `priceWorkValidationError`. */
suspend fun RulebookEngine.priceWorkValidationError(draft: JsonObject, person: JsonObject, roster: List<JsonObject>, organizationId: String): Answered<String>? =
    call(
        "priceWorkValidationError",
        args(draft, options("person" to person, "roster" to JsonArray(roster), "organizationId" to JsonPrimitive(organizationId))),
    ).valueOrNull().optionalText()

/**
 * `expenseValidationError(draft, context)`; `.value` null when valid. [organizationId] / [userId] null is the shape
 * check before upload (iOS passes nil there too). iOS: `expenseValidationError(draft:organizationId:userId:)`.
 */
suspend fun RulebookEngine.expenseValidationError(draft: JsonObject, organizationId: String?, userId: String?): Answered<String>? {
    val context = if (organizationId == null || userId == null) JsonNull
    else options("organizationId" to JsonPrimitive(organizationId), "userId" to JsonPrimitive(userId))
    return call("expenseValidationError", args(draft, context)).valueOrNull().optionalText()
}

/** `priceWorkWriteFields({ userId, draft, person, roster, currency, organizationId })`; `.value` null when refused. iOS: `priceWorkWriteFields`. */
suspend fun RulebookEngine.priceWorkWriteFields(
    userId: String,
    draft: JsonObject,
    person: JsonObject,
    roster: List<JsonObject>,
    currency: String,
    organizationId: String,
): Answered<JsonObject>? = call(
    "priceWorkWriteFields",
    args(
        options(
            "userId" to JsonPrimitive(userId), "draft" to draft, "person" to person, "roster" to JsonArray(roster),
            "currency" to JsonPrimitive(currency), "organizationId" to JsonPrimitive(organizationId),
        ),
    ),
).valueOrNull().optionalObject()

/** `expenseWriteFields({ userId, draft, currency, organizationId })`; `.value` null when refused. iOS: `expenseWriteFields`. */
suspend fun RulebookEngine.expenseWriteFields(userId: String, draft: JsonObject, currency: String, organizationId: String): Answered<JsonObject>? =
    call(
        "expenseWriteFields",
        args(
            options(
                "userId" to JsonPrimitive(userId), "draft" to draft,
                "currency" to JsonPrimitive(currency), "organizationId" to JsonPrimitive(organizationId),
            ),
        ),
    ).valueOrNull().optionalObject()

/**
 * `priceWorkUpdateWriteFields({ item, userId, draft, person, roster, organizationId })`: `{ set, remove }`, only the
 * changed fields; `.value` null when refused. iOS: `FirebaseBackend.updatePayeClaim` (`priceWorkUpdateWriteFields`).
 */
suspend fun RulebookEngine.priceWorkUpdateWriteFields(
    item: JsonObject,
    userId: String,
    draft: JsonObject,
    person: JsonObject,
    roster: List<JsonObject>,
    organizationId: String,
): Answered<JsonObject>? = call(
    "priceWorkUpdateWriteFields",
    args(
        options(
            "item" to item, "userId" to JsonPrimitive(userId), "draft" to draft, "person" to person,
            "roster" to JsonArray(roster), "organizationId" to JsonPrimitive(organizationId),
        ),
    ),
).valueOrNull().optionalObject()

/** `expenseUpdateWriteFields({ item, userId, draft, organizationId })`: `{ set, remove }`; `.value` null when refused. iOS: `updatePayeClaim`. */
suspend fun RulebookEngine.expenseUpdateWriteFields(item: JsonObject, userId: String, draft: JsonObject, organizationId: String): Answered<JsonObject>? =
    call(
        "expenseUpdateWriteFields",
        args(options("item" to item, "userId" to JsonPrimitive(userId), "draft" to draft, "organizationId" to JsonPrimitive(organizationId))),
    ).valueOrNull().optionalObject()

/** `payeClaimEditDraft(item)`: the form's starting values for an edit. iOS: `AddPayeClaimSheet` (`payeClaimEditDraft`). */
suspend fun RulebookEngine.payeClaimEditDraft(item: JsonObject): JsonObject? =
    call("payeClaimEditDraft", args(item)).valueOrNull() as? JsonObject

/** `priceWorkJobNumberText(value)`: the job number, or "—" for an entry stored before. iOS: `priceWorkJobNumberText`. */
suspend fun RulebookEngine.priceWorkJobNumberText(value: String?): String? =
    call("priceWorkJobNumberText", args(str(value)), memo = true).valueOrNull().textValue()

/** `PRICE_WORK_JOB_NUMBER_MAX`: how long a price work job number may be (60). iOS: `priceWorkJobNumberMax`. */
suspend fun RulebookEngine.priceWorkJobNumberMax(): Int? = (constant("PRICE_WORK_JOB_NUMBER_MAX").valueOrNull() as? JsonPrimitive)?.intOrNull

// MARK: - Evidence

/** `PAYE_CLAIM_EVIDENCE_MAX`: how many files one item may carry (20). iOS: `payeClaimEvidenceMax`. */
suspend fun RulebookEngine.payeClaimEvidenceMax(): Int? = (constant("PAYE_CLAIM_EVIDENCE_MAX").valueOrNull() as? JsonPrimitive)?.intOrNull

/**
 * `payeClaimEvidencePath({ organizationId, userId, unixMs, extension })`: the Storage object of a new evidence file in
 * the person's claim folder. `.value` null when the rulebook gives none. iOS: `payeClaimEvidencePath`.
 */
suspend fun RulebookEngine.payeClaimEvidencePath(organizationId: String, userId: String, unixMs: Long, extension: String): Answered<String>? =
    call(
        "payeClaimEvidencePath",
        args(
            options(
                "organizationId" to JsonPrimitive(organizationId), "userId" to JsonPrimitive(userId),
                "unixMs" to JsonPrimitive(unixMs), "extension" to JsonPrimitive(extension),
            ),
        ),
    ).valueOrNull().optionalText()

/** `payeClaimEvidenceWriteFields(entry)`: the stored shape of one evidence entry. iOS: `PayeClaimEvidence.json` via the write builders. */
suspend fun RulebookEngine.payeClaimEvidenceWriteFields(entry: JsonObject): JsonObject? =
    call("payeClaimEvidenceWriteFields", args(entry)).valueOrNull() as? JsonObject

/** `claimEvidenceRemoved(before, after)`: the entries an edit dropped. iOS: `FirebaseBackend.updatePayeClaim`. */
suspend fun RulebookEngine.claimEvidenceRemoved(before: List<JsonObject>, after: List<JsonObject>): List<JsonObject>? =
    call("claimEvidenceRemoved", args(JsonArray(before), JsonArray(after))).valueOrNull().objects()

/**
 * `payeClaimEvidenceToDelete(evidence, { organizationId, viewerUserId, nowMs })`: the paths of the viewer's own files
 * Storage still lets them delete. iOS: `payeClaimEvidenceToDelete` (`discardPayeClaimEvidence`).
 */
suspend fun RulebookEngine.payeClaimEvidenceToDelete(evidence: List<JsonObject>, organizationId: String, viewerUserId: String, nowMs: Long): List<String>? =
    call(
        "payeClaimEvidenceToDelete",
        args(
            JsonArray(evidence),
            options("organizationId" to JsonPrimitive(organizationId), "viewerUserId" to JsonPrimitive(viewerUserId), "nowMs" to JsonPrimitive(nowMs)),
        ),
    ).valueOrNull().textList()

/** `claimEvidenceCountText(count)`: "2 evidence files" (empty for none). iOS: `claimEvidenceCountText`. */
suspend fun RulebookEngine.claimEvidenceCountText(count: Int): String? =
    call("claimEvidenceCountText", args(JsonPrimitive(count)), memo = true).valueOrNull().textValue()

/**
 * `claimEvidenceHeadingText({ kind })` for `priceWork` or `expense`: "Evidence (at least one)" for an expense, else
 * "Evidence (optional)" (P92). iOS: `ClaimEvidenceEditor`'s card title.
 */
suspend fun RulebookEngine.claimEvidenceHeadingText(kind: String): String? =
    call("claimEvidenceHeadingText", args(options("kind" to JsonPrimitive(kind))), memo = true).valueOrNull().textValue()

/**
 * `claimEvidencePhotoStampText(atMs, timeZone)` for many instants: "21 Dec 2026, 14:05" in the organisation's zone. iOS:
 * `CanonicalBusinessEngine.claimEvidencePhotoStampText(at:)`. Null without an answer for any of them. The sync list uses
 * it too, for when a change was queued (known issue #470).
 */
suspend fun RulebookEngine.claimEvidencePhotoStampTextEach(atMs: List<Long>, timeZone: String): List<String>? {
    if (atMs.isEmpty()) return emptyList()
    return batchInTrips(atMs.map { RuleCall("claimEvidencePhotoStampText", args(JsonPrimitive(it), JsonPrimitive(timeZone))) })
        .map { it.valueOrNull().textValue()?.takeIf(String::isNotBlank) ?: return null }
}

/** `personalSiteAuditEvidence(audit, path)`: the evidence entry of an audit's frozen copy. iOS: `personalSiteAuditEvidence`. */
suspend fun RulebookEngine.personalSiteAuditEvidence(audit: JsonObject, path: String): Answered<JsonObject>? =
    call("personalSiteAuditEvidence", args(audit, JsonPrimitive(path))).valueOrNull().optionalObject()

/** `personalSiteAuditPdfRows(audit, { timeZone })`: `{ title, lines, items: [{ heading, lines, imagePath }] }`. iOS: `personalSiteAuditPdfRows`. */
suspend fun RulebookEngine.personalSiteAuditPdfRows(audit: JsonObject, timeZone: String): JsonObject? =
    call("personalSiteAuditPdfRows", args(audit, options("timeZone" to JsonPrimitive(timeZone)))).valueOrNull() as? JsonObject

// MARK: - The claim report

/** `payeClaimReportReady(items)`: Generate report may be pressed. iOS: `payeClaimReportReady(itemCount:)`. */
suspend fun RulebookEngine.payeClaimReportReady(items: List<JsonObject>): Boolean? =
    call("payeClaimReportReady", args(JsonArray(items))).valueOrNull().boolValue()

/**
 * `payeClaimReportSnapshot({ kind, userId, userName, companyName, currency, rangeStart, rangeEnd, items, generatedBy })`:
 * the report document to save (without `generatedAt`, which is server time). iOS: `payeClaimReportSnapshot`.
 */
suspend fun RulebookEngine.payeClaimReportSnapshot(input: JsonObject): JsonObject? =
    call("payeClaimReportSnapshot", args(input)).valueOrNull() as? JsonObject

// `parsePayeClaimReports` (the saved reports' reader) is in PayrunSnapshotRules.kt (wave 5 slice 1).

/** `payeClaimReportsOfKind(reports, kind)`: one kind's saved reports, newest first. iOS: `payeClaimReportsOfKind`. */
suspend fun RulebookEngine.payeClaimReportsOfKind(reports: List<JsonObject>, kind: String): List<JsonObject>? =
    call("payeClaimReportsOfKind", args(JsonArray(reports), JsonPrimitive(kind))).valueOrNull().objects()

/** `payeClaimReportRows(report, { timeZone, generatedByName })`: the PDF's words and rows. iOS: `payeClaimReportRows`. */
suspend fun RulebookEngine.payeClaimReportRows(report: JsonObject, timeZone: String, generatedByName: String?): JsonObject? =
    call("payeClaimReportRows", args(report, options("timeZone" to JsonPrimitive(timeZone), "generatedByName" to str(generatedByName))))
        .valueOrNull() as? JsonObject

/** `payeClaimEvidencePages(report)`: one page per evidence file, with `drawAs`. iOS: `payeClaimEvidencePages`. */
suspend fun RulebookEngine.payeClaimEvidencePages(report: JsonObject): List<JsonObject>? =
    call("payeClaimEvidencePages", args(report)).valueOrNull().objects()

/** The captions of a claim report PDF (`PAYE_CLAIM_REPORT_CAPTIONS`), printed in capitals. */
data class PayeClaimReportCaptions(
    val company: String, val name: String, val generated: String, val period: String, val items: String, val evidence: String,
    val date: String, val jobNumber: String, val amount: String, val approvedBy: String,
    /** On the evidence pages after a timesheet, in place of [approvedBy]. */
    val agreedWith: String,
)

/** `PAYE_CLAIM_REPORT_CAPTIONS` (P94); null when a caption is missing. iOS writes them in `PayeClaimReportPDF.drawSummary`. */
suspend fun RulebookEngine.payeClaimReportCaptions(): PayeClaimReportCaptions? {
    val all = constant("PAYE_CLAIM_REPORT_CAPTIONS").valueOrNull() as? JsonObject ?: return null
    fun caption(key: String) = all[key].textValue()
    return PayeClaimReportCaptions(
        company = caption("company") ?: return null, name = caption("name") ?: return null,
        generated = caption("generated") ?: return null, period = caption("period") ?: return null,
        items = caption("items") ?: return null, evidence = caption("evidence") ?: return null,
        date = caption("date") ?: return null, jobNumber = caption("jobNumber") ?: return null,
        amount = caption("amount") ?: return null, approvedBy = caption("approvedBy") ?: return null,
        agreedWith = caption("agreedWith") ?: return null,
    )
}

/** `payeClaimEvidencePagesText(pages)`: "The file's 3 pages follow." (P94). iOS: `PayeClaimReportPDF.drawEvidencePage`. */
suspend fun RulebookEngine.payeClaimEvidencePagesText(pages: Int): String? =
    call("payeClaimEvidencePagesText", args(JsonPrimitive(pages)), memo = true).valueOrNull().textValue()

/**
 * `payeClaimReportNotice({ pdfMade, notDrawn, delivery: 'shared' })`: what a phone says once the report is made (P94), or
 * that it was saved without its PDF. [notDrawn]: the pieces of evidence the PDF only lists. iOS: `PayeClaimReportPDF.notice`.
 */
suspend fun RulebookEngine.payeClaimReportNotice(pdfMade: Boolean, notDrawn: Int): String? =
    call(
        "payeClaimReportNotice",
        args(options("pdfMade" to JsonPrimitive(pdfMade), "notDrawn" to JsonPrimitive(notDrawn), "delivery" to JsonPrimitive("shared"))),
    ).valueOrNull().textValue()

/**
 * `timesheetClaimRows(sheets, kind, { start, end })`: a self-employed person's price work or expenses from their timesheets,
 * read only, oldest first. [sheets]: `{ id, entries }` with `parseTimesheetEntries`' answer for each stored sheet; the
 * function lists each pay run once, from its latest version (`timesheetClaimLatestSheets`). iOS: `timesheetClaimRows`.
 */
suspend fun RulebookEngine.timesheetClaimRows(sheets: List<JsonObject>, kind: String, start: String, end: String): List<JsonObject>? =
    call(
        "timesheetClaimRows",
        args(JsonArray(sheets), JsonPrimitive(kind), options("start" to JsonPrimitive(start), "end" to JsonPrimitive(end))),
    ).valueOrNull().objects()

/**
 * `reportGeneratedText({ generatedAtMs, timeZone, generatedBy, userId, userName, generatedByName })`: `{ generated }`,
 * "6 Nov 2026, 14:05 by Sam Smith" in the organisation zone. iOS: `reportGeneratedText` (`PayeClaimPeople.generatedText`).
 */
suspend fun RulebookEngine.reportGeneratedText(
    generatedAtMs: Long,
    timeZone: String,
    generatedBy: String?,
    userId: String?,
    userName: String?,
    generatedByName: String?,
): String? = (
    call(
        "reportGeneratedText",
        args(
            options(
                "generatedAtMs" to JsonPrimitive(generatedAtMs), "timeZone" to JsonPrimitive(timeZone),
                "generatedBy" to str(generatedBy), "userId" to str(userId), "userName" to str(userName),
                "generatedByName" to str(generatedByName),
            ),
        ),
    ).valueOrNull() as? JsonObject
    )?.get("generated").textValue()
