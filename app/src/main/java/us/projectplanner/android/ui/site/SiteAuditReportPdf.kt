package us.projectplanner.android.ui.site

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.DrawingLayout
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.imageDimensionsFromHeader
import us.projectplanner.android.rulebook.uploadDimensionHeadBytes
import us.projectplanner.android.ui.pay.claims.PdfPages
import us.projectplanner.android.ui.pdf.LayoutOpPdf
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Loads the site audit report's logo and photos through [StoredFileFetcher] (iOS `SiteAuditPDFBuilder.loadStoredPhoto` and
 * `CompanyLogoLoader`): only a link the rulebook's `safeExternalUrl` accepts, only a 2xx answer. Each picture's size is
 * read as shown (EXIF turn applied). A file the phone cannot decode keeps the size its header gives
 * (`imageDimensionsFromHeader`, as web) and is drawn as the grey box.
 */
class SiteAuditReportImages(private val engine: RulebookEngine, private val fetcher: StoredFileFetcher) : ReportPictureLoader {
    override suspend fun load(url: String): PictureLoad = when (val got = fetcher.fetch(url, FetchMode.Attachment)) {
        is FetchOutcome.Fetched -> measure(got.file)
        FetchOutcome.RulesUnavailable -> PictureLoad.RulesUnavailable
        else -> PictureLoad.Missing
    }

    private suspend fun measure(file: File): PictureLoad {
        val shown = withContext(Dispatchers.IO) { shownSize(file) }
        if (shown != null) return PictureLoad.Loaded(ReportPicture(file, shown.first, shown.second, drawable = true))
        val headBytes = engine.uploadDimensionHeadBytes() ?: return gone(file, PictureLoad.RulesUnavailable)
        val head = withContext(Dispatchers.IO) { runCatching { file.inputStream().use { input -> ByteArray(headBytes).let { it.copyOf(input.read(it).coerceAtLeast(0)) } } }.getOrNull() }
            ?: return gone(file, PictureLoad.Missing)
        val header = engine.imageDimensionsFromHeader(head) ?: return gone(file, PictureLoad.RulesUnavailable)
        val (w, h) = header.value ?: return gone(file, PictureLoad.Missing)
        return PictureLoad.Loaded(ReportPicture(file, w, h, drawable = false))
    }

    private fun gone(file: File, load: PictureLoad): PictureLoad {
        file.delete()
        return load
    }

    /** The decoded width and height, turned by the EXIF orientation as the picture is shown. Null when it cannot be decoded. */
    private fun shownSize(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val degrees = runCatching { ExifInterface(file.path).rotationDegrees }.getOrDefault(0)
        return if (degrees == 90 || degrees == 270) bounds.outHeight to bounds.outWidth else bounds.outWidth to bounds.outHeight
    }
}

/**
 * Writes the report into its own folder in the viewer's temporary folder (`cache/viewer/site-audit-{random}/{fileName}`,
 * shared through `ViewerFileProvider` and swept after an hour): the file keeps the rulebook's name for the share sheet, and
 * a later build never overwrites one a share sheet is still reading (iOS `SiteAuditPDFBuilder.buildsFolder`).
 */
class SiteAuditPdfFiles(private val folder: () -> File) : ReportPdfWriter {
    override suspend fun write(layout: DrawingLayout, textWidths: List<Double>, pictures: Map<String, File>): File? = withContext(Dispatchers.IO) {
        val dir = File(folder(), "site-audit-${UUID.randomUUID()}")
        val file = File(dir, layout.fileName?.takeIf { it.isNotBlank() && !it.contains('/') } ?: FALLBACK_NAME)
        try {
            dir.mkdirs()
            LayoutOpPdf(pictures) { PdfPages.decode(it) }.write(layout, textWidths, file)
            file
        } catch (e: CancellationException) {
            dir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            dir.deleteRecursively()
            null
        } catch (e: OutOfMemoryError) {
            dir.deleteRecursively()
            null
        }
    }

    private companion object {
        /** iOS `SiteAuditPDFBuilder.makePDF`'s name when the layout gives none. */
        const val FALLBACK_NAME = "SiteAudit.pdf"
    }
}
