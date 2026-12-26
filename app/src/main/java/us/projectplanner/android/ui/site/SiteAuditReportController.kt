package us.projectplanner.android.ui.site

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DrawingLayout
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditPhotoAnswer
import us.projectplanner.android.rulebook.siteAuditPdfPhotoSpec
import us.projectplanner.android.rulebook.siteAuditPdfPhotosNotice
import us.projectplanner.android.rulebook.siteAuditPhotoAnswers
import us.projectplanner.android.rulebook.siteAuditReportColors
import us.projectplanner.android.rulebook.siteAuditReportInput
import us.projectplanner.android.rulebook.siteAuditReportLayout
import us.projectplanner.android.rulebook.siteAuditReportTextWidths
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.pdf.LayoutOpRenderer
import java.io.File

/** A picture loaded for the report: the file on the phone and its size as shown (EXIF turn applied). */
data class ReportPicture(val file: File, val width: Int, val height: Int, val drawable: Boolean)

/** What loading one picture gave. */
sealed interface PictureLoad {
    /** The picture, or a file the phone cannot decode with the size its header gives ([ReportPicture.drawable] false). */
    data class Loaded(val picture: ReportPicture) : PictureLoad

    /**
     * Not loaded (no link the rulebook accepts, no connection, a refusal, not a picture): the rulebook's grey box. [status]: the
     * HTTP answer to its download (200 for a file that came and is no picture); null when none came.
     */
    data class Missing(val status: Int? = null) : PictureLoad

    /** The rulebook had no answer while reading it: "Couldn't load the rules — try again". */
    data object RulesUnavailable : PictureLoad
}

/** Loads the logo and the photos the report draws ([SiteAuditReportImages] in the app; fakes in tests). */
fun interface ReportPictureLoader {
    suspend fun load(url: String): PictureLoad
}

/**
 * Writes the drawn PDF ([LayoutOpPdf] in the app). [missingPictureFill] is the `#RRGGBB` of the box of a picture that
 * could not be drawn; a photo longer than [maxLongEdge] pixels is drawn again at that size. Null when it could not be written.
 */
fun interface ReportPdfWriter {
    suspend fun write(layout: DrawingLayout, textWidths: List<Double>, pictures: Map<String, File>, missingPictureFill: String, maxLongEdge: Int): WrittenReport?
}

/** The PDF as written; [greyBoxes]: the refs of the pictures that could not be drawn into it. */
data class WrittenReport(val file: File, val greyBoxes: Set<String> = emptySet())

/** What the report button shows. */
sealed interface SiteAuditReportNotice {
    /** "Couldn't load the rules — try again" with Try again. */
    data class RulesUnavailable(val retry: () -> Unit) : SiteAuditReportNotice

    /** The PDF could not be made: "The PDF could not be made. Try again.", as for a toolbox talk's (iOS says nothing here). */
    data object Failed : SiteAuditReportNotice
}

data class SiteAuditReportUi(
    /** "Preparing…" while the pictures load and the PDF is drawn (iOS `isPreparingSharePDF`). */
    val preparing: Boolean = false,
    /** The PDF to hand to the share sheet once. */
    val share: File? = null,
    val notice: SiteAuditReportNotice? = null,
    /** The PDF [SiteAuditReportController.make] made, for its card and its "Share PDF". */
    val made: File? = null,
    /** How many items the audit [made] was made of has: the page's own may have changed since. */
    val madeItems: Int? = null,
    /** "Some photos are missing": the rulebook's words on the PDF just made, which waits for "Share anyway" or "Cancel". */
    val missingPhotos: String? = null,
)

/** What a report is made of ([SiteAuditReportController.make]). */
sealed interface SiteAuditReportAsk {
    /** [audit] as `parseSiteAuditDocument` read it, [job] as `siteAuditReportInput` reads it. */
    data class Ready(val audit: JsonObject, val job: JsonObject?) : SiteAuditReportAsk
    data object RulesUnavailable : SiteAuditReportAsk

