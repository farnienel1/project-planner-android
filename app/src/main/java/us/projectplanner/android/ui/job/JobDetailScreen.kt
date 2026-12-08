package us.projectplanner.android.ui.job

import androidx.annotation.StringRes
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.StatusPill
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor

/** A tile's label and icon (iOS `DetailTile`: SF Symbols stand-ins). */
@StringRes
internal fun JobTile.label(operativeMode: Boolean): Int = when (this) {
    JobTile.Scheduling -> R.string.job_tile_scheduling
    JobTile.Visibility -> R.string.job_tile_view
    JobTile.Tasks -> if (operativeMode) R.string.job_tile_tasks_operative else R.string.job_tile_tasks
    JobTile.Materials -> R.string.job_tile_materials
    JobTile.HealthSafety -> R.string.job_tile_health_safety
    JobTile.Deadlines -> R.string.job_tile_deadlines
    JobTile.SiteAudit -> R.string.job_tile_site_audit
    JobTile.Variations -> R.string.job_tile_variations
}

private fun JobTile.icon(): ImageVector = when (this) {
    JobTile.Scheduling -> Icons.Rounded.CalendarMonth
    JobTile.Visibility -> Icons.Rounded.Visibility
    JobTile.Tasks -> Icons.Rounded.Checklist
    JobTile.Materials -> Icons.Rounded.Inventory2
    JobTile.HealthSafety -> Icons.Rounded.MedicalServices
    JobTile.Deadlines -> Icons.Rounded.Event
    JobTile.SiteAudit -> Icons.Rounded.ContentPaste
    JobTile.Variations -> Icons.Rounded.LibraryAdd
}

/** iOS `tileFamily`: plan blue, sites green, people violet, trade amber, system slate. */
private fun JobTile.colours(): Pair<Color, Color> = when (this) {
    JobTile.Scheduling, JobTile.Deadlines -> PPInk.Blue to PPInk.BlueTint
    JobTile.Tasks, JobTile.HealthSafety -> PPInk.Green to PPInk.GreenTint
    JobTile.Visibility -> PPInk.Violet to PPInk.VioletTint
    JobTile.Materials, JobTile.Variations -> PPInk.Amber to PPInk.AmberTint
    JobTile.SiteAudit -> PPInk.Slate to PPInk.SlateTint
}

@StringRes
internal fun statusLabel(status: String): Int? = when (status) {
    "active" -> R.string.works_active
    "upcoming" -> R.string.works_upcoming
    "completed" -> R.string.works_completed
    "inactive" -> R.string.works_inactive
    else -> null
}

internal fun JobUi.pageState(): PageState<JobUi.Ready> = when (this) {
    JobUi.Loading -> PageState.Loading
    JobUi.RulesUnavailable, JobUi.NotFound -> PageState.RulesUnavailable
    is JobUi.Ready -> PageState.Ready(this, offline)
}

@Composable
fun JobDetailScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: JobDetailViewModel,
    jobId: String,
    kind: String,
    onBack: () -> Unit,
    onOpenTile: (JobTile) -> Unit,
    onOpenLocation: () -> Unit,
) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    JobDetailContent(ui, onBack, onOpenTile, onOpenLocation)
}

