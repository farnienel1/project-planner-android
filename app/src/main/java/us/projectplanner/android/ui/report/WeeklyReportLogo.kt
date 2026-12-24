package us.projectplanner.android.ui.report

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DocumentBrandRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.documentBrandRow
import us.projectplanner.android.ui.site.PictureLoad
import us.projectplanner.android.ui.site.ReportPictureLoader
import us.projectplanner.android.ui.site.SiteAuditPdfFiles
import us.projectplanner.android.ui.site.SiteAuditReportController

/** The company logo and where `documentBrandRow` puts it with the company name, the row's top at 0. */
class WeeklyReportBrand(val logo: Bitmap, val row: DocumentBrandRow)

/**
 * The company logo for the Weekly report's PDF (RULEBOOK §29.1), loaded as the site audit report loads it
 * (iOS `CompanyLogoLoader`, `WeeklyReportExportBuilder.drawPDFHeader`). No logo, one that does not load in time or that the
 * phone cannot read, or no answer from the rulebook: null, and the heading has the company name only, as on the website.
 * A name too long for the row beside the logo is left to the heading, which prints it whole; the logo then stands alone.
 */
class WeeklyReportLogo(
    private val engine: RulebookEngine,
    private val pictures: ReportPictureLoader,
    /** `companyLogoURL` as `parseCompanyDetails` reads it ([us.projectplanner.android.data.organizationLogoUrl]). */
    private val logoUrl: suspend () -> Answered<String>?,
) {
    suspend fun brand(organizationName: String): WeeklyReportBrand? {
        val url = logoUrl()?.value ?: return null
        val load = withTimeoutOrNull(SiteAuditReportController.LOGO_TIMEOUT_MS) { pictures.load(url) }
        val picture = (load as? PictureLoad.Loaded)?.picture ?: return null
        try {
            if (!picture.drawable) return null
            suspend fun row(name: String) = engine.documentBrandRow(
                y = 0f, right = WeeklyReportPdf.PAGE_W - WeeklyReportPdf.MARGIN, maxWidth = MAX_WIDTH, name = name,
                logoWidth = picture.width, logoHeight = picture.height, logoPadding = TILE_PADDING,
            )
            var row = row(organizationName) ?: return null
            if (row.nameRest.isNotEmpty()) row = row("") ?: return null
            val logo = withContext(Dispatchers.IO) { SiteAuditPdfFiles.decodeForReport(picture.file) } ?: return null
            return WeeklyReportBrand(logo, row)
        } finally {
            picture.file.delete()
        }
    }

    private companion object {
        /** Half of the heading: the report's own words keep the other half. */
        const val MAX_WIDTH = (WeeklyReportPdf.PAGE_W - WeeklyReportPdf.MARGIN * 2) / 2

        /** The white space around the logo on the navy band (iOS `tilePadding`). */
        const val TILE_PADDING = 4f
    }
}
