package us.projectplanner.android.ui.gates

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.scrollIntoReach

/**
 * The account gates GateScreensTest doesn't open: the account that can't be read and the organisation that isn't there
 * (AppRoot's `SessionGate.Unreadable` and `SessionGate.OrganizationNotFound`).
 */
@RunWith(AndroidJUnit4::class)
class AccountGatesContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var retries = 0
    private var signOuts = 0

    @Test fun anUnreadableAccountSaysSoWithTryAgainAndSignOut() {
        rule.setContent { AccountUnreadableScreen(onRetry = { retries++ }, onSignOut = { signOuts++ }) }
        rule.onNodeWithText("Couldn't load your account — try again").assertIsDisplayed()
        rule.onNodeWithText("Try again").assertIsDisplayed().assert(hasRole(Role.Button)).performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("accountUnreadable.signOut").assertIsDisplayed().assert(hasRole(Role.Button)).performClick()
        assertEquals(0, signOuts)
        rule.waitForSignOutQuestion("accountUnreadable")
        rule.onNodeWithText("Are you sure you want to sign out?").assertIsDisplayed()
        rule.onNodeWithTag("accountUnreadable.signOutConfirm").performClick()
        assertEquals(1, signOuts)
    }

    @Test fun anOrganisationThatIsNotThereSaysSoWithTryAgainAndSignOut() {
        rule.setContent { OrganizationNotFoundScreen(onRetry = { retries++ }, onSignOut = { signOuts++ }) }
        rule.onNodeWithText("Organisation not found. Please contact support.").assertIsDisplayed()
        rule.onNodeWithTag("organizationNotFound.tryAgain").assertIsDisplayed().assert(hasRole(Role.Button)).performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("organizationNotFound.signOut").assertIsDisplayed().assert(hasRole(Role.Button)).performClick()
        assertEquals(0, signOuts)
        rule.waitForSignOutQuestion("organizationNotFound")
        rule.onNodeWithTag("organizationNotFound.signOutConfirm").performClick()
        assertEquals(1, signOuts)
    }

    @Test fun atTwiceTheFontSizeTheMissingOrganisationsButtonsCanStillBeReached() {
        rule.setContent { SmallPhoneLargeFont { OrganizationNotFoundScreen(onRetry = { retries++ }, onSignOut = {}) } }
        rule.onNodeWithTag("organizationNotFound.tryAgain").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("organizationNotFound.signOut").scrollIntoReach().assertIsDisplayed()
    }

    @Test fun aRefusedCompanyShowsTheRulebooksWordsWithTryAgain() {
        // SessionGate.OrganizationRefused (RULEBOOK §14, P265): the message is the rulebook's, passed as given.
        val words = "Couldn't load your account in this company. Check the connection and try again."
        rule.setContent { AccountUnreadableScreen(onRetry = { retries++ }, onSignOut = {}, message = words) }
        rule.onNodeWithText(words).assertIsDisplayed()
        rule.onNodeWithText("Couldn't load your account — try again").assertDoesNotExist()
        rule.onNodeWithText("Try again").assertIsDisplayed().performClick()
        assertEquals(1, retries)
    }

    @Test fun atTwiceTheFontSizeTheUnreadableAccountsButtonsCanStillBeReached() {
        rule.setContent { SmallPhoneLargeFont { AccountUnreadableScreen(onRetry = { retries++ }, onSignOut = {}) } }
        rule.onNodeWithText("Try again").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("accountUnreadable.signOut").scrollIntoReach().assertIsDisplayed()
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
