package us.projectplanner.android.ui.works

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode

@RunWith(AndroidJUnit4::class)
class WorksListContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val row = WorkRow(
        id = "p1", jobNumber = "P100", type = "CAT B", swatch = "blue", siteName = "High Street", client = "Acme",
        address = "1 High St, Leeds", manager = "Pat Lee", dates = "1 Dec 2026 – 20 Dec 2026", status = "active",
        progress = 37, deadline = "12 days left", deadlineTone = "soon",
    )

    private fun ready(
        tab: String = "all",
        rows: List<WorkRow>? = listOf(row),
        showClient: Boolean = true,
        mineCount: Int? = 1,
        query: String = "",
        tabHasJobs: Boolean = !rows.isNullOrEmpty(),
    ) = WorksUi.Ready(
        tab = tab, hasMine = true, myTabLabel = "My Projects", myEmptyTitle = "No projects in your list yet",
        myEmptyAction = "Choose projects", mineCount = mineCount,
        counts = mapOf("all" to 3, "active" to 1, "upcoming" to 1, "completed" to 1), rows = rows, query = query, tabHasJobs = tabHasJobs,
        showClient = showClient, offline = false,
    )

    private val chosen = mutableListOf<String>()
    private val searched = mutableListOf<String>()

    private fun show(ui: WorksUi) = rule.setContent { WorksListContent(WorksKind.Projects, ui, onChoose = { chosen += it }, onSearch = { searched += it }) }

    @Test fun theCardShowsTheJob() {
        show(ready())
        rule.onNodeWithText("Projects").assertIsDisplayed()
        rule.onNodeWithTag("projects.row.p1").assertIsDisplayed()
        listOf("P100", "CAT B", "High Street", "Acme", "1 High St, Leeds", "Pat Lee", "1 Dec 2026 – 20 Dec 2026").forEach {
            rule.onNodeWithText(it).assertIsDisplayed()
        }
    }

    /** Known issue #12: the ring, the days chip and the type colour are the rulebook's. */
    @Test fun theCardShowsTheRulebooksRingDaysAndTypeColour() {
        show(ready())
        rule.onNodeWithTag("projects.row.p1.progress", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("37%", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("projects.row.p1.deadline.soon", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("12 days left", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("projects.row.p1.rail.blue", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Open ›", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun noDaysChipWhenTheRulebookGivesNoLabel() {
        show(ready(rows = listOf(row.copy(deadline = null))))
        rule.onNodeWithTag("projects.row.p1.deadline.soon", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("37%", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun typingSearches() {
        show(ready())
        rule.onNodeWithText("Search projects, addresses").assertIsDisplayed()
        rule.onNodeWithTag("projects.search").performTextInput("high")
        assertEquals(listOf("high"), searched)
    }

    @Test fun aSearchThatKeepsNothingSaysSo() {
        show(ready(rows = emptyList(), query = "zzz", tabHasJobs = true))
        rule.onNodeWithText("No projects match your search.").assertIsDisplayed()
        rule.onNodeWithTag("projects.empty").assertDoesNotExist()
    }

    @Test fun anEmptyTabIsNotASearchMiss() {
        show(ready(rows = emptyList(), tabHasJobs = false))
        rule.onNodeWithTag("projects.empty").assertIsDisplayed()
        rule.onNodeWithTag("projects.noMatch").assertDoesNotExist()
    }

    @Test fun operativesDontSeeClientOrManager() {
        show(ready(showClient = false))
        rule.onNodeWithText("Acme").assertDoesNotExist()
        rule.onNodeWithText("Pat Lee").assertDoesNotExist()
        rule.onNodeWithText("1 High St, Leeds").assertIsDisplayed()
    }

    @Test fun chipsShowTheRulebooksCountsAndPickTabs() {
        show(ready())
        rule.onNodeWithText("My Projects · 1").assertIsDisplayed()
        rule.onNodeWithText("All · 3").assertIsDisplayed()
        rule.onNodeWithTag("projects.filter.upcoming").performClick()
        rule.onNodeWithTag("projects.filter.mine").performClick()
        assertEquals(listOf("upcoming", "mine"), chosen)
    }

    /** iOS's search-row filter menu: the same tabs as the chips, with the rulebook's counts. */
    @Test fun theSearchRowMenuPicksTabs() {
        show(ready())
        rule.onNodeWithTag("projects.menu").performClick()
        rule.onNodeWithTag("projects.menu.mine").assertIsDisplayed()
        rule.onNodeWithTag("projects.menu.completed").performClick()
        rule.onNodeWithTag("projects.menu.completed").assertDoesNotExist()
        assertEquals(listOf("completed"), chosen)
    }

    @Test fun aSelectedTileGoesBackToAll() {
        show(ready(tab = "active"))
        rule.onNodeWithTag("projects.tile.active").performClick()
        rule.onNodeWithTag("projects.tile.completed").performClick()
        assertEquals(listOf("all", "completed"), chosen)
    }

    @Test fun anEmptyMyListUsesTheRulebooksTitle() {
        show(ready(tab = "mine", rows = emptyList(), mineCount = 0))
        rule.onNodeWithText("No projects in your list yet").assertIsDisplayed()
    }

    @Test fun anUnknownMyListIsNotShownAsEmpty() {
        show(ready(tab = "mine", rows = null, mineCount = null))
        rule.onNodeWithTag("projects.myList.loading").assertIsDisplayed()
        rule.onNodeWithTag("projects.empty").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        show(WorksUi.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun theGearBesideMyListOpensThePicker() {
        var opened = 0
        rule.setContent { WorksListContent(WorksKind.Projects, ready(tab = "mine"), onChoose = {}, onOpenPicker = { opened++ }) }
        rule.onNodeWithTag("projects.myList.picker").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    @Test fun noGearOnOtherTabs() {
        show(ready(tab = "all"))
        rule.onNodeWithTag("projects.myList.picker").assertDoesNotExist()
    }

    @Test fun aRefusedMyListSaveSaysWhy() {
        show(ready(tab = "mine").copy(pickerNote = PickerNote.Failed("Missing or insufficient permissions.")))
        rule.onNodeWithText("Your list was not saved. Missing or insufficient permissions.").assertIsDisplayed()
    }

    // iOS `myListEmptyState`: the empty My list has the rulebook's `myWorksEmptyActionLabel` button, which opens the ⚙.
    @Test fun anEmptyMyListHasTheChooseButton() {
        var opened = 0
        rule.setContent {
            WorksListContent(WorksKind.Projects, ready(tab = "mine", rows = emptyList(), mineCount = 0), onChoose = {}, onOpenPicker = { opened++ })
        }
        rule.onNodeWithText("No projects in your list yet").assertIsDisplayed()
        rule.onNodeWithTag("projects.myList.choose").assertIsDisplayed().performClick()
        rule.onNodeWithText("Choose projects").assertIsDisplayed()
        assertEquals(1, opened)
    }

    @Test fun anEmptyOtherTabHasNoChooseButton() {
        show(ready(tab = "active", rows = emptyList()))
        rule.onNodeWithTag("projects.myList.choose").assertDoesNotExist()
    }

    /**
     * Launch checklist 6.7: the Projects list at the largest text, in dark mode, on a small phone and all together: the
     * title, the status tiles, the search field and filter menu, and a job card can be reached and pressed. The status
     * tiles are as iOS's `WorksDashboardStatsRow` (owner decision 14 Dec, Q-tiles, match the iPhone; replaces the 11 Nov
     * "wrap"): the count on one line (`lineLimit(1)`, `WorksDashboardCard.swift:227`) and the name on two at most
     * (`lineLimit(2)`, :232), each ending in "…" where it does not fit (SwiftUI's default tail truncation).
     */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val opened = mutableListOf<String>()
        rule.showUnderEachCondition(content = {
            WorksListContent(WorksKind.Projects, ready(), onChoose = { chosen += it }, onOpen = { opened += it }, onSearch = { searched += it })
        }) { condition ->
            rule.onNodeWithTag("projects.title").assertUsable().assertTextNotCut()
            listOf("active", "upcoming", "completed").forEach { tab ->
                rule.onNodeWithTag("projects.tile.$tab").assertUsable()
                val texts = rule.onAllNodes(
                    hasAnyAncestor(hasTestTag("projects.tile.$tab")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
                    useUnmergedTree = true,
                )
                val count = texts.fetchSemanticsNodes().size
                assertTrue("count and name in projects.tile.$tab", count == 2)
                repeat(count) { i ->
                    val words = texts[i].fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
                    texts[i].assertTextMatchesIosLimit(lines = if (words.all(Char::isDigit)) 1 else 2, ellipsis = true)
                }
            }
            rule.onNodeWithTag("projects.tile.active").performClick()
            rule.onNodeWithTag("projects.search").assertUsable()
            rule.onNodeWithTag("projects.menu").assertUsable()
            rule.onNodeWithTag("projects.list").performScrollToNode(hasTestTag("projects.row.p1"))
            rule.onNodeWithTag("projects.row.p1").assertUsable().performClick()
            if (condition.dark) rule.onNodeWithText("High Street", useUnmergedTree = true).assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { "active" }, chosen)
        assertEquals(List(PhoneCondition.entries.size) { "p1" }, opened)
    }
}
