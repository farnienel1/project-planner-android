package us.projectplanner.android.ui.pay.claims

import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.payeClaimEvidencePagesText
import us.projectplanner.android.rulebook.text

/** The pages of [document], one open at a time, as [ClaimReportPages] asks for them. */
internal class PdfSheets(private val document: PdfDocument) {
    private var open: PdfDocument.Page? = null

    fun next(number: Int, width: Int, height: Int): Canvas {
        finish()
        return document.startPage(PdfDocument.PageInfo.Builder(width, height, number).create()).also { open = it }.canvas
    }

    fun finish() {
        open?.let(document::finishPage)
        open = null
    }
}

/**
 * One page per piece of evidence, after a claim report (`payeClaimEvidencePages`) or the person's own timesheet
 * (`timesheetEvidencePages`): read the same way and drawn by the same [ClaimReportPages], as iOS `PayeClaimReportPDF`.
 */
internal object EvidencePagesPdf {
    /** Each page's file into [files], read before anything is drawn (as iOS); one that cannot be read is left out. The caller deletes them. */
    suspend fun read(pages: List<JsonObject>, files: MutableMap<String, File>, fetch: suspend (path: String) -> FetchOutcome) {
        for (page in pages) {
            val path = page.text("path") ?: continue
            if (page.text("drawAs") == "listed" || path in files) continue
            (fetch(path) as? FetchOutcome.Fetched)?.let { files[path] = it.file }
        }
    }

    /** What each page shows, decided before anything is drawn; null without the rulebook's caption for a file's own pages. */
    suspend fun contents(engine: RulebookEngine, pages: List<JsonObject>, files: Map<String, File>, notes: EvidenceNotes): List<Pair<ClaimEvidenceHeading, ClaimEvidenceContent>>? =
        pages.map { page ->
            val file = files[page.text("path")]
            ClaimReportContent.heading(page) to when {
                page.text("drawAs") == "listed" -> ClaimEvidenceContent.Note(notes.notDrawnNote)
                file == null -> ClaimEvidenceContent.Note(notes.unreadableNote)
                page.text("drawAs") == "image" ->
                    if (withContext(Dispatchers.IO) { PdfPages.isPicture(file) }) ClaimEvidenceContent.Image(file) else ClaimEvidenceContent.Note(notes.notDrawnNote)
                else -> {
                    val count = withContext(Dispatchers.IO) { PdfPages.pdfPageCount(file) }
                    if (count == 0) ClaimEvidenceContent.Note(notes.unreadableNote)
                    else ClaimEvidenceContent.Pdf(file, count, engine.payeClaimEvidencePagesText(count) ?: return null)
                }
            }
        }

    /** How many pages a document of [before] pages has with [evidence] after it. */
    fun count(content: ClaimReportContent, notes: EvidenceNotes, before: Int, evidence: List<Pair<ClaimEvidenceHeading, ClaimEvidenceContent>>): Int =
        ClaimReportPages(content, null, emptyList(), notes) { _, _, _ -> null }.apply { drawAfter(before, evidence) }.number

    /** Draws [evidence] into [document] after its [before] pages; [labels]: `siteAuditReportPageLabel` of every page, the first ones too. */
    fun draw(
        document: PdfDocument, content: ClaimReportContent, labels: List<String>, notes: EvidenceNotes, before: Int,
        evidence: List<Pair<ClaimEvidenceHeading, ClaimEvidenceContent>>,
    ): ClaimReportPages {
        val sheets = PdfSheets(document)
        return ClaimReportPages(content, null, labels, notes, sheets::next).apply {
            drawAfter(before, evidence)
            sheets.finish()
        }
    }
}
