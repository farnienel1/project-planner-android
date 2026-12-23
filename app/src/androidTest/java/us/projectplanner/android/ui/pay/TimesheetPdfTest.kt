package us.projectplanner.android.ui.pay

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * [TimesheetPdf] draws `timesheetDocument`'s page on A4 (595 × 842): a short sheet on one page, a long one carried on to
 * further pages (no row lost off the bottom), and a details line far longer than a page wrapped and continued.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetPdfTest {
    private val cache get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun page(rows: List<TimesheetPdfRow>) = TimesheetPdfPage(
        title = "Timesheet", brand = "Project Planner",
        metaRows = listOf(
            TimesheetPdfMeta("Company", "Raccord") to TimesheetPdfMeta("Name", "Ada Booked"),
            TimesheetPdfMeta("Generated", "5 Oct 2026, 09:07") to TimesheetPdfMeta("PAYMENT RUN", "16 – 30 September 2026"),
            TimesheetPdfMeta("VAT number", "GB 123") to null,
        ),
        columns = listOf("Date / Project", "Details", "Amount"), rows = rows,
        emptyMessage = "No work entries were found for this timesheet period.", totalLabel = "Total timesheet amount",
        totalText = "£625.74", notesTitle = "Rate change notes", notes = listOf("Line manager counter-signed by Pat Lee on 3 Oct 2026, 00:30."),
    )

    private val row = TimesheetPdfRow("Thu 17 Sept", "J-1", "Site One", "07:00–16:00 · 1.00 day × £225.00/day = £225.00", "£225.00")

    private fun pages(bytes: ByteArray, name: String): Int {
        assertEquals("%PDF", String(bytes.copyOfRange(0, 4), Charsets.US_ASCII))
        val file = File(cache, name).apply { writeBytes(bytes) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                pdf.openPage(0).use { assertEquals(595, it.width); assertEquals(842, it.height) }
                pdf.pageCount
            }
        }
    }

    @Test fun aShortSheetIsOnePage() {
        assertEquals(1, pages(TimesheetPdf.bytes(page(listOf(row))), "timesheet-short.pdf"))
        assertEquals(1, pages(TimesheetPdf.bytes(page(emptyList())), "timesheet-empty.pdf"))
    }

    @Test fun aLongSheetCarriesOnToMorePages() {
        // 40 rows of at least 50 pt cannot fit on one 842 pt page.
        assertTrue(pages(TimesheetPdf.bytes(page(List(40) { row })), "timesheet-long.pdf") >= 3)
    }

    @Test fun aRowTallerThanAPageIsContinued() {
        val long = row.copy(details = List(120) { "0.29 days × £225.00/day = £66.18" }.joinToString(" "))
        assertTrue(pages(TimesheetPdf.bytes(page(listOf(long))), "timesheet-tall-row.pdf") >= 2)
    }
}
