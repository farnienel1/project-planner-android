package us.projectplanner.android.ui.startup

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.data.SignedInUser
import us.projectplanner.android.ui.OpeningAccount
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.scrollIntoReach
import us.projectplanner.android.ui.session.SessionUi
import us.projectplanner.android.ui.textOf

/**
 * The screens shown before the rule engine is ready (AppRoot, by `EngineState`) and before the session is: starting, opening
 * the organisation, the rules
 * not loading ("Couldn't load the rules — try again", also the session's `SessionGate.RulesUnavailable`), and a phone
 * whose WebView is too old to run them.
 */
@RunWith(AndroidJUnit4::class)
class StartupScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** As the iPhone, no words of its own; the screen reader is still told what the spinner is for. */
    @Test fun theStartPageIsASpinnerWithoutWordsThatTheScreenReaderCanSay() {
        rule.setContent { StartingScreen() }
        rule.onNodeWithTag("signInGround").assertIsDisplayed()
        rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertIsDisplayed()
            .assertContentDescriptionEquals("Opening Project Planner")
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).assertDoesNotExist()
        rule.onNodeWithText("Try again").assertDoesNotExist()
    }

    /** Between the start page and Home: the same dark ground in light mode too, and the spinner where it was. */
    @Test fun openingTheOrganisationStaysOnTheStartPagesGround() {
        var checking by mutableStateOf(false)
        rule.setContent { if (checking) CheckingScreen() else StartingScreen() }
        val spinner = hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)
        val before = rule.onNode(spinner).fetchSemanticsNode().boundsInRoot.center
        checking = true
        rule.waitForIdle()
        rule.onNodeWithTag("signInGround").assertIsDisplayed()
        rule.onNodeWithText("Opening your organisation…").assertIsDisplayed()
        val after = rule.onNode(spinner).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        assertEquals("the spinner, across", before.x, after.x, 2f)
        assertEquals("the spinner, down", before.y, after.y, 2f)
    }

    /** Opened again over a signed-in page (the terms accepted, "Try again"), which is pale, the page is pale too: it flashed dark. */
    @Test fun openingTheAccountAgainOverASignedInPageDoesNotFlashDark() {
        var ui by mutableStateOf<SessionUi>(SessionUi.Checking)
        rule.setContent { OpeningAccount(ui) }
        fun assertOpening(dark: Boolean) {
            rule.waitForIdle()
            rule.onNodeWithText("Opening your organisation…").assertIsDisplayed()
            rule.onNodeWithTag("signInGround").run { if (dark) assertIsDisplayed() else assertDoesNotExist() }
        }
        assertOpening(dark = true)
        ui = SessionUi.SignedIn(SignedInUser("u1", email = null, emailVerified = true), SessionGate.RulesUnavailable)
        rule.onNodeWithTag("opening").assertDoesNotExist()
        ui = SessionUi.Checking
        assertOpening(dark = false)
        // Signed out: the sign-in page is dark, and so is what follows it.
        ui = SessionUi.SignedOut
        rule.onNodeWithTag("opening").assertDoesNotExist()
        ui = SessionUi.Checking
        assertOpening(dark = true)
    }

    /** The phone turned meanwhile: still pale. Closed by Android and opened again, the app starts on the dark ground, as ever. */
    @Test fun aTurnedPhoneKeepsTheOpeningPagePaleAndAnAppOpenedAgainStartsDark() {
        var ui by mutableStateOf<SessionUi>(SessionUi.SignedIn(SignedInUser("u1", email = null, emailVerified = true), SessionGate.RulesUnavailable))
        var run = "first"
        val tester = StateRestorationTester(rule)
        tester.setContent { OpeningAccount(ui, run) }
        rule.waitForIdle()
        ui = SessionUi.Checking
        rule.onNodeWithTag("opening").assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("opening").assertIsDisplayed()
        rule.onNodeWithTag("signInGround").assertDoesNotExist()
        run = "second"
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("signInGround").assertIsDisplayed()
    }

    @Test fun atTwiceTheFontSizeTheOpeningWordsAreWhole() {
        rule.setContent { SmallPhoneLargeFont { CheckingScreen() } }
        rule.onNodeWithText("Opening your organisation…").assertIsDisplayed()
        rule.textOf("opening").assertTextNotCut()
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

    /**
     * The app draws under the phone's clock and buttons, so the page makes the room itself. Failed before: scrolled to the end,
     * "Try again" stood partly under Android's three buttons, which take 48.
     */
    @Test fun atTwiceTheFontSizeOnASmallPhoneTheMessageStandsClearOfTheThreeButtonsAndTheClock() {
        rule.setContent {
            val insets = with(LocalDensity.current) {
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24.dp.roundToPx(), 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48.dp.roundToPx()))
                    .build()
            }
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                Box(Modifier.size(SmallPhoneSize).testTag("phone")) {
                    DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) { UnsupportedPhoneScreen(onRetry = {}) }
                }
            }
        }
        val phone = rule.onNodeWithTag("phone").getUnclippedBoundsInRoot()
        val button = rule.onNodeWithText("Try again").scrollIntoReach().assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("the button ends at ${button.bottom}, the phone at ${phone.bottom}", button.bottom <= phone.bottom - 47.dp)
        val title = rule.onNodeWithText("This phone needs an update").scrollIntoReach().assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("the title starts at ${title.top}, the phone at ${phone.top}", title.top >= phone.top + 23.dp)
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
