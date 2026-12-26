package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Who hides and who changes a job's saved site audit, and what a change writes (RULEBOOK §29, P701, P702 and P836; web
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

/**
 * One item with its photo, as the form holds it: `SiteAuditEditPhotoItem`. [imageUrl]: the photo's address, once it is
 * uploaded. [imageCapturedAt] and [createdAt] are given for a photo taken in this form only: the rule reads a photo it
 * is told nothing new about as the stored one.
 */
data class SiteAuditEditPhotoItem(val words: SiteAuditEditItem, val imageUrl: String?, val imageCapturedAt: JsonElement? = null, val createdAt: JsonElement? = null) {
    internal fun json() = JsonObject(
        words.json() + mapOf("imageURL" to JsonPrimitive(imageUrl), "imageCapturedAt" to (imageCapturedAt ?: JsonNull), "createdAt" to (createdAt ?: JsonNull)),
    )
}

/**
 * `siteAuditEditFields`' answer: the changed [fields], the day to write as `date` when that was changed, and the items this
 * person changed that somebody else took off meanwhile, for [siteAuditDroppedItemsText]. [error]: why nothing may be written:
 * together with what others took off meanwhile, the audit would be left without a photo (1.190.0).
 */
data class SiteAuditEditFields(val fields: JsonObject, val dateKey: String?, val droppedItemIds: List<String> = emptyList(), val error: String? = null)

/**
 * `siteAuditEditFields({ auditId, stored, opened, next, user, itemsOpened, itemsNow })`: only what this person changed since
 * they opened it, over the audit as it is [stored] now, for [siteAuditWriteFields]. With [itemsOpened] and [itemsNow] (every
 * item as the form opened, and as it stands now; P836) `items` is the whole list to store. iOS: `submitAudit` (Swift).
 */
suspend fun RulebookEngine.siteAuditEditFields(
    auditId: String,
    stored: JsonObject,
    opened: SiteAuditEdit,
    next: SiteAuditEdit,
    user: JsonObject,
    itemsOpened: List<SiteAuditEditPhotoItem>? = null,
    itemsNow: List<SiteAuditEditPhotoItem>? = null,
): SiteAuditEditFields? {
    val input = buildMap<String, JsonElement> {
        put("auditId", JsonPrimitive(auditId))
        put("stored", stored)
        put("opened", opened.json())
        put("next", next.json())
        put("user", user)
        itemsOpened?.let { items -> put("itemsOpened", JsonArray(items.map { it.json() })) }
        itemsNow?.let { items -> put("itemsNow", JsonArray(items.map { it.json() })) }
    }
    val answer = call("siteAuditEditFields", args(JsonObject(input))).valueOrNull() as? JsonObject ?: return null
    val day = answer["dateKey"] ?: return null
    return SiteAuditEditFields(
        fields = answer["fields"] as? JsonObject ?: return null,
        dateKey = if (day == JsonNull) null else day.asText() ?: return null,
        droppedItemIds = (answer["droppedItemIds"] as? JsonArray)?.map { it.asText() ?: return null }.orEmpty(),
        error = answer["error"]?.let { it.asText() ?: return null },
    )
}

/** `siteAuditDroppedItemsText(droppedItemIds)`: what the page says after the save; `.value` null when no change was lost. No iOS wrapper yet. */
suspend fun RulebookEngine.siteAuditDroppedItemsText(droppedItemIds: List<String>): Answered<String>? =
    when (val answer = call("siteAuditDroppedItemsText", args(JsonArray(droppedItemIds.map { JsonPrimitive(it) }))).valueOrNull()) {
        JsonNull -> Answered(null)
        else -> answer.asText()?.let { Answered(it) }
    }
