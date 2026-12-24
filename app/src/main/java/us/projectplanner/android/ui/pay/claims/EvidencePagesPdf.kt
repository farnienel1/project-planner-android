package us.projectplanner.android.ui.pay.claims

import android.graphics.RectF
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.text
import java.io.File

/**
 * One page per piece of evidence, after a claim report (`payeClaimEvidencePages`) or the person's own timesheet
 * (`timesheetEvidencePages`): the same pages on both, as iOS `PayeClaimReportPDF`. Every word is the rulebook's.
 */
internal object EvidencePagesPdf {
    /** Each page's file, read before anything is drawn (as iOS); null: it could not be read. The caller deletes them. */
    suspend fun files(fetcher: StoredFileFetcher, pages: List<JsonObject>): Map<String, File?> {
        val files = HashMap<String, File?>()
        for (page in pages) {
            val path = page.text("path") ?: continue
            if (page.text("drawAs") == "listed" || path in files) continue
            files[path] = when (val fetched = fetcher.fetch(path, FetchMode.Document)) {
                is FetchOutcome.Fetched -> fetched.file
                else -> null
            }
        }
        return files
    }

    fun draw(pdf: PdfPages, pages: List<JsonObject>, files: Map<String, File?>, notDrawnNote: String, unreadableNote: String) {
        for (page in pages) evidencePage(pdf, page, files[page.text("path")], notDrawnNote, unreadableNote)
    }

    private fun evidencePage(pdf: PdfPages, page: JsonObject, file: File?, notDrawnNote: String, unreadableNote: String) {
        pdf.newPage()
        pdf.paragraph(page.text("evidenceTitle").orEmpty(), 9f, PdfPages.SLATE, bold = true)
        pdf.paragraph(page.text("itemName").orEmpty(), 16f, PdfPages.NAVY, bold = true)
        pdf.paragraph(
            listOf("date", "jobNumber", "amount", "approvedBy").mapNotNull { page.text(it)?.takeIf(String::isNotBlank) }.joinToString(" · "),
            9f, PdfPages.SLATE,
        )
        (page["notes"] as? JsonArray)?.forEach { note -> (note as? JsonPrimitive)?.content?.let { pdf.paragraph(it, 9f, PdfPages.SLATE) } }
        pdf.y += 10f
        when (page.text("drawAs")) {
            "image" -> {
                val bitmap = file?.let { PdfPages.decode(it) }
                if (bitmap == null) note(pdf, if (file == null) unreadableNote else notDrawnNote)
                else bitmap.also { pdf.image(it) }.recycle()
            }
            "pdf" -> {
                // The file's pages follow, one per page (iOS appends them; its caption line is P94 and not drawn).
                val drawn = file != null && PdfPages.eachPdfPage(file) { bitmap ->
                    pdf.newPage()
                    pdf.image(bitmap)
                }
                if (!drawn) note(pdf, unreadableNote)
            }
            else -> note(pdf, notDrawnNote)
        }
    }

    private fun note(pdf: PdfPages, text: String) {
        val height = pdf.height(text, 10f, PdfPages.CONTENT - 24f) + 20f
        pdf.fill(RectF(PdfPages.MARGIN, pdf.y, PdfPages.WIDTH - PdfPages.MARGIN, pdf.y + height), PdfPages.WARN_FILL)
        val top = pdf.y
        pdf.y = top + 10f
        pdf.paragraph(text, 10f, PdfPages.WARN, x = PdfPages.MARGIN + 12f, width = PdfPages.CONTENT - 24f, advance = false)
        pdf.y = top + height
    }
}
