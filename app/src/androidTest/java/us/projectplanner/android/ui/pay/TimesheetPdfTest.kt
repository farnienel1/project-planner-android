package us.projectplanner.android.ui.pay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PayeClaimReportCaptions
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.pay.claims.ClaimEvidenceContent
import us.projectplanner.android.ui.pay.claims.ClaimEvidenceHeading
import us.projectplanner.android.ui.pay.claims.ClaimReportContent
import us.projectplanner.android.ui.pay.claims.ClaimReportText
import us.projectplanner.android.ui.pay.claims.EvidenceNotes
import us.projectplanner.android.ui.pay.claims.EvidencePagesPdf
import java.io.File

/**
 * [TimesheetPdf] draws `timesheetDocument`'s page on A4 (595 × 842): a short sheet on one page, a long one carried on to
 * further pages (no row lost off the bottom), a details line far longer than a page wrapped and continued, money drawn
 * whole inside the table (never "…"), long values and notes wrapped, and no row drawn on top of a "(cont.)".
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

    /**
     * The person's own document: a page per piece of evidence after it, numbered on, with its footer and the rulebook's note where
     * nothing can be drawn. "Agreed with" only where the entry names who agreed it.
     */
    @Test fun evidencePagesFollowTheTimesheet() {
        val notes = object : EvidenceNotes {
            override val notDrawnNote = "Not drawn"
            override val unreadableNote = "Not read"
        }
        val evidence = listOf("" to notes.notDrawnNote, "Mia Manager" to notes.unreadableNote).map { (agreed, note) ->
            ClaimEvidenceHeading("Evidence 1 of 2: receipt.jpg", "Parking", "Tue 10 Nov", "J-2", "£12.00", agreed, listOf("Car park")) to ClaimEvidenceContent.Note(note)
        }
        val content = ClaimReportContent.evidenceOnly(
            "Raccord · Timesheet · Ada Booked",
            PayeClaimReportCaptions("Company", "Name", "Generated", "Period", "Items", "Evidence", "Date", "Job number", "Amount", "Approved by", "Agreed with"),
        )
        val sheet = page(List(40) { row })
        var before = 0
        TimesheetPdf.draw(sheet) { _, pages -> before = pages }
        val total = EvidencePagesPdf.count(content, notes, before, evidence)
        assertEquals("one page each", before + 2, total)
        var texts = emptyList<ClaimReportText>()
        val drawn = TimesheetPdf.draw(sheet) { pdf, pages ->
            texts = EvidencePagesPdf.draw(pdf, content, List(total) { "Page ${it + 1} of $total" }, notes, pages, evidence).texts
        }
        assertEquals(total, pages(drawn.bytes, "timesheet-evidence.pdf"))
        fun on(number: Int) = texts.filter { it.page == number }.map { it.shown }
        for ((number, note) in listOf(before + 1 to "Not drawn", before + 2 to "Not read"))
            assertTrue("page $number", on(number).containsAll(listOf("Parking", "£12.00", "Car park", note, "Raccord · Timesheet · Ada Booked", "Page $number of $total")))
        assertTrue(on(before + 1).none { it == "AGREED WITH" || it == "APPROVED BY" })
        assertTrue(on(before + 2).containsAll(listOf("AGREED WITH", "Mia Manager")))
    }

    /** Photos the phone has no memory for: the timesheet is made without them, and the app stays open. */
    @Test fun withoutMemoryForItsEvidenceTheTimesheetIsStillMade() {
        val answers = mapOf(
            "PAYE_CLAIM_EVIDENCE_NOT_DRAWN_NOTE" to "\"Not drawn\"", "PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE" to "\"Not read\"",
            "PAYE_CLAIM_REPORT_CAPTIONS" to """{"company":"Company","name":"Name","generated":"Generated","period":"Period","items":"Items","evidence":"Evidence",
                "date":"Date","jobNumber":"Job number","amount":"Amount","approvedBy":"Approved by","agreedWith":"Agreed with"}""",
            "storedFileTarget" to """{"kind":"url","url":"https://example.com/receipt.jpg"}""",
        )
        val engine = object : RulebookEngine {
            override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
            override suspend fun start() = Unit
            override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
                answers[function]?.let { RuleAnswer.Value(Json.parseToJsonElement(it)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        var asked = 0
        val fetcher = StoredFileFetcher(engine, { error("no link is asked for") }, { _, _ -> asked += 1; throw OutOfMemoryError() }, { File(cache, "own-timesheet-memory") })
        val document = Json.parseToJsonElement(
            """{"title":"Timesheet","brand":"Project Planner","metaRows":[[{"label":"Company","value":"Raccord"},null]],"columns":["Date / Project","Details","Amount"],
                "rows":[],"emptyMessage":"No work entries.","totalLabel":"Total","totalText":"£0.00","notesTitle":"Notes","notes":[]}""",
        ).jsonObject
        val evidence = Json.parseToJsonElement("""{"path":"claims/receipt.jpg","drawAs":"image"}""").jsonObject
        val made = runBlocking { OwnTimesheetPdf(engine, fetcher).draw(document, listOf(evidence), "Raccord · Timesheet · Ada Booked") }
        assertEquals("the evidence was reached", 1, asked)
        assertEquals("the sheet alone", 1, pages(made!!, "timesheet-no-memory.pdf"))
    }

    private val tableRight = 595f - 28f

    /** Every money text is drawn whole, at the right of its place and inside the table, however wide. */
    @Test fun moneyIsDrawnWholeInsideTheTable() {
        val wide = listOf("CA\$12,345.67", "kr 12,345.67", "Rate not set")
        val drawn = TimesheetPdf.draw(page(wide.map { row.copy(amountText = it) }).copy(totalText = "CA\$12,345.67"))
        val texts = drawn.texts
        assertTrue(texts.none { "…" in it.text })
        for (money in wide) {
            val placed = texts.first { it.text == money }
            assertTrue("$money starts before the details end", placed.x >= 28f + 84f + 370f + 10f - 0.5f)
            assertTrue("$money runs past the table", placed.x + placed.width <= tableRight - 8f + 0.5f)
        }
        val total = texts.last { it.text == "CA\$12,345.67" }
        assertTrue(total.x + total.width <= tableRight - 16f + 0.5f)
        assertEquals(14f, total.size)
    }

    /** A value too long for its column and a long note wrap onto more lines; every word is drawn. */
    @Test fun longValuesAndNotesWrapWhole() {
        val revision = "REV 2 · +CA\$12,345.67 from the previous version, and a further correction of the pay run"
        val note = List(12) { "Rate updated to CA\$260.00/day from Mon 21 Sept." }.joinToString(" ")
        val drawn = TimesheetPdf.draw(
            page(listOf(row)).copy(
                metaRows = listOf(TimesheetPdfMeta("Revision", revision) to TimesheetPdfMeta("Name", "Ada Booked")),
                notes = listOf(note),
            ),
        )
        // Lines are drawn one after another, so joined again they read as the whole value and the whole note.
        val words = drawn.texts.joinToString(" ") { it.text }
        assertTrue(words.contains(revision))
        assertTrue(words.contains("• $note"))
        assertTrue("the value wraps", drawn.texts.count { it.text.length > 3 && revision.contains(it.text) } >= 2)
        assertTrue("the note wraps", drawn.texts.count { it.text.length > 3 && "• $note".contains(it.text) } >= 2)
        assertTrue(drawn.texts.none { "…" in it.text })
    }

    /** "Rate change notes" is never the last line of a page with its first note overleaf (iOS `drawRateNotes`), wherever the table ends. */
    @Test fun theNotesHeadingStaysWithTheFirstNote() {
        val first = "Rate updated from CA\$250.00/day to CA\$260.00/day from Mon 21 Sept, agreed with Pat Lee and written down on the same day by the office."
        val whole = page(emptyList())
        var carried = 0
        for (rows in 8..13) for (labels in 1..5) {
            val texts = texts(whole.copy(rows = List(rows) { row }, metaRows = List(labels) { TimesheetPdfMeta("Name", "Ada") to null }, notes = listOf(first, "Second")))
            val heading = texts.indexOfFirst { it.text == "Rate change notes" }
            val lines = texts.subList(heading + 1, texts.indexOfFirst { it.text == "• Second" })
            assertEquals("• $first", lines.joinToString(" ") { it.text })
            assertEquals("$rows rows, $labels labels", listOf(texts[heading].page), lines.map { it.page }.distinct())
            if (texts[heading].page > texts.first { it.text == whole.totalLabel }.page) carried++
        }
        assertTrue("it never came near the foot of a page", carried > 0)
    }

    private fun texts(page: TimesheetPdfPage) = TimesheetPdf.drawPages(page) { Canvas(Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888)) }

    /** A long job number wraps under its date, whole, and the row grows so the next row starts below it. */
    @Test fun aLongJobNumberIsWhole() {
        val job = "RACCORD-2026-000123456789-PHASE-2-BLOCK-C-LEVEL-14"
        val texts = texts(page(listOf(row.copy(jobNumber = job), row.copy(date = "Fri 18 Sept", jobNumber = "J-2"))))
        assertTrue(texts.none { "…" in it.text })
        val lines = texts.filter { it.size == 9.5f && it.x == 38f && it.text != "Date / Project" && it.text != "J-2" }
        assertEquals(job, lines.joinToString("") { it.text })
        assertTrue("the job number runs into the details", lines.all { it.x + it.width <= 28f + 84f })
        val next = texts.single { it.text == "Fri 18 Sept" }
        assertTrue("the next row starts on top of the job number", next.baseline - 18f >= lines.last().baseline)
    }

    /** The same on the page a tall row carries on to: whole, and "(cont.)" below it. */
    @Test fun aLongJobNumberIsWholeOnTheNextPage() {
        val job = "RACCORD-2026-000123456789-PHASE-2-BLOCK-C-LEVEL-14"
        val texts = texts(page(listOf(longRow(200).copy(date = "Wednesday 30 September 2026", jobNumber = job))))
        assertTrue(texts.none { "…" in it.text })
        val cont = texts.first { it.text == "(cont.)" }
        val lines = texts.filter { it.page == cont.page && it.size == 9.5f && it.x == 38f && it.text != "(cont.)" }
        assertEquals(job, lines.joinToString("") { it.text })
        assertTrue(cont.baseline > lines.last().baseline)
        val date = texts.first { it.page == cont.page && it.text == "Wednesday 30 September 2026" }
        assertTrue("the date runs into the details", date.x + date.width <= 28f + 84f)
    }

    private fun longRow(repeats: Int) = row.copy(details = List(repeats) { "0.29 days × £225.00/day = £66.18" }.joinToString(" "))

    /**
     * After a row carried on to a new page, the next row starts below its "(cont.)", however many lines carried on (a row
     * carries on from about 63 lines, about 155 repeats here).
     */
    @Test fun theNextRowStartsBelowContinued() {
        var continued = 0
        for (repeats in 150..200) {
            val drawn = TimesheetPdf.draw(page(listOf(longRow(repeats), row.copy(date = "Fri 18 Sept"))))
            val cont = drawn.texts.lastOrNull { it.text == "(cont.)" } ?: continue
            continued += 1
            val nextDate = drawn.texts.single { it.text == "Fri 18 Sept" }
            // The next row's top is 18 pt above its date's baseline.
            assertTrue(
                "$repeats repeats: the next row starts on top of \"(cont.)\"",
                nextDate.page > cont.page || nextDate.baseline - 18f >= cont.baseline + 3f,
            )
        }
        assertTrue("no row carried on", continued > 0)
    }

    @Test fun aRowTallerThanAPageIsContinued() {
        val drawn = TimesheetPdf.draw(page(listOf(longRow(200))))
        assertTrue(pages(drawn.bytes, "timesheet-tall-row.pdf") >= 2)
        // A row this tall may first move whole to a new page; it carries on to the page after its details start.
        val detailsPage = drawn.texts.first { it.text.startsWith("0.29 days") }.page
        assertEquals(detailsPage + 1, drawn.texts.first { it.text == "(cont.)" }.page)
    }
}
