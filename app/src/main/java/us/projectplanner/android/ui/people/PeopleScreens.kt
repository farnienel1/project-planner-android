package us.projectplanner.android.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CurrencyPound
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Hardware
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.OnNavyCircleButton
import us.projectplanner.android.ui.components.OverviewTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPInkLight
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.StartTitleStyle
import us.projectplanner.android.ui.components.notReadLine
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.RemotePhoto
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import us.projectplanner.android.ui.theme.PPFamily

/** iOS `PPFamily` gradients used on the people pages (`.people`, `.sites`, `.plan`, `.system`). */
internal object PeopleColors {
    val People = listOf(Color(0xFF8B5CF6), Color(0xFF6D3FD6))
    val Sites = listOf(Color(0xFF22C55E), Color(0xFF15803D))
    val Plan = listOf(Color(0xFF3B82F6), Color(0xFF1D4ED8))
    val System = listOf(Color(0xFF94A3B8), Color(0xFF64748B))
    /** iOS `ManageUserProfilePalette.avatarGradientTop` / `avatarGradientBottom`: a person's own page and Edit user. */
    val Profile = listOf(Color(0xFF7F77DD), Color(0xFF534AB7))
    val Orange = Color(0xFFE08600)
    val OrangeTint = Color(0xFFFFF5E6)
    val Green = Color(0xFF15A34A)
    val GreenTint = Color(0xFFE9F9EF)
    // The badges' tints stay light in dark mode, so their words are PPInkLight's fixed text colours (4.6:1+ on them),
    // not iOS's orange #E08600, green #15A34A and rose #E11D48 (2.4–4.0:1): known issue #23.
    val RoseTint = Color(0xFFFDECF1)
    /** iOS `Color.orange.opacity(0.12)`: system orange at 12%, light or dark with the app. */
    val NoticeTint: Color get() = PPSystem.Orange.copy(alpha = 0.12f)
}

@Composable
internal fun segmentTitle(segment: RosterSegment): String = stringResource(
    when (segment) {
        RosterSegment.Active -> R.string.people_segment_active
        RosterSegment.Inactive -> R.string.people_segment_inactive
        RosterSegment.Pending -> R.string.people_segment_pending
    },
)

// MARK: Managers and Operatives pages (iOS ManagersView, OperativesView)

