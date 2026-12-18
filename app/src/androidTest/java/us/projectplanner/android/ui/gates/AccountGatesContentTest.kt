package us.projectplanner.android.ui.gates

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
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
 * The two account gates GateScreensTest doesn't open: the account that can't be read (AppRoot's
 * `SessionGate.Unreadable`) and a company that can't be opened on Android yet (`SessionGate.OrganizationNotOnAndroid`).
 */
@RunWith(AndroidJUnit4::class)
class AccountGatesContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var retries = 0
    private var signOuts = 0
    private var switches = 0
    private var deletes = 0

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

    @Test fun aCompanyNotOnAndroidNamesItAndOffersSwitchSignOutAndDelete() {
        rule.setContent {
            OrganizationNotOnAndroidGate("Acme Build", onSwitch = { switches++ }, onSignOut = { signOuts++ }, onDelete = { deletes++ })
        }
        rule.onNodeWithTag("organizationNotOnAndroid.title").assertIsDisplayed().assertTextContains("Acme Build")
        rule.onNodeWithTag("organizationNotOnAndroid.body").assertIsDisplayed()
            .assertTextContains("This organisation can't be opened on Android yet.", substring = true)
        rule.onNodeWithTag("organizationNotOnAndroid.switchOrganisation").assert(hasRole(Role.Button)).performClick()
        assertEquals(1, switches)
        rule.onNodeWithTag("organizationNotOnAndroid.deleteMyAccount").assert(hasRole(Role.Button)).performClick()
        assertEquals(1, deletes)
        rule.onNodeWithTag("organizationNotOnAndroid.signOut").assert(hasRole(Role.Button)).performClick()
        rule.waitForSignOutQuestion("organizationNotOnAndroid")
        rule.onNodeWithTag("organizationNotOnAndroid.signOutConfirm").performClick()
        assertEquals(1, signOuts)
    }

    @Test fun aCompanyNotOnAndroidHidesDeleteWithoutIt() {
        rule.setContent { OrganizationNotOnAndroidGate("Acme Build", onSwitch = {}, onSignOut = {}) }
        rule.onNodeWithTag("organizationNotOnAndroid.deleteMyAccount").assertDoesNotExist()
    }

    @Test fun atTwiceTheFontSizeTheUnreadableAccountsButtonsCanStillBeReached() {
        rule.setContent { SmallPhoneLargeFont { AccountUnreadableScreen(onRetry = { retries++ }, onSignOut = {}) } }
        rule.onNodeWithText("Try again").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("accountUnreadable.signOut").scrollIntoReach().assertIsDisplayed()
    }

    @Test fun atTwiceTheFontSizeTheNotOnAndroidActionsCanStillBeReached() {
        rule.setContent {
            SmallPhoneLargeFont {
                OrganizationNotOnAndroidGate("Acme Build", onSwitch = { switches++ }, onSignOut = {}, onDelete = { deletes++ })
            }
        }
        rule.onNodeWithTag("organizationNotOnAndroid.switchOrganisation").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, switches)
        rule.onNodeWithTag("organizationNotOnAndroid.signOut").scrollIntoReach().assertIsDisplayed()
        rule.onNodeWithTag("organizationNotOnAndroid.deleteMyAccount").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, deletes)
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
