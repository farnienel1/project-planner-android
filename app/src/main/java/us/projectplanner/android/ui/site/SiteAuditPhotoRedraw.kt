package us.projectplanner.android.ui.site

import android.graphics.Bitmap
import android.graphics.Canvas
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec
import us.projectplanner.android.ui.pay.claims.drawPhotoStamp
import us.projectplanner.android.ui.profile.ProfilePhotoJpeg
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Draws the photo in [file] again as a site audit keeps it, a job's or (1.187.0) a personal one (iOS `SiteAuditMediaProcessor.preparedForUpload`, web
 * `prepareAuditPhoto`): a JPEG of [spec], turned upright, never enlarged, on white, with no location or other EXIF
 * ([ProfilePhotoJpeg.redraw]), and [stamp] (`siteAuditPhotoStampText`) in the bar along its foot that a claim's photo has
 * too, as the website's. [file] then holds the new photo. False when the phone cannot draw it: [file] is of no use
 * then. Runs on the caller's thread: call it off the main one.
 */
internal fun redrawSiteAuditPhoto(file: File, spec: SiteAuditPhotoSpec, stamp: String): Boolean {
    val photo = try {
        ProfilePhotoJpeg.redraw(file, spec.maxLongEdge)?.also { Canvas(it).drawPhotoStamp(it.width, it.height, stamp, scale = 1f) }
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
