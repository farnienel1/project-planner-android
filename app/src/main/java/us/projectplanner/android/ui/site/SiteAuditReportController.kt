package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DrawingLayout
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.siteAuditReportInput
import us.projectplanner.android.rulebook.siteAuditReportLayout
import us.projectplanner.android.rulebook.siteAuditReportTextWidths
import us.projectplanner.android.rulebook.text
import java.io.File

/** A picture loaded for the report: the file on the phone and its size as shown (EXIF turn applied). */
data class ReportPicture(val file: File, val width: Int, val height: Int, val drawable: Boolean)

/** What loading one picture gave. */
sealed interface PictureLoad {
    /** The picture, or a file the phone cannot decode with the size its header gives ([ReportPicture.drawable] false). */
    data class Loaded(val picture: ReportPicture) : PictureLoad

    /** Not loaded (no link the rulebook accepts, no connection, a refusal, not a picture): the rulebook's grey box. */
    data object Missing : PictureLoad

    /** The rulebook had no answer while reading it: "Couldn't load the rules — try again". */
    data object RulesUnavailable : PictureLoad
}

/** Loads the logo and the photos the report draws ([SiteAuditReportImages] in the app; fakes in tests). */
fun interface ReportPictureLoader {
    suspend fun load(url: String): PictureLoad
}

/** Writes the drawn PDF ([LayoutOpPdf] in the app). Null when it could not be written. */
fun interface ReportPdfWriter {
    suspend fun write(layout: DrawingLayout, textWidths: List<Double>, pictures: Map<String, File>): File?
}

/** What the report button shows. */
sealed interface SiteAuditReportNotice {
    /** "Couldn't load the rules — try again" with Try again. */
    data class RulesUnavailable(val retry: () -> Unit) : SiteAuditReportNotice

    /** The PDF could not be written: Android's generic "could not be opened" line. */
    data object Failed : SiteAuditReportNotice
}

data class SiteAuditReportUi(
    /** "Preparing…" while the pictures load and the PDF is drawn (iOS `isPreparingSharePDF`). */
    val preparing: Boolean = false,
    /** The PDF to hand to the share sheet once. */
    val share: File? = null,
    val notice: SiteAuditReportNotice? = null,
)

/**
 * The site audit report PDF of a saved audit (parity A53), the twin of iOS `SiteAuditDetailView.buildPDFPreview` +
 * `SiteAuditPDFBuilder.makePDF`: the logo and every photo load at the same time (the logo at most 15 s, each photo
 * 20 s), then `siteAuditReportInput` → `siteAuditReportLayout` → the ops are drawn ([LayoutOpRenderer]) → share. Nothing
 * is stored.
 *
 * [audit] is the audit as `parseSiteAuditDocument` read it; [job] the job as `siteAuditReportInput` reads it
 * (`clientName`, address lines). A photo that did not load is passed as nothing; the rulebook then gives it
 * `SITE_AUDIT_REPORT_MISSING_PHOTO` and the renderer draws the grey box. Dates are the rulebook's, in [timeZone] (the
 * organisation's `organizationTimeZone`). iOS also warns before sharing a PDF with grey boxes, in Swift words (P130 (f)):
 * not on Android until the rulebook has them (known issue #77).
 */
