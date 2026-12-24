package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// A job's site audits: who may open them, which ones a person sees, their types and figures, and a new audit's fields
// (RULEBOOK §29, §37; web `lib/canonical/siteAuditLists.ts`, `siteAuditReport.ts`, `operationsDocuments.ts`). iOS calls
// `siteAuditWriteFields` (`FirebaseBackend.saveSiteAudit`); the others have no iOS wrapper yet, so each names the Swift that
// decides there. Photos' object names and the field limits are in `PersonalSiteAuditRules.kt`, the reader in
// `SiteRules.kt`. Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textValue(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.texts(): List<String>? = (this as? JsonArray)?.map { it.textValue() ?: return null }

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.number(): Long? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong()

/** How the phones read an audit whose stored type is not one of the four: General (`SiteAuditTypeReading`). */
private const val PHONE_TYPE_READING = "general"

/** `canOpenSiteAudit(user)`: may this person open and add site audits. iOS: `UserStore.canViewSiteAudit()` (Swift). */
suspend fun RulebookEngine.canOpenSiteAudit(user: JsonObject): Boolean? =
    (call("canOpenSiteAudit", args(user)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `SITE_AUDIT_TYPES`: Pre-Start, General, Variations, Snags, in the order every picker shows them. iOS: `SiteAuditType.allCases` (Swift). */
suspend fun RulebookEngine.siteAuditTypes(): List<String>? =
    constant("SITE_AUDIT_TYPES").valueOrNull().texts()?.takeIf { it.isNotEmpty() }

/** `siteAuditTypeChip(type, 'general')` for many stored types, in order: the chip each audit is under. iOS: `SiteAuditType` (Swift). */
suspend fun RulebookEngine.siteAuditTypeChips(types: List<String>): List<String>? {
    if (types.isEmpty()) return emptyList()
    return batchInTrips(types.map { RuleCall("siteAuditTypeChip", args(JsonPrimitive(it), JsonPrimitive(PHONE_TYPE_READING))) })
        .map { it.valueOrNull().textValue() ?: return null }
}

/** `siteAuditListStats`: the figures above a list of audits; [chips] is each type with how many. */
data class SiteAuditListStats(val auditCount: Int, val itemCount: Int, val photoCount: Int, val chips: List<Pair<String, Int>>)

/** `siteAuditListStats(audits, { typeReading: 'general' })`. iOS: `SiteAuditProjectListView` counts in Swift. */
suspend fun RulebookEngine.siteAuditListStats(audits: List<JsonObject>): SiteAuditListStats? {
    val options = JsonObject(mapOf("typeReading" to JsonPrimitive(PHONE_TYPE_READING)))
    val answer = call("siteAuditListStats", args(JsonArray(audits), options)).valueOrNull() as? JsonObject ?: return null
    return SiteAuditListStats(
        auditCount = answer["auditCount"].number()?.toInt() ?: return null,
        itemCount = answer["itemCount"].number()?.toInt() ?: return null,
        photoCount = answer["photoCount"].number()?.toInt() ?: return null,
        chips = answer["chips"].objects()?.map { chip ->
            (chip["type"].textValue() ?: return null) to (chip["count"].number()?.toInt() ?: return null)
        } ?: return null,
    )
}

/**
 * `siteAuditsVisibleToViewer(audits, { operativeMode, viewerIds })`: an operative sees the audits marked visible to
 * operatives and the ones they wrote under any id they go by; everyone else sees every audit. iOS: `siteAuditsForCurrentUser` (Swift).
 */
suspend fun RulebookEngine.siteAuditsVisibleToViewer(audits: List<JsonObject>, operativeMode: Boolean, viewerIds: List<String>): List<JsonObject>? {
    val viewer = JsonObject(mapOf("operativeMode" to JsonPrimitive(operativeMode), "viewerIds" to JsonArray(viewerIds.map(::JsonPrimitive))))
    return call("siteAuditsVisibleToViewer", args(JsonArray(audits), viewer)).valueOrNull().objects()
}

/** `siteAuditAuthoredJobIds(audits, viewerIds)`: the jobs of the audits the person wrote (an operative's extra jobs in the audit hub). */
suspend fun RulebookEngine.siteAuditAuthoredJobIds(audits: List<JsonObject>, viewerIds: List<String>): List<String>? =
    call("siteAuditAuthoredJobIds", args(JsonArray(audits), JsonArray(viewerIds.map(::JsonPrimitive)))).valueOrNull().texts()

/**
 * `siteAuditWriteFields(before, next)` → `{ set, remove }`: the fields of `siteAudits/{id}` to write. [before] is null for
 * a new audit. Timestamps are passed as token texts the writer swaps. iOS: `writeOperationsDocument(writeFields:
 * "siteAuditWriteFields")` (`FirebaseBackend.saveSiteAudit`).
 */
suspend fun RulebookEngine.siteAuditWriteFields(before: JsonObject?, next: JsonObject): JsonObject? =
    call("siteAuditWriteFields", args(before ?: JsonNull, next)).valueOrNull() as? JsonObject

/**
 * `siteAuditItemTakenMs(item)` for many items as `parseSiteAuditDocument` read them: the photo's taken moment, else the
 * item's created moment, null for neither. iOS: inside the report layout only. Null without an answer.
 */
suspend fun RulebookEngine.siteAuditItemTakenMsEach(items: List<JsonObject>): List<Long?>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("siteAuditItemTakenMs", args(it)) }).map { answer ->
        when (val value = answer.valueOrNull()) {
            JsonNull -> null
            else -> value.number() ?: return null
        }
    }
}

/** `siteAuditReferenceCode(audit)` for many audits: "SA-{job number}-{created seconds}", as the report prints it. iOS: inside the report layout only. */
suspend fun RulebookEngine.siteAuditReferenceCodes(audits: List<JsonObject>): List<String>? {
    if (audits.isEmpty()) return emptyList()
    return batchInTrips(audits.map { RuleCall("siteAuditReferenceCode", args(it)) }).map { it.valueOrNull().textValue() ?: return null }
}
