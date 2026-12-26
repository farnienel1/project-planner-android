package us.projectplanner.android.ui.pdf

import us.projectplanner.android.rulebook.DrawingLayout
import us.projectplanner.android.rulebook.LayoutOp

/**
 * Where [LayoutOpRenderer] draws: one page at a time, each op exactly where the rulebook put it (PDF points, top-left
 * origin). [LayoutOpPdf] draws into Android's `PdfDocument`; tests record the calls.
 */
interface LayoutCanvas {
    fun startPage(number: Int, width: Double, height: Double)
    fun finishPage()
    fun rect(op: LayoutOp.Rect)
    fun line(op: LayoutOp.Line)
    fun circle(op: LayoutOp.Circle)

    /** Draws [op] from its baseline, stretched or narrowed to exactly [width] (the rulebook's width of the line). */
    fun text(op: LayoutOp.Text, width: Double)

    /** Draws the loaded picture of [op] into its box. False when there is none (or it could not be read). */
    fun image(op: LayoutOp.Image): Boolean

    /** The box of a picture that could not be drawn, so the layout is unchanged (iOS and web: a grey box). */
    fun missingImage(op: LayoutOp.Image)
}

/**
 * One op drawn (iOS `SiteAuditPDFBuilder.DrawnOp`): the page number, the kind and, for text, the text. [greyBox]: the ref of a
 * picture that could not be drawn, so its box is grey.
 */
data class DrawnOp(val page: Int, val kind: String, val text: String? = null, val greyBox: String? = null)

/**
 * Draws a rulebook layout ([DrawingLayout]: `siteAuditReportLayout`, and any later report laid out the same way) op by op,
 * in order, the twin of iOS `SiteAuditPDFBuilder.render` and web `lib/siteAudit/siteAuditReportPdf.ts`. Decides nothing:
 * no wrapping, sizing, page breaks or words happen here.
 */
object LayoutOpRenderer {
    /**
     * Draws every page of [layout] onto [canvas]. [textWidths] is the rulebook's width of each text op, in drawing order
     * (`siteAuditReportTextWidths`). Returns what was drawn, in order.
     */
    fun render(layout: DrawingLayout, textWidths: List<Double>, canvas: LayoutCanvas): List<DrawnOp> {
        val drawn = ArrayList<DrawnOp>()
        var textIndex = 0
        for (page in layout.pages) {
            canvas.startPage(page.number, layout.width, layout.height)
            for (op in page.ops) {
                when (op) {
                    is LayoutOp.Rect -> canvas.rect(op).also { drawn += DrawnOp(page.number, "rect") }
                    is LayoutOp.Line -> canvas.line(op).also { drawn += DrawnOp(page.number, "line") }
                    is LayoutOp.Circle -> canvas.circle(op).also { drawn += DrawnOp(page.number, "circle") }
                    is LayoutOp.Text -> {
                        canvas.text(op, textWidths.getOrElse(textIndex) { 0.0 })
                        textIndex += 1
                        drawn += DrawnOp(page.number, "text", op.text)
                    }
                    is LayoutOp.Image -> {
                        // A picture there is no memory for is one that could not be read: the rest of the report is still drawn.
                        val shown = try {
                            canvas.image(op)
                        } catch (e: OutOfMemoryError) {
                            false
                        }
                        if (!shown) canvas.missingImage(op)
                        drawn += DrawnOp(page.number, "image", greyBox = op.ref.takeUnless { shown })
                    }
                    is LayoutOp.Unknown -> drawn += DrawnOp(page.number, op.kind)
                }
            }
            canvas.finishPage()
        }
        return drawn
    }

    /** `#RRGGBB` as an opaque ARGB colour int; null for anything else (the op is then drawn as iOS draws a missing colour). */
    fun color(hex: String?): Int? {
        val digits = hex?.removePrefix("#") ?: return null
        if (digits.length != 6) return null
        val rgb = digits.toIntOrNull(16) ?: return null
        return (0xFF shl 24) or rgb
    }
}
