package us.projectplanner.android.ui.site

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.imageDimensionsFromHeader
import us.projectplanner.android.rulebook.uploadDimensionHeadBytes
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Loads the company logo for the variations workbook through [StoredFileFetcher] (only a link the rulebook's
 * `safeExternalUrl` accepts, only a 2xx answer), the twin of iOS `VariationWorkbookBuilder.loadLogo` / `logo(from:)`: a
 * PNG or JPEG keeps its bytes and the size `imageDimensionsFromHeader` reads; any other picture is redrawn as PNG; a file
 * that is not a picture is no logo.
 */
class VariationWorkbookLogos(private val engine: RulebookEngine, private val fetcher: StoredFileFetcher) : WorkbookLogoLoader {
    override suspend fun load(url: String): WorkbookLogoLoad = when (val got = fetcher.fetch(url, FetchMode.Attachment)) {
        is FetchOutcome.Fetched -> try {
            read(got.file)
        } finally {
            got.file.delete()
        }
        FetchOutcome.RulesUnavailable -> WorkbookLogoLoad.RulesUnavailable
        else -> WorkbookLogoLoad.Missing
    }

    private suspend fun read(file: File): WorkbookLogoLoad {
        val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() } ?: return WorkbookLogoLoad.Missing
        val headBytes = engine.uploadDimensionHeadBytes() ?: return WorkbookLogoLoad.RulesUnavailable
        val header = engine.imageDimensionsFromHeader(bytes.copyOf(minOf(headBytes, bytes.size))) ?: return WorkbookLogoLoad.RulesUnavailable
        val size = header.value
        if (size != null && size.first > 0 && size.second > 0) {
            fileType(bytes)?.let { return WorkbookLogoLoad.Loaded(WorkbookLogo(bytes, it, size.first, size.second)) }
        }
        return withContext(Dispatchers.Default) { redrawAsPng(bytes) }?.let { WorkbookLogoLoad.Loaded(it) } ?: WorkbookLogoLoad.Missing
    }

    private fun redrawAsPng(bytes: ByteArray): WorkbookLogo? {
        val bitmap = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: OutOfMemoryError) {
            null
        } ?: return null
        return try {
            if (bitmap.width <= 0 || bitmap.height <= 0) return null
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
            WorkbookLogo(out.toByteArray(), "png", bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        /** The drawing part's file type from the first bytes (PNG or JPEG signature), as iOS `logo(from:)`; null for others. */
        fun fileType(bytes: ByteArray): String? = when {
            bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() -> "png"
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpeg"
            else -> null
        }
    }
}