@Composable
fun RosterScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: RosterViewModel,
    kind: String,
    onBack: () -> Unit,
    onPerson: (String) -> Unit,
    onAdd: (() -> Unit)? = null,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "$kind.refresh"),
) {
    LaunchedEffect(session, kind) { viewModel.open(session, shared, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // iOS `ManagersView` / `OperativesView` `.refreshable` (`userStore.loadOrganizationUsers()`): the live reads that
    // failed are asked for again and what is waiting is sent (online only); the ones that work are kept (known issue #85).
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    // "+" only when the rulebook says this viewer can add here (`addEntryAvailable`).
    val canAdd by viewModel.canAdd.collectAsStateWithLifecycle()
    val rowDelete by viewModel.deleteUi.collectAsStateWithLifecycle()
    val online by viewModel.online.collectAsStateWithLifecycle()
    RosterContent(
        ui, kind, onBack, onSegment = viewModel::show, onPerson = onPerson, refresh = PageRefresh(refreshing) { refresher.refresh() },
        onAdd = onAdd?.takeIf { canAdd }, find = viewModel.find, rowDelete = viewModel.deleteActions?.binding(rowDelete, online),
    )
}

/** The controller's answers and actions for a page's rows; no menu while offline (iOS `smartCache.isOnline`). */
private fun ManageUsersDeleteController.binding(ui: RowDeleteUi, online: Boolean) = RowDeleteBinding(
    ui = ui.copy(menuFor = ui.menuFor?.takeIf { online }),
    online = online,
    onLongPress = this::longPress, onDismissMenu = this::dismissMenu, onChoose = this::chooseDelete,
    onCancel = this::cancel, onConfirm = this::confirm, onErrorShown = this::errorShown, onAskAgain = this::askAgain,
)

/** A Managers or Operatives page for one state, with no live data (tests). */
@Composable
internal fun RosterContent(
    ui: PageState<RosterUi>,
    kind: String,
    onBack: () -> Unit,
    onSegment: (RosterSegment) -> Unit,
    onPerson: (String) -> Unit,
    refresh: PageRefresh? = null,
    /** iOS `OperativesView` "+" (`canViewOperatives`, the same gate as the page): Add user for an operative. */
    onAdd: (() -> Unit)? = null,
    /** What the search box and the filter sheet hold; null: neither is drawn. */
    find: PeopleFindState? = null,
    /** iOS `OperativesView` row `.swipeActions` "Delete" (a long press here, as on Manage users); null: no row Delete. */
    rowDelete: RowDeleteBinding? = null,
) {
    val managers = kind == "managers"
    val tag = if (managers) "managers" else "operatives"
    val ready = (ui as? PageState.Ready)?.value
    rowDelete?.let { RowDeleteDialogs(it, tag) }
    // The tab pressed is the white one at once; its rows come with the rules' answer.
    val pressed = find?.ask?.collectAsStateWithLifecycle()?.value
    var filtering by rememberSaveable { mutableStateOf(false) }
    // Back on the page with the sheet open: not before the list, which brings its fields, or it would say the rules gave no answer.
    if (filtering && find != null && ready != null) {
        PeopleFilterOptions(ready.find.sheet, managers, find.field, find.text, find::filterField, find::filterText, pending = pressed?.segment == RosterSegment.Pending.key) { filtering = false }
    }
    val loading = stringResource(if (managers) R.string.people_managers_loading else R.string.people_operatives_loading)
    PPPage(
        title = stringResource(if (managers) R.string.people_managers_title else R.string.people_operatives_title),
        tag = tag,
        onBack = onBack,
        // iOS: Managers hides the bar and draws its title beside the round back button; Operatives has the bar's small title.
        startTitle = if (managers) StartTitleStyle.Page else null,
        glassBack = managers,
        refresh = refresh,
        actions = {
            if (!managers && onAdd != null) {
                IconButton(onClick = onAdd, modifier = Modifier.testTag("$tag.add")) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.add_user_add_operative), tint = Color.White)
                }
            }
            // Not before the page has loaded: its fields come with the list.
            if (find != null && ready != null) FilterButton(managers, tag) { filtering = true }
        },
        header = {
            // Nobody read: no 0, and nothing to search.
            if (ready != null && (ui as? PageState.Ready)?.unread == null) {
                StatsRow(ready.counts, Modifier.padding(top = if (managers) 18.dp else 14.dp), tag)
                SegmentCapsule(pressed?.let { segmentOf(it.segment) } ?: ready.segment, onSegment, Modifier.padding(top = 20.dp), tag)
                if (find != null && !managers) {
                    PeopleSearchBox(
                        find.search, stringResource(R.string.people_search_operatives), find::searchFor, "$tag.searchOperativesByName", "$tag.clearSearch",
                        Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
    ) {
        stateItems(ui, tag, loadingText = loading) { value ->
            value.find.filterLine?.let { line -> item(key = "filterLine") { PeopleFilterLine(line, tag) { find?.filterText("") } } }
            foundItems(value.find, value.rows, tag, empty = { RosterEmpty(rosterEmptyTitle(managers, value), tag) }) { row ->
                // iOS: the Active and Inactive rows swipe, a pending invite's does not.
                RosterRowCard(row, tag, managers, rowDelete?.takeIf { !managers && value.segment != RosterSegment.Pending }) { onPerson(row.id) }
            }
        }
    }
}

/** iOS `line.3.horizontal.decrease` at the end of the bar: opens the filter sheet. On Managers a round button like its back button. */
@Composable
private fun FilterButton(managers: Boolean, tag: String, onClick: () -> Unit) {
    if (managers) OnNavyCircleButton(36.dp, "$tag.filter", onClick, stringResource(R.string.people_filter), Icons.Rounded.FilterList, 20.dp)
    else IconButton(onClick = onClick, modifier = Modifier.testTag("$tag.filter")) {
        Icon(Icons.Rounded.FilterList, contentDescription = stringResource(R.string.people_filter), tint = Color.White)
    }
}

/** The people found, or why there are none: still being found, no answer from the rules (never the whole list), or [empty]. */
private fun LazyListScope.foundItems(find: PeopleFindUi, rows: List<PersonRowUi>, tag: String, empty: @Composable () -> Unit, row: @Composable (PersonRowUi) -> Unit) {
    when {
        find.list == PeopleListState.Loading -> item { LoadingRow("$tag.list") }
        find.list == PeopleListState.RulesUnavailable -> item { RulesUnavailableRow("$tag.list") }
        rows.isEmpty() -> item { empty() }
        else -> items(rows, key = { it.id }) { row(it) }
    }
}

@Composable
private fun rosterEmptyTitle(managers: Boolean, ui: RosterUi): String = if (ui.find.searched.isNotEmpty()) stringResource(R.string.people_no_matches, ui.find.searched) else stringResource(
    when {
        managers && ui.listEmpty -> R.string.people_managers_none_yet
        managers && ui.segment == RosterSegment.Active -> R.string.people_managers_none_active
        managers && ui.segment == RosterSegment.Inactive -> R.string.people_managers_none_inactive
        managers -> R.string.people_managers_none_pending
        ui.listEmpty -> R.string.people_operatives_none_yet
        ui.segment == RosterSegment.Active -> R.string.people_operatives_none_active
        ui.segment == RosterSegment.Inactive -> R.string.people_operatives_none_inactive
        else -> R.string.people_operatives_none_pending
    },
)

/** iOS `PPStat` row: Active · Inactive · Pending invite (highlighted when above zero). */
@Composable
private fun StatsRow(counts: Map<RosterSegment, Int>, modifier: Modifier, tag: String) {
    Row(modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.Top) {
        Stat(counts[RosterSegment.Active] ?: 0, stringResource(R.string.people_segment_active), false, "$tag.stat.active", Modifier.weight(1f))
        StatDivider()
        Stat(counts[RosterSegment.Inactive] ?: 0, stringResource(R.string.people_segment_inactive), false, "$tag.stat.inactive", Modifier.weight(1f))
        StatDivider()
        val pending = counts[RosterSegment.Pending] ?: 0
        Stat(pending, stringResource(R.string.people_stat_pending_invite), pending > 0, "$tag.stat.pending", Modifier.weight(1f))
    }
}

/**
 * iOS `PPStat` (PPDesign/PPHomeComponents.swift:198–219): the three share the row (`maxWidth: .infinity`, :218) and the
 * label is at most two lines (`lineLimit(2)`, :208), then "…" (owner, 14 Dec: as the iPhone, at every text size).
 */
@Composable
internal fun Stat(value: Int, label: String, highlight: Boolean, tag: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(end = 12.dp).testTag(tag)) {
        // iOS `PPStat`: `.title` rounded bold (PPHomeComponents.swift:200–202).
        Text("$value", fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = if (highlight) PPColor.WarningAmber else Color.White)
        Text(label, style = MaterialTheme.typography.labelMedium, color = PPColor.OnNavyCaption, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.label"))
    }
}

@Composable
internal fun StatDivider() {
    Box(Modifier.padding(end = 12.dp).width(1.dp).fillMaxHeight().background(PPColor.OnNavyStroke))
}

/** The Active / Inactive / Pending capsule (iOS `OperativeTabButton`). */
@Composable
private fun SegmentCapsule(selected: RosterSegment, onSelect: (RosterSegment) -> Unit, modifier: Modifier, tag: String) {
    Row(
        modifier.fillMaxWidth().clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RosterSegment.entries.forEach { segment ->
            val on = segment == selected
            Text(
                segmentTitle(segment),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                color = if (on) PPColor.Navy else Color.White.copy(alpha = 0.82f),
                // iOS `OperativeTabButton` (OperativesView.swift:1327–1331): `lineLimit(1)` in a third of the capsule, then "…";
                // 34 high (a line of 20 with 7 over and under it), taller with larger text so it stays whole.
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clip(CircleShape).background(if (on) Color.White else Color.Transparent)
                    .selectable(on, role = Role.Tab) { onSelect(segment) }.padding(vertical = 7.dp).testTag("$tag.segment.${segment.key}"),
            )
        }
    }
}

@Composable
private fun RosterEmpty(title: String, tag: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp).testTag("$tag.empty"), horizontalAlignment = Alignment.CenterHorizontally) {
        IconTile(Icons.Rounded.Groups, PPFamily.People, size = 58.dp, lifted = true)
        Spacer(Modifier.height(14.dp))
        // iOS empty states: `.title3` rounded semibold (ManagersView.swift:252–254, OperativesView.swift:553–555).
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
    }
}

/**
 * iOS's people avatars: initials rounded bold at 36 % of the circle, with a 0.5 ring of white at 22 % (`ManagersView.swift:297`,
 * `OperativesView.swift:591–603`, `ManageUsersView.swift:1087`).
 */
@Composable
internal fun GradientAvatar(initials: String, colours: List<Color>, size: Dp = 46.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(Brush.verticalGradient(colours)).border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape),
        contentAlignment = Alignment.Center) {
        Text(initials, color = Color.White, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, fontSize = (size.value * 0.36f).sp)
    }
}

/** A small tinted capsule (iOS `ManagerStatusPill`). */
@Composable
internal fun Pill(
    text: String,
    colour: Color,
    modifier: Modifier = Modifier,
    background: Color = colour.copy(alpha = 0.14f),
    maxLines: Int = 1,
    vertical: Dp = 3.dp,
    shape: Shape = RoundedCornerShape(8.dp),
) {
    // iOS `ManagerStatusPill` (ManagersView.swift:306–319) is one line (`lineLimit(1)`, :314) and truncates. The badges,
    // profile chips and expiry pill that reuse it have no line limit on iOS and pass [maxLines] = Int.MAX_VALUE.
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = PPInk.textFor(colour),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.clip(shape).background(background).padding(horizontal = 8.dp, vertical = vertical),
    )
}

internal fun segmentColour(segment: RosterSegment): Color = when (segment) {
    RosterSegment.Pending -> PeopleColors.Orange
    RosterSegment.Active -> PeopleColors.Green
    RosterSegment.Inactive -> PPInk.Red
}

