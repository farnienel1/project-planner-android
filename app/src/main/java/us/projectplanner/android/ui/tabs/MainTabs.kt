package us.projectplanner.android.ui.tabs

import us.projectplanner.android.ui.components.WholeWordsAutoSize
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.rounded.Apartment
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.GroupTitle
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
import us.projectplanner.android.ui.theme.PPColor
import kotlin.math.ceil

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
) {
    Home(R.string.tab_home, "home", "tab.home", R.drawable.ic_tab_home),
    Projects(R.string.tab_projects, "projects", "tab.projects", R.drawable.ic_tab_projects),
    SmallWorks(R.string.tab_small_works, "smallWorks", "tab.smallWorks", R.drawable.ic_tab_small_works),
    Operatives(R.string.tab_operatives, "operatives", "tab.operatives", vector = { Icons.Rounded.Groups }),
    AnnualLeave(R.string.tab_annual_leave, "annualLeave", "tab.leave", R.drawable.ic_tab_leave),
    Managers(R.string.tab_managers, "managers", "tab.managers", vector = { Icons.Rounded.SupervisorAccount }),
    Wholesalers(R.string.tab_wholesalers, "wholesalers", "tab.wholesalers", vector = { Icons.Rounded.Apartment }),
    SubContractors(R.string.tab_subcontractors, "subContractors", "tab.subcontractors", vector = { Icons.Rounded.Engineering }),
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
            stateHolder.SaveableStateProvider(shown.name) { content(shown) }
        }
    }

    if (moreOpen) {
        MoreSheet(
            menu = menu,
            onMenuRetry = onMenuRetry,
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
    val button: @Composable (MainTab) -> Unit = { tab ->
        key(tab) {
            TabButton(tab, selected == tab, editing, angle, frames, onSelect, onSwap)
        }
    }
    // The room each tab's name needs (BarRoom.kt), row by row as drawn: the bar, then in edit mode the two rows of
    // tabs under More (the second ends with Done).
    val firstEdit = if (editing) more.take(2) else emptyList()
    val restEdit = if (editing) more.drop(2) else emptyList()
    val (barNeeds, firstNeeds, restNeeds) = rememberNeeds(
        listOf(
            bar.map { stringResource(it.label) } + stringResource(R.string.tab_more),
            firstEdit.map { stringResource(it.label) },
            restEdit.map { stringResource(it.label) } + stringResource(R.string.done),
        ),
    )
    Surface(color = PPInk.Card, shadowElevation = 8.dp, modifier = Modifier.testTag("tab.bar")) {
        // iOS's padding and gaps while every tab's equal share fits its name whole at 10 dp; tighter otherwise, and
        // then, if needed, each tab gets the room its name needs (BarRoom.kt; review finding F1 on #189).
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val direction = LocalLayoutDirection.current
            val insets = WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal).asPaddingValues()
            val width = maxWidth - insets.calculateLeftPadding(direction) - insets.calculateRightPadding(direction)
            val rows = listOfNotNull(barNeeds, firstNeeds.takeIf { it.isNotEmpty() }, restNeeds.takeIf { restEdit.isNotEmpty() })
            val spacing = barSpacing(width, rows)
            Column(
                Modifier.navigationBarsPadding()
                    .padding(horizontal = spacing.side)
                    .padding(top = 6.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AnimatedVisibility(editing) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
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
                    // iOS: the first two tabs under More, then the rest with Done.
                    TabRow(spacing, firstNeeds) { firstEdit.forEach { button(it) } }
                    if (restEdit.isNotEmpty()) {
                        TabRow(spacing, restNeeds) {
                            restEdit.forEach { button(it) }
                            EditDoneButton(onDone)
                        }
                    }
                }
                TabRow(spacing, barNeeds) {
                    bar.forEach { button(it) }
                    BarButton(
                        label = stringResource(R.string.tab_more),
                        painter = painterResource(R.drawable.ic_tab_more),
                        selected = selected in more,
                        tag = "tab.more",
                        onClick = { if (!editing) onMore() },
                    )
                }
            }
        }
    }
}

private val NoAngle: () -> Float = { 0f }

/** A bar name's size: 10 sp, shrinking to keep words whole, never drawn under 10 dp (see [BarButton]). */
private val BarNameSize = WholeWordsAutoSize(10.sp, minScale = 0.5f, lines = 2, minDrawn = 10.dp)

