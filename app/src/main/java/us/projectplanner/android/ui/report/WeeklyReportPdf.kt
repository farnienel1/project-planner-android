package us.projectplanner.android.ui.report

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import us.projectplanner.android.data.WeeklyReport
import us.projectplanner.android.rulebook.WeeklyReportSection
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.ui.pdf.asWritten
import java.io.ByteArrayOutputStream

/** One text the drawer put on a page (for tests): its words, page (from 1), left edge, baseline, size, width and weight. */
data class WeeklyReportPdfText(val page: Int, val text: String, val x: Float, val baseline: Float, val size: Float, val width: Float, val bold: Boolean)

/** A drawn report: its bytes and every text on it, in drawing order. */
class WeeklyReportPdfDrawn(val bytes: ByteArray, val texts: List<WeeklyReportPdfText>)

/**
 * Draws the Weekly report with Android's [PdfDocument], as web draws the same sections (`lib/weekly-report/weeklyReportPdf.ts`):
 * A4 on its side, the navy heading, then for each section a blue title bar, a navy table header (again after a page
 * break), and its rows: totals bold on green, check lines in amber or green across the row, a gap for a blank row, and
 * the note. Sections, columns, rows, tones, widths, words and figures are the rulebook's (`weeklyReportSections`); nothing
 * is worked out here.
 *
 * As on both, no cell is shortened with "…": a long cell wraps and its row grows. A word or an amount wider than its
 * column is drawn smaller, so a sum of money is always whole and on one line. The company name is at the left of the
 * heading, as on both; the company logo, if there is one, stands alone at the top right on a white tile, as on the iPhone
 * ([WeeklyReportLogo], RULEBOOK §29.1).
 */
object WeeklyReportPdf {
    const val PAGE_W = 842
    const val PAGE_H = 595
    const val MARGIN = 28f
    private const val WIDTH = PAGE_W - MARGIN * 2
    private const val BOTTOM = PAGE_H - MARGIN
    private const val BANNER = 78f
    private const val ROW = 14f
    private const val LINE = 10f
    private const val TITLE_LINE = 12f
    private const val GAP = 10f

    /** Between the heading's words and the logo's row, and the corner of its tile (iOS `drawPDFHeader`). */
    private const val BRAND_GAP = 16f
    private const val TILE_CORNER = 6f

    /** The company name in the heading, made smaller in these steps until it fits (web `buildWeeklyReportPdf`, iOS `PDFFittedText.font`). */
    private const val NAME_SIZE = 16f
    private const val NAME_STEP = 0.5f
    private const val NAME_SMALLEST = 4f

    /** Lines of one row drawn together; a longer row goes on below, on the next page if it must. */
    private const val LINES_TOGETHER = 40

    private const val NAVY = 0xFF0F2744.toInt()
    private const val BLUE = 0xFF1D4ED8.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BRAND = 0xFF94C4FC.toInt()
    private const val HEADING = 0xFFBFDBFC.toInt()
    private const val INK = 0xFF141C29.toInt()
    private const val GREEN = 0xFF14542E.toInt()
    private const val GREEN_BACK = 0xFFE6F7ED.toInt()
    private const val STRIPE = 0xFFF8FAFC.toInt()
    private const val HAIRLINE = 0xFFDBE3ED.toInt()
    private const val AMBER = 0xFFFEF3C7.toInt()
    private const val AMBER_INK = 0xFF91400D.toInt()

