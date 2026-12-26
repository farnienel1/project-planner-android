package us.projectplanner.android.ui.pay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.ui.pdf.asWritten
import java.io.ByteArrayOutputStream

/** One meta cell of the page (`timesheetDocument`'s `metaRows`: label and value). */
data class TimesheetPdfMeta(val label: String, val value: String)

/** One row of the table (`timesheetDocument`'s `rows`). */
data class TimesheetPdfRow(val date: String, val jobNumber: String, val name: String, val details: String, val amountText: String)

/**
 * The page as `timesheetDocument` answers it (RULEBOOK §8 1.142.0): every word, row and figure is the rule's; this is
 * only its shape for drawing. [from] is null when the answer is not that shape (no answer is never a page).
 */
data class TimesheetPdfPage(
    val title: String,
    val brand: String,
    val metaRows: List<Pair<TimesheetPdfMeta?, TimesheetPdfMeta?>>,
    val columns: List<String>,
    val rows: List<TimesheetPdfRow>,
    val emptyMessage: String,
    val totalLabel: String,
    val totalText: String,
    val notesTitle: String,
    val notes: List<String>,
) {
    companion object {
        private fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

        fun from(answer: JsonObject?): TimesheetPdfPage? {
            val doc = answer ?: return null
            // Each row is one or two cells; a cell is JSON null (empty) or `{ label, value }`. Any other shape is no page.
            val metaRows = (doc["metaRows"] as? JsonArray)?.map { pair ->
                val cells = pair as? JsonArray ?: return null
                if (cells.isEmpty() || cells.size > 2) return null
                val read = cells.map { cell ->
                    when (cell) {
                        is JsonNull -> null
                        is JsonObject -> TimesheetPdfMeta(cell.str("label") ?: return null, cell.str("value") ?: return null)
                        else -> return null
                    }
                }
                read[0] to read.getOrNull(1)
            } ?: return null
            val columns = (doc["columns"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null } ?: return null
            if (columns.size != 3) return null
            val rows = (doc["rows"] as? JsonArray)?.map { raw ->
                val row = raw as? JsonObject ?: return null
                TimesheetPdfRow(
                    row.str("date") ?: return null, row.str("jobNumber") ?: return null, row.str("name") ?: return null,
                    row.str("details") ?: return null, row.str("amountText") ?: return null,
                )
            } ?: return null
            val notes = (doc["notes"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null } ?: return null
            return TimesheetPdfPage(
                title = doc.str("title") ?: return null,
                brand = doc.str("brand") ?: return null,
                metaRows = metaRows,
                columns = columns,
                rows = rows,
                emptyMessage = doc.str("emptyMessage") ?: return null,
                totalLabel = doc.str("totalLabel") ?: return null,
                totalText = doc.str("totalText") ?: return null,
                notesTitle = doc.str("notesTitle") ?: return null,
                notes = notes,
            )
        }
    }
}

/** One text the drawer put on a page (for tests): its words, page (from 1), left edge, baseline, size and drawn width. */
data class TimesheetPdfText(val page: Int, val text: String, val x: Float, val baseline: Float, val size: Float, val width: Float)

/** A drawn PDF: its bytes and every text on it, in drawing order. */
class TimesheetPdfDrawn(val bytes: ByteArray, val texts: List<TimesheetPdfText>)

/**
 * Draws a [TimesheetPdfPage] with Android's [PdfDocument]: the invoice family's look web draws
 * (`lib/timesheets/invoicePdf.ts` `INVOICE_PDF_STYLE`, rulebook 1.33.0): A4, a 28 pt margin, the navy title over the cyan
 * brand line and a navy rule, grey upper-case labels over navy values in two columns, a navy table header, hairline rows
 * whose project name and details wrap, a row taller than the page carried on with "(cont.)", the navy total box and the
 * notes. Money is never shortened: a row's amount and the total sit at the table's inner right edge and are drawn smaller
 * until they fit; a value under a label wraps to two lines (as the iPhone's 30 pt box), smaller if it needs to, and the
 * notes wrap. Nothing is cut with "…": a long job number wraps under the date and its row grows, and a long date is drawn
 * smaller (web cuts both). Layout only: nothing on the page is worked out here.
 */
object TimesheetPdf {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 28f
    private const val BOTTOM = PAGE_H - 40f
    private const val DETAILS_X = MARGIN + 84
    private const val DETAILS_WIDTH = 370
    /** The date and the job number's room under "Date / Project", and the job number's line height. */
    private const val JOB_WIDTH = 70
    private const val JOB_LINE = 11f
    private const val NAVY = 0xFF0E1F33.toInt()
    private const val CYAN = 0xFF2BBBEF.toInt()
    private const val META_LABEL = 0xFF8A8A8F.toInt()
    private const val SLATE = 0xFF5C6B80.toInt()
    private const val HAIRLINE = 0xFFEDEDED.toInt()
    private const val TOTAL_BOX = 0xFF12263E.toInt()
    private const val MUTED = 0xFF4D4D4D.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val CONTINUED = "(cont.)"

    private fun paint(size: Float, bold: Boolean, colour: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        color = colour
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    /** [paint], drawn smaller when [text] is wider than [maxWidth], so the whole text fits. */
    private fun fitted(text: String, paint: TextPaint, maxWidth: Float): TextPaint {
        var fit = paint
        while (fit.measureText(text) > maxWidth && fit.textSize > 1f) {
            fit = TextPaint(fit).apply { textSize = fit.textSize * minOf(0.98f, maxWidth / fit.measureText(text)) }
        }
        return fit
    }

    /** The PDF's bytes. */
    fun bytes(page: TimesheetPdfPage): ByteArray = draw(page).bytes

    /** The PDF and every text drawn on it. [after] puts more pages behind it (the document, and how many it has). */
    fun draw(page: TimesheetPdfPage, after: (PdfDocument, Int) -> Unit = { _, _ -> }): TimesheetPdfDrawn {
        val document = PdfDocument()
        try {
            var current: PdfDocument.Page? = null
            var pages = 0
            val texts = drawPages(page) { number ->
                current?.let(document::finishPage)
                pages = number
                document.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, number).create()).also { current = it }.canvas
            }
            current?.let(document::finishPage)
            after(document, pages)
            return TimesheetPdfDrawn(ByteArrayOutputStream().also(document::writeTo).toByteArray(), texts)
        } finally {
            // A failure to close never hides the error that stopped the drawing.
            runCatching { document.close() }
        }
    }

    /** Draws [page] on the canvases [canvas] gives for page 1, 2, … and returns every text drawn. */
    internal fun drawPages(page: TimesheetPdfPage, canvas: (number: Int) -> Canvas): List<TimesheetPdfText> =
        Drawer(canvas).apply { draw(page) }.texts

    /** The lines [text] wraps to at [width] (whole words; a word wider than the line breaks), as web's `wrapPdfText`. */
    private fun wrap(text: String, paint: TextPaint, width: Int): List<String> {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        return (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trimEnd() }
    }

    private class Drawer(private val canvasFor: (Int) -> Canvas) {
        val texts = mutableListOf<TimesheetPdfText>()
        private var number = 0
        private lateinit var canvas: Canvas
        var y = MARGIN

        init { newPage() }

        private fun newPage() {
            number += 1
            canvas = canvasFor(number)
            y = MARGIN
        }

        private fun flush() = newPage()

        private fun ensure(need: Float) {
            if (y + need > BOTTOM) flush()
        }

        /** [text] with its baseline [fromTop] points from the top. */
        private fun text(text: String, x: Float, fromTop: Float, paint: TextPaint) {
            canvas.drawText(asWritten(text), x, fromTop, paint)
            texts += TimesheetPdfText(number, text, x, fromTop, paint.textSize, paint.measureText(text))
        }

        /** Money: whole, ending at [right], drawn smaller until it is no wider than [maxWidth]. */
        private fun rightAligned(text: String, right: Float, fromTop: Float, paint: TextPaint, maxWidth: Float) {
            val fit = fitted(text, paint, maxWidth)
            text(text, right - fit.measureText(text), fromTop, fit)
        }

        /**
         * A value under its label, its first baseline at [fromTop]: two lines at most at 12.5 pt, smaller when two do not
         * hold it, and more lines only when even 8 pt does not. Returns how far below [fromTop] its last baseline is.
         */
        private fun metaValue(value: String, x: Float, fromTop: Float, width: Float): Float {
            var paint = paint(12.5f, true, NAVY)
            var lines = wrap(value, paint, width.toInt())
            while (lines.size > 2 && paint.textSize > 8f) {
                paint = TextPaint(paint).apply { textSize = maxOf(8f, textSize - 0.5f) }
                lines = wrap(value, paint, width.toInt())
            }
            val step = paint.textSize * 1.2f
            lines.forEachIndexed { i, line -> text(line, x, fromTop + step * i, paint) }
            return step * (lines.size - 1)
        }

        fun draw(page: TimesheetPdfPage) {
            val tableWidth = PAGE_W - MARGIN * 2
            y += 31
            text(page.title, MARGIN, y, paint(31f, true, NAVY))
            y += 14
            text(page.brand, MARGIN, y, paint(10f, true, CYAN))
            y += 12
            rect(MARGIN, y - 1.6f, tableWidth, 1.6f, NAVY)
            y += 16
            val col = (tableWidth - 14) / 2
            val labelPaint = paint(9f, true, META_LABEL)
            for ((left, right) in page.metaRows) {
                var below = 0f
                left?.let { text(it.label.uppercase(), MARGIN, y, labelPaint); below = maxOf(below, metaValue(it.value, MARGIN, y + 14, col)) }
                right?.let { text(it.label.uppercase(), MARGIN + col + 14, y, labelPaint); below = maxOf(below, metaValue(it.value, MARGIN + col + 14, y + 14, col)) }
                y += 40 + if (below > 0f) below - 11f else 0f
            }
            y += 8
            val header = paint(9.5f, true, WHITE)
            rect(MARGIN, y, tableWidth, 24f, NAVY)
            text(page.columns[0], MARGIN + 10, y + 16, header)
            text(page.columns[1], MARGIN + 156, y + 16, header)
            text(page.columns[2], MARGIN + tableWidth - 54, y + 16, header)
            y += 24
            if (page.rows.isEmpty()) {
                y += 12
                text(page.emptyMessage, MARGIN, y + 12, paint(11f, false, MUTED))
                y += 24
            } else {
                page.rows.forEach { row(it, tableWidth) }
            }
            y += 12
            ensure(46f)
            rect(MARGIN, y, tableWidth, 46f, TOTAL_BOX)
            val totalLabel = paint(12f, true, WHITE)
            text(page.totalLabel, MARGIN + 16, y + 28, totalLabel)
            val totalRight = MARGIN + tableWidth - 16
            rightAligned(page.totalText, totalRight, y + 28, paint(14f, true, WHITE), totalRight - (MARGIN + 16 + totalLabel.measureText(page.totalLabel) + 16))
            y += 58
            if (page.notes.isNotEmpty()) {
                val notePaint = paint(10f, false, MUTED)
                val notes = page.notes.map { wrap("• $it", notePaint, tableWidth.toInt()) }
                // The heading and the first note stay together (iOS `drawRateNotes`); a note longer than a page still carries on.
                ensure(20f + 14 * notes.first().size + 2)
                text(page.notesTitle, MARGIN, y + 14, paint(12f, true, 0xFF000000.toInt()))
                y += 20
                for (note in notes) {
                    for (line in note) {
                        ensure(16f)
                        text(line, MARGIN, y + 12, notePaint)
                        y += 14
                    }
                    y += 6
                }
            }
        }

        private fun rect(x: Float, top: Float, w: Float, h: Float, colour: Int) {
            canvas.drawRect(x, top, x + w, top + h, Paint().apply { color = colour })
        }

        private fun row(row: TimesheetPdfRow, tableWidth: Float) {
            val namePaint = paint(11.5f, true, NAVY)
            val detailPaint = paint(9.5f, false, SLATE)
            val datePaint = paint(10.5f, true, NAVY)
            val jobPaint = paint(9.5f, false, SLATE)
            val names = wrap(row.name, namePaint, DETAILS_WIDTH)
            val details = wrap(row.details, detailPaint, DETAILS_WIDTH)
            val jobs = wrap(row.jobNumber, jobPaint, JOB_WIDTH)
            val jobsMore = JOB_LINE * (jobs.size - 1).coerceAtLeast(0)
            val detailsOffset = 34 + 14 * (names.size - 1)
            val rowHeight = maxOf(50f + jobsMore, detailsOffset + 12f * (details.size - 1) + 16)
            ensure(minOf(rowHeight, BOTTOM - 60))
            val rowTop = y
            rect(MARGIN, y, tableWidth, 0.8f, HAIRLINE)
            fun dateAndJob() {
                text(row.date, MARGIN + 10, y + 18, fitted(row.date, datePaint, JOB_WIDTH.toFloat()))
                jobs.forEachIndexed { i, line -> text(line, MARGIN + 10, y + 32 + JOB_LINE * i, jobPaint) }
            }
            dateAndJob()
            // From 10 pt after the details to 8 pt inside the table's right edge.
            val amountRight = MARGIN + tableWidth - 8
            rightAligned(row.amountText, amountRight, y + 26, paint(11.5f, true, NAVY), amountRight - (DETAILS_X + DETAILS_WIDTH + 10))
            var cursor = y + 18
            var continuedTop: Float? = null
            fun place(value: String, paint: TextPaint, step: Float) {
                if (cursor + 4 > BOTTOM) {
                    flush()
                    continuedTop = y
                    cursor = y + 18
                    dateAndJob()
                    text(CONTINUED, MARGIN + 10, y + 45 + jobsMore, jobPaint)
                }
                text(value, DETAILS_X, cursor, paint)
                cursor += step
            }
            names.forEachIndexed { i, name -> place(name, namePaint, if (i == names.lastIndex) 16f else 14f) }
            details.forEach { place(it, detailPaint, 12f) }
            // A continued row ends below its "(cont.)" too, so the next row never starts on top of it.
            y = continuedTop?.let { maxOf(cursor + 4, it + 50f + jobsMore) } ?: (rowTop + rowHeight)
        }
    }
}
