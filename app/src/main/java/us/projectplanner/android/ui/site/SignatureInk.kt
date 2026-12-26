package us.projectplanner.android.ui.site

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import us.projectplanner.android.R
import us.projectplanner.android.data.SignaturePictureRead
import us.projectplanner.android.rulebook.HealthSafetySignatureImageSpec
import us.projectplanner.android.ui.components.PPInkLight
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.roundToInt

/*
 * A signature on a toolbox talk or RAMS (RULEBOOK §1, 1.198.0): drawn small, as `healthSafetySignatureImageSpec` says, and
 * shown from where `healthSafetySignaturePicture` says it is. A timesheet's signature is not one of these ([SignaturePng]).
 */

/**
 * A PNG of one ink colour on a clear background with a palette, about a third of the length of the 32-bit one
 * `Bitmap.compress` writes. Android has no writer for a palette, so these are the file's own parts.
 */
internal object InkPng {
    /** Each pixel's strength as one of [levels] even steps: 0 clear, `levels - 1` full. */
    fun steps(alphas: IntArray, levels: Int): ByteArray = ByteArray(alphas.size) { (alphas[it] / 255f * (levels - 1)).roundToInt().toByte() }

    /** The file. [steps] row by row; [rgb] the ink. */
    fun encode(steps: ByteArray, width: Int, height: Int, rgb: Int, levels: Int): ByteArray {
        val header = ByteArray(13)
        number(header, 0, width)
        number(header, 4, height)
        header[8] = 8 // bits a pixel
        header[9] = 3 // a palette
        val ink = byteArrayOf((rgb shr 16).toByte(), (rgb shr 8).toByte(), rgb.toByte())
        val colours = ByteArray(levels * 3) { ink[it % 3] }
        val strengths = ByteArray(levels) { (it * 255f / (levels - 1)).roundToInt().toByte() }
        val lines = ByteArrayOutputStream()
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            DeflaterOutputStream(lines, deflater).use { out ->
                for (y in 0 until height) {
                    out.write(0) // each line as it is
                    out.write(steps, y * width, width)
                }
            }
        } finally {
            deflater.end()
        }
        return ByteArrayOutputStream().apply {
            write(SIGNATURE)
            chunk("IHDR", header)
            chunk("PLTE", colours)
            chunk("tRNS", strengths)
            chunk("IDAT", lines.toByteArray())
            chunk("IEND", ByteArray(0))
        }.toByteArray()
    }

    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun number(into: ByteArray, at: Int, value: Int) {
        for (i in 0..3) into[at + i] = (value ushr (24 - 8 * i)).toByte()
    }

    private fun ByteArrayOutputStream.chunk(name: String, data: ByteArray) {
        val body = name.toByteArray(Charsets.US_ASCII) + data
        val length = ByteArray(4).also { number(it, 0, data.size) }
        val check = ByteArray(4).also { number(it, 0, CRC32().apply { update(body) }.value.toInt()) }
        write(length)
        write(body)
        write(check)
    }
}

/** The drawing as it is stored on a toolbox talk or RAMS. Null when nothing is drawn, or no size of it is short enough. */
internal object TalkSignature {
    private const val SMALLER = 0.85f
    private const val TRIES = 16

    /**
     * [strokes] in pixels of the [pad], as base64: the ink on the pad alone in the app's ink colour, its shape kept, inside
     * [spec]'s size and never larger than it was drawn. One longer than [spec] allows is drawn again with fewer pixels.
     */
    fun encode(strokes: List<List<Offset>>, pad: IntSize, density: Float, spec: HealthSafetySignatureImageSpec): String? {
        val pen = SignaturePng.STROKE_DP * density
        val box = inkBox(strokes, pad, pen) ?: return null
        return fitted(box.width, box.height, spec) { width, height, scale ->
            InkPng.encode(InkPng.steps(alphas(strokes, box.left, box.top, pen, width, height, scale), spec.levels), width, height, SignaturePng.INK.toArgb(), spec.levels)
        }
    }

    /**
     * The box around the ink that is on the [pad], the [pen]'s width included; null without any. A line that leaves the pad is
     * cut off at its edge, as on the screen and on the website's canvas: what was never shown does not make the rest small.
     */
    internal fun inkBox(strokes: List<List<Offset>>, pad: IntSize, pen: Float): Rect? {
        val half = pen / 2
        val reach = Rect(-half, -half, pad.width + half, pad.height + half)
        val ends = strokes.flatMap { points -> points.indices.flatMap { cutOff(points[maxOf(it - 1, 0)], points[it], reach) } }
        if (ends.isEmpty()) return null
        return Rect(ends.minOf { it.x } - half, ends.minOf { it.y } - half, ends.maxOf { it.x } + half, ends.maxOf { it.y } + half)
            .intersect(Rect(0f, 0f, pad.width.toFloat(), pad.height.toFloat())).takeIf { it.width > 0f && it.height > 0f }
    }