class SiteAuditReportController(
    private val engine: RulebookEngine,
    private val scope: CoroutineScope,
    private val pictures: ReportPictureLoader,
    private val writer: ReportPdfWriter,
    private val timeZone: String,
    private val organizationName: String?,
    /** `companyLogoURL` of the organisation as `parseCompanyDetails` reads it; null for no answer, `.value` null for none. */
    private val logoUrl: suspend () -> Answered<String>?,
) {
    private val _ui = MutableStateFlow(SiteAuditReportUi())
    val ui: StateFlow<SiteAuditReportUi> = _ui

    fun share(audit: JsonObject, job: JsonObject?) {
        if (_ui.value.preparing) return
        _ui.update { it.copy(preparing = true, share = null, notice = null) }
        scope.launch {
            val outcome = build(audit, job)
            _ui.update {
                when (outcome) {
                    is Built.Ready -> it.copy(preparing = false, share = outcome.file)
                    Built.RulesUnavailable -> it.copy(preparing = false, notice = SiteAuditReportNotice.RulesUnavailable { share(audit, job) })
                    Built.Failed -> it.copy(preparing = false, notice = SiteAuditReportNotice.Failed)
                }
            }
        }
    }

    /** The share sheet has the file. */
    fun shared() = _ui.update { it.copy(share = null) }

    fun dismissNotice() = _ui.update { it.copy(notice = null) }

    private sealed interface Built {
        data class Ready(val file: File) : Built
        data object RulesUnavailable : Built
        data object Failed : Built
    }

    private suspend fun build(audit: JsonObject, job: JsonObject?): Built {
        val items = (audit["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val loaded: Map<String, PictureLoad>
        val logo: PictureLoad
        coroutineScope {
            val logoLoad = async {
                val url = logoUrl() ?: return@async PictureLoad.RulesUnavailable
                url.value?.takeIf(String::isNotBlank)?.let { load(it, LOGO_TIMEOUT_MS) } ?: PictureLoad.Missing
            }
            val photoLoads = items.mapNotNull { item ->
                val id = item.text("id")?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                val url = item.text("imageURL")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                async { id to load(url, PHOTO_TIMEOUT_MS) }
            }
            loaded = photoLoads.awaitAll().toMap()
            logo = logoLoad.await()
        }
        val all = loaded.values + logo
        try {
            if (all.any { it == PictureLoad.RulesUnavailable }) return Built.RulesUnavailable
            val photos = loaded.mapNotNull { (id, load) -> (load as? PictureLoad.Loaded)?.picture?.let { id to it } }.toMap()
            // A logo the phone cannot decode (a PDF logo included) is no logo: the rulebook draws the initials badge (§29).
            val logoPicture = (logo as? PictureLoad.Loaded)?.picture?.takeIf { it.drawable }
            val request = JsonObject(
                mapOf(
                    "timeZone" to JsonPrimitive(timeZone),
                    "organizationName" to (organizationName?.let(::JsonPrimitive) ?: JsonNull),
                    "job" to (job ?: JsonNull),
                    "photos" to JsonObject(photos.mapValues { (_, p) -> size(p) }),
                    "logo" to (logoPicture?.let(::size) ?: JsonNull),
                    "audit" to audit,
                ),
            )
            val input = engine.siteAuditReportInput(request) ?: return Built.RulesUnavailable
            val layout = engine.siteAuditReportLayout(input) ?: return Built.RulesUnavailable
            val widths = engine.siteAuditReportTextWidths(layout) ?: return Built.RulesUnavailable
            val drawable = buildMap {
                photos.forEach { (id, p) -> if (p.drawable) put(id, p.file) }
                logoPicture?.let { put(LOGO_REF, it.file) }
            }
            val file = writer.write(layout, widths, drawable) ?: return Built.Failed
            return Built.Ready(file)
        } finally {
            all.forEach { (it as? PictureLoad.Loaded)?.picture?.file?.delete() }
        }
    }

    private suspend fun load(url: String, timeoutMs: Long): PictureLoad =
        withTimeoutOrNull(timeoutMs) { pictures.load(url) } ?: PictureLoad.Missing

    private fun size(picture: ReportPicture): JsonElement =
        JsonObject(mapOf("width" to JsonPrimitive(picture.width), "height" to JsonPrimitive(picture.height)))

    companion object {
        /** iOS `CompanyLogoLoader` (15 s) and `SiteAuditPDFBuilder.loadStoredPhoto` (20 s). */
        const val LOGO_TIMEOUT_MS = 15_000L
        const val PHOTO_TIMEOUT_MS = 20_000L

        /** The layout's image ref for the company logo (`siteAuditReportLayout`: `ref: "logo"`). */
        const val LOGO_REF = "logo"
    }
}
