package us.projectplanner.android.ui.orgsettings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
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
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.ui.nav.Routes

@RunWith(AndroidJUnit4::class)
class OrgSettingsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val settings = OrganisationSettings(
        name = "Acme Build", countryTitle = "United Kingdom", logoUrl = null,
        company = CompanyDetailsView("Acme Build", "ACM", "United Kingdom", null, listOf("1 High Street", "London")),
        currency = CurrencyView("GBP", "British pound", "£", "£1,250.00"),
        hours = WorkingHoursView("08:00", "17:00", 8.0, "8 paid hours", "Day rate covers 8 hours", 60, false, 1.0, "Saturday: not a working day", "Sunday: not a working day", null),
        leave = LeaveDefaultsView(28.0, 1, 12, false, null, null),
        scheduleLocations = listOf("Office"),
        warnings = WarningsView("numberOfDays", 7, true, false, WeekendCoverView(false, null, null), WeekendCoverView(false, null, null), 0, null),
        cutOff = CutOffView(true, "14:00", false, false),
        payRuns = PayRunsView(null, "date_ranges", listOf("1st – 15th"), listOf(1 to 15), "Monday", "Sunday", "specific_dates", listOf("20th"), "Friday", "Off", "", null, "PAYE help"),
    )

    @Test fun theHubOpensASection() {
        val opened = mutableListOf<Pair<String, Map<String, String>>>()
        rule.setContent { OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { r, a -> opened += r to a }) }
        rule.onNodeWithTag("organisationSettingsHub.hero").assertIsDisplayed()
        rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasTestTag("organisationSettingsHub.companyDetails"))
        rule.onNodeWithTag("organisationSettingsHub.companyDetails").performClick()
        assertEquals(Routes.ORGANISATION_SETTINGS_PAGE to mapOf("section" to OrgSection.Company.id), opened.single())
    }

    @Test fun deleteOnlyExplains() {
        rule.setContent { OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { _, _ -> }) }
        rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasTestTag("organisationSettingsHub.delete"))
        rule.onNodeWithTag("organisationSettingsHub.delete").performClick()
        rule.onNodeWithTag("organisationSettingsHub.ok").performClick()
    }

    @Test fun workingHoursShowTheRulebooksPreviews() {
        rule.setContent { OrgSettingsPageContent(OrgSection.Hours, AccountLoad.Ready(settings), onBack = {}) }
        rule.onNodeWithTag("orgSettings.hours.page").performScrollToNode(hasTestTag("orgSettings.hours.saturday"))
        rule.onNodeWithText("Saturday: not a working day").assertIsDisplayed()
    }

    /** The modes `parseWarningDetection` returns (`parseClashLookaheadMode`), as `OrganisationSettingsData` passes them. */
    @Test fun warningsShowTheRulebooksLookaheadMode() {
        val invoicing = settings.copy(warnings = settings.warnings.copy(mode = "endOfInvoicingPeriod", paymentRun = "1 Dec – 15 Dec"))
        rule.setContent { OrgSettingsPageContent(OrgSection.Warnings, AccountLoad.Ready(invoicing), onBack = {}) }
        rule.onNodeWithText("Invoicing period").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.warnings.paymentRun").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.warnings.days").assertDoesNotExist()
    }

    @Test fun warningsShowTheWorkingWeekMode() {
        val week = settings.copy(warnings = settings.warnings.copy(mode = "endOfWorkingWeek"))
        rule.setContent { OrgSettingsPageContent(OrgSection.Warnings, AccountLoad.Ready(week), onBack = {}) }
        rule.onNodeWithText("Full week").assertIsDisplayed()
        rule.onNodeWithTag("orgSettings.warnings.paymentRun").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { OrgSettingsPageContent(OrgSection.Company, AccountLoad.RulesUnavailable, onBack = {}) }
        rule.onNodeWithTag("orgSettings.company.rulesUnavailable").assertIsDisplayed()
    }

    private val compliance = us.projectplanner.android.data.CompliancePage(
        title = "Insurance & accreditations", subtitle = "", hubGroup = "Compliance", allowed = true, noAccess = "", viewLabel = "View",
        counts = us.projectplanner.android.data.ComplianceCounts(4, 1, 1, 2), hubSubtitle = "4 documents · 2 need attention", sections = emptyList(),
    )

    @Test fun theComplianceRowOpensInsuranceAndAccreditations() {
        val opened = mutableListOf<String>()
        rule.setContent { OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { r, _ -> opened += r }, compliance = compliance) }
        rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasTestTag("organisationSettingsHub.insuranceAccreditations"))
        rule.onNodeWithText("4 documents · 2 need attention").assertIsDisplayed()
        rule.onNodeWithTag("organisationSettingsHub.complianceAttention", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("2")
        rule.onNodeWithTag("organisationSettingsHub.insuranceAccreditations").performClick()
        assertEquals(listOf(Routes.INSURANCE_ACCREDITATIONS), opened)
    }

    @Test fun noComplianceRowWithoutPermission() {
        rule.setContent { OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { _, _ -> }) }
        rule.onNodeWithTag("organisationSettingsHub.insuranceAccreditations").assertDoesNotExist()
    }
}
