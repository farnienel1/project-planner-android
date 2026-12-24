package us.projectplanner.android.ui.pay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.pay.claims.openClaimPhoto
import java.io.File

/** A claim photo drawn again: at the size asked for, the stamp's bar along the bottom, no location left (#71 (3)). */
@RunWith(AndroidJUnit4::class)
class ClaimEvidencePhotoDrawingTest {
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun red(width: Int, height: Int): File = File.createTempFile("claim", ".jpg", folder).apply {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(path).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "51/1,30/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            saveAttributes()
        }
    }

    @Test fun itIsDrawnAtTheSizeAskedForWithTheStampAndNoLocation() {
        val drawing = openClaimPhoto(red(800, 600))!!
        assertEquals(800 to 600, drawing.width to drawing.height)
        val made = File.createTempFile("made", ".jpg", folder).apply { writeBytes(drawing.jpeg(400, 0.85, "21 Dec 2026, 14:05", 1.0)!!) }
        drawing.close()
        val photo = BitmapFactory.decodeFile(made.path)
        assertEquals(400 to 300, photo.width to photo.height)
        // The photo is as it was above the bar, and dark under it (72% of the bar's colour over red).
        assertTrue(Color.red(photo.getPixel(200, 100)) > 220)
        assertTrue(Color.red(photo.getPixel(390, 298)) < 120)
        // White letters on the bar.
        val bar = (0 until 200).flatMap { x -> (280 until 299).map { y -> photo.getPixel(x, y) } }
        assertTrue(bar.any { Color.green(it) > 180 && Color.blue(it) > 180 })
        assertNull(ExifInterface(made.path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
    }

    @Test fun aFileThatIsNotAPhotoCannotBeOpened() {
        assertNull(openClaimPhoto(File.createTempFile("claim", ".jpg", folder).apply { writeText("not a photo") }))
    }
}
