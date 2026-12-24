package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Timesheet export by email and the timesheet PDF (parity A66, RULEBOOK §8 1.142.0, P235; web
// `lib/canonical/timesheetExport.ts`, `timesheetDocument.ts`, `timesheetPayLineText.ts`). Which sheets may be exported
// stays `signedTimesheetActions`; the transaction, drawing the PDF, the backup upload and the send stay in the app.
// iOS twins: none yet (the iPhone keeps its own export until it calls these, RULEBOOK 1.142.0). Kotlin only passes inputs
// and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private suspend fun RulebookEngine.answerOf(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

// MARK: - The PDF

/**
 * `timesheetDocumentLines({ sheet, lines, timeZone, extrasMode, currency, policyState, timesheetDays, entryFingerprints })`:
 * the PDF's rows (`{ date, jobNumber, projectName, details, description, amount, kind, entryId }`), the signed copy first.
 */
suspend fun RulebookEngine.timesheetDocumentLines(input: JsonObject): JsonArray? = answerOf("timesheetDocumentLines", input) as? JsonArray

/** `timesheetDocumentTotal(rows)`: the PDF's total. */
suspend fun RulebookEngine.timesheetDocumentTotal(rows: JsonArray): Double? =
    (answerOf("timesheetDocumentTotal", rows) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/**
 * `timesheetDocument({ organizationName, personName, startDayKey, endDayKey, timeZone, generatedAtMs, lines, amount,
 * currency, notes, vatNumber, utrNumber, invoiceNumber, revisionNote, periodLabel, … })`: `{ title, brand, metaRows,
 * columns, rows, emptyMessage, totalLabel, totalText, notesTitle, notes }`, every word and figure of the page.
 */
suspend fun RulebookEngine.timesheetDocument(input: JsonObject): JsonObject? = answerOf("timesheetDocument", input) as? JsonObject

/** `timesheetSignatureNotes(sheet, timeZone)`: the signature lines of the PDF's notes. */
suspend fun RulebookEngine.timesheetSignatureNotes(sheet: JsonObject, timeZone: String): List<String>? =
    (answerOf("timesheetSignatureNotes", sheet, JsonPrimitive(timeZone)) as? JsonArray)?.map { it.textOrNull() ?: return null }

/** `timesheetRateChangeNotes({ history, person, operatives, startDayKey, endDayKey, timeZone, currency })`. */
suspend fun RulebookEngine.timesheetRateChangeNotes(input: JsonObject): List<String>? =
    (answerOf("timesheetRateChangeNotes", input) as? JsonArray)?.map { it.textOrNull() ?: return null }

/** `timesheetRevisionCopy({ documentId, chain, total, currency })`: `{ label, invoiceNumber, differenceText, note }`. */
suspend fun RulebookEngine.timesheetRevisionCopy(input: JsonObject): JsonObject? = answerOf("timesheetRevisionCopy", input) as? JsonObject

// MARK: - Export

/** `timesheetExportFileName(personName, paymentRunStamp)`: "Ada Booked timesheet for payment run date 16.09.26 30.09.26.pdf". */
suspend fun RulebookEngine.timesheetExportFileName(personName: String, paymentRunStamp: String): String? =
    answerOf("timesheetExportFileName", JsonPrimitive(personName), JsonPrimitive(paymentRunStamp)).textOrNull()

/** `timesheetGeneratedFileName(personName, generatedAtMs)`: the file name of a PDF someone makes for one sheet. */
suspend fun RulebookEngine.timesheetGeneratedFileName(personName: String, generatedAtMs: Long): String? =
    answerOf("timesheetGeneratedFileName", JsonPrimitive(personName), JsonPrimitive(generatedAtMs)).textOrNull()

/**
 * `timesheetExportRunGroups(sheets)`: one email per pay run, oldest first — `[{ startDayKey, endDayKey, periodText,
 * indexes, paymentRunStamp }]`; [sheets] are `{ startDayKey, endDayKey }` in the order the app holds them.
 */
suspend fun RulebookEngine.timesheetExportRunGroups(sheets: JsonArray): JsonArray? = answerOf("timesheetExportRunGroups", sheets) as? JsonArray

/**
 * `timesheetExportEmailData({ run, files })`: `{ weekTitle, paymentRunStamp, timesheetCount, attachmentNames,
 * downloadLinks, fileIndexes, delivery }`, or [JsonNull] when none of the run's PDFs could be built (no email).
 */
suspend fun RulebookEngine.timesheetExportEmailData(input: JsonObject): JsonElement? = answerOf("timesheetExportEmailData", input)

/** `timesheetExportRecipientCheck({ requested, callerEmail })`: `{ allowed, recipient }` or `{ allowed: false, reason, message }`. */
suspend fun RulebookEngine.timesheetExportRecipientCheck(requested: String?, callerEmail: String?): JsonObject? =
    answerOf(
        "timesheetExportRecipientCheck",
        JsonObject(mapOf(
            "requested" to (requested?.let(::JsonPrimitive) ?: JsonNull),
            "callerEmail" to (callerEmail?.let(::JsonPrimitive) ?: JsonNull),
        )),
    ) as? JsonObject

/**
 * `timesheetExportStampDecision({ stored, nextVersionExists, weeklyReportOverride, sheetDocId, entryFingerprints })`:
 * `missing`, `already-exported`, `superseded`, `late-extras-waiting` or `stamped`, decided on the sheet read fresh inside
 * the transaction that writes it.
 */
suspend fun RulebookEngine.timesheetExportStampDecision(input: JsonObject): String? = answerOf("timesheetExportStampDecision", input).textOrNull()

/** `timesheetExportSkipReason(change, sheet)`: why a sheet is left out (a key of `TIMESHEET_EXPORT_SKIP_MESSAGES`). */
suspend fun RulebookEngine.timesheetExportSkipReason(change: JsonElement, sheet: JsonElement = JsonNull): String? =
    answerOf("timesheetExportSkipReason", change, sheet).textOrNull()

/** `timesheetExportSkipLines([{ name, reason }])`: the "Not exported — …" lines, in the rule's order. */
suspend fun RulebookEngine.timesheetExportSkipLines(skipped: JsonArray): List<String>? =
    (answerOf("timesheetExportSkipLines", skipped) as? JsonArray)?.map { it.textOrNull() ?: return null }

/** `timesheetExportPayWait(statuses)`: `{ wait, message }` — nobody is exported while a person's pay is still loading. */
suspend fun RulebookEngine.timesheetExportPayWait(statuses: List<String>): JsonObject? =
    answerOf("timesheetExportPayWait", JsonArray(statuses.map(::JsonPrimitive))) as? JsonObject

/** `timesheetExportPayRefusal(status, name)`: why one person's PDF cannot be built yet, or null when their pay is ready. */
suspend fun RulebookEngine.timesheetExportPayRefusal(status: String, name: String): RuleAnswer =
    call("timesheetExportPayRefusal", args(JsonPrimitive(status), JsonPrimitive(name)))

/**
 * `timesheetExportSummaryMessage({ stamped, notSent, emailProblem, recipientEmail, sentCount, backupSkipped, skipped,
 * stampError, emailRuns })`: the message after an export.
 */
suspend fun RulebookEngine.timesheetExportSummaryMessage(input: JsonObject): String? = answerOf("timesheetExportSummaryMessage", input).textOrNull()

/** `timesheetExportStoragePath(organizationId, fileName, stampSeconds, uploaderUid)`: the backup copy's Storage path. */
suspend fun RulebookEngine.timesheetExportStoragePath(organizationId: String, fileName: String, stampSeconds: Long, uploaderUid: String): String? =
    answerOf("timesheetExportStoragePath", JsonPrimitive(organizationId), JsonPrimitive(fileName), JsonPrimitive(stampSeconds), JsonPrimitive(uploaderUid)).textOrNull()

/** `timesheetExportIsRebuilt(sheet)`: an export with no signed copy, so its PDF is rebuilt from the live lines. */
suspend fun RulebookEngine.timesheetExportIsRebuilt(sheet: JsonObject): Boolean? =
    (answerOf("timesheetExportIsRebuilt", sheet) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `timesheetExportRebuiltNote(dateText)`: "Rebuilt on … — may differ from the original export." */
suspend fun RulebookEngine.timesheetExportRebuiltNote(dateText: String): String? =
    answerOf("timesheetExportRebuiltNote", JsonPrimitive(dateText)).textOrNull()

// MARK: - The export itself (parity A66, part 2)

/**
 * `timesheetExportWriteFields(exportedAtMs)`: `{ exportedAtMs, set: { exportedAt }, timestampFields, serverTimestampFields }`,
 * what the stamp writes besides the signed copy. iOS: `CanonicalBusinessEngine.timesheetExportWriteFields`.
 */
suspend fun RulebookEngine.timesheetExportWriteFields(exportedAtMs: Long): JsonObject? =
    answerOf("timesheetExportWriteFields", JsonPrimitive(exportedAtMs)) as? JsonObject

/**
 * `documentInstantMs(raw)`: a stored time (`{ seconds, nanoseconds }`, epoch ms or ISO text) in epoch milliseconds, kept to
 * the millisecond; the rule's own null when there is none. `timesheetLoadedSheet` rounds the same time down to the second.
 * iOS: `Organization.createdAt` calls it by name.
 */
suspend fun RulebookEngine.documentInstantMs(raw: JsonElement): Answered<Long>? = when (val answer = answerOf("documentInstantMs", raw)) {
    null -> null
    is JsonNull -> Answered(null)
    else -> (answer as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.let { Answered(it.toLong()) }
}

/**
 * `exportIncludesSensitiveFields({ requested, canView })`: whether an export carries the UTR and VAT number — only when
 * asked for and the exporter may see them. iOS: `CanonicalBusinessEngine.exportIncludesSensitiveFields`.
 */
suspend fun RulebookEngine.exportIncludesSensitiveFields(requested: Boolean, canView: Boolean): Boolean? =
    (answerOf("exportIncludesSensitiveFields", JsonObject(mapOf("requested" to JsonPrimitive(requested), "canView" to JsonPrimitive(canView)))) as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull

/**
 * `timesheetExportOwnSheetNotice({ ownSheetSigned, ownSheetExported })`: "Your own timesheet is not in this export …", or
 * the rule's own null. iOS: `CanonicalBusinessEngine.timesheetExportOwnSheetNotice`.
 */
suspend fun RulebookEngine.timesheetExportOwnSheetNotice(ownSheetSigned: Boolean, ownSheetExported: Boolean): RuleAnswer =
    call("timesheetExportOwnSheetNotice", args(JsonObject(mapOf("ownSheetSigned" to JsonPrimitive(ownSheetSigned), "ownSheetExported" to JsonPrimitive(ownSheetExported)))))

/**
 * `timesheetRevisionDocId(baseDocumentId, revision)`: the stored id of a pay run's REV N (its original for 0), '' when
 * there is none. iOS: `CanonicalBusinessEngine.timesheetRevisionDocId`.
 */
suspend fun RulebookEngine.timesheetRevisionDocId(baseDocumentId: String, revision: Int): String? =
    answerOf("timesheetRevisionDocId", JsonPrimitive(baseDocumentId), JsonPrimitive(revision)).textOrNull()

/**
 * `timesheetVersionsForPeriod([{ documentId, data }])`: the stored versions grouped by original, each chain oldest
 * first — the `chain` of [timesheetRevisionCopy]. iOS: `CanonicalBusinessEngine.timesheetVersionsForPeriod`.
 */
suspend fun RulebookEngine.timesheetVersionsForPeriod(documents: List<Pair<String, JsonObject>>): List<JsonArray>? {
    val rows = JsonArray(documents.map { (id, data) -> JsonObject(mapOf("documentId" to JsonPrimitive(id), "data" to data)) })
    return (answerOf("timesheetVersionsForPeriod", rows) as? JsonArray)?.map { it as? JsonArray ?: return null }
}
