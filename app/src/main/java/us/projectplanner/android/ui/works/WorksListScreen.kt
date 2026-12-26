package us.projectplanner.android.ui.works

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.EaseOut
import java.util.Locale
import androidx.compose.runtime.remember
import us.projectplanner.android.ui.components.OnNavyCircleButton
import us.projectplanner.android.ui.components.PPContentSheetTop
import us.projectplanner.android.ui.components.CONTENT_SHEET_CORNER_OVERHANG
import androidx.compose.foundation.text.TextAutoSize
import us.projectplanner.android.ui.components.IosLineLimitShrink
import androidx.compose.ui.platform.LocalView
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.BelowStatusBarNavy
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.feedback.AndroidHaptics
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.ui.text.style.TextAlign
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LastUpdatedLabel
import us.projectplanner.android.ui.theme.PPFamily
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPInkLight
import us.projectplanner.android.ui.components.PPRefreshBox
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.figure
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.components.ppNavyHeader

/** The two job lists (iOS `WorksDashboardListStyle`): title, subtitle and accent. */
enum class WorksKind(
    val key: String,
    @StringRes val title: Int,
    @StringRes val subtitle: Int,
    val tag: String,
    @StringRes val searchPlaceholder: Int,
    @StringRes val noMatch: Int,
    /** iOS `ProgressView("Loading projects...")` (`ProjectsView.swift:342`, `SmallWorksView.swift:350`). */
    @StringRes val loading: Int,
) {
    Projects("projects", R.string.works_projects_title, R.string.works_projects_subtitle, "projects", R.string.works_search_projects, R.string.works_no_match_projects, R.string.works_loading_projects),
    SmallWorks("smallWorks", R.string.works_small_works_title, R.string.works_small_works_subtitle, "smallWorks", R.string.works_search_small_works, R.string.works_no_match_small_works, R.string.works_loading_small_works);

    /** iOS `WorksDashboardListStyle.accent` / `accentTint`: `proj` and `sw`, light or dark with the app's mode. */
    val accent: Color get() = if (this == Projects) WorksPalette.Proj else WorksPalette.Sw
    val tint: Color get() = if (this == Projects) WorksPalette.ProjTint else WorksPalette.SwTint
}

/** iOS `WorksDashboardPalette`: each token with its light and dark value (Settings → Appearance). */
internal object WorksPalette {
    val Ink: Color get() = ppDynamic(Color(0xFF0E1726), Color(0xFFEAF0F8))
    val Ink2: Color get() = ppDynamic(Color(0xFF46556B), Color(0xFFAFBBCE))
    val Ink3: Color get() = ppDynamic(Color(0xFF7A879B), Color(0xFF7E8CA5))
    val Line: Color get() = ppDynamic(Color(0xFFE2E8F2), Color(0xFF24314B))
    val Blue: Color get() = ppDynamic(Color(0xFF2563C9), Color(0xFF4C8BE6))
    val BlueTint: Color get() = ppDynamic(Color(0xFFE6EFFC), Color(0xFF172C4D))
    val Slate: Color get() = ppDynamic(Color(0xFF64748B), Color(0xFF94A3B8))
    val SlateTint: Color get() = ppDynamic(Color(0xFFEDF1F6), Color(0xFF1B2436))
    val Soft2: Color get() = ppDynamic(Color(0xFFE3EAF4), Color(0xFF1E2A44))
    val Proj: Color get() = ppDynamic(Color(0xFF0EA97C), Color(0xFF3BCB98))
    val ProjTint: Color get() = ppDynamic(Color(0xFFE1F7EF), Color(0xFF11322A))
    val Sw: Color get() = ppDynamic(Color(0xFFE07B22), Color(0xFFF59A45))
    val SwTint: Color get() = ppDynamic(Color(0xFFFCEEE1), Color(0xFF3A2512))
    val Amber: Color get() = ppDynamic(Color(0xFFC98400), Color(0xFFF5B93A))
    val AmberTint: Color get() = ppDynamic(Color(0xFFFCF3DA), Color(0xFF3A2C0C))
    val Violet: Color get() = ppDynamic(Color(0xFF7A5BF0), Color(0xFFA78BFF))
    val VioletTint: Color get() = ppDynamic(Color(0xFFEEEAFE), Color(0xFF241C4A))
    val Teal: Color get() = ppDynamic(Color(0xFF12A39A), Color(0xFF34CDBB))
    val TealTint: Color get() = ppDynamic(Color(0xFFE0F5F3), Color(0xFF0E3330))
    val Red: Color get() = ppDynamic(Color(0xFFD3453F), Color(0xFFFF6B6B))
    val RedTint: Color get() = ppDynamic(Color(0xFFFBE8E7), Color(0xFF3D1717))

