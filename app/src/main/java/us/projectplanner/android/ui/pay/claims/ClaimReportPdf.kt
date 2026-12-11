package us.projectplanner.android.ui.pay.claims

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.payeClaimEvidencePages
import us.projectplanner.android.rulebook.payeClaimReportRows
import us.projectplanner.android.rulebook.text
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min

/**
 * A4 pages drawn with Android's [PdfDocument] (owner Q33): text that wraps, a page footer, images fitted to a box.
 * Shared by the claim report and the personal site audit copy. Sizes are PDF points, as iOS draws them.
 */
internal class PdfPages(private val footer: String) {
    val document = PdfDocument()
    private var page: PdfDocument.Page? = null
    var canvas: Canvas? = null
        private set
    var y = MARGIN
    var number = 0
        private set

    fun newPage() {
        finish()
        number += 1
        val next = document.startPage(PdfDocument.PageInfo.Builder(WIDTH.toInt(), HEIGHT.toInt(), number).create())
        page = next
        canvas = next.canvas
        y = MARGIN
    }

    /** Room left above the footer. */
    val room: Float get() = HEIGHT - MARGIN - FOOTER - y

    fun finish() {
        val open = page ?: return
        val c = open.canvas
        val paint = text(8f, SLATE)
        c.drawText(footer, MARGIN, HEIGHT - MARGIN / 2, paint)
        val n = number.toString()
        c.drawText(n, WIDTH - MARGIN - paint.measureText(n), HEIGHT - MARGIN / 2, paint)
        document.finishPage(open)
        page = null
        canvas = null
    }

    /** Draws [value] wrapped to [width] at ([x], [y]); returns its height. Starts a new page first when it does not fit. */
    fun paragraph(value: String, size: Float, colour: Int, bold: Boolean = false, x: Float = MARGIN, width: Float = CONTENT, advance: Boolean = true): Float {
        if (value.isBlank()) return 0f
        val layout = layout(value, text(size, colour, bold), width)
        if (advance && layout.height > room && y > MARGIN) newPage()
        val c = canvas ?: return 0f
        c.save()
        c.translate(x, y)
        layout.draw(c)
        c.restore()
        if (advance) y += layout.height
        return layout.height.toFloat()
    }

    fun height(value: String, size: Float, width: Float, bold: Boolean = false): Float =
        if (value.isBlank()) 0f else layout(value, text(size, Color.BLACK, bold), width).height.toFloat()

    fun fill(rect: RectF, colour: Int) {
        canvas?.drawRect(rect, Paint().apply { color = colour })
    }

