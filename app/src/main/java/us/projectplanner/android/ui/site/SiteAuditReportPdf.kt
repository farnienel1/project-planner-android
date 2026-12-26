package us.projectplanner.android.ui.site

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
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
import us.projectplanner.android.ui.pdf.LayoutOpPdf
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Loads the site audit report's logo and photos through [StoredFileFetcher] (iOS `SiteAuditPDFBuilder.loadStoredPhoto` and
 * `CompanyLogoLoader`): only a link the rulebook's `safeExternalUrl` accepts, only a 2xx answer. Each picture's size is
 * read as shown (EXIF turn applied). A file the phone cannot decode keeps the size its header gives
 * (`imageDimensionsFromHeader`, as web; iOS gives it the 4 : 3 box) and is drawn as the grey box.
 */
class SiteAuditReportImages(private val engine: RulebookEngine, private val fetcher: StoredFileFetcher) : ReportPictureLoader {
    override suspend fun load(url: String): PictureLoad = when (val got = fetcher.fetch(url, FetchMode.Attachment)) {
        is FetchOutcome.Fetched -> try {
            measure(got.file)
        } catch (e: CancellationException) {
            // The time limit fired after the download was written: nothing is left behind.
            got.file.delete()
            throw e
        }
        FetchOutcome.RulesUnavailable -> PictureLoad.RulesUnavailable
        is FetchOutcome.HttpStatus -> PictureLoad.Missing(got.code)
        FetchOutcome.Unreachable, FetchOutcome.CannotOpen -> PictureLoad.Missing()
    }

    /** As [load], for a picture that is already a file of the report's own on this phone (a photo not uploaded yet). */
    suspend fun load(file: File): PictureLoad = try {
        if (file.exists()) measure(file) else PictureLoad.Missing()
    } catch (e: CancellationException) {
        file.delete()
        throw e
    }

    private suspend fun measure(file: File): PictureLoad {
        val shown = withContext(Dispatchers.IO) { shownSize(file) }
        if (shown != null) return PictureLoad.Loaded(ReportPicture(file, shown.first, shown.second, drawable = true))
        val headBytes = engine.uploadDimensionHeadBytes() ?: return gone(file, PictureLoad.RulesUnavailable)
        val head = withContext(Dispatchers.IO) { runCatching { file.inputStream().use { input -> ByteArray(headBytes).let { it.copyOf(input.read(it).coerceAtLeast(0)) } } }.getOrNull() }
            ?: return gone(file, PictureLoad.Missing(SiteAuditReportController.OK))
        val header = engine.imageDimensionsFromHeader(head) ?: return gone(file, PictureLoad.RulesUnavailable)
        val (w, h) = header.value ?: return gone(file, PictureLoad.Missing(SiteAuditReportController.OK))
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
 * a later build never overwrites one a share sheet is still reading (iOS `SiteAuditPDFBuilder.buildsFolder`). A name the
 * file system cannot take (over 255 bytes, or a write that fails with it) falls back to `SiteAudit.pdf`, iOS's name when
 * the layout gives none.
 */
class SiteAuditPdfFiles(private val folder: () -> File) : ReportPdfWriter {
    override suspend fun write(layout: DrawingLayout, textWidths: List<Double>, pictures: Map<String, File>, missingPictureFill: String, maxLongEdge: Int): WrittenReport? =
        withContext(Dispatchers.IO) {
            val dir = File(folder(), "site-audit-${UUID.randomUUID()}")
            val named = layout.fileName?.takeIf { it.isNotBlank() && !it.contains('/') && it.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES }
            val names = listOfNotNull(named, FALLBACK_NAME).distinct()
            for (name in names) {
                val file = File(dir, name)
                try {
                    dir.mkdirs()
                    val drawn = LayoutOpPdf(pictures, missingPictureFill) {
                        if (it == pictures[SiteAuditReportController.LOGO_REF]) decodeForReport(it) else decodeForReport(it, maxLongEdge, Bitmap.Config.RGB_565)
                    }.write(layout, textWidths, file)
                    return@withContext WrittenReport(file, drawn.mapNotNull { it.greyBox }.toSet())
                } catch (e: CancellationException) {
                    dir.deleteRecursively()
                    throw e
                } catch (e: Exception) {
                    file.delete()
                } catch (e: OutOfMemoryError) {
                    file.delete()
                }
            }
            dir.deleteRecursively()
            null
        }

    companion object {
        /** iOS `SiteAuditPDFBuilder.makePDF`'s name when the layout gives none. */
        const val FALLBACK_NAME = "SiteAudit.pdf"

        /** The longest file name Android's file systems take, in UTF-8 bytes. */
        const val MAX_NAME_BYTES = 255

        /** The longest side, in pixels, of a company logo drawn into a PDF: a presentation size. A photo's is `SITE_AUDIT_PDF_PHOTO_SPEC`. */
        const val LOGO_MAX_PIXELS = 720

        /**
         * Decodes [file] with its longer side at most [maxSide] pixels, turned upright by its EXIF orientation: sampled
         * down by `inSampleSize`, then scaled exactly, with each in-between bitmap let go. [colours]: `RGB_565` for a photo, half
         * the memory of the default and a smaller PDF (Android keeps a see-through picture in the default). Null when it cannot
         * be decoded, or there is no memory for it.
         */
        fun decodeForReport(file: File, maxSide: Int = LOGO_MAX_PIXELS, colours: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap? = try {
            decode(file, maxSide, colours)
        } catch (e: OutOfMemoryError) {
            null
        }

        private fun decode(file: File, maxSide: Int, colours: Bitmap.Config): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val sampled = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = colours }) ?: return null
            val exif = runCatching { ExifInterface(file.path) }.getOrNull()
            val degrees = exif?.rotationDegrees ?: 0
            val flipped = exif?.isFlipped ?: false
            val longest = maxOf(sampled.width, sampled.height)
            val scale = if (longest > maxSide) maxSide.toFloat() / longest else 1f
            if (scale == 1f && degrees == 0 && !flipped) return sampled
            val matrix = Matrix().apply {
                if (scale != 1f) postScale(scale, scale)
                if (flipped) postScale(-1f, 1f)
                if (degrees != 0) postRotate(degrees.toFloat())
            }
            val result = try {
                Bitmap.createBitmap(sampled, 0, 0, sampled.width, sampled.height, matrix, true)
            } catch (e: Exception) {
                sampled.recycle()
                return null
            } catch (e: OutOfMemoryError) {
                sampled.recycle()
                return null
            }
            if (result !== sampled) sampled.recycle()
            return result
        }
    }
}
