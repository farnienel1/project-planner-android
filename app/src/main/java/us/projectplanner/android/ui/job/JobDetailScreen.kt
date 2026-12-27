package us.projectplanner.android.ui.job

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import android.widget.Toast
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.HowToReg
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NavyEyebrow
import us.projectplanner.android.ui.components.NavyPill
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.QuickActionGrid
import us.projectplanner.android.ui.components.QuickActionTile
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.spokenTogether
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.ui.map.MapPin
import us.projectplanner.android.ui.map.OsmMap
import us.projectplanner.android.ui.map.OsmMapState
import us.projectplanner.android.ui.map.WithMapTiles
import us.projectplanner.android.ui.map.rememberOsmMapState
import us.projectplanner.android.ui.theme.PPSystem

/** A tile's label and icon (iOS `DetailTile`: SF Symbols stand-ins). */
@StringRes
internal fun JobTile.label(): Int = when (this) {
    JobTile.Scheduling -> R.string.job_tile_scheduling
    JobTile.Visibility -> R.string.job_tile_view
    JobTile.Tasks -> R.string.job_tile_tasks
    JobTile.Materials -> R.string.job_tile_materials
    JobTile.HealthSafety -> R.string.job_tile_health_safety
    JobTile.Deadlines -> R.string.job_tile_deadlines
    JobTile.SiteAudit -> R.string.job_tile_site_audit
    JobTile.Variations -> R.string.job_tile_variations
    JobTile.ActiveUsers -> R.string.job_tile_active_users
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
    JobTile.ActiveUsers -> Icons.Rounded.Groups
}

/** iOS `tileFamily` (`ProjectDetailView.swift:654–662`): the tile's gradient family. */
private fun JobTile.family(): PPFamily = when (this) {
    JobTile.Scheduling, JobTile.Deadlines -> PPFamily.Plan
    JobTile.Tasks, JobTile.HealthSafety -> PPFamily.Sites
    JobTile.Visibility, JobTile.ActiveUsers -> PPFamily.People
    JobTile.Materials, JobTile.Variations -> PPFamily.Trade
    JobTile.SiteAudit -> PPFamily.System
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
    is JobUi.Unread -> PageState.RecordUnread(why)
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
    onEdit: () -> Unit = {},
    /** The section a notice opened this job for (iOS `WorkCatalogueDeepLink.pendingSection`), opened once. */
    startTile: JobTile? = null,
) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    OpenStartTile(ui, startTile, onOpenTile)
    JobDetailContent(ui, onBack, onOpenTile, onOpenLocation, onEdit)
}

/**
 * Opens [tile] once, as soon as the job shows, if this person has that tile (the rulebook's tiles, [JobUi.Ready.tiles];
 * iOS `applyCatalogueDeepLinkFocus` checks the same access). Back then shows the job, and nothing opens again.
 */
@Composable
internal fun OpenStartTile(ui: JobUi, tile: JobTile?, onOpenTile: (JobTile) -> Unit) {
    if (tile == null) return
    var done by rememberSaveable { mutableStateOf(false) }
    val tiles = (ui as? JobUi.Ready)?.tiles
    LaunchedEffect(tiles != null) {
        if (tiles != null && !done) {
            done = true
            if (tiles.any { it.tile == tile }) onOpenTile(tile)
        }
    }
}

