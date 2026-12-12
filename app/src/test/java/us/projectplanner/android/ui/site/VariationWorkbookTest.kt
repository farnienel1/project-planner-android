package us.projectplanner.android.ui.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import us.projectplanner.android.rulebook.VariationExport
import us.projectplanner.android.rulebook.VariationExportCell
import us.projectplanner.android.rulebook.VariationExportColumn
import us.projectplanner.android.ui.xlsx.XlsxParts
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The variations workbook (parity A52, iOS `VariationWorkbookBuilder.workbookEntries`): the .xlsx is written as a zip,
 * opened again, and every XML part parsed. The rows are what `variationExportRows` 1.122.2 answered under node for two
 * variations (one with a heading that looks like a formula); cost columns are left out when `includeCost` is false.
 */
class VariationWorkbookTest {
    private val summaryColumns = listOf(
        "voNumber" to "VO no.", "heading" to "Heading", "description" to "Description", "status" to "Status", "raisedBy" to "Raised by",
        "raisedOn" to "Raised on", "labourHours" to "Labour hours", "materialLines" to "Material lines", "customTotal" to "Custom total",
        "subcontractorTotal" to "Subcontractor total", "totalCost" to "Total cost", "evidenceCount" to "Evidence", "previousNumbers" to "Previous VO numbers",
    ).map { VariationExportColumn(it.first, it.second) }
    private val lineColumns = listOf(
        "voNumber" to "VO", "type" to "Type", "description" to "Description", "quantity" to "Quantity", "unit" to "Unit", "hours" to "Hours",
        "cost" to "Cost", "lineTotal" to "Line total", "quoteNumber" to "Quote number", "subcontractor" to "Subcontractor",
    ).map { VariationExportColumn(it.first, it.second) }
    private val costKeys = setOf("customTotal", "subcontractorTotal", "totalCost", "cost", "lineTotal")

    private fun n(v: Double) = VariationExportCell.Number(v)
    private fun t(v: String) = VariationExportCell.Text(v)
    private val e = VariationExportCell.Empty

    private fun export(includeCost: Boolean): VariationExport {
        fun cost(v: Double) = if (includeCost) n(v) else e
        return VariationExport(
            currency = "GBP",
            includeCost = includeCost,
            summaryColumns = summaryColumns,
            lineColumns = lineColumns,
            summaryRows = listOf(
                mapOf(
                    "voNumber" to t("VO-001"), "heading" to t("=SUM(A1)"), "description" to t("Socket & <cable>\u0001"), "status" to t("Open"),
                    "raisedBy" to t("Bo Boss"), "raisedOn" to t("30 Nov 2026"), "labourHours" to n(8.0), "materialLines" to n(0.0),
                    "customTotal" to cost(300.0), "subcontractorTotal" to cost(0.0), "totalCost" to cost(300.0), "evidenceCount" to n(0.0), "previousNumbers" to e,
                ),
                mapOf(
                    "voNumber" to t("VO-002"), "heading" to t("Moved wall"), "description" to t("Wall moved"), "status" to t("Submitted"),
                    "raisedBy" to t("Pat Lee"), "raisedOn" to t("1 Dec 2026"), "labourHours" to n(6.0), "materialLines" to n(1.0),
                    "customTotal" to cost(0.0), "subcontractorTotal" to cost(300.0), "totalCost" to cost(300.0), "evidenceCount" to n(1.0), "previousNumbers" to t("VO-005"),
                ),
            ),
            summaryTotals = mapOf(
                "count" to n(2.0), "labourHours" to n(14.0), "materialLines" to n(1.0), "customTotal" to cost(300.0),
                "subcontractorTotal" to cost(300.0), "totalCost" to cost(600.0), "evidenceCount" to n(1.0),
            ),
            lineRows = listOf(
                mapOf("voNumber" to t("VO-001"), "type" to t("Labour"), "description" to t("Electrician"), "quantity" to n(1.0), "unit" to t("operative"), "hours" to n(8.0), "cost" to e, "lineTotal" to e, "quoteNumber" to e, "subcontractor" to e),
                mapOf("voNumber" to t("VO-001"), "type" to t("Custom"), "description" to t("Skip — 8 yard"), "quantity" to n(1.0), "unit" to e, "hours" to e, "cost" to cost(300.0), "lineTotal" to cost(300.0), "quoteNumber" to e, "subcontractor" to e),
                mapOf("voNumber" to t("VO-002"), "type" to t("Subcontractor"), "description" to t("Acme"), "quantity" to n(2.0), "unit" to e, "hours" to e, "cost" to cost(150.0), "lineTotal" to cost(300.0), "quoteNumber" to t("Q-9"), "subcontractor" to t("Acme")),
            ),
            costKeys = costKeys,
        )
    }

