package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Settings › Data health (RULEBOOK §27 "Data check", web `lib/canonical/dataParity.ts`). iOS: `Rulebook+DataParity.swift`.
// The panel's switch is `dataCheckPanelEnabled` / `dataCheckPanelVisible` (`AccountRules.kt`). Kotlin only passes inputs.

/** `dataParitySummary(...)`. iOS: `RulebookDataParitySummary`. */
data class DataParitySummary(
    /** `none`, `ok` or `warning`. */
    val tone: String,
    val title: String,
    val lines: List<String>,
)

/**
 * `dataParitySummary({ entry, timeZone })`: the panel's text for this device's last check ([entry], a
 * `dataParityLogEntry` row; null when none has run), with times in the organisation's zone. Null without an answer.
 * iOS: `CanonicalBusinessEngine.dataParitySummary`.
 */
suspend fun RulebookEngine.dataParitySummary(entry: JsonObject?, timeZone: String): DataParitySummary? {
    val input = JsonObject(mapOf("entry" to (entry ?: JsonNull), "timeZone" to JsonPrimitive(timeZone)))
    val row = call("dataParitySummary", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    val tone = (row["tone"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val title = (row["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val lines = (row["lines"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null } ?: return null
    return DataParitySummary(tone, title, lines)
}
