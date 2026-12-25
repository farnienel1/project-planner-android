package us.projectplanner.android.ui.pay.claims

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import us.projectplanner.android.ui.profile.OTHER_PHOTO_REDRAW
import us.projectplanner.android.ui.profile.ProfilePhotoJpeg
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** [file] decoded upright on white with no EXIF ([ProfilePhotoJpeg.redraw], at most 2560 px), ready to draw. Null when it cannot be decoded. */
internal fun openClaimPhoto(file: File): ClaimPhotoDrawing? = ProfilePhotoJpeg.redraw(file, OTHER_PHOTO_REDRAW.maxLongEdge)?.let(::BitmapClaimPhoto)

/** Where the stamp goes, at the size it has on a photo of 1280 px (iOS `claimStampLayout`, web `auditPhotoStampLayout`). */
internal data class ClaimStampLayout(val bar: Float, val fontSize: Float, val lines: List<String>)

/** The stamp on one line when it fits at 8 to 14 px, else the date and the time on two. Drawing, not a rule. */
internal fun claimStampLayout(width: Float, height: Float, stamp: String): ClaimStampLayout {
    val date = stamp.substringBefore(',').trim().ifEmpty { stamp }
    val time = stamp.substringAfter(',', "").trim()
    val twoLines = if (time.isEmpty()) listOf(stamp) else listOf(date, time)
    val room = max(4f, width - 2 * STAMP_PAD)
    for (lines in listOf(listOf(stamp), twoLines).distinct()) {
        val fontSize = min(14f, floor(room / (lines.maxOf(String::length).coerceAtLeast(1) * 0.62f)))
        if (fontSize >= 8f) return ClaimStampLayout(min(height, max(fontSize * lines.size + STAMP_PAD, 18f)), fontSize, lines)
    }
    return ClaimStampLayout(min(height, 18f * twoLines.size), 8f, twoLines)
}

private const val STAMP_PAD = 8f

/** [stamp] in white on a dark bar at the foot of a photo of [width] x [height] px, [scale] times its size on one of 1280 px. */
internal fun Canvas.drawPhotoStamp(width: Int, height: Int, stamp: String, scale: Float) {
    val layout = claimStampLayout(width / scale, height / scale, stamp)
    val bar = min(height.toFloat(), layout.bar * scale)
    val fontSize = layout.fontSize * scale
    drawRect(0f, height - bar, width.toFloat(), height.toFloat(), Paint().apply { color = Color.argb(184, 8, 16, 32) })
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = fontSize
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
    }
    layout.lines.forEachIndexed { i, line -> drawText(line, STAMP_PAD * scale, height - bar + 4 * scale + fontSize * (i + 1), text) }
}

private class BitmapClaimPhoto(private val base: Bitmap) : ClaimPhotoDrawing {
    override val width: Int get() = base.width
    override val height: Int get() = base.height

    /** The last size drawn: the attempts try every quality of one size before the next. */
    private var drawn: Bitmap? = null
    private var drawnEdge = -1

    override fun jpeg(longEdge: Int, quality: Double, stamp: String, stampScale: Double): ByteArray? {
        if (longEdge != drawnEdge) {
            drawn?.recycle()
            drawn = stamped(longEdge, stamp, stampScale.toFloat())
            drawnEdge = longEdge
        }
        val out = ByteArrayOutputStream()
        return if (drawn!!.compress(Bitmap.CompressFormat.JPEG, (quality * 100).roundToInt(), out)) out.toByteArray() else null
    }

    private fun stamped(longEdge: Int, stamp: String, stampScale: Float): Bitmap {
        val shrink = min(1f, longEdge.toFloat() / max(base.width, base.height))
        val w = max(1, (base.width * shrink).roundToInt())
        val h = max(1, (base.height * shrink).roundToInt())
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { photo ->
            Canvas(photo).apply {
                drawBitmap(base, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                drawPhotoStamp(w, h, stamp, stampScale)
            }
        }
    }

    override fun close() {
        drawn?.recycle()
        base.recycle()
    }
}
