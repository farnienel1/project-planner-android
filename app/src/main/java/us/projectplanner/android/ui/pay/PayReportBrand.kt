package us.projectplanner.android.ui.pay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.organizationLogoUrl
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DocumentBrandRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.documentBrandRow
import us.projectplanner.android.ui.pdf.asWritten
import us.projectplanner.android.ui.site.PictureLoad
import us.projectplanner.android.ui.site.ReportPictureLoader
import us.projectplanner.android.ui.site.SiteAuditPdfFiles
import us.projectplanner.android.ui.site.SiteAuditReportController
import us.projectplanner.android.ui.site.SiteAuditReportImages

/**
 * The company logo and name at the top right of a pay report's A4 page (RULEBOOK §29.1), as `documentBrandRow` places
 * them with the row's top at 0. [logo] null: the name alone. iOS: `DocumentBrandRow.draw`.
 */
class PayReportBrand(val logo: Bitmap?, val row: DocumentBrandRow) {
    /** Where the row starts: the title beside it ends before this. */
    val left: Float get() = minOf(row.tile?.x ?: row.logo?.x ?: row.nameX, row.nameX)

    /** Draws the row with its top at [top] and its right edge at [right]; returns the name's lines as drawn. */
    fun draw(canvas: Canvas, top: Float, right: Float, nameColour: Int): List<Pair<String, RectF>> {
        val box = row.logo
        if (logo != null && box != null) {
            canvas.drawBitmap(logo, null, RectF(box.x, top + box.y, box.x + box.w, top + box.y + box.h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = nameColour
            textSize = row.nameSize
            typeface = Typeface.DEFAULT_BOLD
        }
        // The rulebook measured the name in Helvetica; Android's letters may be wider, never past the margin.
        val widest = row.lines.maxOfOrNull { paint.measureText(it.text) } ?: 0f
        if (widest > right - row.nameX) paint.textSize = row.nameSize * (right - row.nameX) / widest
        return row.lines.map { line ->
            canvas.drawText(asWritten(line.text), row.nameX, top + line.baseline, paint)
            line.text to RectF(row.nameX, top + line.baseline - paint.textSize, row.nameX + paint.measureText(line.text), top + line.baseline)
        }
    }
}

/**
 * Loads [PayReportBrand] for a price work, expenses or overtime report, the logo as the site audit report loads it (iOS
 * `CompanyLogoLoader`). No logo, or one that does not load in time or the phone cannot read: the name alone. A name too long
 * for the row beside the logo is whole under "Company" in the heading, so the logo then stands alone.
 */
class PayReportBrands(
    private val engine: RulebookEngine,
    private val pictures: ReportPictureLoader,
    /** `companyLogoURL` as `parseCompanyDetails` reads it ([us.projectplanner.android.data.organizationLogoUrl]). */
    private val logoUrl: suspend () -> Answered<String>?,
) {
    /** The row ending at [right], at most [maxWidth] wide; null when the rulebook had no answer. */
    suspend fun load(companyName: String, right: Float, maxWidth: Float): PayReportBrand? {
        val url = logoUrl()?.value?.takeIf(String::isNotBlank)
        val load = url?.let { withTimeoutOrNull(SiteAuditReportController.LOGO_TIMEOUT_MS) { pictures.load(it) } }
        val picture = (load as? PictureLoad.Loaded)?.picture
        try {
            val logo = picture?.takeIf { it.drawable }?.let { withContext(Dispatchers.IO) { SiteAuditPdfFiles.decodeForReport(it.file) } }
            suspend fun row(name: String) = engine.documentBrandRow(
                y = 0f, right = right, maxWidth = maxWidth, name = name,
                logoWidth = logo?.let { picture?.width }, logoHeight = logo?.let { picture?.height }, logoPadding = 0f,
            )
            var row = row(companyName) ?: return null
            if (row.nameRest.isNotEmpty()) row = row("") ?: return null
            return PayReportBrand(logo, row)
        } finally {
            picture?.file?.delete()
        }
    }

    companion object {
        /** The logo and name of [organizationId] on an overtime report, at most half the page wide (iOS `drawTitleBlock`). */
        fun overtime(engine: RulebookEngine, fetcher: StoredFileFetcher, listener: PlannedListener, organizationId: String): suspend (String) -> PayReportBrand? {
            val brands = PayReportBrands(engine, SiteAuditReportImages(engine, fetcher)) {
                organizationLogoUrl(engine, listener, organizationId, SiteAuditReportController.LOGO_TIMEOUT_MS)
            }
            val width = OvertimeReportLayout.contentWidth
            return { name -> brands.load(name, right = OvertimeReportLayout.MARGIN + width, maxWidth = width / 2) }
        }
    }
}
