package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Settings › Data health and the data check (RULEBOOK §27 "Data check", web `lib/canonical/dataParity.ts`).
// iOS: `Rulebook+DataParity.swift`. The panel's switch is `dataCheckPanelEnabled` / `dataCheckPanelVisible` (`AccountRules.kt`).
// Kotlin only passes inputs: which lists, when, the comparison, the two-look rule, the log and its text are the rulebook's.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

/** A whole, non-negative number (a count or a length of time in ms); null for anything else. */
private fun JsonElement?.asWhole(): Long? {
    val d = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
    return if (d.isFinite() && d >= 0 && d == Math.floor(d)) d.toLong() else null
}

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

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

// MARK: - Which lists, when

/** One `DATA_PARITY_CHECKS` row. iOS: `RulebookDataParityCheckDefinition`. */
data class DataParityCheckDefinition(
    val key: String,
    val collection: String,
    /** `organization` (`organizations/{orgId}/{collection}`) or `users` (top-level `users` where `organizationId`). */
    val scope: String,
    /** The listener is bounded by a date window (`bookingLoadStart`); the count uses the same bound. */
    val windowed: Boolean,
    val label: String,
)

private fun JsonElement?.asCheckDefinition(): DataParityCheckDefinition? {
    val row = this as? JsonObject ?: return null
    return DataParityCheckDefinition(
        key = row["key"].asText() ?: return null,
        collection = row["collection"].asText() ?: return null,
        scope = row["scope"].asText() ?: return null,
        windowed = row["windowed"].asBool() ?: return null,
        label = row["label"].asText() ?: return null,
    )
}

/** `DATA_PARITY_CHECKS`: the lists every app checks, in display order. Null without an answer. iOS: `dataParityChecks`. */
suspend fun RulebookEngine.dataParityChecks(): List<DataParityCheckDefinition>? =
    (constant("DATA_PARITY_CHECKS").valueOrNull() as? JsonArray)?.map { it.asCheckDefinition() ?: return null }

/**
 * `dataParityCheckDefinition(key)`: the `DATA_PARITY_CHECKS` row for [key]; [Answered] with null when the key is not a
 * list the check knows. Null without an answer. iOS: through `CanonicalBusinessEngine.dataParityChecks`.
 */
suspend fun RulebookEngine.dataParityCheckDefinition(key: String): Answered<DataParityCheckDefinition>? =
    when (val v = answer("dataParityCheckDefinition", JsonPrimitive(key))) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asCheckDefinition()?.let { Answered(it) }
    }

/** `DATA_PARITY_TRIGGERS`: `open`, `foreground`, `timer`, `manual`. Null without an answer. iOS: not wrapped (its monitor passes the same names to `dataParityCheckDue`). */
suspend fun RulebookEngine.dataParityTriggers(): List<String>? = constant("DATA_PARITY_TRIGGERS").valueOrNull().asStrings()

/** `DATA_PARITY_SKIP_REASONS`: each reason a list is not compared, with its words. Null without an answer. iOS: not wrapped (`RulebookDataParityListInput.skipped` names them). */
suspend fun RulebookEngine.dataParitySkipReasons(): Map<String, String>? {
    val row = constant("DATA_PARITY_SKIP_REASONS").valueOrNull() as? JsonObject ?: return null
    return row.mapValues { (_, v) -> v.asText() ?: return null }
}

/** `DATA_PARITY_MIN_INTERVAL_MS`: the least time between two automatic checks. Null without an answer. iOS: `dataParityMinIntervalMs`. */
suspend fun RulebookEngine.dataParityMinIntervalMs(): Long? = constant("DATA_PARITY_MIN_INTERVAL_MS").valueOrNull().asWhole()

/** `DATA_PARITY_CONFIRM_DELAY_MS`: the wait before the second look. Null without an answer. iOS: `dataParityConfirmDelayMs`. */
suspend fun RulebookEngine.dataParityConfirmDelayMs(): Long? = constant("DATA_PARITY_CONFIRM_DELAY_MS").valueOrNull().asWhole()

/** `DATA_PARITY_LOG_LIMIT`: how many results this device keeps. Null without an answer. iOS: not wrapped (`dataParityLogAppend` applies it). */
suspend fun RulebookEngine.dataParityLogLimit(): Long? = constant("DATA_PARITY_LOG_LIMIT").valueOrNull().asWhole()

/**
 * `dataParityCheckDue({ trigger, lastCheckedMs, nowMs, online })`: whether a check runs now (never offline; "Check now",
 * `manual`, always online). Null without an answer (then no check runs). iOS: `CanonicalBusinessEngine.dataParityCheckDue`.
 */
suspend fun RulebookEngine.dataParityCheckDue(trigger: String, lastCheckedMs: Long?, nowMs: Long, online: Boolean): Boolean? =
    answer("dataParityCheckDue", JsonObject(mapOf(
        "trigger" to JsonPrimitive(trigger),
        "lastCheckedMs" to (lastCheckedMs?.let { JsonPrimitive(it) } ?: JsonNull),
        "nowMs" to JsonPrimitive(nowMs),
        "online" to JsonPrimitive(online),
    ))).asBool()

// MARK: - Compare

