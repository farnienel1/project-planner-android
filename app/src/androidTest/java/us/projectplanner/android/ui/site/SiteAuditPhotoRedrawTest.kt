package us.projectplanner.android.ui.site

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec
import java.io.File

/** A photo of a job's audit as it is kept (P131 (b), P700): the size asked for, upright, never enlarged, no location, its date at the foot. */
@RunWith(AndroidJUnit4::class)
class SiteAuditPhotoRedrawTest {
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    private val spec = SiteAuditPhotoSpec(maxLongEdge = 1280, quality = 0.72)
    private val stamp = "21 Dec 2026, 14:05"

    /** A photo with a red left half and a blue right half, taken with the phone turned as [orientation] says, with a location. */
    private fun taken(width: Int, height: Int, orientation: Int = ExifInterface.ORIENTATION_NORMAL): File = File.createTempFile("audit", ".jpg", folder).apply {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565).apply { eraseColor(Color.RED) }
        Canvas(bitmap).drawRect(width / 2f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.BLUE })
        outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        ExifInterface(path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "51/1,30/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            saveAttributes()
        }
    }

    private fun redrawn(file: File): Bitmap {
        assertTrue(redrawSiteAuditPhoto(file, spec, stamp))
        val options = BitmapFactory.Options()
        val photo = BitmapFactory.decodeFile(file.path, options)
        assertEquals("image/jpeg", options.outMimeType)
        val exif = ExifInterface(file.path)
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertEquals("nothing is left to turn", 0, exif.rotationDegrees)
        return photo
    }

    private fun isRed(color: Int) = Color.red(color) > 200 && Color.blue(color) < 60
    private fun isBlue(color: Int) = Color.blue(color) > 200 && Color.red(color) < 60

    @Test fun aLargePhotoIsMadeSmaller() {
        val file = taken(4000, 3000)
        val before = file.length()
        val photo = redrawn(file)
        assertEquals(1280 to 960, photo.width to photo.height)
        assertTrue(isRed(photo.getPixel(100, 480)) && isBlue(photo.getPixel(1180, 480)))
        assertTrue(file.length() < before)
    }

    @Test fun aSmallPhotoIsNotEnlarged() {
        val photo = redrawn(taken(800, 600))
        assertEquals(800 to 600, photo.width to photo.height)
    }

    /** Both audit PDFs (1.187.0, `SITE_AUDIT_PDF_PHOTO_SPEC`): a larger photo is drawn at that size and upright, a smaller one as it is. */
    @Test fun aPhotoInAPdfIsAtMostTheSizeAskedFor() {
        fun drawn(file: File, maxLongEdge: Int = 1280) = SiteAuditPdfFiles.decodeForReport(file, maxLongEdge)!!.let { it.width to it.height }
        assertEquals(1280 to 960, drawn(taken(4000, 3000)))
        assertEquals(960 to 1280, drawn(taken(4000, 3000, ExifInterface.ORIENTATION_ROTATE_90)))
        assertEquals(1600 to 1200, drawn(taken(4000, 3000), maxLongEdge = 1600))
        assertEquals(800 to 600, drawn(taken(800, 600)))
    }

    /** The PDF keeps every photo until it is written: half the memory for each, turned or not; a see-through logo keeps its colours. */
    @Test fun aPhotoInAPdfTakesHalfTheMemory() {
        for (orientation in listOf(ExifInterface.ORIENTATION_NORMAL, ExifInterface.ORIENTATION_ROTATE_90)) {
            val photo = SiteAuditPdfFiles.decodeForReport(taken(4000, 3000, orientation), 1280, Bitmap.Config.RGB_565)!!
            assertEquals(Bitmap.Config.RGB_565, photo.config)
            assertEquals(1280 * 960 * 2, photo.byteCount)
        }
        val logo = File.createTempFile("logo", ".png", folder)
        Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).let { b -> logo.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        assertEquals(0, Color.alpha(SiteAuditPdfFiles.decodeForReport(logo)!!.getPixel(5, 5)))
    }

    /** P700: light letters on a dark bar along the foot of the photo as it is kept, and the photo above it as it was. */
    @Test fun theDateIsAtTheFootOfThePhoto() {
        for (photo in listOf(redrawn(taken(4000, 3000)), redrawn(taken(3000, 4000, ExifInterface.ORIENTATION_ROTATE_90)))) {
            val (w, h) = photo.width to photo.height
            assertEquals(1280 to 960, w to h)
            // 72% of the bar's colour over red or blue, right to the edge: the letters end long before it.
            val corner = photo.getPixel(w - 5, h - 3)
            assertTrue("a dark bar", Color.red(corner) < 120 && Color.blue(corner) < 120)
            val bar = (0 until 200).flatMap { x -> (h - 20 until h - 1).map { y -> photo.getPixel(x, y) } }
            assertTrue("light letters", bar.any { Color.red(it) > 160 && Color.green(it) > 160 && Color.blue(it) > 160 })
            // Above the bar no letter and no shade.
            for (x in listOf(20, 100, 1180, 1260)) photo.getPixel(x, h - 60).let { assertTrue("the photo at $x", isRed(it) || isBlue(it)) }
        }
    }

    /** Taken upright by a camera that stores it lying down: its left side is the top. */
    @Test fun aTurnedPhotoComesOutUpright() {
        val photo = redrawn(taken(2560, 1280, ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(640 to 1280, photo.width to photo.height)
        assertTrue("red on top", isRed(photo.getPixel(320, 100)))
        assertTrue("blue below", isBlue(photo.getPixel(320, 1180)))
    }

    @Test fun aFileThatIsNotAPhotoIsRefused() {
        assertFalse(redrawSiteAuditPhoto(File.createTempFile("audit", ".jpg", folder).apply { writeText("not a photo") }, spec, stamp))
    }
}
