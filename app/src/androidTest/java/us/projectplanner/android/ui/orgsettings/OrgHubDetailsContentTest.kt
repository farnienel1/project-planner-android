package us.projectplanner.android.ui.orgsettings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CompliancePage
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrganisationHubPeople
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WorkingHoursView

/** The Organisation settings hub read line by line against iOS `OrganisationSettingsHubView` (parity A70). */
@RunWith(AndroidJUnit4::class)
class OrgHubDetailsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val settings = OrganisationSettings(
        name = "Acme Build", countryTitle = "United Kingdom", logoUrl = null,
        company = CompanyDetailsView("Acme Build", "ACM", "United Kingdom", null, emptyList()),
        currency = CurrencyView("GBP", "British pound", "£", "£1,250.00"),
        hours = WorkingHoursView("08:00", "17:00", "8", "8 paid hours", "Day rate covers 8 hours", 60, false, 1.0, "", "", null),
        leave = LeaveDefaultsView(28.0, 1, 12, false, null, null),
        scheduleLocations = listOf("Office"),
        warnings = WarningsView("numberOfDays", 7, true, false, WeekendCoverView(false, null, null), WeekendCoverView(false, null, null), 0, null),
        cutOff = CutOffView(true, "14:00", false, false),
        payRuns = PayRunsView(null, "date_ranges", emptyList(), listOf(1 to 15, 16 to 31), "Monday", "Sunday", "specific_dates", emptyList(), "Friday", "Off", "", null, ""),
    )

    @Composable
    private fun Hub(settings: OrganisationSettings = this.settings, compliance: CompliancePage? = null, people: OrganisationHubPeople = OrganisationHubPeople()) =
        OrgSettingsHubContent(AccountLoad.Ready(settings), onBack = {}, onOpen = { _, _ -> }, compliance = compliance, people = people)

    private fun scrollTo(tag: String) = rule.onNodeWithTag("organisationSettingsHub.page").performScrollToNode(hasTestTag(tag))

    /** iOS `invoicingSubtitle`: only the runs that have their days ("0-0" was shown for one that had none). */
    @Test fun aPaymentRunWithNoDaysYetIsNotListed() {
        var days by mutableStateOf(listOf(1 to 15, 16 to 31))
        val row = "organisationSettingsHub.docTextFill"
        rule.setContent { Hub(settings.copy(payRuns = settings.payRuns.copy(rangeDays = days))) }
        scrollTo(row)
        rule.onNodeWithTag(row).assertTextEquals("Payment runs & timesheets", "1-15 · 16-31")
        days = listOf(1 to 15, 0 to 0)
        rule.onNodeWithTag(row).assertTextEquals("Payment runs & timesheets", "1-15")
        days = listOf(0 to 0, 0 to 0)
        rule.onNodeWithTag(row).assertTextEquals("Payment runs & timesheets")
    }
}
