package us.projectplanner.android.ui.pay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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

        private fun meta(value: Any?): TimesheetPdfMeta? {
            val cell = value as? JsonObject ?: return null
            return TimesheetPdfMeta(cell.str("label") ?: return null, cell.str("value") ?: return null)
        }

        fun from(answer: JsonObject?): TimesheetPdfPage? {
            val doc = answer ?: return null
            val metaRows = (doc["metaRows"] as? JsonArray)?.map { pair ->
                val cells = pair as? JsonArray ?: return null
                meta(cells.getOrNull(0)) to meta(cells.getOrNull(1))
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

/**
 * Draws a [TimesheetPdfPage] with Android's [PdfDocument]: the invoice family's look web draws
 * (`lib/timesheets/invoicePdf.ts` `INVOICE_PDF_STYLE`, rulebook 1.33.0): A4, a 28 pt margin, the navy title over the cyan
 * brand line and a navy rule, grey upper-case labels over navy values in two columns, a navy table header, hairline rows
 * whose project name and details wrap (never cut), a row taller than the page carried on with "(cont.)", the navy total
 * box and the notes. Layout only: nothing on the page is worked out here.
 */
object TimesheetPdf {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 28f
    private const val BOTTOM = PAGE_H - 40f
    private const val DETAILS_WIDTH = 370
    private const val NAVY = 0xFF0E1F33.toInt()
    private const val CYAN = 0xFF2BBBEF.toInt()
    private const val META_LABEL = 0xFF8A8A8F.toInt()
    private const val SLATE = 0xFF5C6B80.toInt()
    private const val HAIRLINE = 0xFFEDEDED.toInt()
    private const val TOTAL_BOX = 0xFF12263E.toInt()
    private const val MUTED = 0xFF4D4D4D.toInt()
    private const val CONTINUED = "(cont.)"

    private fun paint(size: Float, bold: Boolean, colour: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        color = colour
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    /** The PDF's bytes. */
    fun bytes(page: TimesheetPdfPage): ByteArray {
        val document = PdfDocument()
        try {
            Drawer(document).draw(page)
            return ByteArrayOutputStream().also(document::writeTo).toByteArray()
        } finally {
            document.close()
        }
    }

    /** The lines [text] wraps to at [width] (whole words; a word wider than the line breaks), as web's `wrapPdfText`. */
    private fun wrap(text: String, paint: TextPaint, width: Int): List<String> {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        return (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trimEnd() }
    }

    private class Drawer(private val document: PdfDocument) {
        private var number = 0
        private lateinit var current: PdfDocument.Page
        private val canvas: Canvas get() = current.canvas
        var y = MARGIN

        init { newPage() }

        private fun newPage() {
            number += 1
            current = document.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, number).create())
            y = MARGIN
        }

        private fun flush() {
            document.finishPage(current)
            newPage()
        }

        private fun ensure(need: Float) {
            if (y + need > BOTTOM) flush()
        }

        /** [text] with its baseline [fromTop] points from the top, cut with "…" to [maxWidth] when given (as web). */
        private fun text(text: String, x: Float, fromTop: Float, paint: TextPaint, maxWidth: Float? = null) {
            val shown = maxWidth?.let { TextUtils.ellipsize(text, paint, it, TextUtils.TruncateAt.END).toString() } ?: text
            canvas.drawText(shown, x, fromTop, paint)
        }

        private fun rect(x: Float, top: Float, w: Float, h: Float, colour: Int) {
            canvas.drawRect(x, top, x + w, top + h, Paint().apply { color = colour })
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
            val valuePaint = paint(12.5f, true, NAVY)
            for ((left, right) in page.metaRows) {
                left?.let { text(it.label.uppercase(), MARGIN, y, labelPaint); text(it.value, MARGIN, y + 14, valuePaint, col) }
                right?.let { text(it.label.uppercase(), MARGIN + col + 14, y, labelPaint); text(it.value, MARGIN + col + 14, y + 14, valuePaint, col) }
                y += 40
            }
            y += 8
            val header = paint(9.5f, true, 0xFFFFFFFF.toInt())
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
            text(page.totalLabel, MARGIN + 16, y + 28, paint(12f, true, 0xFFFFFFFF.toInt()))
            text(page.totalText, MARGIN + tableWidth - 90, y + 28, paint(14f, true, 0xFFFFFFFF.toInt()), 74f)
            y += 58
            if (page.notes.isNotEmpty()) {
                ensure(24f)
                text(page.notesTitle, MARGIN, y + 14, paint(12f, true, 0xFF000000.toInt()))
                y += 20
                val notePaint = paint(10f, false, MUTED)
                for (note in page.notes) {
                    ensure(20f)
                    text("• $note", MARGIN, y + 12, notePaint, tableWidth)
                    y += 20
                }
            }
            document.finishPage(current)
        }

        private fun row(row: TimesheetPdfRow, tableWidth: Float) {
            val namePaint = paint(11.5f, true, NAVY)
            val detailPaint = paint(9.5f, false, SLATE)
            val datePaint = paint(10.5f, true, NAVY)
            val jobPaint = paint(9.5f, false, SLATE)
            val names = wrap(row.name, namePaint, DETAILS_WIDTH)
            val details = wrap(row.details, detailPaint, DETAILS_WIDTH)
            val detailsOffset = 34 + 14 * (names.size - 1)
            val rowHeight = maxOf(50f, detailsOffset + 12f * (details.size - 1) + 16)
            ensure(minOf(rowHeight, BOTTOM - 60))
            val rowTop = y
            rect(MARGIN, y, tableWidth, 0.8f, HAIRLINE)
            text(row.date, MARGIN + 10, y + 18, datePaint)
            text(row.jobNumber, MARGIN + 10, y + 32, jobPaint, 70f)
            text(row.amountText, MARGIN + tableWidth - 64, y + 26, paint(11.5f, true, NAVY), 56f)
            var cursor = y + 18
            var continued = false
            fun place(value: String, paint: TextPaint, step: Float) {
                if (cursor + 4 > BOTTOM) {
                    flush()
                    continued = true
                    cursor = y + 18
                    text(row.date, MARGIN + 10, y + 18, datePaint, 70f)
                    text(row.jobNumber, MARGIN + 10, y + 32, jobPaint, 70f)
                    text(CONTINUED, MARGIN + 10, y + 45, jobPaint)
                }
                text(value, MARGIN + 84, cursor, paint)
                cursor += step
            }
            names.forEachIndexed { i, name -> place(name, namePaint, if (i == names.lastIndex) 16f else 14f) }
            details.forEach { place(it, detailPaint, 12f) }
            y = if (continued) cursor + 4 else rowTop + rowHeight
        }
    }
}
