package us.projectplanner.android.ui.orgsettings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CurrencyPound
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.ComplianceCounts
import us.projectplanner.android.data.CompliancePage
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrganisationHubPeople
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.OwnerLine
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.components.LocalNameInitials
import us.projectplanner.android.ui.components.NameInitials
import us.projectplanner.android.ui.familyTileIn
import us.projectplanner.android.ui.settings.FamilyTile
import us.projectplanner.android.ui.settings.recentPhotos
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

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

    /** iOS `invoicingSubtitle`: only the runs that have their days ("0-0" was shown for one that had none; which: `PaymentRunRangesTest`). */
    @Test fun aPaymentRunWithNoDaysYetIsNotListed() {
        var days by mutableStateOf(listOf(1 to 15, 16 to 31))
        val row = "organisationSettingsHub.docTextFill"
        rule.setContent { Hub(settings.copy(payRuns = settings.payRuns.copy(rangeDays = listOf(1 to 15, 16 to 31), listedDays = days))) }
        scrollTo(row)
        rule.onNodeWithTag(row).assertTextEquals("Payment runs & timesheets", "1-15 · 16-31")
        days = listOf(1 to 15)
        rule.onNodeWithTag(row).assertTextEquals("Payment runs & timesheets", "1-15")
        days = emptyList()
        rule.onNodeWithTag(row).assertTextEquals("Payment runs & timesheets")
    }

    /** iOS `sterlingsign.circle.fill`, whatever the company's currency; it was a dollar sign. */
    @Test fun theCurrencyRowHasThePoundSign() {
        val row = "organisationSettingsHub.sterlingsignCircleFill"
        rule.setContent {
            Column {
                Box(Modifier.testTag("pound")) { FamilyTile(Icons.Rounded.CurrencyPound, PPFamily.Trade) }
                Hub()
            }
        }
        scrollTo(row)
        val shown = rule.familyTileIn(row).captureToImage().toPixelMap()
        val pound = rule.familyTileIn("pound").captureToImage().toPixelMap()
        fun white(p: PixelMap) = (0 until p.height).flatMap { y -> (0 until p.width).filter { x -> p[x, y].red > 0.9f && p[x, y].blue > 0.9f }.map { it to y } }.toSet()
        val (a, b) = white(shown) to white(pound)
        assertTrue("the pound sign is drawn", b.size > 20)
        assertTrue("not the pound sign: ${(a intersect b).size} of ${b.size} white points are the same", (a intersect b).size > b.size * 0.9 && a.size < b.size * 1.1)
    }

    /** iOS `accessibilityLabel("2 need attention")`: a bare "2" says nothing when it is read out. */
    @Test fun theComplianceCountSaysWhatItCounts() {
        val page = CompliancePage(
            title = "Insurance & accreditations", subtitle = "", hubGroup = "Compliance", allowed = true, noAccess = "", viewLabel = "View",
            counts = ComplianceCounts(4, 1, 1, 2), hubSubtitle = "4 documents", sections = emptyList(),
        )
        rule.setContent { Hub(compliance = page) }
        scrollTo("organisationSettingsHub.insuranceAccreditations")
        rule.onNodeWithTag("organisationSettingsHub.complianceAttention", useUnmergedTree = true).assertTextEquals("2").assertContentDescriptionEquals("2 need attention")
    }

    /** iOS `orgLogoBadge` (`scaledToFit`, 6 in, on white): a wide logo is seen whole, not only its middle. */
    @Test fun aWideLogoIsShownWhole() {
        val url = "https://example.test/wide-logo.png"
        val wide = ImageBitmap(240, 60).also { Canvas(it).drawRect(Rect(0f, 0f, 240f, 60f), Paint().apply { color = Color.Red }) }
        rule.setContent {
            recentPhotos["$url#${with(LocalDensity.current) { 60.dp.roundToPx() }}#false"] = wide
            Hub(settings.copy(logoUrl = url))
        }
        val logo = rule.onNodeWithContentDescription("Company logo").assertIsDisplayed().captureToImage().toPixelMap()
        fun at(x: Float, y: Float) = logo[(logo.width * x).toInt(), (logo.height * y).toInt()]
        fun red(c: Color) = c.red > 0.9f && c.green < 0.1f
        assertTrue("the logo's middle", red(at(0.5f, 0.5f)))
        assertTrue("its left and right ends", red(at(0.04f, 0.5f)) && red(at(0.96f, 0.5f)))
        assertTrue("nothing above and below a wide logo", !red(at(0.5f, 0.1f)) && !red(at(0.5f, 0.9f)))
        rule.onNodeWithTag("organisationSettingsHub.initials").assertDoesNotExist()
    }

    /** iOS `orgInitialsBadge`: said as what they are, on one line; three letters `.headline`, fewer `.title2`. */
    @Test fun theCompanyLettersAreNamedAndFitTheirBadge() {
        var letters by mutableStateOf("ACM")
        rule.showUnderEachCondition(content = { Hub(settings.copy(company = settings.company.copy(abbreviation = letters))) }) {
            for (saved in listOf("AB", "WMW")) {
                letters = saved
                rule.waitForIdle()
                rule.onNodeWithTag("organisationSettingsHub.initials").assertTextEquals(saved).assertContentDescriptionEquals("Company initials, $saved")
                rule.textOf("organisationSettingsHub.initials").assertTextNotCut()
            }
        }
    }

    /** No saved abbreviation: the rulebook's `nameInitials` of the company's name, not the page's own count of letters. */
    @Test fun withNoAbbreviationTheRulebooksLettersShow() {
        val asked = mutableListOf<String>()
        val initials = NameInitials { names -> asked += names; names.associateWith { "ZQ" } }
        rule.setContent {
            CompositionLocalProvider(LocalNameInitials provides initials) { Hub(settings.copy(name = "Acme Build Services", company = settings.company.copy(abbreviation = null))) }
        }
        rule.onNodeWithTag("organisationSettingsHub.initials").assertTextEquals("ZQ").assertContentDescriptionEquals("Company initials, ZQ")
        assertTrue("the rulebook is asked for the company's name", "Acme Build Services" in asked)
    }

    /** iOS `ownerLine`: "—" has its circle too, and "· you" is plain beside the bold name. */
    @Test fun theOwnerLineReadsAsOnTheIphone() {
        var owner by mutableStateOf<OwnerLine?>(OwnerLine("Ann Boss", isYou = true))
        val initials = NameInitials { names -> names.associateWith { if (it == "—") "—" else "AB" } }
        rule.setContent { CompositionLocalProvider(LocalNameInitials provides initials) { Hub(people = OrganisationHubPeople(AccountLoad.Ready(owner))) } }
        val name = "organisationSettingsHub.ownerName"
        val text = rule.onNodeWithTag(name, useUnmergedTree = true).assertTextEquals("Ann Boss · you").fetchSemanticsNode().config[SemanticsProperties.Text].single()
        val you = text.spanStyles.single()
        assertEquals(" · you", text.text.substring(you.start, you.end))
        assertEquals(FontWeight.Normal to PPColor.OnNavySecondary, you.item.fontWeight to you.item.color)
        owner = null
        rule.onNodeWithTag(name, useUnmergedTree = true).assertTextEquals("—")
        rule.onAllNodesWithText("—", useUnmergedTree = true).assertCountEquals(2)
    }
}
