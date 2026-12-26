package us.projectplanner.android.ui.qualifications

import us.projectplanner.android.data.LogoPhotoCheck
import us.projectplanner.android.data.PickChecks
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.files.PreparedPick
import us.projectplanner.android.ui.files.preparePick
import us.projectplanner.android.ui.orgsettings.LogoRedraw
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

/** A picked certificate, ready to upload ([preparePick]), as iOS `StorageUploadPolicy.prepareFileData` for `.qualificationCertificate`. */
internal suspend fun prepareCertificate(
    picked: UploadSource,
    photoCheck: suspend (File) -> LogoPhotoCheck?,
    redraw: LogoRedraw,
    tooLarge: suspend () -> String?,
    check: suspend (UploadSource) -> UploadCheckResult,
): CertificatePick {
    val tooLargeWords = tooLarge
    val checks = object : PickChecks {
        override suspend fun photo(picked: UploadSource) = photoCheck(picked.file)
        override suspend fun tooLarge() = tooLargeWords()
        override suspend fun asUploaded(source: UploadSource) = check(source)
    }
    return when (val made = preparePick(picked, checks, redraw, noName = "certificate")) {
        is PreparedPick.Ready -> CertificatePick.Ready(made.source)
        is PreparedPick.Refused -> CertificatePick.Refused(made.message)
        PreparedPick.Unreadable -> CertificatePick.Unreadable
        PreparedPick.RulesUnavailable -> CertificatePick.RulesUnavailable
    }
}
