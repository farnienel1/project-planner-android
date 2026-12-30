package us.projectplanner.android.ui.works

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.MenuState
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.tabVisits
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.tabs.MainTabs

/** The search and the scroll through the real tab bar, which saves each tab's state while another tab is shown. */
@RunWith(AndroidJUnit4::class)
class WorksListVisitTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val menu = MenuState.Ready(
        setOf("home", "projects", "smallWorks"), operativeMode = false, pageWords = mapOf("home" to "Home", "projects" to "Projects", "smallWorks" to "Small works"),
    )
    private val jobs = (1..20).map {
        WorkRow(
            id = "p$it", jobNumber = "P$it", type = "CAT B", swatch = "blue", siteName = "Site $it", client = null, address = null, manager = null,
            dates = null, status = "active", progress = 10, deadline = null, deadlineTone = "ok",
        )
    }
    private var scrolledTo = -1

    private fun show() = rule.setContentWithoutKeyboard {
        var tab by rememberSaveable { mutableStateOf(MainTab.Projects) }
        PageHost(
            selectTab = { name -> tab = MainTab.valueOf(name) },
            tabs = { insidePage ->
                val nav = LocalNavigator.current
                val visit = tabVisits(tab)
                MainTabs(selected = tab, onSelect = { nav.showTab(it.name) }, menu = menu, insidePage = insidePage) { shown ->
                    if (shown != MainTab.Projects) Text("showing ${shown.name}")
                    else {
                        val state = rememberWorksListVisit(visit)
                        scrolledTo = state.listState.firstVisibleItemIndex
                        WorksListContent(
                            WorksKind.Projects,
                            WorksUi.Ready(
                                tab = "all", hasMine = false, myTabLabel = "", myEmptyTitle = "", mineCount = null,
                                counts = mapOf("all" to 20, "active" to 20, "upcoming" to 0, "completed" to 0),
                                rows = jobs, query = state.query, tabHasJobs = true, showClient = true, offline = false,
                            ),
                            onChoose = {}, onOpen = { nav.open(Routes.JOB) }, query = state.query, onSearch = { state.query = it }, listState = state.listState,
                        )
                    }
                }
            },
            page = { Text("the job page") },
        )
    }

    private fun searchAndScroll() {
        rule.onNodeWithTag("projects.search").performTextInput("Site")
        rule.onNodeWithTag("projects.list").performScrollToNode(hasTestTag("projects.row.p12"))
        rule.runOnIdle { assertEquals(true, scrolledTo > 0) }
    }

    @Test fun anotherTabAndBackStartsWithNoSearchAtTheTop() {
        show()
        searchAndScroll()
        rule.onNodeWithTag("tab.home").performClick()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
        rule.onNodeWithTag("tab.projects").performClick()
        rule.onNodeWithTag("projects.title").assertIsDisplayed()
        rule.runOnIdle { assertEquals(0, scrolledTo) }
        rule.onAllNodesWithText("Site").assertCountEquals(0)
    }

    @Test fun aJobPageAndBackKeepsTheSearchAndTheScroll() {
        show()
        searchAndScroll()
        val before = rule.runOnIdle { scrolledTo }
        rule.onNodeWithTag("projects.row.p12").performClick()
        rule.onNodeWithText("the job page").assertIsDisplayed()
        rule.pressBack()
        rule.onNodeWithTag("projects.row.p12").assertIsDisplayed()
        rule.runOnIdle { assertEquals(before, scrolledTo) }
        rule.onNodeWithTag("projects.list").performScrollToNode(hasTestTag("projects.search"))
        rule.onNodeWithTag("projects.search").assertTextContains("Site")
    }
}
