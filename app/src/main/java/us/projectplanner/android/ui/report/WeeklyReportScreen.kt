package us.projectplanner.android.ui.report

import java.util.UUID
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.automirrored.rounded.Assignment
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.schedule.ScheduleFormat
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.viewer.openViewerFile
import us.projectplanner.android.ui.viewer.shareViewerFile
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import androidx.hilt.navigation.compose.hiltViewModel
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import us.projectplanner.android.rulebook.PaymentRunRow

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
            onOpen = { made -> made.openWith { file, mimeType -> openViewerFile(context, file, mimeType) } },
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
        inlineTitle = true,
        header = { ready?.let { WeeklyReportHeading(it.heading, it.selected) } },
    ) {
        stateItems(state, "report", loadingText = opening, readOnlyOffline = true) { r ->
            item { ReportCardTitle(stringResource(R.string.report_quick_select), Icons.Rounded.Bolt, ReportCyan) }
            item {
                PPCard(tag = "report.quick") {
                    QuickRow(Icons.Rounded.CalendarMonth, stringResource(R.string.report_this_week), r.thisWeek.text, r.quick == QuickRange.ThisWeek, "report.thisWeek") { onPick(QuickRange.ThisWeek) }
                    RowDivider()
                    QuickRow(Icons.Rounded.CalendarMonth, stringResource(R.string.report_last_week), r.lastWeek.text, r.quick == QuickRange.LastWeek, "report.lastWeek") { onPick(QuickRange.LastWeek) }
                    RowDivider()
                    QuickRow(Icons.Rounded.CalendarMonth, stringResource(R.string.report_invoicing_period), r.invoicingPeriod.text, r.quick == QuickRange.Invoicing, "report.invoicing") { onPick(QuickRange.Invoicing) }
                    RowDivider()
                    QuickRow(Icons.Rounded.EditCalendar, stringResource(R.string.report_custom), r.selected.text, r.quick == QuickRange.Custom, "report.custom") { onPick(QuickRange.Custom) }
                    // iOS shows the two days only while Custom range is picked.
                    if (r.quick == QuickRange.Custom) {
                        RowDivider()
                        DayRow(stringResource(R.string.report_start), ScheduleFormat.fullDay(r.selected.startDayKey), "report.start") { picking = Picking.Start }
                        RowDivider()
                        DayRow(stringResource(R.string.report_end), ScheduleFormat.fullDay(r.selected.endDayKey), "report.end") { picking = Picking.End }
                    }
                }
            }
            item { ReportCardTitle(stringResource(R.string.report_invoicing_card), Icons.Rounded.CalendarMonth, PPInk.Blue) }
            item {
                PPCard(tag = "report.invoicingCard") {
                    r.paymentRuns.forEachIndexed { i, row ->
                        if (i > 0) RowDivider(start = 0.dp)
                        PaymentRunLine(row, "report.paymentRun.$i")
                    }
                    if (r.paymentRuns.isNotEmpty()) RowDivider(start = 16.dp)
                    // iOS draws the current period on green (`WeeklyReportColors.greenBg`), and only this part picks the range.
                    Column(
                        Modifier.fillMaxWidth().background(PPInk.GreenTint).clickable(role = Role.Button) { onPick(QuickRange.Invoicing) }
                            .testTag("report.currentPeriod").padding(16.dp),
                    ) {
                        Text(stringResource(R.string.report_current_invoicing), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.GreenText)
                        Text(r.invoicingPeriod.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.padding(top = 4.dp))
                        Text(stringResource(R.string.report_invoicing_hint), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            // RULEBOOK 1.33.0 §7: Payrun Snapshot, under the invoicing period as on iOS (`payrunSnapshotButton`). The page
            // already asked `canOpenWeeklyReport`; the Snapshot asks it again itself.
            item { ReportCardTitle(stringResource(R.string.payrun_card), Icons.AutoMirrored.Rounded.Assignment, ReportCyan) }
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
            item {
                Text(
                    stringResource(R.string.report_calculated_when), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 24.dp, bottom = 8.dp).testTag("report.calculatedWhen"),
                )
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

/** A card's title behind its icon (iOS `reportSectionCard`: footnote semibold, 4 in from the page's 16). */
@Composable
private fun ReportCardTitle(text: String, icon: ImageVector, tint: Color) {
    Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(end = 6.dp).size(16.dp))
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.8.sp),
            fontWeight = FontWeight.SemiBold,
            color = PPInk.Ink2, modifier = Modifier.spokenAsHeading(),
        )
    }
}

/** One payment run of the Invoicing Period card (iOS `invoicingPeriodCard`): nothing to tap. In large text its words go under its name. */
@Composable
private fun PaymentRunLine(row: PaymentRunRow, tag: String) {
    val label = @Composable { Text(row.label, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2) }
    val modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(tag).padding(horizontal = 16.dp, vertical = 10.dp)
    if (LocalDensity.current.fontScale > 1.3f) Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        label()
        Text(row.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
    } else Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        label()
        Text(row.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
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
        // iOS: a pale circle on the choices that are not picked.
        if (selected) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.testTag("$tag.selected"))
        else Box(Modifier.padding(1.dp).size(22.dp).clip(CircleShape).background(PPInk.Line.copy(alpha = 0.4f)).testTag("$tag.notSelected"))
    }
}

/** Start or End of the custom range (iOS `dateRow`): the day in a pill, tapped to choose another. */
@Composable
private fun DayRow(title: String, day: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
        Text(
            day, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.BlueText,
            modifier = Modifier.clip(CircleShape).background(PPInk.Page).padding(horizontal = 12.dp, vertical = 5.dp).testTag("$tag.day"),
        )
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