    /** The rulebook's `jobTypeSwatch` names (iOS `WorksDashboardPalette`): colour and tint. Anything else is slate. */
    fun swatch(name: String): Pair<Color, Color> = when (name) {
        "proj" -> Proj to ProjTint
        "blue" -> Blue to BlueTint
        "teal" -> Teal to TealTint
        "amber" -> Amber to AmberTint
        "violet" -> Violet to VioletTint
        "sw" -> Sw to SwTint
        else -> Slate to SlateTint
    }

    /** `worksCardDeadline`'s tone (iOS chip colours): `ok` proj, `soon` amber, `over` red, `done` slate. */
    fun tone(name: String): Pair<Color, Color> = when (name) {
        "ok" -> Proj to ProjTint
        "soon" -> Amber to AmberTint
        "over" -> Red to RedTint
        else -> Slate to SlateTint
    }
}

/** `permissionLevelOf`'s answer for operative mode, as the session read it. */
private const val OPERATIVE_LEVEL = "operative"

/**
 * What one [visit] of the tab holds: the search field's own text (typing never waits for the rulebook's search answer) and
 * the scroll. [MainTabs][us.projectplanner.android.ui.tabs.MainTabs] saves each tab's state while another is shown, so
 * both are keyed on the visit: a new one starts empty and at the top, as the iPhone builds the screen anew
 * (`ContentView.mainTabContent`); a job page opened and closed again is the same visit and gets them back.
 */
internal class WorksListVisit(typed: MutableState<String>, val listState: LazyListState) {
    var query by typed
}

@Composable
internal fun rememberWorksListVisit(visit: Int): WorksListVisit = key(visit) {
    val typed = rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    remember(typed, listState) { WorksListVisit(typed, listState) }
}

/**
 * A list as a tab. [onBack] goes Home (iOS `goBackToPreviousTab`). [visit] counts the times the open tab changed: a new
 * visit starts on the rulebook's default tab with no search and at the top ([WorksListVisit]). [menuPicks] counts the
 * times a menu row chose this list while it was already open: back to the default tab, the search kept (iOS
 * `ProjectsView` / `SmallWorksView` on `selectTab`).
 */
