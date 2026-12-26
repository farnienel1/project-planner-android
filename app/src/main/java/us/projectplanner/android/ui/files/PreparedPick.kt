package us.projectplanner.android.ui.files

import us.projectplanner.android.data.LogoPhotoCheck
import us.projectplanner.android.data.PickChecks
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.LogoRedrawResult
import us.projectplanner.android.ui.profile.OTHER_PHOTO_REDRAW
import java.io.File

/** What a picked file came to ([preparePick]). */
sealed interface PreparedPick {
    /** The file to upload, of [contentType]: a photo's redraw, or a PDF as picked. */
    data class Ready(val source: UploadSource, val contentType: String) : PreparedPick

    /** The rulebook's words. */
    data class Refused(val message: String) : PreparedPick

    /** The phone cannot read or redraw the photo (`upload_photo_unreadable`): it is never uploaded as picked. */
    data object Unreadable : PreparedPick
    data object RulesUnavailable : PreparedPick
}

private const val PNG = "image/png"
private const val JPEG = "image/jpeg"

/**
 * A picked file, ready to upload, as iOS `StorageUploadPolicy.prepareFileData`. A photo is drawn again ([redraw]: upright, at
 * most 2560 px, about 2.5 MB), so nothing the camera wrote goes with it, where it was taken first of all; a HEIC's either
 * (RULEBOOK §24). A PNG stays a PNG when it fits, unless [jpegOnly]; every other photo becomes a JPEG, and its name follows.
 * Only then is it checked against the kind's cap ([PickChecks.asUploaded]). A PDF goes as it is. A photo that cannot be
 * redrawn is refused, whatever the checks say of it.
 *
 * The app's copy [picked] is deleted unless it is the file to upload, or [keepUnanswered] and the rulebook gave no answer.
 */
internal suspend fun preparePick(
    picked: UploadSource,
    checks: PickChecks,
    redraw: LogoRedraw,
    jpegOnly: Boolean = false,
    keepUnanswered: Boolean = false,
    noName: String = "photo",
): PreparedPick {
    var made: File? = null
    var kept: File? = null
    try {
        val photo = when (val photo = checks.photo(picked)) {
            is LogoPhotoCheck.Refused -> return PreparedPick.Refused(photo.message)
            LogoPhotoCheck.RulesUnavailable -> return PreparedPick.RulesUnavailable.also { if (keepUnanswered) kept = picked.file }
            is LogoPhotoCheck.Ready -> photo
            null -> null
        }
        val source = if (photo == null) picked else {
            var drawn: LogoRedrawResult = LogoRedrawResult.TooLarge
            if (photo.sourceType == PNG && !jpegOnly) drawn = redraw.redraw(picked.file, PNG, minOf(photo.maxBytes, OTHER_PHOTO_REDRAW.targetBytes))
            if (drawn == LogoRedrawResult.TooLarge) drawn = redraw.redraw(picked.file, JPEG, photo.maxBytes)
            when (drawn) {
                is LogoRedrawResult.Ready -> drawn.source.let {
                    made = it.file
                    it.copy(fileName = redrawnName(picked.fileName, png = it.declaredType == PNG, noName), takenAtMs = picked.takenAtMs)
                }
                LogoRedrawResult.TooLarge -> return checks.tooLarge()?.let { PreparedPick.Refused(it) }
                    ?: PreparedPick.RulesUnavailable.also { if (keepUnanswered) kept = picked.file }
                LogoRedrawResult.Failed -> return PreparedPick.Unreadable
            }
        }
        return when (val checked = checks.asUploaded(source)) {
            is UploadCheckResult.Allowed ->
                // Never a photo as it was picked, however it was read the first time.
                if (made == null && checked.contentType.startsWith("image/")) PreparedPick.Unreadable
                else PreparedPick.Ready(source, checked.contentType).also { kept = source.file }
            is UploadCheckResult.Refused -> PreparedPick.Refused(checked.message)
            UploadCheckResult.RulesUnavailable -> PreparedPick.RulesUnavailable.also { if (keepUnanswered) kept = picked.file }
        }
    } finally {
        listOfNotNull(picked.file, made).filter { it != kept }.forEach { it.delete() }
    }
}

/** [name] with the ending of what the photo now is, as iOS `subcontractorDocumentDisplayName`: one that is right already is left alone. */
private fun redrawnName(name: String, png: Boolean, noName: String): String {
    val right = if (png) setOf("png") else setOf("jpg", "jpeg")
    if (name.substringAfterLast('.', "").lowercase() in right && name.substringBeforeLast('.').isNotBlank()) return name
    return name.substringBeforeLast('.').ifBlank { noName } + if (png) ".png" else ".jpg"
}