    /** The audit's words or photos could not be had. */
    data object Failed : SiteAuditReportAsk
}

/**
 * The site audit report PDF of a saved audit (parity A53), the twin of iOS `SiteAuditDetailView.buildPDFPreview` +
 * `SiteAuditPDFBuilder.makePDF`: the logo and the photos load at the same time, then `siteAuditReportInput` →
 * `siteAuditReportLayout` → the ops are drawn ([LayoutOpRenderer]) → share. Nothing is stored. It is made as the audit
 * opens ([prepare]), so a share need not wait for it.
 *
 * Time limits: at most [MAX_PARALLEL_PHOTOS] photos download at once (iOS starts them all); each photo's 20 s
 * ([PHOTO_TIMEOUT_MS], iOS `loadStoredPhoto`) starts when its download starts, not while it waits its turn. The logo
 * waits at most 15 s for the organisation document ([logoUrl]) and then at most 15 s for its download
 * ([LOGO_TIMEOUT_MS], iOS `CompanyLogoLoader`), so up to 30 s in all. A picture past its limit is missing (the grey box,
 * or the initials badge for the logo).
 *
 * [audit] is the audit as `parseSiteAuditDocument` read it; [job] the job as `siteAuditReportInput` reads it
 * (`clientName`, address lines). A photo that did not load is passed as nothing; the rulebook then gives it
 * `SITE_AUDIT_REPORT_MISSING_PHOTO` and the renderer draws the grey box. Dates are the rulebook's, in [timeZone] (the
 * organisation's `organizationTimeZone`). A PDF with grey boxes is shared only after "Share anyway"
 * (`siteAuditPdfPhotosNotice`, iOS `shareAuditPDF`), whose words tell photos that are gone (`siteAuditPhotoAnswer`) from
 * photos that may load next time. No photo in it is longer than `SITE_AUDIT_PDF_PHOTO_SPEC` says.
 */
