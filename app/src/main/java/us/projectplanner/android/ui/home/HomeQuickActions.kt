package us.projectplanner.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Assignment
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.SupervisorAccount
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.HomeTaskLimitBanner
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.ppDynamic

// Home's Quick actions (iOS `HomeView.quickActionsHeaderRow`, `quickActionsIconGrid`, `quickActionCustomizeTile`,
// `HomeQuickActionAddSheet`, `PPQuickActionTile`) and the admins' task-limit banner (`taskLimitWarningBanner`). Drawing
// only: which tiles show, their order, their words, what "+" offers and what may be removed are the rulebook's
// ([HomeQuickActionsState]); icons, colours and where a tile opens stay in each app (RULEBOOK §38).

/** iOS `PPMetrics.quickActionColumns`, `quickActionIcon`, `quickActionRowSpacing`, `quickActionColumnSpacing`. */
private const val COLUMNS = 4
private val TILE_ICON = 58.dp
private val ROW_SPACING = 18.dp
private val COLUMN_SPACING = 6.dp

/** iOS `PPQuickActionTile`'s label size, 12.5 pt (`@ScaledMetric(relativeTo: .caption)`). */
private val TILE_NAME_SIZE = 12.5.sp

/**
 * Where a tile opens on Android (iOS `HomeView.performQuickAction`): a main tab as iOS `selectTab`, else the page iOS
 * presents. Null for a tile this version does not know.
 */
internal fun quickActionTarget(id: String): HomeCardTarget? = when (id) {
    "op-projects", "staff-projects" -> HomeCardTarget.Tab(MainTab.Projects.name)
    "op-small", "staff-small" -> HomeCardTarget.Tab(MainTab.SmallWorks.name)
    "op-leave", "staff-leave" -> HomeCardTarget.Tab(MainTab.AnnualLeave.name)
    "op-audit", "staff-audit" -> HomeCardTarget.Open(Routes.SITE_AUDIT)
    "op-schedule", "staff-schedule" -> HomeCardTarget.Open(Routes.MY_SCHEDULE)
    "op-settings", "staff-settings" -> HomeCardTarget.Tab(MainTab.Settings.name)
    "staff-weekly" -> HomeCardTarget.Open(Routes.WEEKLY_REPORT)
    "staff-daily" -> HomeCardTarget.Open(Routes.DAILY_OVERVIEW)
    "staff-tasks" -> HomeCardTarget.Open(Routes.TASKS)
    "staff-managers" -> HomeCardTarget.Tab(MainTab.Managers.name)
    "staff-operatives" -> HomeCardTarget.Tab(MainTab.Operatives.name)
    "staff-subs" -> HomeCardTarget.Tab(MainTab.SubContractors.name)
    "staff-clients" -> HomeCardTarget.Open(Routes.CLIENTS)
    "staff-job-types" -> HomeCardTarget.Open(Routes.JOB_TYPES)
    "staff-map" -> HomeCardTarget.Open(Routes.SITE_MAP)
    "staff-create-project" -> HomeCardTarget.Open(Routes.JOB_CREATE, mapOf("kind" to "projects"))
    "staff-create-small" -> HomeCardTarget.Open(Routes.JOB_CREATE, mapOf("kind" to "smallWorks"))
    "staff-qualifications" -> HomeCardTarget.Open(Routes.QUALIFICATIONS)
    "staff-my-qualifications" -> HomeCardTarget.Open(Routes.MY_QUALIFICATIONS)
    "staff-wholesalers" -> HomeCardTarget.Open(Routes.WHOLESALERS)
    "staff-material-catalogue" -> HomeCardTarget.Open(Routes.MATERIAL_CATALOGUE)
    "staff-add-user" -> HomeCardTarget.Open(Routes.ADD_USER)
    "staff-manage-users" -> HomeCardTarget.Open(Routes.MANAGE_USERS)
    "staff-help" -> HomeCardTarget.Tab(MainTab.Help.name)
    "staff-invoicing" -> HomeCardTarget.Open(Routes.TIMESHEETS)
    else -> null
}

