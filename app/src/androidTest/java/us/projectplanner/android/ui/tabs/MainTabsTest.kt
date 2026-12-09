package us.projectplanner.android.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.nav.MenuState

@RunWith(AndroidJUnit4::class)
class MainTabsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Every `NAVIGATION_PAGE_KEYS` page: an admin's `navigationPages` answer. */
    private val everyPage = MenuState.Ready(setOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help"))

    private var retries = 0

    /** The app's shell as `MainNavigation` builds it, with placeholder tab and page content. */
    @androidx.compose.runtime.Composable
    private fun Shell(menu: MenuState = everyPage) {
        var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(MainTab.Home) }
        us.projectplanner.android.ui.nav.PageHost(
            selectTab = { name -> MainTab.entries.firstOrNull { it.name == name }?.let { tab = it } },
            tabs = { MainTabs(selected = tab, onSelect = { tab = it }, menu = menu, onMenuRetry = { retries++ }) { shown -> Text("showing ${shown.name}") } },
            page = { page -> Text("page ${page.route}") },
        )
    }

    private fun show(menu: MenuState = everyPage) = rule.setContent { Shell(menu) }

    @Test fun opensOnHomeWithTheIphoneBar() {
        show()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
        rule.onNodeWithTag("tab.home").assertIsSelected()
        listOf("tab.projects", "tab.smallWorks", "tab.more").forEach { rule.onNodeWithTag(it).assertIsDisplayed() }
        // Only the tabs everyone gets: Home, Projects, Small Works, More. Role tabs wait for the rulebook (P17).
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(4)
    }

    @Test fun barTabSwitches() {
        show()
        rule.onNodeWithTag("tab.smallWorks").performClick()
        rule.onNodeWithText("showing SmallWorks").assertIsDisplayed()
        rule.onNodeWithTag("tab.smallWorks").assertIsSelected()
    }

    @Test fun moreListsAnnualLeaveAndSettings() {
        show()
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("menu.annualLeave").assertIsDisplayed()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.settings"))
        rule.onNodeWithTag("menu.settings").performClick()
        rule.onNodeWithText("showing Settings").assertIsDisplayed()
        rule.onNodeWithTag("tab.more").assertIsSelected()
    }

    @Test fun chosenTabSurvivesRotation() {
        val restore = StateRestorationTester(rule)
        restore.setContent { Shell() }
        rule.onNodeWithTag("tab.projects").performClick()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("showing Projects").assertIsDisplayed()
    }

    @Test fun aMenuRowOpensItsPageAndBackClosesIt() {
        show()
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("menu.clients").performClick()
        rule.onNodeWithText("page clients").assertIsDisplayed()
        Espresso.pressBack()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }

    /** Known issue #16: a manager's `navigationPages` (no Operatives, Managers, Sub Contractors) hides those rows only. */
    @Test fun theMenuShowsOnlyTheRulebooksPages() {
        show(MenuState.Ready(setOf("home", "projects", "smallWorks", "annualLeave", "wholesalers", "settings", "help")))
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("menu.clients").assertIsDisplayed()
        rule.onNodeWithTag("menu.projects").assertIsDisplayed()
        rule.onNodeWithTag("menu.operatives").assertDoesNotExist()
        rule.onNodeWithTag("menu.managers").assertDoesNotExist()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.wholesalers"))
        rule.onNodeWithTag("menu.wholesalers").assertIsDisplayed()
        rule.onNodeWithTag("menu.subcontractors").assertDoesNotExist()
        // Rows with no rulebook page rule stay.
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.manageUsers"))
        rule.onNodeWithTag("menu.manageUsers").assertIsDisplayed()
    }

    /** An operative's answer: no Help row. */
    @Test fun anOperativeHasNoHelpRow() {
        show(MenuState.Ready(setOf("home", "projects", "smallWorks", "annualLeave", "settings")))
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.settings"))
        rule.onNodeWithTag("menu.settings").assertIsDisplayed()
        rule.onNodeWithTag("menu.help").assertDoesNotExist()
    }

    @Test fun noRulesShowsNoGuessedMenu() {
        show(MenuState.RulesUnavailable)
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("menu.clients").assertDoesNotExist()
        rule.onNodeWithTag("menu.annualLeave").assertDoesNotExist()
        rule.onNodeWithTag("more.rulesUnavailable").performClick()
        assertEquals(1, retries)
    }

    @Test fun aLoadingMenuShowsNoRows() {
        show(MenuState.Loading)
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("more.loading").assertIsDisplayed()
        rule.onNodeWithTag("menu.clients").assertDoesNotExist()
    }

    @Test fun backReturnsHome() {
        show()
        rule.onNodeWithTag("tab.projects").performClick()
        Espresso.pressBack()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }
}
