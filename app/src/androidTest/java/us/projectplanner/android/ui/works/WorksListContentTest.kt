package us.projectplanner.android.ui.works

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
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
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.offline.WithSignal
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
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

    /** The first card in full view (the header above it is most of a phone's height). */
    private fun showFirstCard() = rule.onNodeWithTag("projects.list").performScrollToNode(hasTestTag("projects.row.p1"))

    @Test fun theCardShowsTheJob() {
        show(ready())
        rule.onNodeWithText("Projects").assertIsDisplayed()
        showFirstCard()
        rule.onNodeWithTag("projects.row.p1").assertIsDisplayed()
        listOf("P100", "CAT B", "High Street", "Acme", "1 High St, Leeds", "Pat Lee", "1 Dec 2026 – 20 Dec 2026").forEach {
            rule.onNodeWithText(it).assertIsDisplayed()
        }
    }

    /** Known issue #12: the ring, the days chip and the type colour are the rulebook's. */
    @Test fun theCardShowsTheRulebooksRingDaysAndTypeColour() {
        show(ready())
        showFirstCard()
        rule.onNodeWithTag("projects.row.p1.progress", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("37%", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("projects.row.p1.deadline.soon", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("12 days left", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("projects.row.p1.rail.blue", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Open ›", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun noDaysChipWhenTheRulebookGivesNoLabel() {
        show(ready(rows = listOf(row.copy(deadline = null))))
        showFirstCard()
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
        showFirstCard()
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

    /** iOS's toolbar: the back circle at the start goes Home, "+" at the end says what it makes. */
    @Test fun theBarHasBackAndPlus() {
        var back = 0
        var created = 0
        rule.setContent {
            WorksListContent(WorksKind.SmallWorks, ready().copy(canCreate = true), onChoose = {}, onCreate = { created++ }, onBack = { back++ })
        }
        rule.onNodeWithTag("smallWorks.back").assertContentDescriptionEquals("Back").performClick()
        rule.onNodeWithTag("smallWorks.add").assertContentDescriptionEquals("New small work").performClick()
        assertEquals(1, back)
        assertEquals(1, created)
        val (bar, title) = listOf("smallWorks.back", "smallWorks.title").map { rule.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
        assertTrue("the title sits under the bar", bar.bottom <= title.top)
        assertTrue("+ at the end", rule.onNodeWithTag("smallWorks.add").fetchSemanticsNode().boundsInRoot.left > bar.right)
    }

    /** Known issue #531 (1), iOS's toolbar: Back and "+" stay in sight at the end of a long list, on every phone. */
    @Test fun theBarStaysOverALongList() {
        val long = (1..30).map { row.copy(id = "p$it") }
        var back = 0
        var created = 0
        rule.showUnderEachCondition(content = {
            WorksListContent(WorksKind.Projects, ready(rows = long).copy(canCreate = true), onChoose = {}, onCreate = { created++ }, onBack = { back++ })
        }) {
            rule.onNodeWithTag("projects.list").performScrollToNode(hasTestTag("projects.row.p30"))
            rule.onNodeWithTag("projects.title").assertDoesNotExist()
            rule.onNodeWithTag("projects.back").assertUsable().performClick()
            rule.onNodeWithTag("projects.add").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size to PhoneCondition.entries.size, back to created)
    }

    @Test fun noPlusWithoutTheRulebooksYes() {
        show(ready())
        rule.onNodeWithTag("projects.add").assertDoesNotExist()
    }

    /** iOS `ProgressView("Loading projects...")`: the bar and the spinner's words, and nothing that could read as empty. */
    @Test fun loadingSaysWhatIsLoading() {
        var kind by mutableStateOf(WorksKind.Projects)
        rule.setContent { WorksListContent(kind, WorksUi.Loading, onChoose = {}, onBack = {}) }
        rule.onNodeWithText("Loading projects...").assertIsDisplayed()
        rule.onNodeWithTag("projects.back").assertIsDisplayed()
        rule.onNodeWithTag("projects.empty").assertDoesNotExist()
        kind = WorksKind.SmallWorks
        rule.onNodeWithText("Loading small works...").assertIsDisplayed()
    }

    @Test fun anOperativesListSaysItIsFindingTheirJobs() {
        rule.setContent { WorksListContent(WorksKind.Projects, WorksUi.Loading, onChoose = {}, operativeMode = true) }
        rule.onNodeWithText("Finding jobs assigned to you...").assertIsDisplayed()
        // The header stays, with no tile that could read as nought jobs.
        rule.onNodeWithTag("projects.title").assertIsDisplayed()
        rule.onNodeWithTag("projects.tile.active").assertDoesNotExist()
    }

    /** iOS `WorksDashboardStatsRow`: "Active, 1", selected or not, and what a tap does. */
    @Test fun theTilesSayTheirCountAndWhatATapDoes() {
        show(ready(tab = "active"))
        rule.onNodeWithTag("projects.tile.active").assertContentDescriptionEquals("Active, 1").assertIsSelected()
            .assert(clickLabel("clear the filter"))
        rule.onNodeWithTag("projects.tile.upcoming").assertContentDescriptionEquals("Upcoming, 1").assertIsNotSelected()
            .assert(clickLabel("filter the list"))
        rule.onNodeWithTag("projects.filter.active").assertIsSelected()
    }

    private fun clickLabel(words: String) = SemanticsMatcher("click label is $words") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words
    }

    /** iOS `accessibilitySummary`: the card is one line for TalkBack. */
    @Test fun theCardIsSpokenAsOneLine() {
        show(ready())
        showFirstCard()
        rule.onNodeWithTag("projects.row.p1")
            .assertContentDescriptionEquals("P100, High Street, CAT B, 37 percent complete, 12 days left, active")
        // The words on the card are in that line already, so TalkBack does not say them again after it.
        for (words in listOf("P100", "High Street", "CAT B", "37%", "12 days left", "Acme", "1 High St, Leeds", "Pat Lee")) {
            rule.onNode(hasText(words) and hasAnyAncestor(hasTestTag("projects.row.p1")), useUnmergedTree = true)
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        }
    }

    /** iOS `myListSaveNote` belongs to My list. */
    @Test fun theSaveNoteShowsOnMyListOnly() {
        show(ready(tab = "all").copy(pickerNote = PickerNote.PendingSync("Pending sync")))
        rule.onNodeWithText("Pending sync").assertDoesNotExist()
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

    /** iOS `WorksDashboardSearchRow`: 13 above and below the words, about 48 high, with the menu's icon 15 from the edge. */
    @Test fun theSearchFieldIsAsLowAsOnTheIPhone() {
        show(ready())
        val row = rule.onNodeWithTag("projects.searchRow").getUnclippedBoundsInRoot()
        val menu = rule.onNodeWithTag("projects.menu").getUnclippedBoundsInRoot()
        val height = (row.bottom - row.top).value
        assertTrue("the search field is $height high", height in 47f..56f)
        assertEquals("the menu's icon from the edge", 15f, (row.right - (menu.left + menu.right) / 2).value - 12f, 1f)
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
            WorksListContent(
                WorksKind.Projects, ready().copy(canCreate = true), onChoose = { chosen += it }, onOpen = { opened += it },
                onSearch = { searched += it }, onBack = {},
            )
        }) { condition ->
            rule.onNodeWithTag("projects.back").assertUsable()
            rule.onNodeWithTag("projects.add").assertUsable()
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

    /** iOS `emptyStateView`: no job at all, and the person may create one: the create prompt. */
    @Test fun noJobsAtAllInvitesACreate() {
        show(ready(rows = emptyList(), tabHasJobs = false).copy(counts = mapOf("all" to 0), canCreate = true))
        rule.onNodeWithTag("projects.empty").assertTextEquals("No projects found")
        rule.onNodeWithText("Nothing here right now. Tap + to start a project.").assertIsDisplayed()
        rule.onNodeWithTag("projects.showAll").assertDoesNotExist()
        rule.onNodeWithTag("projects.retry").assertDoesNotExist()
    }

    @Test fun noJobsAndNoCreateSaysNothingHere() {
        show(ready(rows = emptyList(), tabHasJobs = false).copy(counts = mapOf("all" to 0)))
        rule.onNodeWithTag("projects.empty").assertTextEquals("No projects found")
        rule.onNodeWithText("Nothing here right now.").assertIsDisplayed()
    }

    /** iOS `isEmptyDueToStatusFilterOnly`: a status tab is empty while the list has jobs; "Show all projects" picks All. */
    @Test fun anEmptyStatusTabOffersShowAll() {
        show(ready(tab = "upcoming", rows = emptyList(), tabHasJobs = false))
        rule.onNodeWithTag("projects.empty").assertTextEquals("No projects in this filter")
        rule.onNodeWithText("The current filter hides older or completed jobs. Choose “All” or “Completed” above to see everything.").assertIsDisplayed()
        rule.onNodeWithTag("projects.showAll").assertIsDisplayed().performClick()
        assertEquals(listOf("all"), chosen)
    }

    @Test fun smallWorksSaysSmallWorks() {
        rule.setContent { WorksListContent(WorksKind.SmallWorks, ready(tab = "active", rows = emptyList(), tabHasJobs = false), onChoose = { chosen += it }) }
        rule.onNodeWithTag("smallWorks.empty").assertTextEquals("No small works in this filter")
        rule.onNodeWithTag("smallWorks.showAllSmallWorks").assertIsDisplayed().performClick()
        assertEquals(listOf("all"), chosen)
    }

    /** A listener failed and nothing is listed: iOS's load problem, with Retry doing what a pull does. */
    @Test fun aLoadProblemSaysSoWithRetry() {
        var pulls = 0
        rule.setContent {
            WorksListContent(
                WorksKind.Projects, ready(rows = emptyList(), tabHasJobs = false).copy(counts = mapOf("all" to 0), offline = true),
                onChoose = {}, refresh = PageRefresh(false) { pulls++ },
            )
        }
        rule.onNodeWithTag("projects.empty").assertTextEquals("Couldn’t load projects")
        rule.onNodeWithText("This is a load problem, not deleted jobs. Pull down to retry. Existing jobs stay on the server and on web.").assertIsDisplayed()
        rule.onNodeWithTag("projects.retry").performClick()
        assertEquals(1, pulls)
    }

    /** Launch checklist 6.7: the empty state's words and its button at the largest text, in dark mode and on a small phone. */
    @Test fun theEmptyStateStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            WorksListContent(WorksKind.Projects, ready(tab = "completed", rows = emptyList(), tabHasJobs = false), onChoose = { chosen += it })
        }) { condition ->
            rule.onNodeWithTag("projects.empty").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("projects.empty.message").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("projects.showAll").assertUsable().performClick()
            if (condition.dark) rule.onNodeWithTag("projects.empty", useUnmergedTree = true).assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { "all" }, chosen)
    }

    // MARK: - Jobs couldn't be matched to you (RULEBOOK 1.137.0 P330; iOS `isUnmatchedOperativeWithJobs`)

    private val unmatched = us.projectplanner.android.rulebook.WorksListUnmatchedWords(
        "Jobs couldn\u2019t be matched to you",
        "Your account isn\u2019t matched to an operative record yet, so assigned jobs can\u2019t be listed. Pull to refresh, or ask an admin to check the email on your operative profile.",
        "Retry",
    )

    private fun unmatchedUi(offline: Boolean = false) =
        ready(tab = "active", rows = emptyList(), showClient = false, tabHasJobs = false)
            .copy(hasMine = false, counts = mapOf("all" to 0, "active" to 0, "upcoming" to 0, "completed" to 0), offline = offline, unmatched = unmatched)

    @Test fun anUnmatchedOperativeIsToldWhyWithRetry() {
        var pulls = 0
        rule.setContent { WorksListContent(WorksKind.Projects, unmatchedUi(), onChoose = {}, refresh = PageRefresh(false) { pulls++ }) }
        rule.onNodeWithTag("projects.empty").assertTextEquals(unmatched.title)
        rule.onNodeWithTag("projects.empty.message").assertTextEquals(unmatched.message)
        rule.onNodeWithTag("projects.retry").assertTextEquals("Retry").performClick()
        assertEquals(1, pulls)
    }

    /** iOS: the unmatched words win over the load problem's (its title is checked first), with Retry. */
    @Test fun unmatchedWinsOverALoadProblemOnSmallWorks() {
        rule.setContent { WorksListContent(WorksKind.SmallWorks, unmatchedUi(offline = true), onChoose = {}, refresh = PageRefresh(false) {}) }
        rule.onNodeWithTag("smallWorks.empty").assertTextEquals(unmatched.title)
        rule.onNodeWithTag("smallWorks.retry").assertIsDisplayed()
        rule.onNodeWithText("Couldn’t load small works").assertDoesNotExist()
    }

    @Test fun theUnmatchedStateStaysUsableUnderEachCondition() {
        var pulls = 0
        rule.showUnderEachCondition(content = {
            WorksListContent(WorksKind.Projects, unmatchedUi(), onChoose = {}, refresh = PageRefresh(false) { pulls++ })
        }) { condition ->
            rule.onNodeWithTag("projects.empty").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("projects.empty.message").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("projects.retry").assertUsable().performClick()
            if (condition.dark) rule.onNodeWithTag("projects.empty", useUnmergedTree = true).assertStandsOutInDark()
        }
        assertEquals(PhoneCondition.entries.size, pulls)
    }

    /** iOS `showsBlockingLoader`: Retry on a list that failed shows "Loading projects..." until the answer is in. */
    @Test fun retryOnAFailedListShowsLoading() {
        val failed = ready(rows = emptyList()).copy(counts = mapOf("all" to 0), offline = true)
        val refreshing = mutableStateOf(false)
        rule.setContent {
            WorksListContent(WorksKind.Projects, failed, onChoose = {}, refresh = PageRefresh(refreshing.value) { refreshing.value = true })
        }
        rule.onNodeWithTag("projects.list").performScrollToNode(hasTestTag("projects.retry"))
        rule.onNodeWithTag("projects.retry").performClick()
        rule.onNodeWithTag("projects.retry").assertDoesNotExist()
        rule.onNodeWithTag("projects.loading").assertExists()
    }

    /** Known issue #1227: "No projects found" and counts of 0 stood here for projects this phone had never read. */
    @Test fun projectsThatWereNotReadAreNotNone() {
        val none = ready(rows = emptyList(), mineCount = null).copy(counts = emptyMap(), unread = NotRead.WAITING)
        rule.setContent { WithSignal(online = false) { WorksListContent(WorksKind.Projects, none, onChoose = {}, onSearch = {}) } }
        rule.onNodeWithTag("projects.tile.active").assert(hasContentDescription("Active, –"))
        rule.onNodeWithTag("projects.list").performScrollToNode(hasTestTag("projects.notRead"))
        rule.onNodeWithTag("projects.notRead").assertIsDisplayed()
        rule.onNodeWithText("No projects found").assertDoesNotExist()
        rule.onNodeWithText("All · 0").assertDoesNotExist()
    }
}
