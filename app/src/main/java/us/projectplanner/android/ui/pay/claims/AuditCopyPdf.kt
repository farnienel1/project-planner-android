package us.projectplanner.android.ui.pay.claims

import android.graphics.Bitmap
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
import us.projectplanner.android.rulebook.textConstant
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import us.projectplanner.android.ui.site.SiteAuditPdfFiles

/**
 * The frozen PDF copy of a personal site audit attached as claim evidence (iOS `PersonalSiteAuditPDF`): every word is
 * `personalSiteAuditPdfRows(audit, { timeZone })` (title, lines, each item's heading, lines and photo). Photos are read
 * from the owner's private folder; one larger than `SITE_AUDIT_PDF_PHOTO_SPEC` (1.187.0) is drawn again at that size (iOS redraws
 * them as JPEG; Android draws them into the page). One that cannot be fetched or drawn has `PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE` in its
 * place, as iOS and web print. A copy over the evidence cap is refused by `uploadAllowed` when it is checked, with the
 * rulebook's words (iOS has its own Swift sentence: known issue #71). Null when it could not be drawn.
 */
class AuditCopyPdf(
    private val engine: RulebookEngine,
    private val fetcher: StoredFileFetcher,
    private val timeZone: String,
    private val folder: () -> File,
    /** The copy's own new file in [folder]: a claim's by default, [personalAuditPdfFile] for one that is shared. */
    private val copyFile: (dir: File, audit: JsonObject) -> File = { dir, audit -> auditCopyFile(dir, audit.text("id")) },
    private val sheet: (footer: String, maxLongEdge: Int) -> AuditCopySheet = ::PdfAuditCopySheet,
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
        val unreadable = engine.textConstant("PAYE_CLAIM_EVIDENCE_UNREADABLE_NOTE") ?: return AuditCopyMade.RulesUnavailable
        val photos = HashMap<String, File>()
        try {
            for (item in items(rows)) {
                val path = photoPath(item)?.takeIf { it !in photos } ?: continue
                when (val got = fetcher.fetchAuditPhoto(path)) {
                    is FetchOutcome.Fetched -> photos[path] = got.file
                    FetchOutcome.RulesUnavailable -> return AuditCopyMade.RulesUnavailable
                    is FetchOutcome.HttpStatus, FetchOutcome.Unreachable, FetchOutcome.CannotOpen -> Unit
                }
            }
            return withContext(Dispatchers.IO) { write(audit, rows, spec.maxLongEdge, photos, unreadable) }?.let(AuditCopyMade::Made) ?: AuditCopyMade.Failed
        } finally {
            photos.values.forEach { it.delete() }
        }
    }

    private fun write(audit: JsonObject, rows: JsonObject, maxLongEdge: Int, photos: Map<String, File>, unreadable: String): File? {
        var file: File? = null
        return try {
            val page = sheet(rows.text("title").orEmpty(), maxLongEdge)
            draw(page, rows, photos, unreadable)
            copyFile(folder(), audit).also { file = it; page.write(it) }
        } catch (e: CancellationException) {
            file?.delete()
            throw e
        } catch (e: Exception) {
            file?.delete()
            null
        } catch (e: OutOfMemoryError) {
            file?.delete()
            null
        }
    }

    private fun draw(page: AuditCopySheet, rows: JsonObject, photos: Map<String, File>, unreadable: String) {
        page.title(rows.text("title").orEmpty())
        lines(rows).forEach(page::line)
        for (item in items(rows)) {
            page.heading(item.text("heading").orEmpty())
            lines(item).forEach(page::line)
            val path = photoPath(item) ?: continue
            val drawn = photos[path]?.let { photo ->
                try {
                    page.photo(photo)
                } catch (e: OutOfMemoryError) {
                    false
                }
            }
            if (drawn != true) page.note(unreadable)
        }
    }

    private fun items(rows: JsonObject): List<JsonObject> = (rows["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun photoPath(item: JsonObject): String? = item.text("imagePath")?.takeIf(String::isNotBlank)

    private fun lines(row: JsonObject): List<String> =
        (row["lines"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }.orEmpty()
}

/** Where the copy is drawn, top to bottom: [PdfAuditCopySheet] in the app; tests record the calls. */
interface AuditCopySheet {
    fun title(value: String)
    fun line(value: String)
    fun heading(value: String)

    /** False when the photo cannot be drawn. */
    fun photo(file: File): Boolean

    /** Said in the place of a photo that could not be read. */
    fun note(value: String)
    fun write(file: File)
}

/** The copy's A4 pages ([PdfPages]), [footer] at the foot of each; no photo longer than [maxLongEdge] pixels. */
private class PdfAuditCopySheet(footer: String, private val maxLongEdge: Int) : AuditCopySheet {
    private val pdf = PdfPages(footer).apply { newPage() }

    override fun title(value: String) {
        pdf.paragraph(value, 18f, PdfPages.NAVY, bold = true)
    }

    override fun line(value: String) {
        pdf.paragraph(value, 10f, PdfPages.SLATE)
    }

    override fun heading(value: String) {
        pdf.y += 12f
        pdf.paragraph(value, 12f, PdfPages.NAVY, bold = true)
    }

    override fun photo(file: File): Boolean {
        val bitmap = SiteAuditPdfFiles.decodeForReport(file, maxLongEdge, Bitmap.Config.RGB_565) ?: return false
        try {
            if (pdf.room < 200f) pdf.newPage()
            pdf.y += 6f
            pdf.image(bitmap)
        } finally {
            bitmap.recycle()
        }
        return true
    }

    /** iOS and web: size 9, the colour of the other evidence notes. */
    override fun note(value: String) {
        pdf.paragraph(value, 9f, PdfPages.WARN)
    }

    override fun write(file: File) = pdf.write(file)
}

/** What [AuditCopyPdf.makeChecked] came to. */
sealed interface AuditCopyMade {
    data class Made(val file: File) : AuditCopyMade

    /** `personalSiteAuditPdfRows`, `SITE_AUDIT_PDF_PHOTO_SPEC`, the note or a photo's address had no answer. */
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
    return File.createTempFile("site-audit-${fileNamePart(auditId, "copy")}-", ".pdf", dir)
}

/**
 * A new file in [dir] for a personal site audit's shared PDF, named as the iPhone (`PersonalSiteAuditDetailView.share`) and
 * the website (`PersonalSiteAudits`) name it: `personal-site-audit-{date}.pdf`, "audit" for one with no date. Each is in a
 * folder of its own, which goes when its person signs out (`SignedOutFiles`) or after an hour.
 */
internal fun personalAuditPdfFile(dir: File, audit: JsonObject): File {
    val own = File(dir, "site-audit-${UUID.randomUUID()}").apply { mkdirs() }
    return File(own, "personal-site-audit-${fileNamePart(audit.text("date"), "audit")}.pdf")
}

/** [value]'s letters, digits, "-" and "_"; [without] when it has none. */
private fun fileNamePart(value: String?, without: String): String =
    value.orEmpty().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { without }

/**
 * One personal site audit photo (its stored `imagePath`), read from the owner's private folder into the viewer folder:
 * the one fetch the shared PDF ([AuditCopyPdf]) and the audit's page (`PersonalAuditPhotos`) both use, with
 * [StoredFileFetcher]'s rules, time limits and folder (iOS `payeClaimStoredFileData(path:)` for both). The caller deletes
 * the file once it is drawn.
 */
suspend fun StoredFileFetcher.fetchAuditPhoto(path: String): FetchOutcome = fetch(path, FetchMode.Document)
