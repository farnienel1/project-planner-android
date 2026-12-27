package us.projectplanner.android.ui.pay

import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.OwnTimesheetPdfMaker
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.payeClaimReportCaptions
import us.projectplanner.android.rulebook.siteAuditReportPageLabels
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.ui.pay.claims.ClaimReportContent
import us.projectplanner.android.ui.pay.claims.EvidenceNotes
import us.projectplanner.android.ui.pay.claims.EvidencePagesPdf

/**
 * The person's own timesheet ([TimesheetPdf]) with a page per piece of evidence after it ([EvidencePagesPdf]). When those pages
 * cannot be made the timesheet is given without them, as iOS `InvoicePDFGenerationSupport.generatePDF`.
 */
class OwnTimesheetPdf(private val engine: RulebookEngine, private val fetcher: StoredFileFetcher) : OwnTimesheetPdfMaker {
    private class Notes(override val notDrawnNote: String, override val unreadableNote: String) : EvidenceNotes

    override suspend fun draw(document: JsonObject, evidence: List<JsonObject>, footer: String): ByteArray? {
        val page = TimesheetPdfPage.from(document) ?: return null
        val whole = if (evidence.isEmpty()) null else withEvidence(page, evidence, footer)
        return whole ?: attempt { withContext(Dispatchers.Default) { TimesheetPdf.bytes(page) } }
    }

    private suspend fun withEvidence(page: TimesheetPdfPage, evidence: List<JsonObject>, footer: String): ByteArray? {
        val notes = Notes(
            engine.textConstant("PAYE_CLAIM_EVIDENCE_NOT_DRAWN_NOTE") ?: return null,
            engine.textConstant("PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE") ?: return null,
        )
        val content = ClaimReportContent.evidenceOnly(footer, engine.payeClaimReportCaptions() ?: return null)
        val files = HashMap<String, File>()
        return try {
            attempt {
                EvidencePagesPdf.read(evidence, files) { path -> fetcher.fetch(path, FetchMode.Document) }
                val pieces = EvidencePagesPdf.contents(engine, evidence, files, notes)
                // Counted first: "Page 3 of 5" needs every page.
                val total = pieces?.let {
                    withContext(Dispatchers.IO) {
                        var before = 0
                        TimesheetPdf.draw(page) { _, pages -> before = pages }
                        EvidencePagesPdf.count(content, notes, before, it)
                    }
                }
                val labels = total?.let { engine.siteAuditReportPageLabels(it) }
                if (pieces == null || labels == null) null
                else withContext(Dispatchers.IO) { TimesheetPdf.draw(page) { pdf, before -> EvidencePagesPdf.draw(pdf, content, labels, notes, before, pieces) }.bytes }
            }
        } finally {
            files.values.forEach { it.delete() }
        }
    }

    /** Null when it failed, for want of memory too (many photos on a small phone); being cancelled is not a failure. */
    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}
