package us.projectplanner.android.ui.auth

import android.content.res.Configuration
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.assertEveryControlIsNamed
import us.projectplanner.android.ui.assertIsSaidAsItAppears
import us.projectplanner.android.ui.scrollIntoReach
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.assertTextNotCut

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

    /** The page's focus, to close the keyboard as a person would. */
    private lateinit var focus: FocusManager

    private fun show(ui: SignInUi, largeFont: Boolean = false): Calls {
        val calls = Calls()
        rule.setContent {
            focus = LocalFocusManager.current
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

    private val window get() = rule.activity.window

    /** The on-screen keyboard's height in pixels (its inset at the window's bottom); null while none is shown. */
    private fun keyboardHeight(): Int? = rule.runOnUiThread {
        ViewCompat.getRootWindowInsets(window.decorView)?.takeIf { it.isVisible(WindowInsetsCompat.Type.ime()) }
            ?.getInsets(WindowInsetsCompat.Type.ime())?.bottom?.takeIf { it > 0 }
    }

    /**
     * True when the phone has a hardware keyboard attached (the CI phone reports one). A keyboard window can still come
     * up then (a full keyboard, or a short bar), so the tests look at the keyboard's inset, never at this alone.
     */
    private fun hardwareKeyboard(): Boolean =
        rule.runOnUiThread { window.decorView.resources.configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO }

    /**
     * Waits, at most [timeoutMs], until the keyboard is up ([shown]) or gone, and has kept the same height for three
     * looks 100 ms apart (its slide has finished), then for the page to lay out around it. False when it never got
     * there. The Compose test itself does not wait for the keyboard: it comes up a moment after a field takes focus
     * (seconds, the first time on a fresh CI phone).
     */
    private fun awaitKeyboard(shown: Boolean, timeoutMs: Long): Boolean {
        var last: Int? = -1
        var steady = 0
        val settled = try {
            rule.waitUntil(timeoutMs) {
                val now = keyboardHeight()
                steady = if ((now != null) == shown && now == last) steady + 1 else 0
                last = now
                if (steady < 3) Thread.sleep(100)
                steady >= 3
            }
            true
        } catch (_: ComposeTimeoutException) {
            false
        }
        rule.waitForIdle()
        return settled
    }

    /** Where Sign In is against the window and the keyboard, for failure messages. */
    private fun layoutReport(): String {
        val button = rule.onNodeWithTag("signIn.signIn").fetchSemanticsNode().boundsInWindow
        val (height, mode) = rule.runOnUiThread { window.decorView.height to window.attributes.softInputMode }
        return "Sign In at $button in a window $height px high, keyboard ${keyboardHeight()} px, softInputMode $mode, " +
            "hardware keyboard ${hardwareKeyboard()}"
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
        // Typing may open a keyboard (with a hardware keyboard, sometimes only a short bar). Close it, as a person does
        // to reach a button it covers, before the tap: first give it time to come up (so it can't arrive after the tap
        // was aimed; on a phone where none comes this waits 5 s), then take the focus away and let it go.
        awaitKeyboard(shown = true, timeoutMs = 5_000) // false (no keyboard came) is fine: nothing to close then
        rule.runOnIdle { focus.clearFocus() }
        assertTrue("The keyboard did not close: ${layoutReport()}", awaitKeyboard(shown = false, timeoutMs = 10_000))
        rule.onNodeWithTag("signIn.signIn").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(1, calls.signIns)
        rule.onNodeWithTag("signIn.forgotPassword").performScrollTo().performClick()
        assertEquals(1, calls.forgots)
    }

    @Test fun thePasswordKeyboardsDoneKeySignsIn() {
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12", ready = true))
        rule.onNodeWithTag("signIn.password").performImeAction()
        assertEquals(1, calls.signIns)
    }

    /** Known issue 1080: the keyboard goes with the Done key, so the spinner and the red box are not under it. */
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
                SignInContent(
                    SignInUi(email = "sam@example.com", password = "secret12", ready = true),
                    onEmail = {}, onPassword = {}, onSignIn = {}, onForgotPassword = {},
                )
            }
        }
        rule.onNodeWithTag("signIn.password").performClick()
        val before = rule.runOnIdle { hidden }
        rule.onNodeWithTag("signIn.password").performImeAction()
        rule.runOnIdle { assertEquals(before + 1, hidden) }
    }

    @Test fun theEyeIsANamedButtonThatShowsAndHidesThePassword() {
        show(SignInUi(email = "sam@example.com", password = "secret12", ready = true))
        rule.onNodeWithTag("signIn.showPassword").assert(hasRole(Role.Button)).assertContentDescriptionEquals("Show password").performClick()
        rule.onNodeWithTag("signIn.showPassword").assertContentDescriptionEquals("Hide password")
    }

    /** Known issue 1330: each field keeps its name once typed in, and a hidden password is never said. */
    @Test fun eachFieldSaysWhichItIsAndNotTheHiddenPassword() {
        show(SignInUi(email = "sam@example.com", password = "secret12", ready = true))
        rule.onNodeWithTag("signIn.email").assertContentDescriptionEquals("Email, sam@example.com")
        rule.onNodeWithTag("signIn.password").assertContentDescriptionEquals("Password")
        rule.assertEveryControlIsNamed()
    }

    @Test fun whileSigningInTheButtonIsOffButStillSaysWhatItIs() {
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12", busy = true))
        // The words give way to a spinner; TalkBack must still hear "Sign In", not a nameless button.
        rule.onNodeWithTag("signIn.signIn").performScrollTo().assertIsNotEnabled()
            .assert(hasText("Sign In") or hasContentDescription("Sign In"))
            .performClick()
        assertEquals(0, calls.signIns)
    }

    @Test fun withNoInternetSignInIsOffAndSaysWhy() {
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12", ready = true, offlineMessage = "Connect to the internet to change this"))
        rule.onNodeWithTag("signIn.signIn").performScrollTo().assertIsNotEnabled().performClick()
        assertEquals(0, calls.signIns)
        rule.onNodeWithText("Connect to the internet to change this").performScrollTo().assertIsDisplayed()
        // The rest of the page still works.
        rule.onNodeWithTag("signIn.forgotPassword").performScrollTo().performClick()
        assertEquals(1, calls.forgots)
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
        rule.onNodeWithTag("signIn.error").performScrollTo().assertIsDisplayed().assertIsSaidAsItAppears().assertTextContains("Couldn't load the rules — try again")
        rule.onNodeWithTag("signIn.signIn").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, calls.signIns)
    }

    @Test fun atTwiceTheFontSizeSignInAndForgotPasswordCanStillBeReachedAndPressed() {
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12", ready = true), largeFont = true)
        rule.onNodeWithTag("signIn.forgotPassword").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, calls.forgots)
        rule.onNodeWithTag("signIn.signIn").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, calls.signIns)
    }

    /**
     * With a keyboard open (a full one, or the short bar some keyboards show beside a hardware keyboard), Sign In can
     * still be scrolled fully above it and tapped (iOS: the form's `ScrollView`
     * scrolls above the keyboard). The window is set up as `MainActivity`'s: `adjustResize` (manifest) and edge to edge
     * (`enableEdgeToEdge`), so the form's own `imePadding` is what keeps the keyboard clear.
     */
    @Test fun withTheKeyboardOpenSignInScrollsAboveItAndCanBeTapped() {
        rule.runOnUiThread {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
        val calls = show(SignInUi(email = "sam@example.com", password = "secret12", ready = true))
        rule.onNodeWithTag("signIn.password").performClick()
        // Skipped only when no keyboard window at all comes up (nothing then covers the page).
        assumeTrue("No keyboard came up for the password field: ${layoutReport()}", awaitKeyboard(shown = true, timeoutMs = 15_000))
        rule.onNodeWithTag("signIn.signIn").performScrollTo()
        rule.waitForIdle()
        val report = layoutReport()
        // Logged on a pass too, so the phone's log shows the real keyboard height and where Sign In ended up.
        Log.i("SignInContentTest", "keyboard open: $report")
        val bottom = rule.onNodeWithTag("signIn.signIn").fetchSemanticsNode().boundsInWindow.bottom
        val keyboardTop = rule.runOnUiThread { window.decorView.height } - (keyboardHeight() ?: 0)
        assertTrue("Sign In is not fully above the keyboard: $report", bottom <= keyboardTop + 1f)
        rule.onNodeWithTag("signIn.signIn").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(1, calls.signIns)
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    /**
     * Launch checklist 6.7: at the largest text, in dark mode, on a small phone and all together, the form, Forgot
     * password and Sign In can be reached and pressed, and Sign In's words are drawn whole.
     */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val calls = Calls()
        rule.showUnderEachCondition(content = {
            SignInContent(
                SignInUi(email = "sam@example.com", password = "secret12", ready = true),
                onEmail = {}, onPassword = {}, onSignIn = { calls.signIns++ }, onForgotPassword = { calls.forgots++ },
            )
        }) { condition ->
            rule.onNodeWithText("PROJECT").assertUsable()
            // Sign in has its own always-dark colours (iOS `LoginBrand`): checked in every mode, not just dark.
            rule.onNodeWithText("PROJECT").assertStandsOutInDark(appInDarkMode = false)
            rule.onNodeWithTag("signIn.email").assertUsable()
            rule.onNodeWithTag("signIn.password").assertUsable()
            rule.onNodeWithTag("signIn.forgotPassword").assertUsable().performClick()
            rule.onNodeWithTag("signIn.signIn").assertUsable().performClick()
            rule.textOf("signIn.signIn").assertTextNotCut()
        }
        assertEquals(PhoneCondition.entries.size, calls.signIns)
        assertEquals(PhoneCondition.entries.size, calls.forgots)
    }

    /** The line under the name is in the middle, as everything above it, when large text gives it two lines. */
    @Test fun theLineUnderTheNameIsCentredUnderEachCondition() = rule.showUnderEachCondition(content = {
        SignInContent(SignInUi(), onEmail = {}, onPassword = {}, onSignIn = {}, onForgotPassword = {})
    }) {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("BUILT FOR CONSTRUCTION TEAMS").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertEquals(TextAlign.Center, layouts.first().layoutInput.style.textAlign)
    }

    @Test fun theOfflineLineIsReadableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            SignInContent(
                SignInUi(offlineMessage = "Connect to the internet to change this"),
                onEmail = {}, onPassword = {}, onSignIn = {}, onForgotPassword = {},
            )
        }) {
            rule.onNodeWithText("Connect to the internet to change this").assertUsable()
            rule.onNodeWithText("Connect to the internet to change this").assertStandsOutInDark(appInDarkMode = false)
        }
    }
}
