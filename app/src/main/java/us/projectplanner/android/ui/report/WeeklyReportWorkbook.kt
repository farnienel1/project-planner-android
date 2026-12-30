package us.projectplanner.android.ui.report

import us.projectplanner.android.rulebook.WeeklyReportWorkbookCell
import us.projectplanner.android.rulebook.WeeklyReportWorkbookCell.Tone
import us.projectplanner.android.rulebook.WeeklyReportWorkbookSheet
import us.projectplanner.android.rulebook.WeeklyReportWorkbookStyle
import us.projectplanner.android.ui.xlsx.XlsxParts
import us.projectplanner.android.ui.xlsx.XlsxParts.Cell
import us.projectplanner.android.ui.xlsx.XlsxParts.MAIN_NS
import us.projectplanner.android.ui.xlsx.XlsxParts.OFFICE_REL
import us.projectplanner.android.ui.xlsx.XlsxParts.REL_NS
import us.projectplanner.android.ui.xlsx.XlsxParts.Value
import us.projectplanner.android.ui.xlsx.XlsxParts.XML_HEAD

/**
 * The Weekly report's Excel file, drawn as web (`lib/weekly-report/weeklyReportWorkbook.ts`) and the iPhone
 * (`WeeklyReportWorkbookXML`) draw it. The sheets, their order, words, widths and figures are the rulebook's
 * (`weeklyReportWorkbookSheets`, §7); only the colours, sizes and lines are here. Hours, days and money are numbers Excel can
 * add up; words are inline strings ([XlsxParts.cellXml]), so one that starts with = + - @ is never read as a formula.
 */
object WeeklyReportWorkbook {
    private const val SHEET_ML = "application/vnd.openxmlformats-officedocument.spreadsheetml"
    private const val INK = "FF0F172A"
    private const val NAVY = "FF0F2744"
    private const val BLUE = "FF1D4ED8"
    private const val SLATE = "FF475569"
    private const val GREY = "FF64748B"
    private const val WHITE = "FFFFFFFF"

    /** Excel's own number for `#,##0.00`, and the first one a file may give a format of its own. */
    private const val TWO_DECIMALS = 4
    private const val MONEY = 164

    private enum class Line { Under, Over }
    private data class Look(
        val color: String = INK, val bold: Boolean = false, val italic: Boolean = false, val size: Int = 11, val fill: String? = null, val line: Line? = null,
        val height: Int? = null,
        /** Its words run over the empty cells beside them, never cut and never on a second line. */
        val runsOn: Boolean = false,
    )

    private fun look(style: WeeklyReportWorkbookStyle): Look = when (style) {
        WeeklyReportWorkbookStyle.Brand -> Look(NAVY, bold = true, size = 16, height = 24, runsOn = true)
        WeeklyReportWorkbookStyle.Title -> Look(BLUE, bold = true, size = 13, height = 20, runsOn = true)
        WeeklyReportWorkbookStyle.Meta -> Look(SLATE, runsOn = true)
        WeeklyReportWorkbookStyle.Heading -> Look(NAVY, bold = true, size = 13, height = 22, runsOn = true)
        WeeklyReportWorkbookStyle.Columns -> Look(WHITE, bold = true, fill = NAVY, height = 20)
        WeeklyReportWorkbookStyle.Row -> Look(line = Line.Under)
        WeeklyReportWorkbookStyle.Total -> Look(bold = true, fill = "FFE8EFF9", line = Line.Over, height = 20)
        WeeklyReportWorkbookStyle.Check -> Look(SLATE, height = 18, runsOn = true)
        WeeklyReportWorkbookStyle.GrandTotal -> Look(WHITE, bold = true, size = 13, fill = BLUE, height = 24)
        WeeklyReportWorkbookStyle.Empty, WeeklyReportWorkbookStyle.Note -> Look(GREY, italic = true, runsOn = true)
        WeeklyReportWorkbookStyle.Blank -> Look()
    }

    private fun Look.toned(tone: Tone?): Look = when (tone) {
        Tone.Good -> copy(fill = "FFE3F6EA", color = "FF166534")
        Tone.Warn -> copy(fill = "FFFEF3C7", color = "FF92400E")
        Tone.Right, null -> this
    }

