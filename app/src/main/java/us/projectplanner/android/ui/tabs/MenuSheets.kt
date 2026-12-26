package us.projectplanner.android.ui.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.BuildConfig
import us.projectplanner.android.R
import us.projectplanner.android.data.MenuDetails
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSignOutCard
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.ppNavyBackdrop
import us.projectplanner.android.ui.jobedit.QuickCreateViewModel
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.MenuCatalog
import us.projectplanner.android.ui.nav.MenuEntry
import us.projectplanner.android.ui.nav.MenuState
import us.projectplanner.android.ui.nav.MenuTarget
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem

/** The two menus, with the same rows (iOS `MainMenuCatalog`): Home's Main Menu and the bar's More. */
enum class MenuSheetKind(val tag: String) {
    /** iOS `QuickMenuSheet`, from Home's "Main Menu" link. */
    MainMenu("mainMenu"),

    /** iOS `MainMenuMoreSheet`, from the bar's More. */
    More("more"),
}

/**
 * The Quick create tiles, in iOS's order (Project, Small work, User, Task): [kinds] ([QuickCreateViewModel.kinds]) with
 * User before Task when the rulebook lets this person open Add user (the tile [MenuCatalog.ADD_USER_TILE], the answer the
 * "Add user" row takes too). Nothing while [kinds] is not known.
 */
internal fun quickCreateTiles(kinds: List<String>, menu: MenuState.Ready): List<String> {
    if (kinds.isEmpty() || MenuCatalog.ADD_USER_TILE !in menu.tiles) return kinds
    val task = kinds.indexOf(QuickCreateViewModel.TASK).takeIf { it >= 0 } ?: kinds.size
    return kinds.take(task) + QuickCreateViewModel.USER + kinds.drop(task)
}