/**
 * iOS `ManagerUserRowView` (ManagersView.swift:322–391): avatar, name, email, trade, phone, segment pill, chevron; and
 * `OperativeUserRowView` (OperativesView.swift:625–672): avatar, name, email, the ghost badge, and a pill only for a
 * pending or inactive person. On both the avatar is purple, grey for somebody not active.
 */
@Composable
private fun RosterRowCard(row: PersonRowUi, tag: String, managers: Boolean, rowDelete: RowDeleteBinding?, onClick: () -> Unit) = Box {
    PPCard(tag = "$tag.row.${row.id}", onClick = onClick, radius = 20.dp, onLongClick = rowDelete?.let { binding -> { binding.onLongPress(row.id) } }) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            GradientAvatar(row.initials, if (row.isActive) PeopleColors.People else PeopleColors.System, modifier = Modifier.testTag("$tag.row.${row.id}.avatar"))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                if (row.email.isNotEmpty()) Text(row.email, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                if (managers) {
                    row.trade?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                    row.mobile?.let {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Phone, null, tint = PPInk.Ink2, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                        }
                    }
                } else if (row.ghostBadge.isNotEmpty()) {
                    Pill(row.ghostBadge, PPInk.Slate, modifier = Modifier.padding(top = 2.dp).testTag("$tag.row.${row.id}.ghostBadge"), shape = CircleShape)
                }
                if (managers || row.segment != RosterSegment.Active) {
                    Pill(segmentTitle(row.segment), segmentColour(row.segment), modifier = Modifier.padding(top = 2.dp).testTag("$tag.row.${row.id}.segment"), shape = CircleShape)
                }
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
        }
    }
    if (rowDelete != null) RowDeleteMenu(row, tag, rowDelete)
}

// MARK: Manage Users (iOS ManageUsersView), read only

@Composable
fun ManageUsersScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: ManageUsersViewModel,
    onBack: () -> Unit,
    onPerson: (String) -> Unit,
    onAdd: (() -> Unit)? = null,
    /** A notice's name opens Edit user for that person (iOS `directEditUser`). */
    onEditPerson: (String) -> Unit = {},
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "manageUsers.refresh"),
    page: Page? = null,
) {
    LaunchedEffect(session) { viewModel.open(session, shared, shared.openPages.isOpen(page)) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // iOS `ManageUsersView` `.refreshable` (`userStore.loadOrganizationUsers()`): the live reads that failed are
    // asked for again and what is waiting is sent (online only); the ones that work are kept (known issue #85).
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    val online by viewModel.online.collectAsStateWithLifecycle()
    val offlineMessage by viewModel.offlineMessage.collectAsStateWithLifecycle()
    val canAdd by viewModel.canAdd.collectAsStateWithLifecycle()
    val rowDelete by viewModel.deleteUi.collectAsStateWithLifecycle()
    val deleteActions = viewModel.deleteActions
    val rowReset by viewModel.resetUi.collectAsStateWithLifecycle()
    val resetActions = viewModel.resetActions
    ManageUsersContent(
        ui, onBack, onTab = viewModel::showTab, onSegment = viewModel::showSegment, onPerson = onPerson,
        refresh = PageRefresh(refreshing) { refresher.refresh() },
        onAdd = onAdd?.takeIf { canAdd }, addEnabled = online, onEditPerson = onEditPerson, offlineMessage = offlineMessage,
        rowDelete = deleteActions?.binding(rowDelete, online),
        rowReset = resetActions?.let { RowResetBinding(rowReset, online, onKey = { row -> it.ask(row.id, row.email, row.name) }, onYes = it::answerYes, onNo = it::dontAsk, onSignUp = { row -> it.resendSignUp(row.id, row.email, row.name) }, onShown = it::saidShown) },
        find = viewModel.find,
    )
}

/** Manage users' row Delete, from [ManageUsersDeleteController] (tests pass their own). */
internal data class RowDeleteBinding(
    val ui: RowDeleteUi,
    val online: Boolean,
    val onLongPress: (String) -> Unit,
    val onDismissMenu: () -> Unit,
    val onChoose: () -> Unit,
    val onCancel: () -> Unit,
    val onConfirm: () -> Unit,
    val onErrorShown: () -> Unit,
    /** The question again, where the rulebook gave no words for it. */
    val onAskAgain: () -> Unit,
)

/** The key and the envelope on Manage users' rows, from [ManageUsersResetController] (tests pass their own). */
internal data class RowResetBinding(
    val ui: RowResetUi,
    val online: Boolean,
    /** The key was touched: the question comes, nothing goes. */
    val onKey: (PersonRowUi) -> Unit,
    val onYes: () -> Unit,
    val onNo: () -> Unit,
    val onSignUp: (PersonRowUi) -> Unit,
    val onShown: () -> Unit,
)

/** iOS `ManageUserRowView`'s two alerts: "Send a password reset email?" before the key's email goes, and "Email", what came of it or of the sign-up email. */
@Composable
private fun RowResetDialog(binding: RowResetBinding) {
    if (LocalAppLockCovering.current) return
    binding.ui.asking?.let { ask ->
        AlertDialog(
            onDismissRequest = binding.onNo,
            // iOS `.alert`: a tap beside it does nothing, so a double tap on the key does not close it again.
            properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.manage_users_reset_ask_title)) },
            text = {
                val whom = if (ask.name.isEmpty()) stringResource(R.string.manage_users_reset_ask_address, ask.email) else stringResource(R.string.manage_users_reset_ask, ask.name, ask.email)
                Text(whom, modifier = Modifier.testTag("manageUsers.resetAsk"))
            },
            confirmButton = {
                TextButton(onClick = binding.onYes, enabled = binding.online, modifier = Modifier.testTag("manageUsers.resetAskYes")) { Text(stringResource(R.string.manage_users_reset_ask_yes)) }
            },
            dismissButton = { TextButton(onClick = binding.onNo, modifier = Modifier.testTag("manageUsers.resetAskNo")) { Text(stringResource(R.string.change_type_cancel)) } },
        )
    }
    val message = binding.ui.said ?: return
    AlertDialog(
        onDismissRequest = binding.onShown,
        title = { Text(stringResource(R.string.manage_users_reset_title)) },
        text = { Text(message, modifier = Modifier.testTag("manageUsers.resetSaid")) },
        confirmButton = {
            TextButton(onClick = binding.onShown, modifier = Modifier.testTag("manageUsers.resetSaidOk")) { Text(stringResource(R.string.edit_user_ok)) }
        },
    )
}

/** iOS `keyActionButton`: a purple key, for somebody who has set a password. */
@Composable
private fun ResetKey(row: PersonRowUi, binding: RowResetBinding, tag: String) =
    RowEmailButton(row, binding, stringResource(R.string.manage_users_reset_label), Icons.Rounded.Key, PPInk.Violet, PPInk.VioletText, PPInk.VioletTint, "$tag.row.${row.id}.reset") { binding.onKey(row) }

