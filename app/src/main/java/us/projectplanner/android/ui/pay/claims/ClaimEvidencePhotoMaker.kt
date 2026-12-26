package us.projectplanner.android.ui.pay.claims

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.claimEvidencePhotoEncodeAttempts
import us.projectplanner.android.rulebook.claimEvidencePhotoStampScales
import us.projectplanner.android.rulebook.claimEvidencePhotoStampText
import us.projectplanner.android.rulebook.claimEvidencePhotoTargetBytes
import java.io.File
import java.io.IOException

/** What getting one picked file ready to upload came to. */
sealed interface PreparedEvidence {
    /** Upload [source]: the file as it was picked, or a photo redrawn into a new file ([redrawn]). */
    data class Ready(val source: UploadSource, val redrawn: Boolean) : PreparedEvidence

    data class Refused(val message: String) : PreparedEvidence

    /** No rulebook answer: "Couldn't load the rules — try again". The picked file is as it was. */
    data object RulesUnavailable : PreparedEvidence
}

/** One decoded photo, drawn again at the size and quality asked for ([openClaimPhoto]). A seam for the JVM tests. */
interface ClaimPhotoDrawing {
    val width: Int
    val height: Int

    /** The photo at [longEdge] px with [stamp] along the bottom, as JPEG. Null when the phone cannot. */
    fun jpeg(longEdge: Int, quality: Double, stamp: String, stampScale: Double): ByteArray?

    fun close()
}

/**
 * A claim evidence photo as iOS `StorageUploadPolicy.claimEvidencePhotoJPEG` and web
 * `lib/claims/prepareClaimEvidencePhoto.ts` make it (RULEBOOK 1.134.0 §26): redrawn, so no location or other EXIF goes
 * with it, with the date and time it was added in the organisation's zone, then encoded as JPEG trying
 * `claimEvidencePhotoEncodeAttempts` in order: the first at most `CLAIM_EVIDENCE_PHOTO_SPEC.targetBytes`, else the smallest.
 * The new file is checked again ([check], `uploadAllowed`: the 10 MB cap). Anything but a photo is left as it was picked.
 */
class ClaimEvidencePhotoMaker(
    private val engine: RulebookEngine,
    private val check: suspend (UploadSource) -> UploadCheckResult,
    private val timeZone: String,
    private val folder: () -> File,
    /** iOS's "This photo could not be read." */
    private val unreadable: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val open: (File) -> ClaimPhotoDrawing? = ::openClaimPhoto,
) {
    /** [contentType] is the type the rulebook read from [source]'s bytes; [atMs] the moment in the stamp. */
    suspend fun prepare(source: UploadSource, contentType: String, atMs: Long = nowMs()): PreparedEvidence {
        if (!contentType.startsWith("image/")) return PreparedEvidence.Ready(source, redrawn = false)
        val stamp = engine.claimEvidencePhotoStampText(atMs, timeZone) ?: return PreparedEvidence.RulesUnavailable
        val target = engine.claimEvidencePhotoTargetBytes() ?: return PreparedEvidence.RulesUnavailable
        return withContext(io) {
            val drawing = opened(source.file) ?: return@withContext PreparedEvidence.Refused(unreadable)
            try {
                redraw(source, drawing, stamp, target)
            } catch (e: IOException) {
                PreparedEvidence.Refused(unreadable)
            } catch (e: OutOfMemoryError) {
                PreparedEvidence.Refused(unreadable)
            } finally {
                drawing.close()
            }
        }
    }

    private fun opened(file: File): ClaimPhotoDrawing? = try {
        open(file)
    } catch (e: IOException) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private suspend fun redraw(source: UploadSource, drawing: ClaimPhotoDrawing, stamp: String, target: Long): PreparedEvidence {
        val attempts = engine.claimEvidencePhotoEncodeAttempts(drawing.width, drawing.height) ?: return PreparedEvidence.RulesUnavailable
        val scales = engine.claimEvidencePhotoStampScales(attempts.map { it.longEdge }.distinct()) ?: return PreparedEvidence.RulesUnavailable
        var best: ByteArray? = null
        for (attempt in attempts) {
            val jpeg = drawing.jpeg(attempt.longEdge, attempt.quality, stamp, scales.getValue(attempt.longEdge)) ?: continue
            if (best == null || jpeg.size < best.size) best = jpeg
            if (jpeg.size <= target) break
        }
        val bytes = best ?: return PreparedEvidence.Refused(unreadable)
        val file = File.createTempFile("photo", ".jpg", folder()).apply { writeBytes(bytes) }
        val made = UploadSource(file, source.fileName.substringBeforeLast('.').ifBlank { "photo" } + ".jpg", "image/jpeg", photo = true)
        return when (val checked = check(made)) {
            is UploadCheckResult.Allowed -> PreparedEvidence.Ready(made, redrawn = true)
            is UploadCheckResult.Refused -> PreparedEvidence.Refused(checked.message).also { file.delete() }
            UploadCheckResult.RulesUnavailable -> PreparedEvidence.RulesUnavailable.also { file.delete() }
        }
    }
}
