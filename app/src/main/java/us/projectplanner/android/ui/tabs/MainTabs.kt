package us.projectplanner.android.ui.tabs

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.MenuCatalog
import us.projectplanner.android.ui.nav.MenuState
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import us.projectplanner.android.ui.nav.MenuTarget
import us.projectplanner.android.ui.nav.Page
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * The main tabs, in the iPhone's order (iOS `ContentView.swift` `defaultPrimaryTabItems` / `defaultSecondaryTabItems`).
 * Test tags are the iOS accessibility identifiers (`TabAccessibility`).
 *
 * Only the tabs every person gets on both iPhone and web are here: Home, Projects and Small Works in the bar, Annual
 * Leave and Settings under More. Operatives, Managers, Wholesalers, Sub Contractors and Help depend on the person's
 * level and toggles. Web (`lib/permissions.ts`) and iOS (`UserStore.swift`) decide that in app code, not the
 * rulebook, and disagree in places, so Android adds them once the rulebook answers (proposal P17). No Kotlin decides
 * who sees a tab.
 */
enum class MainTab(@StringRes val label: Int, @DrawableRes val icon: Int, val tag: String) {
    Home(R.string.tab_home, R.drawable.ic_tab_home, "tab.home"),
    Projects(R.string.tab_projects, R.drawable.ic_tab_projects, "tab.projects"),
    SmallWorks(R.string.tab_small_works, R.drawable.ic_tab_small_works, "tab.smallWorks"),
    AnnualLeave(R.string.tab_annual_leave, R.drawable.ic_tab_leave, "tab.leave"),
    Settings(R.string.settings, R.drawable.ic_tab_settings, "tab.settings"),
}

val PrimaryTabs = listOf(MainTab.Home, MainTab.Projects, MainTab.SmallWorks)
val MoreTabs = listOf(MainTab.AnnualLeave, MainTab.Settings)

/**
 * The tab bar and the More sheet. [content] draws the selected tab. Back on any tab but Home returns to Home, then
 * leaves the app, as Android expects. [menu] is the rulebook's `navigationPages` answer: the sheet shows the rows it
 * allows ([MenuCatalog.sectionsFor]), and "Couldn't load the rules — try again" ([onMenuRetry]) when it has none.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainTabs(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    menu: MenuState,
    onMenuRetry: () -> Unit = {},
    content: @Composable (MainTab) -> Unit,
) {
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()
    BackHandler(enabled = selected != MainTab.Home) { onSelect(MainTab.Home) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                PrimaryTabs.forEach { tab ->
                    NavigationBarItem(
                        selected = selected == tab,
                        onClick = { onSelect(tab) },
                        icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                        label = { Text(stringResource(tab.label)) },
                        modifier = Modifier.testTag(tab.tag),
                    )
                }
                NavigationBarItem(
                    selected = selected in MoreTabs,
                    onClick = { moreOpen = true },
                    icon = { Icon(painterResource(R.drawable.ic_tab_more), contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_more)) },
                    modifier = Modifier.testTag("tab.more"),
                )
            }
        },
    ) { padding ->
        // The bar already sits above the system navigation bar, so the tab's own Scaffold must not pad for it again.
        Box(
            Modifier
                .fillMaxSize()
                .padding(bottom = padding.calculateBottomPadding())
                .consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        ) {
            // Each tab keeps its scroll and saved state while another tab is shown.
            stateHolder.SaveableStateProvider(selected.name) { content(selected) }
        }
    }

    if (moreOpen) {
        val nav = LocalNavigator.current
        ModalBottomSheet(onDismissRequest = { moreOpen = false }, containerColor = PPInk.Page) {
            // iOS `MainMenuMoreSheet`: the catalogue's sections as grouped cards.
            LazyColumn(Modifier.navigationBarsPadding().padding(bottom = 16.dp).testTag("more.sheet")) {
                item {
                    Text(stringResource(R.string.menu_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
                }
                when (menu) {
                    MenuState.Loading -> item {
                        Box(Modifier.fillMaxWidth().padding(24.dp).testTag("more.loading"), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                    MenuState.RulesUnavailable -> item {
                        Text(
                            stringResource(R.string.engine_failed),
                            color = PPInk.Ink,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().clickable(onClick = onMenuRetry).padding(24.dp).testTag("more.rulesUnavailable"),
                        )
                    }
                    is MenuState.Ready -> Unit
                }
                (menu as? MenuState.Ready)?.let { MenuCatalog.sectionsFor(it.pages) }.orEmpty().forEach { section ->
                    item { GroupTitle(stringResource(section.title)) }
                    item {
                        PPCard {
                            section.entries.forEachIndexed { index, entry ->
                                if (index > 0) RowDivider()
                                MenuRow(
                                    title = stringResource(entry.title),
                                    icon = entry.icon,
                                    tag = entry.tag,
                                    subtitle = entry.subtitle?.let { stringResource(it) },
                                    onClick = {
                                        moreOpen = false
                                        when (val target = entry.target) {
                                            is MenuTarget.Open -> nav.open(Page(target.route))
                                            is MenuTarget.Tab -> MainTab.entries.firstOrNull { it.name == target.name }?.let(onSelect)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A tab whose screens come in a later phase. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComingLaterScreen(tab: MainTab) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(tab.label)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PPColor.Navy, titleContentColor = Color.White),
            )
        },
    ) { padding ->
        Text(
            stringResource(R.string.coming_later),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(padding).padding(16.dp).testTag("comingLater.${tab.tag}"),
        )
    }
}
