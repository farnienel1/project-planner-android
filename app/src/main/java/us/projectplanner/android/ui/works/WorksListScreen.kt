package us.projectplanner.android.ui.works

import androidx.annotation.StringRes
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor

/** The two job lists (iOS `WorksDashboardListStyle`): title, subtitle and accent. */
enum class WorksKind(val key: String, @StringRes val title: Int, @StringRes val subtitle: Int, val accent: Color, val tint: Color, val tag: String) {
    Projects("projects", R.string.works_projects_title, R.string.works_projects_subtitle, Color(0xFF0EA97C), Color(0xFFE1F7EF), "projects"),
    SmallWorks("smallWorks", R.string.works_small_works_title, R.string.works_small_works_subtitle, Color(0xFFE07B22), Color(0xFFFCEEE1), "smallWorks"),
}

/** iOS `WorksDashboardPalette`. */
private object Palette {
    val Ink = Color(0xFF0E1726)
    val Ink2 = Color(0xFF46556B)
    val Ink3 = Color(0xFF7A879B)
    val Line = Color(0xFFE2E8F2)
    val Blue = Color(0xFF2563C9)
    val BlueTint = Color(0xFFE6EFFC)
    val Slate = Color(0xFF64748B)
    val SlateTint = Color(0xFFEDF1F6)
}

@Composable
fun WorksListScreen(kind: WorksKind, session: Session, shared: SessionDataViewModel, viewModel: WorksListViewModel) {
    LaunchedEffect(session, kind) { viewModel.open(session, shared, kind.key) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    WorksListContent(kind, ui, onChoose = viewModel::choose, onOpen = { id -> nav.open(Routes.JOB, "id" to id, "kind" to kind.key) })
}

/** The list for one state, with no live data (tests). */
@Composable
internal fun WorksListContent(kind: WorksKind, ui: WorksUi, onChoose: (String) -> Unit, onOpen: (String) -> Unit = {}) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("${kind.tag}.list"),
    ) {
        item { Header(kind, ui, onChoose) }
        when (ui) {
            WorksUi.Loading -> item {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.works_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            WorksUi.RulesUnavailable -> item {
                Text(stringResource(R.string.engine_failed), modifier = Modifier.padding(24.dp).testTag("${kind.tag}.rulesUnavailable"))
            }
            is WorksUi.Ready -> {
                if (ui.offline) item {
                    Text(stringResource(R.string.overview_last_updated), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("${kind.tag}.lastUpdated"))
                }
                val rows = ui.rows
                when {
                    rows == null -> item {
                        Text(stringResource(R.string.works_my_list_loading), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp).testTag("${kind.tag}.myList.loading"))
                    }
                    rows.isEmpty() -> item {
                        Text(
                            if (ui.tab == "mine") ui.myEmptyTitle else stringResource(R.string.works_empty),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(28.dp).testTag("${kind.tag}.empty"),
                        )
                    }
                    else -> items(rows, key = { it.id }) { row ->
                        JobCard(kind, row, ui.showClient, Modifier.padding(horizontal = 16.dp, vertical = 6.5.dp)) { onOpen(row.id) }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
}

@Composable
private fun Header(kind: WorksKind, ui: WorksUi, onChoose: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(PPColor.Navy)
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 24.dp),
    ) {
        Text(stringResource(kind.title), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.testTag("${kind.tag}.title"))
        Text(stringResource(kind.subtitle), style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary)
        val ready = ui as? WorksUi.Ready ?: return@Column
        Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Tile(kind, "active", ready, R.string.works_active, kind.accent, Modifier.weight(1f), onChoose)
            Tile(kind, "upcoming", ready, R.string.works_upcoming, Palette.Blue, Modifier.weight(1f), onChoose)
            Tile(kind, "completed", ready, R.string.works_completed, Palette.Slate, Modifier.weight(1f), onChoose)
        }
        Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (ready.hasMine) Chip(kind, "mine", "${ready.myTabLabel} · ${ready.mineCount ?: "…"}", ready.tab, onChoose)
            Chip(kind, "all", stringResource(R.string.works_chip, stringResource(R.string.works_all), ready.counts["all"] ?: 0), ready.tab, onChoose)
            Chip(kind, "active", stringResource(R.string.works_chip, stringResource(R.string.works_active), ready.counts["active"] ?: 0), ready.tab, onChoose)
            Chip(kind, "upcoming", stringResource(R.string.works_chip, stringResource(R.string.works_upcoming), ready.counts["upcoming"] ?: 0), ready.tab, onChoose)
            Chip(kind, "completed", stringResource(R.string.works_chip, stringResource(R.string.works_completed), ready.counts["completed"] ?: 0), ready.tab, onChoose)
        }
    }
}

