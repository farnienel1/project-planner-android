package us.projectplanner.android.ui.site

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import us.projectplanner.android.R
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.HsTalkFacts
import java.io.ByteArrayOutputStream

/**
 * What one toolbox talk PDF says: a library talk to read, the blank template, or an issued talk with its [signers].
 * [custom] is the signature sheet of a talk the organisation uploaded (its own file is the talk).
 */
data class ToolboxTalkDocument(
    val title: String,
    val reference: String,
    val trade: String,
    val facts: HsTalkFacts,
    val purpose: String,
    val keyPoints: List<String>,
    /** The job's site name and "21 Dec 2026"; null for a talk that was not issued. */
    val project: String? = null,
    val weekText: String? = null,
    val signers: List<HsSignerView> = emptyList(),
    val custom: Boolean = false,
) {
    companion object {
        /** What "View signed toolbox talk" opens: none for a talk still [scheduled][HealthSafetyPage.scheduled], as on the iPhone. */
        fun toView(page: HealthSafetyPage, issue: HsIssueView): ToolboxTalkDocument? =
            if (page.scheduled.talks.any { it.issue.id == issue.id }) null else signed(issue, page.job.siteName)

        /** The issued talk with everybody it was sent to; null for RAMS and for a talk that is no longer found. */
        fun signed(issue: HsIssueView, siteName: String): ToolboxTalkDocument? = of(issue)?.copy(project = siteName, weekText = issue.weekText, signers = issue.signers)

        /** The talk alone, to read before signing it; null as [signed]. */
        fun of(issue: HsIssueView): ToolboxTalkDocument? = issue.talkFacts?.let {
            ToolboxTalkDocument(issue.title, issue.reference.orEmpty(), issue.trade.orEmpty(), it, issue.purpose, issue.keyPoints, custom = issue.customTalk)
        }

        fun of(page: ToolboxTalkPage) = ToolboxTalkDocument(page.talk.title, page.talk.id, page.tradeText, page.facts, page.purpose, page.keyPoints)

        /** iOS `downloadBlankTalkTemplate`. */
        fun blank(words: Resources) = ToolboxTalkDocument(
            words.getString(R.string.hsp_blank_title), BLANK_REFERENCE, words.getString(R.string.hs_general),
            HsTalkFacts("1", words.getString(R.string.hsp_blank_status)), words.getString(R.string.hsp_blank_purpose),
            (1..3).map { words.getString(R.string.hsp_blank_point, it) },
        )

        private const val BLANK_REFERENCE = "TBT-BLANK"
    }
}

/** One text the drawer put on a page (for tests). */
data class ToolboxTalkPdfText(val page: Int, val text: String, val x: Float, val baseline: Float, val width: Float)

/**
 * Draws a toolbox talk with Android's [PdfDocument] on A4, as the iPhone draws it (`HSTalkPDFBuilder.makeStyledPDF`, and
 * `HSCustomSignedTalkPDFBuilder` for a talk the organisation uploaded): the navy heading with the reference, the title, the
 * chips, the job, week and presenter, the purpose, the key control points, the references and the sign-off table with each
 * signature. Every fact on it is the page's own ([ToolboxTalkDocument]), so the rulebook's; nothing is worked out here.
 *
 * Unlike the iPhone, nothing is cut: a long line wraps, its row or card grows, and the rest goes on to the next page.
 */
object ToolboxTalkPdf {
    const val PAGE_W = 595
    const val PAGE_H = 842
    const val MARGIN = 26f
    private const val WIDTH = PAGE_W - MARGIN * 2
    private const val RIGHT = PAGE_W - MARGIN
    private const val BOTTOM = PAGE_H - 44f
    private const val TOP = 32f

