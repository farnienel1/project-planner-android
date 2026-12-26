package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The toolbox talk PDF (RULEBOOK §39 point 151, 1.188.0; web `lib/canonical/toolboxTalkPdfLayout.ts`): the same drawing steps
// as the site audit report ([siteAuditReportLayout]), so it is drawn with the same code and the same text widths.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `toolboxTalkPdfLayout({ talk, issue, signatures, users, projectLabel, timeZone })`: every page of a talk from the library
 * (no `issue`), one that was sent, or the signed one with its sign-off table. Null when the engine had no answer or it was
 * not a layout. iOS has no wrapper yet: it still lays the page out in Swift (`HSTalkPDFBuilder`).
 */
suspend fun RulebookEngine.toolboxTalkPdfLayout(input: JsonObject): DrawingLayout? =
    parseDrawingLayout(call("toolboxTalkPdfLayout", args(input)).valueOrNull())

/**
 * `toolboxTalkPdfSignatureRef(signatureId)` of each of [signatureIds]: the `ref` of a signature's picture on the page. Null
 * when any answer is missing.
 */
suspend fun RulebookEngine.toolboxTalkPdfSignatureRefs(signatureIds: List<String>): List<String>? {
    if (signatureIds.isEmpty()) return emptyList()
    return batchInTrips(signatureIds.map { RuleCall("toolboxTalkPdfSignatureRef", args(JsonPrimitive(it))) })
        .map { (it.valueOrNull() as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
}
