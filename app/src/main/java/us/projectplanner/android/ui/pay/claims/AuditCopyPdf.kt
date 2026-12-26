package us.projectplanner.android.ui.pay.claims

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.personalSiteAuditPdfRows
import us.projectplanner.android.rulebook.siteAuditPdfPhotoSpec
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.site.SiteAuditPdfFiles
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * The frozen PDF copy of a personal site audit attached as claim evidence (iOS `PersonalSiteAuditPDF`): every word is
 * `personalSiteAuditPdfRows(audit, { timeZone })` (title, lines, each item's heading, lines and photo). Photos are read
 * from the owner's private folder; one larger than `SITE_AUDIT_PDF_PHOTO_SPEC` (1.187.0) is drawn again at that size (iOS redraws
 * them as JPEG; Android draws them into the page). A copy over the evidence cap is refused by `uploadAllowed` when it is checked, with the
 * rulebook's words (iOS has its own Swift sentence: known issue #71). Null when it could not be drawn.
 */
class AuditCopyPdf(
    private val engine: RulebookEngine,
    private val fetcher: StoredFileFetcher,
    private val timeZone: String,
    private val folder: () -> File,
) {
    suspend fun make(audit: JsonObject): File? = (makeChecked(audit) as? AuditCopyMade.Made)?.file

    /**
     * [make], telling "the rulebook had no answer" ([AuditCopyMade.RulesUnavailable]) from "it could not be drawn"
     * ([AuditCopyMade.Failed]): the personal audit page's Share PDF (wave 7 slice 1) shows "Couldn't load the rules —
     * try again" for the first.
     */
    suspend fun makeChecked(audit: JsonObject): AuditCopyMade {
        val rows = engine.personalSiteAuditPdfRows(audit, timeZone) ?: return AuditCopyMade.RulesUnavailable
        val spec = engine.siteAuditPdfPhotoSpec() ?: return AuditCopyMade.RulesUnavailable
        return draw(audit, rows, spec.maxLongEdge)?.let(AuditCopyMade::Made) ?: AuditCopyMade.Failed
    }

    private suspend fun draw(audit: JsonObject, rows: JsonObject, maxLongEdge: Int): File? {
        val items = (rows["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val photos = items.map { item ->
            item.text("imagePath")?.takeIf(String::isNotBlank)?.let { path ->
                (fetcher.fetchAuditPhoto(path) as? FetchOutcome.Fetched)?.file
            }
        }
        return try {
            withContext(Dispatchers.IO) {
                val title = rows.text("title").orEmpty()
                val pdf = PdfPages(title)
                pdf.newPage()
                pdf.paragraph(title, 18f, PdfPages.NAVY, bold = true)
                lines(rows).forEach { pdf.paragraph(it, 10f, PdfPages.SLATE) }
                items.forEachIndexed { i, item ->
                    pdf.y += 12f
                    pdf.paragraph(item.text("heading").orEmpty(), 12f, PdfPages.NAVY, bold = true)
                    lines(item).forEach { pdf.paragraph(it, 10f, PdfPages.SLATE) }
                    photos[i]?.let { SiteAuditPdfFiles.decodeForReport(it, maxLongEdge) }?.let { bitmap ->
                        if (pdf.room < 200f) pdf.newPage()
                        pdf.y += 6f
                        pdf.image(bitmap)
                        bitmap.recycle()
                    }
                }
                val file = auditCopyFile(folder(), audit.text("id"))
                try {
                    pdf.write(file)
                } catch (e: Exception) {
                    file.delete()
                    throw e
                }
                file
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            photos.filterNotNull().forEach { it.delete() }
        }
    }

    private fun lines(row: JsonObject): List<String> =
        (row["lines"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }.orEmpty()
}

/** What [AuditCopyPdf.makeChecked] came to. */
sealed interface AuditCopyMade {
    data class Made(val file: File) : AuditCopyMade

    /** `personalSiteAuditPdfRows` or `SITE_AUDIT_PDF_PHOTO_SPEC` had no answer. */
    data object RulesUnavailable : AuditCopyMade

    /** The PDF could not be drawn or written. */
    data object Failed : AuditCopyMade
}

/**
 * A new, unique file in [dir] for one audit copy (`site-audit-{id}-{random}.pdf`). Each pick gets its own file, so the
 * same audit picked twice, or in two open forms, never shares one: removing one piece deletes only its own copy.
 */
internal fun auditCopyFile(dir: File, auditId: String?): File {
    dir.mkdirs()
    val id = auditId.orEmpty().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "copy" }
    return File.createTempFile("site-audit-$id-", ".pdf", dir)
}

/**
 * One personal site audit photo (its stored `imagePath`), read from the owner's private folder into the viewer folder:
 * the one fetch the shared PDF ([AuditCopyPdf]) and the audit's page (`PersonalAuditPhotos`) both use, with
 * [StoredFileFetcher]'s rules, time limits and folder (iOS `payeClaimStoredFileData(path:)` for both). The caller deletes
 * the file once it is drawn.
 */
suspend fun StoredFileFetcher.fetchAuditPhoto(path: String): FetchOutcome = fetch(path, FetchMode.Document)
