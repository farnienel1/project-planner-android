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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.ui.booking.BookingEditNotice
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingHoursEditor
import us.projectplanner.android.ui.booking.BookingLeaveGateHost
import us.projectplanner.android.ui.booking.PendingChangeUi
import us.projectplanner.android.ui.booking.PendingSyncMark
import us.projectplanner.android.ui.dates.DateOverviewCalendar
import us.projectplanner.android.ui.dates.DayPickerBounds
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.components.ppNavyHeader
import us.projectplanner.android.ui.components.ppNavyBackdrop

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
    val dateOverview by viewModel.dateOverview.collectAsStateWithLifecycle()
    val historic by viewModel.historic.collectAsStateWithLifecycle()
    val siteSurvey = stringResource(R.string.overview_site_survey)
    val nav = LocalNavigator.current
    // "Open project →" / "Open small works →" (iOS `openCataloguePage`): Daily Overview closes and the job opens on its
    // tab (iOS posts `openWorkCatalogueDetail`; `HomeView` closes Daily overview, `ContentView` selects the Projects or
    // Small works tab and opens the job there). Navigation only.
    val openJob: (String, String) -> Unit = { id, collection ->
        viewModel.closeDateOverview()
        val tab = if (collection == SMALL_WORKS) MainTab.SmallWorks else MainTab.Projects
        nav.showTab(tab.name, Page(Routes.JOB, mapOf("id" to id, "kind" to collection)))
    }
    Box(Modifier.fillMaxSize()) {
        // While Edit booking or Date Overview is open the day underneath is hidden from TalkBack (they take every touch).
        val covered = editor != null || dateOverview != null
        Box(if (covered) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
            DailyOverviewContent(
                ui,
                onClose = onClose,
                onToday = viewModel::goToToday,
                onBack = { viewModel.shift(-1) },
                onNext = { viewModel.shift(1) },
                onEditRow = { viewModel.openEditor(it, siteSurvey) },
                // Date Overview shows its own notices while it is open.
                notice = notice.takeIf { dateOverview == null },
                onNoticeShown = viewModel::noticeShown,
                onViewByDate = viewModel::openDateOverview,
                onOpenJob = openJob,
                // iOS `showingBookLabour`: Book labour on the day shown (`BookLabourFlowView(bookDate: overviewDate)`).
                onBookLabour = { day -> nav.open(Routes.BOOK_LABOUR, "dayKey" to day) },
            )
        }
        // Date Overview over the day (iOS presents `HistoricDailyOverviewView` as a sheet); Back or Done closes it.
        dateOverview?.let { bounds ->
            Box(if (editor != null) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
                DateOverviewContent(
                    bounds = bounds,
                    ui = historic,
                    onPick = viewModel::pickHistoricDay,
                    onDone = viewModel::closeDateOverview,
                    onEditRow = { viewModel.openEditor(it, siteSurvey, historic = true) },
                    onOpenJob = openJob,
                    notice = notice,
                    onNoticeShown = viewModel::noticeShown,
                )
            }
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
    /** "View by date" and the day caption: open Date Overview (iOS `showingPastBookings = true`). */
    onViewByDate: () -> Unit = {},
    /** A job card's "Open project →" / "Open small works →": the job's id and collection. */
    onOpenJob: (String, String) -> Unit = { _, _ -> },
    /** "Book labour" on the Unbooked labour and Half-day unbooked cards: the day shown. */
    onBookLabour: (String) -> Unit = {},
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
                .ppNavyHeader()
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
                // iOS `topActionsRow`: the "View by date" pill opens Date Overview.
                ViewByDatePill(onViewByDate)
            }
            Spacer(Modifier.height(12.dp))
            DayNavigator(ui, onBack = onBack, onNext = onNext, onPick = onViewByDate)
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
                is OverviewUi.Ready -> OverviewBody(state.view, onEditRow, onOpenJob, onBookLabour = { onBookLabour(state.view.dayKey) })
            }
        }
    }
    // The same outcome host as My Schedule (iOS shows the same words and alerts on both).
    BookingEditNotice(notice, onNoticeShown, tag = "dailyOverview.notice", modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun DayNavigator(ui: OverviewUi, onBack: () -> Unit, onNext: () -> Unit, onPick: () -> Unit) {
    val view = (ui as? OverviewUi.Ready)?.view
    Row(verticalAlignment = Alignment.CenterVertically) {
        NavyCircleButton(R.drawable.ic_chevron_left, stringResource(R.string.overview_previous_day), "dailyOverview.back", onBack)
        // "TODAY · TAP TO CHANGE" and the day open Date Overview (iOS `dateDayNavigatorCard`, `dailyOverview.calendar`).
        Column(
            Modifier.weight(1f).padding(horizontal = 10.dp).heightIn(min = 44.dp)
                .clickable(role = Role.Button, onClick = onPick).testTag("dailyOverview.calendar"),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                stringResource(if (view?.isToday == true) R.string.overview_today_caps else R.string.overview_day_caps),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = PPColor.OnNavySecondary,
                letterSpacing = 1.1.sp,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    view?.dayLabel.orEmpty(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    // iOS: `.title2` rounded bold (DailyOverviewView.swift:362–364).
                    fontFamily = PPFont.Rounded,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).testTag("dailyOverview.dayLabel"),
                )
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = PPColor.OnNavySecondary, modifier = Modifier.size(16.dp))
            }
        }
        NavyCircleButton(R.drawable.ic_chevron_right, stringResource(R.string.overview_next_day), "dailyOverview.chevronRight", onNext)
    }
}

