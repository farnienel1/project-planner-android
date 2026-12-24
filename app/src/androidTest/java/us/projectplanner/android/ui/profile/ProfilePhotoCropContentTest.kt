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
}
