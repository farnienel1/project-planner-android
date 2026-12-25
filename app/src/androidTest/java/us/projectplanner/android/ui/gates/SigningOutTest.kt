package us.projectplanner.android.ui.gates

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.ui.applock.LocalAppLockCovering

/** What stands over the page, and in its place, while somebody signs out (known issue 1080). */
@RunWith(AndroidJUnit4::class)
class SigningOutTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = rule.activity.getString(id)

    /** It says what is going on to TalkBack, and never stands over the app lock. */
    @Test fun thePageIsCoveredUnlessTheAppLockIsUp() {
        var locked by mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides locked) {
                Text("Settings")
                SigningOutCover()
            }
        }
        rule.onNodeWithTag("signingOut").assertIsDisplayed()
        rule.onNodeWithContentDescription(text(R.string.sign_out)).assertIsDisplayed()
        rule.runOnIdle { locked = true }
        rule.onNodeWithTag("signingOut").assertDoesNotExist()
    }

    /** Signing out from the lock said "Opening your organisation…". */
    @Test fun theMomentBeforeTheSignInPageDoesNotSayOpening() {
        rule.setContent { SigningOutScreen() }
        rule.onNodeWithContentDescription(text(R.string.sign_out)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.loading_account)).assertDoesNotExist()
    }
}
