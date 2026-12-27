package us.projectplanner.android.ui.files

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.StoredFileFetcher

/**
 * What a person leaves in the app's temporary folder (`cache/`) that goes when they sign out: the overtime report and the
 * price work and expense reports, which hold pay, the site audit reports, the variations workbook, the week's calendar, the
 * last price list downloaded, the maps' pictures, which show where the jobs are, and the app's copies of the photos and
 * documents they took or picked for a form. With them go the postcodes the maps looked up (`PostcodeLookup.forget`).
 * The Weekly report, the toolbox talk PDFs and the exported timesheets have a clean-up of their own (`ProjectPlannerApp`).
 * So do the documents downloaded to be looked at in the app (`view-` in `cache/viewer`), one passed on from its viewer
 * included, and the parts of a compliance zip that was cut off. Files made to be handed to another app (`share-` and `compliance-` in `cache/viewer`) are not cleared here, as
 * that app may still be reading one: they go once they are an hour old (`StoredFileFetcher.sweepStale`).
 *
 * No save that waits needs one of these files. A change kept to be sent later holds no file, and the one save with files
 * that waits, a submitted site audit, keeps its photos with the audits in progress in the app's own files
 * (`SiteAuditDraftStore`), which is not touched here. The reports, the workbook and the calendar are only read by the share
 * sheet, and a photo leaves the viewers' folder as soon as the camera has given it, except the profile photo, which is cut
 * and sent from there: one still being sent as its person signs out may be lost, and could not be saved without them.
 */
object SignedOutFiles {
    private const val MAP_PICTURES = "map-tiles"

    /**
     * Everything in these goes: the overtime report's folder, the materials catalogue's, the parts of a compliance zip (each zip
     * deletes its own as it ends; one cut off leaves them), the maps' pictures (`OsmTileSource`), then the picked files' folders.
     */
    internal val FOLDERS = listOf(
        "overtime", "catalogue", "compliance-zip", MAP_PICTURES,
        "attachments", "claims", "company-logo-picks", "compliance-picks", "health-safety", "personalAudits", "profile-photo",
        "qualification-certificates", "siteAudits", "subcontractor-documents",
    )

    /** The price work and expense reports among the viewers' files (`ClaimReportPdf`). */
    private val CLAIM_REPORT = Regex("""(price-work|expenses)-.*\.pdf""")

    /**
     * What else goes from the viewers' folder, by how its name begins: documents downloaded to look at, site audit PDFs (`SiteAuditPdfFiles`, `AuditCopyPdf`),
     * variation workbooks, week calendars, then the camera's photos (each form's, and the profile photo made ready to send).
     */
    internal val VIEWER_FILES = listOf(
        "view-", "site-audit-", "variations-", "schedule-",
        "photo-", "claim-photo-", "audit-photo-", "profile-photo-", "profile-upload-",
    )

    /**
     * Clears them each time the account in [uid] goes: signed out (Delete my account and a sign-out by Firebase included),
     * or another account in its place. Never on the "nobody" an app start begins with: the sign-in may only not have been
     * read yet, and a form brought back after Android closed the app still needs the files picked for it. Nor on a switch to
     * another of the person's companies.
     *
     * The maps' postcodes are not in [cache]: their file ([postcodeFile], `PostcodeLookup.savedIn`) goes first of all, then
     * what the app knows of them ([forgetPostcodes], which may wait for a lookup under way, so the reports and picked files
     * go before it), and last the maps' pictures, the many small files.
     */
    suspend fun clearWithTheAccount(uid: Flow<String?>, cache: File, postcodeFile: File, forgetPostcodes: suspend () -> Unit) {
        var before: String? = null
        uid.distinctUntilChanged().collect { now ->
            if (before != null) {
                withContext(Dispatchers.IO) {
                    postcodeFile.delete()
                    clear(cache)
                }
                forgetPostcodes()
                withContext(Dispatchers.IO) { empty(cache, MAP_PICTURES) }
            }
            before = now
        }
    }

    private fun empty(cache: File, folder: String) {
        File(cache, folder).listFiles()?.forEach { it.deleteRecursively() }
    }

    /** All but the maps' pictures. */
    private fun clear(cache: File) {
        (FOLDERS - MAP_PICTURES).forEach { empty(cache, it) }
        File(cache, StoredFileFetcher.VIEWER_FOLDER).listFiles()
            ?.filter { file -> CLAIM_REPORT.matches(file.name) || VIEWER_FILES.any { file.name.startsWith(it) } }
            ?.forEach { it.deleteRecursively() }
    }
}
