package us.projectplanner.android.ui.overview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingHoursEditor
import us.projectplanner.android.ui.booking.BookingLeaveGateHost
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

/**
 * Daily Overview, in the iPhone's layout (iOS `DailyOverviewView`): a navy header with the day picker and the day at a
 * glance, then Unbooked labour, Half-day unbooked, Annual leave, Other, Site survey and By project. By project and Site
 * survey rows the rulebook lets this person edit open Edit booking (wave 3 slice 3 part C1); booking new work from here
 * comes with the Book labour screen.
 */
@Composable
fun DailyOverviewScreen(viewModel: DailyOverviewViewModel, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val ui by viewModel.selected.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val siteSurvey = stringResource(R.string.overview_site_survey)
    Box(Modifier.fillMaxSize()) {
        // While Edit booking is open the day underneath is hidden from TalkBack (the editor also takes every touch).
        Box(if (editor != null) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
            DailyOverviewContent(
                ui,
                onClose = onClose,
                onToday = viewModel::goToToday,
                onBack = { viewModel.shift(-1) },
                onNext = { viewModel.shift(1) },
                onEditRow = { viewModel.openEditor(it, siteSurvey) },
                notice = notice,
                onNoticeShown = viewModel::noticeShown,
            )
        }
        // Edit booking over the day (iOS presents it as a sheet); its own back closes it first.
        editor?.let { BookingHoursEditor(it) }
        // "Check these days" after Save, when the booking's slot or times change and they clash with leave (#56).
        BookingLeaveGateHost(viewModel.leaveGate)
    }
}

