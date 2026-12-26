package us.projectplanner.android.ui.orgsettings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.CompanyDetailsView
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CurrencyView
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.CutOffView
import us.projectplanner.android.data.LeaveDefaultsView
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.PayRunsView
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.WarningsView
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.data.WorkingHoursView
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.data.CompanyLogoChange
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.UploadSource
import java.io.File
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * Company details' "Company logo" card (iOS `CompanyDetailsEditView` :190–:264; P111 b): its three buttons, the
 * rulebook's limits in the footer, a refusal under the card, Save once the logo changed, and every phone condition.
 */
@RunWith(AndroidJUnit4::class)
class OrgSettingsLogoTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val base = OrgSettingsEditBase(
        organization = JsonObject(emptyMap()), companyDetails = JsonObject(emptyMap()),
        company = CompanyDraft(name = "Acme", hasOfficeAddress = true, line1 = "1 High St", city = "Leeds", postcode = "LS1 1AA", countryCode = "GB"),
        currencyCode = "GBP", policy = JsonObject(emptyMap()), scheduleOptions = ScheduleOptionsDraft(),
        cutOffClock = JsonObject(emptyMap()), cutOff = CutOffDraft(), payRuns = null,
    )

    private val settings = OrganisationSettings(
        name = "Acme Build", countryTitle = "United Kingdom", logoUrl = null,
        company = CompanyDetailsView("Acme Build", "ACM", "United Kingdom", null, listOf("1 High Street", "London")),
        currency = CurrencyView("GBP", "British pound", "£", "£1,250.00"),
        hours = WorkingHoursView("08:00", "17:00", "8", "8 paid hours", "Day rate covers 8 hours", 60, false, 1.0, "Saturday: not a working day", "Sunday: not a working day", null),
        leave = LeaveDefaultsView(28.0, 1, 12, false, null, null),
        scheduleLocations = listOf("Office"),
        warnings = WarningsView("numberOfDays", 7, true, false, WeekendCoverView(false, null, null), WeekendCoverView(false, null, null), 0, null),
        cutOff = CutOffView(true, "14:00", false, false),
        payRuns = PayRunsView(null, "date_ranges", listOf("1st – 15th"), listOf(1 to 15), "Monday", "Sunday", "specific_dates", listOf("20th"), "Friday", "Off", "", null, "PAYE help"),
    ).copy(edit = base)

    private val hint = "Photo (JPEG, PNG, HEIC or WebP) or PDF · up to 5 MB"
    private val tag = "orgSettings.company"

    private fun scrollTo(node: String) {
        rule.onNodeWithTag("$tag.page").performScrollToNode(hasTestTag(node))
    }

    @Test fun theThreeButtonsDoWhatTheySay() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Company, settings, OrgEditState(mayEdit = true, logoHint = hint),
                OrgEditActions(pickLogoPhoto = { tapped += "photo" }, pickLogoPdf = { tapped += "pdf" }, removeLogo = { tapped += "remove" }),
                onBack = {},
            )
        }
        scrollTo("$tag.removeLogo")
        rule.onNodeWithText("Upload logo (JPEG)").performClick()
        rule.onNodeWithText("Upload PDF").performClick()
        rule.onNodeWithText("Remove logo").performClick()
        assertEquals(listOf("photo", "pdf", "remove"), tapped)
        scrollTo("$tag.logoFooter")
        rule.onNodeWithTag("$tag.logoFooter").assertTextEquals("$hint. Shown on Home and Site Audit report header.")
        rule.onNodeWithTag("$tag.logoPreview.none", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun aRefusalIsShownUnderTheCardAndARemovalCanBeSaved() {
        val saved = mutableListOf<Any>()
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Company, settings,
                OrgEditState(
                    mayEdit = true, gates = mapOf(OrgSettingsSave.Company to ActionGate.Enabled),
                    logo = CompanyLogoChange.Remove, logoProblem = LogoProblem.Words("This file is too large."),
                ),
                OrgEditActions(save = { saved += it }), onBack = {},
            )
        }
        scrollTo("$tag.logoProblem")
        rule.onNodeWithTag("$tag.logoProblem").assertTextEquals("This file is too large.")
        rule.onNodeWithTag("$tag.save").performClick()
        assertEquals(listOf<Any>(OrgSettingsSave.Company), saved)
    }

    @Test fun aPickedPdfShowsTheDocumentIconAndTheButtonsWaitWhileSaving() {
        val pdf = UploadSource(File.createTempFile("logo", ".pdf"), "letterhead.pdf", "application/pdf", photo = false)
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Company, settings,
                OrgEditState(mayEdit = true, logo = CompanyLogoChange.Upload(pdf, "application/pdf"), saving = OrgSettingsSave.Company),
                OrgEditActions(), onBack = {},
            )
        }
        scrollTo("$tag.logoCard")
        rule.onNodeWithTag("$tag.logoPreview.pdf", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("$tag.uploadLogoJPEG").assertIsNotEnabled()
        rule.onNodeWithTag("$tag.removeLogo").assertIsNotEnabled()
    }

    /** Review of #353 (2): Save stays off while a picked logo is still being copied or checked. */
    @Test fun saveStaysOffWhileALogoIsBeingPicked() {
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Company, settings,
                OrgEditState(
                    mayEdit = true, gates = mapOf(OrgSettingsSave.Company to ActionGate.Enabled),
                    company = base.company.copy(name = "Acme Ltd"), logoChecking = true,
                ),
                OrgEditActions(), onBack = {},
            )
        }
        rule.onNodeWithTag("$tag.save").assertIsNotEnabled()
        scrollTo("$tag.logoChecking")
        rule.onNodeWithTag("$tag.logoChecking").assertTextEquals("Checking the file…")
    }

    /** Review of #353 (5): the logo's own words for a Storage failure with no message. */
    @Test fun aLogoUploadFailureWithNoWordsSaysSo() {
        rule.setContent {
            OrgSettingsEditContent(
                OrgSection.Company, settings,
                OrgEditState(mayEdit = true, notes = mapOf(OrgSettingsSave.Company to OrgNote.LogoFailed(""))),
                OrgEditActions(), onBack = {},
            )
        }
        scrollTo("$tag.note")
        rule.onNodeWithTag("$tag.note").assertTextEquals("Couldn't upload the logo — try again")
    }

    private val pdfLogo = "https://files.example.invalid/o/organizations%2Forg%2Fbranding%2Flogo.PDF?alt=media"

    /** Known issue #443 (3), as iOS `CompanyLogoPreviewLabel`: a stored PDF says so, in place of the photo icon. */
    @Test fun aStoredPdfLogoSaysWhatItIs() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(OrgSection.Company, settings.copy(logoUrl = pdfLogo), OrgEditState(mayEdit = true, logoHint = hint), OrgEditActions(), onBack = {})
    }) { _ ->
        scrollTo("$tag.logoCard")
        rule.onNodeWithTag("$tag.logoPreview.storedPdf").assertTextEquals("PDF logo")
        rule.onNodeWithTag("$tag.logoPreview.none", useUnmergedTree = true).assertDoesNotExist()
        rule.assertTextsNotCut("$tag.logoCard")
    }

    /** The host is never there: the first try fails, and the card says so rather than that there is no logo. */
    @Test fun aLogoThatDoesNotComeSaysSo() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(
            OrgSection.Company, settings.copy(logoUrl = "http://127.0.0.1:1/logo.png"), OrgEditState(mayEdit = true, logoHint = hint), OrgEditActions(), onBack = {},
        )
    }) { _ ->
        scrollTo("$tag.logoCard")
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("$tag.logoPreview.notLoaded").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("$tag.logoPreview.notLoaded").assertTextEquals("Couldn't load")
        rule.assertTextsNotCut("$tag.logoCard")
    }

    @Test fun theLogoCardFitsEveryPhone() = rule.showUnderEachCondition(content = {
        OrgSettingsEditContent(
            OrgSection.Company, settings,
            OrgEditState(mayEdit = true, logoHint = hint, logoProblem = LogoProblem.Words("This type of file cannot be uploaded. Use a photo (JPEG, PNG, HEIC or WebP) or a PDF, up to 5 MB.")),
            OrgEditActions(), onBack = {},
        )
    }) { _ ->
        for (node in listOf("$tag.uploadLogoJPEG", "$tag.uploadLogoPDF", "$tag.removeLogo")) {
            scrollTo(node)
            rule.onNodeWithTag(node).assertUsable()
        }
        scrollTo("$tag.logoCard")
        rule.assertTextsNotCut("$tag.logoCard")
        scrollTo("$tag.logoFooter")
        rule.assertTextsNotCut("$tag.logoFooter")
        scrollTo("$tag.logoProblem")
        rule.assertTextsNotCut("$tag.logoProblem")
    }
}
