package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditEdit
import us.projectplanner.android.rulebook.SiteAuditEditItem
import us.projectplanner.android.rulebook.SiteAuditEditPhotoItem
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.siteAuditDroppedItemsText
import us.projectplanner.android.rulebook.siteAuditEditFields
import us.projectplanner.android.rulebook.siteAuditWriteFields

/** The form as the change rules take it (`SiteAuditEdit`). */
internal fun SiteAuditDraft.edit() = SiteAuditEdit(
    type, customTitle, date, visibleToOperatives,
    items.map { it.words() },
)

private fun SiteAuditDraftItem.words() = SiteAuditEditItem(id, title, location, comments, assignee, annotations)

/** With its photo's link, and its time when it was taken in this form (it has a file of its own on the phone). */
private fun SiteAuditDraftItem.withPhoto(): SiteAuditEditPhotoItem {
    val taken = if (photo.isEmpty()) null else instant(takenAtMs)
    return SiteAuditEditPhotoItem(words(), imageUrl, imageCapturedAt = taken, createdAt = taken)
}

/** One item's stored row, with its photo's [link] and each moment in it as [at] puts it. */
internal fun siteAuditItemRow(item: SiteAuditDraftItem, link: String, at: (Long) -> JsonElement) = JsonObject(
    mapOf(
        "id" to JsonPrimitive(item.id),
        "title" to JsonPrimitive(item.title),
        "location" to JsonPrimitive(item.location),
        "assignee" to JsonPrimitive(item.assignee),
        "comments" to JsonPrimitive(item.comments),
        "annotations" to JsonPrimitive(item.annotations),
        "imageURL" to JsonPrimitive(link),
        "imageCapturedAt" to at(item.takenAtMs),
        "createdAt" to at(item.takenAtMs),
    ),
)

/**
 * What saving a change writes, and [dropped]: the rulebook's words when somebody else took off an item this person changed.
 * [refused]: the rulebook's words when nothing may be written, since the audit would be left without a photo.
 */
internal class SiteAuditChange(val write: RulebookWrite, val dropped: String?, val refused: String? = null)

/**
 * What saving [next] writes over the audit as it is [stored] now; [opened]: as the form opened it, each new photo of [next]
 * with its link. All of it is `siteAuditEditFields`: only what this person changed, so a colleague's change to anything else
 * stays, and an item deleted meanwhile does not come back. Null without an answer.
 */
internal suspend fun RulebookEngine.siteAuditChange(session: Session, stored: JsonObject, opened: SiteAuditDraft, next: SiteAuditDraft): SiteAuditChange? {
    val change = siteAuditEditFields(
        opened.id, stored, opened.edit(), next.edit(), session.userDocument, opened.items.map { it.withPhoto() }, next.items.map { it.withPhoto() },
    ) ?: return null
    change.error?.let { return SiteAuditChange(RulebookWrite(JsonObject(emptyMap())), dropped = null, refused = it) }
    val fields = change.fields.toMutableMap()
    change.dateKey?.let { fields["date"] = instant(organizationDayStartMs(it, session.timeZone) ?: return null) }
    val dropped = siteAuditDroppedItemsText(change.droppedItemIds) ?: return null
    return SiteAuditChange(RulebookWrite.fromAnswer(siteAuditWriteFields(stored, JsonObject(fields))) ?: return null, dropped.value)
}
