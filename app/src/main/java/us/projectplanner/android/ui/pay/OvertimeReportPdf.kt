package us.projectplanner.android.ui.pay

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import us.projectplanner.android.R
import us.projectplanner.android.ui.pay.claims.ClaimReportPages
import us.projectplanner.android.ui.pay.claims.PdfPages
import java.io.File
import java.util.Locale

/**
 * One text as drawn (for tests): the words that can be read on the page, its box (left, top, width, height) and size.
 * [shown] is taken from the laid out lines, so a cut text would read short here.
 */
data class OvertimeReportPdfText(
    val page: Int, val shown: String, val x: Float, val y: Float, val width: Float, val height: Float, val size: Float,
)

/**
 * The overtime report PDF's own FileProvider (manifest authority `{applicationId}.overtimefiles`), reading only
 * `cache/overtime` (`res/xml/overtime_file_paths.xml`): the drawn PDF handed to the share sheet. No storage permission.
 */
class OvertimeReportFileProvider : FileProvider(R.xml.overtime_file_paths)

/**
 * Draws the overtime report with Android's [PdfDocument] (owner Q33), the twin of iOS `OvertimeReportPDFBuilder`
 * (`OvertimeReportPDFLayout.swift`): navy title with "Project Planner" under it, the company's logo and name at the top
 * right (RULEBOOK §29.1), rule, the company / name / generated / period values under their captions, a navy table
 * header repeated after each page break, hairline rows, the navy total box, the footer and page numbers. Every text is
 * the rulebook's `overtimeReportRows` or its captions and page labels; no date, job, figure or total is worked out here.
 * Every text is whole, never cut with "…" (coordinator, 24 Dec): a table cell wraps and its row grows, and a text with a
 * box of its own (company, name, period, total…) wraps inside it and is drawn smaller until it fits.
 */
object OvertimeReportPdf {
    private const val NAVY = 0xFF0E1F33.toInt()
    private const val SLATE = 0xFF5C6B80.toInt()
    private const val HAIRLINE = 0xFFEDEDED.toInt()
    private const val TOTAL_LABEL = 0xFF9EB8D1.toInt()
    private const val DECLINED = 0xFF993326.toInt()
    private const val BANNER = 0xFFFFF2D9.toInt()
    private const val GREY = 0xFF808080.toInt()
    private const val DARK_GREY = 0xFF555555.toInt()
    private const val ROW_PADDING = 9f

    private fun paint(size: Float, bold: Boolean, colour: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        color = colour
        typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private val dayPaint = paint(10.5f, true, NAVY)
    private val jobPaint = paint(10.5f, true, NAVY)
    private val timePaint = paint(10f, false, SLATE)
    private val overtimePaint = paint(10.5f, true, NAVY)
    private val notePaint = paint(9.5f, true, DECLINED)

    /** The folder the share sheet may read ([OvertimeReportFileProvider]). */
    fun folder(context: Context): File = File(context.cacheDir, "overtime").apply { mkdirs() }

    /**
     * Writes the report to [file], in a folder of its own under [folder] ([OvertimeReportMaker]). Earlier files are left
     * alone (a share sheet may still be reading one); [clean] removes old ones when the page next opens.
     */
    fun write(file: File, content: OvertimeReportContent, frame: OvertimeReportFrame): File {
        val document = PdfDocument()
        try {
            var page: PdfDocument.Page? = null
            drawPages(content, frame) { number ->
                page?.let(document::finishPage)
                document.startPage(PdfDocument.PageInfo.Builder(OvertimeReportLayout.PAGE_WIDTH, OvertimeReportLayout.PAGE_HEIGHT, number).create()).also { page = it }.canvas
            }
            page?.let(document::finishPage)
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        return file
    }

    /**
     * Removes PDFs older than ten minutes (called when the page opens, also after a rotation): a share sheet may still be
     * reading a newer one.
     */
    fun clean(context: Context, nowMs: Long = System.currentTimeMillis()) {
        File(context.cacheDir, "overtime").listFiles()?.filter { nowMs - it.lastModified() > CLEAN_AFTER_MS }?.forEach { it.deleteRecursively() }
    }

    private const val CLEAN_AFTER_MS = 10 * 60 * 1000L

    /** The share sheet with a read-only copy of [file] (iOS `HSDocumentActivityView`). */
    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.overtimefiles", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // No app can take it: nothing happens, as iOS's share sheet with no targets.
        }
    }