/** One list given to `dataParityCheck`. iOS: `RulebookDataParityListInput`. */
data class DataParityListInput(
    val key: String,
    /** The server's `count()` of the listener's query; null when it could not be read. */
    val serverCount: Long? = null,
    /** The document ids the app holds for that query (counted once each, as stored). */
    val localIds: List<String>? = null,
    /** Documents the reader leaves out but the server counts (the legacy placeholder job document). */
    val readerDroppedCount: Int = 0,
    /** `notListening`, `documentReads`, `pendingWrites` or `awaitingServerSnapshot`, when the app did not compare. */
    val skipped: String? = null,
) {
    val json: JsonObject
        get() = JsonObject(buildMap {
            put("key", JsonPrimitive(key))
            put("readerDroppedCount", JsonPrimitive(readerDroppedCount))
            put("serverCount", serverCount?.let { JsonPrimitive(it) } ?: JsonNull)
            localIds?.let { ids -> put("localIds", JsonArray(ids.map(::JsonPrimitive))) }
            skipped?.let { put("skipped", JsonPrimitive(it)) }
        })
}

/**
 * `dataParityCheck` / `dataParityConfirm`'s answer. [raw] is the rulebook's own result, passed back unchanged to the
 * two-look rule and the log entry. iOS: `RulebookDataParityResult`.
 */
data class DataParityResult(
    val ok: Boolean,
    /** The lists to reload (the mismatches, in `DATA_PARITY_CHECKS` order). */
    val reloadKeys: List<String>,
    /** The lists compared. */
    val checkedKeys: List<String>,
    val raw: JsonObject,
)

private fun JsonElement?.asParityResult(): DataParityResult? {
    val raw = this as? JsonObject ?: return null
    return DataParityResult(
        ok = raw["ok"].asBool() ?: return null,
        reloadKeys = raw["reloadKeys"].asStrings() ?: return null,
        checkedKeys = raw["checked"].asStrings() ?: return null,
        raw = raw,
    )
}

/**
 * `dataParityCheck({ lists })`: server count against this device's count per list. Null without an answer (then nothing
 * is reloaded). iOS: `CanonicalBusinessEngine.dataParityCheck`.
 */
suspend fun RulebookEngine.dataParityCheck(lists: List<DataParityListInput>): DataParityResult? =
    answer("dataParityCheck", JsonObject(mapOf("lists" to JsonArray(lists.map { it.json })))).asParityResult()

/**
 * `dataParityConfirm({ first, confirm })`: the two-look rule; only lists the second look ([confirm]) found different again
 * are reloaded. Null without an answer (then nothing is reloaded). iOS: `CanonicalBusinessEngine.dataParityConfirm`.
 */
suspend fun RulebookEngine.dataParityConfirm(first: DataParityResult, confirm: DataParityResult?): DataParityResult? =
    answer("dataParityConfirm", JsonObject(mapOf("first" to first.raw, "confirm" to (confirm?.raw ?: JsonNull)))).asParityResult()

/**
 * `dataParitySumCounts(counts)`: the server count of a plan made of several queries; null when any part is unknown or
 * without an answer (the list is then skipped as `serverCountUnavailable`). iOS: `CanonicalBusinessEngine.dataParitySumCounts`.
 */
suspend fun RulebookEngine.dataParitySumCounts(counts: List<Long?>): Long? =
    answer("dataParitySumCounts", JsonArray(counts.map { c -> c?.let { JsonPrimitive(it) } ?: JsonNull })).asWhole()

/**
 * `isLegacyPlaceholderDocumentId(id)` for each of [ids], in trips of [READ_EACH_PER_TRIP]: the legacy placeholder job document the job
 * readers leave out (the data check's `readerDroppedCount`). Null without an answer. iOS: `DataParityListenerLedger
 * .Snapshot.placeholderCount` (a Swift comparison with the same id; Android asks the rulebook).
 */
suspend fun RulebookEngine.isLegacyPlaceholderDocumentIds(ids: List<String>): List<Boolean>? {
    if (ids.isEmpty()) return emptyList()
    val answers = ids.chunked(READ_EACH_PER_TRIP).flatMap { part ->
        batch(part.map { RuleCall("isLegacyPlaceholderDocumentId", args(JsonPrimitive(it))) })
    }
    if (answers.size != ids.size) return null
    return answers.map { it.valueOrNull().asBool() ?: return null }
}

// MARK: - Log (this device only)

/**
 * `dataParityLogEntry({ atMs, trigger, first, recheck })`: one record of a check and, after a reload, its re-check
 * (`healed`). Null without an answer (then nothing is recorded). iOS: `CanonicalBusinessEngine.dataParityLogEntry`.
 */
suspend fun RulebookEngine.dataParityLogEntry(atMs: Long, trigger: String, first: DataParityResult, recheck: DataParityResult?): JsonObject? =
    answer("dataParityLogEntry", JsonObject(mapOf(
        "atMs" to JsonPrimitive(atMs),
        "trigger" to JsonPrimitive(trigger),
        "first" to first.raw,
        "recheck" to (recheck?.raw ?: JsonNull),
    ))) as? JsonObject

/**
 * `dataParityLogAppend(log, entry)`: the device log with [entry] added, newest last, at most `DATA_PARITY_LOG_LIMIT`.
 * Null without an answer (then the log is left as it was). iOS: `CanonicalBusinessEngine.dataParityLogAppend`.
 */
suspend fun RulebookEngine.dataParityLogAppend(log: List<JsonObject>, entry: JsonObject): List<JsonObject>? =
    (answer("dataParityLogAppend", JsonArray(log), entry) as? JsonArray)?.map { it as? JsonObject ?: return null }
