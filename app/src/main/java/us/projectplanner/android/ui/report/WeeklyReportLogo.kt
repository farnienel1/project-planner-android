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
import us.projectplanner.android.ui.site.ReportPicture
import us.projectplanner.android.ui.site.ReportPictureLoader
import us.projectplanner.android.ui.site.SiteAuditPdfFiles
import us.projectplanner.android.ui.site.SiteAuditReportController

/** The company logo and where `documentBrandRow` puts it, the row's top at 0. */
class WeeklyReportBrand(val logo: Bitmap, val row: DocumentBrandRow)

/**
 * The company logo for the Weekly report's PDF (RULEBOOK §29.1) and its page's heading ([heading]), loaded as the site audit report loads it
 * (iOS `CompanyLogoLoader`, `WeeklyReportExportBuilder.drawPDFHeader`). No logo, one that does not load in time or that the
 * phone cannot read, or no answer from the rulebook: null, and the heading has the company name only, as on the website.
 * The rulebook is asked for the logo alone (iOS `DocumentBrandRow.layout(… maxWidth: 160, name: "")`): the company name is
 * written once, at the left of the heading.
 */
class WeeklyReportLogo(
    private val engine: RulebookEngine,
    private val pictures: ReportPictureLoader,
    /** `companyLogoURL` as `parseCompanyDetails` reads it ([us.projectplanner.android.data.organizationLogoUrl]). */
    private val logoUrl: suspend () -> Answered<String>?,
) {
    /** The logo for the page's own heading (iOS `brandHeader`'s `logoImage`); null: the heading says WEEKLY REPORT there. */
    suspend fun heading(): Bitmap? = loaded { picture ->
        withContext(Dispatchers.IO) { SiteAuditPdfFiles.decodeForReport(picture.file, HEADING_MAX_PIXELS) }
    }

    suspend fun brand(): WeeklyReportBrand? = loaded { picture ->
        val row = engine.documentBrandRow(
            y = 0f, right = WeeklyReportPdf.PAGE_W - WeeklyReportPdf.MARGIN, maxWidth = MAX_WIDTH, name = "",
            logoWidth = picture.width, logoHeight = picture.height, logoPadding = TILE_PADDING,
        ) ?: return@loaded null
        withContext(Dispatchers.IO) { SiteAuditPdfFiles.decodeForReport(picture.file) }?.let { WeeklyReportBrand(it, row) }
    }

    /** Loads the logo, hands it to [use] when the phone can draw it, and removes the downloaded copy. */
    private suspend fun <T : Any> loaded(use: suspend (ReportPicture) -> T?): T? {
        val url = logoUrl()?.value ?: return null
        val load = withTimeoutOrNull(SiteAuditReportController.LOGO_TIMEOUT_MS) { pictures.load(url) }
        val picture = (load as? PictureLoad.Loaded)?.picture ?: return null
        return try {
            if (picture.drawable) use(picture) else null
        } finally {
            picture.file.delete()
        }
    }

    private companion object {
        /** Room for the widest logo the rulebook draws and its tile (iOS `maxWidth: 160`). */
        const val MAX_WIDTH = 160f

        /** The white space around the logo on the navy band (iOS `tilePadding`). */
        const val TILE_PADDING = 4f

        /** Enough for the heading's 56 by 44 on the sharpest screen. */
        const val HEADING_MAX_PIXELS = 320
    }
}
