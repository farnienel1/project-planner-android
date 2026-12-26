package us.projectplanner.android.ui.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ProjectPlannerApp
import us.projectplanner.android.rulebook.LayoutOp
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.siteAuditReportColors
import us.projectplanner.android.rulebook.siteAuditReportFixtureForApps
import us.projectplanner.android.rulebook.siteAuditReportLayout
import us.projectplanner.android.rulebook.siteAuditReportTextWidths
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.site.SiteAuditPdfFiles
import java.io.File
import kotlin.math.abs

/**
 * Every layout of the rulebook's shared fixture (`siteAuditReportFixtureForApps`, RULEBOOK §29) is drawn by Android's real
 * renderer ([LayoutOpPdf] through [SiteAuditPdfFiles]), as iOS `SiteAuditReportLayoutTests.testRendererDrawsEveryOpIntoAPdf`:
 * every op is drawn (`opCount`), every text line in order (`pages`), the PDF has `pageCount` pages, the file keeps the
 * rulebook's name unless it is over 255 bytes (then `SiteAudit.pdf`), a picture that loaded is drawn and one that did not
 * is the `SITE_AUDIT_REPORT_COLORS.border` grey box. Uses the app's own engine (one sandbox per process).
 */
@RunWith(AndroidJUnit4::class)
class SiteAuditReportFixturePdfTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val engine: RulebookEngine by lazy {
        (context.applicationContext as ProjectPlannerApp).engine.also { runBlocking { it.start() } }
    }

    private fun picture(colour: Int): File = File(context.cacheDir, "fixture-picture-$colour.png").also { file ->
        val bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun close(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) <= 4 && abs(Color.green(a) - Color.green(b)) <= 4 && abs(Color.blue(a) - Color.blue(b)) <= 4

    @Test fun everyFixtureLayoutIsDrawnWhole(): Unit = runBlocking {
        val fixture = engine.siteAuditReportFixtureForApps()!!
        val inputs = (fixture["inputs"] as JsonArray).map { it.jsonObject }
        val expected = (fixture["expected"] as JsonArray).map { it.jsonObject }
        val grey = engine.siteAuditReportColors()!!.getValue("border")
        val red = picture(Color.RED)
        var greyChecked = 0
        var pictureChecked = 0
        for (entry in inputs) {
            val name = entry.text("name")!!
            val want = expected.first { it.text("name") == name }
            val layout = engine.siteAuditReportLayout(entry["input"]!!.jsonObject)!!
            val widths = engine.siteAuditReportTextWidths(layout)!!
            // Every other picture loaded; the rest are the grey box.
            val images = layout.pages.flatMap { p -> p.ops.filterIsInstance<LayoutOp.Image>().map { p.number to it } }
            val loaded = images.filterIndexed { i, _ -> i % 2 == 0 }.mapNotNull { it.second.ref }.toSet()
            val pictures = loaded.associateWith { red }

            val out = File(context.cacheDir, "fixture-$name.pdf")
            val drawn = LayoutOpPdf(pictures, grey) { android.graphics.BitmapFactory.decodeFile(it.path) }.write(layout, widths, out)
            assertEquals("$name: every op drawn", (want["opCount"] as JsonPrimitive).intOrNull, drawn.size)
            val wantLines = (want["pages"] as JsonArray).map { page -> (page as JsonArray).map { (it as JsonPrimitive).content } }
            assertEquals("$name: every line drawn in order", wantLines.flatten(), drawn.mapNotNull { it.text })
            val pageCount = (want["pageCount"] as JsonPrimitive).intOrNull
            ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { pdf ->
                    assertEquals("$name: PDF pages", pageCount, pdf.pageCount)
                    for ((pageNumber, op) in images) {
                        pdf.openPage(pageNumber - 1).use { page ->
                            val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val x = (op.x + op.w / 2).toInt().coerceIn(0, bitmap.width - 1)
                            val y = (op.y + op.h / 2).toInt().coerceIn(0, bitmap.height - 1)
                            val pixel = bitmap.getPixel(x, y)
                            if (op.ref in loaded) {
                                assertTrue("$name ${op.ref}: the picture is drawn", close(pixel, Color.RED))
                                pictureChecked += 1
                            } else {
                                assertTrue("$name ${op.ref}: the grey box", close(pixel, LayoutOpRenderer.color(grey)!!))
                                greyChecked += 1
                            }
                            bitmap.recycle()
                        }
                    }
                }
            }
            out.delete()

            // The app's writer: the rulebook's file name, or `SiteAudit.pdf` when it is too long for the file system.
            val written = SiteAuditPdfFiles { File(context.cacheDir, "fixture-files") }.write(layout, widths, pictures, grey, maxLongEdge = 1280)!!
            assertEquals("$name: every grey box is told", images.mapNotNull { it.second.ref }.toSet() - loaded, written.greyBoxes)
            val file = written.file
            val fileName = want.text("fileName")!!
            val wantName = if (fileName.toByteArray(Charsets.UTF_8).size > SiteAuditPdfFiles.MAX_NAME_BYTES) SiteAuditPdfFiles.FALLBACK_NAME else fileName
            assertEquals("$name: file name", wantName, file.name)
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { assertEquals("$name: written pages", pageCount, it.pageCount) }
            }
        }
        assertTrue("some grey boxes were checked", greyChecked > 0)
        assertTrue("some pictures were checked", pictureChecked > 0)
        File(context.cacheDir, "fixture-files").deleteRecursively()
        red.delete()
        Unit
    }
}
