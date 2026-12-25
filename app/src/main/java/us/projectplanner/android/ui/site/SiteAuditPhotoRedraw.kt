package us.projectplanner.android.ui.site

import android.graphics.Bitmap
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec
import us.projectplanner.android.ui.profile.ProfilePhotoJpeg
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Draws the photo in [file] again as a job's site audit keeps it (iOS `SiteAuditMediaProcessor.preparedForUpload`, web
 * `prepareAuditPhoto`): a JPEG of [spec], turned upright, never enlarged, on white, with no location or other EXIF
 * ([ProfilePhotoJpeg.redraw]). [file] then holds the new photo. False when the phone cannot draw it: [file] is of no use
 * then. Runs on the caller's thread: call it off the main one.
 */
internal fun redrawSiteAuditPhoto(file: File, spec: SiteAuditPhotoSpec): Boolean {
    val photo = try {
        ProfilePhotoJpeg.redraw(file, spec.maxLongEdge)
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    } ?: return false
    return try {
        val jpeg = ByteArrayOutputStream()
        val drawn = photo.compress(Bitmap.CompressFormat.JPEG, (spec.quality * 100).roundToInt(), jpeg)
        if (drawn) file.writeBytes(jpeg.toByteArray())
        drawn
    } catch (e: IOException) {
        false
    } catch (e: OutOfMemoryError) {
        false
    } finally {
        photo.recycle()
    }
}
