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

/** A photo of a job's audit as it is kept (P131 (b)): the size asked for, upright, never enlarged, no location. */
@RunWith(AndroidJUnit4::class)
class SiteAuditPhotoRedrawTest {
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    private val spec = SiteAuditPhotoSpec(maxLongEdge = 1280, quality = 0.72)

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
        assertTrue(redrawSiteAuditPhoto(file, spec))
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

    /** Taken upright by a camera that stores it lying down: its left side is the top. */
    @Test fun aTurnedPhotoComesOutUpright() {
        val photo = redrawn(taken(2560, 1280, ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(640 to 1280, photo.width to photo.height)
        assertTrue("red on top", isRed(photo.getPixel(320, 100)))
        assertTrue("blue below", isBlue(photo.getPixel(320, 1180)))
    }

    @Test fun aFileThatIsNotAPhotoIsRefused() {
        assertFalse(redrawSiteAuditPhoto(File.createTempFile("audit", ".jpg", folder).apply { writeText("not a photo") }, spec))
    }
}