/** iOS `signUpActionButton`: a blue envelope, for a manager or an operative who has not. */
@Composable
private fun SignUpEnvelope(row: PersonRowUi, binding: RowResetBinding, tag: String) =
    RowEmailButton(row, binding, stringResource(R.string.manage_users_sign_up_label), Icons.Rounded.MarkEmailUnread, PPInk.Blue, PPInk.Blue, PPInk.BlueTint, "$tag.row.${row.id}.resendSignUp") { binding.onSignUp(row) }

/** Both of them: a 30-point chip, a wheel while its email is on its way; off offline or while one is sent. */
@Composable
private fun RowEmailButton(row: PersonRowUi, binding: RowResetBinding, label: String, icon: ImageVector, wheel: Color, ink: Color, tint: Color, tag: String, onTap: () -> Unit) {
    val enabled = binding.online && binding.ui.sending == null
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(9.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onTap)
            .semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(30.dp).alpha(if (enabled) 1f else 0.55f).clip(RoundedCornerShape(9.dp)).background(tint), contentAlignment = Alignment.Center) {
            if (binding.ui.sending == row.id) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = wheel)
            else Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
        }
    }
}

/**
 * The question before a delete, in the rulebook's words (iOS `ManageUsersView` and `OperativesView` ask in their own), and
 * iOS's "Could not delete".
 */
@Composable
private fun RowDeleteDialogs(binding: RowDeleteBinding, tag: String) {
    binding.ui.confirm?.let { target ->
        DeleteQuestionDialog(
            target.question, enabled = binding.online && !binding.ui.busy, onConfirm = binding.onConfirm, onCancel = binding.onCancel,
            onRetry = binding.onAskAgain, tag = tag,
        )
    }
    binding.ui.error?.takeUnless { LocalAppLockCovering.current }?.let { message ->
        AlertDialog(
            onDismissRequest = binding.onErrorShown,
            title = { Text(stringResource(R.string.manage_users_delete_failed_title)) },
            text = { Text(message, modifier = Modifier.testTag("$tag.deleteError")) },
            confirmButton = {
                TextButton(onClick = binding.onErrorShown, modifier = Modifier.testTag("$tag.deleteErrorOk")) { Text(stringResource(R.string.edit_user_ok)) }
            },
        )
    }
}

/**
 * What a delete left behind, or could not keep, under the title of iOS's two alerts for it, "Deleted" (`PersonDeleteStopped`,
 * `userStore.deleteNotice`). [UserDeleteNoticeHost] shows it over whatever page is open. While it is not known yet
 * whether they were deleted the words stand without a title; a refusal that came late has iOS's "Could not delete".
 */
@Composable
internal fun ManageUsersDeleteNotice(notice: String, end: UserDeleteNotices.End = UserDeleteNotices.End.DELETED, onShown: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val title = when (end) {
        // iOS `.alert("Deleted", …)`.
        UserDeleteNotices.End.DELETED -> R.string.manage_users_deleted_title
        UserDeleteNotices.End.NOT_DELETED -> R.string.manage_users_delete_failed_title
        UserDeleteNotices.End.UNKNOWN -> null
    }
    AlertDialog(
        onDismissRequest = onShown,
        title = title?.let { { Text(stringResource(it)) } },
        text = { Text(notice, modifier = Modifier.testTag("manageUsers.deleteNotice")) },
        confirmButton = {
            TextButton(onClick = onShown, modifier = Modifier.testTag("manageUsers.deleteNoticeOk")) { Text(stringResource(R.string.edit_user_ok)) }
        },
    )
}

@Composable
private fun roleTitle(tab: RoleTab): String = stringResource(
    when (tab) {
        RoleTab.Admins -> R.string.people_role_administrators
        RoleTab.Managers -> R.string.people_role_managers
        RoleTab.Operatives -> R.string.people_role_operatives
    },
)

/** Manage Users for one state, with no live data (tests). */
@Composable
internal fun ManageUsersContent(
    ui: PageState<ManageUsersUi>,
    onBack: () -> Unit,
    onTab: (RoleTab) -> Unit,
    onSegment: (RosterSegment) -> Unit,
    onPerson: (String) -> Unit,
    refresh: PageRefresh? = null,
    /** iOS `ManageUsersView` "Add" (`canManageUsers`: the admin view here); disabled offline. */
    onAdd: (() -> Unit)? = null,
    addEnabled: Boolean = true,
    /** iOS `directEditUser`: a name on an admin notice opens Edit user for that person. */
    onEditPerson: (String) -> Unit = {},
    /** iOS row `.contextMenu` "Delete" (`userStore.canDeleteUser(user) && smartCache.isOnline`); null: no row Delete. */
    rowDelete: RowDeleteBinding? = null,
    /** The rows' password key (iOS `keyActionButton`); null: no key. */
    rowReset: RowResetBinding? = null,
    /** The online-only line at the top of the list while offline ([ManageUsersViewModel.offlineMessage]); null hides it. */
    offlineMessage: String? = null,
    /** What the search box holds; null: no box. */
    find: PeopleFindState? = null,
) {
    val tag = "manageUsers"
    val ready = ((ui as? PageState.Ready)?.value as? ManageUsersUi.Ready)
    val pressed = find?.ask?.collectAsStateWithLifecycle()?.value
    rowDelete?.let { RowDeleteDialogs(it, tag) }
    rowReset?.let { RowResetDialog(it) }
    val title = stringResource(if (ready != null && !ready.admin) R.string.people_manage_operatives_title else R.string.people_manage_users_title)
    PPPage(
        title = title,
        tag = tag,
        onBack = onBack,
        refresh = refresh,
        actions = {
            if (ready?.admin == true && onAdd != null) {
                TextButton(onClick = onAdd, enabled = addEnabled, modifier = Modifier.testTag("$tag.add")) {
                    Text(stringResource(R.string.add_user_add), fontWeight = FontWeight.SemiBold, color = if (addEnabled) Color.White else PPColor.OnNavySecondary)
                }
            }
        },
        header = {
            // Nobody read: no 0, and nothing to search.
            if (ready != null && (ui as? PageState.Ready)?.unread == null) {
                // iOS `PPOverviewTitle`: eyebrow, the count, the segment in lower case.
                // While the people are being found, or the rules gave no answer, there is no count to show.
                val count = if (ready.find.list == PeopleListState.Shown) "${ready.rows.size}" else "\u2014"
                OverviewTitle(roleTitle(ready.tab), count, segmentTitle(ready.segment).lowercase(), tag, Modifier.padding(top = 14.dp, bottom = 18.dp))
                // The tabs pressed are the white ones at once; the count and the rows come with the rules' answer.
                val tab = pressed?.takeIf { ready.admin }?.let { ask -> RoleTab.entries.firstOrNull { it.kind == ask.kind } } ?: ready.tab
                if (ready.admin) RoleCapsule(tab, onTab, tag)
                // iOS: under the chips for an administrator, over them in Manage Operatives mode.
                if (find != null && !ready.admin) ManageUsersSearch(tab, find, tag, Modifier.padding(bottom = 14.dp))
                StatusChips(ready, pressed?.let { segmentOf(it.segment) } ?: ready.segment, onSegment, tag)
                if (find != null && ready.admin) ManageUsersSearch(tab, find, tag, Modifier.padding(top = 14.dp))
            }
        },
    ) {
        stateItems(ui, tag) { value ->
            when (value) {
                ManageUsersUi.AccessDenied -> item { AccessDenied(tag) }
                ManageUsersUi.NoUsers -> item { NoUsersYet(onAdd, addEnabled, tag) }
                is ManageUsersUi.Ready -> {
                    offlineMessage?.let { message -> item { OnlineOnlyLine(message) } }
                    if (value.missingLineManager.isNotEmpty()) item {
                        Notice(pluralStringResource(R.plurals.people_missing_line_manager, value.missingLineManager.size, value.missingLineManager.size), null, value.missingLineManager, "$tag.usersMissingLineManager", Icons.Rounded.AccountCircle, onEditPerson, iconBadge = Icons.Rounded.PriorityHigh)
                    }
                    // iOS order: line manager, pay rate, partly saved user type, no user level.
                    payRateItem(value.payRate, tag, onEditPerson)
                    accountTypeSyncItem(value.accountTypeSync, tag, onEditPerson)
                    if (value.missingLevel.isNotEmpty()) item {
                        Notice(pluralStringResource(R.plurals.people_missing_level, value.missingLevel.size, value.missingLevel.size), value.missingLevelMessage, value.missingLevel, "$tag.usersMissingLevel", Icons.Rounded.AccountCircle, onEditPerson, iconBadge = Icons.Rounded.QuestionMark)
                    }
                    item {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)) {
                            // iOS: `.footnote.weight(.semibold)` with `tracking(0.8)`, the count beside it `.footnote`.
                            Text(roleTitle(value.tab).uppercase(), style = MaterialTheme.typography.bodySmall, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                            Spacer(Modifier.weight(1f))
                            if (value.rows.isNotEmpty()) Text(pluralStringResource(R.plurals.people_count_people, value.rows.size, value.rows.size), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.listCount"))
                        }
                    }
                    foundItems(value.find, value.rows, tag, empty = { ManageUsersEmpty(value, tag) }) { row -> ManageUserRow(row, value.tab, tag, rowDelete, rowReset) { onPerson(row.id) } }
                }
            }
        }
    }
}

