package us.projectplanner.android.ui.startup

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.scrollIntoReach

/**
 * The three screens shown before the rule engine is ready (AppRoot, by `EngineState`): starting, the rules
 * not loading ("Couldn't load the rules — try again", also the session's `SessionGate.RulesUnavailable`), and a phone
 * whose WebView is too old to run them.
 */
@RunWith(AndroidJUnit4::class)
class StartupScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** As the iPhone, no words of its own; the screen reader is still told what the spinner is for. */
    @Test fun theStartPageIsASpinnerWithoutWordsThatTheScreenReaderCanSay() {
        rule.setContent { StartingScreen() }
        rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertIsDisplayed()
            .assertContentDescriptionEquals("Opening Project Planner")
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).assertDoesNotExist()
        rule.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test fun whenTheRulesDontLoadItSaysSoAndTryAgainRetries() {
        var retries = 0
        rule.setContent { EngineFailedScreen(onRetry = { retries++ }) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithText("Try again").assertIsDisplayed().assert(hasRole(Role.Button)).performClick()
        assertEquals(1, retries)
    }

    @Test fun anOldPhoneSaysWhatToUpdateAndOffersThePlayStore() {
        rule.setContent { UnsupportedPhoneScreen(onRetry = {}) }
        rule.onNodeWithText("This phone needs an update").assertIsDisplayed()
        rule.onNodeWithText("Project Planner needs a newer Android System WebView", substring = true).assertIsDisplayed()
        // Not pressed: it leaves the app for the Play Store.
        rule.onNodeWithText("Open the Play Store").assertIsDisplayed().assert(hasRole(Role.Button)).assertHasClickAction()
    }

    /** The WebView is updated while the app is still running behind the Play Store: coming back asks the phone again. */
    @Test fun anOldPhoneIsAskedAgainWhenThePageIsComeBackToAndByTryAgain() {
        var retries = 0
        rule.setContent { UnsupportedPhoneScreen(onRetry = { retries++ }) }
        rule.waitForIdle()
        assertEquals("not as it first shows, or it would show for ever", 0, retries)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(0, retries)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertEquals("once for coming back", 1, retries)
        rule.onNodeWithText("Try again").assertIsDisplayed().assert(hasRole(Role.Button)).performClick()
        assertEquals(2, retries)
    }

    @Test fun atTwiceTheFontSizeTryAgainCanStillBeReachedAndPressed() {
        var retries = 0
        rule.setContent { SmallPhoneLargeFont { EngineFailedScreen(onRetry = { retries++ }) } }
        rule.onNodeWithText("Try again").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, retries)
    }

    @Test fun atTwiceTheFontSizeThePlayStoreButtonAndTryAgainCanStillBeReached() {
        var retries = 0
        rule.setContent { SmallPhoneLargeFont { UnsupportedPhoneScreen(onRetry = { retries++ }) } }
        rule.onNodeWithText("Open the Play Store").scrollIntoReach().assertIsDisplayed().assertHasClickAction()
        rule.onNodeWithText("Try again").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, retries)
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
