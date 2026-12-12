package us.projectplanner.android.ui.site

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.rulebook.VariationExport
import us.projectplanner.android.rulebook.VariationExportCell
import us.projectplanner.android.ui.xlsx.XlsxParts
import us.projectplanner.android.ui.xlsx.XlsxParts.Cell
import us.projectplanner.android.ui.xlsx.XlsxParts.MAIN_NS
import us.projectplanner.android.ui.xlsx.XlsxParts.OFFICE_REL
import us.projectplanner.android.ui.xlsx.XlsxParts.REL_NS
import us.projectplanner.android.ui.xlsx.XlsxParts.XML_HEAD
import us.projectplanner.android.ui.xlsx.XlsxParts.columnName
import us.projectplanner.android.ui.xlsx.XlsxParts.escape
import us.projectplanner.android.ui.xlsx.XlsxParts.quotedSheetName
import us.projectplanner.android.ui.xlsx.XlsxParts.sheetName
import us.projectplanner.android.ui.xlsx.XlsxParts.sheetXml
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * The words of the workbook that are not in the rulebook yet: sheet names and the header block. App strings until web
 * adds them (P140, owner answer Q93; known issue #79). iOS `VariationWorkbookBuilder.swift` :102–108, :122, :158.
 */
data class VariationWorkbookWords(
    /** "Variations": the first sheet's name and title. */
    val title: String,
    val company: String,
    val job: String,
    val generated: String,
    /** "by {name}" after the generated day. */
    val generatedBy: (String) -> String,
    /** "Totals ({count})" in the totals row's first cell; the count is the rulebook's `summaryTotals.count`. */
    val totals: (String) -> String,
    /** "Line items": the second sheet's name and title. */
    val lineItems: String,
)

/** The company logo for the drawing part: PNG or JPEG bytes ([type] `png` / `jpeg`) and its size in pixels. iOS `Logo`. */
class WorkbookLogo(val bytes: ByteArray, val type: String, val width: Int, val height: Int)

/** What the header block shows. [generatedDay] is `variationDateText(now, zone)` (the day only until P28 item 51). */
data class VariationWorkbookHeader(
    val companyName: String,
    /** "{job number} · {site name}" (`jobLine`). */
    val jobLine: String,
    val generatedDay: String,
    val generatedBy: String,
)

/**
 * The variations workbook's parts (parity A52 Excel export), the twin of iOS `VariationWorkbookBuilder.workbookEntries` and
 * web `lib/variations/variationWorkbook.ts`: sheet 1 (header block, one row per variation, the totals row, the logo as a
 * drawing part) and sheet 2 (line items). Every row, column, heading and total is `variationExportRows`' answer; this
 * only lays the cells out. Cost columns are those whose key is in `VARIATION_EXPORT_COST_KEYS`, dropped when the
 * answer's `includeCost` is false (iOS :99–100). Column widths, styles and the logo size are presentation, as iOS.
 */
object VariationWorkbook {
    private object Style {
        const val TEXT = 0
        const val BOLD = 1
        const val HEADER = 2
        const val TITLE = 3
        const val MONEY = 4
        const val NUMBER = 5
        const val MONEY_BOLD = 6
        const val NUMBER_BOLD = 7
        const val WRAP = 8
        const val MUTED = 9
    }

    /** Columns drawn with the number format (iOS `numberKeys`); presentation only. */
    private val numberKeys = setOf("labourHours", "materialLines", "evidenceCount", "quantity", "hours")

    /** Columns whose text wraps (iOS `wrapKeys`); presentation only. */
    private val wrapKeys = setOf("description", "heading", "previousNumbers")

    private fun value(cell: VariationExportCell?): XlsxParts.Value = when (cell) {
        is VariationExportCell.Number -> XlsxParts.Value.Number(cell.value)
        is VariationExportCell.Text -> XlsxParts.Value.Text(cell.value)
        else -> XlsxParts.Value.Empty
    }

    private fun style(key: String, value: XlsxParts.Value, costKeys: Set<String>): Int = when {
        value is XlsxParts.Value.Number -> if (key in costKeys) Style.MONEY else if (key in numberKeys) Style.NUMBER else Style.TEXT
        key in wrapKeys -> Style.WRAP
        else -> Style.TEXT
    }

    /** The zip entries of the .xlsx, `[Content_Types].xml` first. [currencySymbol] is `currencySymbol(rows.currency)`. */
    fun entries(rows: VariationExport, header: VariationWorkbookHeader, words: VariationWorkbookWords, currencySymbol: String, logo: WorkbookLogo?): Map<String, ByteArray> {
        val costKeys = rows.costKeys
        val summaryColumns = rows.summaryColumns.filter { rows.includeCost || it.key !in costKeys }
        val lineColumns = rows.lineColumns.filter { rows.includeCost || it.key !in costKeys }
        val generated = listOf(header.generatedDay, if (header.generatedBy.isEmpty()) "" else words.generatedBy(header.generatedBy))
            .filter { it.isNotEmpty() }.joinToString(" ")
        val head: List<List<Cell>> = listOf(
            listOf(Cell.text(words.title, Style.TITLE)),
            listOf(Cell.text(words.company, Style.BOLD), Cell.text(header.companyName)),
            listOf(Cell.text(words.job, Style.BOLD), Cell.text(header.jobLine)),
            listOf(Cell.text(words.generated, Style.BOLD), Cell.text(generated)),
            emptyList(),
        )
        val summaryHead = summaryColumns.map { Cell.text(it.label, Style.HEADER) }
        val summaryBody = rows.summaryRows.map { row ->
            summaryColumns.map { column -> value(row[column.key]).let { Cell(it, style(column.key, it, costKeys)) } }
        }
        val count = (rows.summaryTotals["count"] as? VariationExportCell.Number)?.value?.toLong() ?: 0L
        val totalsRow = summaryColumns.mapIndexed { index, column ->
            if (index == 0) {
                Cell.text(words.totals(count.toString()), Style.BOLD)
            } else {
                when (val total = value(rows.summaryTotals[column.key])) {
                    is XlsxParts.Value.Number -> Cell(total, if (column.key in costKeys) Style.MONEY_BOLD else Style.NUMBER_BOLD)
                    else -> Cell(XlsxParts.Value.Empty, Style.NUMBER_BOLD)
                }
            }
        }
        val firstTableRow = head.size + 1
        val lastSummaryColumn = columnName(maxOf(summaryColumns.size - 1, 0))
        val sheet1 = sheetXml(
            rows = head + listOf(summaryHead) + summaryBody + listOf(totalsRow),
            widths = summaryColumns.map {
                when (it.key) {
                    "description" -> 48
                    "heading" -> 32
                    "previousNumbers" -> 22
                    "raisedBy" -> 20
                    else -> 14
                }
            },
            freezeRow = firstTableRow,
            drawing = logo != null,
            autoFilter = if (summaryBody.isEmpty()) null else "A$firstTableRow:$lastSummaryColumn${firstTableRow + summaryBody.size}",
        )
        val lineHead = lineColumns.map { Cell.text(it.label, Style.HEADER) }
        val lineBody = rows.lineRows.map { row ->
            lineColumns.map { column -> value(row[column.key]).let { Cell(it, style(column.key, it, costKeys)) } }
        }
        val lastLineColumn = columnName(maxOf(lineColumns.size - 1, 0))
        val sheet2 = sheetXml(
            rows = listOf(listOf(Cell.text(words.lineItems, Style.TITLE)), listOf(Cell.text(header.jobLine, Style.MUTED)), emptyList(), lineHead) + lineBody,
            widths = lineColumns.map {
                when (it.key) {
                    "description" -> 44
                    "subcontractor" -> 24
                    "type" -> 15
                    else -> 12
                }
            },
            freezeRow = 4,
            drawing = false,
            autoFilter = if (lineBody.isEmpty()) null else "A4:$lastLineColumn${4 + lineBody.size}",
        )
        val definedNames = buildString {
            if (summaryBody.isEmpty() && lineBody.isEmpty()) return@buildString
            append("<definedNames>")
            if (summaryBody.isNotEmpty()) {
                append("<definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"0\" hidden=\"1\">")
                append(escape("${quotedSheetName(words.title)}!\$A\$$firstTableRow:\$$lastSummaryColumn\$${firstTableRow + summaryBody.size}"))
                append("</definedName>")
            }
            if (lineBody.isNotEmpty()) {
                append("<definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"1\" hidden=\"1\">")
                append(escape("${quotedSheetName(words.lineItems)}!\$A\$4:\$$lastLineColumn\$${4 + lineBody.size}"))
                append("</definedName>")
            }
            append("</definedNames>")
        }
        val contentTypes = buildString {
            append(XML_HEAD)
            append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
            append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
            append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
            append("<Default Extension=\"png\" ContentType=\"image/png\"/><Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>")
            append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
            append("<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
            append("<Override PartName=\"/xl/worksheets/sheet2.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
            append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>")
            if (logo != null) append("<Override PartName=\"/xl/drawings/drawing1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawing+xml\"/>")
            append("</Types>")
        }
        val entries = LinkedHashMap<String, ByteArray>()
        entries["[Content_Types].xml"] = contentTypes.toByteArray()
        entries["_rels/.rels"] = (XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
            "<Relationship Id=\"rId1\" Type=\"$OFFICE_REL/officeDocument\" Target=\"xl/workbook.xml\"/>" +
            "</Relationships>").toByteArray()
        entries["xl/workbook.xml"] = (XML_HEAD + "<workbook xmlns=\"$MAIN_NS\" xmlns:r=\"$OFFICE_REL\">" +
            "<sheets><sheet name=\"${escape(sheetName(words.title))}\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"${escape(sheetName(words.lineItems))}\" sheetId=\"2\" r:id=\"rId2\"/></sheets>" +
            definedNames +
            "</workbook>").toByteArray()
        entries["xl/_rels/workbook.xml.rels"] = (XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
            "<Relationship Id=\"rId1\" Type=\"$OFFICE_REL/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"$OFFICE_REL/worksheet\" Target=\"worksheets/sheet2.xml\"/>" +
            "<Relationship Id=\"rId3\" Type=\"$OFFICE_REL/styles\" Target=\"styles.xml\"/>" +
            "</Relationships>").toByteArray()
        entries["xl/styles.xml"] = stylesXml(currencySymbol).toByteArray()
        entries["xl/worksheets/sheet1.xml"] = sheet1.toByteArray()
        entries["xl/worksheets/sheet2.xml"] = sheet2.toByteArray()
        if (logo != null) {
            val media = "image1.${logo.type}"
            entries["xl/worksheets/_rels/sheet1.xml.rels"] = (XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rId1\" Type=\"$OFFICE_REL/drawing\" Target=\"../drawings/drawing1.xml\"/>" +
                "</Relationships>").toByteArray()
            entries["xl/drawings/drawing1.xml"] = drawingXml(logo, columnIndex = maxOf(3, summaryColumns.size - 3)).toByteArray()
            entries["xl/drawings/_rels/drawing1.xml.rels"] = (XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rId1\" Type=\"$OFFICE_REL/image\" Target=\"../media/$media\"/>" +
                "</Relationships>").toByteArray()
            entries["xl/media/$media"] = logo.bytes
        }
        return entries
    }

    /** The styles part (iOS `stylesXML`): money cells use `"{symbol}"#,##0.00` with the rulebook's `currencySymbol`. */
    private fun stylesXml(currencySymbol: String): String {
        val moneyFormat = escape("\"${currencySymbol.replace("\"", "")}\"#,##0.00")
        return XML_HEAD +
            "<styleSheet xmlns=\"$MAIN_NS\">" +
            "<numFmts count=\"2\"><numFmt numFmtId=\"164\" formatCode=\"$moneyFormat\"/><numFmt numFmtId=\"165\" formatCode=\"#,##0.##\"/></numFmts>" +
            "<fonts count=\"5\">" +
            "<font><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
            "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
            "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/></font>" +
            "<font><b/><sz val=\"16\"/><color rgb=\"FF0C2350\"/><name val=\"Calibri\"/></font>" +
            "<font><sz val=\"10\"/><color rgb=\"FF5B6475\"/><name val=\"Calibri\"/></font>" +
            "</fonts>" +
            "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" +
            "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF0C2350\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>" +
            "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>" +
            "<border><left/><right/><top style=\"thin\"><color rgb=\"FF0C2350\"/></top><bottom/><diagonal/></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"10\">" +
            "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"><alignment vertical=\"top\"/></xf>" +
            "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"><alignment vertical=\"top\"/></xf>" +
            "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"><alignment vertical=\"center\" wrapText=\"1\"/></xf>" +
            "<xf numFmtId=\"0\" fontId=\"3\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>" +
            "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"><alignment vertical=\"top\"/></xf>" +
            "<xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"><alignment vertical=\"top\"/></xf>" +
            "<xf numFmtId=\"164\" fontId=\"1\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\"/>" +
            "<xf numFmtId=\"165\" fontId=\"1\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\"/>" +
            "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\"><alignment vertical=\"top\" wrapText=\"1\"/></xf>" +
            "<xf numFmtId=\"0\" fontId=\"4\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>" +
            "</cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
            "</styleSheet>"
    }

    /** The logo, at most 180 × 60 px, in EMU (9525 per pixel), anchored at row 1 of [columnIndex] (iOS `drawingXML`). */
    private fun drawingXml(logo: WorkbookLogo, columnIndex: Int): String {
        val scale = minOf(180.0 / logo.width, 60.0 / logo.height, 1.0)
        val cx = Math.round(logo.width * scale * 9525)
        val cy = Math.round(logo.height * scale * 9525)
        return XML_HEAD +
            "<xdr:wsDr xmlns:xdr=\"http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$OFFICE_REL\">" +
            "<xdr:oneCellAnchor><xdr:from><xdr:col>$columnIndex</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>0</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>" +
            "<xdr:ext cx=\"$cx\" cy=\"$cy\"/>" +
            "<xdr:pic><xdr:nvPicPr><xdr:cNvPr id=\"2\" name=\"Company logo\" descr=\"Company logo\"/><xdr:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></xdr:cNvPicPr></xdr:nvPicPr>" +
            "<xdr:blipFill><a:blip r:embed=\"rId1\"/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill>" +
            "<xdr:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></xdr:spPr></xdr:pic>" +
            "<xdr:clientData/></xdr:oneCellAnchor></xdr:wsDr>"
    }
}

/**
 * Writes the workbook into its own folder in the viewer's temporary folder (`cache/viewer/variations-{random}/{fileName}`,
 * shared through `ViewerFileProvider` and swept after an hour), so the file keeps the rulebook's name for the share sheet
 * and a later export never overwrites one a share sheet is still reading. A name the file system cannot take falls back
 * to `variations.xlsx` (iOS `variationExportFileName`'s fallback).
 */
class VariationWorkbookFiles(private val folder: () -> File) : WorkbookFileWriter {
    override suspend fun write(fileName: String, entries: Map<String, ByteArray>): File? = withContext(Dispatchers.IO) {
        val dir = File(folder(), "variations-${UUID.randomUUID()}")
        val named = fileName.takeIf { it.isNotBlank() && !it.contains('/') && it.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES }
        for (name in listOfNotNull(named, FALLBACK_NAME).distinct()) {
            val file = File(dir, name)
            try {
                dir.mkdirs()
                file.outputStream().use { XlsxParts.writeZip(entries, it) }
                return@withContext file
            } catch (e: CancellationException) {
                dir.deleteRecursively()
                throw e
            } catch (e: Exception) {
                file.delete()
            }
        }
        dir.deleteRecursively()
        null
    }

    companion object {
        const val FALLBACK_NAME = "variations.xlsx"

        /** The longest file name Android's file systems take, in UTF-8 bytes. */
        const val MAX_NAME_BYTES = 255
    }
}
