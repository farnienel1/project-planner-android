package us.projectplanner.android.ui.pdf

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.LayoutOp
import us.projectplanner.android.rulebook.parseDrawingLayout

/**
 * The layout-op renderer draws a rulebook layout op by op, in order, and decides nothing (iOS
 * `SiteAuditReportLayoutTests.testRendererDrawsEveryOpIntoAPdf`). The layout here has the shapes `siteAuditReportLayout`
 * answers in rulebook 1.122.2 (every op kind and optional key); the real layouts are checked on the emulator
 * (`SiteAuditReportRulesTest`).
 */
class LayoutOpRendererTest {
    private val layoutJson = """
        {"page":{"width":595.28,"height":841.89},"fileName":"SiteAudit_C646_General_17Nov26.pdf","reference":"SA-C646-1",
         "pages":[
          {"number":1,"ops":[
            {"kind":"rect","x":0,"y":0,"w":595.28,"h":118,"fill":"#0B1020"},
            {"kind":"rect","x":32,"y":200,"w":531.28,"h":90,"fill":"#FFFFFF","stroke":"#EEF0F3","radius":8},
            {"kind":"image","ref":"logo","x":450,"y":24,"w":40,"h":30},
            {"kind":"text","x":32,"baseline":40.5,"size":9,"bold":true,"color":"#D9DCE3","text":"SITE AUDIT REPORT"},
            {"kind":"circle","cx":57,"cy":218,"r":11,"fill":"#185FA5"},
            {"kind":"line","x1":0,"y1":781.89,"x2":595.28,"y2":781.89,"color":"#EEF0F3","width":1},
            {"kind":"line","x1":260,"y1":240,"x2":549,"y2":240,"color":"#EEF0F3","width":0.75,"dash":[2,2]},
            {"kind":"image","ref":"i1","x":46,"y":250,"w":200,"h":150}
          ]},
          {"number":2,"ops":[
            {"kind":"image","ref":"i2","x":46,"y":40,"w":200,"h":150},
            {"kind":"text","x":32,"baseline":800,"size":9,"bold":false,"color":"#6B7280","text":"Page 2 of 2"},
            {"kind":"sparkle"}
          ]}
         ]}
    """.trimIndent()

    private class Recorder(val pictures: Set<String>, val tooLarge: Set<String> = emptySet()) : LayoutCanvas {
        val calls = mutableListOf<String>()
        override fun startPage(number: Int, width: Double, height: Double) { calls += "start $number ${width}x$height" }
        override fun finishPage() { calls += "finish" }
        override fun rect(op: LayoutOp.Rect) { calls += "rect ${op.fill} ${op.stroke} ${op.radius}" }
        override fun line(op: LayoutOp.Line) { calls += "line ${op.width} ${op.dash}" }
        override fun circle(op: LayoutOp.Circle) { calls += "circle ${op.fill}" }
        override fun text(op: LayoutOp.Text, width: Double) { calls += "text ${op.text} ${op.bold} $width" }
        override fun image(op: LayoutOp.Image): Boolean {
            if (op.ref in tooLarge) throw OutOfMemoryError("no room for ${op.ref}")
            return (op.ref in pictures).also { if (it) calls += "image ${op.ref}" }
        }
        override fun missingImage(op: LayoutOp.Image) { calls += "grey ${op.ref} ${op.w}x${op.h}" }
    }

    private fun layout() = parseDrawingLayout(Json.parseToJsonElement(layoutJson))!!

    @Test fun everyOpIsDrawnInOrderWhereTheRulebookPutIt() {
        val layout = layout()
        assertEquals("SiteAudit_C646_General_17Nov26.pdf", layout.fileName)
        val canvas = Recorder(setOf("logo", "i2"))
        val drawn = LayoutOpRenderer.render(layout, listOf(88.1, 41.0), canvas)
        assertEquals(
            listOf(
                "start 1 595.28x841.89",
                "rect #0B1020 null 0.0",
                "rect #FFFFFF #EEF0F3 8.0",
                "image logo",
                "text SITE AUDIT REPORT true 88.1",
                "circle #185FA5",
                "line 1.0 null",
                "line 0.75 [2.0, 2.0]",
                "grey i1 200.0x150.0",
                "finish",
                "start 2 595.28x841.89",
                "image i2",
                "text Page 2 of 2 false 41.0",
                "finish",
            ),
            canvas.calls,
        )
        assertEquals(11, drawn.size)
        assertEquals(listOf("SITE AUDIT REPORT", "Page 2 of 2"), drawn.mapNotNull { it.text })
        assertEquals(DrawnOp(2, "sparkle"), drawn.last())
    }

