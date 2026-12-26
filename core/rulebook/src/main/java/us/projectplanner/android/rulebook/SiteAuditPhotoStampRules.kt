package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * RULEBOOK 1.181.0 §29 (P700) `siteAuditPhotoStampText(takenAtMs, timeZone)`: the date printed on a photo of a site audit
 * and said beside it ("Taken 21 Dec 2026, 14:05"), the moment's day and clock in the organisation's [timeZone]. Null when
 * the script did not answer. iOS writes its own in Swift (`SiteAuditMediaProcessor.addTimestampWatermark`).
 */
suspend fun RulebookEngine.siteAuditPhotoStampText(takenAtMs: Long, timeZone: String): String? =
    (call("siteAuditPhotoStampText", JsonArray(listOf(JsonPrimitive(takenAtMs), JsonPrimitive(timeZone)))).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)

/** The same for each of [takenAtMs], in one trip where they fit; null when any moment has no answer. */
suspend fun RulebookEngine.siteAuditPhotoStampTexts(takenAtMs: List<Long>, timeZone: String): List<String>? {
    if (takenAtMs.isEmpty()) return emptyList()
    val answers = batchInTrips(takenAtMs.map { RuleCall("siteAuditPhotoStampText", JsonArray(listOf(JsonPrimitive(it), JsonPrimitive(timeZone)))) })
    if (answers.size != takenAtMs.size) return null
    return answers.map { answer -> (answer.valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank) ?: return null }
}
