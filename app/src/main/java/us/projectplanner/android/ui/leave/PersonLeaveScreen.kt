package us.projectplanner.android.ui.leave

import androidx.compose.foundation.background
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.WbSunny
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import java.text.DecimalFormat
import us.projectplanner.android.ui.theme.PPFamily

// MARK: A Team person's leave calendar

@Composable
fun PersonLeaveScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: PersonLeaveViewModel,
    personId: String,
    onBack: () -> Unit,
    onReport: (String) -> Unit,
    decisionsViewModel: LeaveDecisionsViewModel = hiltViewModel(key = "personLeave.decisions.$personId"),
) {
    LaunchedEffect(session, personId) { viewModel.open(session, shared, personId) }
    LaunchedEffect(session) { decisionsViewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val decisions = decisionsViewModel.controller.collectAsStateWithLifecycle().value
    val pendingRecords = ((ui as? PageState.Ready)?.value as? PersonLeavePage.Shown)?.pendingRecords
    // Which decisions the month's pending requests offer (`leaveDecisionQueue`; iOS `canDecide(booking)` on the panel).
    LaunchedEffect(decisions, pendingRecords) { if (decisions != null && pendingRecords != null) decisions.check(pendingRecords) }
    val alert = decisions?.alert?.collectAsStateWithLifecycle()?.value
    PersonLeaveContent(
        ui, onBack, onMonth = viewModel::moveMonth, onReport = onReport,
        decisions = decisions?.let { leaveDecisionsBinding(it) },
        done = alert as? LeaveDecisionAlert.Done,
        onDoneShown = { decisions?.alertShown() },
    )
    decisions?.let { LeaveDecisionDialogs(it, toast = true) }
}

/**
 * The page for one state, with no live data (tests). A pending day opens the pending-day panel (Approve / Decline,
 * [decisions]); no booking, changing or adjusting.
 */
@Composable
internal fun PersonLeaveContent(
    ui: PageState<PersonLeavePage>,
    onBack: () -> Unit,
    onMonth: (Int) -> Unit,
    onReport: (String) -> Unit,
    decisions: LeaveDecisionsBinding? = null,
    /** A pending-day decision was saved: iOS's toast, and the panel closes (iOS `selectedDay = nil`). */
    done: LeaveDecisionAlert.Done? = null,
    onDoneShown: () -> Unit = {},
) {
    val shown = (ui as? PageState.Ready)?.value as? PersonLeavePage.Shown
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(done) { if (done != null) selectedDay = null }
    Box(Modifier.fillMaxSize()) {
    PPPage(
        title = shown?.name ?: stringResource(R.string.person_leave_fallback_title),
        tag = "personLeave",
        roundedTitle = true,
        onBack = onBack,
        subtitle = shown?.email,
    ) {
        stateItems(ui, "personLeave") { page ->
            when (page) {
                PersonLeavePage.NotOnTeam -> item { EmptyCard(stringResource(R.string.person_leave_not_on_team), "personLeave.notOnTeam") }
                is PersonLeavePage.Shown -> {
                    // iOS: the balance hero first, under the header (`OperativeAnnualLeaveCalendarView` body).
                    balanceItems(page.balance, BalanceWording.Person, tag = "personLeave")
                    item { SectionTitle(stringResource(R.string.person_leave_calendar_title), rounded = false) }
                    item { Legend() }
                    item { MonthNavigation(page.monthTitle, onMonth, tag = "personLeave.month") }
                    item {
                        // A pending day is a button that opens its panel (iOS `dayActionPanel`); the other panels (book,
                        // change, remove) are not on Android yet.
                        val onDay: ((LeaveDayCell) -> Unit)? = decisions?.let {
                            { cell: LeaveDayCell -> selectedDay = if (cell.dayKey in page.pendingDays && selectedDay != cell.dayKey) cell.dayKey else null }
                        }
                        LeaveCalendar(page.leadingBlanks, page.days, tag = "personLeave", onDay = onDay)
                    }
                    val panel = selectedDay?.let { page.pendingDays[it] }
                    if (panel != null && decisions != null) item { PendingDayPanel(panel, decisions) }
                    if (page.holidaysMissing) item { Notice(stringResource(R.string.holidays_not_counted), "personLeave.holidaysMissing") }
                    item {
                        Text(
                            stringResource(R.string.person_leave_read_only_note), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("personLeave.readOnly"),
                        )
                    }
                    item { SectionTitle(stringResource(R.string.person_leave_records_title), rounded = false) }
                    if (page.records.isEmpty()) {
                        item { EmptyCard(stringResource(R.string.person_leave_records_empty), "personLeave.records.empty") }
                    } else {
                        items(page.records, key = { "record." + it.id }) { LeaveCard(it, "personLeave.record.${it.id}") }
                    }
                    if (page.canOpenReport) {
                        item {
                            PPCard(Modifier.padding(top = 12.dp)) {
                                MenuRow(
                                    title = stringResource(R.string.person_leave_report),
                                    icon = Icons.Rounded.ShowChart,
                                    tag = "personLeave.report",
                                    onClick = { onReport(page.id) },
                                    // iOS `ManageUserAccountActionButton`: a purple tint, not a family tile.
                                    family = null,
                                    tint = PPInk.Violet,
                                    tile = PPInk.VioletTint,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    done?.let { DecisionToast(it, onDoneShown, Modifier.align(Alignment.BottomCenter)) }
    }
}

// MARK: The Annual leave report

@Composable
fun LeaveReportScreen(session: Session, shared: SessionDataViewModel, viewModel: LeaveReportViewModel, userId: String, onBack: () -> Unit) {
    LaunchedEffect(session, userId) { viewModel.open(session, shared, userId) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    LeaveReportContent(ui, onBack, onYear = viewModel::selectYear)
}

private val reportDays = DecimalFormat("0.#")

/** iOS `formatDays`: a whole number, or one decimal place; "day" for exactly one. */
@Composable
private fun daysText(days: Double): String =
    stringResource(if (days == 1.0) R.string.leave_report_day else R.string.leave_report_days, reportDays.format(days))

/** The report for one state, with no live data (tests). Read only: the entitlement editor is not here. */
@Composable
internal fun LeaveReportContent(ui: PageState<LeaveReportPage>, onBack: () -> Unit, onYear: (String) -> Unit) {
    val shown = (ui as? PageState.Ready)?.value as? LeaveReportPage.Shown
    PPPage(
        title = shown?.name ?: stringResource(R.string.leave_report_title),
        tag = "leaveReport",
        roundedTitle = true,
        onBack = onBack,
        subtitle = shown?.email,
        header = {
            if (shown != null) {
                Text(
                    stringResource(R.string.leave_report_title).uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    color = PPColor.OnNavyCaption, modifier = Modifier.padding(top = 10.dp),
                )
                // iOS year pills: newest first; the chosen one white with navy text; `.subheadline` rounded bold with
                // monospaced digits (HolidayReportView.swift:172–175): Nunito's digits are all one width.
                Row(Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    shown.years.forEach { year ->
                        val on = year == shown.selected
                        Text(
                            year.title,
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded,
                            color = if (on) PPColor.Navy else Color.White,
                            modifier = Modifier.height(34.dp).clip(CircleShape).background(if (on) Color.White else PPColor.OnNavyFill)
                                .then(if (on) Modifier else Modifier.border(0.5.dp, PPColor.OnNavyStroke, CircleShape))
                                .clickable(role = Role.Tab) { onYear(year.startDayKey) }
                                .padding(horizontal = 16.dp, vertical = 7.dp)
                                .testTag("leaveReport.year.${year.startDayKey.take(4)}"),
                        )
                    }
                }
            }
        },
    ) {
        stateItems(ui, "leaveReport") { page ->
            when (page) {
                LeaveReportPage.NotOnTeam -> item { EmptyCard(stringResource(R.string.leave_report_not_on_team), "leaveReport.notOnTeam") }
                is LeaveReportPage.Shown -> {
                    val yearTitle = page.selected?.title
                    if (page.holidaysMissing) item { Notice(stringResource(R.string.holidays_not_counted), "leaveReport.holidaysMissing") }
                    item { GroupTitle(stringResource(R.string.leave_report_summary)) }
                    item {
                        PPCard(tag = "leaveReport.summary") {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconTile(Icons.Rounded.WbSunny, PPFamily.Plan, size = 38.dp)
                                Spacer(Modifier.width(13.dp))
                                Text(
                                    stringResource(R.string.leave_report_total, daysText(page.totalDays), yearTitle ?: "—"),
                                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                                    modifier = Modifier.testTag("leaveReport.total"),
                                )
                            }
                        }
                    }
                    item { GroupTitle(stringResource(R.string.leave_report_list)) }
                    if (page.rows.isEmpty()) {
                        item {
                            PPCard(tag = "leaveReport.empty") {
                                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    IconTile(Icons.Rounded.CalendarMonth, PPFamily.System, size = 31.dp)
                                    Spacer(Modifier.width(13.dp))
                                    Text(
                                        stringResource(R.string.leave_report_empty, yearTitle ?: stringResource(R.string.leave_report_this_year)),
                                        style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                                    )
                                }
                            }
                        }
                    } else {
                        items(page.rows, key = { "row." + it.id }) { row ->
                            PPCard(tag = "leaveReport.row.${row.id}") {
                                Row(Modifier.defaultMinSize(minHeight = 54.dp).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                    IconTile(Icons.Rounded.WbSunny, PPFamily.Plan, size = 31.dp)
                                    Spacer(Modifier.width(13.dp))
                                    Column {
                                        Text(row.dates, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
                                        Text(daysText(row.days), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