@Composable
fun WorksListScreen(
    kind: WorksKind,
    session: Session,
    shared: SessionDataViewModel,
    viewModel: WorksListViewModel,
    onBack: (() -> Unit)? = null,
    visit: Int = 0,
    menuPicks: Int = 0,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "${kind.tag}.refresh"),
) {
    LaunchedEffect(session, kind) { viewModel.open(session, shared, kind.key) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val shown = rememberWorksListVisit(visit)
    // The model outlives the tab, so it hears of each visit and drops the last one's tab and search.
    LaunchedEffect(visit, menuPicks) { viewModel.visited(visit, menuPicks, shown.query) }
    // iOS `.refreshable { projectStore.loadData() }`, and Retry: the live reads that failed are asked for again and what is
    // waiting is sent (online only). A listener that works is kept (a restarted one starts with nothing held, known issue #85).
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    WorksListContent(
        kind, ui, onChoose = viewModel::choose, onOpen = { id -> nav.open(Routes.JOB, "id" to id, "kind" to kind.key) },
        query = shown.query, onSearch = { shown.query = it; viewModel.search(it) }, onOpenPicker = viewModel::openPicker,
        refresh = PageRefresh(refreshing) { refresher.refresh() },
        onCreate = { nav.open(Routes.JOB_CREATE, "kind" to kind.key) },
        onBack = onBack,
        listState = shown.listState,
        operativeMode = session.permissionLevel == OPERATIVE_LEVEL,
    )
    sheet?.let { open ->
        MyWorksPickerSheetHost(
            kind, open, (ui as? WorksUi.Ready)?.myTabLabel.orEmpty(),
            PickerActions(
                onToggle = viewModel::togglePick,
                onChip = viewModel::pickerChip,
                onSearch = viewModel::pickerSearch,
                onSave = viewModel::savePicker,
                onCancel = viewModel::closePicker,
            ),
        )
    }
}

/** The list for one state, with no live data (tests). */
@Composable
internal fun WorksListContent(
    kind: WorksKind,
    shown: WorksUi,
    onChoose: (String) -> Unit,
    onOpen: (String) -> Unit = {},
    query: String = (shown as? WorksUi.Ready)?.query.orEmpty(),
    onSearch: (String) -> Unit = {},
    onOpenPicker: () -> Unit = {},
    refresh: PageRefresh? = null,
    onCreate: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    /**
     * An operative's list waits for their bookings too: iOS keeps the header and says "Finding jobs assigned to you..."
     * under it (`isWaitingForVisibilityData`). The tiles, search and chips wait: their counts are not known yet.
     */
    operativeMode: Boolean = false,
) {
    val ui = shown.whileAsking(refresh?.refreshing == true)
    // iOS `showsBlockingLoader`: nothing but the navy bar over the spinner.
    val bare = ui == WorksUi.Loading && !operativeMode
    // One spinner: the page's own while it shows its loading state.
    PPRefreshBox(if (ui == WorksUi.Loading) refresh?.copy(refreshing = false) else refresh, kind.tag, Modifier.fillMaxSize()) {
        BelowStatusBarNavy(Modifier.fillMaxSize()) { LazyColumn(
            Modifier
                .fillMaxSize()
                .background(PPInk.Page)
                .testTag("${kind.tag}.list"),
            state = listState,
        ) {
            item { Header(kind, ui, bare, onChoose, query, onSearch, onOpenPicker, onCreate, onBack) }
            // iOS: 10 above the first card (each card adds its own half of the 13 between two).
            if (!bare) item { Spacer(Modifier.height(4.dp)) }
            when (ui) {
                // The spinner with its words: in the middle of the page, or under an operative's header.
                WorksUi.Loading -> item {
                    Column(
                        (if (bare) Modifier.fillParentMaxHeight(0.75f) else Modifier.padding(vertical = 28.dp)).fillMaxWidth().padding(horizontal = 24.dp).testTag("${kind.tag}.loading"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = PPInk.Ink2)
                        Text(stringResource(if (operativeMode) R.string.works_loading_assigned else kind.loading), style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2, textAlign = TextAlign.Center)
                    }
                }
                WorksUi.RulesUnavailable -> item { RulesUnavailableRow(kind.tag, modifier = Modifier.padding(24.dp)) }
                is WorksUi.Ready -> {
                    // iOS `myListSaveNote`: only while My list is shown.
                    ui.pickerNote?.takeIf { ui.tab == "mine" }?.let { said ->
                        item {
                            val text = when (said) {
                                is PickerNote.PendingSync -> said.label
                                PickerNote.RulesUnavailable -> stringResource(R.string.engine_failed)
                                is PickerNote.Failed -> stringResource(R.string.works_picker_not_saved, said.message)
                                is PickerNote.Refused -> stringResource(R.string.works_picker_not_saved_plain)
                                is PickerNote.ReplayRefused -> said.message?.takeIf { it.isNotBlank() }
                                    ?.let { stringResource(R.string.works_picker_list_not_saved_detail, it) }
                                    ?: stringResource(R.string.works_picker_list_not_saved)
                            }
                            Text(
                                text,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (said is PickerNote.PendingSync) MaterialTheme.colorScheme.onSurfaceVariant else PPInk.RedText,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("${kind.tag}.myList.note"),
                            )
                        }
                    }
                    if (ui.offline) item {
                        LastUpdatedLabel(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("${kind.tag}.lastUpdated"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val rows = ui.rows
                    val unread = ui.unread
                    when {
                        // A read that failed has its own words below (iOS "Couldn’t load projects").
                        unread == NotRead.WAITING -> item { NotReadCard(NotRead.WAITING, kind.tag) }
                        rows == null -> item {
                            // iOS `myListLoadingState`: `ProgressView("Loading your list…")`, centred, 28 above and below.
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 24.dp).testTag("${kind.tag}.myList.loading"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = PPInk.Ink2)
                                Text(stringResource(R.string.works_my_list_loading), color = PPInk.Ink2, textAlign = TextAlign.Center)
                            }
                        }
                        // iOS `emptySearchState`: the tab has jobs but the search keeps none.
                        rows.isEmpty() && ui.tabHasJobs -> item {
                            Column(Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                IconTile(Icons.Rounded.Search, PPFamily.System, size = 44.dp)
                                Text(
                                    stringResource(kind.noMatch),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(top = 12.dp).testTag("${kind.tag}.noMatch"),
                                )
                            }
                        }
                        rows.isEmpty() -> item { WorksEmptyState(kind, ui, onChoose, onOpenPicker, refresh?.onRefresh) }
                        else -> items(rows, key = { it.id }) { row ->
                            JobCard(kind, row, ui.showClient) { onOpen(row.id) }
                        }
                    }
                    item { Spacer(Modifier.height(20.dp)) }
                }
            }
        } }
    }
}

@Composable
private fun Header(
    kind: WorksKind,
    ui: WorksUi,
    /** The bar alone: the list is loading with nothing to show yet. */
    bare: Boolean,
    onChoose: (String) -> Unit,
    query: String,
    onSearch: (String) -> Unit,
    onOpenPicker: () -> Unit,
    onCreate: () -> Unit,
    onBack: (() -> Unit)?,
) {
    // iOS `ppNavyHeader()` with `ppContentSheet()` (ProjectsView.swift:355): the page's rounded top over the navy.
    Column(Modifier.fillMaxWidth().ppNavyHeader(if (bare) 0.dp else CONTENT_SHEET_CORNER_OVERHANG)) {
        HeaderContent(kind, ui, bare, onChoose, query, onSearch, onOpenPicker, onCreate, onBack)
        if (!bare) PPContentSheetTop(kind.tag)
    }
}

@Composable
private fun HeaderContent(
    kind: WorksKind,
    ui: WorksUi,
    /** The bar alone: the list is loading with nothing to show yet. */
    bare: Boolean,
    onChoose: (String) -> Unit,
    query: String,
    onSearch: (String) -> Unit,
    onOpenPicker: () -> Unit,
    onCreate: () -> Unit,
    onBack: (() -> Unit)?,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 6.dp, bottom = if (bare) 6.dp else 20.dp),
    ) {
        // iOS's toolbar (ProjectsView.swift:218–240): the back circle at the start, "+" at the end, 44 tall.
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) OnNavyCircleButton(36.dp, "${kind.tag}.back", onBack)
            Spacer(Modifier.weight(1f))
            // iOS `projects.add` / `smallWorks.add`: the "+" circle, only when `canCreateJob` says so (A40).
            if ((ui as? WorksUi.Ready)?.canCreate == true) {
                OnNavyCircleButton(
                    36.dp, "${kind.tag}.add", onCreate,
                    label = stringResource(if (kind == WorksKind.Projects) R.string.works_add_project else R.string.works_add_small_work),
                    glyph = Icons.Rounded.Add, glyphSize = 20.dp,
                )
            }
        }
        if (bare) return@Column
        // iOS `PPNavyPageTitle` (ProjectsView.swift:368, SmallWorksView.swift:386): `.largeTitle` rounded bold.
        Text(
            stringResource(kind.title),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            fontFamily = PPFont.Rounded,
            color = Color.White,
            modifier = Modifier.semantics { heading() }.testTag("${kind.tag}.title"),
        )
        Text(stringResource(kind.subtitle), style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary)
        val ready = ui as? WorksUi.Ready ?: return@Column
        // iOS `WorksDashboardStatsRow`: Active is always the projects green, on both lists.
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Tile(kind, "active", ready, R.string.works_active, WorksPalette.Proj, WorksPalette.ProjTint, Modifier.weight(1f), onChoose)
            Tile(kind, "upcoming", ready, R.string.works_upcoming, WorksPalette.Blue, WorksPalette.BlueTint, Modifier.weight(1f), onChoose)
            Tile(kind, "completed", ready, R.string.works_completed, WorksPalette.Slate, WorksPalette.SlateTint, Modifier.weight(1f), onChoose)
        }
        SearchField(kind, query, onSearch, Modifier.padding(top = 8.dp)) { FilterMenu(kind, ready, onChoose) }
        Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (ready.hasMine) Chip(kind, "mine", "${ready.myTabLabel} · ${ready.mineCount ?: "…"}", ready.tab, onChoose)
            // iOS: the ⚙ beside My list, while My list is shown, opens the picker (A38).
            if (ready.hasMine && ready.tab == "mine") PickerButton(kind, onOpenPicker)
            Chip(kind, "all", chipText(ready, "all", R.string.works_all), ready.tab, onChoose)
            Chip(kind, "active", chipText(ready, "active", R.string.works_active), ready.tab, onChoose)
            Chip(kind, "upcoming", chipText(ready, "upcoming", R.string.works_upcoming), ready.tab, onChoose)
            Chip(kind, "completed", chipText(ready, "completed", R.string.works_completed), ready.tab, onChoose)
        }
    }
}

