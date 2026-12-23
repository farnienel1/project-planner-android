package us.projectplanner.android.ui.tabs

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Handyman
import us.projectplanner.android.ui.jobedit.QuickCreateViewModel
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.SupervisorAccount
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import us.projectplanner.android.R
import us.projectplanner.android.data.MenuDetails
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.gates.SignOutQuestion
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.MenuCatalog
import us.projectplanner.android.ui.nav.MenuEntry
import us.projectplanner.android.ui.nav.MenuState
import us.projectplanner.android.ui.nav.MenuTarget
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

/**
 * The main tabs, in the iPhone's order (iOS `ContentView.swift` `defaultPrimaryTabItems` / `defaultSecondaryTabItems`,
 * :1119–1159). Test tags are the iOS accessibility identifiers (`TabAccessibility`). [page] is the tab's
 * `NAVIGATION_PAGE_KEYS` key: a tab other than Home shows only when the rulebook's `navigationPages` gives that page
 * (RULEBOOK §35; iOS `UserStore.canViewProjects` / `canViewOperatives` / `isAnnualLeaveFeatureEnabled` /
 * `canViewManagers` / `canAccessWholesalers` / `canManageSubcontractors` / `canViewHelp`, each `canOpenPage`). No
 * Kotlin decides who sees a tab.
 */
enum class MainTab(
    @StringRes val label: Int,
    val page: String,
    val tag: String,
    @DrawableRes private val drawable: Int = 0,
    private val vector: (() -> ImageVector)? = null,
    /** iOS `multilineTitle` (`ContentView.swift:1122–1159`): the bar name's line limit, `lineLimit(multilineTitle ? 2 : 1)` (:950). */
    val barLines: Int = 1,
    /** The name in the bar: iOS's own title, which breaks "Small\nWorks" and "Manage\nOperatives" (:1127, :1131). */
    @StringRes val barLabel: Int = label,
) {
    Home(R.string.tab_home, "home", "tab.home", R.drawable.ic_tab_home),
    Projects(R.string.tab_projects, "projects", "tab.projects", R.drawable.ic_tab_projects),
    SmallWorks(R.string.tab_small_works, "smallWorks", "tab.smallWorks", R.drawable.ic_tab_small_works, barLines = 2, barLabel = R.string.tab_small_works_bar),
    Operatives(R.string.tab_operatives, "operatives", "tab.operatives", vector = { Icons.Rounded.Groups }, barLines = 2, barLabel = R.string.tab_operatives_bar),
    AnnualLeave(R.string.tab_annual_leave, "annualLeave", "tab.leave", R.drawable.ic_tab_leave, barLines = 2),
    Managers(R.string.tab_managers, "managers", "tab.managers", vector = { Icons.Rounded.SupervisorAccount }),
    Wholesalers(R.string.tab_wholesalers, "wholesalers", "tab.wholesalers", vector = { Icons.Rounded.Apartment }),
    SubContractors(R.string.tab_subcontractors, "subContractors", "tab.subcontractors", vector = { Icons.Rounded.Engineering }, barLines = 2),
    Settings(R.string.settings, "settings", "tab.settings", R.drawable.ic_tab_settings),
    Help(R.string.tab_help, "help", "tab.help", vector = { Icons.AutoMirrored.Rounded.Help });

    @Composable
    fun painter(): Painter = vector?.let { rememberVectorPainter(it()) } ?: painterResource(drawable)

    companion object {
        fun ofPage(page: String): MainTab? = entries.firstOrNull { it.page == page }
    }
}

/**
 * The tab bar, its "Edit main menu bar" mode and the More sheet. [content] draws the selected tab. Back on any tab but
 * Home returns to Home, then leaves the app, as Android expects.
 *
 * [menu] is the rulebook's answer (`navigationPages`, and operative mode from the session's `permissionLevelOf`): the bar holds Home
 * and the first allowed tabs in [order] (the person's saved order on this phone, [TabBarOrder.layout]); the rest are
 * under More. Without an answer the bar holds Home and More only, and More says "Couldn't load the rules — try again"
 * ([onMenuRetry]). A selected tab the answer no longer allows goes back to Home (iOS `isValidTabTag`).
 *
 * Edit mode (iOS `isReorderingTabs`, `ContentView.swift` :529–545, :757–797, :877–1002): the movable icons jiggle,
 * the tabs under More show in two rows above the bar with "Drag icons to reorder" and Done, and dragging one tab onto
 * another swaps them ([onSwap], saved at once). Taps on movable tabs and on More do nothing then; Home still opens.
 */
