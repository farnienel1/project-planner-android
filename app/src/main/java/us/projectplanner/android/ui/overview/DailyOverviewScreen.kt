package us.projectplanner.android.ui.overview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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
import us.projectplanner.android.ui.clients.ClosesWhenLocked
import us.projectplanner.android.ui.components.CONTENT_SHEET_CORNER_OVERHANG
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.PPContentSheetTop
import us.projectplanner.android.ui.components.PageFoot
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.StatusBarNavy
import us.projectplanner.android.ui.components.ppNavyBackdrop
import us.projectplanner.android.ui.components.ppNavyHeader
import us.projectplanner.android.ui.dates.DateOverviewCalendar
import us.projectplanner.android.ui.dates.DayPickerBounds
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.schedule.ScheduleFormat
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

/**
 * Daily Overview, in the iPhone's layout (iOS `DailyOverviewView`): a navy header with the day picker and the day at a
 * glance, then Unbooked labour, Half-day unbooked, Annual leave, Other, Site survey and By project. By project and Site
 * survey rows the rulebook lets this person edit open Edit booking (wave 3 slice 3 part C1); booking new work from here
 * comes with the Book labour screen.
 */
@Composable
fun DailyOverviewScreen(viewModel: DailyOverviewViewModel, onClose: () -> Unit) {
    val canOpen by viewModel.canOpen.collectAsStateWithLifecycle()
    DailyOverviewGate(canOpen, onClose) { OpenDailyOverview(viewModel, onClose) }
}

/**
 * Not synced's "Open day", a notice and a warning open this page for anybody. Whoever may not see it
 * ([DailyOverviewViewModel.canOpen] false: nothing is read for them, so it would load for ever) gets the page closed, as web's
 * (`DailyOverviewScreen.tsx`, `canViewDailyOverview`) and as the other pages the rulebook refuses. While that is worked out
 * ([canOpen] null) the page shows that it is loading.
 */
@Composable
internal fun DailyOverviewGate(canOpen: Boolean?, onClose: () -> Unit, content: @Composable () -> Unit) {
    ClosesWhenLocked(canOpen == false, onClose)
    if (canOpen != false) content()
}