/** iOS `manageUsersSearchField`: "Search managers by name", for the tab that is open. */
@Composable
private fun ManageUsersSearch(tab: RoleTab, find: PeopleFindState, tag: String, modifier: Modifier) = PeopleSearchBox(
    find.search,
    stringResource(
        when (tab) {
            RoleTab.Admins -> R.string.people_search_admins
            RoleTab.Managers -> R.string.people_search_managers
            RoleTab.Operatives -> R.string.people_search_operatives
        },
    ),
    find::searchFor, "$tag.search", "$tag.clearSearch", modifier,
)

/** iOS `manageUsersEmptyCard`: nobody in this tab, or nobody the search found. */
@Composable
private fun ManageUsersEmpty(value: ManageUsersUi.Ready, tag: String) {
    val seg = segmentTitle(value.segment).lowercase()
    val role = roleTitle(value.tab).lowercase()
    val searched = value.find.searched
    val title = if (searched.isEmpty()) stringResource(R.string.people_empty_title, seg, role) else stringResource(R.string.people_no_matches, searched)
    val detail = if (searched.isEmpty()) stringResource(if (value.admin) R.string.people_empty_admin else R.string.people_empty_other, seg, role)
    else stringResource(R.string.people_no_matches_detail)
    PPCard(tag = "$tag.empty") {
        Column(Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconTile(if (searched.isEmpty()) Icons.Rounded.Groups else Icons.Rounded.Search, PPFamily.People, size = 58.dp, lifted = true)
            Spacer(Modifier.height(14.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center,
                // iOS `manageUsersEmptyCard`: `VStack(spacing: 14)`, the words in at most 260.
                modifier = Modifier.padding(top = 14.dp).widthIn(max = 260.dp),
            )
        }
    }
}

@Composable
private fun RoleCapsule(selected: RoleTab, onSelect: (RoleTab) -> Unit, tag: String) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 14.dp).clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RoleTab.entries.forEach { tab ->
            val on = tab == selected
            val title = stringResource(
                when (tab) {
                    RoleTab.Admins -> R.string.people_tab_admins
                    RoleTab.Managers -> R.string.people_tab_managers
                    RoleTab.Operatives -> R.string.people_tab_operatives
                },
            )
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                color = if (on) PPColor.Navy else Color.White.copy(alpha = 0.82f),
                modifier = Modifier.weight(1f).clip(CircleShape).background(if (on) Color.White else Color.Transparent)
                    .selectable(on, role = Role.Tab) { onSelect(tab) }.padding(vertical = 9.dp).testTag("$tag.tab.${tab.kind}"),
            )
        }
    }
}

/** iOS status chips: each segment with its count badge, radius 12, the selected one white. */
@Composable
private fun StatusChips(ui: ManageUsersUi.Ready, selected: RosterSegment, onSelect: (RosterSegment) -> Unit, tag: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RosterSegment.entries.forEach { segment ->
            val on = segment == selected
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.weight(1f).clip(shape).background(if (on) Color.White else PPColor.OnNavyFill)
                    .border(0.5.dp, if (on) Color.Transparent else PPColor.OnNavyStroke, shape)
                    .selectable(on, role = Role.Tab) { onSelect(segment) }.padding(vertical = 8.dp).testTag("$tag.segment.${segment.key}"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ink = if (on) PPColor.Navy else Color.White.copy(alpha = 0.85f)
                // iOS `manageUsersStatusChips` (ManageUsersView.swift:537–538): the name and its count in an `HStack` with no
                // line limit, so the name wraps beside the count rather than pushing it out.
                Text(
                    segmentTitle(segment), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = ink,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "${ui.counts[segment] ?: 0}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = ink,
                    modifier = Modifier.clip(CircleShape).background(if (on) PPColor.Navy.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 1.dp).testTag("$tag.segment.${segment.key}.count"),
                )
            }
        }
    }
}

@Composable
private fun AccessDenied(tag: String) {
    Column(Modifier.fillMaxWidth().padding(20.dp).padding(top = 60.dp).testTag("$tag.accessDenied"), horizontalAlignment = Alignment.CenterHorizontally) {
        IconTile(Icons.Rounded.Lock, PPFamily.System, size = 58.dp, lifted = true)
        Spacer(Modifier.height(18.dp))
        // iOS: `.title2` rounded bold (ManageUsersView.swift:745–747).
        Text(stringResource(R.string.people_manage_users_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.people_access_denied), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
    }
}

/** iOS `ManageUsersView.emptyStateView`: an organisation with nobody in it, and "Add First User" for whoever may add (greyed out offline). */
@Composable
private fun NoUsersYet(onAdd: (() -> Unit)?, addEnabled: Boolean, tag: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 60.dp, bottom = 20.dp).testTag("$tag.empty"), horizontalAlignment = Alignment.CenterHorizontally) {
        IconTile(Icons.Rounded.Groups, PPFamily.People, size = 58.dp, lifted = true)
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.people_no_users_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.people_no_users_detail), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
        if (onAdd != null) {
            Spacer(Modifier.height(24.dp))
            Box(
                Modifier.heightIn(min = 48.dp).clip(CircleShape).background(PPInk.BlueFill).alpha(if (addEnabled) 1f else 0.55f)
                    .clickable(enabled = addEnabled, role = Role.Button, onClick = onAdd).padding(horizontal = 22.dp, vertical = 12.dp).testTag("$tag.addFirstUser"),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.people_add_first_user), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center) }
        }
    }
}

