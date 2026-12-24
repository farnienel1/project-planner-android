package us.projectplanner.android.ui.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ProfilePhotoOutcome
import us.projectplanner.android.data.ProfilePhotoSaving
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.ActionGate
import java.io.File

/** Known issue #810: a profile photo whose square was being chosen when Android closed the app. */
@RunWith(AndroidJUnit4::class)
class ProfilePhotoKeptTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private object Unused : ProfilePhotoSaving {
        override suspend fun gate(): ActionGate = ActionGate.RulesUnavailable
        override suspend fun checkPicked(file: File): ProfilePhotoOutcome? = null
        override suspend fun save(session: Session, jpeg: File, personId: String): ProfilePhotoOutcome = ProfilePhotoOutcome.RulesUnavailable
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
}
