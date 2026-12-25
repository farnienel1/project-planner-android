package us.projectplanner.android.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HomeChips
import us.projectplanner.android.data.HomeCustomise
import us.projectplanner.android.data.HomeCustomiseMetric
import us.projectplanner.android.data.HomeFiguresState
import us.projectplanner.android.data.HomeOverviewState
import us.projectplanner.android.rulebook.HomeOverviewPill
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertCornerRadius
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsMatchIosLimit
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.theme.PPColor

/**
 * Home's "Today's overview" figures, Heads up / On track, the Warnings and Tasks chips and the admin's "Dashboard
 * metrics" sheet, from plain state (the words are the rulebook's; the layout is iOS `HomeView` :796–940 and
 * `AdminHomeOverviewCustomizeSheet`).
 */
@RunWith(AndroidJUnit4::class)
class HomeFiguresContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    companion object {
        private val metrics = listOf(
            HomeCustomiseMetric("tasksDueTodayPersonal", "Tasks Due Today (My Tasks)", "Tasks Due Today", 1),
            HomeCustomiseMetric("tasksDueWeekPersonal", "Tasks Due This Week (My Tasks)", "Tasks Due This Week", 2),
            HomeCustomiseMetric("warnings", "Warnings", "Warnings", null),
            HomeCustomiseMetric("operativesOnSite", "People on Site (Operatives + Managers)", "People on Site", 5),
            HomeCustomiseMetric("managersOnAL", "Managers on AL", "Managers on AL", 0),
        )

        val adminFigures = HomeFiguresState.Ready(
            figures = listOf(
                HomeOverviewPill("tasksDueTodayPersonal", "Tasks Due Today", 1),
                HomeOverviewPill("operativesOnSite", "People on Site", 12),
                HomeOverviewPill("warnings", "Warnings", null),
            ),
            status = "Heads up",
            customise = HomeCustomise(listOf("tasksDueTodayPersonal", "operativesOnSite", "warnings"), 3, metrics),
            fromCache = false,
        )

        val operativeFigures = HomeFiguresState.Ready(
            figures = listOf(
                HomeOverviewPill("tasksDueToday", "Tasks Due Today", 0),
                HomeOverviewPill("tasksDueThisWeek", "Tasks Due This Week", 0),
                HomeOverviewPill("tasksOverdue", "My Tasks Overdue", 0),
            ),
            status = "On track",
            customise = null,
            fromCache = false,
        )