/** iOS `Label(OfflinePolicy.onlineOnlyMessage, systemImage: "wifi.slash")` in `.caption`; [message] empty: the rules gave no answer. */
@Composable
internal fun OnlineOnlyLine(message: String) {
    if (message.isEmpty()) {
        RulesUnavailableRow(
            "offlinePolicy", modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium,
            wordsTag = "offlinePolicy.onlineOnlyMessage",
        )
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp).testTag("offlinePolicy.onlineOnlyMessage"), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.WifiOff, null, tint = PPInk.Ink2, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(message, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2)
    }
}

/**
 * iOS `accountTypeOutOfSyncNotice`: the rulebook's `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE` with a warning triangle, then the
 * names. Nothing while the `members` map loads or when nobody is out of sync (as iOS); "Couldn't load the rules — try
 * again" when the engine had no answer.
 */
private fun LazyListScope.accountTypeSyncItem(sync: AccountTypeSyncUi, tag: String, onOpen: (String) -> Unit) {
    when (sync) {
        is AccountTypeSyncUi.Shown -> item { Notice(sync.message, null, sync.people, "$tag.accountTypeOutOfSync", Icons.Rounded.Warning, onOpen) }
        AccountTypeSyncUi.RulesUnavailable -> item {
            NoRulesNotice("$tag.accountTypeOutOfSync", Icons.Rounded.Warning)
        }
        AccountTypeSyncUi.Loading, AccountTypeSyncUi.Hidden -> Unit
    }
}

/**
 * iOS `usersMissingPayRateNotice`: "N self-employed people need a pay rate" ("N people" while nobody has chosen the type of one
 * of them here, as web) with a banknote (`Payments`), the rulebook's
 * `PAY_RATE_REQUIRED_MESSAGE`, then the names. Nothing until the pay the people show is known (the private-pay
 * overlay read) or when nobody is missing a rate; "Couldn't load the rules — try again" when the engine had no answer.
 * Each name opens Edit user, as iOS.
 */
private fun LazyListScope.payRateItem(pay: PayRateUi, tag: String, onOpen: (String) -> Unit) {
    when (pay) {
        is PayRateUi.Shown -> item {
            val title = if (pay.typeNotSet) R.plurals.people_missing_pay_rate_type_not_set else R.plurals.people_missing_pay_rate
            Notice(pluralStringResource(title, pay.people.size, pay.people.size), pay.message, pay.people, "$tag.usersMissingPayRate", Icons.Rounded.Payments, onOpen)
        }
        PayRateUi.RulesUnavailable -> item {
            NoRulesNotice("$tag.usersMissingPayRate", Icons.Rounded.Payments)
        }
        PayRateUi.Loading, PayRateUi.Hidden -> Unit
    }
}

/**
 * An admin notice (orange 0.12, radius 10). Each name is a blue button that opens Edit user for that person (iOS
 * `Button { directEditUser = person }`, footnote, full width); a person with no stored id is listed, not opened.
 */
@Composable
private fun Notice(
    title: String,
    message: String?,
    people: List<NoticePerson>,
    tag: String,
    icon: ImageVector,
    onOpen: (String) -> Unit = {},
    /** The small sign on the icon's corner (iOS `person.crop.circle.badge.exclamationmark` / `.badge.questionmark`). */
    iconBadge: ImageVector? = null,
) {
    Column(
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PeopleColors.NoticeTint).padding(12.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // iOS `Label(…, systemImage:)`: the icon before the title.
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 1.dp, end = 8.dp).size(18.dp)) {
                Icon(icon, contentDescription = null, tint = PPInk.Ink, modifier = Modifier.size(18.dp))
                if (iconBadge != null) {
                    Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 2.dp).size(10.dp).clip(CircleShape).background(PPInk.Card), contentAlignment = Alignment.Center) {
                        Icon(iconBadge, contentDescription = null, tint = PPInk.Ink, modifier = Modifier.size(8.dp))
                    }
                }
            }
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
        // iOS: `.caption`.
        message?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2) }
        people.forEach { person ->
            Text(
                person.name,
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.BlueText,
                modifier = Modifier.fillMaxWidth()
                    .clickable(enabled = person.id.isNotEmpty(), role = Role.Button) { onOpen(person.id) }
                    .padding(vertical = 4.dp)
                    .testTag("$tag.person.${person.id}"),
            )
        }
    }
}

/** A notice the rulebook had no answer for: its icon, "Couldn't load the rules — try again" and the Try again. */
@Composable
private fun NoRulesNotice(tag: String, icon: ImageVector) {
    Row(
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PeopleColors.NoticeTint).padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, contentDescription = null, tint = PPInk.Ink, modifier = Modifier.padding(top = 1.dp, end = 8.dp).size(18.dp))
        RulesUnavailableRow(tag, modifier = Modifier, color = PPInk.Ink, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
    }
}

/**
 * iOS `ManageUserRowView` (ManageUsersView.swift:996–1050): avatar, name over the email (or the ghost badge when there is
 * none), the password key or the sign-up envelope, chevron, and under them the role, trade, ghost and status badges.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ManageUserRow(row: PersonRowUi, tab: RoleTab, tag: String, rowDelete: RowDeleteBinding?, rowReset: RowResetBinding?, onClick: () -> Unit) {
    Box {
        // The long press only asks the rulebook; "Delete" is named (and offered) once it allows it, so the press itself
        // carries no "Delete" label.
        PPCard(
            tag = "$tag.row.${row.id}", onClick = onClick, radius = 20.dp,
            onLongClick = rowDelete?.let { binding -> { binding.onLongPress(row.id) } },
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val colours = when (tab) {
                        RoleTab.Operatives -> PeopleColors.Sites
                        RoleTab.Admins -> PeopleColors.People
                        RoleTab.Managers -> PeopleColors.Plan
                    }
                    GradientAvatar(row.initials, colours)
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // iOS: a ghost has no email; its row says "No app login" instead.
                        row.email.ifEmpty { row.ghostBadge }.takeIf { it.isNotEmpty() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.row.${row.id}.detail"))
                        }
                    }
                    if (rowReset != null && row.id in rowReset.ui.offered) ResetKey(row, rowReset, tag)
                    else if (rowReset != null && row.id in rowReset.ui.signUpOffered) SignUpEnvelope(row, rowReset, tag)
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
                }
                // iOS `ManageUserBadgeFlow` (ManageUsersView.swift:936, `FlowLayout` :956–957): the badges wrap to a new line.
                FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (tab) {
                        RoleTab.Admins -> if (row.superAdmin) RowBadge(stringResource(R.string.people_badge_super_admin), PPInkLight.AmberText, PeopleColors.OrangeTint)
                        else RowBadge(stringResource(R.string.people_badge_administrator), PPInkLight.RedText, PeopleColors.RoseTint)
                        RoleTab.Managers -> RowBadge(stringResource(R.string.people_badge_manager), PPInk.Blue, PPInk.BlueTint)
                        RoleTab.Operatives -> RowBadge(stringResource(R.string.people_badge_operative), PPInkLight.GreenText, PeopleColors.GreenTint)
                    }
                    row.trade?.takeIf { it != "Other" }?.let { RowBadge(it, PPInk.Ink2, PPInk.SlateTint, outlined = true) }
                    if (row.ghostBadge.isNotEmpty()) RowBadge(row.ghostBadge, PPInk.Ink2, PPInk.SlateTint, outlined = true)
                    when (row.segment) {
                        RosterSegment.Inactive -> RowBadge(stringResource(R.string.people_segment_inactive), PPInk.Ink2, PPInk.SlateTint)
                        RosterSegment.Pending -> RowBadge(stringResource(R.string.people_badge_pending_invite), PPInkLight.AmberText, PeopleColors.OrangeTint)
                        RosterSegment.Active -> if (row.passwordSet && row.ghostBadge.isEmpty()) RowBadge(stringResource(R.string.person_verified), PPInkLight.GreenText, PeopleColors.GreenTint)
                    }
                }
            }
        }
        if (rowDelete != null) RowDeleteMenu(row, tag, rowDelete)
    }
}

/**
 * The long press's menu. iOS `.contextMenu { if userStore.canDeleteUser(user) && smartCache.isOnline { Button(role: .destructive) { … }
 * label: { Label("Delete", systemImage: "trash") } } }`.
 */