@Composable
private fun OpenDailyOverview(viewModel: DailyOverviewViewModel, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val ui by viewModel.selected.collectAsStateWithLifecycle()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val dateOverview by viewModel.dateOverview.collectAsStateWithLifecycle()
    val historic by viewModel.historic.collectAsStateWithLifecycle()
    val selectedDay by viewModel.selectedDay.collectAsStateWithLifecycle()
    val historicDay by viewModel.historicDay.collectAsStateWithLifecycle()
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
    // iOS `showingBookLabour`: Book labour on the day shown (`BookLabourFlowView(bookDate: overviewDate)`).
    val bookLabour: (String) -> Unit = { day -> nav.open(Routes.BOOK_LABOUR, "dayKey" to day) }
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
                onBookLabour = bookLabour,
                dayKey = selectedDay,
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
                    onBookLabour = bookLabour,
                    dayKey = historicDay,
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
    /** The day the screen is on, for its name while [ui] has none yet ([dayName]). */
    dayKey: String? = null,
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
                .ppNavyHeader(CONTENT_SHEET_CORNER_OVERHANG)
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 20.dp),
        ) {
            // iOS's inline bar title is a fixed 17 pt at every text size.
            val barTitle = with(LocalDensity.current) { 17.dp.toSp() }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.overview_title), fontSize = barTitle, fontWeight = FontWeight.SemiBold, color = Color.White,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("dailyOverview.title"),
                )
                // iOS's trailing "Done", the bar's fixed 17 pt too.
                TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterEnd).testTag("dailyOverview.close")) {
                    Text(stringResource(R.string.done), fontSize = barTitle, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
            DayNavigator(ui, dayKey, onBack = onBack, onNext = onNext, onPick = onViewByDate)
            when (val state = ui) {
                is OverviewUi.Ready -> GlanceCard(state.view, Modifier.padding(top = 18.dp))
                else -> Unit
            }
        }
        PPContentSheetTop("dailyOverview")
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            when (val state = ui) {
                OverviewUi.Loading -> Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.overview_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OverviewUi.RulesUnavailable -> RulesUnavailableRow("dailyOverview", modifier = Modifier.padding(top = 24.dp))
                is OverviewUi.Ready -> OverviewBody(state.view, onEditRow, onOpenJob, onBookLabour = { onBookLabour(state.view.dayKey) })
            }
            PageFoot(28.dp)
        }
    }
    StatusBarNavy()
    // The same outcome host as My Schedule (iOS shows the same words and alerts on both).
    BookingEditNotice(notice, onNoticeShown, tag = "dailyOverview.notice", modifier = Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * The day's name: the rulebook's once the day is in, until then (loading, or no answer) the same day written the same
 * way, as the iPhone's header always names the day it is on. Blank only before any day is known.
 */
private fun dayName(view: OverviewView?, dayKey: String?): String = view?.dayLabel ?: dayKey?.let(ScheduleFormat::completeDay).orEmpty()

@Composable
private fun DayNavigator(ui: OverviewUi, dayKey: String?, onBack: () -> Unit, onNext: () -> Unit, onPick: () -> Unit) {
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
                    dayName(view, dayKey),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    // iOS: `.title2` rounded bold (DailyOverviewView.swift:362–364), one line that shrinks
                    // (`lineLimit(1)`, `minimumScaleFactor(0.7)`, :366–367), then "…". Down to 63 % here, so that
                    // "Wednesday, 9 December 2026" is whole on a phone 360 dp wide, narrower than any iPhone.
                    fontFamily = PPFont.Rounded,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = IosLineLimitShrink(MaterialTheme.typography.headlineSmall.fontSize, minScale = 0.63f),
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
                // iOS `PPOverviewTitle` (DailyOverviewView.swift:413–417): "16h · 3 people", both `.title3` rounded bold.
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    val figure = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)
                    Text("${view.labourHoursText}h", style = figure, color = Color.White, modifier = Modifier.testTag("dailyOverview.hours"))
                    Text(pluralStringResource(R.plurals.overview_people, view.peopleCount), style = figure, color = if (onGlow) caption else Color.White.copy(alpha = 0.6f))
                }
            }
            if (view.unbookedCount > 0) {
                Row(
                    Modifier
                        .clip(CircleShape)
                        .then(if (onGlow) Modifier.background(PPColor.Navy) else Modifier)
                        .background(PPColor.WarningAmber.copy(alpha = 0.14f))
                        .border(0.5.dp, PPColor.WarningAmber.copy(alpha = 0.4f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPColor.WarningAmber, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        stringResource(R.string.overview_unbooked_chip, view.unbookedCount),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PPColor.WarningAmber,
                    )
                }
            }
        }
        NavyStats(
            listOf(
                NavyStat(view.standardHoursText, view.standardLabel, "dailyOverview.standard", hint = view.standardHint),
                // iOS `overtimeStatText`: the rulebook's sum ("4.5h OT × 1.5 = 6.75h"), else its clock hours ("12h OT", "0h OT").
                NavyStat(view.overtimeText ?: stringResource(R.string.overview_overtime_hours, view.overtimeHoursText), stringResource(R.string.overview_overtime), "dailyOverview.overtime"),
                NavyStat(view.jobsCount.toString(), pluralStringResource(R.plurals.overview_jobs_active_label, view.jobsCount), "dailyOverview.jobsActive"),
            ),
            Modifier.padding(top = 16.dp),
            labelColour = caption,
        )
        TeamCard(view, Modifier.padding(top = 18.dp))
    }
}

