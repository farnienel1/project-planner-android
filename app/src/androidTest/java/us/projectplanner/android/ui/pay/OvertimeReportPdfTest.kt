package us.projectplanner.android.ui.pay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.Layout
import android.text.TextPaint
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.DocumentBrandBox
import us.projectplanner.android.rulebook.DocumentBrandLine
import us.projectplanner.android.rulebook.DocumentBrandRow
import us.projectplanner.android.rulebook.PayeClaimReportCaptions
import us.projectplanner.android.ui.pdf.asWritten
import us.projectplanner.android.ui.pdf.linesAsWritten

/** [OvertimeReportPdf] shows every name, number and total whole: they wrap or are drawn smaller, never cut with "…". */
@RunWith(AndroidJUnit4::class)
class OvertimeReportPdfTest {
    private val company = "Northern and Eastern Counties Electrical Contracting and Building Services Partnership Limited"
    private val person = "Alexandria Wilhelmina Featherstonehaugh-Cholmondeley Papadopoulos-Montgomery"
    private val period = "Wednesday 30 September 2026 – Saturday 31 October 2026 (monthly payrun)"
    private val total = "1,234 hours 45 minutes · CA$1,234,567.89 and £12,345,678.90"

    private fun content(
        companyName: String = "Raccord", personName: String = "Ada Booked", shownPeriod: String = "26 Oct – 25 Nov", totalValue: String = "2 hours",
        job: String = "J-1 Site One", outOfDate: String = "", rows: Int = 1,
    ) = OvertimeReportContent(
        title = "Overtime report", companyName = companyName, personName = personName, period = shownPeriod, generated = "26 Nov 2026, 09:07",
        columns = listOf("Day", "Job", "Start–Finish", "Overtime"),
        rows = List(rows) { OvertimeReportTableRow("Thu 29 Oct", job, "07:00–18:00", "2 hours ×1.5") },
        totalLabel = "Total overtime", totalValue = totalValue, emptyMessage = "No overtime.", footer = "Made by Pat Lee", outOfDateNote = outOfDate,
    )

    private val captions = PayeClaimReportCaptions("Company", "Name", "Generated", "Period", "Items", "Evidence", "Date", "Job number", "Amount", "Approved by", "Agreed with")

