package us.projectplanner.android.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.DataHealth
import us.projectplanner.android.data.HomeCardsState
import us.projectplanner.android.rulebook.DataParitySummary
import us.projectplanner.android.rulebook.OnboardingChecklist
import us.projectplanner.android.rulebook.OnboardingItem
import us.projectplanner.android.rulebook.OrgComplianceReminder
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.profile.MyProfileContent
import us.projectplanner.android.ui.settings.DataHealthContent
import us.projectplanner.android.ui.tabs.MainTab

/** Home's Getting started and insurance cards, the Home profile page's gear and Settings › Data health, from plain state. */
@RunWith(AndroidJUnit4::class)
class HomeCardsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<HomeCardTarget>()

    private fun item(key: String, destination: String, done: Boolean, optional: Boolean = false) =
        OnboardingItem(key, "Title $key", "Detail $key", done, optional, destination)

    private val checklist = OnboardingChecklist(
        items = listOf(
            item("company", "companyDetails", done = true),
            item("workingHours", "workingHours", done = false),
            item("firstJob", "projects", done = false),
            item("accreditations", "insuranceAccreditations", done = false, optional = true),
        ),
        doneCount = 1, total = 4, progressLabel = "1 of 4 done", progress = 0.25, complete = false, ready = true,
        title = "Getting started", subtitle = "A few steps", raw = JsonObject(emptyMap()),
    )

    private val reminder = OrgComplianceReminder(2, "2 insurance or accreditation certificates need attention", "1 expired · 1 expiring within 30 days")

    private var retries = 0

    private fun show(state: HomeCardsState) = rule.setContent { Column { HomeCardsContent(state, onRetry = { retries++ }, onOpen = { opened += it }) } }

    @Test fun gettingStartedShowsTheRulebooksWordsAndOpensEachScreen() {
        show(HomeCardsState.Ready(checklist, "Optional", null))
        rule.onNodeWithTag("home.gettingStarted.title").assertTextEquals("Getting started")
        rule.onNodeWithTag("home.gettingStarted.progressLabel").assertTextEquals("1 of 4 done")
        rule.onNodeWithTag("home.gettingStarted.company.done", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("home.gettingStarted.workingHours.open", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Title accreditations · Optional", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("home.gettingStarted.company").performClick()
        rule.onNodeWithTag("home.gettingStarted.workingHours").performClick()
        rule.onNodeWithTag("home.gettingStarted.firstJob").performClick()
        rule.onNodeWithTag("home.gettingStarted.accreditations").performClick()
        assertEquals(
            listOf(
                HomeCardTarget.Open(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to "company")),
                HomeCardTarget.Open(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to "hours")),
                HomeCardTarget.Tab(MainTab.Projects.name),
                HomeCardTarget.Open(Routes.INSURANCE_ACCREDITATIONS, mapOf("title" to "Insurance & accreditations")),
            ),
            opened,
        )
        rule.onNodeWithTag("home.orgComplianceReminder").assertDoesNotExist()
    }

    @Test fun theInsuranceReminderOpensInsuranceAndAccreditations() {
        show(HomeCardsState.Ready(null, "Optional", reminder))
        rule.onNodeWithTag("home.gettingStarted").assertDoesNotExist()
        rule.onNodeWithTag("home.orgComplianceReminder.title", useUnmergedTree = true).assertTextEquals(reminder.title)
        rule.onNodeWithTag("home.orgComplianceReminder.detail", useUnmergedTree = true).assertTextEquals(reminder.detail)
        rule.onNodeWithTag("home.orgComplianceReminder").performClick()
        assertEquals(listOf(HomeCardTarget.Open(Routes.INSURANCE_ACCREDITATIONS, mapOf("title" to "Insurance & accreditations"))), opened)
    }

    @Test fun nothingToShowDrawsNothing() {
        show(HomeCardsState.Ready(null, "", null))
        rule.onNodeWithTag("home.gettingStarted").assertDoesNotExist()
        rule.onNodeWithTag("home.orgComplianceReminder").assertDoesNotExist()
        rule.onNodeWithTag("home.cards.rulesUnavailable").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        show(HomeCardsState.RulesUnavailable)
        rule.onNodeWithTag("home.cards.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("home.cards.retry").performClick()
        assertEquals("Try again asks the rulebook again", 1, retries)
    }

    @Test fun theHomeProfilePageHasAGearToSettings() {
        var settings = 0
        rule.setContent { MyProfileContent(AccountLoad.Loading, onBack = {}, onSettings = { settings++ }) }
        rule.onNodeWithTag("homeProfileCard.settings").performClick()
        assertEquals(1, settings)
    }

    @Test fun myProfileFromSettingsHasNoGear() {
        rule.setContent { MyProfileContent(AccountLoad.Loading, onBack = {}) }
        rule.onNodeWithTag("homeProfileCard.settings").assertDoesNotExist()
    }

    @Test fun theAvatarOpensTheProfile() {
        var taps = 0
        rule.setContent { HomeAvatarButton(HomeAvatar("Ada Admin", null), onClick = { taps++ }) }
        rule.onNodeWithTag("home.profile").performClick()
        assertEquals(1, taps)
    }

    @Test fun dataHealthShowsTheRulebooksSummaryWhileThePanelIsOn() {
        val summary = DataParitySummary("warning", "Data check: 1 list does not match the server (checked 14:05)", listOf("Projects: server 7, this device 6"))
        rule.setContent { DataHealthContent(AccountLoad.Ready(DataHealth(true, summary)), onBack = {}) }
        rule.onNodeWithTag("dataHealth.page").performScrollToNode(hasTestTag("dataHealth.dataCheck"))
        rule.onNodeWithTag("dataHealth.dataCheck.title").assertTextEquals(summary.title)
        rule.onNodeWithTag("dataHealth.dataCheck.line.0").assertTextEquals(summary.lines.single())
    }

    @Test fun checkNowRunsTheCheckAndSaysCheckingWhileItRuns() {
        val summary = DataParitySummary("none", "Data check has not run on this device yet.", emptyList())
        var presses = 0
        rule.setContent { DataHealthContent(AccountLoad.Ready(DataHealth(true, summary)), onBack = {}, onCheckNow = { presses++ }) }
        rule.onNodeWithTag("dataHealth.page").performScrollToNode(hasTestTag("dataHealth.dataCheck"))
        rule.onNodeWithText("Check now").assertIsEnabled().performClick()
        assertEquals(1, presses)
    }

    @Test fun checkNowIsOffWhileACheckRuns() {
        val summary = DataParitySummary("ok", "Data check: all lists match (checked 14:05)", emptyList())
        rule.setContent { DataHealthContent(AccountLoad.Ready(DataHealth(true, summary, checking = true)), onBack = {}) }
        rule.onNodeWithTag("dataHealth.page").performScrollToNode(hasTestTag("dataHealth.dataCheck"))
        rule.onNodeWithTag("dataCheck.checkNow").assertIsNotEnabled()
        rule.onNodeWithText("Checking…").assertIsDisplayed()
    }

    @Test fun dataHealthIsEmptyWhileThePanelIsOff() {
        rule.setContent { DataHealthContent(AccountLoad.Ready(DataHealth(false, null)), onBack = {}) }
        rule.onNodeWithTag("dataHealth.title").assertIsDisplayed()
        rule.onNodeWithTag("dataHealth.dataCheck").assertDoesNotExist()
    }

    @Test fun dataHealthWithNoRulesSaysSo() {
        rule.setContent { DataHealthContent(AccountLoad.RulesUnavailable, onBack = {}) }
        rule.onNodeWithTag("dataHealth.rulesUnavailable").assertIsDisplayed()
    }
}