/** The page for one state, with no live data (tests). */
@Composable
internal fun JobDetailContent(
    ui: JobUi,
    onBack: () -> Unit,
    onOpenTile: (JobTile) -> Unit,
    onOpenLocation: () -> Unit,
    onEdit: () -> Unit = {},
) {
    val ready = ui as? JobUi.Ready
    // iOS `detailRootTitle`, small in the bar; the job's own number is the header's (`detailHeroCard`).
    val title = when {
        ui == JobUi.NotFound -> stringResource(R.string.job_unavailable)
        ready?.smallWorks == true -> stringResource(R.string.job_title_small_work)
        else -> stringResource(R.string.job_title_project)
    }
    PPPage(
        title = title,
        tag = "job",
        onBack = onBack,
        actions = {
            // iOS `projectDetail.edit`: the bar's "…" circle, only when `canEditJob` says so (A40).
            if (ready?.canEdit == true) {
                val label = stringResource(R.string.job_edit_details)
                Box(
                    Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onEdit)
                        .semantics { contentDescription = label }.testTag("job.edit"),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.MoreHoriz, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp)) }
            }
        },
        header = { if (ready != null) Hero(ready) },
    ) {
        if (ui == JobUi.NotFound) {
            item { JobGone("job.notFound") }
            return@PPPage
        }
        stateItems(ui.pageState(), "job") { job ->
            item { SectionTitle(stringResource(R.string.job_manage)) }
            item { TileGrid(job, onOpenTile) }
            item { SectionTitle(stringResource(R.string.job_details)) }
            item {
                // iOS `detailSummaryCard`: icon rows in the Home families (plan, people, trade, system, sites).
                PPCard(tag = "job.details") {
                    DetailRow(stringResource(R.string.job_client), job.client ?: "—", Icons.Rounded.Apartment, PPFamily.Plan, "job.details.client")
                    RowDivider()
                    // iOS `managerDisplayName`: no manager, no row.
                    job.managers?.let { managers ->
                        DetailRow(stringResource(R.string.job_manager), managers, Icons.Rounded.HowToReg, PPFamily.People, "job.details.manager")
                        RowDivider()
                    }
                    DetailRow(stringResource(R.string.job_timeline), job.timeline ?: "—", Icons.Rounded.CalendarMonth, PPFamily.Trade, "job.details.timeline")
                    RowDivider()
                    DetailRow(
                        stringResource(R.string.job_description),
                        job.description ?: stringResource(R.string.job_no_description),
                        Icons.Rounded.Description,
                        PPFamily.System,
                        "job.details.description",
                        valueColour = if (job.description == null) PPInk.Ink2 else PPInk.Ink,
                        multiline = true,
                    )
                    RowDivider()
                    DetailRow(
                        stringResource(R.string.job_location),
                        job.location ?: stringResource(R.string.job_location_hint),
                        Icons.Rounded.LocationOn,
                        PPFamily.Sites,
                        "job.location",
                        valueColour = PPColor.Brand,
                        onClick = onOpenLocation,
                    )
                }
            }
        }
    }
}

/** iOS `PPDetailRowLabel`: icon tile, a small title over the value, an optional chevron; at least 60 points tall. */
@Composable
private fun DetailRow(
    title: String,
    value: String,
    icon: ImageVector,
    family: PPFamily,
    tag: String,
    valueColour: Color = PPInk.Ink,
    multiline: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = if (multiline) Alignment.Top else Alignment.CenterVertically,
    ) {
        IconTile(icon, family, size = 31.dp)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge,
                color = valueColour,
                maxLines = if (multiline) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (onClick != null) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3)
        }
    }
}

@Composable
private fun Hero(job: JobUi.Ready) {
    Column(Modifier.padding(top = 10.dp).testTag("job.hero")) {
        // iOS `PPNavyPageTitle(eyebrow: client, title: job number, subtitle: site name)`, the status pill beside it.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                job.client?.takeIf { it.isNotBlank() }?.let {
                    NavyEyebrow(it, Modifier.testTag("job.hero.client"))
                }
                val size = MaterialTheme.typography.headlineLarge.fontSize
                Text(
                    job.jobNumber, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White,
                    autoSize = WholeWordsAutoSize(size, minScale = 0.6f, lines = 1), modifier = Modifier.testTag("job.hero.number"),
                )
                job.siteName.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPColor.OnNavySecondary, modifier = Modifier.testTag("job.hero.site"))
                }
            }
            statusLabel(job.status)?.let { label ->
                NavyPill(stringResource(label), Modifier.testTag("job.hero.status"), dot = true)
            }
        }
        job.typeLabel?.let { type ->
            NavyPill(type, Modifier.padding(top = 10.dp).testTag("job.hero.type"))
        }
        ProgressBar(job.progress, Modifier.padding(top = 18.dp).testTag("job.hero.progress"))
        // iOS `detailHeroCard`: "% Complete", days left, open tasks, with hairlines between.
        Row(Modifier.padding(top = 16.dp).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HeroStat(stringResource(R.string.works_progress, job.progress), stringResource(R.string.job_complete), "job.hero.complete", Modifier.weight(1f))
            StatDivider()
            HeroStat(
                job.daysLeft?.toString() ?: "—",
                job.daysLeft?.let { pluralStringResource(R.plurals.job_days_left, it) } ?: job.daysCaption ?: pluralStringResource(R.plurals.job_days_left, 2),
                "job.hero.daysLeft",
                Modifier.weight(1f),
            )
            StatDivider()
            HeroStat(
                job.openTasks?.toString() ?: "—",
                stringResource(if (job.openTasks == 1) R.string.job_open_task else R.string.job_open_tasks),
                "job.hero.openTasks",
                Modifier.weight(1f),
            )
        }
    }
}