@OptIn(ExperimentalCoroutinesApi::class)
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

    /** What is said of the grey boxes in [SiteAuditReportUi.made]; null when every photo is in it. */
    private var madeMissing: String? = null

    fun share(audit: JsonObject, job: JsonObject?) = start(sharing = true) { SiteAuditReportAsk.Ready(audit, job) }

    /** A PDF made ahead of its share ([prepare]), or being made, and what it is of. */
    private class Ahead(val audit: JsonObject, val job: JsonObject?, val work: Deferred<Built>)

    private var ahead: Ahead? = null

    /**
     * iOS `buildPDFPreviewOnce` as the audit opens: its PDF is made in the background, so [share] has it ready or waits for
     * the one being made. The audit changed since ([audit] or [job] is another): that one is let go and a new one is made.
     * Nothing is said of one that could not be made: [share] makes it again and says so.
     */
    fun prepare(audit: JsonObject, job: JsonObject?) {
        val before = ahead
        if (before != null && before.audit == audit && before.job == job) return
        before?.let(::letGo)
        ahead = Ahead(audit, job, scope.async { build(audit, job) })
    }

    /** Stops [before], and deletes its file unless it is the one the share sheet has been given. */
    private fun letGo(before: Ahead) {
        if (before.work.isCompleted) {
            ((if (before.work.isCancelled) null else before.work.getCompleted()) as? Built.Ready)?.file?.takeIf { it != _ui.value.made }?.delete()
        } else before.work.cancel()
    }

    /** The PDF made ahead of this very audit, once it is made; null when there is none, or one to be made again: photos are missing, or its file has been swept. */
    private suspend fun madeAhead(audit: JsonObject, job: JsonObject?): Built.Ready? {
        val mine = ahead?.takeIf { it.audit == audit && it.job == job } ?: return null
        mine.work.join()
        val made = if (mine.work.isCancelled) null else mine.work.getCompleted() as? Built.Ready
        if (made != null && made.missingPhotos == null && made.file.exists()) return made
        if (ahead === mine) ahead = null
        return null
    }

    /** Makes the PDF without sharing it (iOS: the PDF of an audit just submitted): [SiteAuditReportUi.made]. */
    fun make(ask: suspend () -> SiteAuditReportAsk) = start(sharing = false, ask = ask)

    /**
     * Shares the PDF [make] made; makes it again when its file has been swept, or when photos are missing: they may load
     * now, as iOS. When it cannot be made again (the audit has been saved and is off this phone), the one with grey boxes
     * is asked about instead, while its file is there.
     */
    fun shareMade(ask: suspend () -> SiteAuditReportAsk) {
        val file = _ui.value.made
        if (file != null && madeMissing == null && file.exists()) _ui.update { it.copy(share = file) } else start(sharing = true, orMade = true, ask = ask)
    }

    /** [orMade]: a PDF that cannot be made again leaves the one already made to be asked about. */
    private fun start(sharing: Boolean, orMade: Boolean = false, ask: suspend () -> SiteAuditReportAsk) {
        if (_ui.value.preparing) return
        _ui.update { it.copy(preparing = true, share = null, notice = null, missingPhotos = null) }
        scope.launch {
            val outcome = when (val asked = ask()) {
                is SiteAuditReportAsk.Ready -> madeAhead(asked.audit, asked.job) ?: build(asked.audit, asked.job)
                SiteAuditReportAsk.RulesUnavailable -> Built.RulesUnavailable
                SiteAuditReportAsk.Failed -> Built.Failed
            }
            if (outcome is Built.Ready) madeMissing = outcome.missingPhotos
            val stillMade = madeMissing.takeIf { orMade && _ui.value.made?.exists() == true }
            _ui.update {
                when (outcome) {
                    is Built.Ready -> it.copy(
                        preparing = false, made = outcome.file, madeItems = outcome.items, share = outcome.file.takeIf { sharing && outcome.missingPhotos == null },
                        missingPhotos = outcome.missingPhotos.takeIf { sharing },
                    )
                    Built.RulesUnavailable -> it.copy(preparing = false, notice = SiteAuditReportNotice.RulesUnavailable { start(sharing, orMade, ask) })
                    Built.Failed -> if (stillMade != null) it.copy(preparing = false, missingPhotos = stillMade) else it.copy(preparing = false, notice = SiteAuditReportNotice.Failed)
                }
            }
        }
    }

    /** "Share anyway": the PDF with its grey boxes. */
    fun shareAnyway() = _ui.update { if (it.missingPhotos == null) it else it.copy(share = it.made, missingPhotos = null) }

    /** "Cancel": nothing is shared. */
    fun cancelShare() = _ui.update { it.copy(missingPhotos = null) }

    /** The share sheet has the file. */
    fun shared() = _ui.update { it.copy(share = null) }

    private sealed interface Built {
        /** [missingPhotos]: what to say of its grey boxes; null when every photo is in it. */
        data class Ready(val file: File, val items: Int, val missingPhotos: String?) : Built
        data object RulesUnavailable : Built
        data object Failed : Built
    }

    private suspend fun build(audit: JsonObject, job: JsonObject?): Built {
        val items = (audit["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        // A list, not a map: two items with the same id both keep their load, so both files are removed below.
        val loaded: List<Pair<String, PictureLoad>>
        val logo: PictureLoad
        coroutineScope {
            val logoLoad = async {
                val url = logoUrl() ?: return@async PictureLoad.RulesUnavailable
                url.value?.takeIf(String::isNotBlank)?.let { load(it, LOGO_TIMEOUT_MS) } ?: PictureLoad.Missing()
            }
            val turns = Semaphore(MAX_PARALLEL_PHOTOS)
            val photoLoads = items.mapNotNull { item ->
                val id = item.text("id")?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                val url = item.text("imageURL")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                // The 20 s starts once this photo's turn comes.
                async { turns.withPermit { id to load(url, PHOTO_TIMEOUT_MS) } }
            }
            loaded = photoLoads.awaitAll()
            logo = logoLoad.await()
        }
        val all = loaded.map { it.second } + logo
        try {
            if (all.any { it == PictureLoad.RulesUnavailable }) return Built.RulesUnavailable
            // The first loaded picture of an id is the one drawn (the layout draws one picture per ref).
            val photos = LinkedHashMap<String, ReportPicture>()
            loaded.forEach { (id, load) -> (load as? PictureLoad.Loaded)?.picture?.let { photos.putIfAbsent(id, it) } }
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
                    // Android finds a font for every letter, so none is replaced (rulebook 1.193.0).
                    "drawsAllLetters" to JsonPrimitive(true),
                ),
            )
            val input = engine.siteAuditReportInput(request) ?: return Built.RulesUnavailable
            val layout = engine.siteAuditReportLayout(input) ?: return Built.RulesUnavailable
            val widths = engine.siteAuditReportTextWidths(layout) ?: return Built.RulesUnavailable
            // `SITE_AUDIT_REPORT_COLORS.border` (#EEF0F3): the fill iOS and web give a picture that did not load.
            val missingFill = engine.siteAuditReportColors()?.get("border")?.takeIf { LayoutOpRenderer.color(it) != null }
                ?: return Built.RulesUnavailable
            val drawable = buildMap {
                photos.forEach { (id, p) -> if (p.drawable) put(id, p.file) }
                logoPicture?.let { put(LOGO_REF, it.file) }
            }
            val spec = engine.siteAuditPdfPhotoSpec() ?: return Built.RulesUnavailable
            val written = writer.write(layout, widths, drawable, missingFill, spec.maxLongEdge) ?: return Built.Failed
            // Every photo that is a grey box in the PDF, as iOS and web count them: counted once it is drawn, as a photo that loaded can still not be.
            val withPhoto = items.filter { !it.text("imageURL").isNullOrBlank() }
            val grey = withPhoto.map { it.text("id").orEmpty() }.filter { photos[it]?.drawable != true || it in written.greyBoxes }
            val statuses = loaded.mapNotNull { (id, load) -> (load as? PictureLoad.Missing)?.let { id to it.status } }.toMap()
            // What each one's download came to: a file that came and cannot be shown answers 200 and is no picture.
            val answers = engine.siteAuditPhotoAnswers(grey.map { id -> if (photos[id] != null || statuses[id] == OK) OK to false else statuses[id] to null })
            val missing = answers?.let { engine.siteAuditPdfPhotosNotice(withPhoto.size, grey.size, it.count { answer -> answer == SiteAuditPhotoAnswer.NEVER }) }
            if (missing == null) {
                written.file.delete()
                return Built.RulesUnavailable
            }
            return Built.Ready(written.file, items.size, missing.value)
        } finally {
            all.forEach { (it as? PictureLoad.Loaded)?.picture?.file?.delete() }
        }
    }

    private suspend fun load(url: String, timeoutMs: Long): PictureLoad =
        withTimeoutOrNull(timeoutMs) { pictures.load(url) } ?: PictureLoad.Missing()

    private fun size(picture: ReportPicture): JsonElement =
        JsonObject(mapOf("width" to JsonPrimitive(picture.width), "height" to JsonPrimitive(picture.height)))

    companion object {
        /** iOS `CompanyLogoLoader` (15 s) and `SiteAuditPDFBuilder.loadStoredPhoto` (20 s). */
        const val LOGO_TIMEOUT_MS = 15_000L
        const val PHOTO_TIMEOUT_MS = 20_000L

        /** The HTTP status of a file that came. */
        const val OK = 200

        /** How many photos download at once (Android's own choice; iOS starts every one together). */
        const val MAX_PARALLEL_PHOTOS = 6

        /** The layout's image ref for the company logo (`siteAuditReportLayout`: `ref: "logo"`). */
        const val LOGO_REF = "logo"
    }
}
