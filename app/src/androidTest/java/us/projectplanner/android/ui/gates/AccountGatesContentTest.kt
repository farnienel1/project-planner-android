package us.projectplanner.android.ui.gates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.SmallPhoneLargeFont
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.scrollIntoReach
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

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

    /** `SessionGate.TrialBlocked` with another company: the rulebook's sentence, Switch organisation and Sign Out, and nothing else. */
    @Test fun aClosedCompanyOffersTheOtherOnesUnderEachCondition() {
        val words = "Email info@projectplanner.us to unlock this organisation."
        var switches = 0
        rule.showUnderEachCondition(content = { CompanyClosedGate(words, onSwitch = { switches++ }, onSignOut = { signOuts++ }) }) { condition ->
            // The address is wider than a small phone at the largest text; SwiftUI's title has no line limit and breaks it too.
            rule.textOf("companyClosed.headline").assertUsable().assertTextEquals(words).assertTextMatchesIosLimit(Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            if (condition.dark) rule.textOf("companyClosed.headline").assertStandsOutInDark()
            rule.onNodeWithTag("companyClosed.switchOrganisation").assertUsable().performClick()
            rule.textOf("companyClosed.switchOrganisation").assertTextEquals("Switch organisation").assertTextNotCut()
            rule.onNodeWithTag("companyClosed.signOut").assertUsable()
            rule.onNodeWithTag("companyClosed.deleteMyAccount").assertDoesNotExist()
            rule.onNodeWithText("Try again").assertDoesNotExist()
        }
        assertEquals(PhoneCondition.entries.size, switches)
    }

    @Test fun signingOutOfAClosedCompanyIsAskedFirst() {
        rule.setContent { CompanyClosedGate("Locked", onSwitch = {}, onSignOut = { signOuts++ }) }
        rule.onNodeWithTag("companyClosed.signOut").performClick()
        assertEquals(0, signOuts)
        rule.onNodeWithTag("companyClosed.signOutConfirm").performClick()
        assertEquals(1, signOuts)
    }

    /** With another company they can go there from one that is not there or refuses them; without one it is not offered. */
    @Test fun aMissingOrganisationOffersTheOtherOnesUnderEachCondition() = offersTheOtherOnes("organizationNotFound") {
        OrganizationNotFoundScreen(onRetry = { retries++ }, onSignOut = {}, onSwitch = it)
    }

    @Test fun anUnreadableOrganisationOffersTheOtherOnesUnderEachCondition() = offersTheOtherOnes("accountUnreadable") {
        AccountUnreadableScreen(onRetry = { retries++ }, onSignOut = {}, onSwitch = it)
    }

    private fun offersTheOtherOnes(tag: String, page: @Composable (onSwitch: (() -> Unit)?) -> Unit) {
        var switches = 0
        var another by mutableStateOf(true)
        val onSwitch: () -> Unit = { switches++ }
        rule.showUnderEachCondition(content = { page(onSwitch.takeIf { another }) }) { condition ->
            rule.onNodeWithText("Try again").assertUsable().performClick()
            rule.onNodeWithTag("$tag.switchOrganisation").assertUsable().performClick()
            rule.textOf("$tag.switchOrganisation").assertTextEquals("Switch organisation").assertTextNotCut()
            if (condition.dark) rule.textOf("$tag.switchOrganisation").assertStandsOutInDark()
            rule.onNodeWithTag("$tag.signOut").assertUsable()
        }
        assertEquals(PhoneCondition.entries.size to PhoneCondition.entries.size, switches to retries)
        another = false
        rule.onNodeWithTag("$tag.switchOrganisation").assertDoesNotExist()
        rule.onNodeWithTag("$tag.signOut").assertExists()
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

    /** iOS `CompanyOpeningView`: Switch organisation, Sign Out and, last, Delete my account; not there where it is not given. */
    @Test fun aCompanyThatRefusesThemStillLetsThemDeleteTheirAccountUnderEachCondition() {
        var deletes = 0
        var given by mutableStateOf(true)
        val onDelete: () -> Unit = { deletes++ }
        rule.showUnderEachCondition(content = {
            AccountUnreadableScreen(onRetry = {}, onSignOut = {}, message = "Refused", onSwitch = {}, onDelete = onDelete.takeIf { given })
        }) { condition ->
            rule.onNodeWithTag("accountUnreadable.deleteMyAccount").assertUsable().performClick()
            rule.textOf("accountUnreadable.deleteMyAccount").assertTextEquals("Delete my account").assertTextNotCut()
            if (condition.dark) rule.textOf("accountUnreadable.deleteMyAccount").assertStandsOutInDark()
            val tops = listOf("switchOrganisation", "signOut", "deleteMyAccount").map { rule.onNodeWithTag("accountUnreadable.$it").getUnclippedBoundsInRoot().top }
            assertEquals("in the iPhone's order", tops.sorted(), tops)
        }
        assertEquals(PhoneCondition.entries.size, deletes)
        given = false
        rule.onNodeWithTag("accountUnreadable.deleteMyAccount").assertDoesNotExist()
    }

    @Test fun atTwiceTheFontSizeTheUnreadableAccountsButtonsCanStillBeReached() {
        rule.setContent { SmallPhoneLargeFont { AccountUnreadableScreen(onRetry = { retries++ }, onSignOut = {}) } }
        rule.onNodeWithText("Try again").scrollIntoReach().assertIsDisplayed().performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("accountUnreadable.signOut").scrollIntoReach().assertIsDisplayed()
    }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
