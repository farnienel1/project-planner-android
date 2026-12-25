package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * RULEBOOK 1.181.0 §29 (P700) `siteAuditPhotoStampText(takenAtMs, timeZone)`: the date printed on a photo of a job's site
 * audit, "21 Dec 2026, 14:05", the moment's day and clock in the organisation's [timeZone]. Null when the script did not
 * answer. iOS writes its own in Swift (`SiteAuditMediaProcessor.addTimestampWatermark`).
 */
suspend fun RulebookEngine.siteAuditPhotoStampText(takenAtMs: Long, timeZone: String): String? =
    (call("siteAuditPhotoStampText", JsonArray(listOf(JsonPrimitive(takenAtMs), JsonPrimitive(timeZone)))).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