    @Test fun aPhotoThatDidNotLoadIsTheGreyBoxOfTheSameSize() {
        val canvas = Recorder(emptySet())
        LayoutOpRenderer.render(layout(), listOf(1.0, 1.0), canvas)
        assertTrue("grey logo 40.0x30.0" in canvas.calls)
        assertTrue("grey i1 200.0x150.0" in canvas.calls)
        assertTrue("grey i2 200.0x150.0" in canvas.calls)
    }

    /** A photo there is no memory for is a grey box like one that could not be read, and the rest is drawn. */
    @Test fun aPhotoThereIsNoMemoryForIsAGreyBoxAndCounted() {
        val canvas = Recorder(setOf("logo", "i2"), tooLarge = setOf("i1"))
        val drawn = LayoutOpRenderer.render(layout(), listOf(1.0, 1.0), canvas)
        assertTrue("grey i1 200.0x150.0" in canvas.calls)
        assertTrue("image i2" in canvas.calls)
        assertEquals("finish", canvas.calls.last())
        assertEquals(listOf("i1"), drawn.mapNotNull { it.greyBox })
        assertEquals(listOf("logo", "i1", "i2"), LayoutOpRenderer.render(layout(), listOf(1.0, 1.0), Recorder(emptySet())).mapNotNull { it.greyBox })
    }

    @Test fun anAnswerThatIsNotALayoutIsNoLayout() {
        assertNull(parseDrawingLayout(null))
        assertNull(parseDrawingLayout(Json.parseToJsonElement("""{"pages":[]}""")))
        assertNull(parseDrawingLayout(Json.parseToJsonElement("""{"page":{"width":1,"height":1}}""")))
        assertNull(parseDrawingLayout(Json.parseToJsonElement("""{"page":{"width":1,"height":1},"pages":[{"number":1,"ops":[3]}]}""")))
    }

    @Test fun coloursAreTheLayoutsHex() {
        assertEquals(0xFF0B1020.toInt(), LayoutOpRenderer.color("#0B1020"))
        assertEquals(0xFFEEF0F3.toInt(), LayoutOpRenderer.color("EEF0F3"))
        assertNull(LayoutOpRenderer.color("#FFF"))
        assertNull(LayoutOpRenderer.color("#GGGGGG"))
        assertNull(LayoutOpRenderer.color(null))
    }

    /** Every letter is drawn (rulebook 1.193.0): Arabic and Hebrew from right to left, the figures and words around them as they were written. */
    @Test fun aLineWithArabicOrHebrewKeepsItsOrder() {
        val mark = "\u200E"
        for (plain in listOf("", "Page 1 of 2", "\u0141ukasz \u00b7 07:30\u201318:00", "\u0418\u0432\u0430\u043d", "\u4e2d\u6587 5")) assertEquals(plain, asWritten(plain))
        val name = "\u0645\u062d\u0645\u062f \u0639\u0644\u064a"
        assertEquals("a name of two words stays one run", mark + name, asWritten(name))
        assertEquals("the hours after it stay as written", "$mark$name$mark 07:30\u201318:00", asWritten("$name 07:30\u201318:00"))
        val cohen = "\u05db\u05d4\u05df"
        assertEquals("${mark}Checked by $cohen$mark (12) today", asWritten("Checked by $cohen (12) today"))
        assertEquals("a word comes first, so nothing is needed", "$mark$cohen signed 12", asWritten("$cohen signed 12"))
    }

    /** What [LayoutOpPdf] draws of a line: to the rulebook's width, but never spread out for a letter the rulebook measures wide. */
    @Test fun aLineIsDrawnToItsWidthAndNeverSpreadOut() {
        val asked = mutableListOf<String>()
        val measure = { text: String -> asked += text; 100f }
        assertEquals("Page 1" to 1.1f, lineToDraw("Page 1", 110.0, measure))
        assertEquals("narrowed as far as it needs", "Page 1" to 0.5f, lineToDraw("Page 1", 50.0, measure))
        assertEquals("not past a fifth wider", "Page 1" to 1.2f, lineToDraw("Page 1", 170.0, measure))
        assertEquals("no width: as it is", "Page 1" to 1f, lineToDraw("Page 1", 0.0, measure))
        val name = "\u0645\u062d\u0645\u062f"
        assertEquals("\u200E$name\u200E 5", lineToDraw("$name 5", 100.0, measure).first)
        assertEquals("measured as it is drawn", "\u200E$name\u200E 5", asked.last())
    }
}
