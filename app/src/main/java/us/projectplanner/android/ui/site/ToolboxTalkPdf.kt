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
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import us.projectplanner.android.R
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.ui.pdf.asWritten
import java.io.ByteArrayOutputStream

/**
 * What one toolbox talk PDF says: a library talk to read, the blank template, or an issued talk with its [signers].
 * [custom] is the signature sheet of a talk the organisation uploaded (its own file is the talk).
 */
data class ToolboxTalkDocument(
    val title: String,
    val reference: String,
    val trade: String,
    val purpose: String,
    /** What the rulebook lays the PDF out from; the rest here is the signature sheet's ([custom]). */
    val pdf: HsTalkPdf,
    /** "21 Dec 2026"; null for a talk that was not issued. */
    val weekText: String? = null,
    val signers: List<HsSignerView> = emptyList(),
    val custom: Boolean = false,
) {
    companion object {
        /** What "View signed toolbox talk" opens: none for a talk still [scheduled][HealthSafetyPage.scheduled], as on the iPhone. */
        fun toView(page: HealthSafetyPage, issue: HsIssueView): ToolboxTalkDocument? =
            if (page.scheduled.talks.any { it.issue.id == issue.id }) null else signed(page, issue)

        /** The issued talk with everybody it was sent to; null for RAMS and for a talk that is no longer found. */
        fun signed(page: HealthSafetyPage, issue: HsIssueView): ToolboxTalkDocument? = issue.talkPdf?.let { talk ->
            // The job's number on the page, as web's; the site's name for a job without one.
            val job = page.job.jobNumber.ifEmpty { page.job.siteName }
            of(issue)?.copy(pdf = talk.copy(users = page.pdfPeople, projectLabel = job), weekText = issue.weekText, signers = issue.signers)
        }

        /** The talk alone, to read before signing it; null as [signed]. */
        fun of(issue: HsIssueView): ToolboxTalkDocument? = issue.talkPdf?.let {
            ToolboxTalkDocument(issue.title, issue.reference.orEmpty(), issue.trade.orEmpty(), issue.purpose, HsTalkPdf(it.talk), custom = issue.customTalk)
        }

        fun of(page: ToolboxTalkPage) = ToolboxTalkDocument(page.talk.title, page.talk.id, page.tradeText, page.purpose, page.pdf)

        /** iOS `downloadBlankTalkTemplate`. */
        fun blank(words: Resources): ToolboxTalkDocument {
            val title = words.getString(R.string.hsp_blank_title)
            val purpose = words.getString(R.string.hsp_blank_purpose)
            val talk = buildJsonObject {
                put("id", BLANK_REFERENCE)
                put("title", title)
                put("isGeneral", true)
                put("purpose", purpose)
                putJsonArray("keyPoints") { for (n in 1..3) add(words.getString(R.string.hsp_blank_point, n)) }
                put("status", words.getString(R.string.hsp_blank_status))
                put("version", 1)
            }
            return ToolboxTalkDocument(title, BLANK_REFERENCE, words.getString(R.string.hs_general), purpose, HsTalkPdf.of(talk))
        }

        private const val BLANK_REFERENCE = "TBT-BLANK"
    }
}

/** One text the drawer put on a page (for tests). */
data class ToolboxTalkPdfText(val page: Int, val text: String, val x: Float, val baseline: Float, val width: Float)

/**
 * Draws the signature sheet of a talk the organisation uploaded with Android's [PdfDocument] on A4, as the iPhone draws it
 * (`HSCustomSignedTalkPDFBuilder`): the navy heading with the reference, the title, the trade and week, the purpose and a card
 * a person with their signature. Every fact on it is the page's own ([ToolboxTalkDocument]), so the rulebook's; nothing is
 * worked out here. Any other talk is the rulebook's own page (`toolboxTalkPdfLayout`, drawn by [ToolboxTalkPdfFiles]): it has
 * no layout for this sheet yet.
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
    private const val SLATE = 0xFF5B6B80.toInt()
    private const val LABEL = 0xFF9AA6B4.toInt()
    private const val LINE = 0xFFE6EEF5.toInt()
    private const val CARD = 0xFFF6F9FC.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val HEADING = 0xFF9EB3CF.toInt()
    private const val REF = 0xFF8099B8.toInt()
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
        Drawer(document, words, page).apply { signatureSheet() }.texts

    /** A stored signature (iOS PNG, or web's `data:` address of one); null when it is no picture. */
    internal fun signature(base64: String?): Bitmap? = signatureBytes(base64)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    internal fun signatureBytes(base64: String?): ByteArray? = try {
        base64?.substringAfter("base64,")?.trim()?.ifEmpty { null }?.let { Base64.decode(it, Base64.DEFAULT) }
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
            canvas.drawText(asWritten(text), x, baseline, paint)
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
            lines(laid(word(R.string.hsp_footer_custom, document.reference), 9.5f, false, LABEL, WIDTH), MARGIN, PAGE_H - 28f)
        }

        /** Room for [height] more on this page, or a new page. */
        private fun room(height: Float) {
            if (y + height > BOTTOM) newPage()
        }

        private fun heading() {
            newPage()
            rect(0f, 0f, PAGE_W.toFloat(), 92f, NAVY)
            rect(0f, 92f, PAGE_W.toFloat(), 4f, AMBER)
            val brand = paint(13f, true, WHITE)
            text(word(R.string.hsp_brand_first), MARGIN, 28f, brand)
            text(word(R.string.hsp_brand_second), MARGIN + brand.measureText(word(R.string.hsp_brand_first) + " "), 28f, paint(13f, true, CYAN))
            text(word(R.string.hsp_heading_custom), MARGIN, 48f, paint(11f, false, HEADING))
            // An uploaded talk's reference is a long code: it starts further left, where the iPhone's runs off the page.
            val reference = laid(document.reference, 11f, true, WHITE, 270f)
            val x = minOf(PAGE_W - 126f, RIGHT - (reference.lines.maxOfOrNull { reference.paint.measureText(it) } ?: 0f))
            text(word(R.string.hsp_ref), x, 24f, paint(10f, true, REF))
            lines(reference, x, 40f)
            y = 114f
        }

        /** [text] line by line, going on to the next page where this one ends. */
        private fun paragraph(text: String, size: Float, bold: Boolean = false, colour: Int) {
            val laid = laid(text, size, bold, colour, WIDTH)
            for (line in laid.lines) {
                room(laid.step)
                text(line, MARGIN, y, laid.paint)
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

    /** `staffTradeLabel`'s answer for a person with no trade. */
    private const val NO_TRADE = "—"
}
