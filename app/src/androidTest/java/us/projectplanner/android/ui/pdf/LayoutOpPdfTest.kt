package us.projectplanner.android.ui.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.DrawingLayout
import us.projectplanner.android.rulebook.LayoutOp
import us.projectplanner.android.rulebook.LayoutPage
import java.io.File

/**
 * The layout-op PDF (parity A53, iOS `SiteAuditPDFBuilder.render`) writes a real PDF with Android's `PdfDocument`: one page
 * per layout page at the layout's size, every op drawn in order, a loaded picture drawn and a missing one as the grey box.
 * The shared fixture's layouts are checked against the rulebook in `SiteAuditReportRulesTest` (core:rulebook).
 */
@RunWith(AndroidJUnit4::class)
class LayoutOpPdfTest {
    private val cache get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    @Test fun everyPageAndOpIsWritten() {
        val picture = File(cache, "layout-op-picture.png")
        Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }.also { b ->
            picture.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            b.recycle()
        }
        val layout = DrawingLayout(
            595.28, 841.89,
            listOf(
                LayoutPage(1, listOf(
                    LayoutOp.Rect(0.0, 0.0, 595.28, 118.0, "#0B1020", null, 0.0),
                    LayoutOp.Rect(32.0, 200.0, 531.28, 90.0, "#FFFFFF", "#EEF0F3", 8.0),
                    LayoutOp.Text(32.0, 40.5, 9.0, true, "#D9DCE3", "SITE AUDIT REPORT"),
                    LayoutOp.Circle(57.0, 218.0, 11.0, "#185FA5"),
                    LayoutOp.Line(260.0, 240.0, 549.0, 240.0, "#EEF0F3", 0.75, listOf(2.0, 2.0)),
                    LayoutOp.Image("i1", 46.0, 250.0, 200.0, 150.0),
                    LayoutOp.Image("i2", 46.0, 420.0, 200.0, 150.0),
                )),
                LayoutPage(2, listOf(LayoutOp.Text(32.0, 800.0, 9.0, false, "#6B7280", "Page 2 of 2"))),
            ),
            "SiteAudit_P1_Snags_7Dec26.pdf", "SA-P1-1",
        )
        val out = File(cache, "layout-op-test.pdf")
        val drawn = LayoutOpPdf(mapOf("i1" to picture)) { BitmapFactory.decodeFile(it.path) }.write(layout, listOf(88.0, 41.0), out)
        assertEquals(8, drawn.size)
        assertEquals(listOf("SITE AUDIT REPORT", "Page 2 of 2"), drawn.mapNotNull { it.text })
        ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                assertEquals(2, pdf.pageCount)
                pdf.openPage(0).use { page ->
                    assertEquals(595, page.width)
                    assertEquals(842, page.height)
                }
            }
        }
        out.delete()
        picture.delete()
    }
}
