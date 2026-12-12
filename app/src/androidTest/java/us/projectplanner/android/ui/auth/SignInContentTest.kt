package us.projectplanner.android.ui.auth

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.scrollIntoReach

/**
 * The sign-in page (iOS `AuthenticationView`) for fixed states: no view model and no Firebase. The states are the
 * empty form, filled in, signing in, and an error (a form check, Firebase's, or the rules not loading).
 */
@RunWith(AndroidJUnit4::class)
class SignInContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private class Calls {
        val emails = mutableListOf<String>()
        val passwords = mutableListOf<String>()
        var signIns = 0
        var forgots = 0
    }

    private fun show(ui: SignInUi, largeFont: Boolean = false): Calls {
        val calls = Calls()
        rule.setContent {
            val content = @Composable {
                SignInContent(
                    ui,
                    onEmail = { calls.emails += it },
                    onPassword = { calls.passwords += it },
                    onSignIn = { calls.signIns++ },
                    onForgotPassword = { calls.forgots++ },
                )
            }
            if (largeFont) SmallPhoneLargeFont(content) else content()
        }
        return calls
    }

    @Test fun theEmptyFormShowsBothFieldsAndTheLinks() {
        show(SignInUi())
        rule.onNodeWithText("PROJECT").assertIsDisplayed()
        rule.onNodeWithText("PLANNER").assertIsDisplayed()
        rule.onNodeWithText("your@email.com").assertIsDisplayed()
        rule.onNodeWithText("Enter your password").assertIsDisplayed()
        rule.onNodeWithTag("signIn.signIn").performScrollTo().assertIsDisplayed().assert(hasRole(Role.Button)).assertTextContains("Sign In")
        rule.onNodeWithTag("signIn.forgotPassword").assert(hasRole(Role.Button)).assertTextContains("Forgot password?")
        rule.onNodeWithTag("signIn.organisationSetupNote").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("signIn.privacyPolicy").performScrollTo().assertIsDisplayed().assert(hasRole(Role.Button))
        rule.onNodeWithTag("signIn.termsOfService").assertIsDisplayed().assert(hasRole(Role.Button))
        rule.onNodeWithTag("signIn.error").assertDoesNotExist()
    }

    @Test fun typingSignInAndForgotPasswordCallTheirCallbacks() {
        val calls = show(SignInUi())
        rule.onNodeWithTag("signIn.email").performTextInput("s")
        rule.onNodeWithTag("signIn.password").performTextInput("p")
        // The form's state stays empty here (nothing feeds the typed value back), so the field may report again as
        // focus moves on; what matters is that each field passed on what was typed.
        assertEquals("s", calls.emails.first())
        assertEquals("p", calls.passwords.first())
        rule.onNodeWithTag("signIn.signIn").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, calls.signIns)
        rule.onNodeWithTag("signIn.forgotPassword").performScrollTo().performClick()
        assertEquals(1, calls.forgots)
    }

    @Test fun thePasswordKeyboardsDoneKeySignsIn() {
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12"))
        rule.onNodeWithTag("signIn.password").performImeAction()
        assertEquals(1, calls.signIns)
    }

    @Test fun theEyeIsANamedButtonThatShowsAndHidesThePassword() {
        show(SignInUi(email = "sam@example.com", password = "secret12"))
        rule.onNodeWithTag("signIn.showPassword").assert(hasRole(Role.Button)).assertContentDescriptionEquals("Show password").performClick()
        rule.onNodeWithTag("signIn.showPassword").assertContentDescriptionEquals("Hide password")
    }

    @Test fun whileSigningInTheButtonIsOffButStillSaysWhatItIs() {
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12", busy = true))
        // The words give way to a spinner; TalkBack must still hear "Sign In", not a nameless button.
        rule.onNodeWithTag("signIn.signIn").performScrollTo().assertIsNotEnabled()
            .assert(hasText("Sign In") or hasContentDescription("Sign In"))
            .performClick()
        assertEquals(0, calls.signIns)
    }

    @Test fun anErrorIsShownAboveSignIn() {
        show(SignInUi(email = "sam@", error = "Please add a valid email address.\nPlease enter your password."))
        rule.onNodeWithTag("signIn.error").performScrollTo().assertIsDisplayed()
            .assertTextContains("Please add a valid email address.", substring = true)
            .assertTextContains("Please enter your password.", substring = true)
    }

    @Test fun whenTheRulesDontLoadItSaysSoAndSignInCanBeTriedAgain() {
        // SignInViewModel's answer when offline and the rulebook can't give its offline sentence.
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12", error = "Couldn't load the rules — try again"))
        rule.onNodeWithTag("signIn.error").performScrollTo().assertIsDisplayed().assertTextContains("Couldn't load the rules — try again")
        rule.onNodeWithTag("signIn.signIn").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, calls.signIns)
    }

    @Test fun atTwiceTheFontSizeSignInAndForgotPasswordCanStillBeReachedAndPressed() {
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12"), largeFont = true)
        rule.onNodeWithTag("signIn.forgotPassword").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, calls.forgots)
        rule.onNodeWithTag("signIn.signIn").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, calls.signIns)
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