    private val words = VariationWorkbookWords(
        title = "Variations", company = "Company", job = "Job", generated = "Generated",
        generatedBy = { "by $it" }, totals = { "Totals ($it)" }, lineItems = "Line items",
    )
    private val header = VariationWorkbookHeader("Raccord MEP", "P1 · High Street", "11 Dec 2026", "Bo Boss")
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Writes the entries as an .xlsx file and reads every part back from the zip. */
    private fun roundTrip(entries: Map<String, ByteArray>): Map<String, ByteArray> {
        val file = File.createTempFile("variations", ".xlsx")
        try {
            file.outputStream().use { XlsxParts.writeZip(entries, it) }
            ZipFile(file).use { zip ->
                val names = zip.entries().toList().map { it.name }
                assertEquals("[Content_Types].xml comes first", "[Content_Types].xml", names.first())
                return names.associateWith { zip.getInputStream(zip.getEntry(it)).readBytes() }
            }
        } finally {
            file.delete()
        }
    }

    private fun parse(bytes: ByteArray): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun Document.all(tag: String): List<Element> {
        val list = getElementsByTagNameNS("*", tag)
        return (0 until list.length).map { list.item(it) as Element }
    }

    /** Each row's cells as ref → (style, inline text or value). */
    private fun cells(sheet: Document): List<Map<String, Pair<String, String>>> = sheet.all("row").map { row ->
        val list = row.getElementsByTagNameNS("*", "c")
        (0 until list.length).map { list.item(it) as Element }.associate { c ->
            c.getAttribute("r") to (c.getAttribute("s") to c.textContent)
        }
    }

    private fun rowTexts(row: Map<String, Pair<String, String>>) = row.values.map { it.second }

