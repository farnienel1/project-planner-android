package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// What the person's own "Generate Timesheet" asks beside the PDF's own rules in TimesheetExportRules.kt (parity A65, RULEBOOK §8
// 1.45.0; web `lib/canonical/timesheetEntryEvidence.ts`; iOS `CanonicalBusinessEngine`, same
// names; and `timesheetClarity.ts`). Kotlin only passes inputs and returns answers; null means the engine had no answer.

/** Whether "Generate Timesheet" can be pressed, and the line under it that says why not: [reason] is null only when it can. */
data class TimesheetGenerateButton(val enabled: Boolean, val reason: String?)

/**
 * `timesheetGenerateButton({ signed, lineManagerSigns, signedOff, loadingText, beingRebuilt, change })` (1.181.0, P765).
 * [signed]: the person has signed. [signedOff]: every signature it needs is on it and nothing reopened it since.
 * [loadingText]: what the page says while pay or bookings load or could not be read, null once they have loaded.
 * [beingRebuilt]: the signed copy was saved empty and is being built again (`timesheetSnapshotNeedsRebuild`). [change]:
 * `signedTimesheetBookingChanges`' answer, null when nobody has signed or it is not known yet. iOS `MyTimesheetView` has four
 * sentences of its own and none for a change (InvoicingView.swift:3789). Null without an answer, and for a grey button with no
 * line.
 */
suspend fun RulebookEngine.timesheetGenerateButton(
    signed: Boolean, lineManagerSigns: Boolean, signedOff: Boolean, loadingText: String?, beingRebuilt: Boolean, change: JsonObject?,
): TimesheetGenerateButton? {
    val answer = call("timesheetGenerateButton", JsonArray(listOf(JsonObject(mapOf(
        "signed" to JsonPrimitive(signed),
        "lineManagerSigns" to JsonPrimitive(lineManagerSigns),
        "signedOff" to JsonPrimitive(signedOff),
        "loadingText" to JsonPrimitive(loadingText),
        "beingRebuilt" to JsonPrimitive(beingRebuilt),
        "change" to (change ?: JsonNull),
    ))))).valueOrNull() as? JsonObject ?: return null
    val enabled = (answer["enabled"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    val reason = answer.text("reason")
    return TimesheetGenerateButton(enabled, reason).takeIf { enabled || reason != null }
}

/**
 * `timesheetEvidencePages({ rows, entries, currency })`: one page per piece of evidence on the PDF's price work and expense rows,
 * after it, in its order. [rows] are `timesheetDocumentLines`' answer, each named by the entry it came from (web
 * `TimesheetPeriodPage`); [entries] is `parseTimesheetEntries`' answer.
 */
suspend fun RulebookEngine.timesheetEvidencePages(rows: JsonArray, entries: JsonObject, currency: String): List<JsonObject>? {
    val named = rows.mapNotNull { it as? JsonObject }.mapNotNull { row ->
        val entry: JsonElement = row["entryId"] ?: JsonNull
        if (entry == JsonNull) null else JsonObject(mapOf("kind" to (row["kind"] ?: JsonNull), "id" to entry, "amount" to (row["amount"] ?: JsonNull)))
    }
    val answer = call("timesheetEvidencePages", JsonArray(listOf(JsonObject(mapOf(
        "rows" to JsonArray(named), "entries" to entries, "currency" to JsonPrimitive(currency),
    ))))).valueOrNull() as? JsonArray ?: return null
    return answer.map { it as? JsonObject ?: return null }
}
