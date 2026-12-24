package us.projectplanner.android.ui.profile

import us.projectplanner.android.rulebook.PhotoRedraw
import kotlin.math.roundToInt

/**
 * How a photo that is not a profile photo is made smaller before it is sent: the company logo, a certificate, a claim's
 * photo. These are iOS's Swift constants (`StorageUploadPolicy.photoMaxPixelDimension`, `photoTargetBytes` and
 * `jpegDataFittingUploadLimit`): the rulebook exports the profile photo's numbers only (known issue #172 (g)). They live
 * only here.
 */
internal val OTHER_PHOTO_REDRAW = PhotoRedraw(
    maxLongEdge = 2560,
    targetBytes = 2_621_440L,
    firstQuality = 0.82,
    lowerQualities = listOf(0.6, 0.45, 0.3, 0.2, 0.12),
    firstShrinkFactor = 0.75,
    shrinkFactor = 0.7,
    shrinkSteps = 6,
    minLongEdge = 480,
)

/**
 * How a photo is squeezed under its cap before upload: the phone's own JPEG work, in the order of iOS
 * `StorageUploadPolicy.jpegDataFittingUploadLimit`. Not a business rule: the numbers are the [PhotoRedraw] given, the cap
 * ([fit]'s `maxBytes`, `UPLOAD_ALLOWED_TYPES`) and the messages are the rulebook's.
 */
internal object ProfilePhotoFit {
    /** What [fit] came to. */
    sealed interface Result {
        class Fits(val bytes: ByteArray) : Result

        /** Even the smallest try is over the cap: `PROFILE_PHOTO_TOO_LARGE_MESSAGE`. */
        data object TooLarge : Result

        /** No try could be encoded: `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`. */
        data object EncodeFailed : Result
    }

    /**
     * iOS `jpegDataFittingUploadLimit`: the first JPEG at or under `min(maxBytes, redraw.targetBytes)`, trying every
     * quality at full size, then smaller sizes (each with every quality). When none fits the target, the smallest try is
     * used if it is within [maxBytes]; otherwise [Result.TooLarge].
     *
     * @param longest the redrawn photo's longest edge in pixels.
     * @param encode the photo as JPEG at a quality (0–100), scaled so its longest edge is at most the given pixels
     *   (null: as redrawn). Null when it could not be encoded.
     */
    fun fit(longest: Int, maxBytes: Long, redraw: PhotoRedraw, encode: (maxDimension: Int?, quality: Int) -> ByteArray?): Result {
        val target = minOf(maxBytes, redraw.targetBytes)
        val qualities = (listOf(redraw.firstQuality) + redraw.lowerQualities).map { (it * 100).roundToInt() }
        var smallest: ByteArray? = null
        fun consider(data: ByteArray?): ByteArray? {
            if (data == null) return null
            val current = smallest
            if (current == null || data.size < current.size) smallest = data
            return if (data.size <= target) data else null
        }

        for (quality in qualities) consider(encode(null, quality))?.let { return Result.Fits(it) }
        if (longest > 1) {
            var dimension = longest * redraw.firstShrinkFactor
            for (step in 0 until redraw.shrinkSteps) {
                if (dimension < redraw.minLongEdge) break
                for (quality in qualities) consider(encode(dimension.toInt(), quality))?.let { return Result.Fits(it) }
                dimension *= redraw.shrinkFactor
            }
        }
        val best = smallest ?: return Result.EncodeFailed
        return if (best.size <= maxBytes) Result.Fits(best) else Result.TooLarge
    }
}