/** iOS `PPOnNavyProgressBar`: a 6-point capsule, the glow-to-white fill at least 6 points wide. */
@Composable
private fun ProgressBar(percent: Int, modifier: Modifier) {
    val fraction = percent.coerceIn(0, 100) / 100f
    BoxWithConstraints(modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(PPColor.OnNavyFill)) {
        Box(
            Modifier.width(maxOf(6.dp, maxWidth * fraction)).fillMaxHeight().clip(CircleShape)
                .background(Brush.horizontalGradient(listOf(PPColor.Glow, Color.White))),
        )
    }
}

/** iOS `PPStat`: the value over its caption. */
@Composable
private fun HeroStat(value: String, label: String, tag: String, modifier: Modifier) {
    Column(modifier.spokenTogether().testTag(tag)) {
        // `.title` rounded bold (PPHomeComponents.swift:200–202).
        val size = MaterialTheme.typography.headlineMedium.fontSize
        Text(
            value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White,
            // iOS has no line limit here, so nothing is lost. A third of a small phone is too narrow for "100%" at large
            // text: it shrinks, as the job number above, and never loses its "%".
            maxLines = 1, autoSize = WholeWordsAutoSize(size, minScale = 0.6f, lines = 1),
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = PPColor.OnNavyCaption, maxLines = 2, modifier = Modifier.padding(top = 6.dp))
    }
}

/** iOS `PPStatDivider`: a one-point hairline. */
@Composable
private fun StatDivider() {
    Box(Modifier.width(1.dp).fillMaxHeight().background(PPColor.OnNavyStroke))
}

/** iOS `overviewTiles` (`ProjectDetailView.swift:590–636`): the Manage tiles in Home's quick-action grid, on the page itself. */
@Composable
private fun TileGrid(job: JobUi.Ready, onOpenTile: (JobTile) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(QuickActionGrid.RowSpacing)) {
        job.tiles.chunked(QuickActionGrid.COLUMNS).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(QuickActionGrid.ColumnSpacing)) {
                row.forEach { tile -> Tile(tile, Modifier.weight(1f)) { onOpenTile(tile.tile) } }
                repeat(QuickActionGrid.COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** iOS `PPManageTileLabel` (`PPNavyPageComponents.swift:104–127`): Home's quick-action tile, with a count badge on its icon. */
@Composable
private fun Tile(tile: JobTileUi, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.clickable(role = Role.Button, onClick = onClick).testTag("job.tile.${tile.tile.name}")) {
        QuickActionTile(stringResource(tile.tile.label()), tile.tile.icon(), tile.tile.family()) {
            val badge = tile.badge
            if (badge != null && badge > 0) {
                Text(
                    "$badge",
                    // iOS: `.caption2` bold with figures of one width, at least 20 by 20, ringed in the page's colour, 6 out
                    // from the icon's top right corner.
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp).testTag("job.tile.${tile.tile.name}.badge")
                        .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                        .background(if (tile.danger) PPInk.RedFill else PPInk.BrandFill, CircleShape)
                        .border(2.dp, PPInk.Page, CircleShape)
                        .padding(horizontal = 5.dp)
                        .wrapContentSize(Alignment.Center),
                )
            }
        }
    }
}

