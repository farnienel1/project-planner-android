package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewSensitiveProfile
import us.projectplanner.android.rulebook.exportIncludesSensitiveFields
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.parseTimesheetRevisionDocId
import us.projectplanner.android.rulebook.resolveSensitiveProfile
import us.projectplanner.android.rulebook.sensitiveProfileDocPath
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocument
import us.projectplanner.android.rulebook.timesheetDocumentLines
import us.projectplanner.android.rulebook.timesheetDocumentTotal
import us.projectplanner.android.rulebook.timesheetEntryFingerprintMap
import us.projectplanner.android.rulebook.timesheetExportRebuiltNote
import us.projectplanner.android.rulebook.timesheetRevisionCopy
import us.projectplanner.android.rulebook.timesheetRevisionDocId
import us.projectplanner.android.rulebook.timesheetSignatureNotes
import us.projectplanner.android.rulebook.timesheetVersionsForPeriod

/** Draws `timesheetDocument`'s answer (the app's `TimesheetPdf`); null when it is not a page. A fake in tests. */
fun interface TimesheetPdfMaker {
    suspend fun draw(document: JsonObject): ByteArray?
}

/** A person's UTR and VAT number for the PDF ("" for one not stored). */
data class ExportTaxIds(val utr: String, val vat: String)

/** What reading them came to: [ids] null prints none; [unread] when they were asked for and could not be read. */
class PdfTaxIds(val ids: ExportTaxIds?, val unread: Boolean = false)

/** One sheet's PDF as the rulebook writes it. */
data class ExportPage(
    val documentId: String,
    /** The sheet as `timesheetLoadedSheet` reads it, with the signed copy it carries. */
    val sheet: JsonObject,
    val startDayKey: String,
    val endDayKey: String,
    val personName: String,
    /** What their timesheet days are read from ([OwnTimesheetLabour.days]); null for someone no longer in the organisation. */
    val inputs: OwnLabourInputs?,
    val organization: JsonObject,
    val currency: String,
    /** The live labour lines (`timesheetPayrollLines`); none for a sheet drawn from its signed copy. */
    val lines: JsonArray,
    val taxIds: ExportTaxIds?,
    /** The pay run's stored versions this one is numbered and compared with, by document id. */
    val versions: List<Pair<String, JsonObject>>,
    val generatedAtMs: Long,
    /** An old export with no signed copy: the page says it was rebuilt (`timesheetExportRebuiltNote`). */
    val rebuilt: Boolean = false,
    /** The line manager's decisions count (`extrasMode` `decided`): always on an export. */
    val decided: Boolean = true,
    /** The notes instead of the signatures (`timesheetSignatureNotes`): the person's own document lists its rate changes. */
    val notes: List<String>? = null,
)

/** The page and the rows it prints (`timesheetDocumentLines`, `{ kind, entryId, amount, … }`). */
class MadeExportPage(val document: JsonObject, val rows: JsonArray)

/**
 * The words and figures of an exported timesheet's PDF (RULEBOOK §8 1.142.0; iOS `TimesheetExportHelper.makeSheetPDF`, web
 * `buildExportPdf`): `timesheetDocumentLines` (`decided`), `timesheetDocumentTotal`, `timesheetSignatureNotes`,
 * `timesheetRevisionCopy` and `timesheetDocument`. Every answer is the rulebook's; null means one was missing, and there is
 * then no page. An export prints the signatures only: rate changes belong to the person's own document (RULEBOOK §8 "The notes").
 */
class TimesheetExportPages(private val engine: RulebookEngine, private val reader: DocumentReader) {

    suspend fun document(session: Session, page: ExportPage): JsonObject? = make(session, page)?.document