/** The screen for one state, with no live data (tests and previews). */
@Composable
internal fun DailyOverviewContent(
    ui: OverviewUi,
    onClose: () -> Unit,
    onToday: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onEditRow: (String) -> Unit = {},
    notice: BookingEditRouting.Notice? = null,
    onNoticeShown: (Long) -> Unit = {},
) {
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .testTag("dailyOverview"),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(PPColor.Navy)
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 32.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NavyCircleButton(R.drawable.ic_close, stringResource(R.string.close), "dailyOverview.close", onClose)
                Spacer(Modifier.weight(1f))
                (ui as? OverviewUi.Ready)?.view?.takeUnless { it.isToday }?.let {
                    TextButton(onClick = onToday, modifier = Modifier.testTag("dailyOverview.today")) {
                        Text(stringResource(R.string.overview_today), color = Color.White)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            DayNavigator(ui, onBack = onBack, onNext = onNext)
            when (val state = ui) {
                is OverviewUi.Ready -> GlanceCard(state.view, Modifier.padding(top = 18.dp))
                else -> Unit
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
        ) {
            when (val state = ui) {
                OverviewUi.Loading -> Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.overview_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OverviewUi.RulesUnavailable -> Text(
                    stringResource(R.string.engine_failed),
                    modifier = Modifier.padding(top = 24.dp).testTag("dailyOverview.rulesUnavailable"),
                )
                is OverviewUi.Ready -> OverviewBody(state.view, onEditRow)
            }
        }
    }
    BookingNotice(notice, onNoticeShown, Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * A save or delete's outcome (owner question Q23, suggested: Android has no sounds or haptics yet, so a short message):
 * a snackbar, or iOS's "Booking not deleted" alert for a refused labour delete.
 */
@Composable
private fun BookingNotice(posted: BookingEditRouting.Notice?, onShownId: (Long) -> Unit, modifier: Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val notice = posted?.outcome
    val onShown = { posted?.let { onShownId(it.id) }; Unit }
    val message = (notice as? BookingEditRouting.Outcome.Message)?.let { m ->
        when (m.kind) {
            BookingEditRouting.MessageKind.SAVED -> stringResource(R.string.booking_saved)
            BookingEditRouting.MessageKind.PENDING_SYNC -> stringResource(R.string.booking_pending_sync)
            BookingEditRouting.MessageKind.DELETED -> stringResource(R.string.booking_deleted)
            BookingEditRouting.MessageKind.NOT_ALLOWED -> stringResource(R.string.booking_not_allowed)
            BookingEditRouting.MessageKind.UNREADABLE -> stringResource(R.string.booking_unreadable)
            BookingEditRouting.MessageKind.RULES_UNAVAILABLE -> stringResource(R.string.engine_failed)
            BookingEditRouting.MessageKind.NOT_SAVED -> stringResource(R.string.booking_not_saved)
            BookingEditRouting.MessageKind.TEXT -> m.text ?: stringResource(R.string.booking_not_saved)
        }
    }
    LaunchedEffect(posted) {
        when {
            notice == null -> Unit
            notice is BookingEditRouting.Outcome.Silent -> onShown()
            // Shown first, then cleared: clearing it first would change this effect's key and cancel the snackbar.
            message != null -> {
                snackbar.showSnackbar(message)
                onShown()
            }
        }
    }
    SnackbarHost(snackbar, modifier.padding(16.dp).testTag("dailyOverview.notice"))
    when (notice) {
        is BookingEditRouting.Outcome.NotDeleted -> AlertDialog(
            onDismissRequest = onShown,
            title = { Text(stringResource(R.string.booking_not_deleted)) },
            text = { Text(notice.text ?: stringResource(R.string.booking_not_deleted_fallback)) },
            confirmButton = {
                TextButton(onClick = onShown, modifier = Modifier.testTag("dailyOverview.noticeOK")) { Text(stringResource(R.string.ok)) }
            },
        )
        is BookingEditRouting.Outcome.DeletedWithWarning -> AlertDialog(
            onDismissRequest = onShown,
            title = { Text(stringResource(R.string.booking_deleted)) },
            text = { Text(notice.warning) },
            confirmButton = {
                TextButton(onClick = onShown, modifier = Modifier.testTag("dailyOverview.noticeOK")) { Text(stringResource(R.string.ok)) }
            },
        )
        else -> Unit
    }
}

@Composable
private fun DayNavigator(ui: OverviewUi, onBack: () -> Unit, onNext: () -> Unit) {
    val view = (ui as? OverviewUi.Ready)?.view
    Row(verticalAlignment = Alignment.CenterVertically) {
        NavyCircleButton(R.drawable.ic_chevron_left, stringResource(R.string.overview_previous_day), "dailyOverview.back", onBack)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                stringResource(if (view?.isToday == true) R.string.overview_today_caps else R.string.overview_day_caps),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = PPColor.OnNavySecondary,
                letterSpacing = 1.1.sp,
            )
            Text(
                view?.dayLabel.orEmpty(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("dailyOverview.dayLabel"),
            )
        }
        NavyCircleButton(R.drawable.ic_chevron_right, stringResource(R.string.overview_next_day), "dailyOverview.chevronRight", onNext)
    }
}

/** Day at a glance (iOS `todayAtAGlanceHeroCard`). */
@Composable
fun GlanceCard(view: OverviewView, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(if (view.isToday) R.string.overview_today_at_a_glance else R.string.overview_day_at_a_glance).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = PPColor.OnNavySecondary,
                    letterSpacing = 1.1.sp,
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${hoursText(view.labourHours)}h", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.testTag("dailyOverview.hours"))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        pluralStringResource(R.plurals.overview_people, view.peopleCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PPColor.OnNavyCaption,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }
            if (view.unbookedCount > 0) {
                Text(
                    stringResource(R.string.overview_unbooked_chip, view.unbookedCount),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = PPColor.WarningAmber,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(PPColor.WarningAmber.copy(alpha = 0.14f))
                        .border(0.5.dp, PPColor.WarningAmber.copy(alpha = 0.4f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat(hoursText(view.standardHours), view.standardLabel, Modifier.weight(1f))
            Stat(view.overtimeText ?: "—", stringResource(R.string.overview_overtime), Modifier.weight(1f))
            Stat(view.jobsCount.toString(), pluralStringResource(R.plurals.overview_jobs_active_label, view.jobsCount), Modifier.weight(1f))
        }
        TeamCard(view, Modifier.padding(top = 18.dp))
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2)
        Text(label, style = MaterialTheme.typography.labelSmall, color = PPColor.OnNavyCaption)
    }
}

/** "Where the team is": the location bar and its legend (display only: the bar's widths are the counts' shares). */
@Composable
private fun TeamCard(view: OverviewView, modifier: Modifier = Modifier) {
    val parts = listOf(
        view.officeCount to PPFamily.Plan.top,
        view.wfhCount to PPFamily.Sites.top,
        view.onSiteCount to PPFamily.Trade.top,
        view.unbookedCount to PPColor.WarningAmber.copy(alpha = 0.55f),
    ).filter { it.first > 0 }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PPColor.OnNavyFill)
            .border(0.5.dp, PPColor.OnNavyStroke, RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Row {
            Text(stringResource(R.string.overview_where_team_is), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary, letterSpacing = 1.1.sp)
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.overview_booked_unbooked, view.bookedPeopleCount, view.unbookedCount), style = MaterialTheme.typography.labelSmall, color = PPColor.OnNavyCaption)
        }
        Row(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (parts.isEmpty()) Box(Modifier.fillMaxSize().clip(CircleShape).background(PPColor.OnNavyStroke))
            parts.forEach { (count, colour) -> Box(Modifier.weight(count.toFloat()).fillMaxSize().clip(CircleShape).background(colour)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Legend(view.officeCount, stringResource(R.string.overview_office), PPFamily.Plan.top)
            Legend(view.wfhCount, stringResource(R.string.overview_wfh), PPFamily.Sites.top)
            Legend(view.onSiteCount, stringResource(R.string.overview_on_site), PPFamily.Trade.top)
        }
    }
}

@Composable
private fun Legend(count: Int, label: String, colour: Color) {
    val dim = if (count == 0) 0.45f else 1f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(colour.copy(alpha = dim)))
        Spacer(Modifier.width(5.dp))
        Text("$count $label", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.9f * dim))
    }
}

