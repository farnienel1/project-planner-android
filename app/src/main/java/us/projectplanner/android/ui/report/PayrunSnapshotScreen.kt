package us.projectplanner.android.ui.report

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.PayrunSnapshotRow
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.PayrunCell
import us.projectplanner.android.ui.components.BesideOrUnder
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LastUpdatedLabel
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.schedule.ScheduleFormat
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel

@Composable
fun PayrunSnapshotScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: PayrunSnapshotViewModel,
    onClose: () -> Unit,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "payrunSnapshot.refresh"),
    onOpen: (PayrunTarget) -> Unit,
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val asking by refresher.refreshing.collectAsStateWithLifecycle()
    // `canOpenWeeklyReport` false: the page closes, as the Weekly report.
    LaunchedEffect(ui) { if (ui == PayrunSnapshotUiState.Locked) onClose() }
    PayrunSnapshotContent(ui.whileAsking(asking), onClose, { refresher.refresh(viewModel::retry) }, viewModel::pick, viewModel::pickCustom, onOpen)
}

private enum class PayrunPicking { None, Start, End }

/** The page as drawn: look only. Every period, label, tone and link comes from the rulebook. */
@Composable
internal fun PayrunSnapshotContent(
    state: PayrunSnapshotUiState,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onPick: (String) -> Unit,
    onCustom: (String, String) -> Unit,
    onOpen: (PayrunTarget) -> Unit,
) {
    val ready = state as? PayrunSnapshotUiState.Ready
    var picking by rememberSaveable { mutableStateOf(PayrunPicking.None) }
    PPPage(plainBar = true, title = ready?.ui?.label ?: stringResource(R.string.payrun_title), tag = "payrunSnapshot", onBack = onClose, inlineTitle = true) {
        when (state) {
            PayrunSnapshotUiState.Loading, PayrunSnapshotUiState.Locked -> item { LoadingRow("payrunSnapshot") }
            PayrunSnapshotUiState.RulesUnavailable -> item {
                Column(Modifier.padding(24.dp)) {
                    Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("payrunSnapshot.rulesUnavailable"))
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRetry, modifier = Modifier.testTag("payrunSnapshot.retry")) { Text(stringResource(R.string.try_again)) }
                }
            }
            is PayrunSnapshotUiState.Stopped -> item {
                Column(Modifier.padding(24.dp)) {
                    Text(state.message, color = PPInk.RedText, fontWeight = FontWeight.SemiBold, modifier = Modifier.spokenWhenItAppears().testTag("payrunSnapshot.stopped"))
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRetry, modifier = Modifier.testTag("payrunSnapshot.stoppedRetry")) { Text(stringResource(R.string.try_again)) }
                }
            }
            is PayrunSnapshotUiState.Ready -> {
                val ui = state.ui
                if (state.offline) item {
                    LastUpdatedLabel(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("payrunSnapshot.lastUpdated"))
                }
                item { SectionTitle(stringResource(R.string.payrun_period), rounded = false) }
                item {
                    PPCard(tag = "payrunSnapshot.periods") {
                        ui.options.forEachIndexed { i, option ->
                            if (i > 0) RowDivider(start = 50.dp)
                            PeriodRow(option, selected = option.id == ui.kind) { onPick(option.id) }
                        }
                    }
                }
                if (ui.kind == "custom") item {
                    PPCard(tag = "payrunSnapshot.custom") {
                        CustomDayRow(Icons.Rounded.Event, stringResource(R.string.report_start), ScheduleFormat.fullDay(ui.customStart), "payrunSnapshot.custom.start") { picking = PayrunPicking.Start }
                        RowDivider()
                        CustomDayRow(Icons.Rounded.DateRange, stringResource(R.string.report_end), ScheduleFormat.fullDay(ui.customEnd), "payrunSnapshot.custom.end") { picking = PayrunPicking.End }
                    }
                }
                item {
                    Text(ui.note, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp).testTag("payrunSnapshot.periodLabel"))
                }
                if (ui.hasPeriod) {
                    item { SectionTitle(ui.label, rounded = false) }
                    if (ui.waitsForBookings) item { LoadingRow("payrunSnapshot.rows") }
                    else if (ui.rowsFailedMessage != null) item {
                        Column(Modifier.padding(horizontal = 20.dp)) {
                            Text(ui.rowsFailedMessage, color = PPInk.RedText, fontWeight = FontWeight.SemiBold, modifier = Modifier.spokenWhenItAppears().testTag("payrunSnapshot.rowsFailed"))
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = onRetry, modifier = Modifier.testTag("payrunSnapshot.rowsRetry")) { Text(stringResource(R.string.try_again)) }
                        }
                    }
                    else if (ui.rows.isEmpty()) item {
                        Text(ui.emptyMessage, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp).testTag("payrunSnapshot.empty"))
                    }
                    ui.rows.forEach { row ->
                        item(key = row.row.personId) { PersonCard(row, ui.columns, onOpen) }
                    }
                }
            }
        }
    }
    val r = ready?.ui
    if (r != null && picking != PayrunPicking.None) {
        DayPicker(
            initialKey = if (picking == PayrunPicking.Start) r.customStart else r.customEnd,
            // As iOS: the end picker offers only days on or after the start.
            earliestKey = if (picking == PayrunPicking.End) r.customStart else null,
            onDismiss = { picking = PayrunPicking.None },
            onPicked = { key ->
                if (picking == PayrunPicking.Start) onCustom(key, r.customEnd) else onCustom(r.customStart, key)
                picking = PayrunPicking.None
            },
            tag = "payrunSnapshot.picker",
        )
    }
}