    @Test fun everyPartParsesAndTheSheetsHoldTheRulebooksRows() {
        val parts = roundTrip(VariationWorkbook.entries(export(includeCost = true), header, words, "£", null))
        assertEquals(
            setOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/styles.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml"),
            parts.keys,
        )
        parts.values.forEach { parse(it) }

        val workbook = parse(parts.getValue("xl/workbook.xml"))
        assertEquals(listOf("Variations", "Line items"), workbook.all("sheet").map { it.getAttribute("name") })
        assertEquals(listOf("'Variations'!\$A\$6:\$M\$8", "'Line items'!\$A\$4:\$J\$7"), workbook.all("definedName").map { it.textContent })

        val sheet1 = parse(parts.getValue("xl/worksheets/sheet1.xml"))
        val rows = cells(sheet1)
        assertEquals(listOf("Variations"), rowTexts(rows[0]))
        assertEquals(listOf("Company", "Raccord MEP"), rowTexts(rows[1]))
        assertEquals(listOf("Job", "P1 · High Street"), rowTexts(rows[2]))
        // The day only, from `variationDateText` (P28 item 51), then "by {name}".
        assertEquals(listOf("Generated", "11 Dec 2026 by Bo Boss"), rowTexts(rows[3]))
        assertEquals(summaryColumns.map { it.label }, rowTexts(rows[5]))
        assertEquals("VO-001", rows[6]["A7"]!!.second)
        // A heading that looks like a formula stays text; there is no formula anywhere.
        assertEquals(0, sheet1.all("f").size)
        val formulaLike = sheet1.all("c").first { it.getAttribute("r") == "B7" }
        assertEquals("inlineStr", formulaLike.getAttribute("t"))
        assertEquals("=SUM(A1)", formulaLike.textContent)
        // "&" and "<" survive escaping; a control character XML cannot hold is dropped.
        assertEquals("Socket & <cable>", rows[6]["C7"]!!.second)
        // Money uses the money style (4); counts the number style (5).
        assertEquals("4" to "300", rows[6]["I7"])
        assertEquals("5" to "8", rows[6]["G7"])
        // The totals row: "Totals (2)" from `summaryTotals.count`, bold money (6) and numbers (7).
        assertEquals("1" to "Totals (2)", rows[8]["A9"])
        assertEquals("6" to "600", rows[8]["K9"])
        assertEquals("7" to "14", rows[8]["G9"])
        assertEquals("A6:M8", sheet1.all("autoFilter").single().getAttribute("ref"))
        assertEquals("6", sheet1.all("pane").single().getAttribute("ySplit"))
        assertEquals(13, sheet1.all("col").size)
        assertTrue(sheet1.all("drawing").isEmpty())

        val sheet2 = parse(parts.getValue("xl/worksheets/sheet2.xml"))
        val lines = cells(sheet2)
        assertEquals(listOf("Line items"), rowTexts(lines[0]))
        assertEquals(listOf("P1 · High Street"), rowTexts(lines[1]))
        assertEquals(lineColumns.map { it.label }, rowTexts(lines[3]))
        assertEquals(3, lines.size - 4)
        assertEquals("4" to "150", lines[6]["G7"])

        // The money format carries the rulebook's `currencySymbol`.
        val styles = parse(parts.getValue("xl/styles.xml"))
        assertEquals("\"£\"#,##0.00", styles.all("numFmt").first { it.getAttribute("numFmtId") == "164" }.getAttribute("formatCode"))
        assertEquals(10, styles.all("cellXfs").single().getElementsByTagNameNS("*", "xf").length)
    }

    @Test fun withoutCostsNoCostColumnIsWritten() {
        val parts = roundTrip(VariationWorkbook.entries(export(includeCost = false), header, words, "£", null))
        val sheet1 = parse(parts.getValue("xl/worksheets/sheet1.xml"))
        val sheet2 = parse(parts.getValue("xl/worksheets/sheet2.xml"))
        val all1 = sheet1.all("c").map { it.textContent }
        val all2 = sheet2.all("c").map { it.textContent }
        listOf("Custom total", "Subcontractor total", "Total cost").forEach { assertFalse(it, it in all1) }
        listOf("Cost", "Line total").forEach { assertFalse(it, it in all2) }
        val heads = rowTexts(cells(sheet1)[5])
        assertEquals(summaryColumns.filter { it.key !in costKeys }.map { it.label }, heads)
        assertEquals(lineColumns.filter { it.key !in costKeys }.map { it.label }, rowTexts(cells(sheet2)[3]))
        assertEquals(10, sheet1.all("col").size)
        assertEquals(8, sheet2.all("col").size)
        // No money cell anywhere.
        assertTrue(sheet1.all("c").none { it.getAttribute("s") == "4" || it.getAttribute("s") == "6" })
        assertTrue(sheet2.all("c").none { it.getAttribute("s") == "4" })
        assertEquals("A6:J8", sheet1.all("autoFilter").single().getAttribute("ref"))
    }

