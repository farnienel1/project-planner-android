@file:OptIn(ExperimentalTestApi::class)

package us.projectplanner.android.pictures

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import com.google.firebase.provider.FirebaseInitProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentProvider
import us.projectplanner.android.ui.settings.ThemeChoice
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.ProjectPlannerTheme
import java.io.File
import kotlin.math.abs

/** The screens with stored pictures (iOS `FixedSampleScreenSnapshotTests`); the name is the picture's file name. */
internal enum class PictureScreen(val file: String) {
    SignIn("signIn"),
    ResetPassword("resetPassword"),
    ChangePassword("changePassword"),
    HelpAndSupport("helpAndSupport"),
    HelpTopicProjects("helpTopicProjects"),
    PrivacyAndTerms("privacyAndTerms"),
    AppearanceSettings("appearanceSettings"),
    MyScheduleOptions("myScheduleOptions"),
    JobTypes("jobTypes"),
    Clients("clients"),
    NewClient("newClient"),
    AddJobType("addJobType"),
    AddUser("addUser"),
    VariationTracker("variationTracker"),
}

/** iOS `assertScreenModes`: light, dark, and accessibility-large text (here Android's largest setting, twice the usual size). */
internal enum class PictureLook(val file: String, val dark: Boolean, val fontScale: Float) {
    Light("light", dark = false, fontScale = 1f),
    Dark("dark", dark = true, fontScale = 1f),
    AccessibilityLarge("accessibilityLarge", dark = false, fontScale = 2f),
}

/** The pictures' phone: the iPhone's 390 x 844, two pixels to a point, in English (UK). */
internal const val PICTURE_PHONE = "en-rGB-w390dp-h844dp-notnight-xhdpi"
private const val PIXELS = 2

/**
 * Draws the app's own pages on a computer and compares them with the pictures in `app/src/test/pictures`
 * (docs/PICTURE_TESTS.md, iOS `SnapshotSupport.swift`). Gradle runs unit tests from `app/`, so both folders start there.
 */
internal class ScreenPictures(
    private val rule: ComposeTestRule,
    private val stored: File = STORED,
    private val report: File = File("build/reports/pictures"),
    private val record: Boolean = System.getProperty("pictures.record") == "true",
) {
    /** Compares [page] with its three stored pictures, or stores them when recording. A failure names every one that differs. */
    fun check(screen: PictureScreen, page: @Composable () -> Unit) {
        val wrong = PictureLook.entries.mapNotNull { look ->
            val name = "${screen.file}.${look.file}"
            val now = draw(look, page)
            if (record) null.also { now.writePng(File(stored, "$name.png")) } else problem(name, now)
        }
        if (wrong.isNotEmpty()) throw AssertionError(wrong.joinToString("\n"))
    }

    /** What is wrong with [now] next to the stored [name], in words; null when it is the same picture. */
    fun problem(name: String, now: Bitmap): String? {
        val file = File(stored, "$name.png")
        val old = if (file.isFile) BitmapFactory.decodeFile(file.path) else null
        val changed = old?.let { changedPixels(it, now) }
        if (changed != null && changed.size <= PIXELS_LET_OFF) return null
        now.writePng(File(report, "$name.new.png"))
        if (old == null) return "$name: there is no stored picture (${file.path}). $WHAT_NEXT"
        old.writePng(File(report, "$name.stored.png"))
        if (changed == null) return "$name: the picture is ${now.width} x ${now.height} and the stored one ${old.width} x ${old.height}. $WHAT_NEXT"
        difference(old, changed).writePng(File(report, "$name.difference.png"))
        return "$name: ${changed.size} pixels differ from the stored picture. $WHAT_NEXT"
    }

    /** [page] in the app's theme on the pictures' phone, whole and as it opens. */
    fun draw(look: PictureLook, page: @Composable () -> Unit): Bitmap {
        RuntimeEnvironment.setQualifiers(if (look.dark) "+night" else "+notnight")
        RuntimeEnvironment.setFontScale(look.fontScale)
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.WINDOW_ANIMATION_SCALE)
            .forEach { Settings.Global.putFloat(resolver, it, 0f) }
        PPAppearance.systemDark = look.dark
        PPAppearance.choice = if (look.dark) ThemeChoice.Dark else ThemeChoice.Light
        // Where the phone draws its clock and its home bar: the page keeps clear of both.
        val bars = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24 * PIXELS, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 24 * PIXELS))
            .build()
        try {
            return ActivityScenario.launch(ComponentActivity::class.java).use { opened ->
                var picture: Bitmap? = null
                opened.onActivity { activity ->
                    activity.setContent { DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) { ProjectPlannerTheme(page) } }
                }
                rule.waitForIdle()
                opened.onActivity { picture = it.picture() }
                checkNotNull(picture)
            }
        } finally {
            PPAppearance.choice = ThemeChoice.DEFAULT
            PPAppearance.systemDark = false
        }
    }

    private fun ComponentActivity.picture(): Bitmap {
        val picture = Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888)
        var copied: Int? = null
        PixelCopy.request(window, picture, { copied = it }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the page was copied", PixelCopy.SUCCESS, copied)
        assertEquals("the whole phone", 390 * PIXELS to 844 * PIXELS, picture.width to picture.height)
        // Nothing shows through a phone's screen: a 24-bit file.
        picture.setHasAlpha(false)
        return picture
    }

    companion object {
        val STORED = File("src/test/pictures")

        /** Two computers may round a colour one step apart; an eye sees nothing below this (out of 255). */
        const val COLOUR_LET_OFF = 3

        /** Edges of letters may round further than that on another computer, in a handful of places. A changed letter is far more. */
        const val PIXELS_LET_OFF = 8

        private const val WHAT_NEXT = "See app/build/reports/pictures and docs/PICTURE_TESTS.md."

        /** Where the two differ by more than [COLOUR_LET_OFF]; null when they are not the same size. */
        fun changedPixels(old: Bitmap, now: Bitmap): List<Int>? {
            if (old.width != now.width || old.height != now.height) return null
            val a = old.pixels()
            val b = now.pixels()
            return a.indices.filter { i -> listOf(16, 8, 0).any { abs((a[i] shr it and 0xFF) - (b[i] shr it and 0xFF)) > COLOUR_LET_OFF } }
        }

        /** The stored picture, faint, with every changed pixel in red. */
        private fun difference(old: Bitmap, changed: List<Int>): Bitmap {
            val pixels = old.pixels()
            for (i in pixels.indices) {
                val grey = listOf(16, 8, 0).sumOf { pixels[i] shr it and 0xFF } / 3
                val faint = 170 + grey / 3
                pixels[i] = (0xFF shl 24) or (faint shl 16) or (faint shl 8) or faint
            }
            changed.forEach { pixels[it] = 0xFFE00000.toInt() }
            return Bitmap.createBitmap(pixels, old.width, old.height, Bitmap.Config.ARGB_8888).also { it.setHasAlpha(false) }
        }

        private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

        fun Bitmap.writePng(file: File) {
            file.parentFile?.mkdirs()
            file.outputStream().use { assertTrue(compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}

/** The pages here use no Firebase, so it is never started: a picture can never reach the live project. */
@Implements(FirebaseInitProvider::class)
class ShadowNoFirebase : ShadowContentProvider() {
    @Implementation fun onCreate(): Boolean = false
}
