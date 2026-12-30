package us.projectplanner.android.ui.report

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import us.projectplanner.android.rulebook.WeeklyReportWorkbookCell
import us.projectplanner.android.rulebook.WeeklyReportWorkbookCell.Format
import us.projectplanner.android.rulebook.WeeklyReportWorkbookCell.Tone
import us.projectplanner.android.rulebook.WeeklyReportWorkbookRow
import us.projectplanner.android.rulebook.WeeklyReportWorkbookSheet
import us.projectplanner.android.rulebook.WeeklyReportWorkbookStyle
import us.projectplanner.android.rulebook.weeklyReportWorkbookSheetsOf
import us.projectplanner.android.ui.xlsx.XlsxParts
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The Excel file (RULEBOOK §7, 1.205.0), written as a zip, opened again and every part parsed. The sheets are the packed
 * script's own (the cross-platform contract's samples).
 */
class WeeklyReportWorkbookTest {
    private fun sample(name: String): List<WeeklyReportWorkbookSheet> = weeklyReportWorkbookSheetsOf(
        Json.parseToJsonElement(File("../core/rulebook/src/androidTest/assets/CrossPlatformContract.json").readText())
            .jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .single { (it["function"] as JsonPrimitive).content == "weeklyReportWorkbookSheets" && (it["name"] as JsonPrimitive).content == name }
            .getValue("expected").jsonArray,
    )!!

    private val pounds = "\"£\"#,##0.00"

    /** A cell as the file has it: its words, or its number, and how it looks. */
    private data class Drawn(val text: String?, val number: Double?, val look: Look)
    private data class Look(
        val bold: Boolean, val italic: Boolean, val size: Int, val color: String, val fill: String?, val top: String, val bottom: String,
        val format: String, val right: Boolean, val vertical: String, val wrap: Boolean,
    )