/** iOS `PPMidnightAppearance.quickActionSymbol`, as the nearest Material symbol (the menu's where it has the page). */
private fun quickActionIcon(id: String): ImageVector = when (id) {
    "staff-weekly" -> Icons.Rounded.Summarize
    "staff-daily" -> Icons.Rounded.Today
    "staff-tasks" -> Icons.Rounded.Checklist
    "op-schedule", "staff-schedule" -> Icons.Rounded.CalendarMonth
    "staff-invoicing" -> Icons.Rounded.Assignment
    "op-leave", "staff-leave" -> Icons.Rounded.WbSunny
    "op-projects", "staff-projects" -> Icons.Rounded.Folder
    "staff-clients" -> Icons.Rounded.Work
    "op-audit", "staff-audit" -> Icons.Rounded.DocumentScanner
    "staff-map" -> Icons.Rounded.Map
    "staff-help" -> Icons.AutoMirrored.Rounded.Help
    "op-small", "staff-small", "staff-create-small" -> Icons.Rounded.Construction
    "staff-qualifications", "staff-my-qualifications" -> Icons.Rounded.School
    "staff-wholesalers" -> Icons.Rounded.Apartment
    "staff-material-catalogue" -> Icons.Rounded.Inventory2
    "staff-operatives" -> Icons.Rounded.Groups
    "staff-managers" -> Icons.Rounded.SupervisorAccount
    "staff-subs" -> Icons.Rounded.Engineering
    "staff-add-user" -> Icons.Rounded.PersonAdd
    "staff-manage-users" -> Icons.Rounded.People
    "op-settings", "staff-settings" -> Icons.Rounded.Settings
    "staff-create-project" -> Icons.Rounded.AddBox
    else -> Icons.Rounded.GridView
}

/** iOS `PPMidnightAppearance.quickActionFamily`. */
private fun quickActionFamily(id: String): PPFamily = when (id) {
    "staff-weekly", "staff-daily", "staff-tasks", "op-schedule", "staff-schedule", "staff-invoicing", "op-leave", "staff-leave" -> PPFamily.Plan
    "op-projects", "staff-projects", "staff-clients", "op-audit", "staff-audit", "staff-map", "staff-help" -> PPFamily.Sites
    "op-small", "staff-small", "staff-qualifications", "staff-my-qualifications", "staff-job-types", "staff-wholesalers",
    "staff-material-catalogue" -> PPFamily.Trade
    "staff-operatives", "staff-managers", "staff-subs", "staff-add-user", "staff-manage-users" -> PPFamily.People
    else -> PPFamily.System
}

/** What TalkBack reads for a tile: the rulebook's words on one line ("Qualifi-\ncations" → "Qualifications"). */
internal fun spokenTitle(title: String): String = title.replace("-\n", "").replace("\n", " ")

