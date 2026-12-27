package us.projectplanner.android.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertIsNotSelected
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
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import us.projectplanner.android.BuildConfig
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
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.pressBack
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.theme.PPFamily

@RunWith(AndroidJUnit4::class)
class MainTabsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** `NAVIGATION_PAGE_LABELS` (rulebook 1.133.0, P155; `MainMenuRulesTest` checks it against the real engine). */
    private val pageWords = mapOf(
        "home" to "Home", "projects" to "Projects", "smallWorks" to "Small works", "operatives" to "Operatives", "annualLeave" to "Annual Leave",
        "managers" to "Managers", "wholesalers" to "Wholesalers", "subContractors" to "Sub contractors", "settings" to "Settings", "help" to "Help & support",
    )

    /** An admin's answers: every `NAVIGATION_PAGE_KEYS` page, and the contract's `homeQuickActionChoices` "admin". */
    private val everyPage = MenuState.Ready(
        setOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help"),
        operativeMode = false,
        tiles = setOf(
            "staff-add-user", "staff-audit", "staff-clients", "staff-invoicing", "staff-job-types", "staff-manage-users", "staff-map",
            "staff-material-catalogue", "staff-qualifications",
        ),
        pageWords = pageWords,
    )

    /** A manager's `navigationPages` answer (rulebook 1.122.2): no Operatives, Managers or Sub Contractors. */
    private val managerPages = setOf("home", "projects", "smallWorks", "annualLeave", "wholesalers", "settings", "help")
    private val manager = MenuState.Ready(managerPages, operativeMode = false, tiles = setOf("staff-audit", "staff-invoicing", "staff-qualifications"), pageWords = pageWords)

    /** An operative's answers (the contract's `homeQuickActionChoices` "operative"). */
    private val operative = MenuState.Ready(
        setOf("home", "projects", "smallWorks", "annualLeave", "settings"), operativeMode = true,
        tiles = setOf("op-audit", "staff-invoicing", "staff-my-qualifications"), pageWords = pageWords,
    )

    private var retries = 0
    private var detailRetries = 0
    private val noDetails: StateFlow<MenuDetails> = MutableStateFlow(MenuDetails.Loading)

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
        details: StateFlow<MenuDetails> = noDetails,
    ) {
        var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(start) }
        var order by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(initialOrder) }
        var outcome by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(resetOutcome) }
        val pages = (menu as? MenuState.Ready)?.pages.orEmpty()
        us.projectplanner.android.ui.nav.PageHost(
            selectTab = { name -> MainTab.entries.firstOrNull { it.name == name }?.let { tab = it } },
            insideTab = { open -> open.all(tab::pushes) },
            tabs = { insidePage ->
                val nav = us.projectplanner.android.ui.nav.LocalNavigator.current
                MainTabs(
                    selected = tab,
                    onSelect = { nav.showTab(it.name) },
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
                    insidePage = insidePage,
                ) { shown ->
                    Column {
                        Text("showing ${shown.name}")
                        // Home's "Main Menu" link (`HomeQuickActions`).
                        val openMenu = LocalOpenMainMenu.current
                        Text("open the Main Menu", Modifier.testTag("openMainMenu").clickable { openMenu?.invoke() }.padding(16.dp))
                        Text("open appearance", Modifier.testTag("openAppearance").clickable { nav.open(Routes.APPEARANCE) }.padding(16.dp))
                    }
                }
            },
            page = { page ->
                val nav = us.projectplanner.android.ui.nav.LocalNavigator.current
                Text("page ${page.route}", Modifier.clickable { nav.open(Routes.MY_SCHEDULE) })
            },
        )
    }

    private fun show(menu: MenuState = everyPage) = rule.setContent { Shell(menu) }

    /** The sheet opens at full height (iOS gives it no detent), so a row scrolled to is on screen. */
    private fun openMoreAndScrollTo(tag: String) {
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag(tag))
    }

    /** Home's "Main Menu" link, then [tag] in the Main Menu. */
    private fun openMainMenuAndScrollTo(tag: String) {
        rule.onNodeWithTag("openMainMenu").performClick()
        rule.onNodeWithTag("mainMenu.sheet").performScrollToNode(hasTestTag(tag))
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
        // iOS `primaryTabItems` for an admin: Home, Projects, Small works, Operatives, then More.
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(5)
        rule.onNodeWithTag("tab.leave").assertDoesNotExist()
    }

    /** A manager's answer gives no Operatives tab: Home, Projects, Small works, More. */
    @Test fun aManagersBarFollowsTheRulebook() {
        show(manager)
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
        rule.setContent { Shell(manager, start = MainTab.Managers) }
        rule.onNodeWithText("showing Home").assertIsDisplayed()
        rule.onNodeWithTag("tab.home").assertIsSelected()
    }

    @Test fun aRoleTabRowSelectsItsTab() {
        show()
        openMoreAndScrollTo("menu.managers")
        rule.onNodeWithTag("menu.managers").performClick()
        rule.onNodeWithText("showing Managers").assertIsDisplayed()
        // iOS: with a tab under More open nothing in the bar is highlighted; More only while its sheet is open.
        rule.onNodeWithTag("tab.more").assertIsNotSelected()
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

    /**
     * iOS follows the finger on the whole bar (`.named("tabReorderArea")`): one drag from the bar over a tab under More and
     * on to another keeps moving the same tab, though the first swap moved it to another row.
     */
    @Test fun oneDragGoesOnAcrossTheRows() {
        show()
        startEditing()
        val from = rule.onNodeWithTag("tab.projects").fetchSemanticsNode().boundsInRoot
        val bar = rule.onNodeWithTag("tab.bar").fetchSemanticsNode().boundsInRoot
        val leave = rule.onNodeWithTag("tab.leave").fetchSemanticsNode().boundsInRoot
        val managers = rule.onNodeWithTag("tab.managers").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("tab.bar").performTouchInput {
            down(from.center - bar.topLeft)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -20f))
            moveTo(leave.center - bar.topLeft)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("tab.bar").performTouchInput {
            moveTo(managers.center - bar.topLeft)
            up()
        }
        rule.waitForIdle()
        // Projects swapped with Annual Leave, then (now under More) with Managers.
        assertEquals(listOf("annualLeave", "smallWorks", "operatives", "managers", "projects", "wholesalers", "subContractors", "settings", "help"), savedOrder)
    }

    /** Known issue #1723: without dragging, TalkBack moves a tab one place along the bar and the tabs under More, with the words of Home's quick actions. */
    @Test fun talkBackMovesATabWithoutDragging() {
        show()
        fun moves(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        fun words(tag: String) = moves(tag).map { it.label }
        fun move(tag: String, words: String) {
            val action = moves(tag).single { it.label == words }.action
            rule.runOnUiThread { assertTrue(action()) }
            rule.waitForIdle()
        }
        assertEquals("only while editing", emptyList<String>(), words("tab.projects"))
        startEditing()
        assertEquals("Home never moves", emptyList<String>(), words("tab.home"))
        assertEquals("the first has nothing before it", listOf("Move later"), words("tab.projects"))
        assertEquals(listOf("Move earlier", "Move later"), words("tab.smallWorks"))
        assertEquals("the last has nothing after it", listOf("Move earlier"), words("tab.help"))
        // The last tab of the bar goes under More, and its neighbour there comes into the bar.
        move("tab.operatives", "Move later")
        assertEquals(listOf("projects", "smallWorks", "annualLeave", "operatives", "managers", "wholesalers", "subContractors", "settings", "help"), savedOrder)
        // It can go on from its new place, and back.
        move("tab.operatives", "Move later")
        move("tab.operatives", "Move earlier")
        move("tab.operatives", "Move earlier")
        assertEquals(listOf("projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help"), savedOrder)
        rule.onNodeWithTag("tab.edit").performClick()
        assertEquals(emptyList<String>(), words("tab.smallWorks"))
    }

    @Test fun anOperativeHasNoEditCard() {
        show(operative)
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("menu.editTabBar").assertDoesNotExist()
    }

    @Test fun resetPasswordIsForEveryoneAndShowsTheOutcome() {
        rule.setContent {
            Shell(
                operative,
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

    @Test fun aResetThatMayBeOnItsWayIsNeverCalledUnsent() {
        rule.setContent { Shell(resetOutcome = ResetPasswordOutcome.Unconfirmed("It may be on its way.")) }
        rule.onNodeWithTag("more.resetPasswordMessage").assertTextEquals("It may be on its way.")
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
        rule.onNodeWithTag("tab.more").assertIsNotSelected()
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

    /** iOS `ContentView.swift:911–923`: More is highlighted while its sheet is open, and only then. */
    @Test fun moreIsHighlightedOnlyWhileItsSheetIsOpen() {
        show()
        rule.onNodeWithTag("tab.more").assertIsNotSelected()
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("tab.more").assertIsSelected()
        rule.onNodeWithTag("mainMenu.close").performClick()
        rule.onNodeWithTag("more.sheet").assertDoesNotExist()
        rule.onNodeWithTag("tab.more").assertIsNotSelected()
    }

    /** P155: the tabs take the rulebook's words, not the app's own. */
    @Test fun theTabsSayTheRulebooksWords() {
        rule.setContent { Shell(everyPage.copy(pageWords = pageWords + ("projects" to "Rulebook projects"))) }
        rule.onNodeWithTag("tab.projects").assertTextEquals("Rulebook projects")
        rule.onNodeWithTag("tab.smallWorks").assertTextEquals("Small works")
        rule.onNodeWithTag("tab.operatives").assertTextEquals("Operatives")
    }

    /** P155: so do the menu's rows; a row the rulebook does not name keeps its own words, as iOS `menuItemLabel(key, fallback)`. */
    @Test fun theRowsSayTheRulebooksWords() {
        rule.setContent { Shell(everyPage.copy(rowWords = mapOf("dashboard_annual_leave" to "Rulebook leave"))) }
        openMoreAndScrollTo("menu.annualLeave")
        rule.onNodeWithTag("menu.annualLeave").assertTextContains("Rulebook leave")
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.help"))
        rule.onNodeWithTag("menu.help").assertTextContains("Help & support")
    }

    /** iOS `QuickMenuSheet`: "Main Menu" with Done, the navy card, the rows, Sign out and the version line. */
    @Test fun homesMainMenuIsTheIphonesOwnSheet() {
        rule.setContent { Shell(quickCreate = jobTiles) }
        rule.onNodeWithTag("openMainMenu").performClick()
        rule.onNodeWithTag("mainMenu.title").assertTextEquals("Main Menu")
        rule.onNodeWithText("Start something new").assertIsDisplayed()
        // The Main Menu is Home's: More is not highlighted.
        rule.onNodeWithTag("tab.more").assertIsNotSelected()
        listOf("project", "smallWork", "user", "task").forEach { rule.onNodeWithTag("mainMenu.quick.$it").assertIsDisplayed() }
        rule.onNodeWithTag("menu.editTabBar").assertIsDisplayed()
        rule.onNodeWithTag("mainMenu.sheet").performScrollToNode(hasTestTag("mainMenu.version"))
        rule.onNodeWithTag("mainMenu.version").assertTextEquals("Project Planner · v${BuildConfig.VERSION_NAME}")
        rule.onNodeWithTag("mainMenu.sheet").performScrollToNode(hasTestTag("mainMenu.done"))
        rule.onNodeWithTag("mainMenu.done").performClick()
        rule.onNodeWithTag("mainMenu.sheet").assertDoesNotExist()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }

    @Test fun mainMenuRowsAndTilesOpenTheirPages() {
        rule.setContent { Shell(quickCreate = jobTiles) }
        openMainMenuAndScrollTo("menu.siteAudit")
        rule.onNodeWithTag("menu.siteAudit").performClick()
        rule.onNodeWithText("page siteAudit").assertIsDisplayed()
        rule.pressBack()
        openMainMenuAndScrollTo("mainMenu.quick.task")
        rule.onNodeWithTag("mainMenu.quick.task").performClick()
        rule.onNodeWithText("page tasks").assertIsDisplayed()
    }

    /** Both menus say so when the rulebook has no answer, and show no row. */
    @Test fun theMainMenuShowsNoGuessedRow() {
        show(MenuState.RulesUnavailable)
        rule.onNodeWithTag("openMainMenu").performClick()
        rule.onNodeWithTag("mainMenu.rulesUnavailable").assertIsDisplayed().performClick()
        assertEquals(1, retries)
        rule.onNodeWithTag("menu.siteAudit").assertDoesNotExist()
    }

    /** iOS: a page pushed inside the tab (Settings › Appearance) keeps the bar; a tab tapped then closes the page. */
    @Test fun aSettingsPageKeepsTheBar() {
        rule.setContent { Shell(start = MainTab.Settings) }
        rule.onNodeWithTag("openAppearance").performClick()
        rule.onNodeWithText("page appearance").assertIsDisplayed()
        rule.onNodeWithText("showing Settings").assertDoesNotExist()
        rule.onNodeWithTag("tab.bar").assertIsDisplayed()
        // Back closes the page, not the tab.
        rule.pressBack()
        rule.onNodeWithText("showing Settings").assertIsDisplayed()
        rule.onNodeWithTag("openAppearance").performClick()
        rule.onNodeWithTag("tab.projects").performClick()
        rule.onNodeWithText("showing Projects").assertIsDisplayed()
        rule.onNodeWithText("page appearance").assertDoesNotExist()
    }

    /** A page the iPhone shows as a sheet covers the bar, also from a page inside the tab; Back returns to that page. */
    @Test fun aSheetPageOverASettingsPageCoversTheBar() {
        rule.setContent { Shell(start = MainTab.Settings) }
        rule.onNodeWithTag("openAppearance").performClick()
        rule.onNodeWithText("page appearance").performClick()
        rule.onNodeWithText("page mySchedule").assertIsDisplayed()
        rule.onNodeWithTag("tab.bar").assertDoesNotExist()
        rule.pressBack()
        rule.onNodeWithText("page appearance").assertIsDisplayed()
        rule.onNodeWithTag("tab.bar").assertIsDisplayed()
    }

    /** The same page over Home (iOS presents it there as a sheet) covers the bar. */
    @Test fun theSamePageOverHomeCoversTheBar() {
        show()
        rule.onNodeWithTag("openAppearance").performClick()
        rule.onNodeWithText("page appearance").assertIsDisplayed()
        rule.onNodeWithTag("tab.bar").assertDoesNotExist()
    }

    /** iOS `.mainMenuOpenSurface` (`ContentView.swift:176–189`): a menu page opens over Home, whatever tab was open. */
    @Test fun aMenuPageOpensOverHome() {
        rule.setContent { Shell(start = MainTab.Settings) }
        openMoreAndScrollTo("menu.siteAudit")
        rule.onNodeWithTag("menu.siteAudit").performClick()
        rule.onNodeWithText("page siteAudit").assertIsDisplayed()
        rule.pressBack()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }

    @Test fun aMenuRowOpensItsPageAndBackClosesIt() {
        show()
        openMoreAndScrollTo("menu.timesheets")
        rule.onNodeWithTag("menu.timesheets").performClick()
        rule.onNodeWithText("page timesheets").assertIsDisplayed()
        rule.pressBack()
        rule.onNodeWithText("showing Home").assertIsDisplayed()
    }

    /** Known issue #16: a manager's `navigationPages` (no Operatives, Managers, Sub Contractors) hides those rows only. */
    @Test fun theMenuShowsOnlyTheRulebooksPages() {
        show(manager)
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("menu.projects").assertIsDisplayed()
        rule.onNodeWithTag("menu.operatives").assertDoesNotExist()
        rule.onNodeWithTag("menu.managers").assertDoesNotExist()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.wholesalers"))
        rule.onNodeWithTag("menu.wholesalers").assertIsDisplayed()
        rule.onNodeWithTag("menu.subcontractors").assertDoesNotExist()
        // Rows outside the main pages follow their tile's answer: no Site map, Add user or Manage users for a manager.
        rule.onNodeWithTag("menu.siteMap").assertDoesNotExist()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.settings"))
        rule.onNodeWithTag("menu.addUser").assertDoesNotExist()
        rule.onNodeWithTag("menu.manageUsers").assertDoesNotExist()
        rule.onNodeWithTag("menu.settings").assertIsDisplayed()
    }

    /** As the website's menu: somebody who may add operatives only reads "Add operative", an administrator "Add user". */
    @Test fun addUsersRowNamesWhatThePersonMayAdd() {
        var menu by mutableStateOf(everyPage.copy(addUserWords = "Add operative"))
        rule.setContent { Shell(menu) }
        openMoreAndScrollTo("menu.addUser")
        rule.onNodeWithTag("menu.addUser").assertTextContains("Add operative")
        menu = everyPage.copy(addUserWords = "Add user")
        rule.onNodeWithTag("menu.addUser").assertTextContains("Add user")
    }

    /** An operative's answer: no Help row. */
    @Test fun anOperativeHasNoHelpRow() {
        show(operative)
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.settings"))
        rule.onNodeWithTag("menu.settings").assertIsDisplayed()
        rule.onNodeWithTag("menu.help").assertDoesNotExist()
    }

    /** An admin's Clients and Job types rows open their pages; a manager without the answers has neither. */
    @Test fun clientsAndJobTypesHaveARow() {
        show()
        openMoreAndScrollTo("menu.clients")
        rule.onNodeWithTag("menu.clients").assertIsDisplayed()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.jobTypes"))
        rule.onNodeWithTag("menu.jobTypes").assertIsDisplayed()
    }

    @Test fun withoutTheRulebooksYesThereIsNoClientsOrJobTypesRow() {
        show(manager)
        rule.onNodeWithTag("tab.more").performClick()
        rule.onNodeWithTag("menu.clients").assertDoesNotExist()
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.wholesalers"))
        rule.onNodeWithTag("menu.jobTypes").assertDoesNotExist()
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
     * `multilineTitle` per tab at :1123–1158); iOS truncates with "…" past it (its default tail truncation).
     */
    private val iosLines = mapOf(
        "tab.home" to 1, "tab.projects" to 1, "tab.smallWorks" to 2, "tab.operatives" to 2, "tab.leave" to 2,
        "tab.managers" to 1, "tab.wholesalers" to 1, "tab.subcontractors" to 2, "tab.settings" to 1, "tab.help" to 2,
    )

    /**
     * One tab's name as iOS draws it: a fixed 10 pt that never grows with the phone's text size (`.font(.system(size: 10,
     * weight: .medium))`, `ContentView.swift:948`, More :914, Done :893), with iOS's line limit and "…" for the tabs
     * (:950) and none for More and Done (:913, :892), which must then be whole. [phone320]: the bar is on a 320 dp phone.
     */
    private fun assertNameAsOnIos(tag: String, phone320: Boolean) {
        val lines = iosLines[tag]
        // "Operatives" is one word wider than its share of a 320 dp bar (45.6 dp). iOS gives it two lines and no
        // `minimumScaleFactor` (`ContentView.swift:950–951`, :1132), so SwiftUI breaks it on to the second, as here.
        // On any wider phone it must be whole.
        val breaks = phone320 && tag == "tab.operatives"
        if (lines != null) rule.assertTextsMatchIosLimit(tag, lines, ellipsis = true, iosBreaksLongWords = breaks) else rule.assertTextsNotCut(tag)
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
                assertNameAsOnIos(it, phone320 = condition.small)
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

    /** As above for Home's Main Menu: its title, Done, navy tiles, rows, Sign out and version line. */
    @Test fun theMainMenuStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { Shell(quickCreate = jobTiles) }) { condition ->
            rule.onNodeWithTag("openMainMenu").performClick()
            rule.onNodeWithTag("mainMenu.title").assertIsDisplayed()
            rule.assertTextsNotCut("mainMenu.title")
            rule.onNodeWithTag("mainMenu.done").assertUsable()
            rule.assertTextsNotCut("mainMenu.done")
            listOf("project", "smallWork", "user", "task").forEach { tile ->
                rule.onNodeWithTag("mainMenu.sheet").performScrollToNode(hasTestTag("mainMenu.quick.$tile"))
                rule.onNodeWithTag("mainMenu.quick.$tile").assertUsable()
                // iOS `.lineLimit(2)` (PPMenuComponents.swift:190).
                rule.assertTextsMatchIosLimit("mainMenu.quick.$tile", lines = 2, ellipsis = true, iosBreaksLongWords = true)
            }
            rule.onNodeWithTag("mainMenu.sheet").performScrollToNode(hasTestTag("menu.siteAudit"))
            rule.onNodeWithTag("menu.siteAudit").assertUsable()
            if (condition.dark) rule.textOf("menu.siteAudit").assertStandsOutInDark()
            rule.onNodeWithTag("mainMenu.sheet").performScrollToNode(hasTestTag("menu.signOut"))
            rule.onNodeWithTag("menu.signOut").assertUsable()
            rule.onNodeWithTag("mainMenu.sheet").performScrollToNode(hasTestTag("mainMenu.version"))
            rule.assertTextsNotCut("mainMenu.version")
        }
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
                        assertNameAsOnIos(tag, phone320 = next.size.width == 320.dp)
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

    /** The tiles besides User (`QuickCreateViewModel.kinds`) of someone who may create both kinds; an admin's fourth is User. */
    private val jobTiles = listOf("projects", "smallWorks", "task")

    /**
     * iOS `moreQuickCreateCard`: Project, Small work, User and Task, each in its `PPMidnightAppearance.quickCreateFamily`
     * (PPMidnightAppearance.swift:114–122). User opens Add user (`.addUser`), Task the Tasks page (`.tasksDetail`).
     */
    @Test fun quickCreateHasTheIphonesFourTiles() {
        rule.setContent { Shell(quickCreate = jobTiles) }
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
        rule.setContent { Shell(quickCreate = jobTiles) }
        openMoreAndScrollTo("more.quick.user")
        rule.onNodeWithTag("more.quick.user").performClick()
        rule.onNodeWithText("page addUser").assertIsDisplayed()
    }

    @Test fun theTaskTileOpensTasks() {
        // Someone the rulebook gives neither a job to create nor Add user.
        rule.setContent { Shell(everyPage.copy(tiles = everyPage.tiles - "staff-add-user"), quickCreate = listOf("task")) }
        openMoreAndScrollTo("more.quick.task")
        rule.onNodeWithTag("more.quick.project").assertDoesNotExist()
        rule.onNodeWithTag("more.quick.user").assertDoesNotExist()
        rule.onNodeWithTag("more.quick.task").performClick()
        rule.onNodeWithText("page tasks").assertIsDisplayed()
    }

    /** The four tiles at the largest text, in dark mode and on a small phone: each usable, its word as iOS cuts it. */
    @Test fun quickCreateStaysUsableUnderEachCondition() = rule.showUnderEachCondition(content = { Shell(quickCreate = jobTiles) }) {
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
        rule.setContent { Shell(details = MutableStateFlow(adminDetails)) }
        openMoreAndScrollTo("menu.clients")
        detail("menu.clients").assertTextEquals("2 on file")
        rule.onNodeWithTag("more.sheet").performScrollToNode(hasTestTag("menu.projects"))
        detail("menu.projects").assertTextEquals("1 in progress")
        detail("menu.smallWorks").assertTextEquals("1 open")
        detail("menu.operatives").assertTextEquals("1 team members")
        detail("menu.managers").assertTextEquals("3 active")
        detail("menu.annualLeave").assertDoesNotExist()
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
        rule.setContent { Shell(details = MutableStateFlow(MenuDetails.Ready(adminDetails.details - "qualifications"))) }
        openMoreAndScrollTo("menu.qualifications")
        detail("menu.qualifications").assertDoesNotExist()
    }

    /** While the lists load the rows show no detail and still open. */
    @Test fun loadingDetailsNeverBlockTheMenu() {
        rule.setContent { Shell(details = MutableStateFlow(MenuDetails.Loading)) }
        openMoreAndScrollTo("menu.managers")
        detail("menu.clients").assertDoesNotExist()
        rule.onNodeWithTag("more.details.rulesUnavailable").assertDoesNotExist()
        rule.onNodeWithTag("menu.managers").performClick()
        rule.onNodeWithText("showing Managers").assertIsDisplayed()
    }

    /** No rulebook answer for the details: one "Couldn't load the rules — try again" line that asks again; rows still work. */
    @Test fun detailsWithNoAnswerSayCouldntLoadAndTheRowsStillOpen() {
        rule.setContent { Shell(details = MutableStateFlow(MenuDetails.RulesUnavailable)) }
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
        rule.showUnderEachCondition(content = { Shell(details = MutableStateFlow(adminDetails)) }) { condition ->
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
