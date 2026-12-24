package us.projectplanner.android.ui.report

import us.projectplanner.android.rulebook.WeeklyReportSheetRow
import us.projectplanner.android.ui.xlsx.XlsxParts
import us.projectplanner.android.ui.xlsx.XlsxParts.Cell
import us.projectplanner.android.ui.xlsx.XlsxParts.MAIN_NS
import us.projectplanner.android.ui.xlsx.XlsxParts.OFFICE_REL
import us.projectplanner.android.ui.xlsx.XlsxParts.REL_NS
import us.projectplanner.android.ui.xlsx.XlsxParts.XML_HEAD

/**
 * The Weekly report's Excel file: one sheet, every row as `weeklyReportSheetRows` gives it, in the parts and styles web
 * (`lib/weekly-report/weeklyReportWorkbook.ts`) and the iPhone (`WeeklyReportExportBuilder.workbookEntries`) write. Every
 * cell is text: a cell that starts with = + - @ is never read as a formula, because it is stored as an inline string
 * ([XlsxParts.cellXml]), so no `'` goes in front of it.
 */
object WeeklyReportWorkbook {
    /** The sheet's name, as web and the iPhone. */
    const val SHEET_NAME = "Weekly Report"
    private const val BOLD = 1

    /** The zip entries of the .xlsx, `[Content_Types].xml` first. */
    fun entries(rows: List<WeeklyReportSheetRow>): Map<String, ByteArray> = linkedMapOf(
        "[Content_Types].xml" to XML_HEAD +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
            "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
            "</Types>",
        "_rels/.rels" to XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
            "<Relationship Id=\"rId1\" Type=\"$OFFICE_REL/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>",
        "xl/workbook.xml" to XML_HEAD + "<workbook xmlns=\"$MAIN_NS\" xmlns:r=\"$OFFICE_REL\">" +
            "<sheets><sheet name=\"${XlsxParts.escape(XlsxParts.sheetName(SHEET_NAME))}\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
        "xl/_rels/workbook.xml.rels" to XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
            "<Relationship Id=\"rId1\" Type=\"$OFFICE_REL/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
            "<Relationship Id=\"rId2\" Type=\"$OFFICE_REL/styles\" Target=\"styles.xml\"/></Relationships>",
        "xl/styles.xml" to STYLES,
        "xl/worksheets/sheet1.xml" to sheet(rows),
    ).mapValues { it.value.toByteArray() }

    private fun sheet(rows: List<WeeklyReportSheetRow>): String = buildString {
        append(XML_HEAD).append("<worksheet xmlns=\"$MAIN_NS\"><sheetData>")
        rows.forEachIndexed { r, row ->
            // A row with no text at all is left out: it reads as an empty row (web `weeklyReportWorkbook.ts`).
            if (row.cells.all(String::isEmpty)) return@forEachIndexed
            append("<row r=\"").append(r + 1).append("\">")
            row.cells.forEachIndexed { c, text -> append(XlsxParts.cellXml("${XlsxParts.columnName(c)}${r + 1}", Cell.text(text, if (row.bold) BOLD else 0))) }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    /** Style 0 plain, 1 bold (web `STYLES`, iOS `stylesXML`). */
    private const val STYLES = XML_HEAD + "<styleSheet xmlns=\"$MAIN_NS\">" +
        "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
        "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
        "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
        "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
        "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
        "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"
}
