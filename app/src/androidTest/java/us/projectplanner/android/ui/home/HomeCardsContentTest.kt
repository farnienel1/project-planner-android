package us.projectplanner.android.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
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
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextSize
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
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

    private val withHide = HomeCardsState.Ready(
        checklist, "Optional", null,
        hideLabel = "Hide",
        hideConfirm = "Hide the Getting started card? You can still do every step from Settings.",
    )

    @Test fun hideAsksFirstAndHidesOnlyOnHide() {
        var hides = 0
        rule.setContent { Column { HomeCardsContent(withHide, onRetry = {}, onOpen = { opened += it }, onHide = { hides++ }) } }
        rule.onNodeWithTag("home.gettingStarted.hide").assertTextEquals("Hide").performClick()
        rule.onNodeWithTag("home.gettingStarted.hideConfirm.question").assertTextEquals(withHide.hideConfirm)
        rule.onNodeWithTag("home.gettingStarted.hideConfirm.cancel").performClick()
        rule.onNodeWithTag("home.gettingStarted.hideConfirm.question").assertDoesNotExist()
        assertEquals("Cancel hides nothing", 0, hides)
        rule.onNodeWithTag("home.gettingStarted.hide").performClick()
        rule.onNodeWithTag("home.gettingStarted.hideConfirm.hide").assertTextEquals("Hide").performClick()
        assertEquals(1, hides)
        rule.onNodeWithTag("home.gettingStarted.hideConfirm.question").assertDoesNotExist()
        assertEquals("Hide opens nothing", emptyList<HomeCardTarget>(), opened)
    }

    @Test fun aRefusedHideSaysSoUnderTheItems() {
        rule.setContent { Column { HomeCardsContent(withHide, onRetry = {}, onOpen = {}, hideProblem = HideProblem.NotHidden) } }
        rule.onNodeWithTag("home.gettingStarted.hideError").assertTextEquals("Could not hide the card. Try again.")
    }

    @Test fun aHideWithoutTheRulesSaysSo() {
        rule.setContent { Column { HomeCardsContent(withHide, onRetry = {}, onOpen = {}, hideProblem = HideProblem.RulesUnavailable) } }
        rule.onNodeWithTag("home.gettingStarted.hideError").assertTextEquals("Couldn't load the rules — try again")
    }

    /** The card with Hide, its items and the refusal at the largest text, in dark mode and on a small phone. */
    @Test fun gettingStartedStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        var hides = 0
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxSize().background(PPInk.Page).verticalScroll(rememberScrollState())) {
                HomeCardsContent(withHide, onRetry = {}, onOpen = {}, hideProblem = HideProblem.NotHidden, onHide = { hides++ })
            }
        }) { _ ->
            rule.onNodeWithTag("home.gettingStarted.title").assertUsable().assertTextNotCut()
            for (key in listOf("company", "workingHours", "firstJob", "accreditations")) {
                rule.onNodeWithTag("home.gettingStarted.$key").assertUsable()
            }
            rule.onNodeWithTag("home.gettingStarted.hideError").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("home.gettingStarted.hide").assertUsable().performClick()
            rule.onNodeWithTag("home.gettingStarted.hideConfirm.hide").assertIsDisplayed().performClick()
        }
        assertEquals(PhoneCondition.entries.size, hides)
    }

    /**
     * The card as the rulebook words it for a new company (1.143.0 `onboardingChecklist`, run with node: company "Acme
     * Build", one person besides the creator, one job, no certificates), now that Android passes the team count (P35):
     * every title, detail and button keeps its words whole at the largest text, in dark mode and on a small phone.
     */
    @Test fun theRulebooksSixStepsKeepTheirWordsWholeUnderEachCondition() {
        val steps = listOf(
            OnboardingItem("company", "Add your company details and logo", "Name, office address and logo — shown on reports and emails.", false, false, "companyDetails"),
            OnboardingItem("workingHours", "Set your working hours", "The working day, lunch break and overtime rates used for pay.", false, false, "workingHours"),
            OnboardingItem("payRuns", "Set the PAYE payday and payment runs", "When timesheets close and people are paid.", false, false, "paymentRuns"),
            OnboardingItem("team", "Invite your team", "Add your managers and operatives.", true, false, "manageUsers"),
            OnboardingItem("firstJob", "Add your first project or small works", "Then book people onto it.", true, false, "projects"),
            OnboardingItem("accreditations", "Add insurance & accreditations", "Keep your certificates ready to share. We remind you before they expire.", false, true, "insuranceAccreditations"),
        )
        val real = HomeCardsState.Ready(
            checklist.copy(
                items = steps, doneCount = 2, total = 6, progressLabel = "2 of 6 done", progress = 1.0 / 3,
                subtitle = "A few steps to set up your company. Each one ticks itself off when it’s done.",
            ),
            "Optional", null, hideLabel = "Hide", hideConfirm = withHide.hideConfirm,
        )
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxSize().background(PPInk.Page).verticalScroll(rememberScrollState())) {
                HomeCardsContent(real, onRetry = {}, onOpen = { opened += it })
            }
        }) { _ ->
            rule.onNodeWithTag("home.gettingStarted.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("home.gettingStarted.progressLabel").assertUsable().assertTextNotCut()
            rule.assertTextsNotCut("home.gettingStarted.hide")
            for (step in steps) {
                rule.onNodeWithTag("home.gettingStarted.${step.key}").assertUsable()
                rule.assertTextsNotCut("home.gettingStarted.${step.key}")
            }
        }
        rule.onNodeWithTag("home.gettingStarted.team").assertUsable().performClick()
        rule.onNodeWithTag("home.gettingStarted.payRuns").assertUsable().performClick()
        assertEquals(
            listOf(
                HomeCardTarget.Open(Routes.MANAGE_USERS),
                HomeCardTarget.Open(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to "payRuns")),
            ),
            opened,
        )
    }

    /** No team count answer: the card's place says so with Try again, and the insurance reminder still shows. */
    @Test fun noTeamCountAnswerSaysSoInTheCardsPlaceAndKeepsTheReminder() {
        show(HomeCardsState.Ready(null, "Optional", reminder, gettingStartedRulesUnavailable = true))
        rule.onNodeWithTag("home.gettingStarted.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("home.gettingStarted").assertDoesNotExist()
        rule.onNodeWithTag("home.cards.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithTag("home.orgComplianceReminder.title", useUnmergedTree = true).assertTextEquals(reminder.title)
        rule.onNodeWithTag("home.gettingStarted.rulesUnavailable.retry").performClick()
        assertEquals(1, retries)
    }

    @Test fun noTeamCountAnswerStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxSize().background(PPInk.Page).verticalScroll(rememberScrollState())) {
                HomeCardsContent(HomeCardsState.Ready(null, "Optional", reminder, gettingStartedRulesUnavailable = true), onRetry = {}, onOpen = {})
            }
        }) { _ ->
            rule.assertTextsNotCut("home.gettingStarted.rulesUnavailable")
            rule.onNodeWithTag("home.gettingStarted.rulesUnavailable.retry").assertUsable()
            rule.onNodeWithTag("home.orgComplianceReminder").assertUsable()
        }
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

    /** iOS `HomeProfileCardSheet`: the gear and "Done" in the bar, no back chevron. */
    @Test fun theHomeProfilePageHasAGearToSettingsAndDone() {
        var settings = 0
        var closed = 0
        rule.showUnderEachCondition(content = { MyProfileContent(AccountLoad.Loading, onBack = { closed++ }, onSettings = { settings++ }) }) {
            rule.onNodeWithTag("settingsProfileDetail.back").assertDoesNotExist()
            rule.onNodeWithTag("settingsProfileDetail.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("homeProfileCard.settings").assertUsable().performClick()
            rule.onNodeWithTag("homeProfileCard.done").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size to PhoneCondition.entries.size, settings to closed)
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

    /** iOS `HomeView` (the header's `Text(profileInitials)`): 13 points, medium, white on blue. */
    @Test fun theAvatarsLettersAreThePhonesSizeAndWeight() {
        rule.setContent { HomeAvatarButton(HomeAvatar("Ada Admin", null), onClick = {}) }
        rule.onNodeWithTag("home.profile.initials", useUnmergedTree = true).assertTextEquals("AA")
        rule.assertTextSize("home.profile.initials", 13.sp)
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag("home.profile.initials", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertEquals(FontWeight.Medium, layouts.single().layoutInput.style.fontWeight)
    }

    /**
     * Both cards stand 32 from the screen's edge, as on the iPhone (their own 16 inside the sheet's 16); at the largest
     * text 16, so the longest words stay whole.
     */
    @Test fun theCardsStandWhereTheIPhonesDo() {
        var scale by mutableStateOf(1f)
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    HomeCardsContent(HomeCardsState.Ready(checklist, "Optional", reminder), onRetry = {}, onOpen = {})
                }
            }
        }
        // The Getting started card's tag is inside its own padding of 14.
        fun left(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().left.value
        assertEquals(32f + 14f, left("home.gettingStarted"), 0.6f)
        assertEquals(32f, left("home.orgComplianceReminder"), 0.6f)
        rule.runOnIdle { scale = 2f }
        assertEquals(16f + 14f, left("home.gettingStarted"), 0.6f)
        assertEquals(16f, left("home.orgComplianceReminder"), 0.6f)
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
