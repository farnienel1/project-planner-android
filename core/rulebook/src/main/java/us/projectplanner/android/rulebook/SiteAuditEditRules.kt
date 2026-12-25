package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Who hides and who changes a job's saved site audit, and what a change writes (RULEBOOK §29, P701 and P702; web
// `lib/canonical/siteAuditEdit.ts`). On the iPhone this is still Swift (`UserStore.canManageSiteAuditOperativeVisibility`,
// `canEditSiteAudit` in `SiteAuditView.swift`), so each names that. Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** One photo's words as the change is asked about: `SiteAuditEditItem`. */
data class SiteAuditEditItem(val id: String, val title: String, val location: String, val comments: String, val assignee: String, val annotations: String) {
    internal fun json() = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id), "title" to JsonPrimitive(title), "location" to JsonPrimitive(location),
            "comments" to JsonPrimitive(comments), "assignee" to JsonPrimitive(assignee), "annotations" to JsonPrimitive(annotations),
        ),
    )
}

/** A saved audit as its form holds it: `SiteAuditEdit`. [dateKey]: the day in the organisation's time zone. */
data class SiteAuditEdit(val type: String, val customTitle: String, val dateKey: String, val visibleToOperatives: Boolean, val items: List<SiteAuditEditItem>) {
    internal fun json() = JsonObject(
        mapOf(
            "type" to JsonPrimitive(type), "customTitle" to JsonPrimitive(customTitle), "dateKey" to JsonPrimitive(dateKey),
            "visibleToOperatives" to JsonPrimitive(visibleToOperatives), "items" to JsonArray(items.map { it.json() }),
        ),
    )
}

/** `canSetSiteAuditVisibility(user)`: is this person offered "Visible to operatives". iOS: `canManageSiteAuditOperativeVisibility` (Swift). */
suspend fun RulebookEngine.canSetSiteAuditVisibility(user: JsonObject?): Boolean? =
    call("canSetSiteAuditVisibility", args(user ?: JsonNull)).valueOrNull().asBool()

/** `siteAuditVisibilityToSave({ user, chosen, stored })`: what a save stores; [stored] is null for a new audit. iOS: in `submitAudit` (Swift). */
suspend fun RulebookEngine.siteAuditVisibilityToSave(user: JsonObject?, chosen: Boolean, stored: Boolean?): Boolean? = call(
    "siteAuditVisibilityToSave",
    args(JsonObject(mapOf("user" to (user ?: JsonNull), "chosen" to JsonPrimitive(chosen), "stored" to (stored?.let(::JsonPrimitive) ?: JsonNull)))),
).valueOrNull().asBool()

/**
 * `canEditSiteAudit(audit, { user, userId, earlierIds, organizationId, homeOrganizationId })` for the audits of [authors]
 * (each one's stored `createdByUserId`), in order. [earlierIds]: the ids the person had before; [homeOrganizationId]: the
 * company their account names. iOS: `canEditSiteAudit` (Swift).
 */
suspend fun RulebookEngine.canEditSiteAudits(
    authors: List<JsonElement?>,
    user: JsonObject,
    userId: String,
    earlierIds: JsonElement?,
    organizationId: JsonElement?,
    homeOrganizationId: JsonElement?,
): List<Boolean>? {
    if (authors.isEmpty()) return emptyList()
    val viewer = JsonObject(
        mapOf(
            "user" to user, "userId" to JsonPrimitive(userId), "earlierIds" to (earlierIds ?: JsonNull),
            "organizationId" to (organizationId ?: JsonNull), "homeOrganizationId" to (homeOrganizationId ?: JsonNull),
        ),
    )
    return batchInTrips(authors.map { RuleCall("canEditSiteAudit", args(JsonObject(mapOf("createdByUserId" to (it ?: JsonNull))), viewer)) })
        .map { it.valueOrNull().asBool() ?: return null }
}

/** `siteAuditEditError({ opened, next })`: why the change cannot be saved, in its words; `.value` null when it can. No iOS wrapper yet. */
suspend fun RulebookEngine.siteAuditEditError(opened: SiteAuditEdit, next: SiteAuditEdit): Answered<String>? =
    when (val answer = call("siteAuditEditError", args(JsonObject(mapOf("opened" to opened.json(), "next" to next.json())))).valueOrNull()) {
        JsonNull -> Answered(null)
        else -> answer.asText()?.let { Answered(it) }
    }

/** `siteAuditEditFields`' answer: the changed [fields], and the day to write as `date` when that was changed. */
data class SiteAuditEditFields(val fields: JsonObject, val dateKey: String?)

/**
 * `siteAuditEditFields({ auditId, stored, opened, next, user })`: only what this person changed since they opened it, over
 * the audit as it is [stored] now, for [siteAuditWriteFields]. No iOS wrapper yet.
 */
suspend fun RulebookEngine.siteAuditEditFields(auditId: String, stored: JsonObject, opened: SiteAuditEdit, next: SiteAuditEdit, user: JsonObject): SiteAuditEditFields? {
    val input = JsonObject(mapOf("auditId" to JsonPrimitive(auditId), "stored" to stored, "opened" to opened.json(), "next" to next.json(), "user" to user))
    val answer = call("siteAuditEditFields", args(input)).valueOrNull() as? JsonObject ?: return null
    val day = answer["dateKey"] ?: return null
    return SiteAuditEditFields(answer["fields"] as? JsonObject ?: return null, if (day == JsonNull) null else day.asText() ?: return null)
}

/** `mergeStoredRows(stored, next)`: each next row laid over its stored one, in [next]'s order. iOS: `CanonicalBusinessEngine.mergeStoredRows` (`siteAuditPayload`). */
suspend fun RulebookEngine.mergeStoredRows(stored: JsonArray, next: JsonArray): JsonArray? =
    call("mergeStoredRows", args(stored, next)).valueOrNull() as? JsonArray

/** `derivedRowId(auditId, 'items', index, [title, location])`: the id every reader gives a photo stored without one, at [index]. iOS: inside `parseSiteAuditDocument`. */
suspend fun RulebookEngine.siteAuditDerivedItemId(auditId: String, index: Int, title: String, location: String): String? =
    call("derivedRowId", args(JsonPrimitive(auditId), JsonPrimitive("items"), JsonPrimitive(index), args(JsonPrimitive(title), JsonPrimitive(location)))).valueOrNull().asText()