    suspend fun make(session: Session, page: ExportPage): MadeExportPage? {
        val policyState = engine.parsePayrollTimePolicyState(page.organization, session.timeZone) ?: return null
        val entries = listOf("priceWorkEntries", "expenseEntries", "lateExtras").flatMap { (page.sheet[it] as? JsonArray).orEmpty() }
        val fingerprints = engine.timesheetEntryFingerprintMap(entries.mapNotNull { it as? JsonObject }) ?: return null
        // Someone no longer in the organisation has no employment record to read their timesheet days from (as web).
        val days = page.inputs?.let { OwnTimesheetLabour(engine, session.timeZone).days(it, page.startDayKey, page.endDayKey) ?: return null }
        val rows = engine.timesheetDocumentLines(JsonObject(buildMap {
            put("sheet", page.sheet)
            put("lines", page.lines)
            put("timeZone", JsonPrimitive(session.timeZone))
            put("extrasMode", JsonPrimitive(if (page.decided) "decided" else "raw"))
            put("currency", JsonPrimitive(page.currency))
            put("policyState", policyState)
            put("timesheetDays", days?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull)
            if (fingerprints.isNotEmpty()) put("entryFingerprints", fingerprints)
        })) ?: return null
        val total = engine.timesheetDocumentTotal(rows) ?: return null
        val chain = engine.timesheetVersionsForPeriod(page.versions)?.firstOrNull() ?: return null
        val copy = engine.timesheetRevisionCopy(JsonObject(mapOf(
            "documentId" to JsonPrimitive(page.documentId),
            "chain" to chain,
            "total" to JsonPrimitive(total),
            "currency" to JsonPrimitive(page.currency),
        ))) ?: return null
        val notes = page.notes ?: engine.timesheetSignatureNotes(page.sheet, session.timeZone) ?: return null
        val periodLabel = engine.textConstant("TIMESHEET_DOCUMENT_PAYMENT_RUN_LABEL") ?: return null
        suspend fun build(notes: List<String>): JsonObject? = engine.timesheetDocument(JsonObject(mapOf(
            "organizationName" to JsonPrimitive(session.organizationName),
            "personName" to JsonPrimitive(page.personName),
            "startDayKey" to JsonPrimitive(page.startDayKey),
            "endDayKey" to JsonPrimitive(page.endDayKey),
            "timeZone" to JsonPrimitive(session.timeZone),
            "generatedAtMs" to JsonPrimitive(page.generatedAtMs),
            "lines" to rows,
            "amount" to JsonPrimitive(total),
            "currency" to JsonPrimitive(page.currency),
            "notes" to JsonArray(notes.map(::JsonPrimitive)),
            "vatNumber" to JsonPrimitive(page.taxIds?.vat.orEmpty()),
            "utrNumber" to JsonPrimitive(page.taxIds?.utr.orEmpty()),
            "invoiceNumber" to (copy["invoiceNumber"] ?: JsonNull),
            "revisionNote" to (copy["note"] ?: JsonNull),
            "periodLabel" to JsonPrimitive(periodLabel),
        )))
        val document = build(notes) ?: return null
        if (!page.rebuilt) return MadeExportPage(document, rows)
        // The date in the rebuilt note is the page's own "Generated" date, as the rulebook writes it.
        val generated = (((document["metaRows"] as? JsonArray)?.getOrNull(1) as? JsonArray)?.firstOrNull() as? JsonObject)?.text("value")
            ?.ifBlank { null } ?: return null
        return build(notes + (engine.timesheetExportRebuiltNote(generated) ?: return null))?.let { MadeExportPage(it, rows) }
    }

    /**
     * The earlier stored versions [documentId]'s number and difference are read from (`timesheetRevisionCopy`): for a revision,
     * the original and the version before it. Null: one could not be read, so nothing is printed.
     */
    suspend fun earlier(session: Session, documentId: String): List<Pair<String, JsonObject>>? {
        val ref = engine.parseTimesheetRevisionDocId(documentId) ?: return null
        val revision = (ref["revision"] as? JsonPrimitive)?.intOrNull ?: return null
        val base = ref.text("baseDocumentId") ?: return null
        val ids = if (revision == 0) emptyList() else setOf(0, revision - 1).map { engine.timesheetRevisionDocId(base, it)?.ifBlank { null } ?: return null }
        return ids.map { id ->
            val read = reader.serverThenCache("organizations/${session.organizationId}/settings/$id") as? DocumentRead.Found ?: return null
            if (read.fromCache) return null
            id to (FirestoreJson.of(read.data) as? JsonObject ?: return null)
        }
    }

    /**
     * The person's UTR and VAT number when the exporter asked for them and may see them (`canViewSensitiveProfile`,
     * `exportIncludesSensitiveFields`), read from `sensitiveProfileDocPath` with `resolveSensitiveProfile`. When they could
     * not be read the PDF goes without them and that is said (`timesheetExportTaxNumbersUnreadText`, 1.190.0 point 11; web
     * `loadTaxIds`). Null: no rulebook answer.
     */
    suspend fun taxIds(session: Session, viewerRole: JsonObject, personId: String, person: JsonObject, requested: Boolean): PdfTaxIds? {
        val without = PdfTaxIds(null)
        val unread = PdfTaxIds(null, unread = true)
        val canView = engine.canViewSensitiveProfile(session.uid, personId, viewerRole) ?: return null
        if (!(engine.exportIncludesSensitiveFields(requested, canView) ?: return null)) return without
        val stored = when (val read = reader.serverThenCache(engine.sensitiveProfileDocPath(personId) ?: return null)) {
            is DocumentRead.Found -> (if (read.fromCache) null else FirestoreJson.of(read.data) as? JsonObject) ?: return unread
            DocumentRead.Missing -> null
            is DocumentRead.Failed -> return unread
        }
        val ids = engine.resolveSensitiveProfile(stored, person) ?: return null
        return PdfTaxIds(ExportTaxIds(utr = ids.text("utrNumber").orEmpty(), vat = ids.text("vatNumber").orEmpty()))
    }
}
