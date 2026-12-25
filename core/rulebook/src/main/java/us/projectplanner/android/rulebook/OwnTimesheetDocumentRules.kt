package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// What the person's own "Generate Timesheet" asks beside the PDF's own rules in TimesheetExportRules.kt (parity A65, RULEBOOK §8
// 1.45.0; web `lib/canonical/timesheetEntryEvidence.ts`; iOS `CanonicalBusinessEngine`, same
// names; and `timesheetClarity.ts`). Kotlin only passes inputs and returns answers; null means the engine had no answer.

/**
 * `timesheetGenerateLockedText({ signed, lineManagerSigns })` (1.178.0, P765): the line under a grey "Generate Timesheet" on a
 * sheet that is not signed off and has not changed since it was signed. [signed]: the person has signed. iOS `MyTimesheetView`
 * has the same four sentences as its own words (InvoicingView.swift:3789).
 */
suspend fun RulebookEngine.timesheetGenerateLockedText(signed: Boolean, lineManagerSigns: Boolean): String? =
    (call("timesheetGenerateLockedText", JsonArray(listOf(JsonObject(mapOf(
        "signed" to JsonPrimitive(signed), "lineManagerSigns" to JsonPrimitive(lineManagerSigns),
    ))))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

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
