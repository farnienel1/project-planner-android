package us.projectplanner.android.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Sign-in & password (A21, wave 3 slice 1) for fixed states. */
@RunWith(AndroidJUnit4::class)
class ChangePasswordContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theThreeFieldsAndSaveWaitingForInput() {
        val typed = mutableListOf<String>()
        rule.setContent {
            ChangePasswordContent("Sign-in & password", PasswordForm(), blocked = null, onBack = {}, actions = PasswordActions(onNew = { typed += it }))
        }
        rule.onNodeWithText("Enter your current password and choose a new one.").assertIsDisplayed()
        rule.onNodeWithTag("changePassword.current").assertIsDisplayed()
        rule.onNodeWithTag("changePassword.confirm").assertIsDisplayed()
        rule.onNodeWithTag("changePassword.save").assertIsNotEnabled()
        rule.onNodeWithTag("changePassword.new").performTextInput("x")
        assertEquals(1, typed.size)
    }

    @Test fun saveIsOnOnceTyped() {
        var saved = 0
        rule.setContent {
            ChangePasswordContent("Sign-in & password", PasswordForm(current = "a"), blocked = null, onBack = {}, actions = PasswordActions(onSave = { saved++ }))
        }
        rule.onNodeWithTag("changePassword.save").assertIsEnabled().performClick()
        assertEquals(1, saved)
    }

    @Test fun offlineSaveIsGreyWithTheRulebooksMessage() {
        rule.setContent {
            ChangePasswordContent("Sign-in & password", PasswordForm(current = "a"), blocked = "You're offline.", onBack = {})
        }
        rule.onNodeWithTag("changePassword.save").assertIsNotEnabled()
        rule.onNodeWithTag("changePassword.save.offline").assertIsDisplayed()
    }

    @Test fun problemsAndSuccessAreShown() {
        rule.setContent {
            ChangePasswordContent("Sign-in & password", PasswordForm(problem = PasswordProblem.Mismatch), blocked = null, onBack = {})
        }
        rule.onNodeWithText("The new passwords do not match.").assertIsDisplayed()
    }

    @Test fun theRulebooksPolicyMessageIsShownAsGiven() {
        rule.setContent {
            ChangePasswordContent("Sign-in & password", PasswordForm(problem = PasswordProblem.Policy("Password must be at least 8 characters.")), blocked = null, onBack = {})
        }
        rule.onNodeWithTag("changePassword.error").assertIsDisplayed()
        rule.onNodeWithText("Password must be at least 8 characters.").assertIsDisplayed()
    }

    @Test fun aChangedPasswordSaysSo() {
        rule.setContent { ChangePasswordContent("Sign-in & password", PasswordForm(changed = true), blocked = null, onBack = {}) }
        rule.onNodeWithText("Password changed successfully").assertIsDisplayed()
    }

    // iOS `CustomSecureField`: each field hides what was typed until its eye is tapped, then shows it; tapped again,
    // hidden again. The other fields stay hidden. Checked on the text the field draws: the field keeps the Password
    // semantics either way (it is a password field, KeyboardType.Password), so those can't tell shown from hidden.
    @Test fun theEyeShowsAndHidesOneField() {
        rule.setContent {
            ChangePasswordContent("Sign-in & password", PasswordForm(current = "old", new = "secret12"), blocked = null, onBack = {})
        }
        val dots = "\u2022".repeat(8)
        assertEquals(dots, drawnText("changePassword.new"))
        rule.onNodeWithTag("changePassword.new.eye").assertContentDescriptionEquals("Show password").performClick()
        assertEquals("secret12", drawnText("changePassword.new"))
        rule.onNodeWithTag("changePassword.new.eye").assertContentDescriptionEquals("Hide password")
        assertEquals("\u2022".repeat(3), drawnText("changePassword.current"))
        rule.onNodeWithTag("changePassword.new.eye").performClick()
        assertEquals(dots, drawnText("changePassword.new"))
    }

    /** The text a field draws, after its visual transformation (dots while hidden). */
    private fun drawnText(tag: String): String {
        val node = rule.onNodeWithTag(tag).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        rule.runOnIdle { node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts) }
        return layouts.first().layoutInput.text.text
    }
}