/**
 * iOS `quickActionsHeaderRow` (`PPSectionHeader("Quick actions")`): the title, then "+" while customising and something
 * can be added, "Main Menu" (opens the Main Menu) and "Customise" / "Done". iOS sets no line limit on those two
 * labels (HomeView.swift `quickActionsHeaderRow`), so neither has one here: at the largest text they keep their words.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeQuickActionsHeader(
    customising: Boolean,
    canAdd: Boolean,
    onAdd: () -> Unit,
    onMainMenu: (() -> Unit)?,
    onCustomise: () -> Unit,
) {
    // The title on the left and the buttons on the right, as iOS. At the largest text on a small phone the buttons go
    // under the title, and then one under another, rather than squeezing a label until it breaks mid-word.
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 2.dp).padding(top = 24.dp, bottom = 12.dp).testTag("home.quickActions.header"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.home_quick_actions),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            fontFamily = PPFont.Rounded,
            color = PPInk.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 14.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (customising && canAdd) {
                val label = stringResource(R.string.home_quick_add_a11y)
                Icon(
                    Icons.Rounded.AddCircle,
                    contentDescription = label,
                    tint = PPColor.Brand,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onAdd).minimumInteractiveComponentSize().size(24.dp).testTag("home.addQuickAction"),
                )
            }
            if (onMainMenu != null) {
                Row(
                    Modifier.clickable(role = Role.Button, onClick = onMainMenu).minimumInteractiveComponentSize().padding(vertical = 4.dp).testTag("home.mainMenu"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.OpenInFull, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(R.string.home_main_menu),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PPColor.Brand,
                    )
                }
            }
            Text(
                stringResource(if (customising) R.string.home_customise_done else R.string.home_customise),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                // iOS `.foregroundStyle(.secondary)`: Ink2 (small text, 4.5:1).
                color = PPInk.Ink2,
                modifier = Modifier.clickable(role = Role.Button, onClick = onCustomise).minimumInteractiveComponentSize().padding(vertical = 4.dp).testTag("home.done2"),
            )
        }
    }
}

/**
 * iOS `quickActionsIconGrid`: four equal columns, top-aligned, 6 apart, rows 18 apart, 18 below. A tap opens the tile's
 * page ([onOpen]). While customising (iOS `quickActionCustomizeTile`) a tap does nothing, a tile the rulebook lets go
 * has the remove badge, and a long press drags it onto another tile to move it there ([onMove]); TalkBack offers "Move
 * earlier" / "Move later" for the same move.
 */
