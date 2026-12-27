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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.rounded.Apartment
import us.projectplanner.android.ui.jobedit.QuickCreateViewModel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.SupervisorAccount
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import us.projectplanner.android.R
import us.projectplanner.android.data.MenuDetails
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.gates.SignOutQuestion
import us.projectplanner.android.ui.nav.MenuState
import us.projectplanner.android.ui.nav.MenuTarget
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.orgsettings.OrgSection
import us.projectplanner.android.ui.theme.PPColor

/**
 * The main tabs, in the iPhone's order (iOS `ContentView.swift` `defaultPrimaryTabItems` / `defaultSecondaryTabItems`,
 * :1121–1160). A tab's name is the rulebook's `NAVIGATION_PAGE_LABELS` word for its page ([MenuState.Ready.pageWords],
 * P155); [label] is iOS's own fallback, for Home before the rules answer. Test tags are the iOS accessibility
 * identifiers (`TabAccessibility`). [page] is the tab's `NAVIGATION_PAGE_KEYS` key: a tab other than Home shows only
 * when the rulebook's `navigationPages` gives that page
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
    /** iOS `multilineTitle` (`ContentView.swift:1123–1158`): the bar name's line limit, `lineLimit(multilineTitle ? 2 : 1)` (:951). */
    val barLines: Int = 1,
) {
    Home(R.string.tab_home, "home", "tab.home", R.drawable.ic_tab_home),
    Projects(R.string.tab_projects, "projects", "tab.projects", R.drawable.ic_tab_projects),
    SmallWorks(R.string.tab_small_works, "smallWorks", "tab.smallWorks", R.drawable.ic_tab_small_works, barLines = 2),
    Operatives(R.string.tab_operatives, "operatives", "tab.operatives", vector = { Icons.Rounded.Groups }, barLines = 2),
    AnnualLeave(R.string.tab_annual_leave, "annualLeave", "tab.leave", R.drawable.ic_tab_leave, barLines = 2),
    Managers(R.string.tab_managers, "managers", "tab.managers", vector = { Icons.Rounded.SupervisorAccount }),
    Wholesalers(R.string.tab_wholesalers, "wholesalers", "tab.wholesalers", vector = { Icons.Rounded.Apartment }),
    SubContractors(R.string.tab_subcontractors, "subContractors", "tab.subcontractors", vector = { Icons.Rounded.Engineering }, barLines = 2),
    Settings(R.string.settings, "settings", "tab.settings", R.drawable.ic_tab_settings),
    Help(R.string.tab_help, "help", "tab.help", vector = { Icons.AutoMirrored.Rounded.Help }, barLines = 2);

    /**
     * The iPhone pushes [page] inside this tab's own `NavigationStack`, so the bar stays under it: Settings' pages
     * (`SettingsView.swift:134–482`, `OrganisationSettingsHubView.swift:115–266`; Company details is a sheet), a person's
     * leave (`OperativeAnnualLeaveViews.swift:196`), a sub contractor (`SubcontractorsView.swift:45`) and a wholesaler
     * (`WholesalersRevampViews.swift:78`). Every other page is a sheet, a full-screen cover or a job page there
     * (`HideBottomMenuKey`) and covers the bar.
     */
    fun pushes(page: Page): Boolean = when (this) {
        Settings -> page.route in SETTINGS_PUSHES && !(page.route == Routes.ORGANISATION_SETTINGS_PAGE && page.arg("section") == OrgSection.Company.id)
        AnnualLeave -> page.route == Routes.PERSON_LEAVE
        SubContractors -> page.route == Routes.SUBCONTRACTOR
        Wholesalers -> page.route == Routes.WHOLESALER
        else -> false
    }

    @Composable
    fun painter(): Painter = vector?.let { rememberVectorPainter(it()) } ?: painterResource(drawable)

    companion object {
        fun ofPage(page: String): MainTab? = entries.firstOrNull { it.page == page }

        private val SETTINGS_PUSHES = setOf(
            Routes.DATA_HEALTH, Routes.SWITCH_ORGANISATION, Routes.MY_PROFILE, Routes.APPEARANCE, Routes.SIGN_IN_PASSWORD,
            Routes.MY_NOTIFICATIONS, Routes.DELETE_MY_ACCOUNT, Routes.HELP, Routes.PRIVACY_TERMS, Routes.ORGANISATION_SETTINGS,
            Routes.ORGANISATION_SETTINGS_PAGE, Routes.INSURANCE_ACCREDITATIONS, Routes.MANAGE_USERS,
        )
    }
}

