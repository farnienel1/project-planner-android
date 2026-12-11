package us.projectplanner.android.ui.pay

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** One table row: `overtimeReportRows.table[i]` (day, job, start–finish, overtime; a declined line's note). */
data class OvertimeReportTableRow(
    val day: String,
    val job: String,
    val time: String,
    val overtime: String,
    val note: String = "",
    val declined: Boolean = false,
)

/** Everything the PDF draws, read from the rulebook's `overtimeReportRows` answer for the saved copy. */
data class OvertimeReportContent(
    val title: String,
    val companyName: String,
    val personName: String,
    val period: String,
    val generated: String,
    val columns: List<String>,
    val rows: List<OvertimeReportTableRow>,
    val totalLabel: String,
    val totalValue: String,
    val emptyMessage: String,
    val footer: String,
    /** `outOfDateNote` when `outOfDate`, else "". */
    val outOfDateNote: String,
) {
    companion object {
        /** Reads `overtimeReportRows`; null when a field is missing (the screen then says it could not load the rules). */
        fun from(rows: JsonObject): OvertimeReportContent? {
            fun text(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.contentOrNull
            val table = (rows["table"] as? JsonArray)?.map { element ->
                val row = element as? JsonObject ?: return null
                OvertimeReportTableRow(
                    day = text(row, "day").orEmpty(),
                    job = text(row, "job").orEmpty(),
                    time = text(row, "time").orEmpty(),
                    overtime = text(row, "overtime").orEmpty(),
                    note = text(row, "note").orEmpty(),
                    declined = (row["declined"] as? JsonPrimitive)?.booleanOrNull == true,
                )
            } ?: return null
            val columns = (rows["columns"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull ?: return null } ?: return null
            val outOfDate = (rows["outOfDate"] as? JsonPrimitive)?.booleanOrNull == true
            return OvertimeReportContent(
                title = text(rows, "documentTitle") ?: return null,
                companyName = text(rows, "companyName").orEmpty(),
                personName = text(rows, "personName").orEmpty(),
                period = text(rows, "period").orEmpty(),
                generated = text(rows, "generated").orEmpty(),
                columns = columns,
                rows = table,
                totalLabel = text(rows, "totalLabel").orEmpty(),
                totalValue = text(rows, "totalValue").orEmpty(),
                emptyMessage = text(rows, "emptyMessage").orEmpty(),
                footer = text(rows, "footer").orEmpty(),
                outOfDateNote = if (outOfDate) text(rows, "outOfDateNote").orEmpty() else "",
            )
        }
    }
}

/** Which rows go on which page (iOS `OvertimeReportPagination`). */
data class OvertimeReportPagination(val pages: List<List<Int>>, val totalsPage: Int) {
    val pageCount: Int get() = pages.size
}

/** The page and table geometry, in PDF points (iOS `OvertimeReportPDFLayout`). Look only. */
object OvertimeReportLayout {
    const val PAGE_WIDTH = 595
    const val PAGE_HEIGHT = 842
    const val MARGIN = 28f
    val contentWidth: Float get() = PAGE_WIDTH - MARGIN * 2
    val contentBottom: Float get() = PAGE_HEIGHT - MARGIN - 26
    const val TABLE_HEADER_HEIGHT = 24f
    const val TOTALS_GAP = 12f
    const val TOTALS_HEIGHT = 46f
    const val EMPTY_STATE_HEIGHT = 30f
    val continuationTableTop: Float get() = MARGIN + 24
    /** Day, Job, Start–Finish, Overtime (the last right-aligned). */
    val columnWidths = listOf(112f, 205f, 92f, 130f)
    const val CELL_PADDING = 8f
    const val OUT_OF_DATE_BANNER_HEIGHT = 30f

    /**
     * iOS `OvertimeReportPDFLayout.paginate`: page 1's table starts at [firstTableTop], later pages at [nextTableTop];
     * each page with rows repeats the table header; the total goes under the last row, or alone on a new page.
     */
    fun paginate(
        rowHeights: List<Float>,
        firstTableTop: Float,
        nextTableTop: Float,
        bottom: Float,
        tableHeader: Float = TABLE_HEADER_HEIGHT,
        emptyHeight: Float = EMPTY_STATE_HEIGHT,
        gap: Float = TOTALS_GAP,
        totals: Float = TOTALS_HEIGHT,
    ): OvertimeReportPagination {
        val pages = mutableListOf(mutableListOf<Int>())
        var y = firstTableTop + tableHeader
        if (rowHeights.isEmpty()) y += emptyHeight
        rowHeights.forEachIndexed { index, height ->
            if (y + height > bottom && pages.last().isNotEmpty()) {
                pages.add(mutableListOf())
                y = nextTableTop + tableHeader
            }
            pages.last().add(index)
            y += height
        }
        if (y + gap + totals > bottom) pages.add(mutableListOf())
        return OvertimeReportPagination(pages, pages.size - 1)
    }

    /** The page number at the foot: "2 / 3" (iOS writes "Page 2 of 3" in Swift: known issue #72, P97). */
    fun pageLabel(page: Int, count: Int): String = "${page + 1} / ${maxOf(count, 1)}"
}
