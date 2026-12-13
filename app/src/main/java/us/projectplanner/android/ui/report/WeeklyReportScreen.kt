package us.projectplanner.android.ui.report

import java.util.UUID
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.schedule.ScheduleFormat
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun WeeklyReportScreen(session: Session, shared: SessionDataViewModel, viewModel: WeeklyReportViewModel, onClose: () -> Unit, onPayrun: () -> Unit = {}) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, visit) { viewModel.open(session, shared, visit) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val latest by viewModel.ui.collectAsStateWithLifecycle()
    val ui = if (shown == visit) latest else WeeklyReportUi.Loading
    // `canOpenWeeklyReport` false: the page closes (iOS dismisses it).
    LaunchedEffect(ui) { if (ui == WeeklyReportUi.Locked) onClose() }
    WeeklyReportContent(ui, onClose = onClose, onPick = viewModel::pick, onCustom = viewModel::pickCustom, onPayrun = onPayrun)
}

/** Which date picker is open. */
private enum class Picking { None, Start, End }

@Composable
internal fun WeeklyReportContent(ui: WeeklyReportUi, onClose: () -> Unit, onPick: (QuickRange) -> Unit, onCustom: (String, String) -> Unit, onPayrun: () -> Unit = {}) {
    val state: PageState<WeeklyReportUi.Ready> = when (ui) {
        is WeeklyReportUi.Ready -> PageState.Ready(ui, ui.offline)
        WeeklyReportUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    var picking by rememberSaveable { mutableStateOf(Picking.None) }
    var showGenerateNote by rememberSaveable { mutableStateOf(false) }
    val ready = ui as? WeeklyReportUi.Ready
    PPPage(
        title = stringResource(R.string.report_title),
        tag = "report",
        onBack = onClose,
        header = {
            ready?.let {
                Text(
                    it.selected.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier.padding(top = 12.dp).testTag("report.range"),
                )
            }
        },
    ) {
        stateItems(state, "report") { r ->
            item { SectionTitle(stringResource(R.string.report_quick_select)) }
            item {
                PPCard(tag = "report.quick") {
                    QuickRow(Icons.Rounded.CalendarMonth, stringResource(R.string.report_this_week), r.thisWeek.text, r.quick == QuickRange.ThisWeek, "report.thisWeek") { onPick(QuickRange.ThisWeek) }
                    RowDivider()
                    QuickRow(Icons.Rounded.History, stringResource(R.string.report_last_week), r.lastWeek.text, r.quick == QuickRange.LastWeek, "report.lastWeek") { onPick(QuickRange.LastWeek) }
                    RowDivider()
                    QuickRow(Icons.AutoMirrored.Rounded.ReceiptLong, stringResource(R.string.report_invoicing_period), r.invoicingPeriod.text, r.quick == QuickRange.Invoicing, "report.invoicing") { onPick(QuickRange.Invoicing) }
                }
            }
            item { SectionTitle(stringResource(R.string.report_custom)) }
            item {
                PPCard(tag = "report.custom") {
                    QuickRow(Icons.Rounded.Event, stringResource(R.string.report_start), ScheduleFormat.fullDay(r.selected.startDayKey), false, "report.start") { picking = Picking.Start }
                    RowDivider()
                    QuickRow(Icons.Rounded.DateRange, stringResource(R.string.report_end), ScheduleFormat.fullDay(r.selected.endDayKey), false, "report.end") { picking = Picking.End }
                }
            }
            item { SectionTitle(stringResource(R.string.report_invoicing_card)) }
            item {
                PPCard(tag = "report.invoicingCard", onClick = { onPick(QuickRange.Invoicing) }) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.report_current_invoicing), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                        Text(r.invoicingPeriod.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.padding(top = 4.dp))
                        Text(stringResource(R.string.report_invoicing_hint), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            // RULEBOOK 1.33.0 §7: Payrun Snapshot, under the invoicing period as on iOS (`payrunSnapshotButton`). The page
            // already asked `canOpenWeeklyReport`; the Snapshot asks it again itself.
            item { SectionTitle(stringResource(R.string.payrun_card)) }
            item {
                PPCard(tag = "report.payrunCard") {
                    MenuRow(
                        title = r.payrunLabel ?: stringResource(R.string.payrun_title),
                        icon = Icons.AutoMirrored.Rounded.Assignment,
                        tag = "report.payrunSnapshot",
                        onClick = onPayrun,
                        subtitle = stringResource(R.string.payrun_subtitle),
                    )
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                    Button(onClick = { showGenerateNote = true }, modifier = Modifier.fillMaxWidth().testTag("report.generate")) { Text(stringResource(R.string.report_generate)) }
                    if (showGenerateNote) {
                        Text(stringResource(R.string.report_generate_later), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 8.dp).testTag("report.generateLater"))
                    }
                }
            }
        }
    }
    if (ready != null && picking != Picking.None) {
        val startKey = ready.selected.startDayKey
        val endKey = ready.selected.endDayKey
        DayPicker(
            initialKey = if (picking == Picking.Start) startKey else endKey,
            // As iOS: the end picker offers only days on or after the start.
            earliestKey = if (picking == Picking.End) startKey else null,
            onDismiss = { picking = Picking.None },
            onPicked = { key ->
                // A start after the end moves the end with it (iOS `customDateBinding`).
                val (start, end) = if (picking == Picking.Start) WeeklyReportViewModel.customRange(key, endKey) else WeeklyReportViewModel.customRange(startKey, key)
                onCustom(start, end)
                picking = Picking.None
            },
        )
    }
}

@Composable
private fun QuickRow(icon: ImageVector, title: String, detail: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, Color.White, PPFamily.Plan.bottom)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.detail"))
        }
        if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.testTag("$tag.selected"))
    }
}

/**
 * The Material date picker works in UTC midnights; the day key goes in and comes out as that calendar date, so no
 * zone (the phone's or the organisation's) moves it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayPicker(initialKey: String, earliestKey: String?, onDismiss: () -> Unit, onPicked: (String) -> Unit, tag: String = "report.picker") {
    fun millis(key: String?) = key?.let { runCatching { LocalDate.parse(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull() }
    val initial = millis(initialKey)
    val earliest = millis(earliestKey)
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = initial,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = earliest == null || utcTimeMillis >= earliest
            override fun isSelectableYear(year: Int) = earliest == null || year >= Instant.ofEpochMilli(earliest).atZone(ZoneOffset.UTC).year
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { ms -> onPicked(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()) } ?: onDismiss()
            }, modifier = Modifier.testTag("$tag.ok")) { Text(stringResource(R.string.report_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("$tag.cancel")) { Text(stringResource(R.string.report_cancel)) } },
    ) { DatePicker(picker) } // device-zone-ok: Material rings the phone's today (known issue #135); the pick is read back as its UTC midnight
}