/**
 * Day at a glance (iOS `todayAtAGlanceHeroCard`). [onGlow]: drawn on a bleed-0 backdrop (the fixed-date overview),
 * where the glow can sit behind the words: the muted words use [PPColor.OnGlowSecondary] and the unbooked chip keeps
 * navy under its amber tint, so both stay at 4.5:1 or more (known issue #23).
 */
@Composable
fun GlanceCard(view: OverviewView, modifier: Modifier = Modifier, onGlow: Boolean = false) {
    val muted = if (onGlow) PPColor.OnGlowSecondary else PPColor.OnNavySecondary
    val caption = if (onGlow) PPColor.OnGlowSecondary else PPColor.OnNavyCaption
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(if (view.isToday) R.string.overview_today_at_a_glance else R.string.overview_day_at_a_glance).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = muted,
                    letterSpacing = 1.1.sp,
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${view.labourHoursText}h", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.testTag("dailyOverview.hours"))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        pluralStringResource(R.plurals.overview_people, view.peopleCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = caption,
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
                        .then(if (onGlow) Modifier.background(PPColor.Navy) else Modifier)
                        .background(PPColor.WarningAmber.copy(alpha = 0.14f))
                        .border(0.5.dp, PPColor.WarningAmber.copy(alpha = 0.4f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat(view.standardHoursText, view.standardLabel, caption, Modifier.weight(1f))
            Stat(view.overtimeText ?: "—", stringResource(R.string.overview_overtime), caption, Modifier.weight(1f))
            Stat(view.jobsCount.toString(), pluralStringResource(R.plurals.overview_jobs_active_label, view.jobsCount), caption, Modifier.weight(1f))
        }
        TeamCard(view, Modifier.padding(top = 18.dp))
    }
}

@Composable
private fun Stat(value: String, label: String, labelColour: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        // iOS `PPStat`: `.title` rounded bold (PPHomeComponents.swift:200–202).
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, maxLines = 2)
        Text(label, style = MaterialTheme.typography.labelSmall, color = labelColour)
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
        // A zero count is dimmed to white at 60 % (5.8:1 on the header card), not 40 % (3.5:1): known issue #23.
        Text("$count $label", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = if (count == 0) 0.6f else 0.9f))
    }
}

