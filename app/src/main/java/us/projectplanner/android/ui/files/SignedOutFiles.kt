package us.projectplanner.android.ui.files

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.StoredFileFetcher

/**
 * What a person leaves in the app's temporary folder (`cache/`) that goes when they sign out: the overtime report and the
 * price work and expense reports, which hold pay, the last price list downloaded, and the app's copies of the photos and
 * documents they picked for a form.
 * The other reports and the exported timesheets have a clean-up of their own (`ProjectPlannerApp`).
 *
 * No save is waiting for one of these files. A change kept to be sent later holds no file, and the one save with files that
 * waits, a submitted site audit, keeps its photos with the audits in progress in the app's own files
 * (`SiteAuditDraftStore`), which is not touched here.
 */
object SignedOutFiles {
    /** Everything in these goes: the overtime report's folder, the materials catalogue's, then the picked files' folders. */
    internal val FOLDERS = listOf(
        "overtime", "catalogue",
        "attachments", "claims", "company-logo-picks", "compliance-picks", "health-safety", "personalAudits", "profile-photo",
        "qualification-certificates", "siteAudits", "subcontractor-documents",
    )

    /** The price work and expense reports among the viewers' files (`ClaimReportPdf`). */
    private val CLAIM_REPORT = Regex("""(price-work|expenses)-.*\.pdf""")

    /**
     * Clears them each time the account in [uid] goes: signed out (Delete my account and a sign-out by Firebase included),
     * or another account in its place. Never on the "nobody" an app start begins with: the sign-in may only not have been
     * read yet, and a form brought back after Android closed the app still needs the files picked for it.
     */
    suspend fun clearWithTheAccount(uid: Flow<String?>, cache: File) {
        var before: String? = null
        uid.distinctUntilChanged().collect { now ->
            if (before != null) withContext(Dispatchers.IO) { clear(cache) }
            before = now
        }
    }

    private fun clear(cache: File) {
        FOLDERS.forEach { name -> File(cache, name).listFiles()?.forEach { it.deleteRecursively() } }
        File(cache, StoredFileFetcher.VIEWER_FOLDER).listFiles()?.filter { CLAIM_REPORT.matches(it.name) }?.forEach { it.delete() }
    }
}