/** The page for one state, with no live data (tests). */
@Composable
internal fun JobDetailContent(ui: JobUi, onBack: () -> Unit, onOpenTile: (JobTile) -> Unit, onOpenLocation: () -> Unit) {
    val ready = ui as? JobUi.Ready
    val title = when {
        ready != null -> ready.jobNumber
        ui == JobUi.NotFound -> stringResource(R.string.job_unavailable)
        else -> stringResource(R.string.job_title_project)
    }
    PPPage(
        title = title,
        tag = "job",
        onBack = onBack,
        subtitle = ready?.siteName?.takeIf { it.isNotBlank() },
        header = { if (ready != null) Hero(ready) },
    ) {
        if (ui == JobUi.NotFound) {
            item { EmptyCard(stringResource(R.string.job_unavailable_body), "job.notFound") }
            return@PPPage
        }
        stateItems(ui.pageState(), "job") { job ->
            item { SectionTitle(stringResource(R.string.job_manage)) }
            item { TileGrid(job, onOpenTile) }
            item { SectionTitle(stringResource(R.string.job_details)) }
            item {
                PPCard(tag = "job.details") {
                    if (!job.operativeMode) {
                        InfoRow(stringResource(R.string.job_client), job.client, tag = "job.details.client")
                        InfoRow(stringResource(R.string.job_manager), job.managers, tag = "job.details.manager")
                    }
                    InfoRow(stringResource(R.string.job_timeline), job.timeline, tag = "job.details.timeline")
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("job.details.description")) {
                        Text(stringResource(R.string.job_description), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink3)
                        Text(
                            job.description ?: stringResource(R.string.job_no_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (job.description == null) PPInk.Ink3 else PPInk.Ink,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    RowDivider(start = 14.dp)
                    MenuRow(
                        title = stringResource(R.string.job_location),
                        subtitle = job.location ?: stringResource(R.string.job_location_hint),
                        icon = Icons.Rounded.LocationOn,
                        tag = "job.location",
                        onClick = onOpenLocation,
                        tint = PPInk.Green,
                        tile = PPInk.GreenTint,
                        titleColor = PPColor.BrandLight,
                    )
                }
            }
        }
    }
}

@Composable
private fun Hero(job: JobUi.Ready) {
    Column(Modifier.padding(top = 10.dp).testTag("job.hero")) {
        job.client?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = PPColor.OnNavyCaption, modifier = Modifier.testTag("job.hero.client")) }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            statusLabel(job.status)?.let { label ->
                StatusPill(stringResource(label), Color.White, PPColor.OnNavyFill, Modifier.testTag("job.hero.status"))
            }
            job.typeLabel?.let { type ->
                Text(
                    type,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.clip(CircleShape).background(PPColor.OnNavyFill).padding(horizontal = 11.dp, vertical = 5.dp).testTag("job.hero.type"),
                )
            }
        }
        Column(Modifier.padding(top = 16.dp).testTag("job.hero.openTasks")) {
            Text("${job.openTasks}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold, color = Color.White)
            Text(
                stringResource(if (job.openTasks == 1) R.string.job_open_task else R.string.job_open_tasks),
                style = MaterialTheme.typography.bodyMedium,
                color = PPColor.OnNavySecondary,
            )
        }
    }
}

@Composable
private fun TileGrid(job: JobUi.Ready, onOpenTile: (JobTile) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        job.tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { tile -> Tile(tile, job.operativeMode, Modifier.weight(1f)) { onOpenTile(tile.tile) } }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(tile: JobTileUi, operativeMode: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val (tint, background) = tile.tile.colours()
    Box(
        modifier.clip(shape).background(PPInk.Card).border(1.dp, PPInk.Line, shape)
            .clickable(role = Role.Button, onClick = onClick).testTag("job.tile.${tile.tile.name}"),
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconTile(tile.tile.icon(), tint, background, size = 40.dp)
            Text(
                stringResource(tile.tile.label(operativeMode)),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = PPInk.Ink,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        val badge = tile.badge
        if (badge != null && badge > 0) {
            Text(
                "$badge",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape)
                    .background(if (tile.danger) PPColor.DangerLight else PPColor.BrandLight)
                    .padding(horizontal = 7.dp, vertical = 2.dp).testTag("job.tile.${tile.tile.name}.badge"),
            )
        }
    }
}

/** The Site Location page (iOS `siteLocationSection`): the address text only, no map yet. */
@Composable
internal fun JobLocationContent(ui: JobUi, onBack: () -> Unit) {
    PPPage(title = stringResource(R.string.job_location), tag = "jobLocation", onBack = onBack) {
        stateItems(ui.pageState(), "jobLocation") { job ->
            item {
                PPCard(tag = "jobLocation.card") {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, tint = PPColor.BrandLight, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.job_site_location), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                    }
                    Text(
                        job.location ?: stringResource(R.string.job_site_location_unavailable),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (job.location == null) PPInk.Ink3 else PPInk.Ink,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 16.dp).testTag("jobLocation.address"),
                    )
                }
            }
        }
    }
}

@Composable
fun JobLocationScreen(session: Session, shared: SessionDataViewModel, viewModel: JobDetailViewModel, jobId: String, kind: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    JobLocationContent(ui, onBack)
}

/** A Manage section Android has not built yet: its name and a line saying so, never a blank. */
@Composable
fun JobSectionNotBuilt(section: JobTile?, onBack: () -> Unit) {
    PPPage(title = section?.let { stringResource(it.label(operativeMode = false)) } ?: "", tag = "jobSection", onBack = onBack) {
        item {
            Text(
                stringResource(R.string.coming_later),
                style = MaterialTheme.typography.bodyLarge,
                color = PPInk.Ink2,
                modifier = Modifier.padding(20.dp).testTag("jobSection.comingLater"),
            )
        }
        item { Spacer(Modifier.height(1.dp)) }
    }
}
