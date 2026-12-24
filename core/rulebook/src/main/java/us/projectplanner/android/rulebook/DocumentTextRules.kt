package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// The day and time printed on a document, and a name inside a file name. iOS has no wrapper for either: it formats the
// signature time (`HSTalkSignatureTimestamp`) and builds the file name in Swift.

/**
 * `savedReportTimeText({ generatedAtMs, timeZone })` for many moments: "24 Nov 2026, 14:05" on the organisation's clock,
 * "" for a moment that is not there. Null when any answer is missing.
 */
suspend fun RulebookEngine.dayAndTimeTextEach(moments: List<Double?>, timeZone: String): List<String>? =
    if (moments.isEmpty()) emptyList()
    else batchInTrips(moments.map { ms ->
        val input = mapOf("generatedAtMs" to (ms?.let(::JsonPrimitive) ?: JsonNull), "timeZone" to JsonPrimitive(timeZone))
        RuleCall("savedReportTimeText", JsonArray(listOf(JsonObject(input))))
    }).map { answer -> (answer.valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return null }

/** `fileNameSafeText(value)` (1.166.0): [value] with every character a file name cannot hold as "-". */
suspend fun RulebookEngine.fileNameSafeText(value: String): String? =
    (call("fileNameSafeText", JsonArray(listOf(JsonPrimitive(value)))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
