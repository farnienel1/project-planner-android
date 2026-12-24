package us.projectplanner.android.ui.report

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import us.projectplanner.android.rulebook.WeeklyReportSheetRow
import us.projectplanner.android.ui.xlsx.XlsxParts
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** The Excel file, written as a zip, opened again and every part parsed. The rows are the packed script's own (the cross-platform contract's sample). */
class WeeklyReportWorkbookTest {
    private val rows: List<WeeklyReportSheetRow> = Json.parseToJsonElement(File("../core/rulebook/src/androidTest/assets/CrossPlatformContract.json").readText())
        .jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
        .single { (it["function"] as JsonPrimitive).content == "weeklyReportSheetRows" }.getValue("expected").jsonArray
        .map { row -> WeeklyReportSheetRow(row.jsonObject.getValue("cells").jsonArray.map { (it as JsonPrimitive).content }, (row.jsonObject.getValue("bold") as JsonPrimitive).boolean) }

    private fun opened(rows: List<WeeklyReportSheetRow>): LinkedHashMap<String, ByteArray> {
        val zip = ByteArrayOutputStream().also { XlsxParts.writeZip(WeeklyReportWorkbook.entries(rows), it) }.toByteArray()
        val parts = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) parts[(input.nextEntry ?: break).name] = input.readBytes()
        }
        return parts
    }

    private fun xml(bytes: ByteArray) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
    private fun Element.all(tag: String) = getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

    /** Row number to its cells' (reference, text, style). */
    private fun cells(parts: Map<String, ByteArray>) = xml(parts.getValue("xl/worksheets/sheet1.xml")).all("row").associate { row ->
        row.getAttribute("r").toInt() to row.all("c").map { cell ->
            assertEquals("inlineStr", cell.getAttribute("t"))
            Triple(cell.getAttribute("r"), cell.textContent, cell.getAttribute("s").ifEmpty { "0" })
        }
    }

    @Test fun everyRowTheRulebookGaveIsOnTheSheet() {
        assertEquals(51, rows.size)
        val parts = opened(rows)
        val drawn = cells(parts)
        rows.forEachIndexed { i, row ->
            val expected = row.cells.mapIndexedNotNull { c, text -> if (text.isEmpty()) null else "${'A' + c}${i + 1}" to text }
            assertEquals("row ${i + 1}", expected, drawn[i + 1].orEmpty().filter { it.second.isNotEmpty() }.map { it.first to it.second })
            drawn[i + 1]?.forEach { assertEquals(if (row.bold) "1" else "0", it.third) }
        }
        assertEquals("16 – 22 November 2026", drawn.getValue(4)[1].second)
    }

    @Test fun thePartsOpenAsOneWorkbookWithOneSheet() {
        val parts = opened(rows)
        assertEquals("[Content_Types].xml", parts.keys.first())
        parts.forEach { (_, bytes) -> xml(bytes) }
        assertEquals(listOf("Weekly Report"), xml(parts.getValue("xl/workbook.xml")).all("sheet").map { it.getAttribute("name") })
        // Style 1, a bold row's, is the bold font.
        val styles = xml(parts.getValue("xl/styles.xml"))
        val bold = (styles.getElementsByTagName("cellXfs").item(0) as Element).all("xf")[1].getAttribute("fontId").toInt()
        assertEquals(1, (styles.getElementsByTagName("fonts").item(0) as Element).all("font")[bold].all("b").size)
    }

    /** Text that starts like a formula, and marks XML would trip on, arrive as they are and as text. */
    @Test fun nothingIsReadAsAFormula() {
        val words = listOf("=SUM(A1)", "+44 20", "-5", "@cmd", "Pipes & <cable> \"x\"", "£1,234.50", "Zoë")
        val parts = opened(listOf(WeeklyReportSheetRow(words, bold = true)))
        assertEquals(words, cells(parts).getValue(1).map { it.second })
        assertTrue("<f>" !in String(parts.getValue("xl/worksheets/sheet1.xml")))
    }
}
