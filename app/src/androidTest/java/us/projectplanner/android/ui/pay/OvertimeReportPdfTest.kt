package us.projectplanner.android.ui.pay

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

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

    private fun texts(content: OvertimeReportContent) = OvertimeReportPdf.drawPages(content) {
        Canvas(Bitmap.createBitmap(OvertimeReportLayout.PAGE_WIDTH, OvertimeReportLayout.PAGE_HEIGHT, Bitmap.Config.ARGB_8888))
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
        assertEquals("the company beside the title and under it", 2, texts.count { it.shown == company })
        for (value in listOf(person, period, total)) assertTrue("\"$value\" is cut", texts.any { it.shown == value })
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
}
