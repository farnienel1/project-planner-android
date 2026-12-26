package us.projectplanner.android.ui.gates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.AppUpdateWords
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition

/** The gates with the iPhone's wording and account actions (iOS gate views and `GateAccountActions`). */
@RunWith(AndroidJUnit4::class)
class GateScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var switches = 0
    private fun text(id: Int) = rule.activity.getString(id)

    @Test fun deactivatedOffersSwitchOnlyWhenThereIsAnotherCompany() {
        var hasOther: Boolean? by mutableStateOf(null)
        rule.setContent { AccountDeactivatedGate(hasOther, onSwitch = { switches++ }, onSignOut = {}) }
        rule.onNodeWithText(text(R.string.account_deactivated)).assertIsDisplayed()
        rule.onNodeWithTag("accountDeactivated.loading").assertIsDisplayed()
        rule.onNodeWithTag("accountDeactivated.switchOrganisation").assertDoesNotExist()
        hasOther = true
        rule.onNodeWithTag("accountDeactivated.switchOrganisation").performClick()
        assertEquals(1, switches)
        rule.onNodeWithTag("accountDeactivated.signOut").assertIsDisplayed()
    }

    @Test fun aLapsedSubscriptionShowsTheRulebookMessageAndSwitch() {
        rule.setContent { SubscriptionLapsedGate("The organisation's Project Planner subscription has lapsed.", onSwitch = { switches++ }, onSignOut = {}) }
        rule.onNodeWithTag("subscriptionLapsed.headline").assertIsDisplayed()
        rule.onNodeWithTag("subscriptionLapsed.switchOrganisation").performClick()
        assertEquals(1, switches)
        rule.onNodeWithTag("subscriptionLapsed.signOut").assertIsDisplayed()
    }

    @Test fun aDeletedOrganisationHidesSwitchWithoutAnotherCompany() {
        rule.setContent { OrganizationDeletedGate("Acme Build", "This organisation has been deleted.", hasOther = false, onSwitch = { switches++ }, onSignOut = {}) }
        rule.onNodeWithTag("organizationDeleted.message").assertIsDisplayed()
        rule.onNodeWithTag("organizationDeleted.switchOrganisation").assertDoesNotExist()
        rule.onNodeWithTag("organizationDeleted.signOut").assertIsDisplayed()
    }

    @Test fun noOrganisationHasSwitchAndSignOut() {
        rule.setContent { NoOrganisationGate(onSwitch = { switches++ }, onSignOut = {}) }
        rule.onNodeWithText(text(R.string.no_org_title)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.no_org_body)).assertIsDisplayed()
        rule.onNodeWithTag("noOrganisation.switchOrganisation").performClick()
        assertEquals(1, switches)
    }

    @Test fun theStuckGatesOfferDeleteMyAccount() {
        var deletes = 0
        var gate by mutableStateOf("deactivated")
        rule.setContent {
            when (gate) {
                "deactivated" -> AccountDeactivatedGate(false, onSwitch = {}, onSignOut = {}, onDelete = { deletes++ })
                "lapsed" -> SubscriptionLapsedGate("Lapsed.", onSwitch = {}, onSignOut = {}, onDelete = { deletes++ })
                else -> NoOrganisationGate(onSwitch = {}, onSignOut = {}, onDelete = { deletes++ })
            }
        }
        rule.onNodeWithTag("accountDeactivated.deleteMyAccount").assertIsDisplayed().performClick()
        gate = "lapsed"
        rule.onNodeWithTag("subscriptionLapsed.deleteMyAccount").performClick()
        gate = "none"
        rule.onNodeWithTag("noOrganisation.deleteMyAccount").performClick()
        assertEquals(3, deletes)
        rule.onNodeWithText(text(R.string.delete_account_button)).assertIsDisplayed()
    }

    @Test fun aDeletedOrganisationNeverOffersDelete() {
        rule.setContent { OrganizationDeletedGate("Acme Build", "This organisation has been deleted.", hasOther = true, onSwitch = {}, onSignOut = {}) }
        rule.onNodeWithTag("organizationDeleted.deleteMyAccount").assertDoesNotExist()
    }

    @Test fun forcedUpdateHasTheIphoneWords() {
        rule.setContent { ForcedUpdateScreen(null) }
        rule.onNodeWithTag("forcedUpdate.title").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.update_body)).assertIsDisplayed()
        rule.onNodeWithTag("forcedUpdate.playStore").assertIsDisplayed()
    }

    /** Rulebook 1.185.0 (P148): its words, not the app's own copy. */
    @Test fun forcedUpdateShowsTheRulebooksWords() {
        rule.setContent { ForcedUpdateScreen(AppUpdateWords("Rulebook title", "Rulebook message")) }
        rule.onNodeWithText("Rulebook title").assertIsDisplayed()
        rule.onNodeWithText("Rulebook message").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.update_body)).assertDoesNotExist()
    }

    /** Largest text, dark mode, a small phone: the words read and every button can be reached and pressed. */
    @Test fun everyGateStaysUsableUnderEachCondition() {
        var gate by mutableStateOf("deactivated")
        var presses = 0
        val press = { presses++; Unit }
        rule.showUnderEachCondition(content = {
            when (gate) {
                "deactivated" -> AccountDeactivatedGate(true, onSwitch = press, onSignOut = {}, onDelete = press)
                "lapsed" -> SubscriptionLapsedGate("The organisation's Project Planner subscription has lapsed.", onSwitch = press, onSignOut = {}, onDelete = press)
                "none" -> NoOrganisationGate(onSwitch = press, onSignOut = {}, onDelete = press)
                "deleted" -> OrganizationDeletedGate("Acme Build", "This organisation has been deleted.", hasOther = true, onSwitch = press, onSignOut = {})
                else -> ForcedUpdateScreen(null)
            }
        }) { condition ->
            for ((name, tag, title) in listOf(
                Triple("deactivated", "accountDeactivated", "accountDeactivated.title"),
                Triple("lapsed", "subscriptionLapsed", "subscriptionLapsed.headline"),
                Triple("none", "noOrganisation", "noOrganisation.title"),
                Triple("deleted", "organizationDeleted", "organizationDeleted.title"),
            )) {
                gate = name
                rule.waitForIdle()
                rule.onNodeWithTag(title).assertUsable().also { if (condition.dark) it.assertStandsOutInDark() }
                presses = 0
                rule.onNodeWithTag("$tag.switchOrganisation").assertUsable().performClick()
                rule.onNodeWithTag("$tag.signOut").assertUsable()
                if (name != "deleted") rule.onNodeWithTag("$tag.deleteMyAccount").assertUsable().performClick()
                assertEquals(name, if (name == "deleted") 1 else 2, presses)
            }
            gate = "update"
            rule.waitForIdle()
            rule.onNodeWithTag("forcedUpdate.title").assertUsable()
            rule.onNodeWithTag("forcedUpdate.body").assertUsable()
            rule.onNodeWithTag("forcedUpdate.playStore").assertUsable()
        }
    }
}
