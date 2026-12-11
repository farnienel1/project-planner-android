package us.projectplanner.android.ui.xlsx

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A minimal Office Open XML (.xlsx) writer: the XML parts as text and the zip around them (`java.util.zip`), no library.
 * Presentation only: it draws cells it is given and decides nothing (every row, column and total comes from the
 * rulebook). The twin of iOS `SimpleZipWriter` and the XML helpers of `VariationWorkbookBuilder.swift`; wave 5 Q32
 * ("the workbook written as XML parts").
 */
object XlsxParts {
    const val MIME_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    const val MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    const val REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
    const val OFFICE_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    /** One cell's value: a number, a text or nothing. */
    sealed interface Value {
        data class Number(val value: Double) : Value
        data class Text(val value: String) : Value
        data object Empty : Value
    }

    /** A cell with its style index in the workbook's `cellXfs` (0 is plain). */
    data class Cell(val value: Value, val style: Int = 0) {
        companion object {
            /** A text cell; an empty text is an empty cell, as iOS `Cell.text`. */
            fun text(value: String, style: Int = 0) = Cell(if (value.isEmpty()) Value.Empty else Value.Text(value), style)
        }
    }

    /**
     * [value] safe inside XML text or an attribute: characters XML 1.0 cannot hold are dropped, then `& < > "` escaped
     * (iOS `escapeXML`).
     */
    fun escape(value: String): String {
        val kept = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            val ok = cp == 0x9 || cp == 0xA || cp == 0xD || (cp in 0x20..0xD7FF) || (cp in 0xE000..0xFFFD) || cp >= 0x10000
            if (ok) kept.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return kept.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }

    /** The column letters of a 0-based index: 0 → A, 25 → Z, 26 → AA. */
    fun columnName(index: Int): String {
        var n = index + 1
        val name = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            name.insert(0, ('A' + rem))
            n = (n - 1) / 26
        }
        return name.toString()
    }

    /** A number as the cell's `<v>`: whole numbers without a decimal point (iOS `numberText`). Plain digits, any locale. */
    fun numberText(value: Double): String =
        if (value == Math.rint(value) && kotlin.math.abs(value) < 1e15) value.toLong().toString() else value.toString()

    /**
     * One cell's XML. Text is always an inline string, so a value that starts with = + - @ is never read as a formula.
     * An empty cell with no style, and a number that is not finite, are left out.
     */
    fun cellXml(ref: String, cell: Cell): String {
        val s = if (cell.style != 0) " s=\"${cell.style}\"" else ""
        return when (val v = cell.value) {
            Value.Empty -> if (cell.style != 0) "<c r=\"$ref\"$s/>" else ""
            is Value.Number -> if (!v.value.isFinite()) "" else "<c r=\"$ref\"$s><v>${numberText(v.value)}</v></c>"
            is Value.Text -> "<c r=\"$ref\"$s t=\"inlineStr\"><is><t xml:space=\"preserve\">${escape(v.value)}</t></is></c>"
        }
    }

    /**
     * A worksheet: frozen above row [freezeRow] + 1, the column [widths], the rows, an optional auto filter range and
     * drawing (`rId1` of the sheet's relationships). iOS `sheetXML`.
     */
    fun sheetXml(rows: List<List<Cell>>, widths: List<Int>, freezeRow: Int, drawing: Boolean, autoFilter: String?): String {
        val cols = widths.mapIndexed { i, w -> "<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$w\" customWidth=\"1\"/>" }.joinToString("")
        val body = StringBuilder()
        rows.forEachIndexed { r, row ->
            body.append("<row r=\"").append(r + 1).append("\">")
            row.forEachIndexed { c, cell -> body.append(cellXml("${columnName(c)}${r + 1}", cell)) }
            body.append("</row>")
        }
        val pane = "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"$freezeRow\" topLeftCell=\"A${freezeRow + 1}\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>"
        return XML_HEAD +
            "<worksheet xmlns=\"$MAIN_NS\" xmlns:r=\"$OFFICE_REL\">" +
            pane +
            (if (cols.isEmpty()) "" else "<cols>$cols</cols>") +
            "<sheetData>$body</sheetData>" +
            (autoFilter?.let { "<autoFilter ref=\"$it\"/>" } ?: "") +
            (if (drawing) "<drawing r:id=\"rId1\"/>" else "") +
            "</worksheet>"
    }

    /** The characters Excel refuses in a sheet name. */
    const val SHEET_NAME_FORBIDDEN = "[]:*?/\\"

    /** The longest sheet name Excel opens. */
    const val SHEET_NAME_MAX = 31

    /**
     * [name] when Excel accepts it as a sheet name: not empty, at most [SHEET_NAME_MAX] characters, none of
     * [SHEET_NAME_FORBIDDEN], no `'` first or last, and not "History" (Excel's own, any case). Sheet names are fixed app strings, so a failure is a programmer error (a wrong app string),
     * not a business rule: it throws instead of writing a file Excel refuses to open.
     */
    fun sheetName(name: String): String {
        require(
            name.isNotEmpty() && name.length <= SHEET_NAME_MAX && name.none { it in SHEET_NAME_FORBIDDEN } &&
                !name.startsWith("'") && !name.endsWith("'") && !name.equals("History", ignoreCase = true),
        ) {
            "Not a sheet name Excel accepts: \"$name\""
        }
        return name
    }

    /** A sheet name inside a formula reference: quoted, with `'` doubled ('Line items'). */
    fun quotedSheetName(name: String): String = "'" + sheetName(name).replace("'", "''") + "'"

    /**
     * Writes [entries] (path → bytes) as a zip, in the given order (`[Content_Types].xml` first by convention). The
     * caller closes [out].
     */
    fun writeZip(entries: Map<String, ByteArray>, out: OutputStream) {
        val zip = ZipOutputStream(out)
        for ((name, bytes) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        zip.finish()
    }
}
