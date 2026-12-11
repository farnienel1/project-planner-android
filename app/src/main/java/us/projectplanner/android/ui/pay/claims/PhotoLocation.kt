package us.projectplanner.android.ui.pay.claims

import androidx.exifinterface.media.ExifInterface
import java.io.File

/**
 * Removes the location tags (every `GPS…` EXIF tag) from the photo copy [file] before it is checked and uploaded, so no
 * stored claim photo carries where it was taken. iOS gets the same outcome by redrawing the photo as JPEG
 * (`ClaimEvidenceEditor`), web by redrawing it (`lib/security/stripPhotoLocation.ts`); Android keeps the picked bytes
 * (wave 5 plan, P92 interim) and only takes the tags out.
 *
 * ExifInterface can rewrite JPEG, PNG and WebP. Other photos (HEIC) are left as they are: false (known issue #71).
 * Runs file I/O: call it off the main thread.
 */
fun stripPhotoLocation(file: File): Boolean = try {
    val exif = ExifInterface(file.path)
    val present = GPS_TAGS.filter { exif.getAttribute(it) != null }
    if (present.isNotEmpty()) {
        present.forEach { exif.setAttribute(it, null) }
        exif.saveAttributes()
    }
    true
} catch (e: Exception) {
    false
}

/** The EXIF GPS IFD's tags (EXIF 2.32 §4.6.6), as ExifInterface names them. */
private val GPS_TAGS = listOf(
    "GPSVersionID", "GPSLatitudeRef", "GPSLatitude", "GPSLongitudeRef", "GPSLongitude", "GPSAltitudeRef", "GPSAltitude",
    "GPSTimeStamp", "GPSSatellites", "GPSStatus", "GPSMeasureMode", "GPSDOP", "GPSSpeedRef", "GPSSpeed", "GPSTrackRef",
    "GPSTrack", "GPSImgDirectionRef", "GPSImgDirection", "GPSMapDatum", "GPSDestLatitudeRef", "GPSDestLatitude",
    "GPSDestLongitudeRef", "GPSDestLongitude", "GPSDestBearingRef", "GPSDestBearing", "GPSDestDistanceRef",
    "GPSDestDistance", "GPSProcessingMethod", "GPSAreaInformation", "GPSDateStamp", "GPSDifferential",
    "GPSHPositioningError",
)