@Composable
private fun OverviewBody(view: OverviewView, onEditRow: (String) -> Unit = {}) {
    if (view.offline || view.fromCache) {
        Text(stringResource(R.string.overview_last_updated), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp).testTag("dailyOverview.lastUpdated"))
    }
    if (view.holidaysMissing) {
        Text(stringResource(R.string.holidays_not_loaded), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp).testTag("dailyOverview.holidaysMissing"))
    }
    if (view.unbookedNames.isNotEmpty()) {
        Card(Modifier.padding(top = 20.dp).testTag("dailyOverview.unbooked"), border = PPColor.DangerLight.copy(alpha = 0.35f)) {
            CardHeader(R.drawable.ic_person_question, PPFamily.Alert, stringResource(R.string.overview_unbooked_title), pluralStringResource(R.plurals.overview_unbooked_caption, view.unbookedNames.size))
            view.unbookedNames.forEach { name ->
                HorizontalDivider()
                PersonLine(name = name, initials = null, subtitle = null, pill = null, family = PPFamily.Alert, icon = R.drawable.ic_person_question)
            }
        }
    }
    if (view.leaveCover.isNotEmpty()) {
        Card(Modifier.padding(top = 20.dp).testTag("dailyOverview.leaveCover"), border = Color(0xFFFF9500).copy(alpha = 0.35f)) {
            CardHeader(R.drawable.ic_sun, PPFamily.Trade, stringResource(R.string.overview_leave_cover_title), pluralStringResource(R.plurals.overview_leave_cover_caption, view.leaveCover.size))
            view.leaveCover.forEach { row ->
                HorizontalDivider()
                PersonLine(name = row.name, initials = null, subtitle = row.message, pill = null, family = PPFamily.Trade, icon = R.drawable.ic_sun)
            }
        }
    }
    SectionHeader(stringResource(R.string.overview_annual_leave))
    Card(Modifier.testTag("dailyOverview.annualLeave")) {
        val leave = view.leave
        when {
            leave == null -> Text(stringResource(R.string.overview_leave_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp).testTag("dailyOverview.leaveUnavailable"))
            leave.isEmpty() -> Text(stringResource(R.string.overview_no_leave), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp))
        }
        leave.orEmpty().forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            PersonLine(name = row.name ?: stringResource(R.string.overview_unknown_person), initials = null, subtitle = stringResource(R.string.overview_annual_leave_slot, row.slot), pill = null, family = PPFamily.Trade, icon = R.drawable.ic_sun)
        }
    }
    if (view.otherGroups.isNotEmpty()) {
        SectionHeader(stringResource(R.string.overview_other))
        view.otherGroups.forEach { group ->
            Card(Modifier.padding(bottom = 12.dp)) {
                CardHeader(placeIcon(group.kind), PPFamily.Plan, group.name, pluralStringResource(R.plurals.overview_people_caption, group.rows.size))
                group.rows.forEach { row ->
                    HorizontalDivider()
                    PersonLine(row.name, row.initials, row.subtitle, row.pill, PPFamily.People)
                }
            }
        }
    }
    if (view.siteSurvey.isNotEmpty()) {
        SectionHeader(stringResource(R.string.overview_site_survey))
        Card {
            view.siteSurvey.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider()
                PersonLine(row.name, row.initials, row.subtitle, row.pill, PPFamily.People, onClick = editAction(view, row, onEditRow), tag = "dailyOverview.row.${row.id}")
            }
        }
    }
    if (view.jobs.isNotEmpty()) {
        SectionHeader(stringResource(R.string.overview_by_project))
        view.jobs.forEach { job ->
            Card(Modifier.padding(bottom = 12.dp).testTag("dailyOverview.job.${job.key}")) {
                Column(Modifier.padding(14.dp)) {
                    Text("${job.jobNumber} · ${job.siteName}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(job.bookedText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                job.people.forEach { row ->
                    HorizontalDivider()
                    PersonLine(
                        row.name, row.initials, row.subtitle, row.pill,
                        if (row.kind == "subcontractor") PPFamily.Trade else PPFamily.People,
                        onClick = editAction(view, row, onEditRow),
                        tag = "dailyOverview.row.${row.id}",
                    )
                }
            }
        }
    }
    if (view.empty) {
        Text(stringResource(R.string.overview_no_bookings), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 20.dp).testTag("dailyOverview.empty"))
    }
}