@Composable
private fun RowDeleteMenu(row: PersonRowUi, tag: String, rowDelete: RowDeleteBinding) {
    DropdownMenu(expanded = rowDelete.ui.menuFor == row.id, onDismissRequest = rowDelete.onDismissMenu) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.manage_users_delete), color = PPInk.RedText) },
            leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = PPInk.RedText) },
            onClick = rowDelete.onChoose,
            modifier = Modifier.testTag("$tag.row.${row.id}.delete"),
        )
    }
}

/** iOS `ManageUserBadgeFlow.Badge`: 11.5 semibold with no line limit, 10 either side and 4 above and below, corners 8; a grey one has a line round it. */
@Composable
private fun RowBadge(text: String, colour: Color, background: Color, outlined: Boolean = false) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = PPInk.textFor(colour),
        modifier = Modifier.clip(shape).background(background).then(if (outlined) Modifier.border(1.dp, PPInk.Line, shape) else Modifier)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

// MARK: User profile summary (iOS UserProfileSummaryView), read only

@Composable
fun PersonScreen(session: Session, shared: SessionDataViewModel, viewModel: PersonViewModel, id: String, onBack: () -> Unit, onEdit: () -> Unit = {}) {
    LaunchedEffect(session, id) { viewModel.open(session, shared, id) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val canEdit by viewModel.canEdit.collectAsStateWithLifecycle()
    // iOS `UserProfileSummaryView`: `InAppRemoteDocumentViewer(remoteURL:, title: "Certificate")`, noun "certificate" (A24).
    var viewing by rememberFileViewerRequest()
    val title = stringResource(R.string.viewer_certificate_title)
    val noun = stringResource(R.string.viewer_certificate_noun)
    // Edit user is built but off until P226 (known issue #150): no "Edit profile" button while it is off.
    PersonContent(ui, onBack, onOpenCertificate = { viewing = FileViewerRequest(it, title, noun) }, canEdit = canEdit.takeIf { PeopleFeatures.editUser }, onEdit = onEdit)
    viewing?.let { FileViewerDialog(it, onClose = { viewing = null }) }
}

/** The profile summary for one state, with no live data (tests). */
@Composable
internal fun PersonContent(
    ui: PageState<PersonUi>,
    onBack: () -> Unit,
    onOpenCertificate: (String) -> Unit = {},
    /** iOS `editButton`: "Edit profile" (true), "View full profile" and "View only" (false); hidden while unknown. */
    canEdit: Boolean? = null,
    onEdit: () -> Unit = {},
) {
    val tag = "userProfile"
    PPPage(plainBar = true, title = stringResource(R.string.person_title), tag = tag, onBack = onBack) {
        stateItems(ui, tag) { value ->
            when (value) {
                PersonUi.NotFound -> item {
                    Column(Modifier.fillMaxWidth().padding(top = 60.dp).testTag("$tag.notFound"), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.person_not_found), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        Text(stringResource(R.string.person_not_found_detail), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                        Text(
                            stringResource(R.string.person_go_back),
                            color = PPInk.Blue,
                            modifier = Modifier.padding(top = 12.dp).clickable(role = Role.Button, onClick = onBack).padding(8.dp).testTag("$tag.goBack"),
                        )
                    }
                }
                is PersonUi.Ready -> {
                    item { ProfileHeader(value, tag) }
                    canEdit?.let { edit -> item { EditProfileButton(edit, onEdit) } }
                    item { CardTitle(stringResource(R.string.person_details)) }
                    item { DetailsCard(value, tag) }
                    item { CardTitle(stringResource(R.string.person_qualifications)) }
                    item { QualificationsCard(value.qualifications, value.qualificationsUnread, tag, onOpenCertificate) }
                }
            }
        }
    }
}

@Composable
private fun ProfileHeader(p: PersonUi.Ready, tag: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        // iOS `ProfilePhotoAvatar` over the initials (UserProfileSummaryView.swift header): the initials until it loads.
        RemotePhoto(p.photoUrl, 64.dp, Modifier.testTag("$tag.avatar")) { ProfileInitials(p.initials) }
        Spacer(Modifier.width(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(p.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink, maxLines = 2, modifier = Modifier.testTag("$tag.name"))
            val chips = buildList {
                if (p.levelLabel.isNotEmpty()) add(p.levelLabel)
                add(p.ghostBadge.ifEmpty { stringResource(if (p.passwordSet) R.string.person_verified else R.string.person_pending) })
                val segment = segmentTitle(p.segment)
                if (segment !in this) add(segment)
            }
            // iOS draws the chips in one `HStack` (UserProfileSummaryView.swift:150–159) at a fixed 11 pt that does not grow
            // with the phone's text size (`.system(size: 11)`, :153), with no line limit, each 8 either side and 4 above
            // and below (:154–155) on a `Capsule` (:156).
            IosFixedTextSize {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("$tag.chips")) {
                    chips.forEach { Pill(it, PPInk.Blue, background = PPInk.BlueTint, maxLines = Int.MAX_VALUE, vertical = 4.dp, shape = CircleShape) }
                }
            }
        }
    }
}

/** iOS `UserProfileSummaryView.initialsCircle`: 20 semibold on `avatarGradientTop` → `avatarGradientBottom`, top to bottom. */
@Composable
private fun ProfileInitials(initials: String) {
    Box(Modifier.size(64.dp).clip(CircleShape).background(Brush.verticalGradient(PeopleColors.Profile)), contentAlignment = Alignment.Center) {
        Text(initials, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

/**
 * iOS `UserProfileSummaryView.editButton`: a full-width blue button, "Edit profile" (pencil) when the viewer may edit
 * the person, else "View full profile" with "View only" under it; both open Edit user (read-only for the second).
 */
@Composable
private fun EditProfileButton(canEdit: Boolean, onEdit: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(PPInk.BlueFill)
                .clickable(role = Role.Button, onClick = onEdit).padding(vertical = 12.dp)
                .testTag(if (canEdit) "userProfile.edit" else "userProfile.viewFull"),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (canEdit) Icons.Rounded.Edit else Icons.Rounded.Badge, null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (canEdit) R.string.person_edit_profile else R.string.person_view_full_profile),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
            )
        }
        if (!canEdit) {
            Text(
                stringResource(R.string.person_view_only),
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.Ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().testTag("userProfile.viewOnly"),
            )
        }
    }
}

