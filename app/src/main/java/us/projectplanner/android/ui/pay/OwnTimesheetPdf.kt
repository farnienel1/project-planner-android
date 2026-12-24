package us.projectplanner.android.ui.pay

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.OwnTimesheetPdfMaker
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.ui.pay.claims.EvidencePagesPdf
import us.projectplanner.android.ui.pay.claims.PdfPages

/**
 * The person's own timesheet ([TimesheetPdf]) with a page per piece of evidence after it ([EvidencePagesPdf]). When those pages
 * cannot be made the timesheet is given without them, as iOS `InvoicePDFGenerationSupport.generatePDF`.
 */
class OwnTimesheetPdf(private val engine: RulebookEngine, private val fetcher: StoredFileFetcher) : OwnTimesheetPdfMaker {
    override suspend fun draw(document: JsonObject, evidence: List<JsonObject>, footer: String): ByteArray? {
        val page = TimesheetPdfPage.from(document) ?: return null
        val whole = if (evidence.isEmpty()) null else withEvidence(page, evidence, footer)
        return whole ?: attempt { withContext(Dispatchers.Default) { TimesheetPdf.bytes(page) } }
    }

    private suspend fun withEvidence(page: TimesheetPdfPage, evidence: List<JsonObject>, footer: String): ByteArray? {
        val notDrawn = engine.textConstant("PAYE_CLAIM_EVIDENCE_NOT_DRAWN_NOTE") ?: return null
        val unreadable = engine.textConstant("PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE") ?: return null
        val files = attempt { EvidencePagesPdf.files(fetcher, evidence) } ?: return null
        return try {
            attempt {
                withContext(Dispatchers.IO) {
                    TimesheetPdf.draw(page) { pdf, pages ->
                        val more = PdfPages(footer, pdf, pages)
                        EvidencePagesPdf.draw(more, evidence, files, notDrawn, unreadable)
                        more.finish()
                    }.bytes
                }
            }
        } finally {
            files.values.filterNotNull().forEach { it.delete() }
        }
    }

    /** Null when it failed; being cancelled is not a failure. */
    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