        val adminChips = HomeChips(showWarnings = true, warnings = "3 active", tasks = null)
        val operativeChips = HomeChips(showWarnings = false, warnings = null, tasks = null)
    }

    private val overview = HomeOverviewState.Ready(4, emptyList(), siteMapCard = true, maintenanceTeaser = true, fromCache = false)
    private var customised = 0
    private var warnings = 0
    private var tasks = 0
    private var retries = 0

    private fun show(figures: HomeFiguresState, state: HomeOverviewState = overview, chips: HomeChips = adminChips) = rule.setContent {
        Column(Modifier.fillMaxWidth().background(PPColor.Navy).padding(16.dp)) {
            HomeOverviewTitle(state, figures = figures, onCustomise = { customised++ }, onRetry = { retries++ })
            HomeStatusChips(chips, onWarnings = { warnings++ }, onTasks = { tasks++ }, modifier = Modifier.padding(top = 18.dp))
        }
    }

    @Test fun anAdminSeesTheirChosenFiguresTheStatusAndTheGear() {
        show(adminFigures)
        rule.onNodeWithTag("home.figure.tasksDueTodayPersonal.value", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("home.figure.operativesOnSite.title", useUnmergedTree = true).assertTextEquals("People on Site")
        rule.onNodeWithTag("home.figure.operativesOnSite.value", useUnmergedTree = true).assertTextEquals("12")
        // No number yet (the scan is running): iOS's dash.
        rule.onNodeWithTag("home.figure.warnings.value", useUnmergedTree = true).assertTextEquals("–")
        rule.onNodeWithTag("home.status.text", useUnmergedTree = true).assertTextEquals("Heads up")
        rule.onNodeWithTag("home.customize").performClick()
        assertEquals(1, customised)
    }

    @Test fun theWarningsChipShowsTheRulebooksWordsAsNumberAndUnit() {
        show(adminFigures)
        rule.onNodeWithTag("home.warnings.title", useUnmergedTree = true).assertTextEquals("Warnings")
        rule.onNodeWithTag("home.warnings.value", useUnmergedTree = true).assertTextEquals("3")
        rule.onNodeWithTag("home.warnings.unit", useUnmergedTree = true).assertTextEquals("active")
        rule.onNodeWithTag("home.warnings").performClick()
        assertEquals(1, warnings)
    }

    @Test fun wordsThatAreNotACountAreShownWhole() {
        show(adminFigures, chips = adminChips.copy(warnings = "Scanning…"))
        rule.onNodeWithTag("home.warnings.value", useUnmergedTree = true).assertTextEquals("Scanning…")
        rule.onNodeWithTag("home.warnings.unit", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theTasksChipOpensTasksAndShowsADashWithoutAnAnswer() {
        show(adminFigures)
        rule.onNodeWithTag("home.tasks.title", useUnmergedTree = true).assertTextEquals("Tasks")
        // No `homePendingTasks` words: iOS's dash, no number made up here.
        rule.onNodeWithTag("home.tasks.value", useUnmergedTree = true).assertTextEquals("–")
        rule.onNodeWithTag("home.tasks").performClick()
        assertEquals(1, tasks)
    }

    @Test fun theTasksChipShowsTheRulebooksPendingWordsAsNumberAndUnit() {
        // P208: `homePendingTasks`' label, drawn as iOS draws "\(assignedTasksCount) pending".
        show(adminFigures, chips = adminChips.copy(tasks = "5 pending"))
        rule.onNodeWithTag("home.tasks.value", useUnmergedTree = true).assertTextEquals("5")
        rule.onNodeWithTag("home.tasks.unit", useUnmergedTree = true).assertTextEquals("pending")
    }

    @Test fun anOperativeSeesTheirFiguresOnTrackAndNoGearOrWarningsChip() {
        show(operativeFigures, chips = operativeChips)
        rule.onNodeWithTag("home.figure.tasksOverdue.title", useUnmergedTree = true).assertTextEquals("My Tasks Overdue")
        rule.onNodeWithTag("home.status.text", useUnmergedTree = true).assertTextEquals("On track")
        rule.onNodeWithTag("home.customize").assertDoesNotExist()
        rule.onNodeWithTag("home.warnings").assertDoesNotExist()
        rule.onNodeWithTag("home.tasks").assertIsDisplayed()
    }

    @Test fun aManagersOpenTasksFigureIsShownWithADashUntilTheRulebookCountsIt() {
        // `homeOverviewPills` gives every row; a row with no count is drawn "–", never a made-up number.
        show(operativeFigures.copy(figures = listOf(
            HomeOverviewPill("tasksDueToday", "Tasks Due Today", 1),
            HomeOverviewPill("tasksDueThisWeek", "Tasks Due This Week", 2),
            HomeOverviewPill("assignedTasks", "Open Tasks (My Tasks)", null),
        )))
        rule.onNodeWithTag("home.figure.assignedTasks.title", useUnmergedTree = true).assertTextEquals("Open Tasks (My Tasks)")
        rule.onNodeWithTag("home.figure.assignedTasks.value", useUnmergedTree = true).assertTextEquals("–")
    }

    @Test fun whileTheFiguresLoadNothingIsGuessedButTheChipsStay() {
        show(HomeFiguresState.Loading)
        rule.onNodeWithTag("home.overview.count").assertTextEquals("4")
        rule.onNodeWithTag("home.figures").assertDoesNotExist()
        rule.onNodeWithTag("home.status").assertDoesNotExist()
        rule.onNodeWithTag("home.figures.rulesUnavailable").assertDoesNotExist()
        // iOS `homeSecondaryStatusRow` draws both chips whatever the figures do.
        rule.onNodeWithTag("home.warnings").assertIsDisplayed()
        rule.onNodeWithTag("home.tasks").assertIsDisplayed()
    }

    @Test fun noAnswerSaysCouldntLoadTheRulesAndTriesAgainWithTheChipsStillThere() {
        show(HomeFiguresState.RulesUnavailable, chips = adminChips.copy(warnings = null))
        rule.onNodeWithTag("home.figures.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("home.figures").assertDoesNotExist()
        // A chip with no number shows "–" and still opens its page.
        rule.onNodeWithTag("home.warnings.value", useUnmergedTree = true).assertTextEquals("–")
        rule.onNodeWithTag("home.warnings").performClick()
        assertEquals(1, warnings)
        rule.onNodeWithTag("home.figures.retry").performClick()
        assertEquals(1, retries)
    }

    // MARK: The ⚙ sheet

    private var added = mutableListOf<String>()
    private var removed = mutableListOf<String>()
    private var saves = 0
    private var cancels = 0

    private fun showSheet(draft: List<String>, customise: HomeCustomise = adminFigures.customise!!) = rule.setContent {
        HomeMetricsSheetContent(customise, draft, onAdd = { added += it }, onRemove = { removed += it }, onSave = { saves++ }, onCancel = { cancels++ })
    }

    @Test fun theSheetShowsTheChosenFiguresAndTheOthersToAdd() {
        showSheet(listOf("tasksDueTodayPersonal", "operativesOnSite"))
        rule.onNodeWithTag("home.metrics.title").assertTextEquals("Dashboard metrics")
        rule.onNodeWithTag("home.metrics.shown").assertTextEquals("Shown on home (up to 3)")
        rule.onNodeWithTag("home.metrics.chosen.operativesOnSite").assertExists()
        // One free place: one dashed slot.
        rule.onNodeWithTag("home.metrics.empty").assertExists()
        rule.onNodeWithTag("home.metrics.row.operativesOnSite").assertDoesNotExist()
        rule.onNodeWithTag("home.metrics.row.managersOnAL.title", useUnmergedTree = true).assertTextEquals("Managers on AL")
        rule.onNodeWithTag("home.metrics.row.managersOnAL.current", useUnmergedTree = true).assertTextEquals("Current: 0")
        rule.onNodeWithTag("home.metrics.row.warnings.current", useUnmergedTree = true).assertTextEquals("Current: –")
        rule.onNodeWithTag("home.metrics.add.managersOnAL").performClick()
        rule.onNodeWithTag("home.metrics.remove.operativesOnSite").performClick()
        rule.onNodeWithTag("home.metrics.save").performClick()
        rule.onNodeWithTag("home.metrics.cancel").performClick()
        assertEquals(listOf("managersOnAL"), added)
        assertEquals(listOf("operativesOnSite"), removed)
        assertEquals(listOf(1, 1), listOf(saves, cancels))
    }

    /** iOS `PPMetrics.cardRadius` round "Add metrics" (HomeOverviewCustomization.swift:139). */
    @Test fun theListOfFiguresToAddHasThePhonesCorners() {
        rule.setContent {
            Box(Modifier.background(PPInk.Page)) {
                HomeMetricsSheetContent(adminFigures.customise!!, listOf("operativesOnSite"), onAdd = {}, onRemove = {}, onSave = {}, onCancel = {})
            }
        }
        rule.onNodeWithTag("home.metrics.addable").performScrollTo()
        rule.assertCornerRadius("home.metrics.addable", 22.dp)
    }

    @Test fun atTheMaximumNothingMoreCanBeAdded() {
        showSheet(listOf("tasksDueTodayPersonal", "operativesOnSite", "warnings"))
        rule.onNodeWithTag("home.metrics.empty").assertDoesNotExist()
        rule.onNodeWithTag("home.metrics.add.managersOnAL").assertIsNotEnabled()
    }

    @Test fun theLastChosenFigureCannotBeRemovedAndNothingChosenCannotBeSaved() {
        showSheet(listOf("operativesOnSite"))
        rule.onNodeWithTag("home.metrics.remove.operativesOnSite").assertDoesNotExist()
        rule.onNodeWithTag("home.metrics.save").assertIsEnabled()
    }

    @Test fun anEmptyDraftCannotBeSaved() {
        showSheet(emptyList())
        rule.onNodeWithTag("home.metrics.save").assertIsNotEnabled()
    }

    /**
     * Launch checklist 6.7: the figures, the pill, the ⚙ and the chips at the largest text, in dark mode and on a small
     * phone: each can be reached and pressed; the figure titles follow iOS's limit and the chips' words are drawn whole.
     */
    @Test fun theFiguresStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxSize().background(PPInk.Page).verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().background(PPColor.Navy).padding(16.dp)) {
                    HomeOverviewTitle(overview, figures = adminFigures, onCustomise = { customised++ })
                    HomeStatusChips(adminChips, onWarnings = { warnings++ }, onTasks = { tasks++ }, modifier = Modifier.padding(top = 18.dp))
                }
            }
        }) { _ ->
            rule.onNodeWithTag("home.customize").assertUsable().performClick()
            rule.onNodeWithTag("home.status.text", useUnmergedTree = true).assertTextNotCut()
            for (id in listOf("tasksDueTodayPersonal", "operativesOnSite", "warnings")) {
                rule.onNodeWithTag("home.figure.$id").assertUsable()
                rule.onNodeWithTag("home.figure.$id.value", useUnmergedTree = true).assertTextNotCut()
                // iOS `PPStat` label: `.lineLimit(2)`, no scale factor (PPHomeComponents.swift :205–207), so SwiftUI
                // breaks a word too long for the column.
                rule.onNodeWithTag("home.figure.$id.title", useUnmergedTree = true)
                    .assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true)
            }
            rule.onNodeWithTag("home.warnings").assertUsable().performClick()
            rule.onNodeWithTag("home.tasks").assertUsable().performClick()
            // iOS `PPStatusChipLabel`: no line limit and no scale factor (PPHomeComponents.swift :247–275).
            rule.assertTextsMatchIosLimit("home.chips", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
        }
        val times = PhoneCondition.entries.size
        assertEquals(listOf(times, times, times), listOf(customised, warnings, tasks))
    }

    /** A big company's figures read "128", not "12", at every text size on a small phone. */
    @Test fun aThreeDigitFigureIsNeverCut() {
        val big = adminFigures.copy(figures = adminFigures.figures.map { it.copy(value = 128) })
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxWidth().background(PPColor.Navy).padding(16.dp)) { HomeOverviewTitle(overview, figures = big, onCustomise = {}) }
        }) {
            for (figure in big.figures) {
                rule.onNodeWithTag("home.figure.${figure.id}.value", useUnmergedTree = true).assertTextEquals("128").assertTextNotCut()
            }
        }
    }

    /** Launch checklist 6.7 for the ⚙ sheet: every button can be reached and pressed under each condition. */
    @Test fun theSheetStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            HomeMetricsSheetContent(adminFigures.customise!!, listOf("tasksDueTodayPersonal", "operativesOnSite"), onAdd = { added += it }, onRemove = { removed += it }, onSave = { saves++ }, onCancel = { cancels++ })
        }) { _ ->
            rule.onNodeWithTag("home.metrics.cancel").assertUsable()
            rule.onNodeWithTag("home.metrics.save").assertUsable()
            // iOS inline navigation title: one line, cut with "…".
            rule.onNodeWithTag("home.metrics.title").assertTextMatchesIosLimit(lines = 1, ellipsis = true)
            rule.onNodeWithTag("home.metrics.remove.operativesOnSite").assertUsable()
            rule.onNodeWithTag("home.metrics.row.managersOnAL.title", useUnmergedTree = true).assertUsable().assertTextNotCut()
            rule.onNodeWithTag("home.metrics.add.managersOnAL").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, added.size)
    }
}
