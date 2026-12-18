package us.projectplanner.android.ui.profile

/**
 * How a profile photo is squeezed under its cap before upload: the phone's own JPEG work, copied step for step from iOS
 * `StorageUploadPolicy.jpegDataFittingUploadLimit` (called by `FirebaseBackend.uploadUserProfilePhoto` with
 * `initialQuality: 0.82`). Not a business rule: the cap ([fit]'s `maxBytes`, `UPLOAD_ALLOWED_TYPES.profile_photo`) and
 * the two messages are the rulebook's. The numbers below are iOS's Swift constants, which the rulebook does not export
 * yet (known issue #172, proposal P263 asks web to export them); they live only here.
 */
internal object ProfilePhotoFit {
    /** iOS `StorageUploadPolicy.photoMaxPixelDimension` (web `PHOTO_MAX_EDGE`): the longest edge of a redrawn photo. */
    const val MAX_PIXEL_DIMENSION = 2560

    /** iOS `StorageUploadPolicy.photoTargetBytes` (web `PHOTO_TARGET_BYTES`): about 2.5 MB. */
    const val TARGET_BYTES = 2_621_440L

    /** iOS `uploadUserProfilePhoto`'s `initialQuality: 0.82`, as a 0–100 JPEG quality. */
    const val INITIAL_QUALITY = 82

    /** iOS `jpegDataFittingUploadLimit`'s `lowerQualities` [0.6, 0.45, 0.3, 0.2, 0.12]. */
    val LOWER_QUALITIES = listOf(60, 45, 30, 20, 12)

    /** iOS: each smaller size is 0.75, then 0.7 times the last, at most six times, never under 480 px. */
    private const val FIRST_STEP = 0.75
    private const val NEXT_STEP = 0.7
    private const val STEPS = 6
    private const val SMALLEST_DIMENSION = 480.0

    /** What [fit] came to. */
    sealed interface Result {
        class Fits(val bytes: ByteArray) : Result

        /** Even the smallest try is over the cap: `PROFILE_PHOTO_TOO_LARGE_MESSAGE`. */
        data object TooLarge : Result

        /** No try could be encoded: `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`. */
        data object EncodeFailed : Result
    }

    /**
     * iOS `jpegDataFittingUploadLimit`: the first JPEG at or under `min(maxBytes, TARGET_BYTES)`, trying [INITIAL_QUALITY]
     * then each lower quality at full size, then smaller sizes (each with every quality). When none fits the target, the
     * smallest try is used if it is within [maxBytes]; otherwise [Result.TooLarge].
     *
     * @param longest the redrawn photo's longest edge in pixels.
     * @param encode the photo as JPEG at a quality (0–100), scaled so its longest edge is at most the given pixels
     *   (null: as redrawn). Null when it could not be encoded.
     */
    fun fit(longest: Int, maxBytes: Long, encode: (maxDimension: Int?, quality: Int) -> ByteArray?): Result {
        val target = minOf(maxBytes, TARGET_BYTES)
        var smallest: ByteArray? = null
        fun consider(data: ByteArray?): ByteArray? {
            if (data == null) return null
            val current = smallest
            if (current == null || data.size < current.size) smallest = data
            return if (data.size <= target) data else null
        }

        consider(encode(null, INITIAL_QUALITY))?.let { return Result.Fits(it) }
        for (quality in LOWER_QUALITIES) {
            if (quality < INITIAL_QUALITY) consider(encode(null, quality))?.let { return Result.Fits(it) }
        }
        if (longest > 1) {
            var dimension = longest * FIRST_STEP
            for (step in 0 until STEPS) {
                if (dimension < SMALLEST_DIMENSION) break
                for (quality in listOf(INITIAL_QUALITY) + LOWER_QUALITIES) {
                    consider(encode(dimension.toInt(), quality))?.let { return Result.Fits(it) }
                }
                dimension *= NEXT_STEP
            }
        }
        val best = smallest ?: return Result.EncodeFailed
        return if (best.size <= maxBytes) Result.Fits(best) else Result.TooLarge
    }
}