    /** The zip entries of the .xlsx, `[Content_Types].xml` first. [moneyFormat]: `weeklyReportWorkbookMoneyFormat`. */
    fun entries(sheets: List<WeeklyReportWorkbookSheet>, moneyFormat: String): Map<String, ByteArray> {
        val styles = Styles(moneyFormat)
        val drawn = sheets.mapIndexed { i, sheet -> "xl/worksheets/sheet${i + 1}.xml" to sheetXml(sheet, styles, first = i == 0) }
        fun each(write: (WeeklyReportWorkbookSheet, Int) -> String) = sheets.mapIndexed { i, sheet -> write(sheet, i + 1) }.joinToString("")
        return (linkedMapOf(
            "[Content_Types].xml" to XML_HEAD +
                "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
                "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
                "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
                "<Override PartName=\"/xl/workbook.xml\" ContentType=\"$SHEET_ML.sheet.main+xml\"/>" +
                each { _, id -> "<Override PartName=\"/xl/worksheets/sheet$id.xml\" ContentType=\"$SHEET_ML.worksheet+xml\"/>" } +
                "<Override PartName=\"/xl/styles.xml\" ContentType=\"$SHEET_ML.styles+xml\"/>" +
                "</Types>",
            "_rels/.rels" to XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                "<Relationship Id=\"rId1\" Type=\"$OFFICE_REL/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>",
            "xl/workbook.xml" to XML_HEAD + "<workbook xmlns=\"$MAIN_NS\" xmlns:r=\"$OFFICE_REL\"><sheets>" +
                each { sheet, id -> "<sheet name=\"${XlsxParts.escape(XlsxParts.sheetName(sheet.name))}\" sheetId=\"$id\" r:id=\"rId$id\"/>" } +
                "</sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to XML_HEAD + "<Relationships xmlns=\"$REL_NS\">" +
                each { _, id -> "<Relationship Id=\"rId$id\" Type=\"$OFFICE_REL/worksheet\" Target=\"worksheets/sheet$id.xml\"/>" } +
                "<Relationship Id=\"rId${sheets.size + 1}\" Type=\"$OFFICE_REL/styles\" Target=\"styles.xml\"/></Relationships>",
            "xl/styles.xml" to styles.xml(),
        ) + drawn).mapValues { it.value.toByteArray() }
    }

    private fun sheetXml(sheet: WeeklyReportWorkbookSheet, styles: Styles, first: Boolean): String = buildString {
        append(XML_HEAD).append("<worksheet xmlns=\"$MAIN_NS\"><sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>")
        append("<sheetViews><sheetView showGridLines=\"0\"").append(if (first) " tabSelected=\"1\"" else "").append(" workbookViewId=\"0\"/></sheetViews>")
        append("<sheetFormatPr defaultRowHeight=\"15\"/><cols>")
        sheet.widths.forEachIndexed { c, width -> append("<col min=\"${c + 1}\" max=\"${c + 1}\" width=\"${XlsxParts.numberText(width)}\" customWidth=\"1\"/>") }
        append("</cols><sheetData>")
        var numbers = emptyList<Boolean>()
        sheet.rows.forEachIndexed { r, row ->
            if (row.style == WeeklyReportWorkbookStyle.Columns) numbers = row.cells.indices.map { c -> sheet.holdsNumbers(r, c) }
            // A row with no cells is left out: it reads as an empty row, and some readers misplace the rows after an empty <row/>.
            if (row.cells.isEmpty()) return@forEachIndexed
            val look = look(row.style)
            val lead = (row.cells[0] as? WeeklyReportWorkbookCell.Text)?.tone
            append("<row r=\"").append(r + 1).append('"')
            look.height?.let { append(" ht=\"$it\" customHeight=\"1\"") }
            append('>')
            row.cells.forEachIndexed { c, cell ->
                val drawn = when (cell) {
                    is WeeklyReportWorkbookCell.Number ->
                        Cell(Value.Number(cell.value), styles.id(look, format = if (cell.format == WeeklyReportWorkbookCell.Format.Money) MONEY else TWO_DECIMALS, right = true, wrap = false, top = row.style.isLine))
                    is WeeklyReportWorkbookCell.Text -> {
                        // Words run on over the empty cells beside them; else, or when they are too long for those too (`wrap`), they wrap in their own.
                        val wrap = !look.runsOn && (row.cells.getOrNull(c + 1).holdsSomething || cell.wrap)
                        // An empty cell is still written, with the row's look: a total is coloured from side to side, and no reader drops the row.
                        Cell.text(cell.text, styles.id(look.toned(lead), format = 0, right = !look.runsOn && numbers.getOrElse(c) { false }, wrap = wrap, top = row.style.isLine))
                    }
                }
                append(XlsxParts.cellXml("${XlsxParts.columnName(c)}${r + 1}", drawn))
            }
            append("</row>")
        }
        append("</sheetData><pageMargins left=\"0.4\" right=\"0.4\" top=\"0.5\" bottom=\"0.5\" header=\"0.3\" footer=\"0.3\"/>")
        append("<pageSetup paperSize=\"9\" orientation=\"landscape\" fitToWidth=\"1\" fitToHeight=\"0\"/></worksheet>")
    }