private fun placeIcon(kind: String) = when (kind) {
    "office" -> R.drawable.ic_office
    "working_from_home" -> R.drawable.ic_home_work
    else -> R.drawable.ic_place
}

@Composable
private fun SectionHeader(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 24.dp, bottom = 10.dp))
}

@Composable
private fun Card(modifier: Modifier = Modifier, border: Color? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier),
    ) { content() }
}

@Composable
private fun CardHeader(icon: Int, family: PPFamily, title: String, caption: String) {
    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(31.dp).clip(RoundedCornerShape(9.dp)).background(family.gradient), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(13.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The row's Edit booking action when the rulebook lets this person edit it (iOS `isEditable`); null: read only. */
private fun editAction(view: OverviewView, row: PersonRow, onEditRow: (String) -> Unit): (() -> Unit)? =
    if (row.id in view.editableRowIds) ({ onEditRow(row.id) }) else null

/**
 * A person row (iOS: 26 pt circle with initials, 13 pt name, 11 pt detail, the hours pill on the right). With [onClick]
 * it opens Edit booking and shows the chevron.
 */
@Composable
private fun PersonLine(
    name: String,
    initials: String?,
    subtitle: String?,
    pill: String?,
    family: PPFamily,
    icon: Int = R.drawable.ic_place,
    onClick: (() -> Unit)? = null,
    tag: String? = null,
) {
    val tappable = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    val tagged = if (tag != null) Modifier.testTag(tag) else Modifier
    Row(Modifier.fillMaxWidth().then(tagged).then(tappable).padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(family.gradient), contentAlignment = Alignment.Center) {
            // The rulebook's initials when the row has them; otherwise an icon (Kotlin never makes initials up).
            if (initials.isNullOrBlank()) Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
            else Text(initials, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = Color.White)
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        pill?.takeIf { it.isNotBlank() }?.let {
            Text(it, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 4.dp))
        }
        if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun NavyCircleButton(icon: Int, description: String, tag: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp).testTag(tag),
        colors = IconButtonDefaults.iconButtonColors(containerColor = PPColor.OnNavyFill, contentColor = Color.White),
    ) {
        Icon(painterResource(icon), contentDescription = description, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun pluralStringResource(id: Int, count: Int): String = androidx.compose.ui.res.pluralStringResource(id, count, count)