/** "Active · 3"; only "Active" while the jobs were not read. */
@Composable
private fun chipText(ui: WorksUi.Ready, tab: String, @StringRes name: Int): String =
    if (ui.unread == null) stringResource(R.string.works_chip, stringResource(name), ui.counts[tab] ?: 0) else stringResource(name)

/**
 * The ⚙ that opens the My list picker ("Choose projects for your list"; iOS `projects.myList.picker`,
 * ProjectsView.swift:188–202): a dark gear on a circle in the card colour, not one of the header's glass circles.
 */
@Composable
private fun PickerButton(kind: WorksKind, onClick: () -> Unit) {
    val label = stringResource(if (kind == WorksKind.Projects) R.string.works_picker_open_projects else R.string.works_picker_open_small_works)
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(PPInk.Card)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("${kind.tag}.myList.picker"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Settings, contentDescription = null, tint = WorksPalette.Ink, modifier = Modifier.size(18.dp))
    }
}

/**
 * A status tile (iOS `WorksDashboardStatsRow`): radius 19, a 4-point rail, the tint and a faint stroke when selected.
 * Tapping it shows that tab; tapping it again shows All. Spoken as iOS: "Active, 3", selected or not, and what a tap does.
 */
@Composable
private fun Tile(kind: WorksKind, tab: String, ui: WorksUi.Ready, @StringRes label: Int, colour: Color, tint: Color, modifier: Modifier, onChoose: (String) -> Unit) {
    val selected = ui.tab == tab
    val shape = RoundedCornerShape(19.dp)
    // iOS `.sensoryFeedback(.selection, trigger: selectionTick)` on the stats row: a selection tick on each tap (not
    // under the Haptics switch on iOS either; the phone's own touch-feedback setting still applies).
    val view = LocalView.current
    val count = figure("${ui.counts[tab] ?: 0}", ui.unread)
    val spoken = "${stringResource(label)}, $count"
    Row(
        modifier
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(if (selected) tint else PPInk.Card)
            .border(1.dp, if (selected) colour.copy(alpha = 0.32f) else WorksPalette.Line, shape)
            .clickable(role = Role.Tab, onClickLabel = stringResource(if (selected) R.string.works_tile_clears else R.string.works_tile_filters)) {
                view.performHapticFeedback(AndroidHaptics.SELECT)
                onChoose(if (selected) "all" else tab)
            }
            .semantics { contentDescription = spoken; this.selected = selected }
            .testTag("${kind.tag}.tile.$tab"),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(colour))
        Column(Modifier.padding(horizontal = 10.dp, vertical = 13.dp)) {
            // iOS `WorksDashboardStatsRow` (owner decision 14 Dec, Q-tiles, match the iPhone; replaces the 11 Nov "wrap"):
            // the count on one line, shrinking to 60 % (`lineLimit(1)`, `minimumScaleFactor(0.6)`, WorksDashboardCard.swift:
            // 227–228), the name on two lines at most, shrinking to 80 % (`lineLimit(2)`, `minimumScaleFactor(0.8)`,
            // :232–233); each then ends in "…" (SwiftUI's default tail truncation).
            Text(
                count, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold, color = PPInk.textFor(colour),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = MaterialTheme.typography.headlineMedium.fontSize * 0.6f,
                    maxFontSize = MaterialTheme.typography.headlineMedium.fontSize,
                ),
                modifier = Modifier.spokenByItsRow(),
            )
            Text(
                // iOS `.subheadline.weight(.semibold)`, 15 pt (WorksDashboardCard.swift:230); the count stays 28 (`headlineMedium`).
                stringResource(label), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), fontWeight = FontWeight.SemiBold, color = WorksPalette.Ink2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                // Shrinks before a word is broken (a split "Complete / d" on a 320 dp phone was CI's finding on #196);
                // that iOS's `minimumScaleFactor` does the same is [Guessing], to be checked on an iPhone.
                autoSize = IosLineLimitShrink(15.sp, minScale = 0.8f),
                modifier = Modifier.spokenByItsRow(),
            )
        }
    }
}