@Composable
private fun CardTitle(text: String) {
    Text(
        text.uppercase(),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.4.sp,
        color = PPInk.Ink2,
        modifier = Modifier.padding(start = 22.dp, end = 18.dp, top = 12.dp, bottom = 4.dp).spokenAsHeading(),
    )
}

@Composable
private fun DetailsCard(p: PersonUi.Ready, tag: String) {
    data class Detail(val icon: ImageVector, val label: String, val value: String, val key: String)
    val rows = buildList {
        // RULEBOOK §11: a ghost has no email, phone or login (an invited ghost shows the invitation email).
        if (!p.ghost || p.email.isNotEmpty()) add(Detail(Icons.Rounded.Email, stringResource(R.string.person_email), p.email.ifEmpty { "—" }, "email"))
        if (!p.ghost) {
            add(Detail(Icons.Rounded.Phone, stringResource(R.string.person_mobile), p.mobile.ifEmpty { "—" }, "mobile"))
            add(Detail(Icons.Rounded.AccessTime, stringResource(R.string.person_last_active), p.lastActive ?: "—", "lastActive"))
        }
        add(Detail(Icons.Rounded.Hardware, stringResource(R.string.person_trade), p.trade ?: "—", "trade"))
        when (val pay = p.pay) {
            ProfilePay.Hidden -> Unit
            ProfilePay.Loading -> add(Detail(Icons.Rounded.Work, stringResource(R.string.person_employment_and_rate), stringResource(R.string.loading), "pay"))
            // Private pay that could not be read (web's words on a person's pay), never "no rate".
            ProfilePay.NotLoaded -> add(Detail(Icons.Rounded.Work, stringResource(R.string.person_employment_and_rate), stringResource(R.string.person_pay_not_loaded), "pay"))
            is ProfilePay.Shown -> {
                // `employmentType` is the rulebook's `normalizeEmploymentType` answer ("paye" or "self_employed").
                // Nobody has chosen one in this company for somebody of another: "Not set" (1.189.0).
                val employment = pay.typeNotSet ?: when (pay.employmentType) {
                    "paye" -> stringResource(R.string.person_employment_paye)
                    else -> stringResource(R.string.person_employment_self_employed)
                }
                add(Detail(Icons.Rounded.Work, stringResource(R.string.person_employment), employment, "employment"))
                pay.rate?.let { rate ->
                    if (pay.basis == "hourly") add(Detail(Icons.Rounded.CurrencyPound, stringResource(R.string.person_hourly_rate), stringResource(R.string.person_rate_per_hour, rate), "rate"))
                    else add(Detail(Icons.Rounded.CurrencyPound, stringResource(R.string.person_day_rate), stringResource(R.string.person_rate_per_day, rate), "rate"))
                }
                pay.rateNotSet?.let { add(Detail(Icons.Rounded.CurrencyPound, stringResource(R.string.person_pay_rate), it, "rate")) }
            }
        }
        add(Detail(Icons.Rounded.Groups, stringResource(R.string.person_line_manager), p.lineManager, "lineManager"))
    }
    ProfileCard {
        rows.forEachIndexed { index, row ->
            if (index > 0) RowDivider(start = 58.dp)
            // iOS: `ManageUserDetailStaticRow`'s own 14 and 12, inside the row's 14 and 10 (UserProfileSummaryView.swift:111–119).
            Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 22.dp).testTag("$tag.detail.${row.key}"), verticalAlignment = Alignment.CenterVertically) {
                IconChip(row.icon, PPInk.Blue, PPInk.BlueTint)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(row.label, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
                    // iOS `ManageUserDetailStaticRow`: 13 medium, at most two lines.
                    Text(row.value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun QualificationsCard(rows: List<QualificationUi>?, unread: NotRead?, tag: String, onOpen: (String) -> Unit) {
    ProfileCard {
        if (rows.isNullOrEmpty()) {
            Text(
                when {
                    rows == null -> stringResource(R.string.person_qualifications_unavailable)
                    unread != null -> notReadLine(unread)
                    else -> stringResource(R.string.person_no_qualifications)
                },
                fontSize = 13.sp,
                color = PPInk.Ink2,
                modifier = Modifier.fillMaxWidth().padding(14.dp).testTag("$tag.noQualifications"),
            )
        } else rows.forEachIndexed { index, row ->
            if (index > 0) RowDivider(start = 58.dp)
            // iOS `qualificationRow` draws its words at fixed sizes (13, 11 and 12 pt, UserProfileSummaryView.swift:232,
            // 236, 248) that do not grow with the phone's text size.
            IosFixedTextSize { Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).testTag("$tag.qualification.${row.id}"), verticalAlignment = Alignment.CenterVertically) {
                IconChip(Icons.Rounded.School, PPInk.Amber, PPInk.AmberTint)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val text = when {
                        row.expiry == null -> stringResource(R.string.person_no_expiry)
                        row.tone == "expired" -> stringResource(R.string.person_expired, row.expiry)
                        else -> stringResource(R.string.person_expires, row.expiry)
                    }
                    val (fg, bg) = when (row.tone) {
                        "expired" -> PPInk.Red to PPInk.RedTint
                        "expiringSoon" -> PPInk.Amber to PPInk.AmberTint
                        else -> PPInk.Ink2 to PPInk.SlateTint
                    }
                    Pill(text, fg, Modifier.testTag("$tag.qualificationExpiry"), background = bg, maxLines = Int.MAX_VALUE, shape = CircleShape) // no line limit (UserProfileSummaryView.swift:235–240)
                }
                // iOS `qualificationRow` (UserProfileSummaryView.swift:223–257): "View certificate" beside the name and
                // expiry, the name at most two lines (`lineLimit(2)`, :234).
                val url = row.certificateUrl
                if (url != null) {
                    Text(
                        stringResource(R.string.person_view_certificate),
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Blue,
                        modifier = Modifier.clickable(role = Role.Button) { onOpen(url) }.padding(6.dp).testTag("$tag.viewCertificate"),
                    )
                } else {
                    Text(stringResource(R.string.person_no_certificate), fontSize = 11.sp, color = PPInk.Ink2)
                }
            } }
        }
    }
}

/** iOS `ManageUserCard`: white, radius 18, 0.5 pt border. */
@Composable
private fun ProfileCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp).fillMaxWidth().clip(shape).background(PPInk.Card).border(0.5.dp, PPInk.Line, shape), content = content)
}

/**
 * Text inside drawn at a font scale of 1, so its sp sizes are dp sizes whatever the phone's text size: iOS's fixed point
 * sizes (`.font(.system(size:))`), which never grow with Dynamic Type (as the tab bar's `BarName`). Layout only.
 */
@Composable
private fun IosFixedTextSize(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f), content = content)
}