/**
 * The Site Location page (iOS `siteLocationSection`): the address (or the pin), and buttons that open the rulebook's
 * map link (`openMapsForProject`, P49: the pin when the job uses one, else the address) in the phone's maps app and in
 * Google Maps (iOS "Apple Maps" / "Google Maps"). With no link (nothing stored, or an address such as "TBC" that
 * `isMappableSiteAddress` refuses) the buttons are hidden. Under them, a still map with the job's pin when it has a
 * [place] on the map (iOS: 200 high, corners 12, `interactionModes: []`, span 0.01).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JobLocationContent(
    ui: JobUi,
    onBack: () -> Unit,
    onOpenActiveUsers: () -> Unit = {},
    place: MapPoint? = null,
    onOpenMaps: (String, Boolean) -> Unit = { _, _ -> },
) {
    // iOS's location page sits on `ProjectWorksRevampColors.canvas` (#F7F8FA light, #12141A dark), not the page grey.
    PPPage(systemBar = true, systemBarPage = PPInk.WorksCanvas, title = stringResource(R.string.job_location), tag = "jobLocation", onBack = onBack) {
        // The job was deleted, or taken from this person, while the page was open: Try again would never bring it back.
        if (ui == JobUi.NotFound) {
            item { JobGone("jobLocation.notFound") }
            return@PPPage
        }
        stateItems(ui.pageState(), "jobLocation") { job ->
            item {
                PPCard(radius = 12.dp, tag = "jobLocation.card") {
                    FlowRow(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.job_site_location), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                        }
                        JobActiveUsersShortcut(job, onOpenActiveUsers)
                    }
                    Text(
                        job.location ?: stringResource(R.string.job_site_location_unavailable),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (job.location == null) PPInk.Ink2 else PPInk.Ink,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = if (job.location == null) 16.dp else 10.dp).testTag("jobLocation.address"),
                    )
                    if (job.location != null && job.mapsUrl == null) Spacer(Modifier.height(6.dp))
                    job.mapsUrl?.let { url ->
                        Row(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MapsButton(stringResource(R.string.job_open_maps), Icons.Rounded.Map, filled = true, tag = "jobLocation.maps") { onOpenMaps(url, false) }
                            MapsButton(stringResource(R.string.job_google_maps), Icons.Rounded.Public, filled = false, tag = "jobLocation.googleMaps") { onOpenMaps(url, true) }
                        }
                    }
                    if (place != null) SmallMap(place, job.siteName.ifEmpty { job.jobNumber })
                }
            }
        }
    }
}

/** The job is no longer there: "Job unavailable" and what to do, on its page and its Location page. */
@Composable
private fun JobGone(tag: String) =
    UnavailableNotice(Icons.Rounded.FolderOpen, stringResource(R.string.job_unavailable), tag, detail = stringResource(R.string.job_unavailable_body))

@Composable
private fun SmallMap(place: MapPoint, name: String) {
    val map = rememberOsmMapState(place) { OsmMapState.MapArea(place, 0.01) }
    OsmMap(
        map, pins = listOf(MapPin("site", place, name, PPSystem.Red)), tag = "jobLocation.map", interactive = false,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 16.dp).fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)),
    )
}

/** iOS's two map buttons: brand fill with white text ([PPInk.BrandFill], 4.6:1+), or a light grey fill with brand text; radius 8. */
@Composable
private fun MapsButton(title: String, icon: ImageVector, filled: Boolean, tag: String, onClick: () -> Unit) {
    val colour = if (filled) Color.White else PPColor.Brand
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (filled) PPInk.BrandFill else PPInk.SlateTint)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colour)
    }
}

/**
 * Opens [url], the rulebook's `openMapsForProject` link, exactly as it answered it (an https Google Maps link): "Maps"
 * hands it to whichever app the phone opens it with, "Google Maps" asks the Google Maps app first and falls back to that.
 * Platform behaviour only; the place and the link are the rulebook's.
 */
internal fun openMaps(context: Context, url: String, google: Boolean) {
    val view = Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val opened = (google && runCatching { context.startActivity(Intent(view).setPackage(GOOGLE_MAPS_PACKAGE)) }.isSuccess) ||
        runCatching { context.startActivity(view) }.isSuccess
    // Never a silent tap: say so when no app on the phone can open maps.
    if (!opened) Toast.makeText(context, R.string.job_maps_unavailable, Toast.LENGTH_SHORT).show()
}

/** The Google Maps app (iOS opens `comgooglemaps://` when it is installed). */
private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

@Composable
fun JobLocationScreen(session: Session, shared: SessionDataViewModel, viewModel: JobDetailViewModel, jobId: String, kind: String, onBack: () -> Unit, onOpenActiveUsers: () -> Unit) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind, withTiles = false) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val place by viewModel.place.collectAsStateWithLifecycle()
    WithMapTiles { JobLocationContent(ui, onBack, onOpenActiveUsers, place) { url, google -> openMaps(context, url, google) } }
}