/**
 * The search row's filter menu (iOS `ProjectsView` / `SmallWorksView` `Menu` with
 * `line.3.horizontal.decrease.circle`): the same tabs as the chips, with the rulebook's counts (`worksTabCounts`, and
 * My list's length). Choosing one only picks the tab, as a chip does.
 */
@Composable
private fun FilterMenu(kind: WorksKind, ui: WorksUi.Ready, onChoose: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.works_filter_menu)
    Box {
        // IconButton keeps Android's 48dp touch target around the 24dp icon.
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("${kind.tag}.menu")) {
            Icon(Icons.Rounded.FilterList, contentDescription = label, tint = kind.accent, modifier = Modifier.size(24.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val all = stringResource(R.string.works_all)
            val active = stringResource(R.string.works_active)
            val upcoming = stringResource(R.string.works_upcoming)
            val completed = stringResource(R.string.works_completed)
            val entries = buildList {
                if (ui.hasMine) add("mine" to "${ui.myTabLabel} · ${ui.mineCount ?: "…"}")
                add("all" to "$all · ${figure("${ui.counts["all"] ?: 0}", ui.unread)}")
                add("active" to "$active · ${figure("${ui.counts["active"] ?: 0}", ui.unread)}")
                add("upcoming" to "$upcoming · ${figure("${ui.counts["upcoming"] ?: 0}", ui.unread)}")
                add("completed" to "$completed · ${figure("${ui.counts["completed"] ?: 0}", ui.unread)}")
            }
            entries.forEach { (tab, title) ->
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = { open = false; onChoose(tab) },
                    modifier = Modifier.testTag("${kind.tag}.menu.$tab"),
                )
            }
        }
    }
}

