package us.projectplanner.android.ui.profile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.StateRestorationTester

/** Choosing the square of a profile photo (iOS's picker with `allowsEditing`): moved, chosen, cut and left. */
@RunWith(AndroidJUnit4::class)
class ProfilePhotoCropContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** 400 by 200: the left half red, the right half blue. */
    private fun picture(): Bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.drawColor(Color.BLUE)
        canvas.drawRect(0f, 0f, 200f, 200f, Paint().apply { color = Color.RED })
    }

    @Test fun draggingMovesThePhotoBehindTheSquare() {
        val chosen = mutableListOf<PhotoSquare>()
        val image = picture().asImageBitmap()
        rule.setContent { ProfilePhotoCropContent(image, onCancel = {}, onChoose = { chosen += it }) }
        rule.onNodeWithTag("profilePhoto.crop.choose").performClick()
        assertEquals("untouched: the middle", Triple(100, 0, 200), chosen.single().pixels(400, 200))
        repeat(3) { rule.onNodeWithTag("profilePhoto.crop.picture").performTouchInput { swipeRight() } }
        rule.onNodeWithTag("profilePhoto.crop.choose").performClick()
        assertEquals("dragged right as far as it goes: the left edge", Triple(0, 0, 200), chosen.last().pixels(400, 200))
    }

    /** Known issue #980: the phone is turned, the photo is read again, and the square stays where it was moved to. */
    @Test fun theSquareStaysWhenThePhoneIsTurned() {
        val chosen = mutableListOf<PhotoSquare>()
        val turn = StateRestorationTester(rule)
        turn.setContent {
            var image by remember { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(Unit) { image = picture().asImageBitmap() }
            ProfilePhotoCropContent(image, onCancel = {}, onChoose = { chosen += it })
        }
        rule.waitForIdle()
        repeat(3) { rule.onNodeWithTag("profilePhoto.crop.picture").performTouchInput { swipeRight() } }
        turn.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("profilePhoto.crop.choose").performClick()
        assertEquals(Triple(0, 0, 200), chosen.single().pixels(400, 200))
    }

    /** The other side up gives the picture another size: the same part of the photo is in the square. */
    @Test fun theSameSquareInAFrameOfAnotherSize() {
        val moved = PhotoFraming.centred(400, 200, 100f).moved(20f, 0f, 2f, 50f, 50f)
        val turned = moved.at(300f)
        assertEquals(moved.square.pixels(400, 200), turned.square.pixels(400, 200))
        assertEquals(300f, turned.frame)
    }

    @Test fun chooseWaitsForThePhotoAndCancelDoesNot() {
        var cancels = 0
        rule.setContent { ProfilePhotoCropContent(null, onCancel = { cancels++ }, onChoose = {}) }
        rule.onNodeWithTag("profilePhoto.crop.loading").assertIsDisplayed()
        rule.onNodeWithTag("profilePhoto.crop.choose").assertIsNotEnabled()
        rule.onNodeWithTag("profilePhoto.crop.cancel").performClick()
        assertEquals(1, cancels)
    }

    @Test fun staysUsableUnderEachCondition() {
        var chosen = 0
        val image = picture().asImageBitmap()
        rule.showUnderEachCondition(content = { ProfilePhotoCropContent(image, onCancel = {}, onChoose = { chosen++ }) }) {
            rule.onNodeWithTag("profilePhoto.crop.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("profilePhoto.crop.cancel").assertUsable()
            rule.onNodeWithTag("profilePhoto.crop.choose").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, chosen)
    }

    /** What is sent is the square chosen, not the whole photo. */
    @Test fun onlyTheSquareIsSent() {
        val folder = ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir
        val file = File(folder, "crop-test.png")
        try {
            file.outputStream().use { picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
            val sent = ProfilePhotoJpeg.prepare(file, maxBytes = 2_000_000, numbers = OTHER_PHOTO_REDRAW, square = PhotoSquare(0.5f, 0f, 1f)) as ProfilePhotoFit.Result.Fits
            val drawn = BitmapFactory.decodeByteArray(sent.bytes, 0, sent.bytes.size)
            assertEquals(200 to 200, drawn.width to drawn.height)
            val middle = drawn.getPixel(100, 100)
            assertTrue("the blue half", Color.blue(middle) > 200 && Color.red(middle) < 60)
        } finally {
            file.delete()
        }
    }

    /**
     * A zoomed square of a large photo is cut from the photo as it was picked, at most 512 px: with 512 px of the whole photo
     * first, a fifth of it would be 77 px. [turned] is a phone's upright photo, stored on its side.
     */
    @Test fun aZoomedSquareOfALargePhotoStaysSharp() {
        val folder = ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir
        val numbers = OTHER_PHOTO_REDRAW.copy(maxLongEdge = 512)
        val file = File(folder, "crop-large.jpg")
        // Red, but for the last tenth of its width and height: blue, in the corner that is bottom right as stored.
        val large = Bitmap.createBitmap(3000, 4000, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply { drawColor(Color.RED); drawRect(2400f, 3400f, 3000f, 4000f, Paint().apply { color = Color.BLUE }) }
        }
        try {
            for (turned in listOf(false, true)) {
                file.outputStream().use { large.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                if (turned) ExifInterface(file.path).apply { setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString()); saveAttributes() }
                // The stored bottom right corner is the bottom left one of a photo turned 90 degrees.
                val square = if (turned) PhotoSquare(0f, 0.8f, 0.2f) else PhotoSquare(0.8f, 0.85f, 0.2f)
                val sent = ProfilePhotoJpeg.prepare(file, maxBytes = 2_000_000, numbers = numbers, square = square) as ProfilePhotoFit.Result.Fits
                val drawn = BitmapFactory.decodeByteArray(sent.bytes, 0, sent.bytes.size)
                assertEquals("turned: $turned", 512 to 512, drawn.width to drawn.height)
                val middle = drawn.getPixel(256, 256)
                assertTrue("the corner chosen, turned: $turned", Color.blue(middle) > 200 && Color.red(middle) < 60)
            }
            // A square smaller than that is not enlarged, and the whole of a large photo is 512 px on its long edge.
            val small = ProfilePhotoJpeg.prepare(file, 2_000_000, numbers.copy(maxLongEdge = 1000), PhotoSquare(0f, 0.8f, 0.2f)) as ProfilePhotoFit.Result.Fits
            assertEquals(600, BitmapFactory.decodeByteArray(small.bytes, 0, small.bytes.size).width)
            val whole = ProfilePhotoJpeg.redraw(file, 512)!!
            assertEquals(512 to 384, whole.width to whole.height)
        } finally {
            large.recycle()
            file.delete()
        }
    }
}