@Composable
private fun OverviewBody(
    view: OverviewView,
    onEditRow: (String) -> Unit = {},
    onOpenJob: (String, String) -> Unit = { _, _ -> },
    /** "Book labour" (iOS `canBookLabour`: `canScheduleOperatives`); null where the card has none (Date Overview). */
    onBookLabour: (() -> Unit)? = null,
) {
    val bookLabour = onBookLabour?.takeIf { view.canBookLabour }
    if (view.offline || view.fromCache) {
        Text(stringResource(R.string.overview_last_updated), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp).testTag("dailyOverview.lastUpdated"))
    }
    if (view.holidaysMissing) {
        Text(stringResource(R.string.holidays_not_loaded), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp).testTag("dailyOverview.holidaysMissing"))
    }
    if (view.unbookedNames.isNotEmpty()) {
        OverviewCard(Modifier.padding(top = 20.dp).testTag("dailyOverview.unbooked"), border = PPColor.Danger.copy(alpha = 0.35f)) {
            CardHeader(R.drawable.ic_person_question, PPFamily.Alert, stringResource(R.string.overview_unbooked_title), pluralStringResource(R.plurals.overview_unbooked_caption, view.unbookedNames.size)) {
                bookLabour?.let { BookLabourCapsule(PPColor.Danger, "dailyOverview.bookLabour", it) }
            }
            view.unbookedNames.forEach { name ->
                HorizontalDivider()
                PersonLine(name = name, initials = null, subtitle = null, pill = null, family = PPFamily.Alert, icon = R.drawable.ic_person_question)
            }
        }
    }
    if (view.leaveCover.isNotEmpty()) {
        OverviewCard(Modifier.padding(top = 20.dp).testTag("dailyOverview.leaveCover"), border = PPSystem.Orange.copy(alpha = 0.35f)) {
            CardHeader(R.drawable.ic_sun, PPFamily.Trade, stringResource(R.string.overview_leave_cover_title), pluralStringResource(R.plurals.overview_leave_cover_caption, view.leaveCover.size)) {
                bookLabour?.let { BookLabourCapsule(PPSystem.Orange, "dailyOverview.leaveCover.bookLabour", it) }
            }
            view.leaveCover.forEach { row ->
                HorizontalDivider()
                PersonLine(name = row.name, initials = null, subtitle = row.message, pill = null, family = PPFamily.Trade, icon = R.drawable.ic_sun)
            }
        }
    }
    SectionHeader(stringResource(R.string.overview_annual_leave))
    OverviewCard(Modifier.testTag("dailyOverview.annualLeave")) {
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
            OverviewCard(Modifier.padding(bottom = 12.dp)) {
                CardHeader(placeIcon(group.kind), PPFamily.Plan, group.name, pluralStringResource(R.plurals.overview_people_caption, group.rows.size))
                group.rows.forEach { row ->
                    HorizontalDivider()
                    PersonLine(row.name, row.initials, row.subtitle, row.pill, PPFamily.People, tag = "dailyOverview.row.${row.id}", pending = pendingLabel(view, row), change = view.pendingChanges[row.id])
                }
            }
        }
    }
    if (view.siteSurvey.isNotEmpty()) {
        SectionHeader(stringResource(R.string.overview_site_survey))
        OverviewCard {
            view.siteSurvey.forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider()
                PersonLine(row.name, row.initials, row.subtitle, row.pill, PPFamily.People, onClick = editAction(view, row, onEditRow), tag = "dailyOverview.row.${row.id}", pending = pendingLabel(view, row), change = view.pendingChanges[row.id])
            }
        }
    }
    if (view.jobs.isNotEmpty()) {
        SectionHeader(stringResource(R.string.overview_by_project))
        view.jobs.forEach { job ->
            OverviewCard(Modifier.padding(bottom = 12.dp).testTag("dailyOverview.job.${job.key}")) {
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
                        pending = pendingLabel(view, row),
                        change = view.pendingChanges[row.id],
                    )
                }
                // iOS `liveProjectRevampCard`: "Open project →" / "Open small works →" under a loaded job's rows.
                val jobId = job.jobId
                val collection = jobId?.let { view.jobCollections[it] }
                if (jobId != null && collection != null) OpenJobButton(job.isSmallWorks, "dailyOverview.job.${job.key}.open") { onOpenJob(jobId, collection) }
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

// iOS `revampSectionHeader` is `PPSectionHeader` (DailyOverviewView.swift:893): rounded, bold.
@Composable
private fun SectionHeader(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, modifier = Modifier.padding(top = 24.dp, bottom = 10.dp))
}

/**
 * Daily Overview's card (and Date Overview's, around its calendar): the page's surface colour with 22 dp corners and an
 * optional border. Internal so the day picker's screen tests can host the calendar on the card the app draws.
 */
@Composable
internal fun OverviewCard(modifier: Modifier = Modifier, border: Color? = null, content: @Composable () -> Unit) {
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
private fun CardHeader(icon: Int, family: PPFamily, title: String, caption: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(31.dp).clip(RoundedCornerShape(9.dp)).background(family.gradient), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

/** iOS's "Book labour" capsule on the Unbooked labour (red) and Half-day unbooked (orange) cards. */
@Composable
private fun BookLabourCapsule(fill: Color, tag: String, onClick: () -> Unit) {
    Text(
        stringResource(R.string.book_labour_entry),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
        modifier = Modifier.padding(start = 8.dp).clip(CircleShape).background(fill)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 8.dp).testTag(tag),
    )
}

/** The row's Edit booking action when the rulebook lets this person edit it (iOS `isEditable`); null: read only. */
private fun editAction(view: OverviewView, row: PersonRow, onEditRow: (String) -> Unit): (() -> Unit)? =
    if (row.id in view.editableRowIds) ({ onEditRow(row.id) }) else null

/** The row's "Pending sync" words when its booking still has a change on this phone (iOS `PendingSyncIndicator`). */
private fun pendingLabel(view: OverviewView, row: PersonRow): String? =
    view.pendingLabel?.takeIf { row.id in view.pendingRowIds }

/**
 * A person row (iOS: 26 pt circle with initials, 13 pt name, 11 pt detail, the hours pill on the right). With [onClick]
 * it opens Edit booking and shows the chevron. With [pending] it shows the "Pending sync" chip under the detail.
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
    pending: String? = null,
    change: PendingChangeUi? = null,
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
            pending?.let { PendingSyncMark(it, change, tag = "${tag ?: "dailyOverview.row"}.pendingSync") }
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

/** "Open project →" / "Open small works →" (iOS: brand text and arrow on a light brand capsule, 40 pt high). */
@Composable
private fun OpenJobButton(smallWorks: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 14.dp)
            .clip(CircleShape)
            .background(PPColor.Brand.copy(alpha = 0.1f))
            .clickable(role = Role.Button, onClick = onClick)
            .height(40.dp)
            .testTag(tag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(if (smallWorks) R.string.overview_open_small_works else R.string.overview_open_project),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = PPColor.Brand,
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(14.dp))
    }
}