/**
 * iOS `WorksDashboardSearchRow`, with the filter menu at its end. What it keeps is `worksListSearch`'s. iOS's 13 above and
 * below is round the words: round the menu's 48 dp button it made the field half as high again as the iPhone's. The
 * button has 12 of its own round its icon, so 3 more puts the icon at iOS's 15 from the edge.
 */
@Composable
private fun SearchField(kind: WorksKind, query: String, onSearch: (String) -> Unit, modifier: Modifier, trailing: @Composable () -> Unit = {}) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(PPInk.Card)
            .border(1.dp, WorksPalette.Line, shape)
            .testTag("${kind.tag}.searchRow")
            .padding(start = 15.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = WorksPalette.Ink3, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).padding(vertical = 13.dp)) {
            if (query.isEmpty()) Text(stringResource(kind.searchPlaceholder), style = MaterialTheme.typography.bodyLarge, color = WorksPalette.Ink2, maxLines = 1)
            BasicTextField(
                value = query,
                onValueChange = onSearch,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = WorksPalette.Ink),
                cursorBrush = SolidColor(WorksPalette.Ink),
                modifier = Modifier.fillMaxWidth().spokenField(stringResource(kind.searchPlaceholder), query).testTag("${kind.tag}.search"),
            )
        }
        trailing()
    }
}

@Composable
private fun Chip(kind: WorksKind, tab: String, title: String, selectedTab: String, onChoose: (String) -> Unit) {
    val selected = tab == selectedTab
    Text(
        title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        // The selected chip is the accent with dark text in both modes (the header is the same in both).
        color = if (selected) PPInkLight.Ink else Color.White,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) kind.accent else PPColor.OnNavyFill)
            .clickable(role = Role.Tab) { onChoose(tab) }
            .semantics { this.selected = selected }
            .padding(horizontal = 15.dp, vertical = 9.dp)
            .testTag("${kind.tag}.filter.$tab"),
    )
}

/**
 * iOS `WorksDashboardCard`: every value on it is the rulebook's ([WorkRow]); colours map the rulebook's swatch and tone
 * names. Spoken as one line (iOS `accessibilitySummary`). A client's page draws their jobs with it too ([tag] its own).
 */
@Composable
internal fun JobCard(kind: WorksKind, row: WorkRow, showClient: Boolean, tag: String = "${kind.tag}.row.${row.id}", onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    val (typeColour, typeTint) = WorksPalette.swatch(row.swatch)
    val statusWord = statusLabel(row.status)?.let { stringResource(it).lowercase(Locale.UK) }
    val spoken = listOfNotNull(
        row.jobNumber, row.siteName, row.type.takeIf { it.isNotBlank() }, stringResource(R.string.works_spoken_progress, row.progress), row.deadline, statusWord,
    ).joinToString(", ")
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.5.dp)
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .alpha(if (row.status == "completed") 0.72f else 1f)
            // iOS: black 6 %, radius 10, 6 points down.
            .shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = 0.06f), spotColor = Color.Black.copy(alpha = 0.06f))
            .clip(shape)
            .background(PPInk.Card)
            .border(1.dp, WorksPalette.Line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken }
            .testTag(tag),
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(typeColour).testTag("$tag.rail.${row.swatch}"))
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    // iOS `WorksDashboardWrap`: the number and the type chip wrap rather than clip.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(row.jobNumber, style = MaterialTheme.typography.titleLarge, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = WorksPalette.Ink, maxLines = 1, modifier = Modifier.spokenByItsRow().align(Alignment.CenterVertically))
                        if (row.type.isNotBlank()) {
                            Text(
                                row.type,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = PPInk.textFor(typeColour),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.spokenByItsRow().align(Alignment.CenterVertically).clip(RoundedCornerShape(8.dp)).background(typeTint).padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Text(row.siteName, style = MaterialTheme.typography.titleLarge, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = WorksPalette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.spokenByItsRow().padding(top = 5.dp))
                    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (showClient) row.client?.let { Meta(Icons.Rounded.Apartment, it, emphasise = true) }
                        row.address?.let { Meta(Icons.Rounded.LocationOn, it, emphasise = false) }
                        if (showClient) row.manager?.let { Meta(Icons.Rounded.Person, it, emphasise = true) }
                        row.dates?.let { Meta(Icons.Rounded.CalendarToday, it, emphasise = false) }
                    }
                }
                Spacer(Modifier.width(13.dp))
                // iOS: slate when Completed, else the type's colour.
                ProgressRing(row.progress, if (row.status == "completed") WorksPalette.Slate else typeColour, Modifier.testTag("$tag.progress"))
            }
            Box(Modifier.padding(top = 13.dp).fillMaxWidth().height(1.dp).background(WorksPalette.Line))
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.Top) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.deadline?.let { label ->
                        val (colour, tint) = WorksPalette.tone(row.deadlineTone)
                        Tag(label, colour, tint, Modifier.testTag("$tag.deadline.${row.deadlineTone}"))
                    }
                    StatusTag(row.status)
                }
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.works_open), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.textFor(kind.accent), maxLines = 1, modifier = Modifier.spokenByItsRow().padding(top = 5.dp))
            }
        }
    }
}

