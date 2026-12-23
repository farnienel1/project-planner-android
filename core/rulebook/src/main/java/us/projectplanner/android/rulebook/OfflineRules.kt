package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/*
 * Offline rules (RULEBOOK §2). iOS twins: `OfflinePolicy.availability(for:)`, `OfflinePolicy.lastUpdatedLabel`,
 * `OfflinePolicy.pendingSyncLabel` (Core/Offline/OfflinePolicy.swift); web lib/canonical/offlinePolicy.ts.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/** The answers `offlineAvailability` gives (`OFFLINE_AVAILABILITIES`). Names only; the rulebook picks one. */
object OfflineAvailability {
    const val ALLOWED_OFFLINE = "allowedOffline"
    const val ONLINE_ONLY = "onlineOnly"
    const val READ_ONLY_OFFLINE = "readOnlyOffline"
}

/**
 * `offlineAvailability(actionId)` → one of [OfflineAvailability] (an unknown id is online only, the rulebook's
 * answer). Null without an answer.
 */
suspend fun RulebookEngine.offlineAvailability(actionId: String): String? =
    (call("offlineAvailability", args(JsonPrimitive(actionId)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content

/**
 * `offlineLastUpdatedLabel(iso, timeZone)` → "Last updated 24 Oct 2026, 14:05" in the organisation's zone. [isoUtc]
 * is an ISO-8601 UTC instant, [timeZone] the organisation's IANA zone (`organizationTimeZone`). Null without a time
 * or an answer.
 */
suspend fun RulebookEngine.offlineLastUpdatedLabel(isoUtc: String, timeZone: String?): String? =
    (call(
        "offlineLastUpdatedLabel",
        args(JsonPrimitive(isoUtc), timeZone?.let(::JsonPrimitive) ?: JsonNull),
        memo = true,
    ).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/** `OFFLINE_PENDING_SYNC_LABEL` ("Pending sync"). */
suspend fun RulebookEngine.offlinePendingSyncLabel(): String? = textConstant("OFFLINE_PENDING_SYNC_LABEL")

/**
 * `offlineRetryDelaySeconds(pass)` (1.147.0, P150; RULEBOOK §2 "When a queued item is tried again by itself"): how long
 * the phone waits before timer pass [pass] (0-based) while anything queued can still be tried — 1, 2, 5, then 10 minutes
 * for every later pass (`OFFLINE_RETRY_DELAYS_SECONDS`). Null without an answer. iOS: `OutboxRetryPolicy.delay(beforePass:)`
 * (its own Swift copy until it calls this).
 */
suspend fun RulebookEngine.offlineRetryDelaySeconds(pass: Int): Double? =
    (call("offlineRetryDelaySeconds", args(JsonPrimitive(pass)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toDoubleOrNull()
