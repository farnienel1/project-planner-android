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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import us.projectplanner.android.ui.viewer.shareViewerFile
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel

@Composable
fun WeeklyReportScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: WeeklyReportViewModel,
    onClose: () -> Unit,
    onPayrun: () -> Unit = {},
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "weeklyReport.refresh"),
) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, visit) { viewModel.open(session, shared, visit) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val latest by viewModel.ui.collectAsStateWithLifecycle()
    val ui = if (shown == visit) latest else WeeklyReportUi.Loading
    // `canOpenWeeklyReport` false: the page closes (iOS dismisses it).
    LaunchedEffect(ui) { if (ui == WeeklyReportUi.Locked) onClose() }
    WeeklyReportContent(
        ui, onClose = onClose, onPick = viewModel::pick, onCustom = viewModel::pickCustom, onPayrun = onPayrun,
        // Generate and Try again: a read that failed is asked for again at once, or the report would wait for its next turn.
        onGenerate = { refresher.refresh(); viewModel.generate() },
    )
    val made = ((ui as? WeeklyReportUi.Ready)?.generate as? ReportGenerate.Made)?.files
    val context = LocalContext.current
    if (made != null) {
        ReportMadeSheet(
            made,
            onShare = { file -> file.file.exists().also { if (it) shareViewerFile(context, file.file, file.mimeType) } },
            onClose = viewModel::reportClosed,
        )
    }
}

/** Which date picker is open. */
private enum class Picking { None, Start, End }

@Composable
internal fun WeeklyReportContent(ui: WeeklyReportUi, onClose: () -> Unit, onPick: (QuickRange) -> Unit, onCustom: (String, String) -> Unit, onPayrun: () -> Unit = {}, onGenerate: () -> Unit = {}) {
    val state: PageState<WeeklyReportUi.Ready> = when (ui) {
        is WeeklyReportUi.Ready -> PageState.Ready(ui, ui.offline)
        WeeklyReportUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    var picking by rememberSaveable { mutableStateOf(Picking.None) }
    val ready = ui as? WeeklyReportUi.Ready
    // iOS `WeeklyReportOpenShell`'s settle (`canOpenWeeklyReport` asked, the page not shown yet): "Opening weekly report…".
    val opening = stringResource(R.string.report_opening)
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
        stateItems(state, "report", loadingText = opening) { r ->
            item { SectionTitle(stringResource(R.string.report_quick_select), rounded = false) }
            item {
                PPCard(tag = "report.quick") {
                    QuickRow(Icons.Rounded.CalendarMonth, stringResource(R.string.report_this_week), r.thisWeek.text, r.quick == QuickRange.ThisWeek, "report.thisWeek") { onPick(QuickRange.ThisWeek) }
                    RowDivider()
                    QuickRow(Icons.Rounded.History, stringResource(R.string.report_last_week), r.lastWeek.text, r.quick == QuickRange.LastWeek, "report.lastWeek") { onPick(QuickRange.LastWeek) }
                    RowDivider()
                    QuickRow(Icons.AutoMirrored.Rounded.ReceiptLong, stringResource(R.string.report_invoicing_period), r.invoicingPeriod.text, r.quick == QuickRange.Invoicing, "report.invoicing") { onPick(QuickRange.Invoicing) }
                }
            }
            item { SectionTitle(stringResource(R.string.report_custom), rounded = false) }
            item {
                PPCard(tag = "report.custom") {
                    QuickRow(Icons.Rounded.Event, stringResource(R.string.report_start), ScheduleFormat.fullDay(r.selected.startDayKey), false, "report.start") { picking = Picking.Start }
                    RowDivider()
                    QuickRow(Icons.Rounded.DateRange, stringResource(R.string.report_end), ScheduleFormat.fullDay(r.selected.endDayKey), false, "report.end") { picking = Picking.End }
                }
            }
            item { SectionTitle(stringResource(R.string.report_invoicing_card), rounded = false) }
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
            item { SectionTitle(stringResource(R.string.payrun_card), rounded = false) }
            item {
                PPCard(tag = "report.payrunCard") {
                    MenuRow(
                        title = r.payrunLabel ?: stringResource(R.string.payrun_title),
                        icon = Icons.AutoMirrored.Rounded.Assignment,
                        tag = "report.payrunSnapshot",
                        onClick = onPayrun,
                        subtitle = stringResource(R.string.payrun_subtitle),
                        family = PPFamily.Plan,
                        titleWeight = FontWeight.Normal,
                    )
                }
            }
            item { GenerateReportSection(r.selected, r.generate, onGenerate) }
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
        IconTile(icon, PPFamily.Plan)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.detail"))
        }
        if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.testTag("$tag.selected"))
    }
}

/**
 * The day picker of the weekly report and the pay run (known issue #135): the organisation's calendar
 * ([OrganizationDayPickerDialog]; iOS sets `OrganizationRulebookContext.timeZone` on these pickers,
 * `WeeklyReportView.swift` :743/:752). Day keys go in and come out as they are, so no zone moves them. The end picker
 * offers only days on or after [earliestKey] (iOS `in: startDate...`).
 */
@Composable
internal fun DayPicker(initialKey: String, earliestKey: String?, onDismiss: () -> Unit, onPicked: (String) -> Unit, tag: String = "report.picker") {
    OrganizationDayPickerDialog(
        initialKey = initialKey,
        okText = stringResource(R.string.report_ok),
        cancelText = stringResource(R.string.report_cancel),
        onDismiss = onDismiss,
        onPicked = onPicked,
        firstKey = earliestKey,
        okTag = "$tag.ok",
        cancelTag = "$tag.cancel",
        tag = "$tag.calendar",
    )
}