    /** Draws [bitmap] fitted inside the rest of the page, centred. */
    fun image(bitmap: Bitmap) {
        val c = canvas ?: return
        val boxW = CONTENT
        val boxH = room
        if (boxH <= 0f) return
        val scale = min(boxW / bitmap.width, boxH / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        val left = MARGIN + (boxW - w) / 2
        c.drawBitmap(bitmap, null, RectF(left, y, left + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        y += h
    }

    fun write(file: File) {
        finish()
        file.outputStream().use { document.writeTo(it) }
        document.close()
    }

    companion object {
        const val WIDTH = 595.28f
        const val HEIGHT = 841.89f
        const val MARGIN = 28f
        const val FOOTER = 14f
        const val CONTENT = WIDTH - 2 * MARGIN
        val NAVY = Color.rgb(14, 31, 51)
        val CYAN = Color.rgb(43, 187, 239)
        val SLATE = Color.rgb(92, 107, 128)
        val HAIRLINE = Color.rgb(237, 237, 237)
        val PANEL = Color.rgb(246, 246, 246)
        val WARN = Color.rgb(153, 77, 0)
        val WARN_FILL = Color.rgb(255, 246, 232)

        fun text(size: Float, colour: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            color = colour
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        fun layout(value: String, paint: TextPaint, width: Float): StaticLayout =
            StaticLayout.Builder.obtain(value, 0, value.length, paint, width.toInt().coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .build()

        /** Decodes an image no larger than [maxSide] on its longer side (sampled), or null. */
        fun decode(file: File, maxSide: Int = 1600): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }

        /** Each page of the PDF [file] as a bitmap (about 150 dpi), or null when it cannot be read. */
        fun pdfPages(file: File): List<Bitmap>? = try {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(descriptor)
            try {
                (0 until renderer.pageCount).map { index ->
                    val page = renderer.openPage(index)
                    try {
                        val scale = 150f / 72f
                        val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        bitmap
                    } finally {
                        page.close()
                    }
                }.takeIf { it.isNotEmpty() }
            } finally {
                renderer.close()
                descriptor.close()
            }
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * The price work / expenses claim report PDF (iOS `PayeClaimReportPDF.makeFile`). Every word on it is the rulebook's:
 * `payeClaimReportRows` (title, period, company, "made … by …", columns, rows, total, footer) and
 * `payeClaimEvidencePages` (one page per piece of evidence: its heading, `drawAs`), with `PAYE_CLAIM_EVIDENCE_NOT_DRAWN_NOTE`
 * and `PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE`. iOS's own words (the header labels, "ITEMS" / "EVIDENCE", "Page N of M",
 * "The file's page(s) follow.") are not drawn (P94, known issue #71); the page number is drawn alone.
 */
class ClaimReportPdf(
    private val engine: RulebookEngine,
    private val fetcher: StoredFileFetcher,
    private val timeZone: String,
    private val folder: () -> File,
) : ClaimPdfMaker {
    override suspend fun make(report: JsonObject, generatedByName: String?, words: ClaimWords): File? {
        val rows = engine.payeClaimReportRows(report, timeZone, generatedByName) ?: return null
        val pages = engine.payeClaimEvidencePages(report) ?: return null
        // Read every file first (iOS reads them before drawing); a failed read is the unreadable note.
        val files = HashMap<String, File?>()
        for (page in pages) {
            val path = page.text("path") ?: continue
            if (page.text("drawAs") == "listed" || path in files) continue
            files[path] = when (val fetched = fetcher.fetch(path, FetchMode.Document)) {
                is FetchOutcome.Fetched -> fetched.file
                else -> null
            }
        }
        return try {
            withContext(Dispatchers.IO) { draw(report, rows, pages, files, words) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            files.values.filterNotNull().forEach { it.delete() }
        }
    }

    private fun draw(report: JsonObject, rows: JsonObject, pages: List<JsonObject>, files: Map<String, File?>, words: ClaimWords): File {
        val pdf = PdfPages(rows.text("footer").orEmpty())
        pdf.newPage()
        summary(pdf, report, rows)
        for (page in pages) evidencePage(pdf, page, files[page.text("path")], words)
        val kind = if (report.text("kind") == "priceWork") "price-work" else "expenses"
        // iOS `makeFile`'s file name: kind, the person's name dashed, the range.
        val name = report.text("userName").orEmpty().replace(" ", "-").replace("/", "-").ifEmpty { "report" }
        val dir = folder().apply { mkdirs() }
        val file = File(dir, "$kind-$name-${report.text("rangeStart").orEmpty()}-${report.text("rangeEnd").orEmpty()}.pdf")
        pdf.write(file)
        return file
    }

    private fun summary(pdf: PdfPages, report: JsonObject, rows: JsonObject) {
        val priceWork = report.text("kind") == "priceWork"
        // Header block: the title, the company, the person, the period and "made … by …".
        pdf.fill(RectF(0f, 0f, PdfPages.WIDTH, 4f), PdfPages.CYAN)
        pdf.paragraph(rows.text("documentTitle").orEmpty(), 20f, PdfPages.NAVY, bold = true)
        pdf.y += 4f
        listOf("companyName", "personName", "period", "generated").forEach { key ->
            pdf.paragraph(rows.text(key).orEmpty(), 10f, PdfPages.SLATE)
        }
        pdf.y += 12f
        val titles = (rows["columns"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content.orEmpty() }.orEmpty()
        val widths = columns(priceWork)
        header(pdf, titles, widths)
        val items = (rows["rows"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        if (items.isEmpty()) pdf.paragraph(rows.text("empty").orEmpty(), 10f, PdfPages.SLATE)
        for (row in items) {
            val cells = buildList {
                add(row.text("date").orEmpty())
                add(row.text("jobNumber").orEmpty())
                add(row.text("name").orEmpty())
                if (priceWork) add(row.text("approvedBy").orEmpty())
                add(row.text("amount").orEmpty())
            }
            val span = PdfPages.CONTENT - widths.last()
            val below = listOf(row.text("description").orEmpty(), row.text("evidenceNote").orEmpty()).filter(String::isNotBlank)
            val height = maxOf(cells.indices.maxOf { pdf.height(cells[it], 9f, widths[it] - 6f) }, 12f) +
                below.sumOf { pdf.height(it, 8f, span - 6f).toDouble() }.toFloat() + 10f
            if (height > pdf.room) {
                pdf.newPage()
                header(pdf, titles, widths)
            }
            val top = pdf.y + 5f
            var x = PdfPages.MARGIN
            cells.forEachIndexed { i, cell ->
                pdf.y = top
                pdf.paragraph(cell, 9f, if (i == 1 || (priceWork && i == 3)) PdfPages.SLATE else PdfPages.NAVY, bold = i == cells.lastIndex, x = x + 3f, width = widths[i] - 6f, advance = false)
                x += widths[i]
            }
            pdf.y = top + cells.indices.maxOf { pdf.height(cells[it], 9f, widths[it] - 6f) }
            below.forEach { pdf.paragraph(it, 8f, PdfPages.SLATE, x = PdfPages.MARGIN + 3f, width = span - 6f) }
            pdf.y = top - 5f + height
            pdf.fill(RectF(PdfPages.MARGIN, pdf.y - 0.5f, PdfPages.WIDTH - PdfPages.MARGIN, pdf.y), PdfPages.HAIRLINE)
        }
        pdf.y += 14f
        if (pdf.room < 60f) pdf.newPage()
        val box = RectF(PdfPages.MARGIN, pdf.y, PdfPages.WIDTH - PdfPages.MARGIN, pdf.y + 44f)
        pdf.fill(box, PdfPages.NAVY)
        val top = pdf.y
        pdf.y = top + 8f
        pdf.paragraph(rows.text("totalLabel").orEmpty(), 9f, Color.rgb(158, 184, 209), x = PdfPages.MARGIN + 12f, width = PdfPages.CONTENT / 2, advance = false)
        pdf.y = top + 20f
        pdf.paragraph(rows.text("totalAmount").orEmpty(), 16f, Color.WHITE, bold = true, x = PdfPages.MARGIN + 12f, width = PdfPages.CONTENT - 24f, advance = false)
        pdf.y = top + 44f
    }

    /** iOS `PayeClaimReportPDF.columns`: fixed widths, the name column takes the rest. */
    private fun columns(priceWork: Boolean): List<Float> {
        val fixed = if (priceWork) listOf(104f, 72f, 0f, 96f, 82f) else listOf(96f, 86f, 0f, 92f)
        val name = PdfPages.CONTENT - fixed.sum()
        return fixed.mapIndexed { i, w -> if (i == 2) name else w }
    }

    private fun header(pdf: PdfPages, titles: List<String>, widths: List<Float>) {
        val height = 20f
        pdf.fill(RectF(PdfPages.MARGIN, pdf.y, PdfPages.WIDTH - PdfPages.MARGIN, pdf.y + height), PdfPages.NAVY)
        val top = pdf.y + 5f
        var x = PdfPages.MARGIN
        titles.forEachIndexed { i, title ->
            pdf.y = top
            pdf.paragraph(title, 8f, Color.WHITE, bold = true, x = x + 3f, width = (widths.getOrNull(i) ?: 60f) - 6f, advance = false)
            x += widths.getOrNull(i) ?: 0f
        }
        pdf.y = top - 5f + height
    }

    private fun evidencePage(pdf: PdfPages, page: JsonObject, file: File?, words: ClaimWords) {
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
                if (bitmap == null) note(pdf, if (file == null) words.unreadableNote else words.notDrawnNote)
                else bitmap.also { pdf.image(it) }.recycle()
            }
            "pdf" -> {
                val bitmaps = file?.let { PdfPages.pdfPages(it) }
                if (bitmaps == null) {
                    note(pdf, words.unreadableNote)
                } else {
                    // The file's pages follow, one per page (iOS appends them; its caption line is P94 and not drawn).
                    for (bitmap in bitmaps) {
                        pdf.newPage()
                        pdf.image(bitmap)
                        bitmap.recycle()
                    }
                }
            }
            else -> note(pdf, words.notDrawnNote)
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
