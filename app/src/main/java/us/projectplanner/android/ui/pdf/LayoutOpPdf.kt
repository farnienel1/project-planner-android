package us.projectplanner.android.ui.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import us.projectplanner.android.rulebook.DrawingLayout
import us.projectplanner.android.rulebook.LayoutOp
import java.io.File

/**
 * Draws a rulebook layout into a PDF file with Android's [PdfDocument] (owner Q33), through [LayoutOpRenderer]. Pictures
 * come from [pictures] (ref → a file on the phone), decoded one at a time as their op is drawn. [PdfDocument] keeps what is drawn
 * until the file is written, so [decode] gives a photo no larger than it must be; one there is no memory for is a grey box.
 *
 * Text: the rulebook lays text out in Helvetica / Helvetica-Bold, which Android does not have. Each line is drawn in the
 * phone's sans-serif (bold for bold) from the rulebook's baseline and stretched or narrowed to the rulebook's own width of
 * that line (`siteAuditReportTextWidth`), so no line is wrapped again or runs past where the layout ends it. The letter
 * shapes differ from Helvetica (known issue #77). A letter Helvetica lacks comes from another of the phone's fonts, and
 * the rulebook measures some of those a little wide (1.193.0), so a line is never stretched past [MAX_STRETCH].
 *
 * [missingPictureFill] (`#RRGGBB`) fills the box of a picture that could not be drawn, so the layout is unchanged: the
 * site audit report passes `SITE_AUDIT_REPORT_COLORS.border` (#EEF0F3, the grey iOS and web use).
 */