/** iOS `PPOnNavyPill(text: "View by date", symbol: "calendar")`. */
@Composable
private fun ViewByDatePill(onClick: () -> Unit) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(PPColor.OnNavyFill)
            .border(0.5.dp, PPColor.OnNavyStroke, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("dailyOverview.viewByDate"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.overview_view_by_date), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

/**
 * Date Overview (iOS `HistoricDailyOverviewView`): "Date Overview" with Done, the "Select date" calendar a year either
 * side of today ([DateOverviewCalendar], the rulebook's days), then the picked day as Daily Overview shows it, under a
 * caption ("Today" or "Daily overview" over the day) instead of the day picker, as iOS `historicDateCaption`. Rows the
 * rulebook lets this person edit open Edit booking, and loaded jobs show "Open project →", as on the day screen.
 */
@Composable
internal fun DateOverviewContent(
    bounds: DayPickerBounds,
    ui: OverviewUi,
    onPick: (Long) -> Unit,
    onDone: () -> Unit,
    onEditRow: (String) -> Unit = {},
    onOpenJob: (String, String) -> Unit = { _, _ -> },
    notice: BookingEditRouting.Notice? = null,
    onNoticeShown: (Long) -> Unit = {},
) {
    BackHandler(onBack = onDone)
    Box(
        Modifier
            .fillMaxSize()
            // Over Daily Overview: every touch lands here, so nothing underneath is tapped while it is open (a sibling
            // under a hit gets no share of it). Not consumed: a consumed move cancels the tap of every day and button
            // inside (Compose's tap detector checks it), so a tap with any movement did nothing.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent()
                }
            }
            .background(MaterialTheme.colorScheme.background)
            .testTag("dateOverview"),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(64.dp))
                Text(
                    stringResource(R.string.overview_date_overview_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDone, modifier = Modifier.width(64.dp).testTag("dateOverview.done")) {
                    Text(stringResource(R.string.day_picker_done))
                }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                OverviewCard(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp)) {
                    Column(Modifier.padding(vertical = 16.dp)) {
                        Text(
                            stringResource(R.string.overview_select_date),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        DateOverviewCalendar(bounds, onPick, Modifier.testTag("dateOverview.picker"))
                    }
                }
                val view = (ui as? OverviewUi.Ready)?.view
                Column(
                    Modifier
                        .padding(top = 12.dp)
                        .fillMaxWidth()
                        // iOS `PPNavyHeaderBackground(bleed: isHistoric ? 0 : 900)`: a fixed date's navy doesn't reach up.
                        .ppNavyBackdrop()
                        .padding(horizontal = 16.dp)
                        .padding(top = 16.dp, bottom = 32.dp),
                ) {
                    Text(
                        stringResource(if (view?.isToday == true) R.string.overview_historic_today else R.string.overview_historic_daily_overview).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PPColor.OnGlowSecondary,
                        letterSpacing = 1.1.sp,
                    )
                    Text(
                        view?.dayLabel.orEmpty(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        // iOS `PPNavyPageTitle` (DailyOverviewView.swift:342): rounded bold.
                        fontFamily = PPFont.Rounded,
                        color = Color.White,
                        modifier = Modifier.testTag("dateOverview.dayLabel"),
                    )
                    if (view != null) GlanceCard(view, Modifier.padding(top = 18.dp), onGlow = true)
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
                    when (ui) {
                        OverviewUi.Loading -> Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.overview_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OverviewUi.RulesUnavailable -> Text(
                            stringResource(R.string.engine_failed),
                            modifier = Modifier.padding(top = 24.dp).testTag("dateOverview.rulesUnavailable"),
                        )
                        is OverviewUi.Ready -> OverviewBody(ui.view, onEditRow, onOpenJob)
                    }
                }
            }
        }
        BookingEditNotice(notice, onNoticeShown, tag = "dateOverview.notice", modifier = Modifier.align(Alignment.BottomCenter))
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

/** `parseJobDocument`'s collection for a small works job (the job page's `kind`). */
private const val SMALL_WORKS = "smallWorks"