/** A status tile (iOS `WorksDashboardStatsRow`): tapping it shows that tab; tapping it again shows All. */
@Composable
private fun Tile(kind: WorksKind, tab: String, ui: WorksUi.Ready, @StringRes label: Int, colour: Color, modifier: Modifier, onChoose: (String) -> Unit) {
    val selected = ui.tab == tab
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(Color.White)
            .then(if (selected) Modifier.border(2.dp, colour, shape) else Modifier)
            .clickable(role = Role.Tab) { onChoose(if (selected) "all" else tab) }
            .testTag("${kind.tag}.tile.$tab"),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(colour))
        Column(Modifier.padding(horizontal = 10.dp, vertical = 13.dp)) {
            Text("${ui.counts[tab] ?: 0}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold, color = colour)
            Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Palette.Ink2, maxLines = 1)
        }
    }
}

@Composable
private fun Chip(kind: WorksKind, tab: String, title: String, selectedTab: String, onChoose: (String) -> Unit) {
    val selected = tab == selectedTab
    Text(
        title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = if (selected) Palette.Ink else Color.White,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) kind.accent else PPColor.OnNavyFill)
            .clickable(role = Role.Tab) { onChoose(tab) }
            .padding(horizontal = 15.dp, vertical = 9.dp)
            .testTag("${kind.tag}.filter.$tab"),
    )
}

/** iOS `WorksDashboardCard`, without the progress ring and the days-left tag (iPhone-only rules, proposal P19). */
@Composable
private fun JobCard(kind: WorksKind, row: WorkRow, showClient: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(Color.White)
            .border(1.dp, Palette.Line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("${kind.tag}.row.${row.id}"),
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(kind.accent))
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.jobNumber, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Palette.Ink, maxLines = 1)
                if (row.type.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        row.type,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = kind.accent,
                        maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(kind.tint).padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }
            Text(row.siteName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showClient) row.client?.let { Meta(it, emphasise = true) }
                row.address?.let { Meta(it, emphasise = false) }
                if (showClient) row.manager?.let { Meta(it, emphasise = true) }
                row.dates?.let { Meta(it, emphasise = false) }
            }
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(1.dp).background(Palette.Line))
            StatusTag(kind, row.status, Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun Meta(text: String, emphasise: Boolean) {
    Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (emphasise) FontWeight.SemiBold else FontWeight.Normal, color = if (emphasise) Palette.Ink2 else Palette.Ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun StatusTag(kind: WorksKind, status: String, modifier: Modifier) {
    val (label, colour, tint) = when (status) {
        "active" -> Triple(R.string.works_active, kind.accent, kind.tint)
        "upcoming" -> Triple(R.string.works_upcoming, Palette.Blue, Palette.BlueTint)
        "inactive" -> Triple(R.string.works_inactive, Palette.Slate, Palette.SlateTint)
        "completed" -> Triple(R.string.works_completed, Palette.Slate, Palette.SlateTint)
        else -> return
    }
    Row(
        modifier.clip(CircleShape).background(tint).padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colour)
    }
}
