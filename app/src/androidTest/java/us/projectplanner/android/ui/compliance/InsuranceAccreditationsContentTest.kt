package us.projectplanner.android.ui.compliance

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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ComplianceCounts
import us.projectplanner.android.data.ComplianceEntryView
import us.projectplanner.android.data.CompliancePage
import us.projectplanner.android.data.ComplianceSectionView
import us.projectplanner.android.ui.components.PageState

@RunWith(AndroidJUnit4::class)
class InsuranceAccreditationsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val pl = ComplianceEntryView(
        "pl", "insurance", "Public liability", "Aviva", "P-1", "£10,000,000", "Valid to 31 Mar 2027", "green", true,
        "organizations/orgA/compliance/u_1.pdf",
    )
    private val old = ComplianceEntryView("old", "insurance", "Old PI", "", "", null, "Expired 1 Nov 2026", "red", false, "organizations/orgA/compliance/u_3.pdf")

    private val page = CompliancePage(
        title = "Insurance & accreditations",
        subtitle = "Your organisation’s certificates, ready to view and share.",
        hubGroup = "Compliance",
        allowed = true,
        noAccess = "Only an admin can open insurance & accreditations.",
        viewLabel = "View",
        counts = ComplianceCounts(2, 0, 1, 1),
        hubSubtitle = "2 documents · 1 needs attention",
        sections = listOf(
            ComplianceSectionView("insurance", "PI & PL insurance", "Public liability, professional indemnity", "No insurance certificates yet", "Upload your PL and PI certificates.", listOf(old, pl)),
            ComplianceSectionView("trade", "Trade-specific accreditations", "e.g. NICEIC", "No trade accreditations yet", "Upload scheme certificates.", emptyList()),
        ),
    )

    @Test fun statsSectionsAndRows() {
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = {}) }
        rule.onNodeWithText("Insurance & accreditations").assertIsDisplayed()
        rule.onNodeWithText("Your organisation’s certificates, ready to view and share.").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.stats").assertIsDisplayed()
        rule.onNodeWithText("Expiring soon").assertIsDisplayed()
        rule.onNodeWithText("PI & PL INSURANCE · 2").assertIsDisplayed()
        rule.onNodeWithText("Expired 1 Nov 2026").assertIsDisplayed()
        rule.onNodeWithText("Aviva · P-1 · £10,000,000").assertIsDisplayed()
        rule.onNodeWithText("Valid to 31 Mar 2027").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.page").performScrollToNode(hasTestTag("orgCompliance.empty.trade"))
        rule.onNodeWithText("No trade accreditations yet").assertIsDisplayed()
    }

    @Test fun viewAsksForTheDocument() {
        val viewed = mutableListOf<String>()
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = null, onBack = {}, onView = { viewed += it.id }) }
        rule.onNodeWithTag("orgCompliance.view.insurance.pl").performClick()
        assertEquals(listOf("pl"), viewed)
    }

    @Test fun aFileThatCannotBeOpenedSaysSo() {
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page), message = "This file cannot be opened.", onBack = {}, onView = {}) }
        rule.onNodeWithTag("orgCompliance.message").assertIsDisplayed()
        rule.onNodeWithText("This file cannot be opened.").assertIsDisplayed()
    }

    @Test fun notAnAdmin() {
        rule.setContent { InsuranceAccreditationsContent(PageState.Ready(page.copy(allowed = false, sections = emptyList())), message = null, onBack = {}, onView = {}) }
        rule.onNodeWithTag("orgCompliance.noAccess").assertIsDisplayed()
        rule.onNodeWithText("Only an admin can open insurance & accreditations.").assertIsDisplayed()
        rule.onNodeWithTag("orgCompliance.stats").assertDoesNotExist()
    }

    @Test fun noRulesIsNeverAnEmptyPage() {
        rule.setContent { InsuranceAccreditationsContent(PageState.RulesUnavailable, message = null, onBack = {}, onView = {}) }
        rule.onNodeWithTag("orgCompliance.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }
}
