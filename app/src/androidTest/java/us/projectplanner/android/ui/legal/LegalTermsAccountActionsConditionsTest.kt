package us.projectplanner.android.ui.legal

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * Parity A5 under the phone conditions (largest text, dark mode, small phone): the customer terms gate's way out (iOS
 * `GateAccountActions(idPrefix: "policyAcceptance")`: Switch organisation, Sign Out, Delete my account) stays whole,
 * on screen and pressable.
 */
@RunWith(AndroidJUnit4::class)
class LegalTermsAccountActionsConditionsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun theAccountActionsStayUsableUnderEachCondition() {
        val pack = LegalPack.load(InstrumentationRegistry.getInstrumentation().targetContext)
        val actions = LegalTermsActions(onSwitchOrganisation = {}, onDeleteAccount = {})
        rule.showUnderEachCondition(content = { LegalTermsContent(pack, "Acme Build", isSuperAdmin = false, ui = LegalTermsUi(userId = "u1"), actions = actions) }) { condition ->
            listOf("policyAcceptance.switchOrganisation", "policyAcceptance.signOut", "policyAcceptance.deleteMyAccount").forEach { tag ->
                rule.onNodeWithTag("policyAcceptance.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.textOf(tag).assertTextNotCut()
            }
            if (condition.dark) rule.textOf("policyAcceptance.switchOrganisation").assertStandsOutInDark()
        }
    }
}
