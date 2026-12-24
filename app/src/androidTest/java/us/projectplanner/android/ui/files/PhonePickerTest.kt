package us.projectplanner.android.ui.files

import android.content.ActivityNotFoundException
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A phone with no app that opens a photo or file picker (its Files app switched off): the app says so and goes on. */
@RunWith(AndroidJUnit4::class)
class PhonePickerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var asked = 0

    /** What Android does there: `startActivityForResult` throws. */
    private val phoneWithoutPickers = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked++
                throw ActivityNotFoundException("no picker")
            }
        }
    }

    @Test fun choosingAPhotoOrFileNeverStopsTheApp() {
        val picked = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides phoneWithoutPickers) {
                val one = rememberAttachmentPicker(before = { _, _, _ -> true }, onPicked = { picked += it.fileName }, onFailed = {})
                val several = rememberAttachmentPicker(before = { _, _, _ -> true }, onPicked = { picked += it.fileName }, onFailed = {}, several = { it })
                Column {
                    TextButton(onClick = one.library) { Text("One photo") }
                    TextButton(onClick = one.files) { Text("One file") }
                    TextButton(onClick = several.library) { Text("Several photos") }
                    TextButton(onClick = several.files) { Text("Several files") }
                }
            }
        }
        for (button in listOf("One photo", "One file", "Several photos", "Several files")) {
            rule.onNodeWithText(button).performClick()
            rule.waitForIdle()
        }
        assertEquals("each button asked the phone", 4, asked)
        assertEquals(emptyList<String>(), picked)
        rule.onNodeWithText("One photo").assertExists()
    }
}