@Composable
internal fun HomeQuickActionsGrid(
    state: HomeQuickActionsState,
    customising: Boolean,
    onOpen: (String) -> Unit,
    onRemove: (String) -> Unit,
    onMove: (String, String) -> Unit,
    onRetry: () -> Unit,
) {
    when (state) {
        // Until the rulebook answers (moments, as the grid no longer waits for the organisation document): a
        // "Loading…" row, never a blank space under the heading.
        HomeQuickActionsState.Loading -> LoadingRow("home.quickActions")
        HomeQuickActionsState.RulesUnavailable -> Row(
            Modifier.fillMaxWidth().testTag("home.quickActions.rulesUnavailable"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.engine_failed), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry, modifier = Modifier.testTag("home.quickActions.retry")) { Text(stringResource(R.string.try_again)) }
        }
        is HomeQuickActionsState.Ready -> {
            val bounds = remember { mutableStateMapOf<String, Rect>() }
            var dragging by remember { mutableStateOf<String?>(null) }
            var dragOffset by remember { mutableStateOf(Offset.Zero) }
            val move by rememberUpdatedState(onMove)
            val ids = state.tiles.map { it.id }
            Column(
                Modifier.fillMaxWidth().padding(bottom = 18.dp).testTag("home.quickActions"),
                verticalArrangement = Arrangement.spacedBy(ROW_SPACING),
            ) {
                state.tiles.chunked(COLUMNS).forEach { row ->
                    Row(Modifier.fillMaxWidth().zIndex(if (row.any { it.id == dragging }) 1f else 0f), horizontalArrangement = Arrangement.spacedBy(COLUMN_SPACING)) {
                        row.forEach { tile ->
                            val index = ids.indexOf(tile.id)
                            val earlier = ids.getOrNull(index - 1)
                            val later = ids.getOrNull(index + 1)
                            val earlierLabel = stringResource(R.string.home_quick_move_earlier)
                            val laterLabel = stringResource(R.string.home_quick_move_later)
                            val tileModifier = if (!customising) {
                                Modifier.clickable(role = Role.Button, onClick = { onOpen(tile.id) })
                            } else {
                                Modifier
                                    .onGloballyPositioned { bounds[tile.id] = it.boundsInRoot() }
                                    .graphicsLayer {
                                        if (dragging == tile.id) {
                                            translationX = dragOffset.x
                                            translationY = dragOffset.y
                                            alpha = 0.9f
                                        }
                                    }
                                    .pointerInput(tile.id, ids) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                dragging = tile.id
                                                dragOffset = Offset.Zero
                                            },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                dragOffset += amount
                                            },
                                            onDragEnd = {
                                                val from = dragging
                                                val centre = from?.let { bounds[it]?.center?.plus(dragOffset) }
                                                val to = centre?.let { point ->
                                                    bounds.entries.firstOrNull { (id, box) -> id != from && id in ids && box.contains(point) }?.key
                                                }
                                                dragging = null
                                                dragOffset = Offset.Zero
                                                if (from != null && to != null) move(from, to)
                                            },
                                            onDragCancel = {
                                                dragging = null
                                                dragOffset = Offset.Zero
                                            },
                                        )
                                    }
                            }
                            val actions = if (!customising) emptyList() else listOfNotNull(
                                earlier?.let { target -> CustomAccessibilityAction(earlierLabel) { move(tile.id, target); true } },
                                later?.let { target ->
                                    // iOS's move puts the tile before its target, so "later" drops it on the tile after next.
                                    val after = ids.getOrNull(index + 2)
                                    CustomAccessibilityAction(laterLabel) {
                                        if (after != null) move(tile.id, after) else move(target, tile.id)
                                        true
                                    }
                                },
                            )
                            QuickActionTile(
                                tile = tile,
                                removable = customising && tile.id in state.removable,
                                onRemove = { onRemove(tile.id) },
                                actions = actions,
                                modifier = Modifier.weight(1f).then(tileModifier).testTag("home.row.${tile.id}"),
                            )
                        }
                        repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/**
 * iOS `PPQuickActionTile`: the 58-point family tile, then the rulebook's words in 12.5 semibold, two lines always
 * reserved, shrinking to 85 %, at most 82 wide; with the remove badge (iOS `PPRemoveBadgeLabel`) on its top-left corner.
 */
@Composable
private fun QuickActionTile(
    tile: HomeQuickTile,
    removable: Boolean,
    onRemove: () -> Unit,
    actions: List<CustomAccessibilityAction>,
    modifier: Modifier,
) {
    val spoken = spokenTitle(tile.title)
    // One TalkBack node per tile, on the same node as its tap: the words on one line and, while customising, the moves.
    // The remove badge is its own button.
    Box(
        modifier.semantics(mergeDescendants = true) {
            contentDescription = spoken
            if (actions.isNotEmpty()) customActions = actions
        },
    ) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconTile(quickActionIcon(tile.id), quickActionFamily(tile.id), size = TILE_ICON)
            Text(
                tile.title,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = TILE_NAME_SIZE),
                fontWeight = FontWeight.SemiBold,
                color = PPInk.Ink,
                textAlign = TextAlign.Center,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
                autoSize = IosLineLimitShrink(TILE_NAME_SIZE, minScale = 0.85f),
                modifier = Modifier.padding(top = 7.dp).widthIn(max = 82.dp).testTag("home.row.${tile.id}.title"),
            )
        }
        if (removable) {
            val label = stringResource(R.string.home_quick_remove_a11y, spoken)
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    // The 22-point badge drawn as iOS, centred in a 48 dp touch area.
                    .offset(x = (-17).dp, y = (-17).dp)
                    .clickable(role = Role.Button, onClick = onRemove)
                    .minimumInteractiveComponentSize()
                    .semantics { contentDescription = label }
                    .testTag("home.removeFromQuickActions.${tile.id}"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(PPFamily.System.bottom).border(2.dp, PPInk.Page, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

/** iOS `HomeQuickActionAddSheet` over Home: "Add quick action" with Cancel, the tiles that can be added. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeQuickActionAddSheetHost(addable: List<HomeQuickTile>, onPick: (String) -> Unit, onCancel: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = sheet, containerColor = PPInk.Page, dragHandle = null, modifier = Modifier.testTag("homeQuickActionAdd")) {
        HomeQuickActionAddContent(addable, onPick, onCancel)
    }
}

/**
 * The "+" sheet's content (iOS `HomeQuickActionAddSheet`): Cancel, the large title, then a list of the tiles (the
 * rulebook's words on one line beside the tile's plain symbol in its own colour), each adding it at the end; with none
 * left, iOS's "No more actions".
 */
@Composable
internal fun HomeQuickActionAddContent(addable: List<HomeQuickTile>, onPick: (String) -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        TextButton(onClick = onCancel, modifier = Modifier.padding(horizontal = 4.dp).testTag("homeQuickActionAdd.cancel")) {
            Text(stringResource(R.string.cancel), style = SettingsText.Body)
        }
        Text(
            stringResource(R.string.home_quick_add_title),
            style = SettingsText.LargeTitle.copy(fontFamily = null),
            color = PPInk.Ink,
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp).testTag("homeQuickActionAdd.title"),
        )
        if (addable.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp).testTag("homeQuickActionAdd.empty"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.CheckCircleOutline, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(48.dp))
                Text(stringResource(R.string.home_quick_add_empty_title), style = SettingsText.Title2, color = PPInk.Ink, textAlign = TextAlign.Center)
                Text(stringResource(R.string.home_quick_add_empty_body), style = SettingsText.Subheadline, color = PPInk.Ink2, textAlign = TextAlign.Center)
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(PPInk.Card)) {
                addable.forEachIndexed { index, tile ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClick = { onPick(tile.id) })
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("homeQuickActionAdd.${tile.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(quickActionIcon(tile.id), contentDescription = null, tint = quickActionTint(tile.id), modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(16.dp))
                        Text(spokenTitle(tile.title), style = SettingsText.Body, color = PPInk.Ink)
                    }
                    if (index < addable.lastIndex) Box(Modifier.fillMaxWidth().padding(start = 56.dp).height(0.5.dp).background(PPSystem.Separator))
                }
            }
        }
    }
}

