package us.projectplanner.android.ui.pay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The overtime report PDF's pages (iOS `OvertimeReportPDFLayoutTests`) and its reading of `overtimeReportRows`. */
class OvertimeReportLayoutTest {

    private fun paginate(heights: List<Float>, first: Float = 300f, bottom: Float = 790f) =
        OvertimeReportLayout.paginate(heights, first, OvertimeReportLayout.continuationTableTop, bottom)

    @Test
    fun noRowsIsOnePageWithTheTotal() {
        val p = paginate(emptyList())
        assertEquals(listOf(emptyList<Int>()), p.pages)
        assertEquals(0, p.totalsPage)
    }

    @Test
    fun rowsThatFitStayOnPageOne() {
        val p = paginate(List(10) { 30f })
        assertEquals(1, p.pageCount)
        assertEquals((0 until 10).toList(), p.pages[0])
    }

    @Test
    fun rowsOverflowOntoTheNextPageAndTheTotalFollowsTheLastRow() {
        // Page 1: 300 + 24 header = 324, room for 15 rows of 30 (ends 774); row 16 would pass 790.
        val p = paginate(List(20) { 30f })
        assertEquals(2, p.pageCount)
        assertEquals((0 until 15).toList(), p.pages[0])
        assertEquals((15 until 20).toList(), p.pages[1])
        assertEquals(1, p.totalsPage)
    }

    @Test
    fun aTotalThatDoesNotFitGoesAloneOnANewPage() {
        // 15 rows end at 774: 774 + 12 + 46 > 790, so the total gets its own page.
        val p = paginate(List(15) { 30f })
        assertEquals(2, p.pageCount)
        assertEquals(emptyList<Int>(), p.pages[1])
        assertEquals(1, p.totalsPage)
    }

    @Test
    fun aTallFirstRowIsNeverLeftOnAnEmptyPage() {
        val p = paginate(listOf(600f), first = 300f)
        assertEquals(listOf(0), p.pages[0])
    }

    /** iOS `OvertimeReportPDFBuilder.makeFile`. */
    @Test
    fun theFileIsNamedAfterItsDays() {
        assertEquals("overtime-2026-10-26-2026-11-25.pdf", OvertimeReportShare(rows, "2026-10-26", "2026-11-25").fileName)
    }

    private val rows: JsonObject = Json.parseToJsonElement(
        """{"documentTitle":"Overtime report","companyName":"TEST Electrical","personName":"Sam Smith",
        "period":"Thu 26 Nov – Fri 25 Dec","generated":"11 Dec 2026, 12:00 by Sam Smith",
        "columns":["Day","Job","Start–Finish","Overtime"],
        "table":[{"bookingId":"b1","day":"Mon 7 Dec","job":"P-1 Acme House","time":"07:30–19:00","overtime":"3h × 1.5 = 4.5h","note":"","declined":false},
                 {"bookingId":"b2","day":"Sun 6 Dec","job":"P-1 Acme House","time":"08:00–12:00","overtime":"0h","note":"Declined by Lee Manager","declined":true}],
        "totalLabel":"Total overtime","totalValue":"4.5h","emptyMessage":"There is no overtime in this range.",
        "footer":"TEST Electrical · Overtime report · Sam Smith","outOfDate":true,"outOfDateNote":"Out of date: a line changed."}""",
    ).jsonObject

    @Test
    fun theContentIsTheRulebooksRowsUnchanged() {
        val c = OvertimeReportContent.from(rows)!!
        assertEquals("Overtime report", c.title)
        assertEquals("11 Dec 2026, 12:00 by Sam Smith", c.generated)
        assertEquals(listOf("Day", "Job", "Start–Finish", "Overtime"), c.columns)
        assertEquals(OvertimeReportTableRow("Sun 6 Dec", "P-1 Acme House", "08:00–12:00", "0h", "Declined by Lee Manager", true), c.rows[1])
        assertEquals("4.5h", c.totalValue)
        assertEquals("Out of date: a line changed.", c.outOfDateNote)
    }

    @Test
    fun anUpToDateReportHasNoNote() {
        val c = OvertimeReportContent.from(JsonObject(rows + ("outOfDate" to kotlinx.serialization.json.JsonPrimitive(false))))!!
        assertEquals("", c.outOfDateNote)
    }

    @Test
    fun rowsWithoutATableAreNotDrawn() {
        assertNull(OvertimeReportContent.from(JsonObject(rows - "table")))
    }
}
