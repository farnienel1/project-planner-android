package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Creating a personal site audit (RULEBOOK §26 "Personal site audits", §29 field limits, §24 object names; web
// `lib/canonical/personalSiteAudits.ts`, `siteAuditFields.ts`). iOS: the `CanonicalBusinessEngine` wrappers of the same
// names in `Rulebook+PayeClaims.swift` and `Rulebook+SiteAuditReport.swift`, called from `PersonalSiteAuditViews.swift`
// and `FirebaseBackend+PayeClaims.swift`. The read-only list wrappers are in `SiteRules.kt`; the PDF rows
// (`personalSiteAuditPdfRows`) in `PayeClaimRules.kt`. Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textValue(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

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
    is JsonObject -> Answered(this)
    else -> null
}

/** `PERSONAL_SITE_AUDIT_CREATE_LABEL`: "Create Personal Site Audit". iOS: `payeClaimText("PERSONAL_SITE_AUDIT_CREATE_LABEL")`. */
suspend fun RulebookEngine.personalSiteAuditCreateLabel(): String? =
    constant("PERSONAL_SITE_AUDIT_CREATE_LABEL").valueOrNull().textValue()

/**
 * `SITE_AUDIT_FIELD_LABELS`: each audit field's label ("Job number", "Job name", "Title (optional)", "Title",
 * "Location", "Comments", …), by field. iOS: `CanonicalBusinessEngine.siteAuditFieldLabel(_:)`.
 */
suspend fun RulebookEngine.siteAuditFieldLabels(): Map<String, String>? =
    (constant("SITE_AUDIT_FIELD_LABELS").valueOrNull() as? JsonObject)?.mapValues { it.value.textValue() ?: return null }

/** One field's live counter (`siteAuditFieldCounter`): "34 / 120", whether it is over, whether that blocks the save. */
data class SiteAuditFieldCounter(val label: String, val over: Boolean, val blocksSave: Boolean)

/**
 * `siteAuditFieldCounter(field, value)` for many (field, value) pairs, in order: the "34 / 120" under each field. [stored]:
 * the text a saved audit has in a field, which never blocks as long as it is left as it is. Null when any answer is missing. iOS: `CanonicalBusinessEngine.siteAuditFieldCounter(field:value:)`
 * (`PersonalSiteAuditFieldCounter`).
 */
suspend fun RulebookEngine.siteAuditFieldCounters(fields: List<Pair<String, String>>, stored: Map<String, String> = emptyMap()): List<SiteAuditFieldCounter>? {
    if (fields.isEmpty()) return emptyList()
    val calls = fields.map { (field, value) ->
        val was = stored[field]?.let { listOf(JsonObject(mapOf("stored" to JsonPrimitive(it)))) }.orEmpty()
        RuleCall("siteAuditFieldCounter", JsonArray(listOf<JsonElement>(JsonPrimitive(field), JsonPrimitive(value)) + was))
    }
    return batch(calls).map { answer ->
        val row = answer.valueOrNull() as? JsonObject ?: return null
        val label = row["label"].textValue() ?: return null
        SiteAuditFieldCounter(
            label = label,
            over = (row["over"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
            blocksSave = (row["blocksSave"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
        )
    }
}

/**
 * `siteAuditFieldLimitError(fields)`: the first field over its limit, worded ("Title can be up to 120 characters (130
 * now)."), `.value` null when every field fits. iOS: `CanonicalBusinessEngine.siteAuditFieldLimitError(_:)`.
 */
suspend fun RulebookEngine.siteAuditFieldLimitError(fields: Map<String, String>): Answered<String>? =
    call("siteAuditFieldLimitError", args(JsonObject(fields.mapValues { JsonPrimitive(it.value) }))).valueOrNull().optionalText()

/**
 * `personalSiteAuditValidationError(draft, { organizationId, ownerUserId })`: "Enter a job name.", "Add at least one
 * photo.", "Each photo needs a title before the audit can be saved.", a field limit or "Enter a valid audit date.";
 * `.value` null when the draft may be saved. Without [organizationId] / [ownerUserId] it checks the shape only (before
 * any upload, as iOS `submit`); with them it also checks each item's `imagePath` is the owner's audit photo. iOS:
 * `CanonicalBusinessEngine.personalSiteAuditValidationError(draft:organizationId:ownerUserId:)`.
 */
suspend fun RulebookEngine.personalSiteAuditValidationError(draft: JsonObject, organizationId: String?, ownerUserId: String?): Answered<String>? {
    val context = if (organizationId != null && ownerUserId != null) {
        JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "ownerUserId" to JsonPrimitive(ownerUserId)))
    } else {
        JsonNull
    }
    return call("personalSiteAuditValidationError", args(draft, context)).valueOrNull().optionalText()
}

/**
 * `personalSiteAuditWriteFields({ ownerUserId, draft, organizationId })`: the new `personalSiteAudits/{id}` document
 * (`ownerUserId, jobNumber, jobName, type, customTitle, date, authorName, items`), without `createdAt` (server time) and
 * the write metadata. A blank `type` is stored as "General". `.value` null when the rulebook refuses the draft. iOS:
 * `CanonicalBusinessEngine.personalSiteAuditWriteFields(ownerUserId:draft:organizationId:)` (`savePersonalSiteAudit`).
 */
suspend fun RulebookEngine.personalSiteAuditWriteFields(ownerUserId: String, draft: JsonObject, organizationId: String): Answered<JsonObject>? =
    call(
        "personalSiteAuditWriteFields",
        args(JsonObject(mapOf("ownerUserId" to JsonPrimitive(ownerUserId), "draft" to draft, "organizationId" to JsonPrimitive(organizationId)))),
    ).valueOrNull().optionalObject()

/**
 * `siteAuditPhotoObjectPath({ kind, organizationId, userId, auditId, createdAtMs, index, extension })`: the Storage
 * object of an audit's photo, fixed by the audit's created moment plus the photo's place ([index]). For [kind]
 * `personal`: `organizations/{org}/personalSiteAudits/{uid}/{auditId}/{uid}_{ms}.{ext}`. [createdAtMs] is a UTC moment
 * (ms). `.value` null when the rulebook gives none. iOS: `CanonicalBusinessEngine.siteAuditPhotoObjectPath(kind:…)`
 * (`uploadPersonalSiteAuditPhoto`).
 */
suspend fun RulebookEngine.siteAuditPhotoObjectPath(
    kind: String,
    organizationId: String,
    userId: String,
    auditId: String,
    createdAtMs: Long,
    index: Int,
    extension: String,
): Answered<String>? {
    val input = JsonObject(
        mapOf(
            "kind" to JsonPrimitive(kind), "organizationId" to JsonPrimitive(organizationId), "userId" to JsonPrimitive(userId),
            "auditId" to JsonPrimitive(auditId), "createdAtMs" to JsonPrimitive(createdAtMs), "index" to JsonPrimitive(index),
            "extension" to JsonPrimitive(extension),
        ),
    )
    return call("siteAuditPhotoObjectPath", args(input)).valueOrNull().optionalText()
}
