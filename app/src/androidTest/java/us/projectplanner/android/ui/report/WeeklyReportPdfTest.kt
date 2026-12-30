package us.projectplanner.android.ui.report

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.TextPaint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.WeeklyReport
import us.projectplanner.android.rulebook.DocumentBrandBox
import us.projectplanner.android.rulebook.DocumentBrandRow
import us.projectplanner.android.rulebook.WeeklyReportSection
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.rulebook.WeeklyReportWorkbookSheet
import java.io.File

/**
 * [WeeklyReportPdf] draws `weeklyReportSections` on A4 on its side: every heading, column, cell, empty word and note
 * whole (never "…"), inside the page and its column, with the table header again after a page break. The sections here
 * are in the shapes the rulebook gives; [CacheWeeklyReportFiles] writes both files.
 */
@RunWith(AndroidJUnit4::class)
class WeeklyReportPdfTest {
    private val cache get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun section(
        key: String, title: String, columns: List<String>, rows: List<List<String>>, tones: List<String?> = emptyList(), totals: Set<Int> = emptySet(),
        weights: List<Double>? = null, note: String? = null,
    ) = WeeklyReportSection(key = key, title = title, columns = columns, rows = rows, totalRows = totals, tones = tones, empty = "Nothing in $title", note = note, weights = weights)

    private val pay = section(
        "paySummary", "Pay Summary", listOf("Person", "Role", "Dates", "Line", "Hours", "Days", "Rate", "Pay"),
        listOf(
            listOf("Ada Booked", "Operative", "16–22 Nov", "Weekday overtime ×1.5 (4h × 1.5 = 6h)", "6h", "0.75", "£240.00/day", "£180.00"),
            listOf("Ada Booked total", "", "", "", "22h", "2.75", "", "£660.00"),
            listOf("Timesheet: Not started · no timesheet yet", "", "", "", "", "", "", ""),
            listOf("Timesheet: Signed · matches the invoice", "", "", "", "", "", "", ""),
            List(8) { "" },
            listOf("Grand total", "", "", "", "", "", "", "CA\$123,456,789,123.00"),
        ),
        tones = listOf(null, "total", "warn", "good", null, "total"), totals = setOf(1, 5), weights = listOf(1.2, .9, .8, 3.4, .6, .6, 1.0, 1.0), note = "Rates are as they stood on each day.",
    )
    private val leave = section("annualLeave", "Annual Leave", listOf("Person", "Role", "Days", "Type"), emptyList())

    private fun report(sections: List<WeeklyReportSection>, organization: String = "Raccord") = WeeklyReport(
        startDayKey = "2026-11-16", endDayKey = "2026-11-22", organizationName = organization, periodText = "16 – 22 November 2026", invoicingPeriodLabel = "16 – 30 November 2026",
        generatedText = "23 Nov 2026 at 09:05", sections = sections, workbook = listOf(WeeklyReportWorkbookSheet("Weekly Report", listOf(20.0), emptyList())), moneyFormat = "0.00",
        words = mapOf(
            WeeklyReportWords.Brand to "PROJECT PLANNER", WeeklyReportWords.Title to "WEEKLY REPORT", WeeklyReportWords.PeriodLabel to "Period",
            WeeklyReportWords.InvoicingPeriodLabel to "Invoicing period", WeeklyReportWords.GeneratedLabel to "Generated",
            WeeklyReportWords.ExcelFailed to "The Excel file could not be made.", WeeklyReportWords.PdfFailed to "The PDF could not be made.",
        ),
        pdfName = "WeeklyReport-20261116.pdf", excelName = "WeeklyReport-20261116.xlsx",
    )

