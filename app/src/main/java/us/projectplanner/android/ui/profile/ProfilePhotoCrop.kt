package us.projectplanner.android.ui.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.ui.settings.SettingsText
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The square of a photo the person chose: [left] and [top] as parts of its width and height, [side] as a part of its
 * shorter edge (1 = the largest square). Drawing only, not a rule.
 */
internal data class PhotoSquare(val left: Float, val top: Float, val side: Float) {
    /** This square in a [width] by [height] picture: left, top and side in pixels, always inside it. */
    fun pixels(width: Int, height: Int): Triple<Int, Int, Int> {
        val length = (side * min(width, height)).roundToInt().coerceIn(1, min(width, height))
        return Triple((left * width).roundToInt().coerceIn(0, width - length), (top * height).roundToInt().coerceIn(0, height - length), length)
    }
}

/**
 * Where a [width] by [height] photo sits behind a square frame of [frame] pixels: [zoom] 1 just fills it, and [x] / [y]
 * is the photo's corner from the frame's (never past its edge, so the frame is always full), as iOS's "Move and Scale".
 */
internal data class PhotoFraming(val width: Int, val height: Int, val frame: Float, val zoom: Float = 1f, val x: Float, val y: Float) {
    val scale: Float get() = frame / min(width, height) * zoom

    /** Moved by [panX] / [panY] and zoomed by [change] about ([aboutX], [aboutY]) in the frame. */
    fun moved(panX: Float, panY: Float, change: Float, aboutX: Float, aboutY: Float): PhotoFraming {
        val next = (zoom * change).coerceIn(1f, MAX_ZOOM)
        val by = next / zoom
        return copy(zoom = next, x = aboutX - (aboutX - x) * by + panX, y = aboutY - (aboutY - y) * by + panY).kept()
    }

    private fun kept(): PhotoFraming = copy(x = x.coerceIn(min(0f, frame - width * scale), 0f), y = y.coerceIn(min(0f, frame - height * scale), 0f))

    /** The same square of the photo in a frame of another size: the phone was turned. */
    fun at(frame: Float): PhotoFraming = if (frame == this.frame) this else copy(frame = frame, x = x * frame / this.frame, y = y * frame / this.frame)

    val square: PhotoSquare get() = PhotoSquare(-x / (width * scale), -y / (height * scale), 1f / zoom)

    companion object {
        const val MAX_ZOOM = 5f

        /** The photo's middle in the frame, as large a square as it gives. */
        fun centred(width: Int, height: Int, frame: Float): PhotoFraming {
            val scale = frame / min(width, height)
            return PhotoFraming(width, height, frame, x = (frame - width * scale) / 2, y = (frame - height * scale) / 2)
        }
    }
}

private val FramingSaver = Saver<PhotoFraming?, Any>(
    save = { f -> f?.let { arrayListOf(it.width, it.height, it.frame, it.zoom, it.x, it.y) } },
    restore = { (it as? List<*>)?.let { v -> PhotoFraming(v[0] as Int, v[1] as Int, v[2] as Float, v[3] as Float, v[4] as Float, v[5] as Float) } },
)

/**
 * iOS's picker with `allowsEditing`: the picked photo behind a square, moved and pinched, then "Choose" ([onChoose] with
 * the square) or "Cancel". A photo that cannot be read calls [onUnreadable].
 */
@Composable
internal fun ProfilePhotoCropDialog(file: File, onCancel: () -> Unit, onUnreadable: () -> Unit, onChoose: (PhotoSquare) -> Unit) {
    var image by remember(file) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file) {
        val drawn = withContext(Dispatchers.Default) {
            try {
                ProfilePhotoJpeg.redraw(file, maxDimension = PREVIEW_PIXELS)
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }
        if (drawn == null) onUnreadable() else image = drawn.asImageBitmap()
    }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        // Another photo starts in the middle, whatever its size.
        key(file.path) { ProfilePhotoCropContent(image, onCancel, onChoose) }
    }
}

/** [ProfilePhotoCropDialog]'s page for one [image] (null while it is being read). */
@Composable
internal fun ProfilePhotoCropContent(image: ImageBitmap?, onCancel: () -> Unit, onChoose: (PhotoSquare) -> Unit) {
    // Kept while the phone is turned (known issue #980), for this photo only: it is read again then.
    var kept by rememberSaveable(stateSaver = FramingSaver) { mutableStateOf<PhotoFraming?>(null) }
    val framing = kept?.takeIf { it.width == image?.width && it.height == image.height }
    val described = stringResource(R.string.profile_photo_crop_picture)
    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().testTag("profilePhoto.crop")) {
        Text(
            stringResource(R.string.profile_photo_crop_title),
            style = SettingsText.Headline,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("profilePhoto.crop.title"),
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (image == null) {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.testTag("profilePhoto.crop.loading"))
            } else {
                Canvas(
                    Modifier.fillMaxSize().clipToBounds().testTag("profilePhoto.crop.picture").semantics { contentDescription = described }
                        .pointerInput(image) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                val side = min(size.width, size.height).toFloat()
                                val corner = Offset((size.width - side) / 2, (size.height - side) / 2)
                                val now = kept?.takeIf { it.width == image.width && it.height == image.height }?.at(side) ?: PhotoFraming.centred(image.width, image.height, side)
                                kept = now.moved(pan.x, pan.y, zoom, centroid.x - corner.x, centroid.y - corner.y)
                            }
                        },
                ) {
                    val side = min(size.width, size.height)
                    val corner = Offset((size.width - side) / 2, (size.height - side) / 2)
                    val shown = framing?.at(side) ?: PhotoFraming.centred(image.width, image.height, side)
                    drawImage(
                        image,
                        dstOffset = IntOffset((corner.x + shown.x).roundToInt(), (corner.y + shown.y).roundToInt()),
                        dstSize = IntSize(max(1, (image.width * shown.scale).roundToInt()), max(1, (image.height * shown.scale).roundToInt())),
                    )
                    // What the square leaves out is dimmed, as iOS.
                    val dim = Color.Black.copy(alpha = 0.55f)
                    if (corner.y > 0) {
                        drawRect(dim, size = Size(size.width, corner.y))
                        drawRect(dim, topLeft = Offset(0f, corner.y + side), size = Size(size.width, corner.y))
                    }
                    if (corner.x > 0) {
                        drawRect(dim, size = Size(corner.x, size.height))
                        drawRect(dim, topLeft = Offset(corner.x + side, 0f), size = Size(corner.x, size.height))
                    }
                    drawRect(Color.White, topLeft = corner, size = Size(side, side), style = Stroke(1.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("profilePhoto.crop.cancel")) {
                Text(stringResource(R.string.profile_photo_crop_cancel), style = SettingsText.Body, color = Color.White)
            }
            TextButton(
                onClick = { image?.let { onChoose((framing ?: PhotoFraming.centred(it.width, it.height, 1f)).square) } },
                enabled = image != null,
                modifier = Modifier.testTag("profilePhoto.crop.choose"),
            ) {
                Text(stringResource(R.string.profile_photo_crop_choose), style = SettingsText.Body, color = Color.White)
            }
        }
    }
}

/** The preview's longest edge: enough for any phone's width. */
private const val PREVIEW_PIXELS = 1_440
