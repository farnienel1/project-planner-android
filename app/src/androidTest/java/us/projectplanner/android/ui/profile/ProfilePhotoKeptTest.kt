package us.projectplanner.android.ui.profile

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.PhotoOwner
import us.projectplanner.android.data.ProfilePhotoOutcome
import us.projectplanner.android.data.ProfilePhotoSaving
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import java.io.File
import kotlin.coroutines.CoroutineContext

/** A profile photo while the page goes: its square being chosen when Android closed the app (known issue #810), or still being copied. */
@RunWith(AndroidJUnit4::class)
class ProfilePhotoKeptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object Unused : ProfilePhotoSaving {
        override suspend fun gate(): ActionGate = ActionGate.RulesUnavailable
        override suspend fun checkPicked(file: File): ProfilePhotoOutcome? = null
        override suspend fun save(session: Session, jpeg: File, owner: PhotoOwner): ProfilePhotoOutcome = ProfilePhotoOutcome.RulesUnavailable
    }

    @Test fun thePhotoComesBackToItsSquare() {
        val photo = File.createTempFile("profile", ".jpg", rule.activity.cacheDir).apply { writeText("a photo") }
        lateinit var now: ProfilePhotoChange
        val tester = StateRestorationTester(rule)
        tester.setContent {
            // A new one when the page is drawn anew, as in an app that was closed.
            val change = remember { ProfilePhotoChange(MainScope(), Unused) { null }.also { now = it } }
            rememberProfilePhotoSource(change)
        }
        rule.runOnIdle { now.crop(photo) }
        tester.emulateSavedInstanceStateRestore()
        rule.runOnIdle { assertEquals(photo, now.ui.value.cropping) }

        rule.runOnIdle { now.cancelCrop() }
        tester.emulateSavedInstanceStateRestore()
        rule.runOnIdle { assertNull("Cancel", now.ui.value.cropping) }
    }

    /** Work given to it waits for [go], then runs on the main thread. */
    private class Held : CoroutineDispatcher() {
        private val waiting = mutableListOf<Runnable>()
        @Volatile private var going = false
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (going) Dispatchers.Main.dispatch(context, block) else waiting += block
        }
        fun go() {
            going = true
            waiting.forEach { it.run() }
        }
    }

    /** A phone whose library gives [photo] at once. */
    private fun phoneWith(photo: File) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(photo)))
            }
        }
    }

    /** The phone is turned while a picked photo is copied: Android makes the page again, and the photo still comes. */
    @Test fun aLibraryPhotoOnItsWayWhenThePageGoesStillComes() {
        val picked = File.createTempFile("library", ".jpg", rule.activity.cacheDir).apply { writeText("a photo") }
        val held = Held()
        val change = ProfilePhotoChange(CoroutineScope(SupervisorJob() + held), Unused) { null }
        val phone = phoneWith(picked)
        var page by mutableStateOf(true)
        rule.setContent {
            if (page) CompositionLocalProvider(LocalActivityResultRegistryOwner provides phone) {
                TextButton(onClick = rememberProfilePhotoSource(change).library) { Text("Library") }
            }
        }
        rule.onNodeWithText("Library").performClick()
        rule.runOnIdle { assertNull("on its way", change.ui.value.cropping) }
        page = false
        rule.onNodeWithText("Library").assertDoesNotExist()
        rule.runOnUiThread { held.go() }
        rule.waitUntil(5_000) { change.ui.value.cropping != null }
        assertEquals("a photo", change.ui.value.cropping!!.readText())
        rule.runOnUiThread { change.close() }
        picked.delete()
    }

    @Test fun aPhotoGoneFromThePhoneIsSaid() {
        val photo = File.createTempFile("profile", ".jpg", rule.activity.cacheDir).apply { writeText("a photo") }
        lateinit var now: ProfilePhotoChange
        val tester = StateRestorationTester(rule)
        tester.setContent {
            val change = remember { ProfilePhotoChange(MainScope(), Unused) { null }.also { now = it } }
            rememberProfilePhotoSource(change)
            ProfilePhotoDialogs(change.ui.collectAsState().value, null, {}, {}, change::dismissAlert, "photo")
        }
        rule.runOnIdle { now.crop(photo) }
        // The page keeps where it is, not the photo: Android may clear the app's cache meanwhile.
        rule.runOnIdle { photo.delete() }
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("photo.message").assertTextEquals("The photo you picked is no longer on this phone, so nothing was changed. Choose it again.")
        rule.onNodeWithTag("photo.ok").performClick()
        rule.onNodeWithTag("photo.message").assertDoesNotExist()
    }

    @Test fun aPhotoGoneFromThePhoneIsSaidWholeUnderEachCondition() {
        rule.showUnderEachCondition(content = { ProfilePhotoDialogs(ProfilePhotoUi(alert = PhotoAlert.Gone), null, {}, {}, {}, "photo") }) { condition ->
            rule.onNodeWithTag("photo.message").assertIsDisplayed()
            rule.assertTextsNotCut("photo.message")
            if (condition.dark) rule.textOf("photo.message").assertStandsOutInDark()
            rule.onNodeWithTag("photo.ok").assertIsDisplayed()
        }
    }
}
