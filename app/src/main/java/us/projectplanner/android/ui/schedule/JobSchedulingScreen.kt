package us.projectplanner.android.ui.schedule

import java.util.UUID
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Lock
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

@Composable
fun JobSchedulingScreen(session: Session, shared: SessionDataViewModel, viewModel: JobSchedulingViewModel, jobId: String, kind: String?, onClose: () -> Unit) {
    // This visit of the page (kept across rotation and pages above it, new when the page is opened again).
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, jobId, visit) { viewModel.open(session, shared, jobId, kind, visit) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val latest by viewModel.ui.collectAsStateWithLifecycle()
    // Until this visit has started, the view model may still hold the last visit's grid: never show it.
    val ui = if (shown == visit) latest else JobSchedulingUi.Loading
    JobSchedulingContent(ui, onClose = onClose, onShift = viewModel::shift)
}

@Composable
internal fun JobSchedulingContent(ui: JobSchedulingUi, onClose: () -> Unit, onShift: (Int) -> Unit) {
    val state: PageState<JobSchedulingUi.Ready> = when (ui) {
        is JobSchedulingUi.Ready -> PageState.Ready(ui, ui.offline)
        JobSchedulingUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    val ready = ui as? JobSchedulingUi.Ready
    PPPage(
        title = stringResource(R.string.jobgrid_title),
        tag = "jobgrid",
        onBack = onClose,
        subtitle = ready?.let { listOf(it.jobNumber, it.siteName).filter(String::isNotBlank).joinToString(" · ") },
        header = {
            ready?.let { r ->
                if (r.smallWorks) Text(stringResource(R.string.jobgrid_small_works), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary, modifier = Modifier.padding(top = 4.dp).testTag("jobgrid.smallWorks"))
                Row(Modifier.padding(top = 14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RoundArrow(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.schedule_previous_week), "jobgrid.previousWeek") { onShift(-1) }
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(stringResource(R.string.jobgrid_week_of), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary)
                        Text(ScheduleFormat.range(r.dayKeys.first(), r.dayKeys.last()), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.testTag("jobgrid.week"))
                    }
                    RoundArrow(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.schedule_next_week), "jobgrid.nextWeek") { onShift(1) }
                }
            }
        },
    ) {
        when (ui) {
            JobSchedulingUi.Locked -> item {
                PPCard(tag = "jobgrid.locked") {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconTile(Icons.Rounded.Lock, Color.White, PPFamily.System.bottom)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(stringResource(R.string.jobgrid_locked_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                            Text(stringResource(R.string.jobgrid_locked), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                        }
                    }
                }
            }
            JobSchedulingUi.NotFound -> item { EmptyCard(stringResource(R.string.jobgrid_not_found), "jobgrid.notFound") }
            else -> stateItems(state, "jobgrid") { r ->
                item { DayHeader(r) }
                item { SectionTitle(stringResource(R.string.jobgrid_people)) }
                if (r.people.isEmpty()) item { EmptyCard(stringResource(R.string.jobgrid_empty), "jobgrid.empty") }
                for (row in r.people) item(key = "p-${row.key}") { GridRowCard(row, r.todayKey) }
                if (r.subcontractors.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.jobgrid_subcontractors)) }
                    for (row in r.subcontractors) item(key = "s-${row.key}") { GridRowCard(row, r.todayKey) }
                }
                item { Legend(r.legend) }
                if (r.holidaysMissing) item {
                    Text(stringResource(R.string.holidays_not_loaded), style = MaterialTheme.typography.labelMedium, color = PPInk.Ink3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("jobgrid.holidaysMissing"))
                }
            }
        }
    }
}

@Composable
private fun DayHeader(r: JobSchedulingUi.Ready) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (day in r.dayKeys) {
            Column(Modifier.weight(1f).testTag("jobgrid.day.$day"), horizontalAlignment = Alignment.CenterHorizontally) {
                val colour = if (day == r.todayKey) PPInk.Blue else PPInk.Ink3
                Text(ScheduleFormat.weekday(day), style = MaterialTheme.typography.labelSmall, color = colour)
                Text(ScheduleFormat.dayNumber(day), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colour)
            }
        }
    }
}

@Composable
private fun GridRowCard(row: GridRowUi, todayKey: String) {
    PPCard(tag = "jobgrid.row.${row.key}") {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (row.unresolved) {
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.jobgrid_unresolved), style = MaterialTheme.typography.labelSmall, color = PPInk.Amber, modifier = Modifier.testTag("jobgrid.row.${row.key}.unresolved"))
                }
            }
            Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (tile in row.tiles) Tile(tile, tile.dayKey == todayKey, Modifier.weight(1f).testTag("jobgrid.row.${row.key}.${tile.dayKey}"))
            }
        }
    }
}

/** Colours by the rulebook's tone; every word on the tile is the rulebook's. */
@Composable
private fun Tile(tile: GridTileUi, today: Boolean, modifier: Modifier) {
    val (fill, ink) = when {
        tile.leave != null && tile.tone == null -> PPInk.AmberTint to PPInk.Amber
        tile.tone == null -> (if (ScheduleFormat.isWeekendShade(tile.dayKey)) PPInk.SlateTint else PPInk.Page) to PPInk.Ink3
        tile.tone == "split" -> PPInk.VioletTint to PPInk.Violet
        tile.tone == "overtime" -> PPInk.RedTint to PPInk.Red
        tile.tone == "halfDay" -> PPInk.BlueTint to PPInk.Blue
        tile.tone == "leave" -> PPInk.AmberTint to PPInk.Amber
        else -> PPInk.GreenTint to PPInk.Green
    }
    Column(
        modifier.height(58.dp).clip(RoundedCornerShape(8.dp)).background(fill).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        tile.headline?.let { Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = if (today) FontWeight.ExtraBold else FontWeight.Bold, color = ink, maxLines = 2, textAlign = TextAlign.Center) }
        tile.caption?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1) }
        if (tile.tone == "split") tile.overtimeText?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1) }
        tile.leave?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Amber, maxLines = 1) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(legend: List<String>) {
    FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 14.dp).testTag("jobgrid.legend"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (label in legend) Text(label, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink3)
        Text(stringResource(R.string.jobgrid_leave_requested), style = MaterialTheme.typography.labelMedium, color = PPInk.Ink3)
    }
}