    /** Draws [content] on the canvases [page] gives for page 1, 2, … and returns every text drawn. */
    internal fun drawPages(content: OvertimeReportContent, frame: OvertimeReportFrame, page: (number: Int) -> Canvas): List<OvertimeReportPdfText> =
        Drawer(frame, page).apply { draw(content) }.texts

    /** How many pages [content] takes under a heading with [brand] (for "Page 1 of 2"). */
    fun pageCount(content: OvertimeReportContent, brand: PayReportBrand?): Int = pagination(content, content.rows.map(::rowHeight), brand).pageCount

    private fun pagination(content: OvertimeReportContent, heights: List<Float>, brand: PayReportBrand?): OvertimeReportPagination =
        OvertimeReportLayout.paginate(heights, headerBottom(content, brand), OvertimeReportLayout.continuationTableTop, OvertimeReportLayout.contentBottom)

    /** Where the first page's table starts: the title, the rule, two rows of values (40 each) and the out-of-date note, as iOS. */
    private fun headerBottom(content: OvertimeReportContent, brand: PayReportBrand?): Float =
        OvertimeReportLayout.MARGIN + ruleTop(brand) + 12 + 80 + 14 + bannerHeight(content)

    private fun bannerHeight(content: OvertimeReportContent): Float =
        if (content.outOfDateNote.isEmpty()) 0f else OvertimeReportLayout.OUT_OF_DATE_BANNER_HEIGHT

    /** The rule under the title, below its top: 56 as iOS, more when the company's name takes more lines than that. */
    private fun ruleTop(brand: PayReportBrand?): Float = maxOf(56f, brandTop(brand) + (brand?.row?.height ?: 0f) + 8)

    /** The company's row, centred on the title's capitals (iOS `DocumentBrandRow.layout`), below the title's top. */
    private fun brandTop(brand: PayReportBrand?): Float {
        val title = paint(TITLE_SIZE, true, NAVY)
        val capitals = Rect().also { title.getTextBounds("H", 0, 1, it) }.height()
        return maxOf(0f, -title.fontMetrics.ascent - capitals / 2f - (brand?.row?.height ?: 0f) / 2)
    }

    private const val TITLE_SIZE = 31f
    private const val VALUE_HEIGHT = 27f

    private fun cellWidth(column: Int): Float = OvertimeReportLayout.columnWidths[column] - OvertimeReportLayout.CELL_PADDING * 2

    private fun rowHeight(row: OvertimeReportTableRow): Float {
        val job = row.job.ifEmpty { "—" }
        val jobHeight = height(job, jobPaint, cellWidth(1)) + if (row.note.isEmpty()) 0f else 2 + height(row.note, notePaint, cellWidth(1))
        val content = maxOf(
            height(row.day, dayPaint, cellWidth(0)),
            jobHeight,
            height(row.time.ifEmpty { "—" }, timePaint, cellWidth(2)),
            height(row.overtime, overtimePaint, cellWidth(3)),
        )
        return maxOf(30f, content + ROW_PADDING * 2)
    }

