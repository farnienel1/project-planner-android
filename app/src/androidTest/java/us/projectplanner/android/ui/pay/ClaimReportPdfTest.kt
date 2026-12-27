package us.projectplanner.android.ui.pay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PayeClaimReportCaptions
import us.projectplanner.android.ui.pay.claims.ClaimEvidenceContent
import us.projectplanner.android.ui.pay.claims.ClaimEvidenceHeading
import us.projectplanner.android.ui.pay.claims.ClaimReportContent
import us.projectplanner.android.ui.pay.claims.ClaimReportPages
import us.projectplanner.android.ui.pay.claims.ClaimReportTableRow
import us.projectplanner.android.ui.pay.claims.ClaimReportText
import us.projectplanner.android.ui.pay.claims.ClaimWords
import us.projectplanner.android.ui.pdf.asWritten
import java.io.File

/** [ClaimReportPages] prints every word of `payeClaimReportRows` whole, and as many pages as it counted before drawing. */
@RunWith(AndroidJUnit4::class)
class ClaimReportPdfTest {
    private val captions = PayeClaimReportCaptions("Company", "Name", "Generated", "Period", "Items", "Evidence", "Date", "Job number", "Amount", "Approved by", "Agreed with")
    private val words = ClaimWords(
        "", "", "", "", "", "", "", "", "", "", "", "Evidence", "", "", "", "", "", "", "", "", "", "It is listed instead.", "It could not be read.", emptyMap(),
    )
    private val row = ClaimReportTableRow("Thu 3 Dec", "J-1", "Tiling", "Mia Manager", "£120.00", "Bathroom, block B", "1 piece of evidence")
    private val heading = ClaimEvidenceHeading("Evidence 1 of 2: Photo 1", "Tiling", "Thu 3 Dec", "J-1", "£120.00", "Mia Manager", listOf("Bathroom, block B"))

    private fun content(rows: List<ClaimReportTableRow> = listOf(row), priceWork: Boolean = true, company: String = "Raccord", person: String = "Pat Paye") = ClaimReportContent(
        priceWork, "Price work report", company, person, "11 Dec 2026, 12:00 by Pat Paye", "26 Nov – 25 Dec",
        if (priceWork) listOf("Date", "Job number", "Item", "Approved by", "Amount") else listOf("Date", "Job number", "Item", "Amount"),
        rows, "No price work in this range.", rows.size, 2, "Total price work", "£120.00", "Raccord · Price work report · Pat Paye", captions,
    )

    private class Drawn(val pages: Int, val texts: List<ClaimReportText>, val sizes: List<Pair<Int, Int>>, val failed: Int)