    /** The two ends of what of the line [from] to [to] is inside [edge]; none when it never is. */
    private fun cutOff(from: Offset, to: Offset, edge: Rect): List<Offset> {
        val line = to - from
        var first = 0f
        var last = 1f
        // Each side: how fast the line goes over it, and how far inside it begins.
        for ((speed, room) in listOf(-line.x to from.x - edge.left, line.x to edge.right - from.x, -line.y to from.y - edge.top, line.y to edge.bottom - from.y)) {
            if (speed == 0f && room < 0f) return emptyList()
            if (speed < 0f) first = maxOf(first, room / speed) else if (speed > 0f) last = minOf(last, room / speed)
        }
        return if (first > last) emptyList() else listOf(from + line * first, from + line * last)
    }

    /** The first of [drawn]'s files, each smaller than the last, that is short enough. */
    internal fun fitted(inkWidth: Float, inkHeight: Float, spec: HealthSafetySignatureImageSpec, drawn: (width: Int, height: Int, scale: Float) -> ByteArray): String? {
        var scale = minOf(1f, spec.maxWidth / inkWidth, spec.maxHeight / inkHeight)
        repeat(TRIES) {
            val width = (inkWidth * scale).roundToInt().coerceIn(1, spec.maxWidth)
            val height = (inkHeight * scale).roundToInt().coerceIn(1, spec.maxHeight)
            val png = Base64.getEncoder().encodeToString(drawn(width, height, scale))
            if (png.length <= spec.maxBase64Length) return png
            scale *= SMALLER
        }
        return null
    }

    private fun alphas(strokes: List<List<Offset>>, left: Float, top: Float, pen: Float, width: Int, height: Int, scale: Float): IntArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap).apply {
            scale(scale, scale)
            translate(-left, -top)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SignaturePng.INK.toArgb()
            strokeWidth = pen
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val dot = Paint(paint).apply { style = Paint.Style.FILL }
        for (stroke in strokes) {
            val from = stroke.firstOrNull() ?: continue
            if (stroke.size == 1) {
                canvas.drawCircle(from.x, from.y, pen / 2, dot)
                continue
            }
            val path = android.graphics.Path()
            path.moveTo(from.x, from.y)
            for (i in 1 until stroke.size) path.lineTo(stroke[i].x, stroke[i].y)
            canvas.drawPath(path, paint)
        }
        val pixels = IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        bitmap.recycle()
        return IntArray(pixels.size) { pixels[it] ushr 24 }
    }
}

/** Reads a signature's picture that is a document of its own, in the open company (`SignaturePictures`). */
internal val LocalSignaturePictures = staticCompositionLocalOf<suspend (path: String) -> SignaturePictureRead> { { SignaturePictureRead.NotLoaded } }

private sealed interface SignatureShown {
    data object None : SignatureShown
    data object Loading : SignatureShown
    data object NotLoaded : SignatureShown
    data class Picture(val image: ImageBitmap) : SignatureShown
}

private fun shown(base64: String?): SignatureShown =
    ToolboxTalkPdf.signatureBytes(base64)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()?.let(SignatureShown::Picture) ?: SignatureShown.None

/**
 * A stored signature: [base64], or the document at [path], which says that it is loading until it is there and that it was not
 * loaded when it cannot be read: a tap reads it again. Nothing at all for somebody who signed without a picture.
 */
@Composable
internal fun SignaturePicture(base64: String?, path: String?, tag: String, modifier: Modifier) {
    val read = LocalSignaturePictures.current
    val here = remember(base64) { shown(base64) }
    var tries by remember(path) { mutableIntStateOf(0) }
    val elsewhere by produceState<SignatureShown>(SignatureShown.Loading, path, tries) {
        value = SignatureShown.Loading
        value = when (val picture = path?.let { read(it) }) {
            is SignaturePictureRead.Read -> shown(picture.base64)
            SignaturePictureRead.NotLoaded -> SignatureShown.NotLoaded
            null -> SignatureShown.None
        }
    }
    when (val now = if (path == null) here else elsewhere) {
        SignatureShown.None -> Unit
        is SignatureShown.Picture ->
            Image(now.image, contentDescription = stringResource(R.string.hs_signature_image), contentScale = ContentScale.Fit, modifier = modifier.testTag(tag))
        SignatureShown.Loading, SignatureShown.NotLoaded -> Box(
            if (now == SignatureShown.Loading) modifier else modifier.clickable(role = Role.Button, onClick = hsTap { tries++ }),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(if (now == SignatureShown.Loading) R.string.hs_signature_loading else R.string.hs_signature_not_loaded),
                style = MaterialTheme.typography.bodySmall,
                color = PPInkLight.Ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("$tag.state"),
            )
        }
    }
}