/**
 * iOS `HomeQuickActionRegistry`'s fixed colour of a tile's symbol in the "+" list. They are dark colours, drawn lighter
 * in dark mode so each symbol still stands out from its row.
 */
@Composable
private fun quickActionTint(id: String): Color {
    val light = when (id) {
        "staff-daily", "staff-managers", "staff-add-user" -> Color(0xFF534AB7)
        "op-projects", "staff-projects", "staff-operatives", "staff-map", "staff-create-project", "staff-job-types" -> Color(0xFF0F6E56)
        "op-small", "staff-small", "staff-create-small" -> Color(0xFF854F0B)
        "op-schedule", "staff-schedule" -> Color(0xFF993556)
        "op-leave", "staff-leave" -> Color(0xFF993C1D)
        "op-settings", "staff-settings", "staff-subs", "staff-wholesalers", "staff-help" -> Color(0xFF6B737D)
        else -> Color(0xFF185FA5)
    }
    return ppDynamic(light, lerp(light, Color.White, 0.45f))
}

/** iOS's first-time "Quick actions" alert when Customise opens. */
@Composable
internal fun HomeQuickActionHint(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.home_quick_hint_title)) },
        text = { Text(stringResource(R.string.home_quick_hint_body)) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("home.ok")) { Text(stringResource(R.string.ok)) } },
        modifier = Modifier.testTag("home.quickActions.hint"),
    )
}

/**
 * iOS `taskLimitWarningBanner` at the top of Home: the warning symbol and the rulebook's title, then its rows (at most
 * three) and "And N more projects...". Words: `homeTaskLimitBanner` (P209); who sees it is the rulebook's (admins).
 */
@Composable
internal fun HomeTaskLimitBannerView(banner: HomeTaskLimitBanner, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 12.dp).testTag("home.taskLimit")) {
        Row(
            Modifier.fillMaxWidth().background(PPInk.AmberTint).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPInk.Amber, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                banner.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = PPInk.Ink,
                modifier = Modifier.testTag("home.taskLimit.title"),
            )
        }
        Column(
            Modifier.fillMaxWidth().background(PPInk.Card).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            banner.rows.forEach { row ->
                Text(row.text, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag("home.taskLimit.row.${row.jobId}"))
            }
            banner.moreText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("home.taskLimit.more"))
            }
        }
    }
}