/**
 * How wide each tab must be for its name (BarRoom.kt), for each row of [names]: its widest word at the smallest size
 * it is drawn ([BarNameSize], with the bar's own text style and the phone's text size), and at least [MinTabWidth].
 * Measured once per set of names, text style and density, not on every frame (edit mode's jiggle).
 */
@Composable
private fun rememberNeeds(names: List<List<String>>): List<List<Dp>> {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = LocalTextStyle.current.merge(TextStyle(fontWeight = FontWeight.Medium, lineHeight = 12.sp))
    return remember(names, measurer, density, style) {
        val size = BarNameSize.smallest(density)
        names.map { row ->
            row.map { name ->
                // The measured width is rounded up to whole pixels, so the word fits a box this wide whole.
                val widest = name.split(' ').filter { it.isNotEmpty() }.maxOfOrNull { word ->
                    measurer.measure(word, style.copy(fontSize = size), softWrap = false, maxLines = 1).size.width
                } ?: 0
                maxOf(with(density) { widest.toDp() }, MinTabWidth)
            }
        }
    }
}

/**
 * One row of the bar, as a `Row` with [spacing]'s padding and gaps, whose tabs share its width by [shareBarRoom]:
 * equally while that fits each name ([needs], one per tab in order), otherwise by need.
 */
@Composable
private fun TabRow(spacing: BarSpacing, needs: List<Dp>, content: @Composable () -> Unit) {
    Layout(
        content = content,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(PPInk.Page)
            .padding(horizontal = spacing.inset, vertical = 6.dp),
    ) { measurables, constraints ->
        val wants = measurables.indices.map { ceil(needs.getOrElse(it) { MinTabWidth }.toPx()).toInt() }
        val gaps = (measurables.size - 1).coerceAtLeast(0)
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else wants.sum() + spacing.gap.roundToPx() * gaps
        // The gaps are the bar's choice (barSpacing); only if rounding to pixels leaves the names a pixel short are
        // they dropped here too.
        val gap = spacing.gap.roundToPx().takeIf { wants.sum() + it * gaps <= width } ?: 0
        val widths = shareBarRoom(width - gap * gaps, wants)
        val placeables = measurables.mapIndexed { index, measurable ->
            measurable.measure(Constraints(minWidth = widths[index], maxWidth = widths[index], maxHeight = constraints.maxHeight))
        }
        val height = (placeables.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var x = 0
            placeables.forEach {
                it.placeRelative(x, (height - it.height) / 2)
                x += it.width + gap
            }
        }
    }
}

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
) {
    val movable = tab != MainTab.Home
    val swap by rememberUpdatedState(onSwap)
    DisposableEffect(tab) { onDispose { frames.remove(tab.page) } }
    BarButton(
        label = stringResource(tab.label),
        painter = tab.painter(),
        selected = selected,
        tag = tab.tag,
        onClick = { if (!(editing && movable)) onSelect(tab) },
        modifier = Modifier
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

@Composable
private fun BarButton(
    label: String,
    painter: Painter,
    selected: Boolean,
    tag: String,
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
    ) {
        Icon(painter, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        // iOS `tabButton(for:)` (`ContentView.swift:946–950`): a fixed 10 pt that never grows, up to two lines. Here the
        // name grows with the phone's text size where there is room, and shrinks back before a word would be split or
        // cut, but never under 10 dp as drawn, iOS's size (launch checklist 6.7, owner 11 Nov).
        Text(
            label, fontWeight = FontWeight.Medium, color = tint, textAlign = TextAlign.Center, lineHeight = 12.sp,
            autoSize = BarNameSize,
        )
    }
}

/** iOS's Edit / Done button at the end of the second row under More (`tab.edit`). Only shown while editing. */
@Composable
private fun EditDoneButton(onDone: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onDone)
            .padding(vertical = 8.dp)
            .testTag("tab.edit"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(22.dp))
        // As the tabs' names ([BarButton]; iOS a fixed 10 pt): never drawn under 10 dp, so the row's room is enough.
        Text(
            stringResource(R.string.done), fontWeight = FontWeight.Medium, color = PPColor.Brand, textAlign = TextAlign.Center,
            lineHeight = 12.sp, autoSize = BarNameSize,
        )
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
    onMenuRetry: () -> Unit,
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
                        )
                    }
                }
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
                                onClick = { rowClick(entry) },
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
