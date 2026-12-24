package us.projectplanner.android.ui.home

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.HomeTaskLimitBanner
import us.projectplanner.android.rulebook.HomeTaskLimitRow
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextSize
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

/**
 * Home's Quick actions (RULEBOOK §38, P207), the "+" sheet and the admins' task-limit banner (P209), from plain state:
 * the tiles, their order and words, what may be added and removed are the rulebook's; the layout is iOS `HomeView`
 * `quickActionsHeaderRow`, `quickActionsIconGrid`, `quickActionCustomizeTile`, `HomeQuickActionAddSheet` and
 * `taskLimitWarningBanner`.
 */
@RunWith(AndroidJUnit4::class)
class HomeQuickActionsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ready = HomeQuickActionsState.Ready(
        tiles = listOf(
            HomeQuickTile("staff-weekly", "Weekly\nreport"),
            HomeQuickTile("staff-daily", "Daily\noverview"),
            HomeQuickTile("staff-tasks", "Tasks"),
            HomeQuickTile("staff-projects", "Projects"),
            HomeQuickTile("staff-subs", "Sub\ncontractors"),
            HomeQuickTile("staff-qualifications", "Qualifi-\ncations"),
        ),
        addable = listOf(HomeQuickTile("staff-add-user", "Add\nuser"), HomeQuickTile("staff-help", "Help")),
        removable = setOf("staff-weekly", "staff-daily", "staff-tasks", "staff-projects", "staff-subs"),
    )

    private val opened = mutableListOf<String>()
    private val removed = mutableListOf<String>()
    private val moved = mutableListOf<Pair<String, String>>()
    private var menus = 0
    private var customises = 0
    private var adds = 0
    private var retries = 0

    private fun show(state: HomeQuickActionsState, customising: Boolean = false) = rule.setContent {
        Column(Modifier.fillMaxSize().background(PPInk.Page).padding(16.dp).verticalScroll(rememberScrollState())) {
            HomeQuickActionsHeader(
                customising = customising,
                canAdd = (state as? HomeQuickActionsState.Ready)?.addable?.isNotEmpty() == true,
                onAdd = { adds++ },
                onMainMenu = { menus++ },
                onCustomise = { customises++ },
            )
            HomeQuickActionsGrid(
                state,
                customising = customising,
                onOpen = { opened += it },
                onRemove = { removed += it },
                onMove = { from, to -> moved += from to to },
                onRetry = { retries++ },
            )
        }
    }

    @Test fun theTilesAreTheRulebooksInItsOrderAndATapOpensOne() {
        show(ready)
        rule.onNodeWithTag("home.row.staff-weekly.title", useUnmergedTree = true).assertTextEquals("Weekly\nreport")
        rule.onNodeWithTag("home.row.staff-qualifications.title", useUnmergedTree = true).assertTextEquals("Qualifi-\ncations")
        rule.onNodeWithTag("home.row.staff-tasks").performClick()
        assertEquals(listOf("staff-tasks"), opened)
        // Not customising: no remove badge, no "+".
        rule.onNodeWithTag("home.removeFromQuickActions.staff-tasks", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("home.addQuickAction").assertDoesNotExist()
    }

    /** iOS `PPQuickActionTile`: the 58-point tile stands on a soft shadow of its own colour (`lifted: true`). */
    @Test fun theTilesAreLiftedOffThePage() {
        show(ready)
        rule.onNodeWithTag("home.row.staff-daily").assertUsable()
        rule.assertLiftedTile("home.row.staff-daily", PPFamily.Plan)
    }

    @Test fun mainMenuAndCustomiseAreAboveTheGrid() {
        show(ready)
        rule.onNodeWithTag("home.mainMenu").performClick()
        rule.onNodeWithTag("home.done2").assertTextEquals("Customise").performClick()
        assertEquals(listOf(1, 1), listOf(menus, customises))
    }

    @Test fun customisingShowsRemoveOnlyWhereTheRulebookAllowsAndDoneAndPlus() {
        show(ready, customising = true)
        rule.onNodeWithTag("home.done2").assertTextEquals("Done")
        rule.onNodeWithTag("home.removeFromQuickActions.staff-weekly", useUnmergedTree = true).performClick()
        assertEquals(listOf("staff-weekly"), removed)
        // `homeQuickActionRemovable` said no (an operative's standard tile, say): no badge.
        rule.onNodeWithTag("home.removeFromQuickActions.staff-qualifications", useUnmergedTree = true).assertDoesNotExist()
        // A tap opens nothing while customising.
        rule.onNodeWithTag("home.row.staff-tasks").performClick()
        assertEquals(emptyList<String>(), opened)
        rule.onNodeWithTag("home.addQuickAction").performClick()
        assertEquals(1, adds)
    }

    @Test fun talkBackMovesAreOnTheLabelledTileWhileCustomising() {
        show(ready, customising = true)
        val tile = rule.onNodeWithTag("home.row.staff-daily").fetchSemanticsNode()
        assertEquals(listOf("Daily overview"), tile.config.getOrNull(SemanticsProperties.ContentDescription))
        val actions = tile.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move earlier", "Move later"), actions.map { it.label })
        actions.first { it.label == "Move earlier" }.action()
        assertEquals(listOf("staff-daily" to "staff-weekly"), moved)
        // The first tile has nowhere earlier to go.
        val first = rule.onNodeWithTag("home.row.staff-weekly").fetchSemanticsNode()
        assertEquals(listOf("Move later"), first.config[SemanticsActions.CustomActions].map { it.label })
    }

    @Test fun outsideCustomiseATileHasItsWordsAndNoMoves() {
        show(ready)
        val tile = rule.onNodeWithTag("home.row.staff-daily").fetchSemanticsNode()
        assertEquals(listOf("Daily overview"), tile.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(null, tile.config.getOrNull(SemanticsActions.CustomActions))
    }

    @Test fun nothingToAddHidesThePlus() {
        show(ready.copy(addable = emptyList()), customising = true)
        rule.onNodeWithTag("home.addQuickAction").assertDoesNotExist()
    }

    @Test fun whileLoadingNothingIsGuessedAndNoAnswerSaysSo() {
        show(HomeQuickActionsState.Loading)
        rule.onNodeWithTag("home.quickActions").assertDoesNotExist()
        rule.onNodeWithTag("home.quickActions.header").assertIsDisplayed()
        // Never a blank space under the heading while the rulebook answers.
        rule.onNodeWithTag("home.quickActions.loading").assertIsDisplayed()
    }

    @Test fun noAnswerSaysCouldntLoadTheRulesAndTriesAgain() {
        show(HomeQuickActionsState.RulesUnavailable)
        rule.onNodeWithTag("home.quickActions.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("home.quickActions.retry").performClick()
        assertEquals(1, retries)
    }

    @Test fun theAddSheetListsWhatCanBeAddedOrSaysThereIsNoMore() {
        val picked = mutableListOf<String>()
        var cancels = 0
        rule.setContent { HomeQuickActionAddContent(ready.addable, onPick = { picked += it }, onCancel = { cancels++ }) }
        rule.onNodeWithTag("homeQuickActionAdd.title").assertTextEquals("Add quick action")
        rule.onNodeWithTag("homeQuickActionAdd.staff-add-user").performClick()
        rule.onNodeWithTag("homeQuickActionAdd.cancel").performClick()
        assertEquals(listOf("staff-add-user"), picked)
        assertEquals(1, cancels)
    }

    @Test fun theAddSheetStaysUsableUnderEachCondition() {
        val picked = mutableListOf<String>()
        rule.showUnderEachCondition(content = { HomeQuickActionAddContent(ready.addable, onPick = { picked += it }, onCancel = {}) }) {
            rule.onNodeWithTag("homeQuickActionAdd.cancel").assertUsable()
            rule.onNodeWithTag("homeQuickActionAdd.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("homeQuickActionAdd.staff-add-user").assertUsable().performClick()
            rule.assertTextsNotCut("homeQuickActionAdd.staff-add-user")
        }
        assertEquals(PhoneCondition.entries.map { "staff-add-user" }, picked)
    }

    @Test fun theAddSheetWithNothingLeftSaysNoMoreActions() {
        rule.setContent { HomeQuickActionAddContent(emptyList(), onPick = {}, onCancel = {}) }
        rule.onNodeWithTag("homeQuickActionAdd.empty").assertIsDisplayed()
    }

    private val banner = HomeTaskLimitBanner(
        "Task limit reached",
        listOf(HomeTaskLimitRow("J1", "C123: Delete first 50 completed tasks to clear some space")),
        "And 2 more projects...",
    )

    @Test fun theTaskLimitBannerShowsTheRulebooksWords() {
        rule.setContent { ProjectPlannerTheme { HomeTaskLimitBannerView(banner) } }
        rule.onNodeWithTag("home.taskLimit.title").assertTextEquals("Task limit reached")
        rule.onNodeWithTag("home.taskLimit.row.J1").assertTextEquals("C123: Delete first 50 completed tasks to clear some space")
        rule.onNodeWithTag("home.taskLimit.more").assertTextEquals("And 2 more projects...")
        // iOS: the rows in `.subheadline`, the last line in `.caption`.
        rule.assertTextSize("home.taskLimit.row.J1", 15.sp)
        rule.assertTextSize("home.taskLimit.more", 12.sp)
    }

    /** Launch checklist 6.7: the header, the tiles and the badges at the largest text, in dark mode and on a small phone. */
    @Test fun quickActionsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            Column(Modifier.fillMaxSize().background(PPInk.Page).padding(16.dp).verticalScroll(rememberScrollState())) {
                HomeTaskLimitBannerView(banner)
                HomeQuickActionsHeader(customising = true, canAdd = true, onAdd = { adds++ }, onMainMenu = { menus++ }, onCustomise = {})
                HomeQuickActionsGrid(ready, customising = true, onOpen = {}, onRemove = { removed += it }, onMove = { _, _ -> }, onRetry = {})
            }
        }) { _ ->
            rule.onNodeWithTag("home.mainMenu").assertUsable().performClick()
            rule.onNodeWithTag("home.addQuickAction").assertUsable().performClick()
            rule.onNodeWithTag("home.done2").assertUsable().assertTextNotCut()
            for (tile in ready.tiles) {
                rule.onNodeWithTag("home.row.${tile.id}").assertUsable()
                // iOS `PPQuickActionTile`: `.lineLimit(2, reservesSpace: true)` after `.minimumScaleFactor(0.85)`
                // (PPHomeComponents.swift :360–361); a word still too wide at 85 % is broken, as SwiftUI does.
                rule.onNodeWithTag("home.row.${tile.id}.title", useUnmergedTree = true)
                    .assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true)
            }
            rule.onNodeWithTag("home.removeFromQuickActions.staff-weekly", useUnmergedTree = true).assertUsable().performClick()
            rule.onNodeWithTag("home.taskLimit.row.J1").assertUsable().assertTextNotCut()
        }
        val times = PhoneCondition.entries.size
        assertEquals(listOf(times, times, times), listOf(menus, adds, removed.size))
    }
}
