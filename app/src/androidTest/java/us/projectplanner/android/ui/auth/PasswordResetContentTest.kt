package us.projectplanner.android.ui.auth

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.scrollIntoReach
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * The password reset page (iOS `PasswordResetView`) for fixed states: no view model and no Firebase. The states are
 * the form, sending, a form or Firebase error, the rules not loading (offline with no engine), and "Check your email".
 */
@RunWith(AndroidJUnit4::class)
class PasswordResetContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private class Calls {
        val typed = mutableListOf<String>()
        var sends = 0
        var closes = 0
    }

    private fun show(ui: ResetUi, email: String = "sam@example.com", largeFont: Boolean = false): Calls {
        val calls = Calls()
        rule.setContentWithoutKeyboard {
            val content = @Composable {
                PasswordResetContent(ui, email, onEmailChange = { calls.typed += it }, onSend = { calls.sends++ }, onClose = { calls.closes++ })
            }
            if (largeFont) SmallPhoneLargeFont(content) else content()
        }
        return calls
    }

    @Test fun theFormShowsTheTitleTheEmailAndSend() {
        show(ResetUi())
        rule.onNodeWithTag("passwordReset.navTitle").assertIsDisplayed().assertTextContains("Reset Password")
        rule.onNodeWithTag("passwordReset.title").assertIsDisplayed().assertTextContains("Reset Password")
        // The whole sentence: it names no sender, because the email is the website's own and not Firebase's.
        rule.onNodeWithText("Enter your email and we’ll send a reset link. Check spam if you don’t see it.").assertIsDisplayed()
        rule.onNodeWithTag("passwordReset.emailAddress").assertIsDisplayed().assertTextContains("sam@example.com")
        rule.onNodeWithTag("passwordReset.sendResetLink").assertIsDisplayed().assertIsEnabled().assert(hasRole(Role.Button))
            .assertTextContains("Send Reset Link")
        rule.onNodeWithTag("passwordReset.error").assertDoesNotExist()
        rule.onNodeWithTag("passwordReset.sending").assertDoesNotExist()
        rule.onNodeWithTag("passwordReset.checkYourEmail").assertDoesNotExist()
    }

    @Test fun anEmptyFieldShowsItsPlaceholder() {
        show(ResetUi(), email = "")
        rule.onNodeWithText("Email Address").assertIsDisplayed()
    }

    @Test fun typingSendAndCancelCallTheirCallbacks() {
        val calls = show(ResetUi(), email = "")
        rule.onNodeWithTag("passwordReset.emailAddress").performTextInput("a")
        assertEquals(listOf("a"), calls.typed)
        rule.onNodeWithTag("passwordReset.sendResetLink").performClick()
        assertEquals(1, calls.sends)
        rule.onNodeWithTag("passwordReset.cancel").assert(hasRole(Role.Button)).assertTextContains("Cancel").performClick()
        assertEquals(1, calls.closes)
    }

    /** iOS `PasswordResetView(email: $email)`: an email put right here is in the sign-in page's box after Cancel. */
    @Test fun theEmailTypedHereGoesBackToTheSignInPage() {
        var signInEmail = "sam@example.co"
        val sent = mutableListOf<String>()
        rule.setContentWithoutKeyboard { PasswordResetPage(ResetUi(), signInEmail, onEmail = { signInEmail = it }, onSend = { sent += it }, onClose = {}) }
        rule.onNodeWithTag("passwordReset.emailAddress").performTextReplacement("sam@example.com")
        rule.onNodeWithTag("passwordReset.sendResetLink").performClick()
        assertEquals("sam@example.com", signInEmail)
        assertEquals(listOf("sam@example.com"), sent)
    }

    /** The page is kept when Android closes the app behind it, the sign-in page's box is not: Cancel found it empty. */
    @Test fun theEmailIsInTheSignInBoxAfterAndroidClosedTheApp() {
        var signInEmail by mutableStateOf("sam@example.co")
        val tester = StateRestorationTester(rule)
        tester.setContent { PasswordResetPage(ResetUi(), signInEmail, onEmail = { signInEmail = it }, onSend = {}, onClose = {}) }
        rule.onNodeWithTag("passwordReset.emailAddress").performTextReplacement("sam@example.com")
        rule.runOnIdle { signInEmail = "" }
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("passwordReset.emailAddress").assertTextContains("sam@example.com")
        rule.runOnIdle { assertEquals("sam@example.com", signInEmail) }
    }

    /** As on the sign-in page (known issue 1080): the spinner and the red words are not left under the keyboard. */
    @Test fun theDoneKeyTakesTheKeyboardAway() {
        var hidden = 0
        val keyboard = object : SoftwareKeyboardController {
            override fun show() = Unit
            override fun hide() {
                hidden++
            }
        }
        rule.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                PasswordResetContent(ResetUi(), "sam@example.com", onEmailChange = {}, onSend = {}, onClose = {})
            }
        }
        rule.onNodeWithTag("passwordReset.emailAddress").performClick()
        val before = rule.runOnIdle { hidden }
        rule.onNodeWithTag("passwordReset.emailAddress").performImeAction()
        rule.runOnIdle { assertEquals(before + 1, hidden) }
    }

    @Test fun theKeyboardsDoneKeySends() {
        val calls = show(ResetUi())
        rule.onNodeWithTag("passwordReset.emailAddress").performImeAction()
        assertEquals(1, calls.sends)
    }

    @Test fun whileSendingTheButtonIsOffAndASpinnerShows() {
        val calls = show(ResetUi(busy = true))
        rule.onNodeWithTag("passwordReset.sending").assertIsDisplayed()
        rule.onNodeWithTag("passwordReset.sendResetLink").assertIsNotEnabled().performClick()
        rule.onNodeWithTag("passwordReset.emailAddress").performImeAction()
        assertEquals(0, calls.sends)
        // Cancel still works while a send runs.
        rule.onNodeWithTag("passwordReset.cancel").performClick()
        assertEquals(1, calls.closes)
    }

    @Test fun aFormProblemIsShownUnderTheField() {
        show(ResetUi(error = "Please add a valid email address."), email = "sam@")
        rule.onNodeWithTag("passwordReset.error").assertIsDisplayed().assertTextContains("Please add a valid email address.")
        rule.onNodeWithTag("passwordReset.sendResetLink").assertIsEnabled()
    }

    @Test fun whenTheRulesDontLoadItSaysSoAndSendCanBeTriedAgain() {
        // SignInViewModel's answer when offline and the rulebook can't give its offline sentence.
        val calls = show(ResetUi(error = "Couldn't load the rules — try again"))
        rule.onNodeWithTag("passwordReset.error").assertIsDisplayed().assertTextContains("Couldn't load the rules — try again")
        rule.onNodeWithTag("passwordReset.sendResetLink").assertIsEnabled().performClick()
        assertEquals(1, calls.sends)
    }

    @Test fun onceSentItSaysCheckYourEmailAndDoneCloses() {
        val calls = show(ResetUi(sentTo = "sam@example.com"))
        rule.onNodeWithTag("passwordReset.checkYourEmail").assertIsDisplayed().assertTextContains("Check your email")
        rule.onNodeWithText("If an account exists for sam@example.com, you’ll receive a password reset link shortly.").assertIsDisplayed()
        rule.onNodeWithTag("passwordReset.emailAddress").assertDoesNotExist()
        rule.onNodeWithTag("passwordReset.sendResetLink").assertDoesNotExist()
        rule.onNodeWithTag("passwordReset.done").assertIsDisplayed().assert(hasRole(Role.Button)).performClick()
        assertEquals(1, calls.closes)
    }

    @Test fun atTwiceTheFontSizeSendCanStillBeReachedAndPressed() {
        val calls = show(ResetUi(), largeFont = true)
        rule.onNodeWithTag("passwordReset.sendResetLink").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, calls.sends)
    }

    @Test fun atTwiceTheFontSizeDoneCanStillBeReachedAndPressed() {
        val calls = show(ResetUi(sentTo = "sam@example.com"), largeFont = true)
        rule.onNodeWithTag("passwordReset.done").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, calls.closes)
    }

    @Test fun atTwiceTheFontSizeCancelAndTheBarTitleDontOverlap() {
        val calls = show(ResetUi(), largeFont = true)
        val cancel = rule.onNodeWithTag("passwordReset.cancel").assertIsDisplayed().getUnclippedBoundsInRoot()
        val title = rule.onNodeWithTag("passwordReset.navTitle").getUnclippedBoundsInRoot()
        assertTrue("Cancel ($cancel) runs into the bar's title ($title)", cancel.right <= title.left)
        rule.onNodeWithTag("passwordReset.cancel").performClick()
        assertEquals(1, calls.closes)
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test fun theFormStaysUsableUnderEachCondition() {
        var sends = 0
        rule.showUnderEachCondition(content = {
            PasswordResetContent(ResetUi(error = "Please add a valid email address."), "sam@", onEmailChange = {}, onSend = { sends++ }, onClose = {})
        }) {
            rule.onNodeWithTag("passwordReset.cancel").assertUsable()
            rule.onNodeWithTag("passwordReset.emailAddress").assertUsable()
            rule.onNodeWithTag("passwordReset.error").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("passwordReset.sendResetLink").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, sends)
    }
}