/**
 * Opens the Main Menu ([MenuSheetKind.MainMenu]) from a tab's own content: Home's "Main Menu" link above Quick actions
 * (iOS `HomeView.quickActionsHeaderRow`, `home.mainMenu` → `QuickMenuSheet`). Null outside [MainTabs].
 */
val LocalOpenMainMenu = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * The tab bar, its "Edit main menu bar" mode, the More sheet and Home's Main Menu ([MenuSheet]). [content] draws the
 * selected tab, or [insidePage] a page pushed inside it ([MainTab.pushes]). Back on any tab but Home returns to Home, then
 * leaves the app, as Android expects.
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
@OptIn(ExperimentalLayoutApi::class)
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
    /** The "Quick create" tiles besides User ([QuickCreateViewModel.kinds]), in order; empty shows no card. */
    quickCreate: List<String> = emptyList(),
    /** The menu rows' details (`mainMenuRowDetails`), collected while a menu sheet is open; what is known is there in its first frame. */
    details: StateFlow<MenuDetails> = NoMenuDetails,
    /** Asks the details again after their "Couldn't load the rules — try again". */
    onDetailsRetry: () -> Unit = {},
    /** The page open inside the selected tab, drawn above the bar in place of [content]. */
    insidePage: (@Composable () -> Unit)? = null,
    /** A menu row chose a tab (iOS posts `selectTab`); a tap on the bar is [onSelect]. */
    onMenuSelect: (MainTab) -> Unit = onSelect,
    content: @Composable (MainTab) -> Unit,
) {
    var openSheet by rememberSaveable { mutableStateOf<MenuSheetKind?>(null) }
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
    BackHandler(enabled = shown != MainTab.Home && !editing && insidePage == null) { onSelect(MainTab.Home) }
    BackHandler(enabled = editing) { editing = false }

    // The keyboard covers the bar, as on iOS; a page inside the tab then has the whole height above the keyboard.
    val barShown = insidePage == null || !WindowInsets.isImeVisible
    Scaffold(
        bottomBar = {
            if (barShown) TabBar(
                selected = shown,
                layout = layout,
                words = ready?.pageWords.orEmpty(),
                moreOpen = openSheet == MenuSheetKind.More,
                editing = editing,
                onDone = { editing = false },
                onSelect = onSelect,
                onMore = { openSheet = MenuSheetKind.More },
                onSwap = onSwap,
            )
        },
    ) { padding ->
        // The space under the tab (the bar, or the system navigation bar while the keyboard hides ours) is taken once: the
        // tab's own screens must not pad for it again, and the keyboard needs only what it covers above it (see `PageHost`).
        val under = padding.calculateBottomPadding()
        Box(Modifier.fillMaxSize().padding(bottom = under).consumeWindowInsets(PaddingValues(bottom = under)).imePadding()) {
            // Each tab keeps its scroll and saved state while another tab is shown.
            // Home's "Main Menu" link opens the Main Menu sheet (iOS `home.mainMenu` → `showingQuickMenu`).
            // Remembered: a static local re-composes every reader when its value changes. `editing` and `openSheet` are
            // state, so the one lambda reads them live.
            val openMenu: () -> Unit = remember { { if (!editing) openSheet = MenuSheetKind.MainMenu } }
            CompositionLocalProvider(LocalOpenMainMenu provides openMenu) {
                if (insidePage != null) insidePage() else stateHolder.SaveableStateProvider(shown.name) { content(shown) }
            }
        }
    }

    openSheet?.let { kind ->
        val shownDetails by details.collectAsStateWithLifecycle()
        MenuSheet(
            kind = kind,
            menu = menu,
            quickCreate = quickCreate,
            onMenuRetry = onMenuRetry,
            details = shownDetails,
            onDetailsRetry = onDetailsRetry,
            onDismiss = { openSheet = null },
            onSelect = onMenuSelect,
            onAction = { target ->
                openSheet = null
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
                        is ResetPasswordOutcome.Unconfirmed -> resetOutcome.message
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
    words: Map<String, String>,
    moreOpen: Boolean,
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
    val swap by rememberUpdatedState(onSwap)
    // The tabs that can be moved, the bar's and then those under More: a move without dragging swaps a tab with its neighbour here.
    val movable = (bar + more).filter { it != MainTab.Home }
    // iOS `tabRow`: every tab, More and Done an equal share (`frame(maxWidth: .infinity)`).
    val button: @Composable (MainTab, Modifier) -> Unit = { tab, modifier ->
        key(tab) {
            val place = movable.indexOf(tab)
            // TalkBack's way to do it, as Home's quick actions have (known issue #1723), with the same words. iOS's bar has none.
            val moves = if (!editing || place < 0) emptyList() else listOfNotNull(
                movable.getOrNull(place - 1)?.let { before ->
                    CustomAccessibilityAction(stringResource(R.string.home_quick_move_earlier)) { swap(tab.page, before.page); true }
                },
                movable.getOrNull(place + 1)?.let { after ->
                    CustomAccessibilityAction(stringResource(R.string.home_quick_move_later)) { swap(tab.page, after.page); true }
                },
            )
            TabButton(tab, words[tab.page] ?: stringResource(tab.label), selected == tab, editing, moves, angle, frames, onSelect, modifier)
        }
    }
    // Where the bar is on screen, to turn a drag's place in the bar into the tabs' [frames].
    var origin by remember { mutableStateOf(Offset.Zero) }
    // iOS: in edit mode the first two tabs under More, then the rest with Done (`ContentView.swift:759–787`).
    val firstEdit = if (editing) more.take(2) else emptyList()
    val restEdit = if (editing) more.drop(2) else emptyList()
    Surface(color = PPInk.Card, shadowElevation = 8.dp, modifier = Modifier.testTag("tab.bar")) {
        // iOS `bottomBar` (:762–794): rows 8 apart, the bar's padding 12 at the sides, 6 above and 8 below.
        Column(
            Modifier.fillMaxWidth()
                .onGloballyPositioned { origin = it.positionInRoot() }
                .tabDrag(editing, frames, { origin }) { from, to -> swap(from, to) }
                .navigationBarsPadding()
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
                    // iOS: More is the brand colour, with no fill behind it, only while its sheet is open (:911–923).
                    selected = moreOpen,
                    filled = false,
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

/**
 * iOS `tabButton(for:)`'s drag (`ContentView.swift:969–982`) and `swapMovableTabs`: while [editing], a drag that starts on
 * a movable tab swaps it with each tab it is carried over. It is read on the whole bar, not on the tab: a swap can move
 * the tab to another row, and one drag goes on across the rows, as on iOS. [origin] is the bar's place on screen, as
 * [frames] are.
 */
private fun Modifier.tabDrag(editing: Boolean, frames: Map<String, Rect>, origin: () -> Offset, onSwap: (String, String) -> Unit): Modifier =
    pointerInput(editing) {
        if (!editing) return@pointerInput
        fun under(point: Offset): String? = frames.entries.firstOrNull { it.value.contains(origin() + point) }?.key
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val page = under(down.position)?.takeIf { it != TabBarOrder.HOME } ?: return@awaitEachGesture
            // The tab last swapped with, until the finger leaves its place: the places move only once the bar is laid out again.
            var last: String? = null
            fun moveTo(point: Offset) {
                val over = under(point)?.takeIf { it != page }
                if (over != null && over != last) onSwap(page, over)
                last = over
            }
            val start = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
            moveTo(start.position)
            drag(start.id) { change ->
                change.consume()
                moveTo(change.position)
            }
        }
    }

/** iOS `tabButton(for:)`: Home never moves; in edit mode the others jiggle and ignore taps ([tabDrag] moves them, or TalkBack's [moves]). */
@Composable
private fun TabButton(
    tab: MainTab,
    name: String,
    selected: Boolean,
    editing: Boolean,
    moves: List<CustomAccessibilityAction>,
    angle: () -> Float,
    frames: MutableMap<String, Rect>,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val movable = tab != MainTab.Home
    DisposableEffect(tab) { onDispose { frames.remove(tab.page) } }
    BarButton(
        label = name,
        painter = tab.painter(),
        selected = selected,
        tag = tab.tag,
        lines = tab.barLines,
        onClick = { if (!(editing && movable)) onSelect(tab) },
        modifier = modifier
            .onGloballyPositioned { frames[tab.page] = it.boundsInRoot() }
            .then(if (moves.isEmpty()) Modifier else Modifier.semantics { customActions = moves })
            .graphicsLayer { rotationZ = if (editing && movable) angle() else 0f },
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
    /** iOS fills a selected tab with the brand at 18 % (:957–961); More has no fill. */
    filled: Boolean = true,
) {
    val tint = if (selected) PPColor.Brand else PPInk.Ink.copy(alpha = 0.85f)
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected && filled) PPColor.Brand.copy(alpha = 0.18f) else Color.Transparent)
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

/** No row details (the sheet shown without a session, as in tests). */
private val NoMenuDetails: StateFlow<MenuDetails> = MutableStateFlow(MenuDetails.Loading)
