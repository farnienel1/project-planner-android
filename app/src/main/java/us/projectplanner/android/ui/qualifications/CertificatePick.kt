package us.projectplanner.android.ui.qualifications

import us.projectplanner.android.data.LogoPhotoCheck
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.LogoRedrawResult
import java.io.File

/** What a picked certificate came to. */
internal sealed interface CertificatePick {
    /** Offered with Save: a photo's redraw, or a PDF as picked. */
    data class Ready(val source: UploadSource) : CertificatePick

    /** The rulebook's words. */
    data class Refused(val message: String) : CertificatePick

    /** The phone cannot read or redraw the photo: never uploaded as picked. */
    data object Unreadable : CertificatePick
    data object RulesUnavailable : CertificatePick
}

private const val PNG = "image/png"
private const val JPEG = "image/jpeg"

/**
 * A picked certificate, ready to upload, as iOS `StorageUploadPolicy.prepareFileData` for `.qualificationCertificate`: a
 * photo is redrawn (so no location goes with it, a HEIC's either) as the company logo is ([redraw]), a PNG as PNG when it
 * fits and everything else as JPEG, and only then checked with `uploadAllowed` ([check]); a PDF goes as it is. The copy
 * [picked] is deleted unless it is the file to upload.
 */
internal suspend fun prepareCertificate(
    picked: UploadSource,
    photoCheck: suspend (File) -> LogoPhotoCheck?,
    redraw: LogoRedraw,
    tooLarge: suspend () -> String?,
    check: suspend (UploadSource) -> UploadCheckResult,
): CertificatePick {
    var made: File? = null
    var kept: File? = null
    try {
        val source = when (val photo = photoCheck(picked.file)) {
            null -> picked
            is LogoPhotoCheck.Refused -> return CertificatePick.Refused(photo.message)
            LogoPhotoCheck.RulesUnavailable -> return CertificatePick.RulesUnavailable
            is LogoPhotoCheck.Ready -> {
                var drawn = if (photo.sourceType == PNG) redraw.redraw(picked.file, PNG, photo.maxBytes) else LogoRedrawResult.TooLarge
                if (drawn == LogoRedrawResult.TooLarge) drawn = redraw.redraw(picked.file, JPEG, photo.maxBytes)
                when (drawn) {
                    is LogoRedrawResult.Ready -> drawn.source.let {
                        made = it.file
                        it.copy(fileName = picked.fileName.substringBeforeLast('.').ifBlank { "certificate" } + if (it.declaredType == PNG) ".png" else ".jpg")
                    }
                    LogoRedrawResult.TooLarge -> return tooLarge()?.let { CertificatePick.Refused(it) } ?: CertificatePick.RulesUnavailable
                    LogoRedrawResult.Failed -> return CertificatePick.Unreadable
                }
            }
        }
        return when (val checked = check(source)) {
            is UploadCheckResult.Allowed -> CertificatePick.Ready(source).also { kept = source.file }
            is UploadCheckResult.Refused -> CertificatePick.Refused(checked.message)
            UploadCheckResult.RulesUnavailable -> CertificatePick.RulesUnavailable
        }
    } finally {
        listOfNotNull(picked.file, made).filter { it != kept }.forEach { it.delete() }
    }
}