    /** The company's row as `documentBrandRow` places it: a logo and the name on two lines, ending at the right margin. */
    private val brand = (OvertimeReportLayout.PAGE_WIDTH - OvertimeReportLayout.MARGIN).let { right ->
        PayReportBrand(
            Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888),
            DocumentBrandRow(
                width = 170f, height = 44f, logo = DocumentBrandBox(right - 170, 2f, 60f, 40f), tile = null, nameX = right - 100, nameSize = 12f,
                lines = listOf(DocumentBrandLine("Raccord", 18f), DocumentBrandLine("Electrical Limited", 34f)), nameRest = emptyList(),
            ),
        )
    }

    private fun texts(content: OvertimeReportContent, brand: PayReportBrand? = null): List<OvertimeReportPdfText> {
        val count = OvertimeReportPdf.pageCount(content, brand)
        var drawn = 0
        val texts = OvertimeReportPdf.drawPages(content, OvertimeReportFrame(captions, brand, List(count) { "Page ${it + 1} of $count" })) {
            drawn++
            Canvas(Bitmap.createBitmap(OvertimeReportLayout.PAGE_WIDTH, OvertimeReportLayout.PAGE_HEIGHT, Bitmap.Config.ARGB_8888))
        }
        assertEquals("as many pages as were counted", count, drawn)
        assertEquals("each page has its number", List(count) { "Page ${it + 1} of $count" }, texts.filter { it.shown.startsWith("Page ") }.map { it.shown })
        return texts
    }

    private fun OvertimeReportPdfText.insidePage() =
        x >= OvertimeReportLayout.MARGIN - 0.5f && x + width <= OvertimeReportLayout.PAGE_WIDTH - OvertimeReportLayout.MARGIN + 0.5f &&
            y + height <= OvertimeReportLayout.PAGE_HEIGHT

    /** No two texts of a page are drawn over each other. */
    private fun assertNothingOverlaps(texts: List<OvertimeReportPdfText>) = texts.forEachIndexed { i, a ->
        texts.drop(i + 1).filter { it.page == a.page }.forEach { b ->
            val apart = a.x + a.width <= b.x + 0.5f || b.x + b.width <= a.x + 0.5f || a.y + a.height <= b.y + 0.5f || b.y + b.height <= a.y + 0.5f
            assertTrue("\"${a.shown}\" is drawn over \"${b.shown}\"", apart)
        }
    }

    @Test fun aLongCompanyPersonPeriodAndTotalAreWhole() {
        val texts = texts(content(company, person, period, total, outOfDate = "This report is out of date: the hours of two bookings changed after it was made."))
        assertTrue(texts.none { "…" in it.shown })
        for (value in listOf(company, person, period, total)) assertTrue("\"$value\" is cut", texts.any { it.shown == value })
        assertTrue(texts.all { it.insidePage() })
        assertNothingOverlaps(texts)
    }

    /** iOS `drawTitleBlock`: "Project Planner" under the title, the company's logo and name beside it, the four values under their captions. */
    @Test fun theHeadingHasTheCompanysRowTheProductAndTheCaptions() {
        val texts = texts(content(outOfDate = "Out of date."), brand)
        val shown = texts.map { it.shown }
        assertTrue("$shown", shown.containsAll(listOf(
            "Overtime report", "Project Planner", "Electrical Limited", "COMPANY", "Raccord", "NAME", "Ada Booked", "GENERATED", "26 Nov 2026, 09:07", "PERIOD", "26 Oct – 25 Nov", "Page 1 of 1",
        )))
        assertEquals("the company beside the title and under its caption", 2, texts.count { it.shown == "Raccord" })
        fun at(words: String) = texts.last { it.shown == words }
        for ((caption, value) in listOf("COMPANY" to "Raccord", "NAME" to "Ada Booked", "GENERATED" to "26 Nov 2026, 09:07", "PERIOD" to "26 Oct – 25 Nov")) {
            assertEquals("$caption is over $value", at(caption).x, at(value).x)
            assertTrue("$caption is over $value", at(caption).y + at(caption).height <= at(value).y + 0.5f)
        }
        assertTrue(texts.all { it.insidePage() })
        assertNothingOverlaps(texts)
    }

    @Test fun aLongHeadingOnTheNextPageIsWhole() {
        val texts = texts(content(company, person, period, rows = 40))
        assertTrue(texts.maxOf { it.page } >= 2)
        assertTrue(texts.any { it.page == 2 && it.shown == "Overtime report · $person · $period" })
        assertTrue(texts.none { "…" in it.shown })
        assertNothingOverlaps(texts)
    }

    @Test fun aLongJobNumberWrapsAndItsRowGrows() {
        val job = "RACCORD-2026-000123456789-PHASE-2-BLOCK-C-LEVEL-14-PLANTROOM Site One"
        val texts = texts(content(job = job, rows = 2))
        assertEquals(2, texts.count { it.shown == job })
        assertNothingOverlaps(texts)
    }

    @Test fun shortValuesKeepTheirSize() {
        val texts = texts(content())
        assertEquals(12.5f, texts.single { it.shown == "Ada Booked" }.size)
        assertEquals(12.5f, texts.single { it.shown == "26 Oct – 25 Nov" }.size)
        assertEquals(20f, texts.single { it.shown == "2 hours" }.size)
        assertEquals(31f, texts.single { it.shown == "Overtime report" }.size)
    }

    /** Rulebook 1.193.0's order of letters, in the reports' own text: a name in Arabic does not turn its line round. */
    @Test fun aLineThatStartsInArabicStillRunsFromTheLeft() {
        val name = "\u0645\u062d\u0645\u062f"
        for (text in listOf("$name 07:30", "Site One 07:30")) {
            val lines = linesAsWritten(text, TextPaint(), 300f)
            assertEquals(asWritten(text), lines.text.toString())
            assertEquals(text, Layout.DIR_LEFT_TO_RIGHT, lines.getParagraphDirection(0))
        }
    }

    /** The whole report with names in Arabic and Hebrew: made, and every word of them on its pages. */
    @Test fun aReportWithArabicAndHebrewNamesIsMadeWhole() {
        val name = "\u0645\u062d\u0645\u062f 12"
        val site = "\u05d0\u05ea\u05e8 7 J-1"
        val texts = texts(content(companyName = "$name $company", personName = name, job = site, rows = 40), brand)
        assertTrue(texts.any { it.shown == asWritten(name) })
        assertEquals(40, texts.count { it.shown == asWritten(site) })
        assertTrue(texts.any { it.shown == asWritten("$name $company") })
        assertTrue(texts.none { "…" in it.shown })
        assertNothingOverlaps(texts)
    }
}
