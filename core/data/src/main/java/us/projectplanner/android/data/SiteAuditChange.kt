package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditEdit
import us.projectplanner.android.rulebook.SiteAuditEditItem
import us.projectplanner.android.rulebook.mergeStoredRows
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.siteAuditDerivedItemId
import us.projectplanner.android.rulebook.siteAuditEditFields
import us.projectplanner.android.rulebook.siteAuditWriteFields
import us.projectplanner.android.rulebook.text

/** The form as the change rules take it (`SiteAuditEdit`). */
internal fun SiteAuditDraft.edit() = SiteAuditEdit(
    type, customTitle, date, visibleToOperatives,
    items.map { SiteAuditEditItem(it.id, it.title, it.location, it.comments, it.assignee, it.annotations) },
)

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
 * What saving [next] writes over the audit as it is [stored] now; [opened]: as the form opened it. Null without an answer.
 *
 * The details and each item's words are `siteAuditEditFields`: only what this person changed, so a colleague's change to
 * anything else stays, and an item deleted meanwhile does not come back. That rule takes no added, deleted or newly
 * photographed item, so those are laid on the stored rows first, by `mergeStoredRows` as iOS's `siteAuditPayload` does: an
 * added one last, a new photo's link and time on its own row, and a deleted one left out. A row somebody else added stays.
 */
internal suspend fun RulebookEngine.siteAuditChange(session: Session, stored: JsonObject, opened: SiteAuditDraft, next: SiteAuditDraft): RulebookWrite? {
    val held = stored.siteRows("items")
    // A row stored without an id goes by the one every reader gives it.
    val heldIds = held.mapIndexed { index, row ->
        row.text("id")?.trim()?.ifEmpty { null } ?: siteAuditDerivedItemId(opened.id, index, row.text("title").orEmpty().trim(), row.text("location").orEmpty().trim()) ?: return null
    }
    val asked = heldIds + opened.items.map { it.id } + next.items.map { it.id }
    val key = asked.zip(normalizeDocumentIds(asked) ?: return null).toMap()
    val heldKeys = heldIds.map { key[it] }
    val before = opened.items.map { key[it.id] }.toSet()
    val now = next.items.map { key[it.id] }.toSet()

    val photos = next.items.filter { it.photo.isNotEmpty() }.associateBy { key[it.id] }
    val rows = held.mapIndexed { index, row ->
        photos[heldKeys[index]]?.let { JsonObject(row + mapOf("imageURL" to JsonPrimitive(it.imageUrl.orEmpty()), "imageCapturedAt" to instant(it.takenAtMs))) } ?: row
    } + next.items.filter { key[it.id] !in before && key[it.id] !in heldKeys }.map { siteAuditItemRow(it, it.imageUrl.orEmpty(), ::instant) }
    val gone = heldKeys.filter { it in before && it !in now }

    val laid = if (rows == held) JsonArray(held) else mergeStoredRows(JsonArray(held), JsonArray(rows)) ?: return null
    val words = siteAuditEditFields(opened.id, JsonObject(stored + ("items" to laid)), opened.edit(), next.edit(), session.userDocument) ?: return null
    val fields = words.fields.toMutableMap()
    // Without a changed word the rule answers no items.
    if ("items" !in fields && (rows != held || gone.isNotEmpty())) fields["items"] = JsonArray(laid.filterIndexed { index, _ -> heldKeys.getOrNull(index) !in gone })
    words.dateKey?.let { fields["date"] = instant(organizationDayStartMs(it, session.timeZone) ?: return null) }
    return RulebookWrite.fromAnswer(siteAuditWriteFields(stored, JsonObject(fields)))
}