    private val WeeklyReportWorkbookStyle.isLine get() = this == WeeklyReportWorkbookStyle.Row
    private val WeeklyReportWorkbookCell?.holdsSomething get() = this is WeeklyReportWorkbookCell.Number || (this as? WeeklyReportWorkbookCell.Text)?.text?.isNotEmpty() == true

    /** Whether column [c] of the table whose column names are row [names] holds numbers: they stand on the right, and so does its name. */
    private fun WeeklyReportWorkbookSheet.holdsNumbers(names: Int, c: Int): Boolean =
        rows.drop(names + 1).takeWhile { it.style != WeeklyReportWorkbookStyle.Blank }.any { row ->
            val cell = row.cells.getOrNull(c)
            cell is WeeklyReportWorkbookCell.Number || (cell as? WeeklyReportWorkbookCell.Text)?.tone == Tone.Right
        }

    /** The looks the cells ask for, each once, as the file's styles part. */
    private class Styles(private val moneyFormat: String) {
        private val fonts = mutableListOf(font(Look()))
        private val fills = mutableListOf("<fill><patternFill patternType=\"none\"/></fill>", "<fill><patternFill patternType=\"gray125\"/></fill>")
        private val borders = mutableListOf(border(null))
        private val cells = mutableListOf("<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>")

        fun id(look: Look, format: Int, right: Boolean, wrap: Boolean, top: Boolean): Int {
            val fill = look.fill?.let { fills.place("<fill><patternFill patternType=\"solid\"><fgColor rgb=\"$it\"/><bgColor indexed=\"64\"/></patternFill></fill>") } ?: 0
            val align = "<alignment${if (right) " horizontal=\"right\"" else ""} vertical=\"${if (top) "top" else "center"}\"${if (wrap) " wrapText=\"1\"" else ""}/>"
            return cells.place(
                "<xf numFmtId=\"$format\" fontId=\"${fonts.place(font(look))}\" fillId=\"$fill\" borderId=\"${borders.place(border(look.line))}\" xfId=\"0\" " +
                    "applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\">$align</xf>",
            )
        }

        fun xml(): String = XML_HEAD + "<styleSheet xmlns=\"$MAIN_NS\">" +
            "<numFmts count=\"1\"><numFmt numFmtId=\"$MONEY\" formatCode=\"${XlsxParts.escape(moneyFormat)}\"/></numFmts>" +
            "<fonts count=\"${fonts.size}\">${fonts.joinToString("")}</fonts><fills count=\"${fills.size}\">${fills.joinToString("")}</fills>" +
            "<borders count=\"${borders.size}\">${borders.joinToString("")}</borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"${cells.size}\">${cells.joinToString("")}</cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"

        private fun MutableList<String>.place(entry: String): Int = indexOf(entry).takeIf { it >= 0 } ?: size.also { add(entry) }
        private fun font(look: Look) = "<font>${if (look.bold) "<b/>" else ""}${if (look.italic) "<i/>" else ""}<sz val=\"${look.size}\"/><color rgb=\"${look.color}\"/><name val=\"Calibri\"/></font>"
        private fun border(line: Line?) = "<border><left/><right/>" +
            (if (line == Line.Over) "<top style=\"medium\"><color rgb=\"$NAVY\"/></top>" else "<top/>") +
            (if (line == Line.Under) "<bottom style=\"thin\"><color rgb=\"FFDBE3ED\"/></bottom>" else "<bottom/>") + "<diagonal/></border>"
    }
}
