package us.projectplanner.android.ui.pay.claims

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.PayeClaimReportCaptions
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.pay.PayReportBrand
import us.projectplanner.android.ui.pdf.linesAsWritten
import us.projectplanner.android.ui.site.SiteAuditPdfFiles
import java.io.File
import java.util.Locale
import kotlin.math.min

/** One row of the report's table (`payeClaimReportRows`). */
data class ClaimReportTableRow(
    val date: String, val jobNumber: String, val name: String, val approvedBy: String, val amount: String, val description: String, val evidenceNote: String,
)

/** The heading of one piece of evidence's page (`payeClaimEvidencePages`). */
data class ClaimEvidenceHeading(
    val title: String, val itemName: String, val date: String, val jobNumber: String, val amount: String, val approvedBy: String, val notes: List<String>,
)

/** Every word of the report's first pages: `payeClaimReportRows`, with `PAYE_CLAIM_REPORT_CAPTIONS`. iOS: `PayeClaimReportLayout`. */
data class ClaimReportContent(
    val priceWork: Boolean,
    val title: String,
    val company: String,
    val person: String,
    val generated: String,
    val period: String,
    val columns: List<String>,
    val rows: List<ClaimReportTableRow>,
    val empty: String,
    val itemCount: Int,
    val evidenceCount: Int,
    val totalLabel: String,
    val totalAmount: String,
    val footer: String,
    val captions: PayeClaimReportCaptions,
) {
    companion object {
        /** [rows] as `payeClaimReportRows` gives them for a report of [kind]. */
        fun of(kind: String, rows: JsonObject, captions: PayeClaimReportCaptions): ClaimReportContent {
            fun word(key: String) = rows.text(key).orEmpty()
            fun number(key: String) = (rows[key] as? JsonPrimitive)?.intOrNull ?: 0
            return ClaimReportContent(
                priceWork = kind == "priceWork", title = word("documentTitle"), company = word("companyName"), person = word("personName"),
                generated = word("generated"), period = word("period"),
                columns = (rows["columns"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content.orEmpty() }.orEmpty(),
                rows = (rows["rows"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty().map { row ->
                    fun cell(key: String) = row.text(key).orEmpty()
                    ClaimReportTableRow(cell("date"), cell("jobNumber"), cell("name"), cell("approvedBy"), cell("amount"), cell("description"), cell("evidenceNote"))
                },
                empty = word("empty"), itemCount = number("itemCount"), evidenceCount = number("evidenceCount"),
                totalLabel = word("totalLabel"), totalAmount = word("totalAmount"), footer = word("footer"), captions = captions,
            )
        }

        /** For the evidence pages after a document that is no claim report ([ClaimReportPages.drawAfter]): they show nothing else of it. */
        fun evidenceOnly(footer: String, captions: PayeClaimReportCaptions) =
            ClaimReportContent(false, "", "", "", "", "", emptyList(), emptyList(), "", 0, 0, "", "", footer, captions)

        fun heading(page: JsonObject): ClaimEvidenceHeading {
            fun word(key: String) = page.text(key).orEmpty()
            return ClaimEvidenceHeading(
                word("evidenceTitle"), word("itemName"), word("date"), word("jobNumber"), word("amount"), word("approvedBy"),
                (page["notes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }.orEmpty(),
            )
        }
    }
}

/** What one evidence page shows. The page count is known before anything is drawn. */
sealed interface ClaimEvidenceContent {
    /** The file itself, as large as fits. */
    data class Image(val file: File) : ClaimEvidenceContent

    /** [caption] (`payeClaimEvidencePagesText`), then the file's own [pages], each at its own size. */
    data class Pdf(val file: File, val pages: Int, val caption: String) : ClaimEvidenceContent

    /** A note in place of the file: it cannot be shown, or could not be read. */
    data class Note(val text: String) : ClaimEvidenceContent
}

/** One text as drawn (for tests): what can be read on the page and its box. */
data class ClaimReportText(val page: Int, val shown: String, val x: Float, val y: Float, val width: Float, val height: Float, val size: Float)

/**
 * The pages of a claim report as iOS `PayeClaimReportPDF` draws them: the summary, then each piece of evidence. [page] gives
 * the canvas of page n at the size asked for; null canvases measure only, so the pages can be counted before "Page 1 of 3" is
 * asked for. Every text is whole: a row wraps and flows on to the next page, and a text with a box of its own (the title, a
 * caption's value, the total) is drawn smaller until it fits.
 */
internal class ClaimReportPages(
    private val content: ClaimReportContent,
    private val brand: PayReportBrand?,
    /** `siteAuditReportPageLabel` of each page; empty while measuring. */
    private val labels: List<String>,
    private val words: EvidenceNotes,
    private val page: (number: Int, width: Int, height: Int) -> Canvas?,
) {
    var number = 0
        private set

    /** The pieces of evidence that could not be shown although their file looked readable. */
    var failed = 0
        private set
    val texts = mutableListOf<ClaimReportText>()
    private var canvas: Canvas? = null
    private var y = MARGIN
    private val bottom = PAGE_HEIGHT - MARGIN - FOOTER_HEIGHT

    fun draw(evidence: List<Pair<ClaimEvidenceHeading, ClaimEvidenceContent>>) {
        summary()
        val approver = content.captions.approvedBy.takeIf { content.priceWork }
        evidence.forEach { (heading, piece) -> evidencePage(heading, piece, approver) }
    }

    /**
     * Only the evidence, numbered on after the [before] pages of a timesheet (iOS `appendTimesheetEvidence`): "Agreed with" stands on
     * the page of an entry that names who agreed it.
     */
    fun drawAfter(before: Int, evidence: List<Pair<ClaimEvidenceHeading, ClaimEvidenceContent>>) {
        number = before
        evidence.forEach { (heading, piece) -> evidencePage(heading, piece, content.captions.agreedWith.takeIf { heading.approvedBy.isNotBlank() }) }
    }

    private fun newPage() {
        number += 1
        canvas = page(number, PAGE_WIDTH.toInt(), PAGE_HEIGHT.toInt())
        y = MARGIN
        val line = PAGE_HEIGHT - MARGIN - 16
        fill(RectF(MARGIN, line, MARGIN + WIDTH, line + 0.8f), PdfPages.HAIRLINE)
        val style = PdfPages.text(8.5f, PdfPages.SLATE)
        boxed(content.footer, MARGIN, line + 5, WIDTH - PAGE_LABEL_WIDTH - 8, 24f, style)
        labels.getOrNull(number - 1)?.let { boxed(it, MARGIN + WIDTH - PAGE_LABEL_WIDTH, line + 5, PAGE_LABEL_WIDTH, 12f, style, RIGHT) }
    }

    // MARK: Heading

    private fun heading(eyebrow: String?, title: String, titleSize: Float, brandLine: String?, meta: List<Pair<String, String>>, columns: Int) {
        val top = y
        val titlePaint = PdfPages.text(titleSize, PdfPages.NAVY, bold = true)
        val capitals = android.graphics.Rect().also { titlePaint.getTextBounds("H", 0, 1, it) }.height()
        val titleTop = top + if (eyebrow.isNullOrEmpty()) 0f else 16f
        val middle = titleTop - titlePaint.fontMetrics.ascent - capitals / 2f
        val brandTop = maxOf(top, middle - (brand?.row?.height ?: 0f) / 2)
        canvas?.let { c ->
            brand?.draw(c, brandTop, MARGIN + WIDTH, PdfPages.NAVY)?.forEach { (line, box) ->
                texts += ClaimReportText(number, line, box.left, box.top, box.width(), box.height(), box.height())
            }
        }
        val width = brand?.let { it.left - MARGIN - 16 } ?: WIDTH
        var at = top
        if (!eyebrow.isNullOrEmpty()) at += boxed(eyebrow, MARGIN, at, width, 28f, PdfPages.text(10.5f, PdfPages.CYAN, bold = true)) + 3
        at += boxed(title, MARGIN, at, width, titleSize * 2.6f, titlePaint) + 2
        if (!brandLine.isNullOrEmpty()) at += boxed(brandLine, MARGIN, at, width, 14f, PdfPages.text(10f, PdfPages.CYAN, bold = true))
        val rule = maxOf(at, brandTop + (brand?.row?.height ?: 0f)) + 8
        fill(RectF(MARGIN, rule, MARGIN + WIDTH, rule + 1.6f), PdfPages.NAVY)
        y = rule + 12
        val shown = meta.filter { it.second.isNotBlank() }
        val column = (WIDTH - 14f * (columns - 1)) / columns
        val label = PdfPages.text(9f, META_LABEL, bold = true)
        val value = PdfPages.text(12.5f, PdfPages.NAVY, bold = true)
        shown.chunked(columns).forEach { row ->
            val tallest = row.mapIndexed { i, (caption, text) ->
                val x = MARGIN + i * (column + 14)
                boxed(caption.uppercase(Locale.ROOT), x, y, column, 12f, label)
                boxed(text, x, y + 12, column, 34f, value)
            }.max()
            y += 12 + tallest + 10
        }
    }

    // MARK: Summary

    private fun summary() {
        newPage()
        val c = content.captions
        heading(
            eyebrow = null, title = content.title, titleSize = 28f, brandLine = PRODUCT_NAME,
            meta = listOf(c.company to content.company, c.name to content.person, c.generated to content.generated, c.period to content.period), columns = 2,
        )
        y += 4
        tableHeader()
        if (content.rows.isEmpty()) {
            y += 8
            y += text(content.empty, MARGIN, y, WIDTH, PdfPages.text(11f, DARK_GREY))
            y += 8
        }
        content.rows.forEach(::row)
        fill(RectF(MARGIN, y, MARGIN + WIDTH, y + 0.8f), PdfPages.HAIRLINE)
        y += 14
        // The counts and the total stay together.
        if (y + COUNTS_HEIGHT + 10 + TOTAL_HEIGHT > bottom) newPage()
        counts()
        y += COUNTS_HEIGHT + 10
        total()
        y += TOTAL_HEIGHT
    }

    /** iOS `PayeClaimReportTable.columns`: fixed widths, the name column takes the rest. */
    private val columns: List<Float> = run {
        val fixed = if (content.priceWork) listOf(104f, 72f, 0f, 96f, 82f) else listOf(96f, 86f, 0f, 92f)
        fixed.mapIndexed { i, w -> if (i == 2) WIDTH - fixed.sum() else w }
    }
    private val lefts = columns.runningFold(MARGIN) { x, w -> x + w }

    private fun tableHeader() {
        fill(RectF(MARGIN, y, MARGIN + WIDTH, y + HEADER_HEIGHT), PdfPages.NAVY)
        val style = PdfPages.text(9.5f, Color.WHITE, bold = true)
        content.columns.take(columns.size).forEachIndexed { i, title ->
            boxed(title, lefts[i] + PADDING, y + 7, columns[i] - PADDING * 2, 13f, style, if (i == columns.lastIndex) RIGHT else LEFT)
        }
        y += HEADER_HEIGHT
    }

    private fun row(row: ClaimReportTableRow) {
        val cells = buildList {
            add(row.date to PdfPages.text(10f, PdfPages.NAVY, bold = true))
            add(row.jobNumber to PdfPages.text(9.5f, PdfPages.SLATE))
            add(row.name to PdfPages.text(10.5f, PdfPages.NAVY, bold = true))
            if (content.priceWork) add(row.approvedBy to PdfPages.text(9.5f, PdfPages.SLATE))
            add(row.amount to PdfPages.text(10.5f, PdfPages.NAVY, bold = true))
        }
        val span = columns.dropLast(1).sum() - PADDING * 2
        val description = PdfPages.text(9.5f, PdfPages.SLATE)
        val note = PdfPages.text(8.5f, PdfPages.CYAN)
        val fullPage = bottom - MARGIN - HEADER_HEIGHT
        val tallest = cells.indices.maxOf { i -> height(cells[i].first, cells[i].second, columns[i] - PADDING * 2) }.coerceAtMost(fullPage - 16)
        var whole = 8 + tallest + 8
        if (row.description.isNotEmpty()) whole += 3 + height(row.description, description, span)
        if (row.evidenceNote.isNotEmpty()) whole += 2 + height(row.evidenceNote, note, span)
        // A row that fits a page is kept on one; a longer one starts where its first lines fit and flows on.
        if (y + min(whole, fullPage) > bottom && y > MARGIN + HEADER_HEIGHT) continuePage()
        fill(RectF(MARGIN, y, MARGIN + WIDTH, y + 0.8f), PdfPages.HAIRLINE)
        cells.forEachIndexed { i, (cell, style) ->
            boxed(cell, lefts[i] + PADDING, y + 8, columns[i] - PADDING * 2, tallest, style, if (i == cells.lastIndex) RIGHT else LEFT)
        }
        y += 8 + tallest
        if (row.description.isNotEmpty()) flow(row.description, description, 3f, span)
        if (row.evidenceNote.isNotEmpty()) flow(row.evidenceNote, note, 2f, span)
        y += 8
    }

    private fun continuePage() {
        newPage()
        tableHeader()
    }

    /** [value] under the cells, [gap] below what is above it, line by line on to the next page when it does not fit. */
    private fun flow(value: String, style: TextPaint, gap: Float, width: Float) {
        y += gap
        flow(layout(value, style, width), MARGIN + PADDING, style, ::continuePage)
    }

    private fun flow(layout: StaticLayout, x: Float, style: TextPaint, next: () -> Unit) {
        var first = 0
        while (first < layout.lineCount) {
            val top = layout.getLineTop(first)
            var last = first
            while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - top <= bottom - y) last += 1
            if (layout.getLineBottom(last) - top > bottom - y && y > MARGIN + HEADER_HEIGHT) {
                next()
                continue
            }
            val height = (layout.getLineBottom(last) - top).toFloat()
            canvas?.run {
                save()
                clipRect(x, y, x + layout.width, y + height)
                translate(x, y - top)
                layout.draw(this)
                restore()
                texts += ClaimReportText(number, layout.text.substring(layout.getLineStart(first), layout.getLineEnd(last)), x, y, layout.width.toFloat(), height, style.textSize)
            }
            y += height
            first = last + 1
            if (first < layout.lineCount) next()
        }
    }

    private fun counts() {
        val cell = (WIDTH - 10) / 2
        listOf(content.captions.items to content.itemCount, content.captions.evidence to content.evidenceCount).forEachIndexed { i, (caption, count) ->
            val x = MARGIN + i * (cell + 10)
            round(RectF(x, y, x + cell, y + COUNTS_HEIGHT), 10f, PdfPages.PANEL)
            boxed(caption.uppercase(Locale.ROOT), x + 14, y + 8, cell - 28, 12f, PdfPages.text(9f, META_LABEL, bold = true))
            boxed(count.toString(), x + 14, y + 21, cell - 28, 20f, PdfPages.text(15f, PdfPages.NAVY, bold = true))
        }
    }

    private fun total() {
        val box = RectF(MARGIN, y, MARGIN + WIDTH, y + TOTAL_HEIGHT)
        canvas?.drawRoundRect(
            box, 12f, 12f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(box.left, box.centerY(), box.right, box.centerY(), TOTAL_START, TOTAL_END, Shader.TileMode.CLAMP) },
        )
        val half = WIDTH / 2
        boxed(content.totalLabel, box.left + 14, box.top + 16, half - 28, 18f, PdfPages.text(11f, TOTAL_LABEL))
        boxed(content.totalAmount, box.right - 14 - half, box.top + 10, half, 28f, PdfPages.text(20f, Color.WHITE, bold = true), RIGHT)
    }

    // MARK: Evidence

    /** [approver]: the caption over who approved or agreed it; null: no place for it. */
    private fun evidencePage(heading: ClaimEvidenceHeading, piece: ClaimEvidenceContent, approver: String?) {
        newPage()
        val c = content.captions
        val meta = listOf(c.date to heading.date, c.jobNumber to heading.jobNumber, c.amount to heading.amount) +
            listOfNotNull(approver?.let { it to heading.approvedBy })
        heading(eyebrow = heading.title, title = heading.itemName, titleSize = 22f, brandLine = null, meta = meta, columns = if (approver == null) 3 else 4)
        val style = PdfPages.text(10f, PdfPages.SLATE)
        heading.notes.forEach { note ->
            flow(layout(note, style, WIDTH), MARGIN, style, ::newPage)
            y += 4
        }
        y += 8
        when (piece) {
            is ClaimEvidenceContent.Image -> image(piece.file)
            is ClaimEvidenceContent.Pdf -> {
                flow(layout(piece.caption, style, WIDTH), MARGIN, style, ::newPage)
                append(piece)
            }
            is ClaimEvidenceContent.Note -> note(piece.text)
        }
    }

    /**
     * As large as fits the rest of the page, centred, with a hairline frame; decoded only now, one picture at a time. Android's
     * `PdfDocument` keeps every picture drawn until the file is written, uncompressed, so each is no larger than [PHOTO_PX] and in
     * 16-bit colour, as in the audits' PDFs: a month of receipts at full size would not fit in the phone's memory.
     */
    private fun image(file: File) {
        if (bottom - y < SMALLEST_IMAGE) newPage()
        val c = canvas ?: return
        val bitmap = SiteAuditPdfFiles.decodeForReport(file, PHOTO_PX, Bitmap.Config.RGB_565)
        if (bitmap == null) {
            failed += 1
            return note(words.notDrawnNote)
        }
        val room = bottom - y - 6
        val scale = min(WIDTH / bitmap.width, room / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        val rect = RectF(PAGE_WIDTH / 2 - w / 2, y, PAGE_WIDTH / 2 + w / 2, y + h)
        c.drawBitmap(bitmap, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        bitmap.recycle()
        c.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.8f; color = PdfPages.HAIRLINE })
    }

    /** The file's own pages, each at its own size with no footer over it. A page that cannot be drawn says so, so the count holds. */
    private fun append(pdf: ClaimEvidenceContent.Pdf) {
        if (canvas == null) {
            number += pdf.pages
            return
        }
        val until = number + pdf.pages
        val whole = PdfPages.eachPdfPage(pdf.file) { bitmap, width, height ->
            if (number < until) {
                number += 1
                page(number, width, height)?.drawBitmap(bitmap, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }
        if (whole && number == until) return
        failed += 1
        while (number < until) {
            newPage()
            note(words.unreadableNote)
        }
    }

    private fun note(text: String) {
        val style = PdfPages.text(10.5f, PdfPages.WARN)
        val inner = WIDTH - 28
        val height = height(text, style, inner) + 24
        if (y + height > bottom) newPage()
        round(RectF(MARGIN, y, MARGIN + WIDTH, y + height), 10f, PdfPages.WARN_FILL)
        text(text, MARGIN + 14, y + 12, inner, style)
        y += height
    }

    // MARK: Drawing

    private fun fill(rect: RectF, colour: Int) {
        canvas?.drawRect(rect, Paint().apply { color = colour })
    }

    private fun round(rect: RectF, radius: Float, colour: Int) {
        canvas?.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour })
    }

    /** [value] whole inside a box: it wraps, and is drawn smaller until it fits. Returns its height. */
    private fun boxed(value: String, x: Float, y: Float, width: Float, height: Float, style: TextPaint, align: Layout.Alignment = LEFT): Float =
        text(value, x, y, width, fitted(value, style, width, height), align)

    private fun text(value: String, x: Float, y: Float, width: Float, style: TextPaint, align: Layout.Alignment = LEFT): Float {
        if (value.isBlank()) return 0f
        val laid = layout(value, style, width, align)
        canvas?.run {
            save()
            translate(x, y)
            laid.draw(this)
            restore()
            texts += ClaimReportText(number, value, x, y, width, laid.height.toFloat(), style.textSize)
        }
        return laid.height.toFloat()
    }

    companion object {
        const val PAGE_WIDTH = PdfPages.WIDTH
        const val PAGE_HEIGHT = PdfPages.HEIGHT
        const val MARGIN = PdfPages.MARGIN
        const val WIDTH = PdfPages.CONTENT
        const val FOOTER_HEIGHT = 28f

        /** The product's name under the title, as iOS prints it. */
        const val PRODUCT_NAME = "Project Planner"
        private const val PAGE_LABEL_WIDTH = 90f
        private const val HEADER_HEIGHT = 24f
        private const val PADDING = 8f
        private const val COUNTS_HEIGHT = 46f
        private const val TOTAL_HEIGHT = 46f
        /** Room for a picture worth looking at, or for the note in its place. */
        private const val SMALLEST_IMAGE = 60f
        /** The longer side of a photo on its page, at most, in pixels. */
        const val PHOTO_PX = 1600
        private val LEFT = Layout.Alignment.ALIGN_NORMAL
        private val RIGHT = Layout.Alignment.ALIGN_OPPOSITE
        private val META_LABEL = Color.rgb(128, 128, 128)
        private val DARK_GREY = Color.rgb(85, 85, 85)
        private val TOTAL_START = Color.rgb(18, 38, 62)
        private val TOTAL_END = Color.rgb(10, 21, 39)
        private val TOTAL_LABEL = Color.rgb(158, 184, 209)

        private fun layout(value: String, style: TextPaint, width: Float, align: Layout.Alignment = LEFT): StaticLayout =
            linesAsWritten(value, style, width, align)

        private fun height(value: String, style: TextPaint, width: Float): Float = if (value.isBlank()) 0f else layout(value, style, width).height.toFloat()

        /** [style], smaller until [value] fits [width] × [height] with no word broken over two lines. */
        private fun fitted(value: String, style: TextPaint, width: Float, height: Float): TextPaint {
            var fit = style
            fun holds() = value.split(' ', '\n').maxOf { fit.measureText(it) } <= width.toInt() && height(value, fit, width) <= height
            while (fit.textSize > 1f && !holds()) fit = TextPaint(fit).apply { textSize = fit.textSize * 0.96f }
            return fit
        }
    }
}
