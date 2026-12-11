package us.projectplanner.android.ui.pay.claims

import androidx.exifinterface.media.ExifInterface
import java.io.File

/** What [stripPhotoLocation] came to for one picked file. */
enum class LocationStrip {
    /** The copy carries no location (none was there, or it was removed and the saved file checked). */
    Clean,

    /**
     * A type ExifInterface cannot rewrite (HEIC / HEIF, a PDF): the file is left as it is and uploaded as documented
     * (known issue #71).
     */
    NotRewritable,

    /** A JPEG, PNG or WebP whose location could not be removed (or was still there after saving): never uploaded. */
    Failed,
}

/** The types ExifInterface can rewrite (`saveAttributes`: JPEG, PNG and WebP only). A platform limit, not a rule. */
private val REWRITABLE_TYPES = setOf("image/jpeg", "image/png", "image/webp")

/** The location in one photo file, as ExifInterface sees it. A seam so the steps can be tested without Android. */
interface PhotoLocationTags {
    /** True when the file names where it was taken (an EXIF `GPS…` tag, or a GPS field in its XMP). */
    fun hasLocation(): Boolean

    /** Removes the location and saves the file. Throws when it cannot. */
    fun removeLocation()
}

/**
 * Removes the location from the photo copy [file] before it is uploaded, so no stored claim photo carries where it was
 * taken. iOS gets the same outcome by redrawing the photo as JPEG (`ClaimEvidenceEditor`), web by redrawing it
 * (`lib/security/stripPhotoLocation.ts`); Android keeps the picked bytes (wave 5 plan, P92 interim) and only takes the
 * location out: every EXIF `GPS…` tag, and the XMP packet when it has a GPS field (ExifInterface removes XMP whole; it
 * cannot edit inside it).
 *
 * [contentType] is the type the rulebook read from the bytes (`uploadAllowed`). Only JPEG, PNG and WebP can be
 * rewritten; any other type is [LocationStrip.NotRewritable] and left untouched. For a rewritable type, a file that
 * cannot be read, saved, or still has a location when read again is [LocationStrip.Failed]: the caller refuses it.
 * Runs file I/O: call it off the main thread.
 */
fun stripPhotoLocation(
    file: File,
    contentType: String,
    open: (File) -> PhotoLocationTags = ::ExifPhotoLocationTags,
): LocationStrip {
    if (contentType !in REWRITABLE_TYPES) return LocationStrip.NotRewritable
    return try {
        if (!open(file).hasLocation()) return LocationStrip.Clean
        open(file).removeLocation()
        // Read the saved file again: anything ExifInterface left (e.g. XMP it could not drop) refuses the photo.
        if (open(file).hasLocation()) LocationStrip.Failed else LocationStrip.Clean
    } catch (e: Exception) {
        LocationStrip.Failed
    }
}

/** [PhotoLocationTags] on androidx ExifInterface. */
private class ExifPhotoLocationTags(file: File) : PhotoLocationTags {
    private val exif = ExifInterface(file.path)

    override fun hasLocation(): Boolean = GPS_TAGS.any { exif.getAttribute(it) != null } || xmpHasLocation()

    override fun removeLocation() {
        GPS_TAGS.filter { exif.getAttribute(it) != null }.forEach { exif.setAttribute(it, null) }
        if (xmpHasLocation()) exif.setAttribute(ExifInterface.TAG_XMP, null)
        exif.saveAttributes()
    }

    /** XMP GPS fields are `exif:GPSLatitude`, `exifEX:GPS…` and the like (as attributes or elements). */
    private fun xmpHasLocation(): Boolean =
        exif.getAttributeBytes(ExifInterface.TAG_XMP)?.toString(Charsets.UTF_8)?.contains(":GPS") == true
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