/**
 * Opens the Main Menu (the More sheet) from a tab's own content: Home's "Main Menu" link above Quick actions (iOS
 * `HomeView.quickActionsHeaderRow`, `home.mainMenu`). Null outside [MainTabs].
 */
val LocalOpenMainMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainTabs(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    menu: MenuState,
    onMenuRetry: () -> Unit = {},
    order: List<String> = emptyList(),
    onSwap: (source: String, destination: String) -> Unit = { _, _ -> },
    resetOutcome: ResetPasswordOutcome? = null,
    onResetPassword: () -> Unit = {},
    onDismissReset: () -> Unit = {},
    onSignOut: () -> Unit = {},
    /** The "Quick create" job kinds this person may create (`canCreateJob`), in order; empty shows no card. */
    quickCreate: List<String> = emptyList(),
    /** The More rows' details (`mainMenuRowDetails`), collected only while the sheet is open. */
    details: Flow<MenuDetails> = NoMenuDetails,
    /** Asks the details again after their "Couldn't load the rules — try again". */
    onDetailsRetry: () -> Unit = {},
    content: @Composable (MainTab) -> Unit,
) {
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var askingSignOut by rememberSaveable { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()
    val ready = menu as? MenuState.Ready
    val pages = ready?.pages.orEmpty()
    val layout = TabBarOrder.layout(order, pages)
    // iOS `isValidTabTag`: a tab the rulebook no longer gives goes back to Home. Without an answer nothing is moved.
    val allowed = ready == null || selected == MainTab.Home || selected.page in pages
    LaunchedEffect(allowed) { if (!allowed) onSelect(MainTab.Home) }
    val shown = if (allowed) selected else MainTab.Home
    BackHandler(enabled = shown != MainTab.Home && !editing) { onSelect(MainTab.Home) }
    BackHandler(enabled = editing) { editing = false }

    Scaffold(
        bottomBar = {
            TabBar(
                selected = shown,
                layout = layout,
                editing = editing,
                onDone = { editing = false },
                onSelect = onSelect,
                onMore = { moreOpen = true },
                onSwap = onSwap,
            )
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
            // Home's "Main Menu" link opens the same More sheet (iOS `home.mainMenu` → `showingQuickMenu`).
            // Remembered: a static local re-composes every reader when its value changes. `editing` and `moreOpen` are
            // state, so the one lambda reads them live.
            val openMenu: () -> Unit = remember { { if (!editing) moreOpen = true } }
            CompositionLocalProvider(LocalOpenMainMenu provides openMenu) {
                stateHolder.SaveableStateProvider(shown.name) { content(shown) }
            }
        }
    }

    if (moreOpen) {
        val shownDetails by details.collectAsStateWithLifecycle(MenuDetails.Loading)
        MoreSheet(
            menu = menu,
            quickCreate = quickCreate,
            onMenuRetry = onMenuRetry,
            details = shownDetails,
            onDetailsRetry = onDetailsRetry,
            onDismiss = { moreOpen = false },
            onSelect = onSelect,
            onAction = { target ->
                moreOpen = false
                when (target) {
                    MenuTarget.EditTabBar -> editing = true
                    MenuTarget.ResetPassword -> onResetPassword()
                    MenuTarget.SignOut -> askingSignOut = true
                    else -> Unit
                }
            },
        )
    }

    // iOS `.mainMenuSignOut`: the sign-out question every sign-out button asks (with changes waiting, how many).
    SignOutQuestion("more", askingSignOut, onAskingChange = { askingSignOut = it }, onSignOut = onSignOut)

    // iOS `HomeView` "Reset password" alert; it waits while the app lock is over the app.
    if (resetOutcome != null && !LocalAppLockCovering.current) {
        AlertDialog(
            onDismissRequest = onDismissReset,
            title = { Text(stringResource(R.string.reset_password_title)) },
            text = {
                Text(
                    when (resetOutcome) {
                        is ResetPasswordOutcome.Sent -> stringResource(R.string.reset_password_sent, resetOutcome.email)
                        is ResetPasswordOutcome.NotSent -> stringResource(R.string.reset_password_failed, resetOutcome.reason)
                    },
                    modifier = Modifier.testTag("more.resetPasswordMessage"),
                )
            },
            confirmButton = {
                TextButton(onClick = onDismissReset, modifier = Modifier.testTag("more.resetPasswordOk")) { Text(stringResource(R.string.ok)) }
            },
        )
    }
}

/** iOS `ContentView.bottomBar`. */
@Composable
private fun TabBar(
    selected: MainTab,
    layout: TabBarOrder.Layout,
    editing: Boolean,
    onDone: () -> Unit,
    onSelect: (MainTab) -> Unit,
    onMore: () -> Unit,
    onSwap: (String, String) -> Unit,
) {
    // Each tab's place on screen, so a drag knows which tab it is over (iOS `TabFramePreferenceKey`).
    val frames = remember { mutableStateMapOf<String, Rect>() }
    val angle = jiggleAngle(editing)
    val bar = layout.bar.mapNotNull(MainTab::ofPage)
    val more = layout.more.mapNotNull(MainTab::ofPage)
    // iOS `tabRow`: every tab, More and Done an equal share (`frame(maxWidth: .infinity)`).
    val button: @Composable (MainTab, Modifier) -> Unit = { tab, modifier ->
        key(tab) {
            TabButton(tab, selected == tab, editing, angle, frames, onSelect, onSwap, modifier)
        }
    }
    // iOS: in edit mode the first two tabs under More, then the rest with Done (`ContentView.swift:759–787`).
    val firstEdit = if (editing) more.take(2) else emptyList()
    val restEdit = if (editing) more.drop(2) else emptyList()
    Surface(color = PPInk.Card, shadowElevation = 8.dp, modifier = Modifier.testTag("tab.bar")) {
        // iOS `bottomBar` (:762–794): rows 8 apart, the bar's padding 12 at the sides, 6 above and 8 below.
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(horizontal = 12.dp)
                .padding(top = 6.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(editing) {
                // iOS: the hint's own row has another 12 at the sides (:774).
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        stringResource(R.string.tab_reorder_hint),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = PPColor.Brand,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(PPColor.Brand.copy(alpha = 0.15f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("tab.reorderHint"),
                    )
                }
            }
            if (firstEdit.isNotEmpty()) {
                // iOS `tabRow(for: topSecondary, isSecondary: false, showsMoreToggle: false)` (:780): the two tabs and a
                // `Spacer(minLength: 0)` (:901–902), which takes a share as they do.
                TabRow {
                    firstEdit.forEach { button(it, Modifier.weight(1f)) }
                    Spacer(Modifier.weight(1f))
                }
                if (restEdit.isNotEmpty()) {
                    // iOS `tabRow(for: bottomSecondary, isSecondary: true)` (:784): the tabs, then Done (:883–899).
                    TabRow {
                        restEdit.forEach { button(it, Modifier.weight(1f)) }
                        EditDoneButton(onDone, Modifier.weight(1f))
                    }
                }
            }
            TabRow {
                bar.forEach { button(it, Modifier.weight(1f)) }
                BarButton(
                    label = stringResource(R.string.tab_more),
                    painter = painterResource(R.drawable.ic_tab_more),
                    selected = selected in more,
                    tag = "tab.more",
                    // iOS's More has no line limit (:913–914).
                    lines = null,
                    onClick = { if (!editing) onMore() },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private val NoAngle: () -> Float = { 0f }

/**
 * iOS `tabRow` (`ContentView.swift:877–934`): an `HStack(spacing: 12)` with 10 at the sides and 6 above and below, on a
 * capsule. Its tabs share the width equally (each `Modifier.weight(1f)`, iOS `frame(maxWidth: .infinity)`).
 */
@Composable
private fun TabRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(PPInk.Page)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * iOS's bar names, More and Done: `.font(.system(size: 10, weight: .medium))` (`ContentView.swift:948`, :914, :893), a
 * fixed size that does not grow with the phone's text size. The name is laid out with the phone's own density at a
 * font scale of 1, so 10 sp is exactly 10 dp at every text size (turning 10 dp into sp under Android's non-linear font
 * scaling does not come back to exactly 10 dp: about 2 % over at ×1.5 and above). The line height (iOS's for a 10 pt
 * system font, about 12) is fixed the same way. [lines]: iOS's line limit, with "…" past it; null, no limit.
 */
@Composable
private fun BarName(text: String, color: Color, lines: Int?) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        Text(
            text, color = color, style = LocalTextStyle.current.merge(BarNameStyle),
            maxLines = lines ?: Int.MAX_VALUE, overflow = if (lines != null) TextOverflow.Ellipsis else TextOverflow.Clip,
        )
    }
}

private val BarNameStyle = TextStyle(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)

/**
 * iOS `jiggleTabs`: ±1.4° every 120 ms while editing (0 otherwise). Read only where the tab is drawn
 * (`graphicsLayer`), so the bar is not composed again on every frame.
 */
@Composable
private fun jiggleAngle(editing: Boolean): () -> Float {
    if (!editing) return NoAngle
    val transition = rememberInfiniteTransition(label = "jiggle")
    val angle = transition.animateFloat(
        initialValue = -1.4f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(120, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "jiggleAngle",
    )
    return remember(angle) { { angle.value } }
}

/** iOS `tabButton(for:)`: Home never moves; in edit mode the others jiggle, ignore taps and can be dragged. */
@Composable
private fun TabButton(
    tab: MainTab,
    selected: Boolean,
    editing: Boolean,
    angle: () -> Float,
    frames: MutableMap<String, Rect>,
    onSelect: (MainTab) -> Unit,
    onSwap: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val movable = tab != MainTab.Home
    val swap by rememberUpdatedState(onSwap)
    DisposableEffect(tab) { onDispose { frames.remove(tab.page) } }
    BarButton(
        label = stringResource(tab.barLabel),
        painter = tab.painter(),
        selected = selected,
        tag = tab.tag,
        lines = tab.barLines,
        onClick = { if (!(editing && movable)) onSelect(tab) },
        modifier = modifier
            .onGloballyPositioned { frames[tab.page] = it.boundsInRoot() }
            .graphicsLayer { rotationZ = if (editing && movable) angle() else 0f }
            .pointerInput(tab, editing) {
                if (!editing || !movable) return@pointerInput
                detectDragGestures { change, _ ->
                    val origin = frames[tab.page]?.topLeft ?: return@detectDragGestures
                    val point = origin + change.position
                    val over = frames.entries.firstOrNull { (page, frame) -> page != tab.page && frame.contains(point) }?.key
                    if (over != null) swap(tab.page, over)
                }
            },
    )
}

/**
 * iOS `tabButton(for:)` (`ContentView.swift:936–984`) and More (:904–925): the icon, 2 below it the name
 * ([BarName]), with iOS's line limit [lines] and "…" past it (null: no limit, as iOS's More), 8 above and below.
 */
@Composable
private fun BarButton(
    label: String,
    painter: Painter,
    selected: Boolean,
    tag: String,
    lines: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (selected) PPColor.Brand else PPInk.Ink.copy(alpha = 0.85f)
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) PPColor.Brand.copy(alpha = 0.18f) else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(vertical = 8.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(painter, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))  // iOS `.font(.system(size: 20))` (`ContentView.swift:946`, More :911)
        BarName(label, tint, lines)
    }
}

/** iOS's Edit / Done button at the end of the second row under More (`tab.edit`, :883–899). Only shown while editing. */
@Composable
private fun EditDoneButton(onDone: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onDone)
            .padding(vertical = 8.dp)
            .testTag("tab.edit"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(20.dp))  // iOS size 20 (:891)
        // iOS's "Done" has no line limit (:892–893).
        BarName(stringResource(R.string.done), PPColor.Brand, lines = null)
    }
}

/**
 * iOS `MainMenuMoreSheet`: "Edit main menu bar" on its own card first (not in operative mode), the catalogue's
 * sections as grouped cards (Reset password ends App & account), then Sign out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreSheet(
    menu: MenuState,
    quickCreate: List<String>,
    onMenuRetry: () -> Unit,
    details: MenuDetails,
    onDetailsRetry: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (MainTab) -> Unit,
    onAction: (MenuTarget) -> Unit,
) {
    val nav = LocalNavigator.current
    val rowClick: (MenuEntry) -> Unit = { entry ->
        when (val target = entry.target) {
            is MenuTarget.Open -> {
                onDismiss()
                nav.open(Page(target.route))
            }
            is MenuTarget.Tab -> {
                onDismiss()
                MainTab.entries.firstOrNull { it.name == target.name }?.let(onSelect)
            }
            else -> onAction(target)
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = PPInk.Page) {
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
                is MenuState.Ready -> if (!menu.operativeMode) item {
                    val entry = MenuCatalog.editBar
                    PPCard(Modifier.padding(top = 10.dp)) {
                        MenuRow(
                            title = stringResource(entry.title),
                            icon = entry.icon,
                            tag = entry.tag,
                            subtitle = entry.subtitle?.let { stringResource(it) },
                            onClick = { rowClick(entry) },
                            family = entry.family,
                            titleWeight = FontWeight.Normal,
                        )
                    }
                }
            }
            // iOS `moreQuickCreateCard`: Project and Small work (`canCreateJob`, A40), User (`isAdminOutsideOperativeMode`,
            // iOS `canAddUserQuick`) and Task (everyone), as [QuickCreateViewModel] lists them.
            if (menu is MenuState.Ready && quickCreate.isNotEmpty()) {
                item { GroupTitle(stringResource(R.string.menu_quick_create)) }
                item {
                    PPCard {
                        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            quickCreate.forEach { kind ->
                                QuickCreateTile(kind, Modifier.weight(1f)) {
                                    onDismiss()
                                    when (kind) {
                                        // iOS `.openSurface(.addUser)`: the admin's Add user page.
                                        QuickCreateViewModel.USER -> nav.open(Routes.ADD_USER)
                                        // iOS `.openSurface(.tasksDetail)`: the Tasks page.
                                        QuickCreateViewModel.TASK -> nav.open(Routes.TASKS)
                                        else -> nav.open(Routes.JOB_CREATE, "kind" to kind)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // The rows' details had no rulebook answer: one line says so and asks again; the rows still open.
            if (menu is MenuState.Ready && details == MenuDetails.RulesUnavailable) item {
                Text(
                    stringResource(R.string.engine_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink2,
                    textAlign = TextAlign.Center,
                    // At least 48 dp high: a touch target Android can press (the words keep their look).
                    modifier = Modifier.testTag("more.details.rulesUnavailable").fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onDetailsRetry)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
            (menu as? MenuState.Ready)?.let { MenuCatalog.sectionsFor(it.pages) }.orEmpty().forEach { section ->
                item { GroupTitle(stringResource(section.title)) }
                item {
                    PPCard {
                        section.entries.forEachIndexed { index, entry ->
                            if (index > 0) RowDivider()
                            // iOS `moreRow`: the title and, on the right, the rulebook's detail (`subtitle ?? badge`);
                            // no subtitle under the title (iOS shows `spec.detail` only on "Edit main menu bar").
                            MenuRow(
                                title = stringResource(entry.title),
                                icon = entry.icon,
                                tag = entry.tag,
                                detail = entry.detailIn(details),
                                onClick = { rowClick(entry) },
                                family = entry.family,
                                titleWeight = FontWeight.Normal,
                            )
                        }
                    }
                }
            }
            // iOS `signOutButton` (shown to everyone, `PPSignOutButtonStyle`): red, under the cards.
            item {
                val entry = MenuCatalog.signOut
                PPCard(Modifier.padding(top = 14.dp), tag = entry.tag, onClick = { rowClick(entry) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 14.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(entry.icon, contentDescription = null, tint = PPColor.Danger, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(entry.title), color = PPColor.Danger, fontWeight = FontWeight.SemiBold)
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

/**
 * iOS `PPQuickCreateTileLabel` (not on navy): the family tile with a "+" badge over the title, on the well colour. The
 * glyph and family per tile are iOS `PPMidnightAppearance.quickCreateSymbol` / `quickCreateFamily`: Project
 * `folder.fill.badge.plus` in `.sites`, Small work `hammer.fill` in `.trade`, User `person.fill.badge.plus` in
 * `.people`, Task `checklist` in `.plan`.
 */
@Composable
private fun QuickCreateTile(kind: String, modifier: Modifier, onClick: () -> Unit) {
    val (titleRes, icon, family) = when (kind) {
        QuickCreateViewModel.SMALL_WORKS -> Triple(R.string.menu_quick_small_work, Icons.Rounded.Handyman, PPFamily.Trade)
        QuickCreateViewModel.USER -> Triple(R.string.menu_quick_user, Icons.Rounded.PersonAdd, PPFamily.People)
        QuickCreateViewModel.TASK -> Triple(R.string.menu_quick_task, Icons.Rounded.Checklist, PPFamily.Plan)
        else -> Triple(R.string.menu_quick_project, Icons.Rounded.CreateNewFolder, PPFamily.Sites)
    }
    val tag = when (kind) {
        QuickCreateViewModel.SMALL_WORKS -> "more.quick.smallWork"
        QuickCreateViewModel.USER -> "more.quick.user"
        QuickCreateViewModel.TASK -> "more.quick.task"
        else -> "more.quick.project"
    }
    val title = stringResource(titleRes)
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(PPInk.SlateTint)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(top = 12.dp, bottom = 10.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            IconTile(icon, family, size = 36.dp)
            Box(
                Modifier.offset(x = 4.dp, y = 4.dp).size(15.dp).clip(CircleShape).background(PPInk.Card).padding(1.5.dp)
                    .clip(CircleShape).background(PPInk.BrandFill),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(10.dp)) }
        }
        Spacer(Modifier.height(7.dp))
        // iOS `.lineLimit(2)` with its tail "…" (PPMenuComponents.swift:186–190).
        Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** No row details (the sheet shown without a session, as in tests). */
private val NoMenuDetails: Flow<MenuDetails> = flowOf(MenuDetails.Loading)
