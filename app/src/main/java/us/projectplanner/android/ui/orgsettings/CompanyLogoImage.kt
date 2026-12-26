package us.projectplanner.android.ui.orgsettings

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.profile.OTHER_PHOTO_REDRAW
import us.projectplanner.android.ui.profile.ProfilePhotoFit
import us.projectplanner.android.ui.profile.ProfilePhotoJpeg
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The phone's redraw of a picked logo photo, as RULEBOOK §24 "What may be uploaded" states it: "Photos are redrawn before
 * upload (EXIF / GPS dropped) and scaled to at most 2560 px on the long edge, about 2.5 MB … a company logo is never
 * turned into a JPEG (a JPEG stays JPEG, anything else becomes PNG)". Device work, not a rule:
 *
 * - decoded and turned upright into a new bitmap ([ProfilePhotoJpeg.redraw]), so nothing of the picked file's metadata
 *   goes with it: a JPEG on white, any other photo (PNG, WebP, HEIC / HEIF) with its transparency kept;
 * - encoded as JPEG when [sourceType] (the type `detectUploadContentType` read from its bytes) is `image/jpeg`, else
 *   as PNG, brought to about 2.5 MB within the logo's cap by [ProfilePhotoFit.fit] ([OTHER_PHOTO_REDRAW], iOS's
 *   Swift numbers; the rulebook states the target, not the steps or the JPEG quality: P530 (c), known issue #172).
 *
 * A photo the phone cannot decode (e.g. a HEIC it has no decoder for) is [LogoRedrawResult.Failed]: it is refused,
 * never uploaded as picked. The redrawn file is checked again with `uploadAllowed` before it is kept.
 */
internal object CompanyLogoImage {
    /** RULEBOOK §24: the only type a logo keeps when it is a photo; every other photo becomes [PNG]. */
    private const val JPEG = "image/jpeg"
    private const val PNG = "image/png"

    /** [shrinkPng] false: a PNG over [maxBytes] at its full size is [LogoRedrawResult.TooLarge], for the caller to have it made a JPEG. */
    fun prepare(source: File, sourceType: String?, maxBytes: Long, folder: File, shrinkPng: Boolean = true): LogoRedrawResult {
        val jpeg = sourceType == JPEG
        val base = try {
            ProfilePhotoJpeg.redraw(source, OTHER_PHOTO_REDRAW.maxLongEdge, opaque = jpeg)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        } ?: return LogoRedrawResult.Failed
        val fit = try {
            val longest = max(base.width, base.height)
            // A PNG ignores the quality: each size is encoded once.
            val pngBySize = HashMap<Int?, ByteArray?>()
            if (!jpeg && !shrinkPng) when (val png = encode(base, longest, null, Bitmap.CompressFormat.PNG, 100)) {
                null -> ProfilePhotoFit.Result.EncodeFailed
                else -> if (png.size <= maxBytes) ProfilePhotoFit.Result.Fits(png) else ProfilePhotoFit.Result.TooLarge
            } else ProfilePhotoFit.fit(longest, maxBytes, OTHER_PHOTO_REDRAW) { maxDimension, quality ->
                if (jpeg) encode(base, longest, maxDimension, Bitmap.CompressFormat.JPEG, quality)
                else pngBySize.getOrPut(maxDimension) { encode(base, longest, maxDimension, Bitmap.CompressFormat.PNG, 100) }
            }
        } catch (e: OutOfMemoryError) {
            ProfilePhotoFit.Result.EncodeFailed
        } finally {
            base.recycle()
        }
        val bytes = when (fit) {
            is ProfilePhotoFit.Result.Fits -> fit.bytes
            ProfilePhotoFit.Result.TooLarge -> return LogoRedrawResult.TooLarge
            ProfilePhotoFit.Result.EncodeFailed -> return LogoRedrawResult.Failed
        }
        val name = if (jpeg) "logo.jpg" else "logo.png"
        val out = File(folder, "logo-${UUID.randomUUID()}-$name")
        return try {
            out.writeBytes(bytes)
            LogoRedrawResult.Ready(UploadSource(out, name, if (jpeg) JPEG else PNG, photo = true))
        } catch (e: Exception) {
            out.delete()
            LogoRedrawResult.Failed
        }
    }

    private fun encode(base: Bitmap, longest: Int, maxDimension: Int?, format: Bitmap.CompressFormat, quality: Int): ByteArray? {
        val scaled = if (maxDimension != null && maxDimension < longest) {
            val f = maxDimension.toFloat() / longest
            Bitmap.createScaledBitmap(base, max(1, (base.width * f).roundToInt()), max(1, (base.height * f).roundToInt()), true)
        } else base
        return try {
            val out = ByteArrayOutputStream()
            if (scaled.compress(format, quality, out)) out.toByteArray() else null
        } finally {
            if (scaled !== base) scaled.recycle()
        }
    }
}

/** How old a logo pick left in the cache must be before it is swept (as Insurance & accreditations' `compliance-picks`). */
internal const val STALE_LOGO_PICK_MS = 24L * 60 * 60 * 1000

/**
 * Deletes the logo picks and redraws left in [folder] by a page closed mid-way or a crash: every file last changed
 * more than [STALE_LOGO_PICK_MS] before [nowMs], except [held] (the pick the page still keeps for Save).
 */
internal fun sweepStaleLogoPicks(folder: File, held: File?, nowMs: Long) {
    val cutoff = nowMs - STALE_LOGO_PICK_MS
    folder.listFiles()?.filter { it.isFile && it != held && it.lastModified() < cutoff }?.forEach { it.delete() }
}

/**
 * [LogoRedraw] on the phone: [CompanyLogoImage] off the main thread, the redrawn copy in [folder]. Cancelled while it
 * draws (the pick discarded or replaced), a copy it made is deleted. One photo is drawn at a time in the whole app: several
 * large ones picked together would not fit in the phone's memory.
 */
internal class PhoneLogoRedraw(private val folder: () -> File, private val shrinkPng: Boolean = true) : LogoRedraw {
    override suspend fun redraw(source: File, sourceType: String?, maxBytes: Long): LogoRedrawResult {
        var made: LogoRedrawResult? = null
        return try {
            withContext(Dispatchers.Default) {
                oneAtATime.withLock { CompanyLogoImage.prepare(source, sourceType, maxBytes, folder(), shrinkPng).also { made = it } }
            }
        } catch (e: CancellationException) {
            (made as? LogoRedrawResult.Ready)?.source?.file?.delete()
            throw e
        }
    }

    private companion object {
        val oneAtATime = Mutex()
    }
}
