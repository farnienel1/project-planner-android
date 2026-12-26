package us.projectplanner.android.ui.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.LogoPhotoCheck
import us.projectplanner.android.data.PickChecks
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.orgsettings.PhoneLogoRedraw
import java.io.File

/**
 * Real photos with the place they were taken, through the phone's own redraw as every page that takes a photo makes it ready
 * ([preparePick] with [PhoneLogoRedraw]): what goes up says nothing of it, a HEIC's either. RULEBOOK §24.
 */
@RunWith(AndroidJUnit4::class)
class PickedPhotoPlaceTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "picked-photo-place-test").apply { mkdirs() }
    private val redraw = PhoneLogoRedraw({ folder }, shrinkPng = false)

    @After fun clean() {
        folder.deleteRecursively()
    }

    private fun checks(type: String, maxBytes: Long = 10_485_760) = object : PickChecks {
        override suspend fun photo(picked: UploadSource) = LogoPhotoCheck.Ready(type, maxBytes)
        override suspend fun tooLarge() = "Too large."
        override suspend fun asUploaded(source: UploadSource) = UploadCheckResult.Allowed(source.declaredType!!)
    }

    private fun taken(name: String, format: Bitmap.CompressFormat, width: Int = 800, height: Int = 600): UploadSource {
        val file = File(folder, name)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(20, 120, 200)) }
        file.outputStream().use { bitmap.compress(format, 95, it) }
        bitmap.recycle()
        ExifInterface(file.path).apply {
            setLatLong(51.5007, -0.1246)
            setAttribute(ExifInterface.TAG_MAKE, "TestCam")
            saveAttributes()
        }
        assertNotNull("the photo picked has a place", ExifInterface(file.path).latLong)
        return UploadSource(file, name, null, photo = true)
    }

    private fun prepared(picked: UploadSource, type: String, jpegOnly: Boolean = false) = runBlocking { preparePick(picked, checks(type), redraw, jpegOnly) }

    private fun assertNoPlace(ready: PreparedPick) {
        val file = (ready as PreparedPick.Ready).source.file
        val exif = ExifInterface(file.path)
        assertNull("no place is sent", exif.latLong)
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull("nor anything else the camera wrote", exif.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals("only the file to upload is left", listOf(file.name), folder.list()!!.toList())
    }

    private fun sizeOf(file: File) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }

    @Test fun aLargeJpegIsMadeSmallerWithoutItsPlace() {
        val ready = prepared(taken("Site.jpg", Bitmap.CompressFormat.JPEG, 4000, 3000), "image/jpeg")
        assertNoPlace(ready)
        val source = (ready as PreparedPick.Ready).source
        assertEquals("Site.jpg" to "image/jpeg", source.fileName to source.declaredType)
        assertEquals(Triple("image/jpeg", 2560, 1920), sizeOf(source.file).let { Triple(it.outMimeType, it.outWidth, it.outHeight) })
        assertTrue(source.file.length() <= 2_621_440)
    }

    @Test fun aPngStaysOneWithoutItsPlaceAndAVariationsIsAJpeg() {
        val png = prepared(taken("Plan.png", Bitmap.CompressFormat.PNG), "image/png")
        assertNoPlace(png)
        assertEquals("Plan.png", (png as PreparedPick.Ready).source.fileName)
        png.source.file.delete()
        val jpeg = prepared(taken("Plan.png", Bitmap.CompressFormat.PNG), "image/png", jpegOnly = true)
        assertNoPlace(jpeg)
        assertEquals("Plan.jpg" to "image/jpeg", (jpeg as PreparedPick.Ready).source.fileName to sizeOf(jpeg.source.file).outMimeType)
    }

    @Test fun aWebpGoesUpAsAJpegWithoutItsPlace() {
        @Suppress("DEPRECATION")
        val ready = prepared(taken("Site.webp", Bitmap.CompressFormat.WEBP), "image/webp")
        assertNoPlace(ready)
        assertEquals("Site.jpg", (ready as PreparedPick.Ready).source.fileName)
    }

    /** The HEIC [asset] made ready; null on a phone with no HEIC decoder, which refuses it: [unproven] is then said in the test's output. */
    private fun preparedHeic(asset: String, unproven: String): PreparedPick? {
        val file = File(folder, "Site.HEIC")
        InstrumentationRegistry.getInstrumentation().context.assets.open(asset).use { input -> file.outputStream().use { input.copyTo(it) } }
        val place = ExifInterface(file.path).latLong
        val ready = prepared(UploadSource(file, "Site.HEIC", "image/heic", photo = true), "image/heic")
        assertFalse("the photo as picked is gone from the app", file.exists())
        if (ready != PreparedPick.Unreadable) {
            assertNotNull("the photo picked has a place", place)
            return ready
        }
        println("NOT PROVEN HERE: this phone cannot read a HEIC, so it was refused. Not shown: $unproven.")
        return null
    }

    @Test fun aHeicGoesUpAsAJpegWithoutItsPlaceOrNotAtAll() {
        val ready = preparedHeic("logo/gps.heic", "a HEIC goes up without its place") ?: return
        assertNoPlace(ready)
        val source = (ready as PreparedPick.Ready).source
        assertEquals("Site.jpg", source.fileName)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), source.file.readBytes().copyOf(2))
    }

    /**
     * A HEIC as an iPhone held upright writes it: stored on its side (128 by 96, red left and blue right), the quarter turn in the
     * file's container (`irot`) and in its EXIF too. Turned once it is 96 by 128 with red on top; turned twice or not at all it lies.
     */
    @Test fun aHeicStoredSidewaysIsTurnedUprightOnce() {
        val ready = preparedHeic("logo/sideways.heic", "a HEIC stored sideways is turned upright once") ?: return
        assertNoPlace(ready)
        val file = (ready as PreparedPick.Ready).source.file
        assertEquals("nothing is left to turn", 0, ExifInterface(file.path).rotationDegrees)
        val photo = BitmapFactory.decodeFile(file.path)
        assertEquals("turned once", 96 to 128, photo.width to photo.height)
        val (top, bottom) = photo.getPixel(48, 10) to photo.getPixel(48, 118)
        assertTrue("red is on top", Color.red(top) > 200 && Color.blue(top) < 60)
        assertTrue("blue is at the foot", Color.blue(bottom) > 200 && Color.red(bottom) < 60)
    }

    @Test fun whatIsNoPhotoIsRefused() {
        val file = File(folder, "Site.heic").apply { writeText("not a photo") }
        assertEquals(PreparedPick.Unreadable, prepared(UploadSource(file, "Site.heic", "image/heic", photo = true), "image/heic"))
        assertTrue(folder.list()!!.isEmpty())
    }

    /** Several large photos of a variation, picked together from its page: drawn one after another, and all of them ready. */
    @Test fun severalLargePhotosTogetherAreAllMadeReady() {
        val photos = List(4) { taken("Site $it.jpg", Bitmap.CompressFormat.JPEG, 4000, 3000) }
        val ready = runBlocking { photos.map { async { preparePick(it, checks("image/jpeg"), redraw) } }.awaitAll() }
        assertEquals(4, ready.count { it is PreparedPick.Ready && ExifInterface(it.source.file.path).latLong == null })
        assertEquals(4, folder.list()!!.size)
    }
}