    private fun pages(bytes: ByteArray): Int {
        assertEquals("%PDF", String(bytes.copyOfRange(0, 4), Charsets.US_ASCII))
        val file = File(cache, "weekly-report-test.pdf").apply { writeBytes(bytes) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                pdf.openPage(0).use { assertEquals(842, it.width); assertEquals(595, it.height) }
                pdf.pageCount
            }
        }
    }

    @Test fun thePagesOpen() {
        assertEquals(1, pages(WeeklyReportPdf.draw(report(listOf(leave, pay))).bytes))
        assertTrue(pages(WeeklyReportPdf.draw(report(listOf(pay.copy(rows = List(120) { pay.rows[0] }, tones = emptyList(), totalRows = emptySet())))).bytes) >= 4)
    }

    /** The pages drawn on pictures instead of a PDF: the same drawing, with every text it put down. */
    private class Drawn(val texts: List<WeeklyReportPdfText>, val pictures: List<Bitmap>) {
        val pages get() = pictures.size

        /** Joined in drawing order, so a cell that wrapped reads as one again. */
        fun words() = texts.joinToString(" ") { it.text }
    }

    private fun drawn(report: WeeklyReport, brand: WeeklyReportBrand? = null): Drawn {
        val pictures = mutableListOf<Bitmap>()
        val texts = WeeklyReportPdf.drawPages(report, brand) { number ->
            assertEquals(pictures.size + 1, number)
            Canvas(Bitmap.createBitmap(WeeklyReportPdf.PAGE_W, WeeklyReportPdf.PAGE_H, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); pictures += it })
        }
        return Drawn(texts, pictures)
    }

    @Test fun theHeadingAndEverySectionAreDrawn() {
        val drawn = drawn(report(listOf(leave, pay)))
        val words = drawn.words()
        for (text in listOf(
            "PROJECT PLANNER", "Raccord", "WEEKLY REPORT", "Period: 16 – 22 November 2026    Invoicing period: 16 – 30 November 2026", "Generated 23 Nov 2026 at 09:05",
            "Annual Leave", "Nothing in Annual Leave", "Pay Summary", "Rates are as they stood on each day.",
        )) assertTrue(text, text in words)
        for (cell in (pay.columns + leave.columns + pay.rows.flatten()).filter(String::isNotEmpty)) assertTrue(cell, cell in words)
        assertTrue("…" !in words)
    }

    /** A red logo [w] wide on its tile, in the shapes the rulebook gives for the logo alone (`documentBrandRow`, its top at 0). */
    private fun brand(w: Float = 44f): WeeklyReportBrand {
        val left = 814f - w - 8
        return WeeklyReportBrand(
            Bitmap.createBitmap(w.toInt(), 44, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.RED) },
            DocumentBrandRow(
                width = w + 8, height = 52f, logo = DocumentBrandBox(left + 4, 4f, w, 44f), tile = DocumentBrandBox(left, 0f, w + 8, 52f),
                nameX = 814f, nameSize = 14f, lines = emptyList(), nameRest = emptyList(),
            ),
        )
    }

    /** As the iPhone's: the company name at the left, over WEEKLY REPORT, and the logo alone at the top right on its white tile. */
    @Test fun theCompanyNameIsAtTheLeftAndTheLogoAloneAtTheRight() {
        val drawn = drawn(report(listOf(leave)), brand())
        val name = drawn.texts.single { it.text == "Raccord" }
        assertEquals(28f to 40f, name.x to name.baseline)
        assertEquals(16f, name.size)
        assertEquals(listOf(22f, 56f, 70f), listOf("PROJECT PLANNER", "WEEKLY REPORT", "Period: 16 – 22 November 2026    Invoicing period: 16 – 30 November 2026").map { t -> drawn.texts.single { it.text == t }.baseline })
        assertEquals("the logo", Color.RED, drawn.pictures[0].getPixel(784, 39))
        assertEquals("its white tile", Color.WHITE, drawn.pictures[0].getPixel(764, 39))
        assertTrue("the heading's other words are where they are without a logo", drawn.texts == drawn(report(listOf(leave))).texts)
    }

    /** Without a logo the name has the whole line. */
    @Test fun aNameThatOnlyFitsWithoutALogoIsSmallerBesideOne() {
        val name = "Raccord Mechanical and Electrical Contractors of Greater Manchester and Lancashire Ltd"
        fun size(brand: WeeklyReportBrand?) = drawn(report(listOf(leave), organization = name), brand).texts.single { it.text == name }.size
        assertEquals(16f, size(null))
        assertTrue(size(brand(150f)) < 16f)
    }

    @Test fun aCompanyWithoutANameHasTheReportsOwnThere() {
        val name = drawn(report(listOf(leave), organization = " ")).texts.single { it.text == "Weekly report" }
        assertEquals(28f to 40f, name.x to name.baseline)
    }

    /** RULEBOOK §29.1: a long company name is made smaller until it fits on its line, clear of the widest logo the rulebook draws (150). */
    @Test fun aLongCompanyNameIsWholeOnOneLineAndClearOfTheWidestLogo() {
        val long = "The Very Long Company Name of Raccord Mechanical and Electrical Contractors ".repeat(3).trim()
        for (w in listOf(44f, 150f)) {
            val drawn = drawn(report(listOf(leave), organization = long), brand(w))
            val name = drawn.texts.single { it.text == long }
            assertEquals(28f to 40f, name.x to name.baseline)
            val room = 814f - 28f - w - 8 - 16
            assertTrue("$w: ${name.width} is wider than $room", name.width <= room)
            // Measured at the next size up, not worked out: a phone may round each letter's width.
            val nextUp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = name.size + 0.5f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
            assertTrue("$w: ${name.size} is smaller than it has to be", nextUp.measureText(long) > room)
            assertEquals("what stands under it stays where it is", 56f, drawn.texts.single { it.text == "WEEKLY REPORT" }.baseline)
            for (line in drawn.texts.takeWhile { !it.text.startsWith("Generated") }) assertTrue("$w: ${line.text}", line.x + line.width <= 28f + room)
        }
    }

    @Test fun totalsAndChecksThatNeedALookAreBold() {
        val drawn = drawn(report(listOf(pay)))
        fun bold(text: String) = drawn.texts.first { it.text == text }.bold
        assertTrue(bold("£660.00"))
        assertTrue(bold("Timesheet: Not started · no timesheet yet"))
        assertFalse(bold("£180.00"))
        assertFalse(bold("Timesheet: Signed · matches the invoice"))
    }

    /** Nothing leaves the page, and an amount wider than its column is drawn smaller, whole and inside it. */
    @Test fun everythingStaysInsideThePageAndMoneyIsWhole() {
        val drawn = drawn(report(List(9) { pay }, organization = "The Very Long Company Name of Raccord Mechanical and Electrical Contractors ".repeat(4).trim()))
        for (text in drawn.texts) {
            assertTrue(text.text, text.x >= 28f && text.x + text.width <= 842f - 28f + 0.5f)
            assertTrue(text.text, text.baseline <= 595f - 28f)
        }
        val money = drawn.texts.first { it.text == "CA\$123,456,789,123.00" }
        assertTrue(money.size < 8f)
        assertEquals("£180.00 stays the full size", 8f, drawn.texts.first { it.text == "£180.00" }.size)
    }

    /** A title too long for one line goes on below it, whole, in a taller band; the table starts under the band. */
    @Test fun aLongTitleWrapsInsideThePage() {
        val title = "Self-employed people with price work and expenses waiting for their line manager to look at them ".repeat(3).trim()
        val drawn = drawn(report(listOf(leave.copy(title = title, empty = "None"), pay)))
        assertTrue(title in drawn.words())
        assertTrue(drawn.texts.all { it.x + it.width <= 842f - 28f + 0.5f })
        val lines = drawn.texts.filter { it.size == 10f && it.text.isNotEmpty() && it.text in title }
        assertTrue(lines.size > 1)
        assertEquals("each line on its own", lines.size, lines.map { it.baseline }.distinct().size)
        assertTrue(drawn.texts.first { it.text == "Person" }.baseline > lines.last().baseline + 10f)
        assertEquals("a short title keeps its place", 1, drawn.texts.count { it.text == "Pay Summary" })
    }

    /** No text of one row starts before the text of the cell to its left has ended. */
    @Test fun cellsDoNotRunIntoEachOther() {
        val drawn = drawn(report(listOf(pay)))
        drawn.texts.groupBy { it.page to it.baseline }.values.forEach { row ->
            row.sortedBy { it.x }.zipWithNext().forEach { (left, right) -> assertTrue("${left.text} runs into ${right.text}", left.x + left.width <= right.x) }
        }
    }

    @Test fun aLongCellWrapsWholeAndAPageBreakRepeatsTheHeader() {
        val detail = "Booked in two places on 17 Nov 2026: C646 Station Rd 07:30–18:00; C646 Station Rd 17:00–19:00. ".repeat(3).trim()
        val rows = List(40) { listOf("Open", detail.replace("17 Nov", "$it Nov")) }
        val drawn = drawn(report(listOf(section("warnings", "Warnings Summary", listOf("Status", "Detail"), rows, weights = listOf(1.0, 2.0)))))
        val words = drawn.words()
        rows.forEach { assertTrue(it[1], it[1] in words) }
        assertTrue(drawn.pages > 1)
        assertEquals("the header is on every page", drawn.pages, drawn.texts.count { it.text == "Detail" })
        // A row is never split from its first line, and starts below the header.
        for (page in 2..drawn.pages) {
            val header = drawn.texts.first { it.page == page && it.text == "Detail" }
            assertTrue(drawn.texts.filter { it.page == page }.minOf { it.baseline } == header.baseline)
        }
    }

    /** RULEBOOK §7: the people the server refuses are named in the Warnings Summary's note, however many lines that takes. */
    @Test fun aLongNoteIsPrintedWhole() {
        val note = "The details of ${(1..30).joinToString(", ") { "Christopher Featherstonehaugh $it" }} could not be read, so their pay is not in this report."
        val drawn = drawn(report(listOf(leave.copy(note = note), pay)))
        assertTrue(note in drawn.words())
        assertTrue(drawn.texts.all { it.x + it.width <= 842f - 28f + 0.5f })
        assertTrue(drawn.texts.filter { it.text in note && it.text.length > 40 }.map { it.baseline }.distinct().size > 1)
    }

    /** One cell longer than a whole page carries on over the next pages, every word of it. */
    @Test fun aCellLongerThanAPageCarriesOn() {
        val detail = (1..1500).joinToString(" ") { "word$it" }
        val drawn = drawn(report(listOf(section("priceWork", "Price Work", listOf("Person", "Details"), listOf(listOf("Ada", detail))))))
        val words = drawn.texts.filter { it.text != "Person" && it.text != "Details" }.joinToString(" ") { it.text }
        assertTrue(detail in words)
        assertTrue(drawn.pages > 1)
    }

    @Test fun bothFilesAreWrittenUnderTheirNames() = runBlocking {
        val files = CacheWeeklyReportFiles { File(cache, "weekly-files") }.make(report(listOf(leave, pay)))
        val excel = files.excel as ReportFile.Made
        val pdf = files.pdf as ReportFile.Made
        assertEquals("WeeklyReport-20261116.xlsx", excel.file.name)
        assertEquals("WeeklyReport-20261116.pdf", pdf.file.name)
        assertEquals("application/pdf", pdf.mimeType)
        assertTrue(excel.file.length() > 0)
        assertEquals(1, pages(pdf.file.readBytes()))
    }

    /** The folder cannot be written: each file says so in the rulebook's words, and nothing is offered to share. */
    @Test fun aFileThatCannotBeWrittenSaysSo() = runBlocking {
        val blocked = File(cache, "not-a-folder").apply { writeText("x") }
        val files = CacheWeeklyReportFiles { blocked }.make(report(listOf(leave)))
        assertEquals(ReportFiles(ReportFile.Failed("The Excel file could not be made."), ReportFile.Failed("The PDF could not be made.")), files)
    }
}