    @Test fun theLogoIsADrawingPart() {
        val logo = WorkbookLogo(png, "png", 400, 100)
        val parts = roundTrip(VariationWorkbook.entries(export(includeCost = true), header, words, "€", logo))
        assertTrue(parts.getValue("xl/media/image1.png").contentEquals(png))
        parse(parts.getValue("xl/drawings/drawing1.xml")).let { drawing ->
            // 400 × 100 fits 180 × 60 at 0.45: 180 × 45 px, 9525 EMU each.
            val ext = drawing.all("ext").first()
            assertEquals((180 * 9525).toString(), ext.getAttribute("cx"))
            assertEquals((45 * 9525).toString(), ext.getAttribute("cy"))
            assertEquals("10", drawing.all("col").single().textContent)
        }
        assertEquals("rId1", parse(parts.getValue("xl/worksheets/sheet1.xml")).all("drawing").single().getAttributeNS(XlsxParts.OFFICE_REL, "id"))
        parse(parts.getValue("xl/worksheets/_rels/sheet1.xml.rels"))
        assertEquals("../media/image1.png", parse(parts.getValue("xl/drawings/_rels/drawing1.xml.rels")).all("Relationship").single().getAttribute("Target"))
        assertTrue(parse(parts.getValue("[Content_Types].xml")).all("Override").any { it.getAttribute("PartName") == "/xl/drawings/drawing1.xml" })
    }

    @Test fun noVariationsStillOpens() {
        val empty = export(includeCost = true).copy(summaryRows = emptyList(), lineRows = emptyList(), summaryTotals = mapOf("count" to n(0.0)))
        val parts = roundTrip(VariationWorkbook.entries(empty, header.copy(generatedBy = ""), words, "£", null))
        parts.values.forEach { parse(it) }
        val workbook = parse(parts.getValue("xl/workbook.xml"))
        assertTrue(workbook.all("definedNames").isEmpty())
        val rows = cells(parse(parts.getValue("xl/worksheets/sheet1.xml")))
        assertEquals(listOf("Generated", "11 Dec 2026"), rowTexts(rows[3]))
        assertEquals("Totals (0)", rows[6]["A7"]!!.second)
        assertNull(parse(parts.getValue("xl/worksheets/sheet1.xml")).all("autoFilter").firstOrNull())
    }

    @Test fun columnLettersAndNumbers() {
        assertEquals(listOf("A", "Z", "AA", "AZ", "ZZ", "AAA"), listOf(0, 25, 26, 51, 701, 702).map(XlsxParts::columnName))
        assertEquals(listOf("3", "-2", "1.5", "0"), listOf(3.0, -2.0, 1.5, 0.0).map(XlsxParts::numberText))
        assertEquals("", XlsxParts.cellXml("A1", XlsxParts.Cell(XlsxParts.Value.Number(Double.NaN))))
        assertEquals("", XlsxParts.cellXml("A1", XlsxParts.Cell.text("")))
        assertEquals("'It''s'", XlsxParts.quotedSheetName("It's"))
        assertEquals("a &amp; b &quot;c&quot;😀", XlsxParts.escape("a & b \"c\"\u0000￾😀"))
    }

    /** Sheet names are fixed app strings: one Excel refuses is a programmer error, never a file Excel can't open. */
    @Test fun aSheetNameExcelRefusesIsAProgrammerError() {
        assertEquals("Line items", XlsxParts.sheetName("Line items"))
        assertEquals("x".repeat(31), XlsxParts.sheetName("x".repeat(31)))
        assertEquals("It's", XlsxParts.sheetName("It's"))
        assertEquals("Histories", XlsxParts.sheetName("Histories"))
        for (bad in listOf("", "x".repeat(32), "a[b", "a]b", "a:b", "a*b", "a?b", "a/b", "a\\b", "'Quoted", "Quoted'", "History", "history")) {
            assertTrue(bad, runCatching { XlsxParts.sheetName(bad) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(bad, runCatching { XlsxParts.quotedSheetName(bad) }.exceptionOrNull() is IllegalArgumentException)
        }
        // An app string over the limit stops the workbook before any part is made.
        val long = words.copy(lineItems = "Line items for this job and site, all of them")
        assertTrue(runCatching { VariationWorkbook.entries(export(includeCost = true), header, long, "£", null) }.exceptionOrNull() is IllegalArgumentException)
    }
}