    private const val NAVY = 0xFF0E1F33.toInt()
    private const val CYAN = 0xFF2BBBEF.toInt()
    private const val AMBER = 0xFFE69F29.toInt()
    private const val INK = 0xFF16202E.toInt()
    private const val BODY = 0xFF2F3E50.toInt()
    private const val SLATE = 0xFF5B6B80.toInt()
    private const val LABEL = 0xFF9AA6B4.toInt()
    private const val LINE = 0xFFE6EEF5.toInt()
    private const val CARD = 0xFFF6F9FC.toInt()
    private const val STRIPE = 0xFFFAFCFE.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val HEADING = 0xFF9EB3CF.toInt()
    private const val REF = 0xFF8099B8.toInt()
    private const val BLUE = 0xFF2563EB.toInt()
    private const val BLUE_BACK = 0xFFE8F0FF.toInt()
    private const val GREY_BACK = 0xFFEEF3F9.toInt()
    private const val GREEN = 0xFF1AA564.toInt()
    private const val GREEN_BACK = 0xFFE4F7EE.toInt()
    private const val AWAITING = 0xFFC9A24A.toInt()
    private const val RULE = 0xFFC9D6E3.toInt()

    class Drawn(val bytes: ByteArray, val pages: Int)

    /** Throws when the PDF cannot be made. */
    fun draw(document: ToolboxTalkDocument, words: Resources): Drawn {
        val pdf = PdfDocument()
        try {
            var page: PdfDocument.Page? = null
            var pages = 0
            drawPages(document, words) { number ->
                page?.let(pdf::finishPage)
                pages = number
                pdf.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, number).create()).also { page = it }.canvas
            }
            page?.let(pdf::finishPage)
            return Drawn(ByteArrayOutputStream().also(pdf::writeTo).toByteArray(), pages)
        } finally {
            // A failure to close never hides the error that stopped the drawing.
            runCatching { pdf.close() }
        }
    }

    /** Draws [document] on the canvases [page] gives for page 1, 2, … and returns every text drawn. */
    internal fun drawPages(document: ToolboxTalkDocument, words: Resources, page: (number: Int) -> Canvas): List<ToolboxTalkPdfText> =
        Drawer(document, words, page).apply { if (document.custom) signatureSheet() else talk() }.texts

    /** A stored signature (iOS PNG, or web's `data:` address of one); null when it is no picture. */
    internal fun signature(base64: String?): Bitmap? = try {
        base64?.substringAfter("base64,")?.trim()?.ifEmpty { null }?.let { Base64.decode(it, Base64.DEFAULT) }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    } catch (_: IllegalArgumentException) {
        null
    }

    private class Laid(val paint: TextPaint, val lines: List<String>) {
        /** From one baseline to the next. */
        val step = paint.fontMetrics.let { it.descent - it.ascent } * 1.08f
        val height get() = lines.size * step
    }

    private class Drawer(private val document: ToolboxTalkDocument, private val words: Resources, private val page: (Int) -> Canvas) {
        val texts = mutableListOf<ToolboxTalkPdfText>()
        private var number = 0
        private lateinit var canvas: Canvas
        private var y = 0f

        private fun word(id: Int, vararg values: Any) = words.getString(id, *values)

        private fun paint(size: Float, bold: Boolean, colour: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            color = colour
            typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

        private fun fill(colour: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }

        private fun rect(x: Float, top: Float, w: Float, h: Float, colour: Int, radius: Float = 0f) =
            canvas.drawRoundRect(RectF(x, top, x + w, top + h), radius, radius, fill(colour))

        private fun edge(x: Float, top: Float, w: Float, h: Float, radius: Float = 0f) =
            canvas.drawRoundRect(RectF(x, top, x + w, top + h), radius, radius, fill(LINE).apply { style = Paint.Style.STROKE; strokeWidth = 1f })

        private fun text(text: String, x: Float, top: Float, paint: TextPaint) {
            if (text.isEmpty()) return
            val baseline = top - paint.fontMetrics.ascent
            canvas.drawText(text, x, baseline, paint)
            texts += ToolboxTalkPdfText(number, text, x, baseline, paint.measureText(text))
        }

        /** [text] in lines no wider than [width]; a word wider than that makes the whole text smaller, so none is ever cut. */
        private fun laid(text: String, size: Float, bold: Boolean, colour: Int, width: Float): Laid {
            var paint = paint(size, bold, colour)
            fun widest() = text.split(' ', '\n').maxOf { paint.measureText(it) }
            while (widest() > width && paint.textSize > 2f) paint = paint(paint.textSize * 0.97f, bold, colour)
            if (text.isEmpty()) return Laid(paint, emptyList())
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt() + 1).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            return Laid(paint, (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trimEnd() })
        }

        private fun lines(laid: Laid, x: Float, top: Float) = laid.lines.forEachIndexed { i, line -> text(line, x, top + laid.step * i, laid.paint) }

        private fun newPage() {
            number += 1
            canvas = page(number)
            y = TOP
            rect(MARGIN, PAGE_H - 34f, WIDTH, 1f, LINE)
            val footer = if (document.custom) word(R.string.hsp_footer_custom, document.reference) else word(R.string.hsp_footer, document.reference, document.facts.version)
            lines(laid(footer, 9.5f, false, LABEL, WIDTH), MARGIN, PAGE_H - 28f)
        }

        /** Room for [height] more on this page; a new page, and true, when there is none. */
        private fun room(height: Float): Boolean {
            if (y + height <= BOTTOM) return false
            newPage()
            return true
        }

        private fun heading() {
            newPage()
            rect(0f, 0f, PAGE_W.toFloat(), 92f, NAVY)
            rect(0f, 92f, PAGE_W.toFloat(), 4f, AMBER)
            val brand = paint(13f, true, WHITE)
            text(word(R.string.hsp_brand_first), MARGIN, 28f, brand)
            text(word(R.string.hsp_brand_second), MARGIN + brand.measureText(word(R.string.hsp_brand_first) + " "), 28f, paint(13f, true, CYAN))
            text(word(if (document.custom) R.string.hsp_heading_custom else R.string.hsp_heading), MARGIN, 48f, paint(11f, false, HEADING))
            // An uploaded talk's reference is a long code: it starts further left, where the iPhone's runs off the page.
            val reference = laid(document.reference, if (document.custom) 11f else 18f, true, WHITE, 270f)
            val x = minOf(PAGE_W - 126f, RIGHT - (reference.lines.maxOfOrNull { reference.paint.measureText(it) } ?: 0f))
            text(word(R.string.hsp_ref), x, 24f, paint(10f, true, REF))
            lines(reference, x, 40f)
            y = 114f
        }

        /** [text] line by line, going on to the next page where this one ends. */
        private fun paragraph(text: String, size: Float, bold: Boolean = false, colour: Int = BODY, x: Float = MARGIN) {
            val laid = laid(text, size, bold, colour, RIGHT - x)
            for (line in laid.lines) {
                room(laid.step)
                text(line, x, y, laid.paint)
                y += laid.step
            }
        }

        private fun sectionTitle(title: String) {
            // Never the last thing on a page.
            room(64f)
            text(title.uppercase(), MARGIN, y, paint(11f, true, CYAN))
            rect(MARGIN, y + 16, WIDTH, 2f, LINE)
            y += 26
        }

        /** iOS `makeStyledPDF`. */
        fun talk() {
            heading()
            paragraph(document.title, 26f, bold = true, colour = INK)
            y += 8
            pills()
            cards()
            sectionTitle(word(R.string.hs_purpose))
            paragraph(document.purpose, 13.5f)
            y += 12
            sectionTitle(word(R.string.hs_key_points))
            for (point in document.keyPoints) {
                room(20f)
                canvas.drawCircle(MARGIN + 8, y + 8.5f, 4f, fill(CYAN))
                paragraph(point, 12.5f, x = MARGIN + 18)
                y += 5
            }
            y += 8
            sectionTitle(word(R.string.hsp_references))
            rect(MARGIN, y, WIDTH, 34f, CARD, 8f)
            rect(MARGIN, y, 3f, 34f, AMBER)
            lines(laid(word(R.string.hsp_references_line), 11.5f, false, SLATE, WIDTH - 20), MARGIN + 10, y + 9)
            y += 46
            signOffTable()
            signedLine()
        }

        private fun pills() {
            val pills = listOf(
                Triple(document.reference, BLUE_BACK, BLUE), Triple(document.trade, GREY_BACK, SLATE),
                Triple(word(R.string.hsp_version, document.facts.version), GREY_BACK, SLATE),
                Triple(document.facts.status.replaceFirstChar { it.uppercase() }, GREEN_BACK, GREEN),
            ).filter { it.first.isNotEmpty() }
            var x = MARGIN
            for ((label, back, ink) in pills) {
                val laid = laid(label, 10.5f, true, ink, WIDTH - 20)
                val width = laid.lines.maxOf { laid.paint.measureText(it) } + 20
                if (x > MARGIN && x + width > RIGHT) {
                    x = MARGIN
                    y += 24
                }
                val height = 6 + laid.height
                rect(x, y, width, height, back, 7f)
                lines(laid, x + 10, y + 3)
                x += width + 8
                if (laid.lines.size > 1) y += height - 18
            }
            y += 34
        }

        private fun cards() {
            val width = (WIDTH - 24) / 3
            val cards = listOf(
                word(R.string.hsp_project) to (document.project ?: word(R.string.hsp_library_talk)),
                word(R.string.hsp_week) to (document.weekText?.let { word(R.string.hs_week, it) } ?: word(R.string.hsp_no_week)),
                word(R.string.hsp_presented_by) to word(R.string.hsp_presenter),
            ).map { (label, value) -> label to laid(value, 12.5f, true, INK, width - 20) }
            val height = 42 + cards.maxOf { it.second.height }
            room(height)
            cards.forEachIndexed { i, (label, value) ->
                val x = MARGIN + i * (width + 12)
                rect(x, y, width, height, CARD, 10f)
                edge(x, y, width, height, 10f)
                text(label, x + 10, y + 8, paint(9.5f, true, LABEL))
                lines(value, x + 10, y + 25)
            }
            y += height + 16
        }

        private fun signOffTable() {
            // The heading, the table's own and its first row stay together.
            room(18f + 32 + ROW)
            text(word(R.string.hsp_sign_off), MARGIN, y, paint(11f, true, INK))
            y += 18
            val widths = listOf(.24f, .16f, .32f, .28f).map { WIDTH * it }
            val xs = widths.runningFold(MARGIN) { x, w -> x + w }
            fun tableHead() {
                rect(MARGIN, y, WIDTH, 32f, NAVY)
                listOf(R.string.hsp_name, R.string.hsp_trade, R.string.hsp_signature, R.string.hsp_date_time).forEachIndexed { i, id ->
                    lines(laid(word(id), 9.5f, true, WHITE, widths[i] - 14), xs[i] + 12, y + 10)
                }
                y += 32
            }
            tableHead()
            // The newest signature first and whoever has not signed last; two empty rows to sign on paper when nobody was
            // sent it. As the iPhone and web print.
            val people = document.signers.sortedByDescending { it.signedAtMs ?: Long.MIN_VALUE }
            val rows: List<HsSignerView?> = people + List((2 - people.size).coerceAtLeast(0)) { null }
            rows.forEachIndexed { index, signer ->
                val name = laid(signer?.name.orEmpty(), 11.5f, true, INK, widths[0] - 20)
                val trade = laid(signer?.let(::tradeOf).orEmpty(), 11f, false, SLATE, widths[1] - 20)
                val time = laid(
                    signer?.let { if (it.signed) it.signedText.orEmpty() else word(R.string.hs_status_awaiting) }.orEmpty(),
                    10.5f, false, if (signer?.signed == true) SLATE else AWAITING, widths[3] - 20,
                )
                val height = maxOf(ROW, maxOf(name.height, trade.height, time.height) + 16)
                if (room(height)) tableHead()
                if (index % 2 == 1) rect(MARGIN, y, WIDTH, height, STRIPE)
                edge(MARGIN, y, WIDTH, height)
                for (x in xs.subList(1, 4)) rect(x, y, 1f, height, LINE)
                lines(name, xs[0] + 12, y + 8)
                lines(trade, xs[1] + 12, y + 8)
                lines(time, xs[3] + 10, y + 8)
                if (signer != null) signature(signer, xs[2] + 12, y + 4, widths[2] - 24, height - 8)
                y += height
            }
        }

        /** iOS leaves a missing trade blank rather than printing "—". */
        private fun tradeOf(signer: HsSignerView) = signer.trade.takeIf { it != NO_TRADE }.orEmpty()

        /** The signature whole inside the box, never stretched; a line where there is none. */
        private fun signature(signer: HsSignerView, x: Float, top: Float, w: Float, h: Float) {
            val image = if (signer.signed) signature(signer.imageBase64) else null
            if (image == null) return rect(x, top + h / 2, w, 1f, RULE)
            val scale = minOf(w / image.width, h / image.height)
            val left = x + (w - image.width * scale) / 2
            val above = top + (h - image.height * scale) / 2
            canvas.drawBitmap(image, null, RectF(left, above, left + image.width * scale, above + image.height * scale), Paint(Paint.FILTER_BITMAP_FLAG))
            image.recycle()
        }

        /** "0 of 1 operatives signed." when nobody was sent it, as the iPhone and web print. */
        private fun signedLine() {
            room(24f)
            text(word(R.string.hs_operatives_signed, document.signers.count { it.signed }, maxOf(document.signers.size, 1)) + ".", MARGIN, y + 6, paint(10.5f, true, SLATE))
        }

        /** iOS `HSCustomSignedTalkPDFBuilder`: what the uploaded talk is, then a card a person. */
        fun signatureSheet() {
            heading()
            paragraph(document.title, 22f, bold = true, colour = INK)
            y += 10
            sectionTitle(word(R.string.hsp_what_talk_is))
            val week = document.weekText?.let { word(R.string.hs_week, it) }
            paragraph(listOfNotNull(word(R.string.hsp_trade_line, document.trade), week).joinToString("    "), 12f, bold = true, colour = SLATE)
            y += 6
            if (document.purpose.isNotBlank()) paragraph(document.purpose.trim(), 13f, colour = INK)
            y += 12
            sectionTitle(word(R.string.hsp_signatures_heading))
            val (signed, awaiting) = document.signers.partition { it.signed }
            for (signer in signed.sortedBy { it.signedAtMs ?: Long.MAX_VALUE } + awaiting) signerCard(signer)
            signedLine()
        }

        private fun signerCard(signer: HsSignerView) {
            val width = WIDTH - 236
            val name = laid(signer.name, 13f, true, INK, width)
            val trade = laid(tradeOf(signer), 11f, false, SLATE, width)
            val time = laid(
                if (signer.signed) signer.signedText.orEmpty() else word(R.string.hsp_awaiting_signature),
                10.5f, false, if (signer.signed) SLATE else AMBER, width,
            )
            val height = maxOf(92f, 28 + name.height + trade.height + time.height)
            room(height)
            rect(MARGIN, y, WIDTH, height, CARD, 10f)
            edge(MARGIN, y, WIDTH, height, 10f)
            lines(name, MARGIN + 12, y + 10)
            lines(trade, MARGIN + 12, y + 12 + name.height)
            lines(time, MARGIN + 12, y + 16 + name.height + trade.height)
            rect(RIGHT - 210, y + 10, 198f, 72f, WHITE, 8f)
            signature(signer, RIGHT - 204, y + 16, 186f, 60f)
            y += height + 10
        }
    }

    private const val ROW = 44f

    /** `staffTradeLabel`'s answer for a person with no trade. */
    private const val NO_TRADE = "—"
}
