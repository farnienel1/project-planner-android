package us.projectplanner.android.ui.switchorg

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.R
import us.projectplanner.android.data.MembershipRow

/** The Switch organisation page as iOS `SwitchOrganisationView` draws it, from made-up rows (the rows are rulebook answers). */
@RunWith(AndroidJUnit4::class)
class SwitchOrganisationContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val home = MembershipRow("orgA", "Acme Build", "admin", subscriptionHasAccess = true, opensOnAndroid = true, isOpen = true)
    private val other = MembershipRow("orgB", "Bob's Co", "operative", subscriptionHasAccess = true, opensOnAndroid = false)
    private val lapsed = MembershipRow("orgC", "Closed Ltd", "member", subscriptionHasAccess = false, opensOnAndroid = true)
    private val homeElsewhere = MembershipRow("orgD", "Dee Homes", "manager", subscriptionHasAccess = true, opensOnAndroid = true)

    private val chosen = mutableListOf<String>()
    private var closed = false

    private fun show(ui: SwitchOrganisationUi, close: Boolean = false) = rule.setContent {
        SwitchOrganisationContent(ui, onChoose = { chosen += it.id }, onRefresh = {}, onClose = if (close) ({ closed = true }) else null)
    }

    private fun text(id: Int) = rule.activity.getString(id)

    private fun scrollTo(tag: String) = rule.onNodeWithTag("switchOrganisation.page").performScrollToNode(hasTestTag(tag))

    @Test fun theOpenCompanyIsActiveAndOthersSayWhy() {
        show(SwitchOrganisationUi(rows = listOf(home, other, lapsed)))
        rule.onNodeWithText(text(R.string.switch_org_intro_title)).assertIsDisplayed()
        scrollTo("switchOrganisation.list")
        rule.onNodeWithTag("switchOrganisation.row.orgA.active", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("switchOrganisation.row.orgB.notOnAndroid", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("switchOrganisation.row.orgC.lapsed", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Operative", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun onlyACompanyAndroidCanOpenIsChosen() {
        show(SwitchOrganisationUi(rows = listOf(home, other, lapsed, homeElsewhere)))
        scrollTo("switchOrganisation.list")
        for (id in listOf("orgA", "orgB", "orgC", "orgD")) rule.onNodeWithTag("switchOrganisation.row.$id").performClick()
        assertEquals(listOf("orgD"), chosen)
    }

    @Test fun offlineNothingIsChosenAndTheRulebookSaysWhy() {
        show(SwitchOrganisationUi(rows = listOf(home, homeElsewhere), offlineMessage = "You're offline."))
        scrollTo("switchOrganisation.offline")
        rule.onNodeWithTag("switchOrganisation.row.orgD").performClick()
        assertTrue(chosen.isEmpty())
    }

    @Test fun whileLoadingASpinner() {
        show(SwitchOrganisationUi(rows = null))
        rule.onNodeWithTag("switchOrganisation.loading").assertIsDisplayed()
    }

    @Test fun noCompaniesFound() {
        show(SwitchOrganisationUi(rows = emptyList(), error = R.string.switch_org_not_a_member))
        rule.onNodeWithText(text(R.string.switch_org_empty_title)).assertIsDisplayed()
        scrollTo("switchOrganisation.error")
        rule.onNodeWithText(text(R.string.switch_org_not_a_member)).assertIsDisplayed()
    }

    @Test fun fromAGateItClosesWithClose() {
        show(SwitchOrganisationUi(rows = listOf(home)), close = true)
        rule.onNodeWithTag("switchOrganisation.close").performClick()
        assertTrue(closed)
    }
}