/** One period (iOS `PayrunSnapshotPeriodChooser.row`): an unavailable one says why and ignores the tap, never greyed out. */
@Composable
private fun PeriodRow(option: PayrunPeriodOption, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton) { if (option.enabled) onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp).testTag("payrunSnapshot.period.${option.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) PPColor.Brand else PPInk.Ink3,
            modifier = Modifier.size(24.dp).then(if (selected) Modifier.testTag("payrunSnapshot.period.${option.id}.selected") else Modifier),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(option.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            val detail = option.detail ?: if (option.id == "custom") stringResource(R.string.payrun_custom_detail) else null
            detail?.takeIf(String::isNotEmpty)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("payrunSnapshot.period.${option.id}.detail"))
            }
        }
        if (!option.enabled) {
            Text(stringResource(R.string.payrun_not_available), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun CustomDayRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, day: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, PPFamily.Plan)
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
        Text(day, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.day"))
    }
}

/** One person (iOS `PayrunSnapshotRowCard`): name, level and employment, then the four cells in a 2×2 grid. */
@Composable
private fun PersonCard(item: PayrunSnapshotRow, columns: List<String>, onOpen: (PayrunTarget) -> Unit) {
    val row = item.row
    fun title(index: Int) = columns.getOrNull(index).orEmpty()
    PPCard(tag = "payrunSnapshot.row.${row.personId}") {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                IconTile(Icons.Rounded.Person, PPFamily.Plan, size = 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    val name = @Composable {
                        Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("payrunSnapshot.row.${row.personId}.name"))
                    }
                    // Beside the name as on the iPhone; under it where a word of the name would be split (the largest text on a small phone).
                    if (row.active) name() else BesideOrUnder(6.dp) {
                        name()
                        Text(stringResource(R.string.payrun_not_active), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
                    }
                    Text("${row.levelLabel} · ${row.employmentLabel}", style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                    if (row.employmentNote.isNotEmpty()) Text(row.employmentNote, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
                    // RULEBOOK §7: web says it in red under the name; the iPhone has no such note yet.
                    item.unreadNote?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = PPInk.RedText, modifier = Modifier.testTag("payrunSnapshot.row.${row.personId}.unread"))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            CellPair(
                { Cell(title(3), row.timesheet, "timesheet", PayrunSnapshotPresent.target(row.timesheet.link, item.timesheetDocumentId), onOpen, it) },
                { Cell(title(4), row.overtime, "overtime", PayrunSnapshotPresent.target(row.overtime.link, null), onOpen, it) },
            )
            Spacer(Modifier.height(8.dp))
            CellPair(
                { Cell(title(5), row.expenses, "expenses", PayrunSnapshotPresent.target(row.expenses.link, null), onOpen, it) },
                { Cell(title(6), row.priceWork, "priceWork", PayrunSnapshotPresent.target(row.priceWork.link, null), onOpen, it) },
            )
        }
    }
}

/** Two of a person's cells side by side, one under the other at large text so "Awaiting re-sign" is never cut mid-word. */
@Composable
private fun CellPair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.weight(1f))
            second(Modifier.weight(1f))
        }
    }
}

/**
 * The colours of a cell tone (look only, iOS `PayrunSnapshotCellStyle`): good green, warn amber, blocked solid red
 * ([PPInk.RedFill]: white on dark mode's red was 2.9:1).
 * The text and caption are the tone's text variant at full strength, not iOS's 80–85 % caption: at that alpha the
 * caption was 3.5–4.0:1 on its tint, under 4.5:1 (known issue #23).
 */
private data class CellStyle(val fill: Color, val text: Color, val caption: Color)

private fun cellStyle(tone: String) = when (tone) {
    "good" -> CellStyle(PPInk.GreenTint, PPInk.GreenText, PPInk.GreenText)
    "warn" -> CellStyle(PPInk.AmberTint, PPInk.AmberText, PPInk.AmberText)
    "blocked" -> CellStyle(PPInk.RedFill, Color.White, Color.White)
    else -> CellStyle(PPInk.SlateTint, PPInk.Ink, PPInk.Ink2)
}

@Composable
private fun Cell(title: String, cell: PayrunCell, id: String, target: PayrunTarget?, onOpen: (PayrunTarget) -> Unit, modifier: Modifier) {
    val style = cellStyle(cell.tone)
    Column(
        modifier.heightIn(min = 58.dp).clip(RoundedCornerShape(12.dp)).background(style.fill)
            .then(if (target != null) Modifier.clickable(role = Role.Button) { onOpen(target) } else Modifier)
            .padding(10.dp).testTag("payrunSnapshot.cell.$id"),
    ) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = style.caption)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(cell.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = style.text, modifier = Modifier.weight(1f).testTag("payrunSnapshot.cell.$id.label"))
            if (target != null) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = style.caption, modifier = Modifier.size(16.dp))
        }
    }
}
