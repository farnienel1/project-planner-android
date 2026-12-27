package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The "Not synced" page (RULEBOOK §2 "Not synced" summary, 1.86.0). Web lib/canonical/offlineSyncResults.ts. iOS twins:
 * `CanonicalBusinessEngine.offlineSyncResultRows`, `offlineSyncResultNotificationText`, `offlineSyncResultTitle`,
 * `offlineSyncResultBanner`, `offlineSyncResultEmpty` (Rulebook+OfflineSyncResults.swift). Every word is the rulebook's;
 * Kotlin passes the records and shows the rows. A null return means no answer: no row and no text is guessed.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())
private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The kinds and reasons a record carries (`OFFLINE_SYNC_RESULT_KINDS`, `OFFLINE_SYNC_RESULT_REASONS`). Names only. */
object OfflineSyncResultKind {
    /** A new booking (1.198.0, P953). */
    const val CREATE = "create"
    const val REPLACE = "replace"
    const val DELETE = "delete"
    const val EDIT = "edit"
}

object OfflineSyncResultReason {
    const val CHANGED = "changed"
    const val PERMISSION = "permission"
    const val MISSING = "missing"

    /** Kept through a sign-out for longer than `KEPT_ON_DEVICE_DAYS` (`waitingChangesPlan`, 1.190.0). */
    const val WAITED_TOO_LONG = "waitedTooLong"

    /** For a company they are no longer in (`waitingChangesPlan`, 1.190.0). */
    const val LEFT_COMPANY = "leftCompany"
}

/** One row of the page, exactly as `offlineSyncResultRows` returns it. iOS `RulebookOfflineSyncResultRow`. */
data class OfflineSyncResultRow(
    val id: String,
    val title: String,
    val detail: String,
    val whenText: String,
    /** The day "Open day" opens (organisation-zone key), or null. */
    val dayKey: String?,
    val openDayLabel: String,
    val dismissLabel: String,
)

/**
 * `offlineBookingRefusedReason({ member, tombstoned })` (1.198.0, P953; RULEBOOK §2): why the server refused a new booking
 * made offline, one of [OfflineSyncResultReason]. [member]: the company's own document could be read (false: refused or
 * gone); [tombstoned]: `deletedBookings/{bookingId}` is there. Null for what could not be read. Null without an answer.
 */
suspend fun RulebookEngine.offlineBookingRefusedReason(member: Boolean?, tombstoned: Boolean?): String? =
    call("offlineBookingRefusedReason", args(JsonObject(mapOf("member" to JsonPrimitive(member), "tombstoned" to JsonPrimitive(tombstoned))))).valueOrNull().asText()

/**
 * `offlineSyncResultRows(results, timeZone, openOrganizationId)`: one row per refused queued action, newest first. Each of
 * [results] is an `OfflineSyncResult` (`{ id, kind, reason, attempted, replaced, live, before, atMs, organizationId,
 * timeZone }`); [timeZone] the open organisation's IANA zone, for a result without its own. [openOrganizationId] (1.198.0):
 * a row of another company has no [OfflineSyncResultRow.dayKey], so no "Open day". Null without an answer.
 */
suspend fun RulebookEngine.offlineSyncResultRows(results: List<JsonObject>, timeZone: String, openOrganizationId: String?): List<OfflineSyncResultRow>? {
    val rows = call("offlineSyncResultRows", args(JsonArray(results), JsonPrimitive(timeZone), JsonPrimitive(openOrganizationId))).valueOrNull() as? JsonArray
        ?: return null
    return rows.map { item ->
        val row = item as? JsonObject ?: return null
        OfflineSyncResultRow(
            id = row["id"].asText() ?: return null,
            title = row["title"].asText() ?: return null,
            detail = row["detail"].asText() ?: return null,
            whenText = row["whenText"].asText() ?: return null,
            dayKey = when (val d = row["dayKey"]) {
                null, is JsonNull -> null
                else -> d.asText() ?: return null
            },
            openDayLabel = row["openDayLabel"].asText() ?: return null,
            dismissLabel = row["dismissLabel"].asText() ?: return null,
        )
    }
}

/** `offlineSyncBookingText(booking)`: "Mon 24 Nov · J-1042 · Station Road · 07:00–16:00". */
suspend fun RulebookEngine.offlineSyncBookingText(booking: JsonObject): String? =
    call("offlineSyncBookingText", args(booking), memo = true).valueOrNull().asText()

/** The local notification's text. */
data class OfflineSyncNotificationText(val title: String, val body: String)

/** `offlineSyncResultNotificationText(count)`. iOS: `CanonicalBusinessEngine.offlineSyncResultNotificationText`. */
suspend fun RulebookEngine.offlineSyncResultNotificationText(count: Int): OfflineSyncNotificationText? {
    val obj = call("offlineSyncResultNotificationText", args(JsonPrimitive(count)), memo = true).valueOrNull() as? JsonObject
        ?: return null
    return OfflineSyncNotificationText(obj["title"].asText() ?: return null, obj["body"].asText() ?: return null)
}

/** The page's own words (`OFFLINE_SYNC_RESULT_TITLE`, `_BANNER`, `_EMPTY`). */
data class OfflineSyncResultTexts(val title: String, val banner: String, val empty: String)

/** `OFFLINE_SYNC_RESULT_TITLE`, `OFFLINE_SYNC_RESULT_BANNER` and `OFFLINE_SYNC_RESULT_EMPTY` in one trip. */
suspend fun RulebookEngine.offlineSyncResultTexts(): OfflineSyncResultTexts? {
    val names = listOf("OFFLINE_SYNC_RESULT_TITLE", "OFFLINE_SYNC_RESULT_BANNER", "OFFLINE_SYNC_RESULT_EMPTY")
    val answers = batch(names.map { RuleCall(it, JsonArray(emptyList()), constant = true) })
    val texts = answers.map { it.valueOrNull().asText() ?: return null }
    return OfflineSyncResultTexts(texts[0], texts[1], texts[2])
}