/**
 * iOS `progressRing`: 74 points, a 7-point track and arc from the top, the percent in the middle (`.title3` heavy, one
 * line, shrinking to half inside 8 of padding). The arc draws itself from 0 once, over 0.4 seconds (iOS `.easeOut`); a
 * phone with animations off shows it at once.
 */
@Composable
private fun ProgressRing(percent: Int, colour: Color, modifier: Modifier) {
    val target = percent.coerceIn(0, 100) / 100f
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(target) { drawn.animateTo(target, tween(400, easing = EaseOut)) }
    Box(modifier.size(74.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 7.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(WorksPalette.Soft2, 0f, 360f, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(stroke))
            if (drawn.value > 0f) {
                drawArc(colour, -90f, 360f * drawn.value, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Text(
            stringResource(R.string.works_progress, percent),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
            fontWeight = FontWeight.ExtraBold,
            color = PPInk.textFor(colour),
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 20.sp),
            modifier = Modifier.spokenByItsRow().padding(8.dp),
        )
    }
}

/** iOS `metaRow`: a 15-point icon in ink3, then the text (ink semibold when emphasised, else ink2). Not in the card's spoken line, as iOS (`accessibilitySummary`). */
@Composable
private fun Meta(icon: ImageVector, text: String, emphasise: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = WorksPalette.Ink3, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (emphasise) FontWeight.SemiBold else FontWeight.Normal, color = if (emphasise) WorksPalette.Ink else WorksPalette.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.spokenByItsRow())
    }
}

/** The words of a rulebook status (`jobWorkStatus`); null for one the card does not know. */
@StringRes
private fun statusLabel(status: String): Int? = when (status) {
    "active" -> R.string.works_active
    "upcoming" -> R.string.works_upcoming
    "inactive" -> R.string.works_inactive
    "completed" -> R.string.works_completed
    else -> null
}

@Composable
private fun StatusTag(status: String) {
    val label = statusLabel(status) ?: return
    // iOS `statusColor`: Active is the projects green on both lists.
    val (colour, tint) = when (status) {
        "active" -> WorksPalette.Proj to WorksPalette.ProjTint
        "upcoming" -> WorksPalette.Blue to WorksPalette.BlueTint
        else -> WorksPalette.Slate to WorksPalette.SlateTint
    }
    Tag(stringResource(label), colour, tint, Modifier)
}

/** iOS `tag`: a dot and a word on a tinted capsule. */
@Composable
private fun Tag(label: String, colour: Color, tint: Color, modifier: Modifier) {
    Row(
        modifier.clip(CircleShape).background(tint).padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.textFor(colour), maxLines = 1, modifier = Modifier.spokenByItsRow())
    }
}