    private inner class Opened(sheets: List<WeeklyReportWorkbookSheet>, moneyFormat: String = pounds) {
        val parts: Map<String, ByteArray> = run {
            val zip = ByteArrayOutputStream().also { XlsxParts.writeZip(WeeklyReportWorkbook.entries(sheets, moneyFormat), it) }.toByteArray()
            val parts = linkedMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zip)).use { input -> while (true) parts[(input.nextEntry ?: break).name] = input.readBytes() }
            parts
        }

        fun part(name: String): Element = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(parts.getValue(name))).documentElement
        private val looks: List<Look> = part("xl/styles.xml").let { styles ->
            val (fonts, fills, borders) = listOf("fonts", "fills", "borders").map { styles.all(it).single().children() }
            val formats = styles.all("numFmt").associate { it.getAttribute("numFmtId") to it.getAttribute("formatCode") } + mapOf("0" to "General", "4" to "#,##0.00")
            styles.all("cellXfs").single().children().map { xf ->
                val font = fonts[xf.getAttribute("fontId").toInt()]
                val border = borders[xf.getAttribute("borderId").toInt()]
                val align = xf.all("alignment").singleOrNull()
                Look(
                    font.all("b").isNotEmpty(), font.all("i").isNotEmpty(), font.all("sz").single().getAttribute("val").toInt(), font.all("color").single().getAttribute("rgb"),
                    fills[xf.getAttribute("fillId").toInt()].all("fgColor").singleOrNull()?.getAttribute("rgb"),
                    border.all("top").single().getAttribute("style"), border.all("bottom").single().getAttribute("style"),
                    formats.getValue(xf.getAttribute("numFmtId")), align?.getAttribute("horizontal") == "right", align?.getAttribute("vertical").orEmpty(), align?.getAttribute("wrapText") == "1",
                )
            }
        }

        /** Each row that was written: its number, its height ("" for Excel's own) and its cells by reference. */
        fun rows(sheet: Int): Map<Int, Pair<String, Map<String, Drawn>>> = part("xl/worksheets/sheet$sheet.xml").all("row").associate { row ->
            row.getAttribute("r").toInt() to (row.getAttribute("ht") to row.all("c").associate { cell ->
                val number = cell.all("v").singleOrNull()?.textContent?.toDouble()
                if (number == null && cell.textContent.isNotEmpty()) assertEquals("inlineStr", cell.getAttribute("t"))
                cell.getAttribute("r") to Drawn(cell.textContent.takeIf { number == null }, number, looks[cell.getAttribute("s").toInt()])
            })
        }

        fun cell(ref: String, sheet: Int = 1): Drawn = rows(sheet).getValue(ref.filter(Char::isDigit).toInt()).second.getValue(ref)
    }

    private fun Element.all(tag: String) = getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }
    private fun Element.children() = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
    private fun words(vararg cells: String) = cells.map { WeeklyReportWorkbookCell.Text(it) }
    private fun sheet(vararg rows: WeeklyReportWorkbookRow) = listOf(WeeklyReportWorkbookSheet("Weekly Report", listOf(20.0, 12.5), rows.toList()))

    /** Every sheet, row, word and number of the rulebook, each in its own cell, and nothing else. */
    @Test fun everyCellTheRulebookGaveIsInItsPlace() {
        for (name in listOf("an admin, nothing signed", "the clash approved", "an empty report")) {
            val sheets = sample(name)
            assertEquals(name, listOf("Weekly Report", "Warnings"), sheets.map { it.name })
            val file = Opened(sheets)
            sheets.forEachIndexed { i, sheet ->
                val drawn = file.rows(i + 1)
                assertEquals("an empty row is left out", sheet.rows.indices.filter { sheet.rows[it].cells.isNotEmpty() }.map { it + 1 }, drawn.keys.toList())
                for ((number, row) in drawn) {
                    val given = sheet.rows[number - 1].cells.mapIndexed { c, cell ->
                        "${'A' + c}$number" to when (cell) {
                            is WeeklyReportWorkbookCell.Text -> cell.text to null
                            is WeeklyReportWorkbookCell.Number -> null to cell.value
                        }
                    }
                    assertEquals("$name, row $number", given, row.second.map { (ref, cell) -> ref to (cell.text to cell.number) })
                }
                assertEquals(sheet.widths, file.part("xl/worksheets/sheet${i + 1}.xml").all("col").map { it.getAttribute("width").toDouble() })
            }
        }
    }

    @Test fun thePartsOpenAsOneWorkbookWithItsSheets() {
        val file = Opened(sample("an admin, nothing signed"))
        assertEquals("[Content_Types].xml", file.parts.keys.first())
        file.parts.keys.forEach { file.part(it) }
        val names = file.part("xl/workbook.xml").all("sheet").associate { it.getAttribute("r:id") to it.getAttribute("name") }
        assertEquals(mapOf("rId1" to "Weekly Report", "rId2" to "Warnings"), names)
        val targets = file.part("xl/_rels/workbook.xml.rels").all("Relationship").associate { it.getAttribute("Id") to it.getAttribute("Target") }
        assertEquals(mapOf("rId1" to "worksheets/sheet1.xml", "rId2" to "worksheets/sheet2.xml", "rId3" to "styles.xml"), targets)
        val declared = file.part("[Content_Types].xml").all("Override").map { it.getAttribute("PartName").removePrefix("/") }
        assertEquals(setOf("xl/workbook.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml", "xl/styles.xml"), declared.toSet())
        assertTrue(declared.all { it in file.parts })
        // It opens on the report, and prints on A4 on its side, as wide as the page.
        assertEquals(listOf("1", ""), (1..2).map { file.part("xl/worksheets/sheet$it.xml").all("sheetView").single().getAttribute("tabSelected") })
        for (i in 1..2) file.part("xl/worksheets/sheet$i.xml").all("pageSetup").single().let { assertEquals(listOf("9", "landscape", "1", "0"), listOf("paperSize", "orientation", "fitToWidth", "fitToHeight").map(it::getAttribute)) }
    }

    /** Owner, 30 Dec 2026: "All really clearly displayed with space rows between and totals in bold". */
    @Test fun totalsAreBoldAndEveryTableStandsApart() {
        val sheets = sample("an admin, nothing signed")
        val file = Opened(sheets)
        val plain = Look(bold = false, italic = false, size = 11, color = "FF0F172A", fill = null, top = "", bottom = "", format = "General", right = false, vertical = "center", wrap = false)
        assertEquals(plain.copy(bold = true, size = 16, color = "FF0F2744"), file.cell("A1").look)
        assertEquals(plain.copy(bold = true, size = 13, color = "FF1D4ED8"), file.cell("A2").look)
        val total = plain.copy(bold = true, fill = "FFE8EFF9", top = "medium")
        // "Project Total": its hours are a number to add up, and the colour goes on to the last column.
        assertEquals(Drawn(null, 22.0, total.copy(format = "#,##0.00", right = true)), file.cell("F11"))
        assertEquals(Drawn("", null, total), file.cell("I11"))
        val grand = plain.copy(bold = true, size = 13, color = "FFFFFFFF", fill = "FF1D4ED8")
        assertEquals(Drawn("Grand Total", null, grand), file.cell("A52"))
        assertEquals(Drawn(null, 900.0, grand.copy(format = pounds, right = true)), file.cell("I52"))
        assertEquals("money of a line", Drawn(null, 480.0, plain.copy(bottom = "thin", vertical = "top", format = pounds, right = true)), file.cell("I41"))
        // Every total of every sample is bold, and after each table there is an empty row.
        for (name in listOf("an admin, nothing signed", "the clash approved", "an empty report")) sample(name).let { given ->
            val opened = Opened(given)
            given.forEachIndexed { i, sheet ->
                val drawn = opened.rows(i + 1)
                sheet.rows.forEachIndexed { r, row ->
                    if (row.style == WeeklyReportWorkbookStyle.Total || row.style == WeeklyReportWorkbookStyle.GrandTotal) assertTrue(drawn.getValue(r + 1).second.values.all { it.look.bold })
                    if (row.style == WeeklyReportWorkbookStyle.Heading) assertTrue("$name, a space above row ${r + 1}", r + 1 !in drawn.keys.map { it + 1 })
                }
            }
        }
        assertEquals(listOf("24", "20", "", "22", "20", "", "20", "24"), listOf(1, 2, 3, 8, 9, 10, 11, 13).map { file.rows(1).getValue(it).first })
    }

    /** A column's name stands over its numbers; words wrap only where the next cell holds something, or the rulebook says they are long. */
    @Test fun numbersStandOnTheRightUnderTheirNames() {
        val file = Opened(sample("an admin, nothing signed"))
        val names = file.rows(1).getValue(40).second
        assertEquals(listOf("Hours", "Days", "Rate", "Pay"), names.values.filter { it.look.right }.map { it.text })
        assertEquals("a rate is words on the right", "£240.00/day" to true, file.cell("H41").let { it.text to it.look.right })
        assertEquals("the free cell beside it takes the rest", listOf(true, false), listOf("C41", "D41").map { file.cell(it).look.wrap })
        assertEquals("a long warning wraps", true, file.cell("F9", sheet = 2).look.wrap)
        assertEquals("a heading and what a timesheet says never do", listOf(false, false), listOf("A39", "A44").map { file.cell(it).look.wrap })
    }

    /** What a person's timesheet says is green where it agrees with the report and yellow where it does not, from side to side. */
    @Test fun aTimesheetThatDoesNotAgreeIsYellow() {
        fun check(tone: Tone?) = WeeklyReportWorkbookRow(WeeklyReportWorkbookStyle.Check, listOf(WeeklyReportWorkbookCell.Text("Timesheet: Signed", tone), WeeklyReportWorkbookCell.Text("")))
        val file = Opened(sheet(check(Tone.Good), check(Tone.Warn), check(null)))
        fun colours(row: Int) = file.rows(1).getValue(row).second.values.map { it.look.fill to it.look.color }.distinct()
        assertEquals(listOf("FFE3F6EA" to "FF166534"), colours(1))
        assertEquals(listOf("FFFEF3C7" to "FF92400E"), colours(2))
        assertEquals(listOf(null to "FF475569"), colours(3))
    }

    /** Text that starts like a formula, and marks XML would trip on, arrive as they are and as text; so does the money format. */
    @Test fun nothingIsReadAsAFormula() {
        val words = listOf("=SUM(A1)", "+44 20", "-5", "@cmd", "Pipes & <cable> \"x\"", "£1,234.50", "Zoë")
        val file = Opened(sheet(WeeklyReportWorkbookRow(WeeklyReportWorkbookStyle.Row, words(*words.toTypedArray()) + WeeklyReportWorkbookCell.Number(1234.5, Format.Money))), "\"R\$ & <\"#,##0.00")
        assertEquals(words, file.rows(1).getValue(1).second.values.mapNotNull { it.text })
        assertTrue("<f>" !in String(file.parts.getValue("xl/worksheets/sheet1.xml")))
        assertEquals(1234.5 to "\"R\$ & <\"#,##0.00", file.cell("H1").let { it.number to it.look.format })
    }

    /** Something this app does not know is never drawn as something else, or left out: the report says the rules could not be loaded. */
    @Test fun aStyleOrFormatNobodyKnowsIsNoAnswer() {
        fun read(row: String) = weeklyReportWorkbookSheetsOf(Json.parseToJsonElement("""[{"name":"A","widths":[10],"rows":[$row]}]""").jsonArray)
        assertEquals(1, read("""{"style":"row","cells":["a",{"value":2,"format":"days"},{"text":"b","tone":"right"}]}""")!!.single().rows.size)
        for (row in listOf("""{"style":"new","cells":["a"]}""", """{"style":"row","cells":[{"value":2,"format":"new"}]}""", """{"style":"row","cells":[{"text":"b","tone":"new"}]}""", """{"style":"row","cells":[7]}""", """{"style":"row","cells":[{"value":"2","format":"days"}]}""")) {
            assertEquals(row, null, read(row))
        }
    }
}
