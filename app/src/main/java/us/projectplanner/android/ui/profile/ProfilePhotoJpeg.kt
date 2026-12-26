package us.projectplanner.android.ui.profile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import us.projectplanner.android.rulebook.PhotoRedraw
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The phone's redraw of a picked or taken profile photo (iOS `StorageUploadPolicy.prepareImage(family: .profilePhoto)`):
 * decoded at most [PhotoRedraw.maxLongEdge] px on its long edge, turned upright from its EXIF orientation,
 * drawn on white (no transparency turns black) into a new bitmap, so no EXIF or GPS goes with it, then JPEG-encoded
 * under the cap by [ProfilePhotoFit.fit]. Device work, not a rule. Runs on the caller's thread: call it off the main one.
 */
internal object ProfilePhotoJpeg {
    /**
     * [source] redrawn as JPEG under [maxBytes] with [numbers]. [ProfilePhotoFit.Result.EncodeFailed] also when the file
     * cannot be decoded or the phone runs out of memory. Only [square] of it when one was chosen ([ProfilePhotoCropDialog]),
     * and that square is what is at most [PhotoRedraw.maxLongEdge] px: taken from the photo as it was picked, so a small part
     * of a large photo stays sharp.
     */
    fun prepare(source: File, maxBytes: Long, numbers: PhotoRedraw, square: PhotoSquare? = null): ProfilePhotoFit.Result {
        val base = try {
            if (square == null) redraw(source, numbers.maxLongEdge) else squareOf(source, square, numbers.maxLongEdge)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        } ?: return ProfilePhotoFit.Result.EncodeFailed
        return try {
            val longest = max(base.width, base.height)
            ProfilePhotoFit.fit(longest, maxBytes, numbers) { maxDimension, quality -> encode(base, longest, maxDimension, quality) }
        } catch (e: OutOfMemoryError) {
            ProfilePhotoFit.Result.EncodeFailed
        } finally {
            base.recycle()
        }
    }

    /** [square] of the upright [source], at most [maxDimension] px and never enlarged. Only that part of the file is decoded, and sampled down. */
    private fun squareOf(source: File, square: PhotoSquare, maxDimension: Int): Bitmap? {
        val (width, height) = sizeOf(source) ?: return null
        val turn = Turn.of(source)
        // Where each point of the file goes when it is turned upright; the way back finds the chosen square in the file.
        val upright = turn.matrix()
        val shown = RectF(0f, 0f, width.toFloat(), height.toFloat()).also(upright::mapRect)
        upright.postTranslate(-shown.left, -shown.top)
        val (left, top, side) = square.pixels(shown.width().roundToInt(), shown.height().roundToInt())
        val inFile = RectF(left.toFloat(), top.toFloat(), (left + side).toFloat(), (top + side).toFloat())
        Matrix().also { check(upright.invert(it)) }.mapRect(inFile)
        val part = Rect(inFile.left.roundToInt(), inFile.top.roundToInt(), inFile.right.roundToInt(), inFile.bottom.roundToInt())
        if (part.intersect(0, 0, width, height)) decodePart(source, part, sampleFor(side, maxDimension))?.let { return drawn(it, turn, maxDimension, opaque = true) }
        // A kind of file Android reads only whole: as large as the square needs, no larger than any photo the phone redraws.
        val needed = ceil(maxDimension.toDouble() * max(width, height) / side).toInt()
        val whole = redraw(source, minOf(needed, OTHER_PHOTO_REDRAW.maxLongEdge)) ?: return null
        val (x, y, length) = square.pixels(whole.width, whole.height)
        val cut = Bitmap.createBitmap(whole, x, y, length, length).also { if (it !== whole) whole.recycle() }
        if (length <= maxDimension) return cut
        return Bitmap.createScaledBitmap(cut, maxDimension, maxDimension, true).also { if (it !== cut) cut.recycle() }
    }

    /** [part] of the file, sampled down by [sample]. Null when Android has no way to read a part of this kind of file. */
    private fun decodePart(source: File, part: Rect, sample: Int): Bitmap? {
        val decoder = try {
            @Suppress("DEPRECATION") // The one without the flag is Android 12's.
            BitmapRegionDecoder.newInstance(source.path, false)
        } catch (e: IOException) {
            null
        } ?: return null
        return try {
            decoder.decodeRegion(part, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } finally {
            decoder.recycle()
        }
    }

    /** The size of the picture in [source] as stored. Null when it is no picture the phone can decode. */
    private fun sizeOf(source: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        return if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else bounds.outWidth to bounds.outHeight
    }

    /** How much of [longest] px to leave out while decoding, so that at least [maxDimension] px are left. */
    private fun sampleFor(longest: Int, maxDimension: Int): Int {
        var sample = 1
        while (longest / (sample * 2) >= maxDimension) sample *= 2
        return sample
    }

    /** How a photo is turned to stand upright (its EXIF orientation). */
    private class Turn(val degrees: Int, val flipped: Boolean) {
        fun matrix(scale: Float = 1f) = Matrix().apply {
            postScale(if (flipped) -scale else scale, scale)
            postRotate(degrees.toFloat())
        }

        companion object {
            fun of(source: File): Turn {
                val exif = runCatching { ExifInterface(source.path) }.getOrNull()
                return Turn(exif?.rotationDegrees ?: 0, exif?.isFlipped ?: false)
            }
        }
    }

    /**
     * [source] decoded at most [maxDimension] px on its long edge, turned upright and drawn into a
     * new bitmap (so no EXIF or GPS goes with it): on white when [opaque] (for a JPEG), else with its transparency kept
     * (for a PNG, the company logo). Null when it cannot be decoded. May throw [OutOfMemoryError].
     */
    internal fun redraw(source: File, maxDimension: Int, opaque: Boolean = true): Bitmap? {
        val (width, height) = sizeOf(source) ?: return null
        val decoded = BitmapFactory.decodeFile(
            source.path,
            BitmapFactory.Options().apply {
                inSampleSize = sampleFor(max(width, height), maxDimension)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null
        return drawn(decoded, Turn.of(source), maxDimension, opaque)
    }

    /** [decoded], which is let go, turned upright and drawn at most [maxDimension] px on its long edge into a new bitmap. */
    private fun drawn(decoded: Bitmap, turn: Turn, maxDimension: Int, opaque: Boolean): Bitmap {
        val scale = minOf(1f, maxDimension.toFloat() / max(decoded.width, decoded.height))
        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, turn.matrix(scale), true)
        if (oriented !== decoded) decoded.recycle()
        val drawn = Bitmap.createBitmap(oriented.width, oriented.height, Bitmap.Config.ARGB_8888)
        Canvas(drawn).apply {
            if (opaque) drawColor(Color.WHITE)
            drawBitmap(oriented, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        oriented.recycle()
        return drawn
    }

    private fun encode(base: Bitmap, longest: Int, maxDimension: Int?, quality: Int): ByteArray? {
        val scaled = if (maxDimension != null && maxDimension < longest) {
            val f = maxDimension.toFloat() / longest
            Bitmap.createScaledBitmap(base, max(1, (base.width * f).roundToInt()), max(1, (base.height * f).roundToInt()), true)
        } else base
        return try {
            val out = ByteArrayOutputStream()
            if (scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)) out.toByteArray() else null
        } finally {
            if (scaled !== base) scaled.recycle()
        }
    }
}
