package us.projectplanner.android.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasTestTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.unit.DpSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.assertTextsDrawnAtLeast
import us.projectplanner.android.ui.assertTextsNotCut
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.nav.MenuState
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark

@RunWith(AndroidJUnit4::class)
class MainTabsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Every `NAVIGATION_PAGE_KEYS` page: an admin's `navigationPages` answer. */
    private val everyPage = MenuState.Ready(setOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help"), operativeMode = false)

    /** A manager's `navigationPages` answer (rulebook 1.122.2): no Operatives, Managers or Sub Contractors. */
    private val managerPages = setOf("home", "projects", "smallWorks", "annualLeave", "wholesalers", "settings", "help")

    private var retries = 0
    private var resets = 0
    private var signOuts = 0
    private var savedOrder: List<String> = emptyList()

    /** The app's shell as `MainNavigation` builds it, with placeholder tab and page content. */
    @androidx.compose.runtime.Composable
    private fun Shell(
        menu: MenuState = everyPage,
        start: MainTab = MainTab.Home,
        initialOrder: List<String> = emptyList(),
        resetOutcome: ResetPasswordOutcome? = null,
    ) {
        var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(start) }
        var order by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(initialOrder) }
        var outcome by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(resetOutcome) }
        val pages = (menu as? MenuState.Ready)?.pages.orEmpty()
        us.projectplanner.android.ui.nav.PageHost(
            selectTab = { name -> MainTab.entries.firstOrNull { it.name == name }?.let { tab = it } },
            tabs = {
                MainTabs(
                    selected = tab,
                    onSelect = { tab = it },
                    menu = menu,
                    onMenuRetry = { retries++ },
                    order = order,
                    onSwap = { a, b ->
                        TabBarOrder.swapped(order, TabBarOrder.defaults(pages), a, b)?.let { order = it; savedOrder = it }
                    },
                    resetOutcome = outcome,
                    onResetPassword = { resets++ },
                    onDismissReset = { outcome = null },
                    onSignOut = { signOuts++ },
                ) { shown -> Text("showing ${shown.name}") }
            },
            page = { page -> Text("page ${page.route}") },
        )
    }

    private fun show(menu: MenuState = everyPage) = rule.setContent { Shell(menu) }

    private fun openMoreAndScrollTo(tag: String) {
        rule.onNodeWithTag("tab.more").performClick()
        // The sheet opens half way up a phone-sized screen, and its list runs on below the screen's edge: a row in
        // that part is "in view" for the list but not on screen. Drag the sheet fully open first, as a person would.
        rule.onNodeWithTag("more.sheet").performTouchInput { swipeUp() }
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag(tag))
    }

    private fun startEditing() {
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("menu.editTabBar").performClick()
        rule.onNodeWithTag("tab.reorderHint").assertIsDisplayed()
    }

    @Test fun opensOnHomeWithTheIphoneBar() {
        show()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
        rule.onNodeWithTag("tab.home").assertIsSelected()
        listOf("tab.projects", "tab.smallWorks", "tab.operatives", "tab.more").forEach { rule.onNodeWithTag(it).assertIsDisplayed() }
        // iOS `primaryTabItems` for an admin: Home, Projects, Small Works, Manage Operatives, then More.
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(5)
        rule.onNodeWithTag("tab.leave").assertDoesNotExist()
    }

    /** A manager's answer gives no Manage Operatives tab: Home, Projects, Small Works, More. */
    @Test fun aManagersBarFollowsTheRulebook() {
        show(MenuState.Ready(managerPages, operativeMode = false))
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(4)
        rule.onNodeWithTag("tab.operatives").assertDoesNotExist()
    }

    /** No rulebook answer: Home and More only, never a guessed tab. */
    @Test fun noAnswerShowsHomeAndMoreOnly() {
        show(MenuState.RulesUnavailable)
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(2)
        rule.onNodeWithTag("tab.projects").assertDoesNotExist()
    }

    /** iOS `isValidTabTag`: a tab the answer doesn't give goes back to Home. */
    @Test fun aTabTheRulebookDoesNotGiveGoesHome() {
        rule.setContent { Shell(MenuState.Ready(managerPages, operativeMode = false), start = MainTab.Managers) }
        rule.onNodeWithText("showing Home").assertIsDisplayed()
        rule.onNodeWithTag("tab.home").assertIsSelected()
    }

    @Test fun aRoleTabRowSelectsItsTab() {
        show()
        openMoreAndScrollTo("menu.managers")
        rule.onNodeWithTag("menu.managers").performClick()
        rule.onNodeWithText("showing Managers").assertIsDisplayed()
        rule.onNodeWithTag("tab.more").assertIsSelected()
    }

    /** A saved order (iOS `LocalLayoutPreferences`) puts its first tabs in the bar. */
    @Test fun theSavedOrderFillsTheBar() {
        rule.setContent { Shell(initialOrder = listOf("help", "managers", "projects", "smallWorks", "operatives", "annualLeave", "wholesalers", "subContractors", "settings")) }
        listOf("tab.help", "tab.managers", "tab.projects").forEach { rule.onNodeWithTag(it).assertIsDisplayed() }
        rule.onNodeWithTag("tab.smallWorks").assertDoesNotExist()
        rule.onNodeWithTag("tab.help").performClick()
        rule.onNodeWithText("showing Help").assertIsDisplayed()
    }

    @Test fun editMainMenuBarShowsEveryTabWithDone() {
        show()
        startEditing()
        // The tabs under More come up in two rows above the bar; the second ends with Done.
        listOf("tab.leave", "tab.managers", "tab.wholesalers", "tab.subcontractors", "tab.settings", "tab.help", "tab.edit")
            .forEach { rule.onNodeWithTag(it).assertIsDisplayed() }
        rule.onNodeWithTag("tab.edit").performClick()
        rule.onNodeWithTag("tab.reorderHint").assertDoesNotExist()
        rule.onNodeWithTag("tab.leave").assertDoesNotExist()
    }

    @Test fun whileEditingMovableTabsAndMoreIgnoreTaps() {
        show()
        startEditing()
        rule.onNodeWithTag("tab.projects").performClick()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("more.sheet").assertDoesNotExist()
        // Back leaves edit mode.
        rule.pressBack()
        rule.onNodeWithTag("tab.reorderHint").assertDoesNotExist()
    }

    /** Dragging a bar tab onto a tab under More swaps them and saves the order (iOS `swapMovableTabs`). */
    @Test fun dragSwapsTwoTabs() {
        show()
        startEditing()
        val from = rule.onNodeWithTag("tab.projects").fetchSemanticsNode().boundsInRoot
        val to = rule.onNodeWithTag("tab.settings").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("tab.projects").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -20f))
            moveTo(to.center - from.topLeft)
            up()
        }
        rule.waitForIdle()
        assertEquals(
            listOf("settings", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "projects", "help"),
            savedOrder,
        )
    }

    @Test fun anOperativeHasNoEditCard() {
        show(MenuState.Ready(setOf("home", "projects", "smallWorks", "annualLeave", "settings"), operativeMode = true))
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("menu.editTabBar").assertDoesNotExist()
    }

    @Test fun resetPasswordIsForEveryoneAndShowsTheOutcome() {
        rule.setContent {
            Shell(
                MenuState.Ready(setOf("home", "projects", "smallWorks", "annualLeave", "settings"), operativeMode = true),
                resetOutcome = ResetPasswordOutcome.Sent("ollie@example.com"),
            )
        }
        rule.onNodeWithText("A password reset email has been sent to ollie@example.com.").assertIsDisplayed()
        rule.onNodeWithTag("more.resetPasswordOk").performClick()
        openMoreAndScrollTo("menu.resetPassword")
        rule.onNodeWithTag("menu.resetPassword").performClick()
        assertEquals(1, resets)
        rule.onNodeWithTag("more.sheet").assertDoesNotExist()
    }

    @Test fun aResetThatFailedSaysWhy() {
        rule.setContent { Shell(resetOutcome = ResetPasswordOutcome.NotSent("You are offline.")) }
        rule.onNodeWithText("The password reset email was not sent: You are offline.").assertIsDisplayed()
    }

    @Test fun signOutAsksFirst() {
        show()
        openMoreAndScrollTo("menu.signOut")
        rule.onNodeWithTag("menu.signOut").performClick()
        rule.onNodeWithText("Are you sure you want to sign out?").assertIsDisplayed()
        assertEquals(0, signOuts)
        rule.onNodeWithTag("more.signOutConfirm").performClick()
        assertEquals(1, signOuts)
    }

    @Test fun barTabSwitches() {
        show()
        rule.onNodeWithTag("tab.smallWorks").performClick()
        rule.onNodeWithText("showing SmallWorks").assertIsDisplayed()
        rule.onNodeWithTag("tab.smallWorks").assertIsSelected()
    }

    @Test fun moreListsAnnualLeaveAndSettings() {
        show()
        openMoreAndScrollTo("menu.annualLeave")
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
        rule.pressBack()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }

    /** Known issue #16: a manager's `navigationPages` (no Operatives, Managers, Sub Contractors) hides those rows only. */
    @Test fun theMenuShowsOnlyTheRulebooksPages() {
        show(MenuState.Ready(managerPages, operativeMode = false))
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
        show(MenuState.Ready(setOf("home", "projects", "smallWorks", "annualLeave", "settings"), operativeMode = true))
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
        rule.pressBack()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }

    /**
     * Launch checklist 6.7: at the largest text, in dark mode, on a small phone and all together, every bar tab can be
     * seen and pressed, and More opens a sheet whose rows (Annual leave, Settings, Sign out) can be reached and pressed.
     * The sheet opens in a window of its own, the phone's full size: the small phone only applies to the bar.
     */
    @Test fun theBarAndMoreStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { Shell() }) { condition ->
            listOf("tab.home", "tab.projects", "tab.smallWorks", "tab.operatives", "tab.more").forEach {
                rule.onNodeWithTag(it).assertUsable()
                rule.assertTextsNotCut(it)
                // Never under iOS's fixed 10 pt (`ContentView.swift:946–950`), at any text size or phone size.
                rule.assertTextsDrawnAtLeast(it, 10.dp)
            }
            if (condition.dark) rule.textOf("tab.projects").assertStandsOutInDark()
            rule.onNodeWithTag("tab.projects").performClick()
            rule.onNodeWithText("showing Projects").assertIsDisplayed()
            openMoreAndScrollTo("menu.annualLeave")
            rule.onNodeWithTag("menu.annualLeave").assertUsable()
            if (condition.dark) rule.textOf("menu.annualLeave").assertStandsOutInDark()
            rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.signOut"))
            rule.onNodeWithTag("menu.signOut").assertUsable()
            rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.settings"))
            rule.onNodeWithTag("menu.settings").assertUsable().performClick()
            rule.onNodeWithText("showing Settings").assertIsDisplayed()
        }
    }

    /** One look at the bar: a phone size, a text size, a saved order and whether edit mode is on. */
    private data class BarCase(val size: DpSize, val fontScale: Float, val name: String, val order: List<String>, val editing: Boolean, val tags: List<String>) {
        override fun toString() = "$name at ${size.width.value.toInt()} dp, text ×$fontScale"
    }

    /**
     * Review finding F1 on #189: every name in the bar is drawn whole (no word split) and at 10 dp or more (iOS's fixed
     * 10 pt, `ContentView.swift:946–950`), and every tab is at least 48 dp wide, on a 320, 360 and 412 dp phone at
     * each of Android's larger text sizes (×1, ×1.3, ×1.5, ×1.8 and the largest, ×2; ×1.8 is the tightest: its
     * names stopped shrinking at 10.8 dp). A 360 dp phone gives each tab less room than a 320 dp one did (53.6 dp against
     * 58.4 dp). Three bars: the default one; the three widest names a person can move into it (Wholesalers, Sub
     * Contractors, Manage Operatives: every movable tab can be put in the bar, `TabBarOrder`); and edit mode's second
     * row with the four widest names under More and Done. Every case is checked before the test fails, so the message
     * lists each one that broke.
     */
    @Test fun barNamesStayWholeAtTenDpOnA320A360AndA412DpPhone() {
        val sizes = listOf(DpSize(320.dp, 568.dp), DpSize(360.dp, 640.dp), DpSize(412.dp, 915.dp))
        val bar = listOf("tab.home", "tab.more")
        val looks = listOf(
            Triple("the default bar", emptyList<String>(), false) to bar + listOf("tab.projects", "tab.smallWorks", "tab.operatives"),
            Triple(
                "the widest names in the bar",
                listOf("wholesalers", "subContractors", "operatives", "projects", "smallWorks", "annualLeave", "managers", "settings", "help"),
                false,
            ) to bar + listOf("tab.wholesalers", "tab.subcontractors", "tab.operatives"),
            Triple(
                "edit mode with the widest names under More",
                listOf("projects", "smallWorks", "annualLeave", "settings", "help", "wholesalers", "subContractors", "operatives", "managers"),
                true,
            ) to bar + listOf("tab.projects", "tab.smallWorks", "tab.leave", "tab.settings", "tab.help", "tab.wholesalers", "tab.subcontractors", "tab.operatives", "tab.managers", "tab.edit"),
        )
        val cases = sizes.flatMap { size ->
            listOf(1f, 1.3f, 1.5f, 1.8f, 2f).flatMap { scale ->
                looks.map { (look, tags) -> BarCase(size, scale, look.first, look.second, look.third, tags) }
            }
        }
        var case by mutableStateOf(cases.first())
        rule.setContent { key(case) { OnPhone(case.fontScale, dark = false, size = case.size) { Shell(initialOrder = case.order) } } }
        val failures = mutableListOf<String>()
        cases.forEach { next ->
            rule.runOnIdle { case = next }
            rule.waitForIdle()
            if (next.editing) startEditing()
            next.tags.forEach { tag ->
                try {
                    rule.onNodeWithTag(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp)
                    rule.assertTextsNotCut(tag)
                    rule.assertTextsDrawnAtLeast(tag, 10.dp)
                } catch (failure: AssertionError) {
                    failures += "$next, $tag: ${failure.message?.lineSequence()?.firstOrNull()}"
                }
            }
        }
        assertTrue("${failures.size} bar names broke:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * Which spacing the bar chooses (BarRoom.kt), read from where Home starts in the bar: iOS's (bar 12 + row 10 =
     * 22 dp) or the tighter one (6 + 4 = 10 dp). The default bar at normal text keeps iOS's on a 412 dp and a 360 dp
     * phone (the most common width): "Manage Operatives" fits its 53.6 dp share whole at 10 dp there (#190 review M3).
     */
    @Test fun theDefaultBarKeepsIosSpacingAt412And360DpAtNormalText() {
        val sizes = listOf(DpSize(412.dp, 915.dp), DpSize(360.dp, 640.dp))
        var size by mutableStateOf(sizes.first())
        rule.setContent { key(size) { OnPhone(1f, dark = false, size = size) { Shell() } } }
        sizes.forEach { next ->
            rule.runOnIdle { size = next }
            rule.waitForIdle()
            val bar = rule.onNodeWithTag("tab.bar").fetchSemanticsNode().boundsInRoot
            val home = rule.onNodeWithTag("tab.home").fetchSemanticsNode().boundsInRoot
            val start = with(rule.density) { (home.left - bar.left).toDp() }
            assertEquals("Home starts ${start} into the bar at ${next.width}", 22f, start.value, 0.75f)
        }
    }
}