/**
 * iOS `emptyStateView` / `myListEmptyState` (`ProjectsView.swift`, `SmallWorksView.swift`) when the tab shows no job:
 * an icon tile, a title, a message and at most one brand capsule. Which one is display only, from what the list
 * already holds (the rulebook's `worksTabCounts` for "the list has jobs", the failed listeners for a load problem):
 *
 * - My list with jobs in the list: the rulebook's `myWorksEmptyTitle` and `myWorksEmptyActionLabel` (opens the ⚙).
 * - A status tab while the list has jobs: "No projects in this filter" with "Show all projects" (iOS
 *   `isEmptyDueToStatusFilterOnly`, `chooseStatus(nil)`).
 * - An operative no `operatives` row matches while jobs of the kind exist ([WorksUi.Ready.unmatched], the rulebook's
 *   `worksListUnmatchedOperative`, 1.137.0 P330; iOS `isUnmatchedOperativeWithJobs`): its title, message and Retry
 *   (`WORKS_LIST_UNMATCHED_OPERATIVE_TITLE` / `_MESSAGE`, `WORKS_LIST_RETRY_LABEL`), which does what a pull does here.
 *   The icon is iOS's: the load-problem one when the list also failed to load, else the list's own.
 * - A load problem ([WorksUi.Ready.offline]): "Couldn’t load projects" with Retry, which does what a pull does here.
 * - Else "No projects found", with iOS `emptyCreatePrompt` when the person may create one (`canCreateJob`).
 */
@Composable
private fun WorksEmptyState(kind: WorksKind, ui: WorksUi.Ready, onChoose: (String) -> Unit, onOpenPicker: () -> Unit, onRetry: (() -> Unit)?) {
    val projects = kind == WorksKind.Projects
    val listHasJobs = (ui.counts["all"] ?: 0) > 0
    val family = if (projects) PPFamily.Sites else PPFamily.Trade
    when {
        ui.tab == "mine" && listHasJobs -> EmptyState(
            Icons.Rounded.StarOutline, PPFamily.Sites, ui.myEmptyTitle, message = null, tag = kind.tag,
            button = ui.myEmptyAction.takeIf { ui.hasMine && it.isNotEmpty() }, buttonTag = "${kind.tag}.myList.choose", onButton = onOpenPicker,
        )
        ui.tab != "mine" && ui.tab != "all" && listHasJobs -> EmptyState(
            if (projects) Icons.Rounded.Folder else Icons.Rounded.Handyman, family,
            stringResource(if (projects) R.string.works_empty_filter_projects else R.string.works_empty_filter_small_works),
            message = stringResource(R.string.works_empty_filter_message), tag = kind.tag,
            button = stringResource(if (projects) R.string.works_show_all_projects else R.string.works_show_all_small_works),
            buttonTag = if (projects) "projects.showAll" else "smallWorks.showAllSmallWorks", onButton = { onChoose("all") },
        )
        ui.unmatched != null -> EmptyState(
            if (ui.offline) Icons.Rounded.WifiOff else if (projects) Icons.Rounded.Folder else Icons.Rounded.Handyman, family,
            ui.unmatched.title, message = ui.unmatched.message, tag = kind.tag,
            button = onRetry?.let { ui.unmatched.retryLabel }, buttonTag = "${kind.tag}.retry", onButton = { onRetry?.invoke() },
        )
        ui.offline -> EmptyState(
            Icons.Rounded.WifiOff, family,
            stringResource(if (projects) R.string.works_load_failed_projects else R.string.works_load_failed_small_works),
            message = stringResource(R.string.works_load_failed_message), tag = kind.tag,
            button = onRetry?.let { stringResource(R.string.works_retry) }, buttonTag = "${kind.tag}.retry", onButton = { onRetry?.invoke() },
        )
        else -> EmptyState(
            if (projects) Icons.Rounded.Folder else Icons.Rounded.Handyman, family,
            stringResource(if (projects) R.string.works_none_projects else R.string.works_none_small_works),
            message = when {
                !ui.canCreate -> stringResource(R.string.works_empty)
                projects -> stringResource(R.string.works_empty_create_project)
                else -> stringResource(R.string.works_empty_create_small_works)
            },
            tag = kind.tag, button = null, buttonTag = "", onButton = {},
        )
    }
}

/** One empty state: iOS `PPIconTile` (58, lifted), `.title3` rounded semibold, `.subheadline` secondary, a capsule. */
@Composable
private fun EmptyState(
    icon: ImageVector,
    family: PPFamily,
    title: String,
    message: String?,
    tag: String,
    button: String?,
    buttonTag: String,
    onButton: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp).testTag("$tag.emptyState"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        IconTile(icon, family, size = 58.dp, lifted = true)
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            fontFamily = PPFont.Rounded,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().testTag("$tag.empty"),
        )
        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().testTag("$tag.empty.message"),
            )
        }
        button?.let { label ->
            Button(
                onClick = onButton,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
                modifier = Modifier.testTag(buttonTag),
            ) { Text(label, fontWeight = FontWeight.SemiBold) }
        }
    }
}