    private fun paint(size: Float, bold: Boolean, colour: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        color = colour
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    fun draw(report: WeeklyReport, brand: WeeklyReportBrand? = null): WeeklyReportPdfDrawn {
        val document = PdfDocument()
        try {
            var page: PdfDocument.Page? = null
            val texts = drawPages(report, brand) { number ->
                page?.let(document::finishPage)
                document.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, number).create()).also { page = it }.canvas
            }
            page?.let(document::finishPage)
            return WeeklyReportPdfDrawn(ByteArrayOutputStream().also(document::writeTo).toByteArray(), texts)
        } finally {
            // A failure to close never hides the error that stopped the drawing.
            runCatching { document.close() }
        }
    }

    /** Draws [report] on the canvases [page] gives for page 1, 2, … and returns every text drawn. */
    internal fun drawPages(report: WeeklyReport, brand: WeeklyReportBrand? = null, page: (number: Int) -> Canvas): List<WeeklyReportPdfText> =
        Drawer(page).apply { draw(report, brand) }.texts

    /** One drawn row: the lines of each cell at its paint, and how it looks. */
    private class Laid(val cells: List<Pair<TextPaint, List<String>>>, val back: Int?)

    private class Drawer(private val page: (Int) -> Canvas) {
        val texts = mutableListOf<WeeklyReportPdfText>()
        private var number = 0
        private lateinit var canvas: Canvas
        private var y = MARGIN

        private fun newPage() {
            number += 1
            canvas = page(number)
            y = MARGIN
        }

        private fun text(text: String, x: Float, baseline: Float, paint: TextPaint) {
            if (text.isEmpty()) return
            canvas.drawText(asWritten(text), x, baseline, paint)
            texts += WeeklyReportPdfText(number, text, x, baseline, paint.textSize, paint.measureText(text), paint.typeface.isBold)
        }

        private fun rect(x: Float, top: Float, w: Float, h: Float, colour: Int) =
            canvas.drawRect(x, top, x + w, top + h, Paint().apply { color = colour })

        /** [paint], smaller when a word of [text] is wider than [width], so no word is ever broken or cut. */
        private fun wordsFit(text: String, paint: TextPaint, width: Float): TextPaint {
            val widest = text.split(' ', '\n').maxOf { paint.measureText(it) }
            if (widest <= width) return paint
            var fit = TextPaint(paint).apply { textSize = paint.textSize * width / widest }
            while (text.split(' ', '\n').maxOf { fit.measureText(it) } > width && fit.textSize > 1f) fit = TextPaint(fit).apply { textSize *= 0.98f }
            return fit
        }

        private fun lines(text: String, paint: TextPaint, width: Float): List<String> {
            if (text.isEmpty()) return emptyList()
            // A point more than the words need, so a word that just fits is never broken by rounding.
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt() + 1).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            return (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trimEnd() }
        }

        private fun laid(text: String, paint: TextPaint, width: Float): Pair<TextPaint, List<String>> {
            val fit = wordsFit(text, paint, width)
            return fit to lines(text, fit, width)
        }

        fun draw(report: WeeklyReport, brand: WeeklyReportBrand?) {
            newPage()
            heading(report, brand)
            for (section in report.sections) section(section)
        }

        private fun heading(report: WeeklyReport, brand: WeeklyReportBrand?) {
            fun word(name: WeeklyReportWords) = report.words.getValue(name)
            // The words end well before the logo, however wide it is.
            val room = if (brand == null) WIDTH else WIDTH - brand.row.width - BRAND_GAP
            // RULEBOOK §29.1 (1.203.2): the company name on one line, smaller until it fits. A company without a name: as the
            // website and the iPhone say it.
            val name = report.organizationName.ifBlank { "Weekly report" }
            val namePaint = paint(NAME_SIZE, true, WHITE)
            while (namePaint.textSize > NAME_SMALLEST && namePaint.measureText(name) > room) namePaint.textSize -= NAME_STEP
            val period = laid(
                "${word(WeeklyReportWords.PeriodLabel)}: ${report.periodText}    ${word(WeeklyReportWords.InvoicingPeriodLabel)}: ${report.invoicingPeriodLabel}",
                paint(8f, false, WHITE), room,
            )
            val band = BANNER + LINE * (period.second.size - 1).coerceAtLeast(0)
            rect(0f, 0f, PAGE_W.toFloat(), band, NAVY)
            text(word(WeeklyReportWords.Brand), MARGIN, 22f, paint(8f, true, BRAND))
            text(name, MARGIN, 40f, namePaint)
            text(word(WeeklyReportWords.Title), MARGIN, 56f, paint(9f, true, HEADING))
            period.second.forEachIndexed { i, line -> text(line, MARGIN, 70f + LINE * i, period.first) }
            brand?.let { brand(it, band) }
            text("${word(WeeklyReportWords.GeneratedLabel)} ${report.generatedText}", MARGIN, band + 18, paint(8f, false, INK))
            y = band + 26
        }

        /** The logo on its white tile, in the middle of the [band]. */
        private fun brand(brand: WeeklyReportBrand, band: Float) {
            val row = brand.row
            val top = (band - row.height) / 2
            row.tile?.let {
                canvas.drawRoundRect(RectF(it.x, top + it.y, it.x + it.w, top + it.y + it.h), TILE_CORNER, TILE_CORNER, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE })
            }
            row.logo?.let {
                canvas.drawBitmap(brand.logo, null, RectF(it.x, top + it.y, it.x + it.w, top + it.y + it.h), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }

        private fun section(section: WeeklyReportSection) {
            // A long title takes a second line, and its band grows with it.
            val title = laid(section.title, paint(10f, true, WHITE), WIDTH - 16)
            val more = TITLE_LINE * (title.second.size - 1).coerceAtLeast(0)
            // The title is never the last thing on a page: it keeps its table header and one row with it.
            if (y + 40 + more + ROW * 2 > BOTTOM) newPage()
            y += 10
            rect(MARGIN, y, WIDTH, 18f + more, BLUE)
            title.second.forEachIndexed { i, line -> text(line, MARGIN + 8, y + 13 + TITLE_LINE * i, title.first) }
            y += 24 + more
            val columns = section.columns.size.coerceAtLeast(1)
            val weights = section.weights?.takeIf { it.size == columns && it.sum() > 0 } ?: List(columns) { 1.0 }
            if (section.rows.isEmpty()) {
                table(section.columns, weights, listOf(listOf(section.empty.orEmpty()) + List(columns - 1) { "" }), listOf("empty"), emptySet())
            } else {
                table(section.columns, weights, section.rows, section.tones, section.totalRows)
            }
            section.note?.takeIf(String::isNotEmpty)?.let { note ->
                val laid = laid(note, paint(8f, false, INK), WIDTH - 6)
                drawRow(Laid(listOf(laid), null), listOf(MARGIN)) {}
            }
            y += 8
        }

        private fun table(columns: List<String>, weights: List<Double>, rows: List<List<String>>, tones: List<String?>, totals: Set<Int>) {
            val sum = weights.sum()
            val widths = weights.map { (WIDTH * it / sum).toFloat() }
            val xs = widths.runningFold(MARGIN) { x, w -> x + w }
            fun room(from: Int, until: Int = from + 1) = (xs[until] - xs[from] - 6).coerceAtLeast(8f)
            val header = Laid(columns.mapIndexed { i, column -> laid(column, paint(7f, true, WHITE), room(i)) }, NAVY)
            drawRow(header, xs) {}
            // Stripes count drawn rows only, so a gap never moves them (web).
            var drawn = 0
            rows.forEachIndexed { index, row ->
                if (row.all(String::isEmpty)) {
                    y += GAP
                    return@forEachIndexed
                }
                drawn += 1
                val tone = tones.getOrNull(index)
                val warn = tone == "warn"
                val total = !warn && (tone == "total" || index in totals)
                val across = warn || tone == "good" || tone == "empty"
                val paint = paint(8f, warn || total, if (warn) AMBER_INK else if (total || tone == "good") GREEN else INK)
                val cells = row.mapIndexed { i, cell ->
                    // A check line runs across the cells after it that hold nothing.
                    val until = if (across && row.drop(i + 1).all(String::isEmpty)) columns.size else (i + 1).coerceAtMost(columns.size)
                    laid(cell, paint, room(i.coerceAtMost(columns.size - 1), until.coerceAtLeast(1)))
                }
                val back = if (warn) AMBER else if (total) GREEN_BACK else if (drawn % 2 == 0) STRIPE else null
                drawRow(Laid(cells, back), xs) { drawRow(header, xs) {} }
            }
        }

        /** Draws one row, its cells' lines under each other. [onNewPage] draws the table header again. */
        private fun drawRow(row: Laid, xs: List<Float>, onNewPage: () -> Unit) {
            val count = row.cells.maxOfOrNull { it.second.size }?.coerceAtLeast(1) ?: 1
            for (first in 0 until count step LINES_TOGETHER) {
                val shown = minOf(LINES_TOGETHER, count - first)
                val height = ROW + LINE * (shown - 1)
                if (y + height > BOTTOM) {
                    newPage()
                    onNewPage()
                }
                row.back?.let { rect(MARGIN, y, WIDTH, height, it) }
                row.cells.forEachIndexed { i, (paint, lines) ->
                    lines.drop(first).take(shown).forEachIndexed { n, line -> text(line, xs[i] + 3, y + LINE + LINE * n, paint) }
                }
                y += height
                rect(MARGIN, y - 0.4f, WIDTH, 0.4f, HAIRLINE)
            }
        }
    }
}
