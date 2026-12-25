package us.projectplanner.android.ui.files

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.UploadSource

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
                val one = rememberAttachmentPicker(bring = {}, before = { _, _, _ -> true }, onPicked = { picked += it.fileName }, onFailed = {})
                val several = rememberAttachmentPicker(bring = {}, before = { _, _, _ -> true }, onPicked = { picked += it.fileName }, onFailed = {}, several = { it })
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

    /** A camera that takes a photo at once: it writes the file it was given and says so. */
    private val phoneWithCamera = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                rule.activity.contentResolver.openOutputStream(input as Uri)!!.use { it.write(byteArrayOf(-1, -40, -1, -32)) }
                dispatchResult(requestCode, Activity.RESULT_OK, Intent())
            }
        }
    }

    /** The phone is turned while the camera's photo is on its way: Android makes the page again, and the form still gets the photo. */
    @Test fun aPhotoOnItsWayWhenThePageGoesStillComes() {
        val turned = CompletableDeferred<Unit>()
        val form = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var waits = 0
        val coming = ComingFiles(form) { waits = it }
        val picked = mutableListOf<UploadSource>()
        var page by mutableStateOf(true)
        rule.setContent {
            if (page) CompositionLocalProvider(LocalActivityResultRegistryOwner provides phoneWithCamera) {
                val picker = rememberAttachmentPicker(
                    bring = { work -> coming.bring { wanted -> turned.await(); work(wanted) } },
                    before = { _, _, _ -> true }, onPicked = { picked += it }, onFailed = {},
                )
                TextButton(onClick = picker.camera) { Text("Camera") }
            }
        }
        rule.onNodeWithText("Camera").performClick()
        rule.runOnIdle { assertEquals("Save waits", 1, waits) }
        page = false
        rule.onNodeWithText("Camera").assertDoesNotExist()
        turned.complete(Unit)
        rule.waitUntil(5_000) { rule.runOnUiThread { waits == 0 } }
        rule.runOnIdle {
            assertEquals(1, picked.size)
            assertEquals(4L, picked.single().size())
        }
        form.cancel()
    }

    private fun UploadSource.size(): Long = file.length().also { file.delete() }
}
