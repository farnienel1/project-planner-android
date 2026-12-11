package us.projectplanner.android.ui.pay

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import us.projectplanner.android.R
import java.io.File

/**
 * The overtime report PDF's own FileProvider (manifest authority `{applicationId}.overtimefiles`), reading only
 * `cache/overtime` (`res/xml/overtime_file_paths.xml`): the drawn PDF handed to the share sheet. No storage permission.
 */
class OvertimeReportFileProvider : FileProvider(R.xml.overtime_file_paths)

/**
 * Draws the overtime report with Android's [PdfDocument] (owner Q33), the twin of iOS `OvertimeReportPDFBuilder`
 * (`OvertimeReportPDFLayout.swift`): navy title, rule, the company / person / generated / period values, a navy table
 * header repeated after each page break, hairline rows, the navy total box, the footer and page numbers. Every text is
 * the rulebook's `overtimeReportRows`; no date, job, figure or total is worked out here. Not drawn (known issue #72,
 * P97): the company logo, the "Project Planner" line and the "COMPANY / NAME / GENERATED / PERIOD" captions, which iOS
 * writes in Swift.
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

    /**
     * Writes `cache/overtime/{fileName}` and returns the file. Earlier files are left alone (a share sheet may still be
     * reading one); [clean] removes old ones when the page next opens.
     */
    fun write(context: Context, content: OvertimeReportContent, fileName: String): File {
        val dir = File(context.cacheDir, "overtime").apply { mkdirs() }
        val file = File(dir, fileName)
        val document = PdfDocument()
        try {
            draw(document, content)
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
        File(context.cacheDir, "overtime").listFiles()?.filter { nowMs - it.lastModified() > CLEAN_AFTER_MS }?.forEach { it.delete() }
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

    private fun draw(document: PdfDocument, content: OvertimeReportContent) {
        val layout = OvertimeReportLayout
        val margin = layout.MARGIN
        val width = layout.contentWidth
        val banner = if (content.outOfDateNote.isEmpty()) 0f else layout.OUT_OF_DATE_BANNER_HEIGHT
        val headerBottom = TITLE_BLOCK_HEIGHT + margin + 14 + banner
        val heights = content.rows.map(::rowHeight)
        val pagination = layout.paginate(heights, headerBottom, layout.continuationTableTop, layout.contentBottom)
        pagination.pages.forEachIndexed { pageIndex, rowIndices ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(OvertimeReportLayout.PAGE_WIDTH, OvertimeReportLayout.PAGE_HEIGHT, pageIndex + 1).create())
            val canvas = page.canvas
            var y: Float
            if (pageIndex == 0) {
                drawTitleBlock(canvas, content, margin, margin, width)
                if (content.outOfDateNote.isNotEmpty()) drawOutOfDate(canvas, content.outOfDateNote, headerBottom - banner - 6, margin, width)
                y = headerBottom
            } else {
                val heading = listOf(content.title, content.personName, content.period).filter(String::isNotEmpty).joinToString(" · ")
                text(canvas, heading, margin, margin, width, paint(10f, true, SLATE), lines = 1)
                y = layout.continuationTableTop
            }
            if (pageIndex == 0 || rowIndices.isNotEmpty()) {
                drawTableHeader(canvas, content.columns, y, margin, width)
                y += layout.TABLE_HEADER_HEIGHT
            }
            if (pageIndex == 0 && content.rows.isEmpty()) {
                text(canvas, content.emptyMessage, margin + 10, y + 8, width - 20, paint(11f, false, DARK_GREY))
                y += layout.EMPTY_STATE_HEIGHT
            }
            for (index in rowIndices) {
                drawRow(canvas, content.rows[index], y, margin, heights[index])
                y += heights[index]
            }
            if (pageIndex == pagination.totalsPage) {
                if (rowIndices.isNotEmpty() || pageIndex == 0) fill(canvas, RectF(margin, y, margin + width, y + 0.8f), HAIRLINE)
                val top = if (rowIndices.isEmpty() && pageIndex > 0) y else y + layout.TOTALS_GAP
                drawTotal(canvas, content, RectF(margin, top, margin + width, top + layout.TOTALS_HEIGHT))
            }
            drawFooter(canvas, content, pageIndex, pagination.pageCount, width)
            document.finishPage(page)
        }
    }

    // Title 56 + rule + two value rows (40 each) + spacing, as iOS `titleBlockHeight`.
    private const val TITLE_BLOCK_HEIGHT = 56f + 12f + 80f

    private fun drawTitleBlock(canvas: Canvas, content: OvertimeReportContent, x: Float, y: Float, width: Float) {
        val brandWidth = width / 2
        if (content.companyName.isNotEmpty()) {
            text(canvas, content.companyName, x + width - brandWidth, y + 8, brandWidth, paint(12f, true, NAVY), Layout.Alignment.ALIGN_OPPOSITE, lines = 1)
        }
        text(canvas, content.title, x, y, width - brandWidth - 16, paint(31f, true, NAVY), lines = 1)
        val lineY = y + 56
        fill(canvas, RectF(x, lineY, x + width, lineY + 1.6f), NAVY)
        val top = lineY + 12
        val column = (width - 14) / 2
        val right = x + column + 14
        val value = paint(12.5f, true, NAVY)
        fun meta(shown: String, left: Float, at: Float) = text(canvas, shown.ifEmpty { "—" }, left, at + 12, column, value, lines = 1)
        meta(content.companyName, x, top)
        meta(content.personName, right, top)
        meta(content.generated, x, top + 40)
        meta(content.period, right, top + 40)
    }

    private fun drawOutOfDate(canvas: Canvas, note: String, y: Float, x: Float, width: Float) {
        val rect = RectF(x, y, x + width, y + OvertimeReportLayout.OUT_OF_DATE_BANNER_HEIGHT - 6)
        canvas.drawRoundRect(rect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BANNER })
        text(canvas, note, rect.left + 10, rect.top + 5, rect.width() - 20, notePaint, lines = 1)
    }

    private fun drawTableHeader(canvas: Canvas, columns: List<String>, y: Float, x: Float, width: Float) {
        fill(canvas, RectF(x, y, x + width, y + OvertimeReportLayout.TABLE_HEADER_HEIGHT), NAVY)
        val header = paint(9.5f, true, 0xFFFFFFFF.toInt())
        var left = x
        OvertimeReportLayout.columnWidths.forEachIndexed { i, columnWidth ->
            if (i >= columns.size) return
            val align = if (i == columns.size - 1) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
            text(canvas, columns[i], left + OvertimeReportLayout.CELL_PADDING, y + 7, columnWidth - OvertimeReportLayout.CELL_PADDING * 2, header, align, lines = 1)
            left += columnWidth
        }
    }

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

    private fun drawRow(canvas: Canvas, row: OvertimeReportTableRow, y: Float, x: Float, height: Float) {
        fill(canvas, RectF(x, y, x + OvertimeReportLayout.contentWidth, y + 0.8f), HAIRLINE)
        val pad = OvertimeReportLayout.CELL_PADDING
        val top = y + ROW_PADDING
        val lefts = OvertimeReportLayout.columnWidths.runningFold(x) { acc, w -> acc + w }
        text(canvas, row.day, lefts[0] + pad, top, cellWidth(0), dayPaint)
        val job = row.job.ifEmpty { "—" }
        text(canvas, job, lefts[1] + pad, top, cellWidth(1), jobPaint)
        if (row.note.isNotEmpty()) text(canvas, row.note, lefts[1] + pad, top + height(job, jobPaint, cellWidth(1)) + 2, cellWidth(1), notePaint)
        text(canvas, row.time.ifEmpty { "—" }, lefts[2] + pad, top, cellWidth(2), timePaint)
        val overtime = if (row.declined) paint(10.5f, true, DECLINED) else overtimePaint
        text(canvas, row.overtime, lefts[3] + pad, top, cellWidth(3), overtime, Layout.Alignment.ALIGN_OPPOSITE)
    }

    private fun drawTotal(canvas: Canvas, content: OvertimeReportContent, rect: RectF) {
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(rect.left, rect.centerY(), rect.right, rect.centerY(), 0xFF12263E.toInt(), 0xFF0A1527.toInt(), Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(rect, 12f, 12f, box)
        text(canvas, content.totalLabel, rect.left + 14, rect.top + 16, rect.width() * 0.6f, paint(11f, false, TOTAL_LABEL), lines = 1)
        text(canvas, content.totalValue, rect.left + rect.width() * 0.4f, rect.top + 11, rect.width() * 0.6f - 14, paint(20f, true, 0xFFFFFFFF.toInt()), Layout.Alignment.ALIGN_OPPOSITE, lines = 1)
    }

    private fun drawFooter(canvas: Canvas, content: OvertimeReportContent, page: Int, count: Int, width: Float) {
        val margin = OvertimeReportLayout.MARGIN
        val y = OvertimeReportLayout.PAGE_HEIGHT - margin - 12
        fill(canvas, RectF(margin, y - 6, margin + width, y - 5.2f), HAIRLINE)
        text(canvas, content.footer, margin, y, width * 0.7f, paint(8.5f, false, GREY), lines = 1)
        text(canvas, OvertimeReportLayout.pageLabel(page, count), margin + width * 0.7f, y, width * 0.3f, paint(8.5f, true, GREY), Layout.Alignment.ALIGN_OPPOSITE, lines = 1)
    }

    // MARK: - Text

    private fun fill(canvas: Canvas, rect: RectF, colour: Int) = canvas.drawRect(rect, Paint().apply { color = colour })

    private fun build(text: String, paint: TextPaint, width: Float, align: Layout.Alignment, lines: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(width.toInt(), 1))
            .setAlignment(align)
            .setIncludePad(false)
            .apply { if (lines > 0) setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END) }
            .build()

    private fun height(text: String, paint: TextPaint, width: Float): Float =
        build(text.ifEmpty { " " }, paint, width, Layout.Alignment.ALIGN_NORMAL, 0).height.toFloat()

    private fun text(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        width: Float,
        paint: TextPaint,
        align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
        lines: Int = 0,
    ) {
        if (text.isEmpty()) return
        canvas.save()
        canvas.translate(x, y)
        build(text, paint, width, align, lines).draw(canvas)
        canvas.restore()
    }
}
