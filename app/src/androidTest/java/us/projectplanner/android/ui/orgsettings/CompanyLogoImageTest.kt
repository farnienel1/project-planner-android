package us.projectplanner.android.ui.orgsettings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.profile.ProfilePhotoJpeg
import java.io.File

/**
 * Review of #353 (1): the bytes a logo photo is uploaded as ([CompanyLogoImage], the file the page keeps and the editor
 * sends unchanged) carry no location or other metadata, as RULEBOOK §24 states: redrawn, at most 2560 px on the long
 * edge, a JPEG kept as JPEG and anything else (PNG, HEIC) made a PNG. A HEIC is redrawn or refused, never sent as picked.
 */
@RunWith(AndroidJUnit4::class)
class CompanyLogoImageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "company-logo-image-test").apply { mkdirs() }
    private val cap = 5L * 1024 * 1024

    @After fun clean() {
        folder.deleteRecursively()
    }

    private fun photo(format: Bitmap.CompressFormat, name: String, width: Int = 800, height: Int = 600, alpha: Boolean = false): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(if (alpha) Color.TRANSPARENT else Color.rgb(20, 120, 200))
        for (x in 0 until width / 2) for (y in 0 until height / 2) bitmap.setPixel(x + width / 4, y + height / 4, Color.rgb(240, 200, 30))
        val file = File(folder, name)
        file.outputStream().use { bitmap.compress(format, 90, it) }
        bitmap.recycle()
        return file
    }

    /** [file] with a GPS position and a camera name written into its EXIF, read back to be sure it is there. */
    private fun located(file: File): File {
        ExifInterface(file.path).apply {
            setLatLong(51.5007, -0.1246)
            setAttribute(ExifInterface.TAG_MAKE, "TestCam")
            saveAttributes()
        }
        assertNotNull("the test photo has a location", ExifInterface(file.path).latLong)
        return file
    }

    private fun assertNoMetadata(file: File) {
        val exif = ExifInterface(file.path)
        assertNull("no location is sent", exif.latLong)
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull("no other metadata is sent", exif.getAttribute(ExifInterface.TAG_MAKE))
    }

    private fun head(file: File, n: Int): ByteArray = file.inputStream().use { input ->
        val buffer = ByteArray(n)
        var read = 0
        while (read < n) {
            val got = input.read(buffer, read, n - read)
            if (got < 0) break
            read += got
        }
        buffer.copyOf(read)
    }

    private val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)

    @Test fun aJpegWithALocationIsSentAsAJpegWithout() {
        val picked = located(photo(Bitmap.CompressFormat.JPEG, "IMG_0001.jpg"))
        val ready = CompanyLogoImage.prepare(picked, "image/jpeg", cap, folder) as LogoRedrawResult.Ready
        assertEquals("image/jpeg", ready.source.declaredType)
        assertEquals("logo.jpg", ready.source.fileName)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), head(ready.source.file, 2))
        assertNoMetadata(ready.source.file)
        assertTrue(ready.source.file.length() <= cap)
    }

    @Test fun aPngWithALocationIsSentAsAPngWithoutKeepingItsTransparency() {
        val picked = located(photo(Bitmap.CompressFormat.PNG, "logo.png", alpha = true))
        val ready = CompanyLogoImage.prepare(picked, "image/png", cap, folder) as LogoRedrawResult.Ready
        assertEquals("logo.png", ready.source.fileName)
        assertArrayEquals(pngSignature, head(ready.source.file, 4))
        assertNoMetadata(ready.source.file)
        val drawn = BitmapFactory.decodeFile(ready.source.file.path)
        assertEquals("a logo is never drawn on white", 0, Color.alpha(drawn.getPixel(0, 0)))
    }

    @Test fun aLargePhotoIsScaledToTheRulebooksLongEdge() {
        val picked = photo(Bitmap.CompressFormat.JPEG, "wide.jpg", width = 3200, height = 1600)
        val ready = CompanyLogoImage.prepare(picked, "image/jpeg", cap, folder) as LogoRedrawResult.Ready
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(ready.source.file.path, bounds)
        assertTrue("${bounds.outWidth} × ${bounds.outHeight}", maxOf(bounds.outWidth, bounds.outHeight) <= 2560)
    }

    @Test fun aHeicWithALocationIsRedrawnAsAPngOrRefusedNeverSentAsPicked() {
        val picked = File(folder, "IMG_0002.HEIC")
        InstrumentationRegistry.getInstrumentation().context.assets.open("logo/gps.heic").use { input ->
            picked.outputStream().use { input.copyTo(it) }
        }
        when (val result = CompanyLogoImage.prepare(picked, "image/heic", cap, folder)) {
            is LogoRedrawResult.Ready -> {
                assertEquals("logo.png", result.source.fileName)
                assertArrayEquals(pngSignature, head(result.source.file, 4))
                assertNoMetadata(result.source.file)
            }
            // A phone with no HEIC decoder: refused, which the page words with `COMPANY_LOGO_COPY.previewFailed`
            LogoRedrawResult.Failed -> Unit
            LogoRedrawResult.TooLarge -> fail("a 96 × 64 logo is not too large")
        }
    }

    /**
     * Second review of #353: a photo taken sideways (stored 800 × 600, its EXIF saying "turn 90° clockwise") comes out
     * upright. One redraw ([ProfilePhotoJpeg.redraw]) serves the logo and the profile photo, so both are checked.
     */
    @Test fun aRotatedPhotoComesOutUpright() {
        val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        for (x in 0 until 120) for (y in 0 until 120) bitmap.setPixel(x, y, Color.RED)
        val picked = File(folder, "sideways.jpg")
        picked.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        ExifInterface(picked.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val logo = CompanyLogoImage.prepare(picked, "image/jpeg", cap, folder) as LogoRedrawResult.Ready
        // A JPEG with no EXIF reads as "0" (undefined), not null: ExifInterface fills that in itself.
        val turn = ExifInterface(logo.source.file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        assertEquals("the turn is drawn in, not carried", ExifInterface.ORIENTATION_UNDEFINED, turn)
        assertUpright("logo", BitmapFactory.decodeFile(logo.source.file.path))
        val profile = ProfilePhotoJpeg.redraw(picked, maxDimension = 2560)!!
        assertUpright("profile photo", profile)
        profile.recycle()
    }

    /** Turned 90° clockwise: 600 × 800, the red corner now top right. */
    private fun assertUpright(what: String, drawn: Bitmap) {
        assertEquals(what, 600 to 800, drawn.width to drawn.height)
        val corner = drawn.getPixel(drawn.width - 30, 30)
        assertTrue("$what: red at the top right", Color.red(corner) > 180 && Color.blue(corner) < 90)
        val other = drawn.getPixel(30, 30)
        assertTrue("$what: blue at the top left", Color.blue(other) > 180 && Color.red(other) < 90)
    }

    @Test fun aFileThatIsNotAPictureIsRefused() {
        val picked = File(folder, "not-a-photo.png").apply { writeText("<svg xmlns='http://www.w3.org/2000/svg'/>") }
        assertEquals(LogoRedrawResult.Failed, CompanyLogoImage.prepare(picked, null, cap, folder))
    }

}