/**
 * The Main Menu or the More sheet: the same rows in two frames.
 *
 * - [MenuSheetKind.MainMenu] (iOS `QuickMenuSheet`): the large "Main Menu" title with Done, the navy "Quick create" card,
 *   "Edit main menu bar", the sections, Sign out and the version line.
 * - [MenuSheetKind.More] (iOS `MainMenuMoreSheet`): the centred "More" with a close button at the start, "Edit main menu
 *   bar", the "Quick create" card, the sections and Sign out.
 *
 * "Edit main menu bar" is not shown in operative mode. While the rulebook has no answer the sheet says so and shows no row.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MenuSheet(
    kind: MenuSheetKind,
    menu: MenuState,
    quickCreate: List<String>,
    onMenuRetry: () -> Unit,
    details: MenuDetails,
    onDetailsRetry: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (MainTab) -> Unit,
    onAction: (MenuTarget) -> Unit,
) {
    // iOS `.mainMenuOpenSurface` (`ContentView.swift:176–189`): Home is selected first, then the page opens over it.
    val nav = LocalNavigator.current
    val rowClick: (MenuEntry) -> Unit = { entry ->
        when (val target = entry.target) {
            is MenuTarget.Open -> {
                onDismiss()
                nav.showTab(Navigator.HOME_TAB, Page(target.route))
            }
            is MenuTarget.Tab -> {
                onDismiss()
                MainTab.entries.firstOrNull { it.name == target.name }?.let(onSelect)
            }
            else -> onAction(target)
        }
    }
    val onCreate: (String) -> Unit = { create ->
        onDismiss()
        nav.showTab(
            Navigator.HOME_TAB,
            when (create) {
                // iOS `.openSurface(.addUser)`: the Add user page.
                QuickCreateViewModel.USER -> Page(Routes.ADD_USER)
                // iOS `.openSurface(.tasksDetail)`: the Tasks page.
                QuickCreateViewModel.TASK -> Page(Routes.TASKS)
                else -> Page(Routes.JOB_CREATE, mapOf("kind" to create))
            },
        )
    }
    val ready = menu as? MenuState.Ready
    val tiles = ready?.let { quickCreateTiles(quickCreate, it) }.orEmpty()
    // iOS gives neither sheet a detent, so both open at full height.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PPInk.Page,
    ) {
        LazyColumn(Modifier.navigationBarsPadding().padding(bottom = if (kind == MenuSheetKind.More) 28.dp else 24.dp).testTag("${kind.tag}.sheet")) {
            item { if (kind == MenuSheetKind.More) MoreHeader(onDismiss) else MainMenuHeader(onDismiss) }
            when (menu) {
                MenuState.Loading -> item {
                    Box(Modifier.fillMaxWidth().padding(24.dp).testTag("${kind.tag}.loading"), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
                MenuState.RulesUnavailable -> item {
                    Text(
                        stringResource(R.string.engine_failed),
                        color = PPInk.Ink,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onMenuRetry).padding(24.dp).testTag("${kind.tag}.rulesUnavailable"),
                    )
                }
                is MenuState.Ready -> {
                    if (kind == MenuSheetKind.MainMenu && tiles.isNotEmpty()) item { NavyQuickCreateCard(tiles, onCreate) }
                    if (!menu.operativeMode) item { EditBarCard(rowClick) }
                    // iOS `moreQuickCreateCard`.
                    if (kind == MenuSheetKind.More && tiles.isNotEmpty()) {
                        item { GroupTitle(stringResource(R.string.menu_quick_create)) }
                        item {
                            PPCard {
                                Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    tiles.forEach { create -> QuickCreateTile(create, Modifier.weight(1f)) { onCreate(create) } }
                                }
                            }
                        }
                    }
                    menuRows(menu, details, onDetailsRetry, rowClick)
                }
            }
            // iOS `signOutButton` / `signOutArea` (shown to everyone, `PPSignOutButtonStyle`): 22 under the cards.
            item {
                PPSignOutCard(
                    stringResource(MenuCatalog.signOut.title), MenuCatalog.signOut.tag, onClick = { rowClick(MenuCatalog.signOut) },
                    modifier = Modifier.padding(horizontal = 16.dp).padding(top = 22.dp),
                )
            }
            // iOS `PPVersionFooter` (Main Menu only): caption, 16 above. In `Ink2`, as Settings' (tertiary is under 4.5:1).
            if (kind == MenuSheetKind.MainMenu) item {
                Text(
                    stringResource(R.string.settings_footer, BuildConfig.VERSION_NAME),
                    fontSize = 12.sp,
                    color = PPInk.Ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp).testTag("mainMenu.version"),
                )
            }
        }
    }
}

/** The catalogue's sections as grouped cards, with the rulebook's words, and its details on the right. */
private fun LazyListScope.menuRows(menu: MenuState.Ready, details: MenuDetails, onDetailsRetry: () -> Unit, rowClick: (MenuEntry) -> Unit) {
    // The rows' details had no rulebook answer: one line says so and asks again; the rows still open.
    if (details == MenuDetails.RulesUnavailable) item {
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
    MenuCatalog.sectionsFor(menu).forEach { section ->
        item { GroupTitle(stringResource(section.title)) }
        item {
            PPCard {
                section.entries.forEachIndexed { index, entry ->
                    if (index > 0) RowDivider()
                    // iOS `moreRow` / `catalogRowView`: the title and, on the right, the rulebook's detail
                    // (`subtitle ?? badge`); no subtitle under the title (only "Edit main menu bar" has one).
                    MenuRow(
                        title = if (MenuCatalog.ADD_USER_TILE in entry.tiles && MenuCatalog.addsOperativesOnly(menu.tiles)) stringResource(R.string.add_user_add_operative)
                        else menu.rowWords[entry.menuId] ?: stringResource(entry.title),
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
}

/** iOS `editMenuBarRow` / `editBarProminentRow`: "Edit main menu bar" on its own card, 14 above. */
@Composable
private fun EditBarCard(rowClick: (MenuEntry) -> Unit) {
    val entry = MenuCatalog.editBar
    PPCard(Modifier.padding(top = 9.dp)) {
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

/** iOS `PPInlineSheetHeader("More")`: the title centred, a close button (`xmark.circle.fill`, `ppGlassCircle`) at the start. */
@Composable
private fun MoreHeader(onDismiss: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            stringResource(R.string.menu_title),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.Ink,
            // Clear of the button on both sides, so the title stays in the middle.
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 52.dp).semantics { heading() }.testTag("more.title"),
        )
        val close = stringResource(R.string.close)
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.align(Alignment.CenterStart).size(48.dp).semantics { contentDescription = close }.testTag("mainMenu.close"),
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(PPInk.SlateTint), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** iOS `PPLargeSheetHeader("Main Menu")`: the large rounded title with "Done" (`ppProminentCapsule`) at the end. */
@Composable
private fun MainMenuHeader(onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 10.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.home_main_menu),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            fontFamily = PPFont.Rounded,
            color = PPInk.Ink,
            modifier = Modifier.weight(1f).semantics { heading() }.testTag("mainMenu.title"),
        )
        Button(
            onClick = onDismiss,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
            modifier = Modifier.heightIn(min = 48.dp).testTag("mainMenu.done"),
        ) { Text(stringResource(R.string.done), fontSize = 17.sp) }
    }
}

/**
 * iOS `PPQuickCreateCard` (Main Menu): the navy card (radius 24) with "Quick create" over "Start something new", a sparkle
 * that is a picture and not a button, and the tiles on navy.
 */
@Composable
private fun NavyQuickCreateCard(tiles: List<String>, onCreate: (String) -> Unit) {
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).ppNavyBackdrop().padding(14.dp).testTag("mainMenu.quickCreate"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.menu_quick_create), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPColor.OnGlowSecondary)
                Text(stringResource(R.string.main_menu_quick_create_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White)
            }
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.forEach { create -> QuickCreateTile(create, Modifier.weight(1f), onNavy = true) { onCreate(create) } }
        }
    }
}