/** "Where the team is": the location bar and its legend (display only: the bar's widths are the counts' shares). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamCard(view: OverviewView, modifier: Modifier = Modifier) {
    val parts = listOf(
        view.officeCount to PPFamily.Plan.top,
        view.wfhCount to PPFamily.Sites.top,
        view.onSiteCount to PPFamily.Trade.top,
        view.unbookedCount to null,
    ).filter { it.first > 0 }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(PPColor.OnNavyFill)
            .border(0.5.dp, PPColor.OnNavyStroke, RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.overview_where_team_is), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary, letterSpacing = 1.1.sp)
            val counts = if (view.unbookedKnown) stringResource(R.string.overview_booked_unbooked, view.bookedPeopleCount, view.unbookedCount) else stringResource(R.string.overview_booked_unbooked_waiting, view.bookedPeopleCount)
            Text(counts, style = MaterialTheme.typography.labelSmall, color = PPColor.OnNavyCaption, modifier = Modifier.testTag("dailyOverview.bookedUnbooked"))
        }
        Row(
            Modifier.padding(vertical = 10.dp).fillMaxWidth().height(10.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.25f)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            parts.forEach { (count, colour) ->
                val part = Modifier.weight(count.toFloat()).fillMaxHeight().clip(CircleShape)
                Box(if (colour != null) part.background(colour) else part.unbookedStripes())
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Legend(view.officeCount, stringResource(R.string.overview_office), PPFamily.Plan.top, painterResource(R.drawable.ic_office))
            Legend(view.wfhCount, stringResource(R.string.overview_wfh), PPFamily.Sites.top, rememberVectorPainter(Icons.Rounded.Home))
            Legend(view.onSiteCount, stringResource(R.string.overview_on_site), PPFamily.Trade.top, rememberVectorPainter(Icons.Rounded.Construction))
            if (view.unbookedCount > 0) Row(Modifier.testTag("dailyOverview.legend.unbooked"), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_person_question), contentDescription = null, tint = PPColor.WarningAmber, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text("${view.unbookedCount}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.WarningAmber)
            }
        }
    }
}

/** iOS `GlanceUnbookedStripeFill`: amber stripes, 6 apart and 2 wide, on a light amber. */
private fun Modifier.unbookedStripes(): Modifier = background(PPColor.WarningAmber.copy(alpha = 0.2f)).drawBehind {
    val step = 6.dp.toPx()
    var x = -size.height
    while (x < size.width + size.height) {
        drawLine(PPColor.WarningAmber.copy(alpha = 0.7f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 2.dp.toPx())
        x += step
    }
}

/** iOS `glanceLocationLegendItem`: the place's icon, its count and its name, dimmed at 0. */
@Composable
private fun Legend(count: Int, label: String, colour: Color, icon: Painter) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = colour.copy(alpha = if (count == 0) 0.5f else 1f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        // A zero count is dimmed to white at 60 % (5.8:1 on the header card), not 40 % (3.5:1): known issue #23.
        Text("$count $label", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = if (count == 0) 0.6f else 0.9f))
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
    /** "Book labour" on the Unbooked labour and Half-day unbooked cards, as on the day screen: the day shown. */
    onBookLabour: (String) -> Unit = {},
    /** The day picked, for its name while [ui] has none yet ([dayName]). */
    dayKey: String? = null,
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
        DarkStatusBarIconsWhile(true)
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
                        .ppNavyBackdrop(extendBottom = CONTENT_SHEET_CORNER_OVERHANG)
                        .padding(horizontal = 16.dp)
                        .padding(top = 16.dp, bottom = 20.dp),
                ) {
                    Text(
                        stringResource(if (view?.isToday == true) R.string.overview_historic_today else R.string.overview_historic_daily_overview).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PPColor.OnGlowSecondary,
                        letterSpacing = 1.1.sp,
                    )
                    Text(
                        dayName(view, dayKey),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        // iOS `PPNavyPageTitle` (DailyOverviewView.swift:342): `.largeTitle` rounded bold on one line that
                        // shrinks to 60 %. Down to 40 % here: the whole date on a phone 360 dp wide, narrower than any iPhone.
                        fontFamily = PPFont.Rounded,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        autoSize = IosLineLimitShrink(MaterialTheme.typography.headlineLarge.fontSize, minScale = 0.4f),
                        modifier = Modifier.testTag("dateOverview.dayLabel"),
                    )
                    if (view != null) GlanceCard(view, Modifier.padding(top = 18.dp), onGlow = true)
                }
                PPContentSheetTop("dateOverview")
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    when (ui) {
                        OverviewUi.Loading -> Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.overview_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OverviewUi.RulesUnavailable -> RulesUnavailableRow("dateOverview", modifier = Modifier.padding(top = 24.dp))
                        is OverviewUi.Ready -> OverviewBody(ui.view, onEditRow, onOpenJob, onBookLabour = { onBookLabour(ui.view.dayKey) })
                    }
                    PageFoot(28.dp)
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
