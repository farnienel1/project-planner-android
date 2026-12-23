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
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import us.projectplanner.android.data.MenuDetails
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.gates.waitForSignOutQuestion
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.assertTextsDrawnAt
import us.projectplanner.android.ui.assertTextsMatchIosLimit
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.nav.MenuState
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.theme.PPFamily

@RunWith(AndroidJUnit4::class)
class MainTabsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Every `NAVIGATION_PAGE_KEYS` page: an admin's `navigationPages` answer. */
    private val everyPage = MenuState.Ready(setOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help"), operativeMode = false)

    /** A manager's `navigationPages` answer (rulebook 1.122.2): no Operatives, Managers or Sub Contractors. */
    private val managerPages = setOf("home", "projects", "smallWorks", "annualLeave", "wholesalers", "settings", "help")

    private var retries = 0
    private var detailRetries = 0
    private val noDetails: Flow<MenuDetails> = flowOf(MenuDetails.Loading)

    /** The contract's "an admin: counts and words" answer of `mainMenuRowDetails` (rulebook 1.137.0). */
    private val adminDetails = MenuDetails.Ready(mapOf(
        "clients" to "2 on file",
        "projects" to "1 in progress",
        "small_works" to "1 open",
        "operatives" to "1 team members",
        "managers" to "3 active",
        "qualifications" to "1 expiring",
    ))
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
        quickCreate: List<String> = emptyList(),
        details: Flow<MenuDetails> = noDetails,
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
                    quickCreate = quickCreate,
                    details = details,
                    onDetailsRetry = { detailRetries++ },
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
        rule.waitForSignOutQuestion("more")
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

    /** Each More row draws iOS `PPIconTile` in its `PPMidnightAppearance.menuFamily(rowId:)` gradient (PPMidnightAppearance.swift:88–101). */
    @Test fun moreRowsDrawTheirIosFamilyTile() {
        show()
        mapOf(
            "menu.projects" to PPFamily.Sites,
            "menu.smallWorks" to PPFamily.Trade,
            "menu.operatives" to PPFamily.People,
            "menu.annualLeave" to PPFamily.Plan,
            "menu.siteMap" to PPFamily.Sites,
            "menu.timesheets" to PPFamily.Plan,
            "menu.qualifications" to PPFamily.Trade,
            "menu.wholesalers" to PPFamily.Trade,
            "menu.subcontractors" to PPFamily.People,
            "menu.manageUsers" to PPFamily.People,
            "menu.settings" to PPFamily.System,
            "menu.help" to PPFamily.Sites,
            "menu.resetPassword" to PPFamily.System,
        ).entries.forEachIndexed { i, (tag, family) ->
            if (i == 0) openMoreAndScrollTo(tag) else rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag(tag))
            rule.assertFamilyTile(tag, family)
        }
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
        openMoreAndScrollTo("menu.dailyOverview")
        rule.onNodeWithTag("menu.dailyOverview").performClick()
        rule.onNodeWithText("page dailyOverview").assertIsDisplayed()
        rule.pressBack()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }

    /** Known issue #16: a manager's `navigationPages` (no Operatives, Managers, Sub Contractors) hides those rows only. */
    @Test fun theMenuShowsOnlyTheRulebooksPages() {
        show(MenuState.Ready(managerPages, operativeMode = false))
        rule.onNodeWithTag("tab.more").performClick()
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

    /** Clients and Job types have no Android page yet: their rows are left out for everyone, as Home's tiles. */
    @Test fun unbuiltPagesHaveNoMoreRow() {
        show()
        // Clients would be the sheet's first row: absent as soon as the sheet opens, before any scrolling.
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("more.sheet").assertExists()
        rule.onNodeWithTag("menu.clients").assertDoesNotExist()
        rule.onNodeWithTag("more.sheet").performTouchInput { swipeUp() }
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.wholesalers"))
        rule.onNodeWithTag("menu.jobTypes").assertDoesNotExist()
        rule.onNodeWithTag("menu.wholesalers").assertIsDisplayed()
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
     * iOS's line limit for each tab's name (`ContentView.swift:950`, `lineLimit(config.multilineTitle ? 2 : 1)`, with
     * `multilineTitle` per tab at :1122–1159); iOS truncates with "…" past it (its default tail truncation).
     */
    private val iosLines = mapOf(
        "tab.home" to 1, "tab.projects" to 1, "tab.smallWorks" to 2, "tab.operatives" to 2, "tab.leave" to 2,
        "tab.managers" to 1, "tab.wholesalers" to 1, "tab.subcontractors" to 2, "tab.settings" to 1, "tab.help" to 1,
    )

    /**
     * One tab's name as iOS draws it: a fixed 10 pt that never grows with the phone's text size (`.font(.system(size: 10,
     * weight: .medium))`, `ContentView.swift:948`, More :914, Done :893), with iOS's line limit and "…" for the tabs
     * (:950) and none for More and Done (:913, :892), which must then be whole.
     */
    private fun assertNameAsOnIos(tag: String) {
        val lines = iosLines[tag]
        if (lines != null) rule.assertTextsMatchIosLimit(tag, lines, ellipsis = true) else rule.assertTextsNotCut(tag)
        rule.assertTextsDrawnAt(tag, 10.dp)
    }

    /**
     * Launch checklist 6.7: at the largest text, in dark mode, on a small phone and all together, every bar tab can be
     * seen and pressed, and its name is drawn as on iOS ([assertNameAsOnIos]: a fixed 10 pt, iOS's line limit and "…").
     * More opens a sheet whose rows (Annual leave, Settings, Sign out) can be reached and pressed. The sheet opens in a
     * window of its own, the phone's full size: the small phone only applies to the bar.
     */
    @Test fun theBarAndMoreStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { Shell() }) { condition ->
            listOf("tab.home", "tab.projects", "tab.smallWorks", "tab.operatives", "tab.more").forEach {
                rule.onNodeWithTag(it).assertUsable()
                assertNameAsOnIos(it)
            }
            if (condition.dark) rule.textOf("tab.projects").assertStandsOutInDark()
            rule.onNodeWithTag("tab.projects").performClick()
            rule.onNodeWithText("showing Projects").assertIsDisplayed()
            openMoreAndScrollTo("menu.annualLeave")
            rule.onNodeWithTag("menu.annualLeave").assertUsable()
            if (condition.dark) rule.textOf("menu.annualLeave").assertStandsOutInDark()
            rule.assertFamilyTile("menu.annualLeave", PPFamily.Plan)
            rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.signOut"))
            rule.onNodeWithTag("menu.signOut").assertUsable()
            rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.settings"))
            rule.assertFamilyTile("menu.settings", PPFamily.System)
            rule.onNodeWithTag("menu.settings").assertUsable().performClick()
            rule.onNodeWithText("showing Settings").assertIsDisplayed()
        }
    }

    /** iOS's titles "Small\nWorks" and "Manage\nOperatives" break after their first word (`ContentView.swift:1127`, :1131). */
    @Test fun smallWorksAndManageOperativesBreakAsOnIos() {
        show()
        assertEquals(listOf("Small\nWorks"), rule.textOf("tab.smallWorks").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        assertEquals(listOf("Manage\nOperatives"), rule.textOf("tab.operatives").fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
    }

    /** One look at the bar: a phone size, a text size, a saved order and whether edit mode is on. */
    private data class BarCase(
        val size: DpSize,
        val fontScale: Float,
        val name: String,
        val order: List<String>,
        val editing: Boolean,
        val rows: List<List<String>>,
    ) {
        override fun toString() = "$name at ${size.width.value.toInt()} dp, text ×$fontScale"
    }

    /**
     * Owner decision 14 Dec (match the iPhone): the bar is iOS's `ContentView.bottomBar` at every phone size and text
     * size. The bar's side padding 12 (`ContentView.swift:792`), each row's side padding 10 and HStack spacing 12
     * (`tabRow`, :878, :928), every tab, More and Done of equal width (`frame(maxWidth: .infinity)`, :895, :916, :952),
     * edit mode's first row two tabs and a `Spacer(minLength: 0)` (:780, :901–902), so a third each; each name as iOS
     * draws it ([assertNameAsOnIos]). On a 320, 360 and 412 dp phone at text ×1, ×1.3, ×1.5, ×1.8 and ×2, for the
     * default bar, the three widest names a person can move into it, and edit mode. Every case is checked before the
     * test fails, so the message lists each one that broke. A tab is narrower than 48 dp where iOS's is (a 320 dp
     * phone: 45.6 dp); it can still be seen and pressed.
     */
    @Test fun theBarIsIosBarAtEveryPhoneAndTextSize() {
        val sizes = listOf(DpSize(320.dp, 568.dp), DpSize(360.dp, 640.dp), DpSize(412.dp, 915.dp))
        val bar = listOf("tab.home", "tab.projects", "tab.smallWorks", "tab.operatives", "tab.more")
        val looks = listOf(
            Triple("the default bar", emptyList<String>(), false) to listOf(bar),
            Triple(
                "the widest names in the bar",
                listOf("wholesalers", "subContractors", "operatives", "projects", "smallWorks", "annualLeave", "managers", "settings", "help"),
                false,
            ) to listOf(listOf("tab.home", "tab.wholesalers", "tab.subcontractors", "tab.operatives", "tab.more")),
            Triple(
                "edit mode with the widest names under More",
                listOf("projects", "smallWorks", "annualLeave", "settings", "help", "wholesalers", "subContractors", "operatives", "managers"),
                true,
            ) to listOf(
                listOf("tab.settings", "tab.help"),
                listOf("tab.wholesalers", "tab.subcontractors", "tab.operatives", "tab.managers", "tab.edit"),
                listOf("tab.home", "tab.projects", "tab.smallWorks", "tab.leave", "tab.more"),
            ),
        )
        val cases = sizes.flatMap { size ->
            listOf(1f, 1.3f, 1.5f, 1.8f, 2f).flatMap { scale ->
                looks.map { (look, rows) -> BarCase(size, scale, look.first, look.second, look.third, rows) }
            }
        }
        var case by mutableStateOf(cases.first())
        rule.setContent { key(case) { OnPhone(case.fontScale, dark = false, size = case.size) { Shell(initialOrder = case.order) } } }
        val failures = mutableListOf<String>()
        fun checking(next: BarCase, what: String, block: () -> Unit) {
            try {
                block()
            } catch (failure: AssertionError) {
                failures += "$next, $what: ${failure.message?.lineSequence()?.firstOrNull()}"
            }
        }
        cases.forEach { next ->
            rule.runOnIdle { case = next }
            rule.waitForIdle()
            if (next.editing) startEditing()
            // Each row's room: the phone's width less the bar's padding (12 each side) and the row's (10 each side).
            val room = next.size.width.value - 2 * 12f - 2 * 10f
            next.rows.forEach { row ->
                // Edit mode's first row ends with iOS's Spacer, which takes a share as the tabs do.
                val shares = if (next.editing && row.size == 2) 3 else row.size
                val expected = (room - 12f * (shares - 1)) / shares
                row.forEach { tag ->
                    checking(next, tag) {
                        rule.onNodeWithTag(tag).assertIsDisplayed()
                        val width = with(rule.density) { rule.onNodeWithTag(tag).fetchSemanticsNode().size.width.toDp() }
                        assertEquals("$tag's width (iOS: an equal share)", expected, width.value, 1f)
                        assertNameAsOnIos(tag)
                    }
                }
            }
            checking(next, "spacing") {
                val barBounds = rule.onNodeWithTag("tab.bar").fetchSemanticsNode().boundsInRoot
                val home = rule.onNodeWithTag("tab.home").fetchSemanticsNode().boundsInRoot
                val start = with(rule.density) { (home.left - barBounds.left).toDp() }
                assertEquals("Home starts ${start} into the bar (iOS: 12 + 10)", 22f, start.value, 0.75f)
            }
        }
        assertTrue("${failures.size} bar checks broke:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /** An admin's four tiles, in iOS `moreQuickCreateCard`'s order. */
    private val everyTile = listOf("projects", "smallWorks", "user", "task")

    /**
     * iOS `moreQuickCreateCard`: Project, Small work, User and Task, each in its `PPMidnightAppearance.quickCreateFamily`
     * (PPMidnightAppearance.swift:114–122). User opens Add user (`.addUser`), Task the Tasks page (`.tasksDetail`).
     */
    @Test fun quickCreateHasTheIphonesFourTiles() {
        rule.setContent { Shell(quickCreate = everyTile) }
        openMoreAndScrollTo("more.quick.task")
        mapOf(
            "more.quick.project" to PPFamily.Sites,
            "more.quick.smallWork" to PPFamily.Trade,
            "more.quick.user" to PPFamily.People,
            "more.quick.task" to PPFamily.Plan,
        ).forEach { (tag, family) -> rule.assertFamilyTile(tag, family) }
        val lefts = listOf("project", "smallWork", "user", "task").map { rule.onNodeWithTag("more.quick.$it").fetchSemanticsNode().boundsInRoot.left }
        assertEquals(lefts.sorted(), lefts)
        rule.onNodeWithText("User").assertIsDisplayed()
        rule.onNodeWithText("Task").assertIsDisplayed()
    }

    @Test fun theUserTileOpensAddUser() {
        rule.setContent { Shell(quickCreate = everyTile) }
        openMoreAndScrollTo("more.quick.user")
        rule.onNodeWithTag("more.quick.user").performClick()
        rule.onNodeWithText("page addUser").assertIsDisplayed()
    }

    @Test fun theTaskTileOpensTasks() {
        rule.setContent { Shell(quickCreate = listOf("task")) }
        openMoreAndScrollTo("more.quick.task")
        rule.onNodeWithTag("more.quick.project").assertDoesNotExist()
        rule.onNodeWithTag("more.quick.user").assertDoesNotExist()
        rule.onNodeWithTag("more.quick.task").performClick()
        rule.onNodeWithText("page tasks").assertIsDisplayed()
    }

    /** The four tiles at the largest text, in dark mode and on a small phone: each usable, its word as iOS cuts it. */
    @Test fun quickCreateStaysUsableUnderEachCondition() = rule.showUnderEachCondition(content = { Shell(quickCreate = everyTile) }) {
        openMoreAndScrollTo("more.quick.task")
        listOf("project", "smallWork", "user", "task").forEach { tile ->
            rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("more.quick.$tile"))
            rule.onNodeWithTag("more.quick.$tile").assertUsable()
            // iOS `.lineLimit(2)` (PPMenuComponents.swift:190).
            rule.assertTextsMatchIosLimit("more.quick.$tile", lines = 2, ellipsis = true, iosBreaksLongWords = true)
        }
    }

    private fun detail(tag: String) = rule.onNodeWithTag("$tag.detail", useUnmergedTree = true)

    /**
     * iOS `MainMenuMoreSheet.moreRow` (`detail: subtitle ?? badge`, `PPMenuRowLabel` :87–95): the rulebook's words in grey
     * on the right of the six rows, before the chevron; other rows have none, and no row has a subtitle under its title.
     */
    @Test fun theRowsShowTheRulebooksDetailsOnTheRight() {
        rule.setContent { Shell(details = flowOf(adminDetails)) }
        openMoreAndScrollTo("menu.projects")
        detail("menu.projects").assertTextEquals("1 in progress")
        detail("menu.smallWorks").assertTextEquals("1 open")
        detail("menu.operatives").assertTextEquals("1 team members")
        detail("menu.managers").assertTextEquals("3 active")
        detail("menu.annualLeave").assertDoesNotExist()
        // Clients has a detail ("2 on file", MenuDetailsTest) but no Android page yet, so no row: `unbuiltPagesHaveNoMoreRow`.
        detail("menu.clients").assertDoesNotExist()
        val title = rule.onNode(hasText("Managers") and hasAnyAncestor(hasTestTag("menu.managers")), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val words = detail("menu.managers").fetchSemanticsNode().boundsInRoot
        assertTrue("the detail sits on the right of the title", words.left > title.right)
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.qualifications"))
        detail("menu.qualifications").assertTextEquals("1 expiring")
        detail("menu.myQualifications").assertDoesNotExist()
        rule.onNodeWithText("My timesheets and operative sign-off").assertDoesNotExist()
        rule.onNodeWithTag("more.details.rulesUnavailable").assertDoesNotExist()
    }

    /** No qualification expiring: the Qualifications row has no detail (iOS `toolBadge` gives nil for 0). */
    @Test fun noQualificationExpiringShowsNoBadge() {
        rule.setContent { Shell(details = flowOf(MenuDetails.Ready(adminDetails.details - "qualifications"))) }
        openMoreAndScrollTo("menu.qualifications")
        detail("menu.qualifications").assertDoesNotExist()
    }

    /** While the lists load the rows show no detail and still open. */
    @Test fun loadingDetailsNeverBlockTheMenu() {
        rule.setContent { Shell(details = flowOf(MenuDetails.Loading)) }
        openMoreAndScrollTo("menu.managers")
        detail("menu.clients").assertDoesNotExist()
        rule.onNodeWithTag("more.details.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithTag("menu.managers").performClick()
        rule.onNodeWithText("showing Managers").assertIsDisplayed()
    }

    /** No rulebook answer for the details: one "Couldn't load the rules — try again" line that asks again; rows still work. */
    @Test fun detailsWithNoAnswerSayCouldntLoadAndTheRowsStillOpen() {
        rule.setContent { Shell(details = flowOf(MenuDetails.RulesUnavailable)) }
        openMoreAndScrollTo("more.details.rulesUnavailable")
        val line = rule.onNodeWithTag("more.details.rulesUnavailable").assertIsDisplayed()
        line.assertHeightIsAtLeast(48.dp)
        line.performClick()
        assertEquals(1, detailRetries)
        detail("menu.clients").assertDoesNotExist()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.settings"))
        rule.onNodeWithTag("menu.settings").performClick()
        rule.onNodeWithText("showing Settings").assertIsDisplayed()
    }

    /**
     * Launch checklist 6.7 for the details: at the largest text, in dark mode and on a small phone each detail is on
     * screen, one line ending in "…" where it does not fit (iOS `.lineLimit(1)`, PPMenuComponents.swift:94), and stands
     * out in dark mode. The sheet opens in a window of its own, the phone's full size.
     */
    @Test fun theDetailsStayReadableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = { Shell(details = flowOf(adminDetails)) }) { condition ->
            openMoreAndScrollTo("menu.projects")
            listOf("menu.projects", "menu.smallWorks", "menu.managers").forEach { tag ->
                rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                detail(tag).assertIsDisplayed().assertTextMatchesIosLimit(lines = 1, ellipsis = true)
                if (condition.dark) detail(tag).assertStandsOutInDark()
            }
            rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.qualifications"))
            detail("menu.qualifications").assertIsDisplayed().assertTextMatchesIosLimit(lines = 1, ellipsis = true)
            rule.onNodeWithTag("menu.qualifications").assertUsable()
        }
    }
}