/**
 * iOS `PPQuickCreateTileLabel`: the tile with a "+" badge over the title, on the well colour with the family's gradient,
 * or ([onNavy]) in white on the navy card. The glyph and family per tile are iOS
 * `PPMidnightAppearance.quickCreateSymbol` / `quickCreateFamily`: Project `folder.fill.badge.plus` in `.sites`, Small work
 * `hammer.fill` in `.trade`, User `person.fill.badge.plus` in `.people`, Task `checklist` in `.plan`.
 */
@Composable
private fun QuickCreateTile(kind: String, modifier: Modifier, onNavy: Boolean = false, onClick: () -> Unit) {
    val (titleRes, icon, family) = when (kind) {
        QuickCreateViewModel.SMALL_WORKS -> Triple(R.string.menu_quick_small_work, Icons.Rounded.Handyman, PPFamily.Trade)
        QuickCreateViewModel.USER -> Triple(R.string.menu_quick_user, Icons.Rounded.PersonAdd, PPFamily.People)
        QuickCreateViewModel.TASK -> Triple(R.string.menu_quick_task, Icons.Rounded.Checklist, PPFamily.Plan)
        else -> Triple(R.string.menu_quick_project, Icons.Rounded.CreateNewFolder, PPFamily.Sites)
    }
    val tag = when (kind) {
        QuickCreateViewModel.SMALL_WORKS -> "smallWork"
        QuickCreateViewModel.USER -> "user"
        QuickCreateViewModel.TASK -> "task"
        else -> "project"
    }
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (onNavy) Color.White.copy(alpha = 0.09f) else PPInk.SlateTint)
            .then(if (onNavy) Modifier.border(0.5.dp, Color.White.copy(alpha = 0.14f), shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(top = 12.dp, bottom = 10.dp)
            .testTag(if (onNavy) "mainMenu.quick.$tag" else "more.quick.$tag"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            if (onNavy) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            } else {
                IconTile(icon, family, size = 36.dp)
            }
            // iOS `PPPlusBadge`: a 16 circle in the card colour with a 0.5 separator edge and a plus in the text colour.
            Box(
                Modifier.offset(x = 4.dp, y = 4.dp).size(16.dp).clip(CircleShape).background(PPInk.Card).border(0.5.dp, PPSystem.Separator, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Add, contentDescription = null, tint = PPInk.Ink, modifier = Modifier.size(12.dp)) }
        }
        Spacer(Modifier.height(7.dp))
        // iOS `.lineLimit(2)` with its tail "…" (PPMenuComponents.swift:186–190).
        Text(
            stringResource(titleRes),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (onNavy) Color.White else PPInk.Ink,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