class LayoutOpPdf(
    private val pictures: Map<String, File>,
    private val missingPictureFill: String,
    private val decode: (File) -> Bitmap?,
) : LayoutCanvas {
    private val document = PdfDocument()
    private var page: PdfDocument.Page? = null
    private val canvas: Canvas? get() = page?.canvas

    /** Writes [layout] to [file]. Throws when the file cannot be written; the caller deletes it then. */
    fun write(layout: DrawingLayout, textWidths: List<Double>, file: File): List<DrawnOp> = try {
        val drawn = LayoutOpRenderer.render(layout, textWidths, this)
        file.outputStream().use(document::writeTo)
        drawn
    } finally {
        page?.let(document::finishPage)
        page = null
        document.close()
    }

    override fun startPage(number: Int, width: Double, height: Double) {
        val info = PdfDocument.PageInfo.Builder(Math.round(width).toInt(), Math.round(height).toInt(), number).create()
        page = document.startPage(info)
    }

    override fun finishPage() {
        page?.let(document::finishPage)
        page = null
    }

    override fun rect(op: LayoutOp.Rect) {
        val c = canvas ?: return
        val box = RectF(op.x.toFloat(), op.y.toFloat(), (op.x + op.w).toFloat(), (op.y + op.h).toFloat())
        val r = op.radius.toFloat()
        LayoutOpRenderer.color(op.fill)?.let { fill ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill; style = Paint.Style.FILL }
            if (r > 0) c.drawRoundRect(box, r, r, paint) else c.drawRect(box, paint)
        }
        LayoutOpRenderer.color(op.stroke)?.let { stroke ->
            // iOS strokes the box with a 1-point line.
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = stroke; style = Paint.Style.STROKE; strokeWidth = 1f }
            if (r > 0) c.drawRoundRect(box, r, r, paint) else c.drawRect(box, paint)
        }
    }

    override fun line(op: LayoutOp.Line) {
        val c = canvas ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LayoutOpRenderer.color(op.color) ?: Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = op.width.toFloat()
            op.dash?.let { pathEffect = DashPathEffect(floatArrayOf(it[0].toFloat(), it[1].toFloat()), 0f) }
        }
        c.drawLine(op.x1.toFloat(), op.y1.toFloat(), op.x2.toFloat(), op.y2.toFloat(), paint)
    }

    override fun circle(op: LayoutOp.Circle) {
        val c = canvas ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LayoutOpRenderer.color(op.fill) ?: Color.BLACK }
        c.drawCircle(op.cx.toFloat(), op.cy.toFloat(), op.r.toFloat(), paint)
    }

    override fun text(op: LayoutOp.Text, width: Double) {
        val c = canvas ?: return
        if (op.text.isEmpty()) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = LayoutOpRenderer.color(op.color) ?: Color.BLACK
            textSize = op.size.toFloat()
            typeface = if (op.bold) BOLD else REGULAR
        }
        val (text, scale) = lineToDraw(op.text, width, paint::measureText)
        paint.textScaleX = scale
        c.drawText(text, op.x.toFloat(), op.baseline.toFloat(), paint)
    }

    override fun image(op: LayoutOp.Image): Boolean {
        val c = canvas ?: return false
        val file = op.ref?.let(pictures::get) ?: return false
        val bitmap = decode(file) ?: return false
        try {
            // The box already has the picture's shape (`siteAuditReportPhotoBox`): the whole picture, never cropped.
            c.drawBitmap(bitmap, null, RectF(op.x.toFloat(), op.y.toFloat(), (op.x + op.w).toFloat(), (op.y + op.h).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        } finally {
            bitmap.recycle()
        }
        return true
    }

    override fun missingImage(op: LayoutOp.Image) {
        val c = canvas ?: return
        c.drawRect(RectF(op.x.toFloat(), op.y.toFloat(), (op.x + op.w).toFloat(), (op.y + op.h).toFloat()), Paint().apply { color = LayoutOpRenderer.color(missingPictureFill) ?: Color.LTGRAY })
    }

    private companion object {
        val REGULAR: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val BOLD: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
}

/** The phone's sans-serif is within a tenth of Helvetica's width; more than this only comes of a letter measured wide. */
internal const val MAX_STRETCH = 1.2f

/** [text] as it is drawn ([asWritten]), and how far it is stretched or narrowed to be [width] wide (never past [MAX_STRETCH]; 0: as it is). */
internal fun lineToDraw(text: String, width: Double, measure: (String) -> Float): Pair<String, Float> {
    val shown = asWritten(text)
    val measured = measure(shown)
    return shown to if (width > 0 && measured > 0f) (width / measured).toFloat().coerceAtMost(MAX_STRETCH) else 1f
}

/** An Arabic or Hebrew letter (Syriac, Thaana and N'Ko too), or a mark of theirs a figure may follow. */
private const val RIGHT_TO_LEFT = "(?=[\\p{L}\\u061b\\u061f])[\\u0590-\\u08ff\\ufb1d-\\ufdff\\ufe70-\\ufeff]"
private val ANY_RIGHT_TO_LEFT = Regex(RIGHT_TO_LEFT)
private val BEFORE_A_FIGURE = Regex("($RIGHT_TO_LEFT\\p{M}*)(?=[^\\p{L}\\u061b\\u061f]*[\\p{N}\\p{Sc}])")

/**
 * [text] so that Android draws it in the order it was written: an Arabic or Hebrew word from right to left, everything
 * around it, the figures after it too, from left to right as the rest of the page. The marks (U+200E) are never seen.
 * As the website's PDFs (`lib/pdf/pdfLetters.ts`).
 */
internal fun asWritten(text: String): String =
    if (!ANY_RIGHT_TO_LEFT.containsMatchIn(text)) text else "\u200E" + text.replace(BEFORE_A_FIGURE, "$1\u200E")

/** [text] on as many lines of [width] as it takes, in the order it was written ([asWritten]): from left to right whatever it starts with. */
internal fun linesAsWritten(
    text: String, paint: TextPaint, width: Float, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, fontPadding: Boolean = false,
): StaticLayout {
    val shown = asWritten(text)
    return StaticLayout.Builder.obtain(shown, 0, shown.length, paint, width.toInt().coerceAtLeast(1))
        .setAlignment(align)
        .setTextDirection(TextDirectionHeuristics.LTR)
        .setIncludePad(fontPadding)
        .build()
}
