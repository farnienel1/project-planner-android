package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The organisation's insurance & accreditations, read only (RULEBOOK §31, web `lib/canonical/orgCompliance.ts`). iOS:
// `Rulebook+OrgCompliance.swift` (`CanonicalBusinessEngine.orgCompliance…`). Who may open it, the sections, every
// entry's status, the order, the counts and the texts are the rulebook's; Kotlin only passes inputs and returns answers.
// A null return means the engine had no answer: the screen says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

/**
 * `canManageOrganizationCompliance(user)`: admins and super admins only. [subject] is the users document with
 * `organizationSuperAdmin` added ([withOrganizationSuperAdmin]), as iOS passes `AppUser.permissionSubject`.
 * iOS: `CanonicalBusinessEngine.canManageOrganizationCompliance`.
 */
suspend fun RulebookEngine.canManageOrganizationCompliance(subject: JsonObject): Boolean? =
    (answer("canManageOrganizationCompliance", subject) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `orgComplianceDocumentPath(organizationId)`: `organizations/{id}/orgCompliance/documents`, or null for a bad id. iOS: `FirebaseBackend.orgComplianceRef`. */
suspend fun RulebookEngine.orgComplianceDocumentPath(organizationId: String): Answered<String>? =
    when (val v = answer("orgComplianceDocumentPath", JsonPrimitive(organizationId))) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }

/**
 * `parseOrgComplianceDocuments(data, { organizationId })`: `{ insurance, trade, quality }` lists of entries (a stored
 * entry whose file is not this organisation's is dropped). [data] null reads as no documents.
 * iOS: `CanonicalBusinessEngine.parseOrgComplianceDocuments`.
 */
suspend fun RulebookEngine.parseOrgComplianceDocuments(data: JsonObject?, organizationId: String): JsonObject? =
    answer(
        "parseOrgComplianceDocuments",
        data ?: JsonNull,
        JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId))),
    ) as? JsonObject

/** `orgComplianceTodayKey(nowMs, timeZone)`: the organisation's day. iOS: `CanonicalBusinessEngine.orgComplianceTodayKey`. */
suspend fun RulebookEngine.orgComplianceTodayKey(nowMs: Long, timeZone: String): String? =
    answer("orgComplianceTodayKey", JsonPrimitive(nowMs), JsonPrimitive(timeZone)).asText()

/**
 * `orgComplianceExpiryStatus(expiresOn, todayKey)` for many entries in one trip: `{ status, tone, daysToExpiry, label }`
 * each (`valid`, `expiring_soon`, `expired`, `no_expiry`; tone `green`, `amber`, `red`, `grey`).
 * iOS: `CanonicalBusinessEngine.orgComplianceExpiryStatus`.
 */
suspend fun RulebookEngine.orgComplianceExpiryStatuses(expiries: List<String?>, todayKey: String): List<JsonObject>? {
    if (expiries.isEmpty()) return emptyList()
    return batch(expiries.map { RuleCall("orgComplianceExpiryStatus", args(it?.let(::JsonPrimitive) ?: JsonNull, JsonPrimitive(todayKey))) })
        .map { it.valueOrNull() as? JsonObject ?: return null }
}

/** `orgComplianceSortedEntries(entries, todayKey)`: expired, expiring soon, valid, no expiry; then date; then name. iOS: same name. */
suspend fun RulebookEngine.orgComplianceSortedEntries(entries: List<JsonObject>, todayKey: String): List<JsonObject>? =
    answer("orgComplianceSortedEntries", JsonArray(entries), JsonPrimitive(todayKey)).objects()

/** `orgComplianceCounts(documents, todayKey)`: `{ total, expiringSoon, expired, attention }`. iOS: `CanonicalBusinessEngine.orgComplianceCounts`. */
suspend fun RulebookEngine.orgComplianceCounts(documents: JsonObject, todayKey: String): JsonObject? =
    answer("orgComplianceCounts", documents, JsonPrimitive(todayKey)) as? JsonObject

/** `orgComplianceHubSubtitle(counts)`: "4 documents · 2 need attention". iOS: `CanonicalBusinessEngine.orgComplianceHubSubtitle`. */
suspend fun RulebookEngine.orgComplianceHubSubtitle(counts: JsonObject?): String? =
    answer("orgComplianceHubSubtitle", counts ?: JsonNull).asText()

/**
 * `orgComplianceCoverText(amount, currency)` for many amounts in one trip ("£10,000,000"). iOS:
 * `CanonicalBusinessEngine.orgComplianceCoverText` (only asked when the entry has a cover amount).
 */
suspend fun RulebookEngine.orgComplianceCoverTexts(amounts: List<JsonElement>, currencyCode: String): List<String>? {
    if (amounts.isEmpty()) return emptyList()
    return batch(amounts.map { RuleCall("orgComplianceCoverText", args(it, JsonPrimitive(currencyCode))) })
        .map { it.valueOrNull().asText() ?: return null }
}

/**
 * The page's fixed texts in one trip: `ORG_COMPLIANCE_SECTIONS`, `ORG_COMPLIANCE_PAGE_TITLE`,
 * `ORG_COMPLIANCE_PAGE_SUBTITLE`, `ORG_COMPLIANCE_HUB_GROUP`, `ORG_COMPLIANCE_LABELS` and `ORG_COMPLIANCE_MESSAGES`.
 * iOS: `CanonicalBusinessEngine.orgComplianceSections`, `orgCompliancePageTitle`, `orgCompliancePageSubtitle`,
 * `orgComplianceHubGroup`, `orgComplianceLabel(_:fallback:)`. Null when any is missing (no fallback wording here).
 */
suspend fun RulebookEngine.orgComplianceTexts(): OrgComplianceTexts? {
    val names = listOf(
        "ORG_COMPLIANCE_SECTIONS", "ORG_COMPLIANCE_PAGE_TITLE", "ORG_COMPLIANCE_PAGE_SUBTITLE",
        "ORG_COMPLIANCE_HUB_GROUP", "ORG_COMPLIANCE_LABELS", "ORG_COMPLIANCE_MESSAGES",
    )
    val values = batch(names.map { RuleCall(it, JsonArray(emptyList()), constant = true) }).map { it.valueOrNull() ?: return null }
    return OrgComplianceTexts(
        sections = values[0].objects() ?: return null,
        pageTitle = values[1].asText() ?: return null,
        pageSubtitle = values[2].asText() ?: return null,
        hubGroup = values[3].asText() ?: return null,
        labels = values[4] as? JsonObject ?: return null,
        messages = values[5] as? JsonObject ?: return null,
    )
}

/** The rulebook's fixed insurance & accreditations texts ([orgComplianceTexts]). */
data class OrgComplianceTexts(
    /** `ORG_COMPLIANCE_SECTIONS`: `{ key, title, helper, issuerLabel, referenceLabel, coverLabel, emptyTitle, emptyBody, documentTypes }`. */
    val sections: List<JsonObject>,
    val pageTitle: String,
    val pageSubtitle: String,
    val hubGroup: String,
    /** `ORG_COMPLIANCE_LABELS` (`view`, `upload`, …). */
    val labels: JsonObject,
    /** `ORG_COMPLIANCE_MESSAGES` (`noAccess`, …). */
    val messages: JsonObject,
) {
    fun label(key: String): String? = labels[key].asText()

    fun message(key: String): String? = messages[key].asText()
}