    private fun drawn(content: ClaimReportContent, evidence: List<Pair<ClaimEvidenceHeading, ClaimEvidenceContent>> = emptyList()): Drawn {
        val count = ClaimReportPages(content, null, emptyList(), words) { _, _, _ -> null }.also { it.draw(evidence) }.number
        val sizes = mutableListOf<Pair<Int, Int>>()
        val pages = ClaimReportPages(content, null, List(count) { "Page ${it + 1} of $count" }, words) { n, w, h ->
            assertEquals("pages come in order", sizes.size + 1, n)
            sizes += w to h
            Canvas(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888))
        }
        pages.draw(evidence)
        assertEquals("as many pages as were counted", count, pages.number)
        return Drawn(count, pages.texts, sizes, pages.failed)
    }

    private fun assertWhole(drawn: Drawn) {
        for (t in drawn.texts) {
            assertTrue("cut: ${t.shown}", "…" !in t.shown)
            assertTrue("\"${t.shown}\" is inside the page", t.x >= ClaimReportPages.MARGIN - 0.5f && t.x + t.width <= ClaimReportPages.PAGE_WIDTH - ClaimReportPages.MARGIN + 0.5f && t.y + t.height <= ClaimReportPages.PAGE_HEIGHT)
        }
        drawn.texts.forEachIndexed { i, a ->
            drawn.texts.drop(i + 1).filter { it.page == a.page }.forEach { b ->
                val apart = a.x + a.width <= b.x + 0.5f || b.x + b.width <= a.x + 0.5f || a.y + a.height <= b.y + 0.5f || b.y + b.height <= a.y + 0.5f
                assertTrue("\"${a.shown}\" is drawn over \"${b.shown}\"", apart)
            }
        }
    }

    @Test fun theSummaryHasEveryWordOfTheReport() {
        val drawn = drawn(content())
        assertEquals(1, drawn.pages)
        val shown = drawn.texts.map { it.shown }
        assertTrue("$shown", shown.containsAll(listOf(
            "Price work report", "COMPANY", "Raccord", "NAME", "Pat Paye", "GENERATED", "11 Dec 2026, 12:00 by Pat Paye", "PERIOD", "26 Nov – 25 Dec",
            "Date", "Job number", "Item", "Approved by", "Amount", "Thu 3 Dec", "J-1", "Tiling", "Mia Manager", "£120.00", "Bathroom, block B", "1 piece of evidence",
            "ITEMS", "1", "EVIDENCE", "2", "Total price work", "Raccord · Price work report · Pat Paye", "Page 1 of 1",
        )))
        assertWhole(drawn)
        assertTrue("an expense has no approver", drawn(content(priceWork = false)).texts.none { it.shown == "Mia Manager" || it.shown == "Approved by" })
        assertTrue(drawn(content(rows = emptyList())).texts.any { it.shown == "No price work in this range." })
    }

    @Test fun longNamesAndLongListsAreWholeOverSeveralPages() {
        val long = "Northern and Eastern Counties Electrical Contracting and Building Services Partnership Limited"
        val tall = row.copy(name = long, description = "Took down the old ceiling, made good and painted. ".repeat(60).trim())
        val drawn = drawn(content(List(12) { row.copy(name = "$long $it") } + tall, company = long, person = "Alexandria Wilhelmina Featherstonehaugh-Cholmondeley Papadopoulos-Montgomery"))
        assertTrue("${drawn.pages} pages", drawn.pages >= 3)
        assertWhole(drawn)
        assertEquals("the heading of the table is on every page of it", drawn.texts.filter { it.shown == "Approved by" }.map { it.page }.distinct().size, drawn.texts.count { it.shown == "Approved by" })
        assertEquals("the total comes once, on the last page", listOf(drawn.pages), drawn.texts.filter { it.shown == "Total price work" }.map { it.page })
        val said = drawn.texts.filter { "ceiling" in it.shown || "painted" in it.shown }.joinToString("") { it.shown }
        assertEquals("nothing of the description is lost", tall.description, said.trim())
    }

    /** A person, a job, a long description and the evidence's note and caption in Arabic: made, and nothing of them lost. */
    @Test fun aReportInArabicIsMadeWhole() {
        val name = "\u0645\u062d\u0645\u062f 12"
        val long = "$name \u0633\u0642\u0641. ".repeat(120).trim()
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val picture = File(folder, "claim-report-arabic.png").apply {
            outputStream().use { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val drawn = drawn(
            content(rows = List(8) { row.copy(name = name) } + row.copy(name = name, description = long, evidenceNote = name), company = name, person = name),
            listOf(heading.copy(title = name, itemName = name, notes = listOf("$name \u05d0")) to ClaimEvidenceContent.Image(picture), heading to ClaimEvidenceContent.Note(name)),
        )
        assertWhole(drawn)
        val said = drawn.texts.filter { "\u0633\u0642\u0641" in it.shown }.joinToString("") { it.shown }
        assertEquals("nothing of the description is lost", asWritten(long), said.trim())
        fun on(page: Int, words: String) = assertTrue("\"$words\" is on page $page", drawn.texts.any { it.page == page && it.shown.replace("\u200E", "") == words })
        on(drawn.pages - 1, "$name \u05d0")
        on(drawn.pages, name)
    }

    /** One page for each piece of evidence, with its heading; a file that cannot be drawn is counted and says so. */
    @Test fun eachPieceOfEvidenceHasItsOwnPage() {
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val picture = File(folder, "claim-report-test.png").apply {
            outputStream().use { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val damaged = File(folder, "claim-report-test.bin").apply { writeText("not a picture") }
        val drawn = drawn(
            content(),
            listOf(
                heading to ClaimEvidenceContent.Image(picture),
                heading.copy(title = "Evidence 2 of 2: Invoice") to ClaimEvidenceContent.Note("Open it in the app."),
                heading.copy(title = "Damaged") to ClaimEvidenceContent.Image(damaged),
            ),
        )
        assertEquals(4, drawn.pages)
        assertEquals(listOf(2, 3, 4), listOf("Evidence 1 of 2: Photo 1", "Evidence 2 of 2: Invoice", "Damaged").map { title -> drawn.texts.single { it.shown == title }.page })
        assertEquals(3, drawn.texts.single { it.shown == "Open it in the app." }.page)
        assertEquals("the damaged one says so", 4, drawn.texts.single { it.shown == "It is listed instead." }.page)
        assertEquals(1, drawn.failed)
        assertTrue(drawn.texts.any { it.page == 4 && it.shown == "Page 4 of 4" })
        assertWhole(drawn)
    }

    /** Android keeps every picture drawn until the file is written: a photo of 2560 px is drawn at 1600, in 16-bit colour (3.8 MB, not 19.7). */
    @Test fun aLargePhotoIsDrawnSmallerInSixteenBitColour() {
        val photo = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "claim-report-large.jpg").apply {
            outputStream().use { Bitmap.createBitmap(2560, 1920, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        }
        val drawn = mutableListOf<Triple<Int, Int, Bitmap.Config?>>()
        val pages = ClaimReportPages(content(), null, emptyList(), words) { _, w, h ->
            object : Canvas(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)) {
                override fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: RectF, paint: Paint?) {
                    drawn += Triple(bitmap.width, bitmap.height, bitmap.config)
                    super.drawBitmap(bitmap, src, dst, paint)
                }
            }
        }
        pages.draw(listOf(heading to ClaimEvidenceContent.Image(photo)))
        assertEquals(listOf(Triple(1600, 1200, Bitmap.Config.RGB_565)), drawn)
        assertEquals(0, pages.failed)
    }

    /** `payeClaimReportRows` and `payeClaimEvidencePages` in the shape the script gives. */
    @Test fun theRulebooksRowsAreRead() {
        val rows = Json.parseToJsonElement(
            """{"documentTitle":"Expenses report","companyName":"Raccord","personName":"Pat Paye","generated":"g","period":"p","columns":["Date","Job number","Expense","Amount"],
            "rows":[{"date":"Thu 3 Dec","jobNumber":"—","name":"Fuel","approvedBy":"","amount":"£20.00","description":"Van","evidenceNote":"1 piece of evidence"}],
            "empty":"none","itemCount":1,"evidenceCount":3,"totalLabel":"Total expenses","totalAmount":"£20.00","footer":"f"}""",
        ).jsonObject
        val read = ClaimReportContent.of("expense", rows, captions)
        assertEquals(listOf(false, "Expenses report", 4, 1, 3, "£20.00", "f"), listOf(read.priceWork, read.title, read.columns.size, read.itemCount, read.evidenceCount, read.totalAmount, read.footer))
        assertEquals(ClaimReportTableRow("Thu 3 Dec", "—", "Fuel", "", "£20.00", "Van", "1 piece of evidence"), read.rows.single())
        val page = Json.parseToJsonElement("""{"evidenceTitle":"Evidence 1 of 1: Receipt","itemName":"Fuel","date":"Thu 3 Dec","jobNumber":"—","amount":"£20.00","approvedBy":"","notes":["Van",""]}""").jsonObject
        assertEquals(ClaimEvidenceHeading("Evidence 1 of 1: Receipt", "Fuel", "Thu 3 Dec", "—", "£20.00", "", listOf("Van")), ClaimReportContent.heading(page))
    }
}
