package us.projectplanner.android.ui.tasks

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * A proof photo's thumbnail (iOS `TaskCompletionImageView`), display only: the picture at [url] (already checked by the
 * rulebook's `safeExternalUrl`), decoded at a reduced size so its shorter side is still at least [minSidePx] (the tile
 * fills by cropping), never at the camera's full size. Null when it can't be read.
 */
internal suspend fun loadProofThumbnail(url: String, minSidePx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        val bytes = try {
            connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val sample = thumbnailSampleSize(bounds.outWidth, bounds.outHeight, minSidePx)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }.getOrNull()
}

/**
 * The largest power-of-two `inSampleSize` that keeps the picture's shorter side at least [minSidePx] (1 when it is
 * already that small or the sizes are unknown).
 */
internal fun thumbnailSampleSize(width: Int, height: Int, minSidePx: Int): Int {
    if (width <= 0 || height <= 0 || minSidePx <= 0) return 1
    val shorter = minOf(width, height)
    var sample = 1
    while (shorter / (sample * 2) >= minSidePx) sample *= 2
    return sample
}