    private fun build(text: String, paint: TextPaint, width: Float, align: Layout.Alignment): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(width.toInt(), 1))
            .setAlignment(align)
            .setIncludePad(false)
            .build()

    private fun height(text: String, paint: TextPaint, width: Float): Float =
        build(text.ifEmpty { " " }, paint, width, Layout.Alignment.ALIGN_NORMAL).height.toFloat()

    /**
     * [paint], drawn smaller until [text] fits a box of [width] × [height] on as many lines as that takes, with no word
     * broken across two lines (a long name or a large total is whole, never cut).
     */
    private fun fitted(text: String, paint: TextPaint, width: Float, height: Float): TextPaint {
        var fit = paint
        fun holds() = text.split(' ', '\n').maxOf { fit.measureText(it) } <= width.toInt() && height(text, fit, width) <= height
        while (fit.textSize > 1f && !holds()) fit = TextPaint(fit).apply { textSize = fit.textSize * 0.96f }
        return fit
    }

    private class Drawer(private val frame: OvertimeReportFrame, private val newPage: (Int) -> Canvas) {
        val texts = mutableListOf<OvertimeReportPdfText>()
        private var page = 0
        private lateinit var canvas: Canvas

        fun draw(content: OvertimeReportContent) {
            val layout = OvertimeReportLayout
            val margin = layout.MARGIN
            val width = layout.contentWidth
            val banner = bannerHeight(content)
            val headerBottom = headerBottom(content, frame.brand)
            val heights = content.rows.map(::rowHeight)
            val pagination = pagination(content, heights, frame.brand)
            pagination.pages.forEachIndexed { pageIndex, rowIndices ->
                page = pageIndex + 1
                canvas = newPage(page)
                var y: Float
                if (pageIndex == 0) {
                    drawTitleBlock(content, margin, margin, width)
                    if (content.outOfDateNote.isNotEmpty()) drawOutOfDate(content.outOfDateNote, headerBottom - banner - 6, margin, width)
                    y = headerBottom
                } else {
                    val heading = listOf(content.title, content.personName, content.period).filter(String::isNotEmpty).joinToString(" · ")
                    boxed(heading, margin, margin, width, layout.continuationTableTop - margin - 4, paint(10f, true, SLATE))
                    y = layout.continuationTableTop
                }
                if (pageIndex == 0 || rowIndices.isNotEmpty()) {
                    drawTableHeader(content.columns, y, margin, width)
                    y += layout.TABLE_HEADER_HEIGHT
                }
                if (pageIndex == 0 && content.rows.isEmpty()) {
                    text(content.emptyMessage, margin + 10, y + 8, width - 20, paint(11f, false, DARK_GREY))
                    y += layout.EMPTY_STATE_HEIGHT
                }
                for (index in rowIndices) {
                    drawRow(content.rows[index], y, margin)
                    y += heights[index]
                }
                if (pageIndex == pagination.totalsPage) {
                    if (rowIndices.isNotEmpty() || pageIndex == 0) fill(RectF(margin, y, margin + width, y + 0.8f), HAIRLINE)
                    val top = if (rowIndices.isEmpty() && pageIndex > 0) y else y + layout.TOTALS_GAP
                    drawTotal(content, RectF(margin, top, margin + width, top + layout.TOTALS_HEIGHT))
                }
                drawFooter(content, frame.pageLabels.getOrNull(pageIndex).orEmpty(), width)
            }
        }

        private fun drawTitleBlock(content: OvertimeReportContent, x: Float, y: Float, width: Float) {
            frame.brand?.draw(canvas, y + brandTop(frame.brand), x + width, NAVY)?.forEach { (line, box) ->
                texts += OvertimeReportPdfText(page, line, box.left, box.top, box.width(), box.height(), box.height())
            }
            val titleWidth = frame.brand?.let { it.left - x - 16 } ?: width
            boxed(content.title, x, y, titleWidth, 38f, paint(TITLE_SIZE, true, NAVY))
            boxed(ClaimReportPages.PRODUCT_NAME, x, y + 38, titleWidth, 14f, paint(10f, true, PdfPages.CYAN))
            val lineY = y + ruleTop(frame.brand)
            fill(RectF(x, lineY, x + width, lineY + 1.6f), NAVY)
            val top = lineY + 12
            val column = (width - 14) / 2
            val right = x + column + 14
            val value = paint(12.5f, true, NAVY)
            val label = paint(9f, true, GREY)
            fun meta(caption: String, shown: String, left: Float, at: Float) {
                boxed(caption.uppercase(Locale.ROOT), left, at, column, 12f, label)
                boxed(shown.ifEmpty { "—" }, left, at + 12, column, VALUE_HEIGHT, value)
            }
            meta(frame.captions.company, content.companyName, x, top)
            meta(frame.captions.name, content.personName, right, top)
            meta(frame.captions.generated, content.generated, x, top + 40)
            meta(frame.captions.period, content.period, right, top + 40)
        }

        private fun drawOutOfDate(note: String, y: Float, x: Float, width: Float) {
            val rect = RectF(x, y, x + width, y + OvertimeReportLayout.OUT_OF_DATE_BANNER_HEIGHT - 6)
            canvas.drawRoundRect(rect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BANNER })
            boxed(note, rect.left + 10, rect.top + 5, rect.width() - 20, rect.height() - 8, notePaint)
        }

        private fun drawTableHeader(columns: List<String>, y: Float, x: Float, width: Float) {
            fill(RectF(x, y, x + width, y + OvertimeReportLayout.TABLE_HEADER_HEIGHT), NAVY)
            val header = paint(9.5f, true, 0xFFFFFFFF.toInt())
            var left = x
            OvertimeReportLayout.columnWidths.forEachIndexed { i, columnWidth ->
                if (i >= columns.size) return
                val align = if (i == columns.size - 1) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
                boxed(columns[i], left + OvertimeReportLayout.CELL_PADDING, y + 7, cellWidth(i), OvertimeReportLayout.TABLE_HEADER_HEIGHT - 9, header, align)
                left += columnWidth
            }
        }

        private fun drawRow(row: OvertimeReportTableRow, y: Float, x: Float) {
            fill(RectF(x, y, x + OvertimeReportLayout.contentWidth, y + 0.8f), HAIRLINE)
            val pad = OvertimeReportLayout.CELL_PADDING
            val top = y + ROW_PADDING
            val lefts = OvertimeReportLayout.columnWidths.runningFold(x) { acc, w -> acc + w }
            text(row.day, lefts[0] + pad, top, cellWidth(0), dayPaint)
            val job = row.job.ifEmpty { "—" }
            text(job, lefts[1] + pad, top, cellWidth(1), jobPaint)
            if (row.note.isNotEmpty()) text(row.note, lefts[1] + pad, top + height(job, jobPaint, cellWidth(1)) + 2, cellWidth(1), notePaint)
            text(row.time.ifEmpty { "—" }, lefts[2] + pad, top, cellWidth(2), timePaint)
            val overtime = if (row.declined) paint(10.5f, true, DECLINED) else overtimePaint
            text(row.overtime, lefts[3] + pad, top, cellWidth(3), overtime, Layout.Alignment.ALIGN_OPPOSITE)
        }

        private fun drawTotal(content: OvertimeReportContent, rect: RectF) {
            val box = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(rect.left, rect.centerY(), rect.right, rect.centerY(), 0xFF12263E.toInt(), 0xFF0A1527.toInt(), Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(rect, 12f, 12f, box)
            // The label takes the left of the box and the total the rest, so neither runs into the other.
            val split = rect.width() * 0.4f
            boxed(content.totalLabel, rect.left + 14, rect.top + 16, split - 14, rect.height() - 20, paint(11f, false, TOTAL_LABEL))
            boxed(content.totalValue, rect.left + split + 8, rect.top + 11, rect.width() - split - 22, rect.height() - 16, paint(20f, true, 0xFFFFFFFF.toInt()), Layout.Alignment.ALIGN_OPPOSITE)
        }

        private fun drawFooter(content: OvertimeReportContent, pageLabel: String, width: Float) {
            val margin = OvertimeReportLayout.MARGIN
            val y = OvertimeReportLayout.PAGE_HEIGHT - margin - 12
            fill(RectF(margin, y - 6, margin + width, y - 5.2f), HAIRLINE)
            boxed(content.footer, margin, y, width * 0.7f, FOOTER_HEIGHT, paint(8.5f, false, GREY))
            boxed(pageLabel, margin + width * 0.7f, y, width * 0.3f, FOOTER_HEIGHT, paint(8.5f, true, GREY), Layout.Alignment.ALIGN_OPPOSITE)
        }

        private fun fill(rect: RectF, colour: Int) = canvas.drawRect(rect, Paint().apply { color = colour })

        /** [text] whole inside a box: it wraps, and is drawn smaller until it fits ([fitted]). */
        private fun boxed(text: String, x: Float, y: Float, width: Float, height: Float, paint: TextPaint, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) =
            text(text, x, y, width, fitted(text, paint, width, height), align)

        /** [text] whole, on as many lines as it needs. */
        private fun text(text: String, x: Float, y: Float, width: Float, paint: TextPaint, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) {
            if (text.isEmpty()) return
            val layout = build(text, paint, width, align)
            canvas.save()
            canvas.translate(x, y)
            layout.draw(canvas)
            canvas.restore()
            val shown = (0 until layout.lineCount).joinToString("") { line ->
                val start = layout.getLineStart(line)
                val cut = layout.getEllipsisCount(line)
                if (cut > 0) text.substring(start, start + layout.getEllipsisStart(line)) + "…" else text.substring(start, layout.getLineEnd(line))
            }
            texts += OvertimeReportPdfText(page, shown, x, y, width, layout.height.toFloat(), paint.textSize)
        }
    }

    private const val FOOTER_HEIGHT = 22f
}
