package us.projectplanner.android.ui.leave

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.Send
import kotlinx.coroutines.delay
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import us.projectplanner.android.rulebook.HolidayTimeSlot
import us.projectplanner.android.rulebook.LeaveCalendarColour
import us.projectplanner.android.rulebook.LeaveRowTone
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.PendingSyncBadge
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.OnNavyPlainBack
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.LastUpdatedLabel
import us.projectplanner.android.ui.components.LocalPhoneOnline
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPRefreshBox
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.BelowStatusBarNavy
import us.projectplanner.android.ui.components.BesideOrUnder
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.spokenAsChosen
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenTogether
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.components.ppNavyHeader
import us.projectplanner.android.ui.components.ppNavyBackdrop

/**
 * iOS `AnnualLeavePalette`, light and dark (Settings → Appearance). `Weekend` is iOS `AnnualLeaveCalendarChrome.weekendFill`'s
 * dark value (its light value here is iOS `slateTint`, near iOS's `#EDEDF0`).
 */
internal object LeavePalette {
    val Ink: Color get() = ppDynamic(Color(0xFF0E1726), Color(0xFFEAF0F8))
    val Ink2: Color get() = ppDynamic(Color(0xFF46556B), Color(0xFFAFBBCE))
    val Ink3: Color get() = ppDynamic(Color(0xFF7A879B), Color(0xFF7E8CA5))
    val Line: Color get() = ppDynamic(Color(0xFFE2E8F2), Color(0xFF24314B))
    val Approved: Color get() = ppDynamic(Color(0xFF0EA97C), Color(0xFF3BCB98))
    val ApprovedTint: Color get() = ppDynamic(Color(0xFFE1F7EF), Color(0xFF11322A))
    /**
     * An approved day with white words on it (a full day, a team day with one person off): [PPInk.GreenFill], 4.6:1
     * light and 5.3 dark. iOS fills it with [Approved], where white is 3.0:1 light and 2.1 dark (known issue #23).
     */
    val ApprovedFill: Color get() = PPInk.GreenFill
    /**
     * The green half of a half day, under [Ink] words: [Approved] in light mode (dark ink, 6.0:1), [PPInk.GreenFill] in
     * dark mode (light ink, 4.6:1; on [Approved] it was 1.8).
     */
    val ApprovedHalfFill: Color get() = ppDynamic(Color(0xFF0EA97C), PPInk.GreenFill)
    val Amber: Color get() = ppDynamic(Color(0xFFC98400), Color(0xFFF5B93A))
    val AmberTint: Color get() = ppDynamic(Color(0xFFFCF3DA), Color(0xFF3A2C0C))
    val Red: Color get() = ppDynamic(Color(0xFFD93A3F), Color(0xFFFF6B6B))
    val Weekend: Color get() = ppDynamic(Color(0xFFEDF1F6), Color(0xFF20222A))
    /**
     * iOS `AnnualLeavePalette.manyAway` (`Color(red: 0.145, green: 0.388, blue: 0.922)` = #2563EB): two or more on
     * leave. Fixed in both modes on iOS (white text on it).
     */
    val ManyAway = Color(0xFF2563EB)
    /** iOS `AnnualLeavePalette.violet` / `violetTint`: bank holidays. */
    val Violet: Color get() = ppDynamic(Color(0xFF7A5BF0), Color(0xFFA78BFF))
    val VioletTint: Color get() = ppDynamic(Color(0xFFEEEAFE), Color(0xFF241C4A))
    /** iOS `AnnualLeavePalette.leave` (the balance hero) and `redTint` (a balance over). */
    val Leave: Color get() = ppDynamic(Color(0xFFE0457E), Color(0xFFF06A9A))
    /**
     * The balance hero's fill, under white words: #DB2A6B in both modes, 4.6:1, and 5.7:1 inside its tiles
     * ([HeroPane]). iOS fills it with [Leave] fading to 82 %, where white is 2.5–4.0:1 light and 2.4–3.7 dark (known
     * issue #23).
     */
    val LeaveFill = Color(0xFFDB2A6B)
    /** The hero's year pill and tiles: a dark pane on [LeaveFill] (iOS: white at 17–20 %, which lightens the fill). */
    val HeroPane = Color.Black.copy(alpha = 0.12f)
    val RedTint: Color get() = ppDynamic(Color(0xFFFBE8E7), Color(0xFF3D1717))
    /** iOS `AnnualLeavePalette.leaveTint` and `soft`. */
    val LeaveTint: Color get() = ppDynamic(Color(0xFFFCE8F0), Color(0xFF3A1526))
    /**
     * Pink words on [LeaveTint] (the waiting card's initials): #C0205B in light mode, [Leave]'s hue made deeper, 4.98:1 on
     * [LeaveTint] and 5.84 on white; [Leave] itself was 3.37 on the tint. Dark mode keeps [Leave] (#F06A9A), 5.50:1 on
     * [LeaveTint]. iOS draws the initials in [Leave] (known issue #23).
     */
    val LeaveText: Color get() = ppDynamic(Color(0xFFC0205B), Color(0xFFF06A9A))
    val Soft: Color get() = ppDynamic(Color(0xFFEEF3F9), Color(0xFF172238))
    /**
     * The ring round today and the chosen day: navy in light mode (as before), iOS's today ring `ink3` in dark mode,
     * where navy would not show on the dark card.
     */
    val Ring: Color get() = ppDynamic(PPColor.Navy, Color(0xFF7E8CA5))
    /** iOS `AnnualLeavePalette.card`. */
    val Card: Color get() = ppDynamic(Color.White, Color(0xFF131C2E))
    /** iOS `AnnualLeavePalette.blue`: Book time off's chips and picked days. */
    val Blue: Color get() = ppDynamic(Color(0xFF2563C9), Color(0xFF4C8BE6))
    /**
     * A picked day under its white number: iOS [Blue] in light mode (5.7:1); #2F6FD0 in dark mode (4.9:1), where white
     * on iOS's #4C8BE6 is 3.4:1 (known issue #23).
     */
    val SelectedFill: Color get() = ppDynamic(Color(0xFF2563C9), Color(0xFF2F6FD0))
}

@Composable
fun AnnualLeaveScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: AnnualLeaveViewModel,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "leave.refresh"),
    decisionsViewModel: LeaveDecisionsViewModel = hiltViewModel(key = "leave.decisions"),
    /** Home (iOS `goBackToPreviousTab`); null draws no Back. */
    onBack: (() -> Unit)? = null,
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    LaunchedEffect(session) { decisionsViewModel.open(session, shared) }
    val teamAsked by AnnualLeaveDeepLink.team.collectAsStateWithLifecycle()
    LaunchedEffect(teamAsked) {
        if (teamAsked) {
            viewModel.show(LeavePage.Team)
            AnnualLeaveDeepLink.take()
        }
    }
    val decisions = decisionsViewModel.controller.collectAsStateWithLifecycle().value
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // Which decisions each waiting record offers (`leaveDecisionList` and the reader's status), asked when they change.
    val waitingRecords = (ui as? LeaveUi.Ready)?.waitingRecords
    LaunchedEffect(decisions, waitingRecords) { if (decisions != null && waitingRecords != null) decisions.check(waitingRecords) }
    val nav = LocalNavigator.current
    // iOS `HolidayView` `.refreshable` and Retry: the leave, operatives and inbox reads that failed are asked for again (the
    // ones that work are kept, known issue #85), what is waiting is sent (online only) and bank holidays that could not be
    // had are asked for again (`reloadBankHolidays(forceRefresh: true)`).
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    val tooltip by viewModel.tooltip.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val changes by viewModel.changes.ui.collectAsStateWithLifecycle()
    AnnualLeaveContent(
        ui.whileAsking(refreshing), onPage = viewModel::show, onMonth = viewModel::moveMonth, onTeamMonth = viewModel::moveTeamMonth, teamDay = viewModel.teamDay,
        onPerson = { nav.open(Routes.PERSON_LEAVE, "id" to it) },
        refresh = PageRefresh(refreshing) { refresher.refresh(viewModel::askAgain) },
        onRetry = { refresher.refresh(viewModel::askAgain) },
        book = BookActions(
            onDay = viewModel::tapDay,
            onSlot = viewModel::pickSlot,
            onRemove = viewModel::unpick,
            onSubmit = viewModel::submit,
        ),
        tooltip = tooltip,
        onTooltipClosed = viewModel::tooltipShown,
        message = message,
        onMessageShown = viewModel::messageShown,
        decisions = decisions?.let { leaveDecisionsBinding(it) },
        changes = changes,
        changeActions = LeaveChangeActions(
            onRequestCancellation = viewModel.changes::requestCancellation,
            onSlot = viewModel.changes::pickSlot,
            onSave = viewModel.changes::saveSlot,
            onCloseEditor = viewModel.changes::closeEditor,
            onMessageShown = viewModel.changes::messageShown,
            onRemove = viewModel.changes::askRemove,
            onConfirmRemove = viewModel.changes::confirmRemove,
            onKeep = viewModel.changes::keep,
        ),
        teamList = TeamListActions(onSearch = viewModel::searchTeam, onSort = viewModel::sortTeam, onTrade = viewModel::filterTeam),
        onBack = onBack,
    )
    decisions?.let { LeaveDecisionDialogs(it) }
}

/** What Book time off's controls call (iOS `HolidayView`'s day buttons, `FlowDayChips` and Submit). */
internal data class BookActions(
    val onDay: (LeaveDayCell) -> Unit = {},
    val onSlot: (String, String) -> Unit = { _, _ -> },
    val onRemove: (String) -> Unit = {},
    val onSubmit: () -> Unit = {},
)

/** The screen for one state, with no live data (tests). */
@Composable
internal fun AnnualLeaveContent(
    ui: LeaveUi,
    onPage: (LeavePage) -> Unit,
    onMonth: (Int) -> Unit,
    onTeamMonth: (Int) -> Unit = {},
    teamDay: TeamDayPick = remember { TeamDayPick() },
    onPerson: (String) -> Unit = {},
    refresh: PageRefresh? = null,
    onRetry: () -> Unit = {},
    book: BookActions = BookActions(),
    tooltip: DayTooltip? = null,
    onTooltipClosed: () -> Unit = {},
    message: BookMessage? = null,
    onMessageShown: () -> Unit = {},
    /** Approve / Decline on "Waiting for you"; null draws the cards without buttons. */
    decisions: LeaveDecisionsBinding? = null,
    changes: LeaveChangesUi = LeaveChangesUi(),
    changeActions: LeaveChangeActions = LeaveChangeActions(),
    teamList: TeamListActions = TeamListActions(),
    onBack: (() -> Unit)? = null,
) {
    val openTeamDay by teamDay.day.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        PPRefreshBox(refresh, "leave", Modifier.fillMaxSize()) {
            BelowStatusBarNavy(Modifier.fillMaxSize()) { LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("leave.screen")) {
                item { Header(ui, onPage, onBack) }
                when (ui) {
                    LeaveUi.Loading -> item {
                        // iOS `ProgressView("Loading…")` with its Retry under it (`leave.retry`).
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.leave_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Button(onClick = onRetry, modifier = Modifier.testTag("leave.retry")) { Text(stringResource(R.string.leave_sync_failed_retry)) }
                        }
                    }
                    LeaveUi.RulesUnavailable -> item { RulesUnavailableRow("leave", modifier = Modifier.padding(24.dp)) }
                    is LeaveUi.Ready -> {
                        if (ui.leaveFailed) item { LeaveNotRead(onRetry) }
                        else if (ui.leaveUnread != null) item { NotReadCard(ui.leaveUnread, "leave") }
                        else if (ui.offline) item {
                            LastUpdatedLabel(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("leave.lastUpdated"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (ui.page == LeavePage.Team) team(ui, { teamDay.close(); onTeamMonth(it) }, openTeamDay, onPerson, decisions, teamList, teamDay::tap) else mine(ui, onMonth, book, changes.busy, changeActions)
                        item { Spacer(Modifier.padding(bottom = 28.dp)) }
                    }
                }
            } }
        }
        (message as? BookMessage.Done)?.let { done -> DoneToast(done, onMessageShown, Modifier.align(Alignment.BottomCenter)) }
        OwnLeaveChangeOverlays(changes, changeActions, Modifier.align(Alignment.BottomCenter))
    }
    tooltip?.let { DayTooltipSheet(it, onTooltipClosed) }
    (message as? BookMessage.Error)?.takeUnless { LocalAppLockCovering.current }?.let { error ->
        AlertDialog(
            onDismissRequest = onMessageShown,
            title = { Text(stringResource(R.string.leave_book_error_title)) },
            text = { Text(error.text ?: stringResource(error.words), modifier = Modifier.testTag("leave.book.error.text")) },
            confirmButton = {
                TextButton(onClick = onMessageShown, modifier = Modifier.testTag("leave.ok")) { Text(stringResource(R.string.ok)) }
            },
            modifier = Modifier.testTag("leave.book.error"),
        )
    }
}

/** iOS `HolidayView`'s card over either page while the leave could not be read: what the phone holds stays below it. */
@Composable
internal fun LeaveNotRead(onRetry: () -> Unit, tag: String = "leave") {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp).clip(RoundedCornerShape(20.dp)).background(LeavePalette.Card).padding(14.dp).testTag("$tag.syncFailed"),
    ) {
        Text(stringResource(R.string.leave_sync_failed), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink, modifier = Modifier.testTag("$tag.syncFailed.title"))
        Text(stringResource(R.string.leave_sync_failed_note), style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.padding(top = 6.dp).testTag("$tag.syncFailed.note"))
        TextButton(onClick = onRetry, modifier = Modifier.testTag("$tag.retry2")) { Text(stringResource(R.string.leave_sync_failed_retry)) }
    }
}

/** iOS's toast at the bottom (ink fill, white words), gone after 2.2 s. */
@Composable
private fun DoneToast(done: BookMessage.Done, onShown: () -> Unit, modifier: Modifier) {
    val text = done.days?.let { stringResource(if (done.selfBooked) R.string.leave_book_done_self else R.string.leave_book_done_request, it) }
        ?: stringResource(if (done.selfBooked) R.string.leave_book_done_self_plain else R.string.leave_book_done_request_plain)
    LaunchedEffect(done) {
        delay(TOAST_MILLIS)
        onShown()
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Card,
        modifier = modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(LeavePalette.Ink).padding(14.dp).spokenWhenItAppears().testTag("leave.book.toast"),
    )
}

/** iOS's toast time (`Task.sleep(nanoseconds: 2_200_000_000)`). */
private const val TOAST_MILLIS = 2_200L

/** iOS's tooltip sheet: a title, why the day can't be booked, and a whole-pill Close. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayTooltipSheet(tooltip: DayTooltip, onClose: () -> Unit) {
    val (title, text) = when (tooltip) {
        DayTooltip.Weekend -> stringResource(R.string.leave_book_weekend_title) to stringResource(R.string.leave_book_weekend_text)
        is DayTooltip.BankHoliday -> tooltip.name to stringResource(R.string.leave_book_bank_holiday_text, tooltip.name)
        DayTooltip.AlreadyBooked -> stringResource(R.string.leave_book_already_title) to stringResource(R.string.leave_book_already_text)
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), modifier = Modifier.testTag("leave.tooltip")) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = LeavePalette.Ink, modifier = Modifier.testTag("leave.tooltip.title"))
            Text(text, style = MaterialTheme.typography.bodyLarge, color = LeavePalette.Ink2, modifier = Modifier.testTag("leave.tooltip.text"))
            Text(
                stringResource(R.string.close),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(PPColor.Navy), textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LeavePalette.Soft).clickable(role = Role.Button, onClick = onClose)
                    .padding(vertical = 14.dp).testTag("leave.close"),
            )
        }
    }
}

@Composable
private fun Header(ui: LeaveUi, onPage: (LeavePage) -> Unit, onBack: (() -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().ppNavyHeader().statusBarsPadding().padding(horizontal = 16.dp).padding(top = if (onBack == null) 8.dp else 6.dp, bottom = 20.dp),
    ) {
        // iOS's toolbar (HolidayView.swift:310, `leave.back`): a plain white chevron over the title, 44 tall.
        if (onBack != null) Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) { OnNavyPlainBack("leave.back", onBack) }
        // iOS `PPNavyPageTitle(title: "Annual leave")` (HolidayView.swift:245): `.largeTitle` rounded bold.
        Text(stringResource(R.string.leave_title), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, modifier = Modifier.testTag("leave.title"))
        val ready = ui as? LeaveUi.Ready ?: return@Column
        if (!ready.teamVisible) return@Column
        // iOS `leavePageTabs`: a capsule with My leave and Team, the waiting count on Team.
        Row(
            Modifier.padding(top = 16.dp).fillMaxWidth().clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PageTab(stringResource(R.string.leave_page_mine), LeavePage.Mine, ready.page, null, Modifier.weight(1f), onPage)
            PageTab(stringResource(R.string.leave_page_team), LeavePage.Team, ready.page, ready.waitingCount, Modifier.weight(1f), onPage)
        }
    }
}

@Composable
private fun PageTab(title: String, page: LeavePage, selected: LeavePage, badge: Int?, modifier: Modifier, onPage: (LeavePage) -> Unit) {
    val on = page == selected
    Row(
        modifier.clip(CircleShape).background(if (on) Color.White else Color.Transparent).spokenAsChosen(on).clickable(role = Role.Tab) { onPage(page) }
            .padding(vertical = 9.dp).testTag("leave.page.${page.name.lowercase()}"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (on) PPColor.Navy else Color.White.copy(alpha = 0.75f))
        if (badge != null && badge > 0) {
            Spacer(Modifier.width(6.dp))
            // Dark words on the amber badge (white on it is 3.1:1 light, 1.8 dark; known issue #23).
            Text("$badge", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = PPInk.OnAmberFill, modifier = Modifier.clip(CircleShape).background(LeavePalette.Amber).padding(horizontal = 6.dp, vertical = 2.dp).testTag("leave.page.${page.name.lowercase()}.badge"))
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.mine(
    ui: LeaveUi.Ready,
    onMonth: (Int) -> Unit,
    actions: BookActions,
    changing: Boolean = false,
    changeActions: LeaveChangeActions = LeaveChangeActions(),
) {
    balanceItems(ui.balance, BalanceWording.Own, tag = "leave")
    val book = ui.book
    // iOS: "Book time off" with its intro (and the no-line-manager notice) heads the calendar.
    if (book != null) item { BookTimeOffHeader(book) } else item { SectionTitle(stringResource(R.string.leave_calendar_title)) }
    item { MonthNavigation(ui.monthTitle, onMonth) }
    item { Legend() }
    if (ui.holidaysMissing) item { Notice(stringResource(R.string.holidays_not_loaded), "leave.holidaysMissing") }
    item { LeaveCalendar(ui.leadingBlanks, ui.days, onDay = if (book != null) actions.onDay else null) }
    if (book != null) item { BookTimeOffSubmit(book, actions) }
    if (ui.bookUnavailable) item { NoticeWithRetry("leave.book", "leave.book.unavailable") }
    // iOS `upcomingLeaveSection`, then `ownRequestsSection` (no buttons on its rows): `leavePhoneLists`' lists and words. While the
    // leave is not read only what waits on this phone is known: a list with nothing of it is left out, never "none".
    val unread = ui.leaveUnread != null
    if (!unread || ui.upcoming.isNotEmpty()) item { SectionTitle(ui.upcomingWords.title) }
    if (ui.upcoming.isEmpty()) {
        if (!unread) item { EmptyCard(ui.upcomingWords.empty, "leave.upcoming.empty") }
    } else {
        items(ui.upcoming, key = { "upcoming." + it.id }) { row ->
            LeaveListCard(
                row, "leave.upcoming.${row.id}",
                onRequestCancellation = if (row.canRequestCancellation) ({ changeActions.onRequestCancellation(row.id) }) else null,
                onRemove = if (row.canRemove) ({ changeActions.onRemove(row.id, row.title) }) else null,
                actionEnabled = !changing,
            )
        }
    }
    if (unread && ui.requests.isEmpty()) return
    item { SectionTitle(ui.requestsWords.title) }
    item {
        Text(
            ui.requestsWords.note, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2,
            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp).testTag("leave.requests.note"),
        )
    }
    if (ui.requests.isEmpty()) {
        item { EmptyCard(ui.requestsWords.empty, "leave.requests.empty") }
    } else {
        items(ui.requests, key = { "request." + it.id }) { row -> LeaveListCard(row, "leave.request.${row.id}") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.team(
    ui: LeaveUi.Ready,
    onTeamMonth: (Int) -> Unit,
    selectedDay: String?,
    onPerson: (String) -> Unit,
    decisions: LeaveDecisionsBinding?,
    listActions: TeamListActions,
    onDay: (String) -> Unit,
) {
    // The leave was not read: nobody knows who is away or what waits, so only the people are listed.
    if (ui.leaveUnread != null) {
        item { SectionTitle(stringResource(R.string.leave_people_title)) }
        teamPeople(ui.team, ui.teamEmptyMessage, listActions, onPerson)
        return
    }
    ui.teamHero?.let { hero -> item { TeamHero(hero) } }
    item { SectionTitle(stringResource(R.string.leave_waiting_title)) }
    if (ui.waiting.isEmpty()) {
        item { EmptyCard(stringResource(R.string.leave_waiting_empty), "leave.waiting.empty") }
    } else {
        items(ui.waiting, key = { "waiting." + it.id }) { WaitingCard(it, "leave.waiting.${it.id}", decisions) }
    }
    item { SectionTitle(stringResource(R.string.leave_team_calendar_title)) }
    item {
        Text(stringResource(R.string.leave_team_calendar_note), style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp))
    }
    item {
        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(LeavePalette.Card).padding(10.dp).testTag("leave.teamCalendar")) {
            TeamMonthNavigation(ui.teamMonthTitle, onTeamMonth)
            TeamCalendar(ui, selectedDay, onDay)
            ui.teamDays.firstOrNull { it.dayKey == selectedDay }?.let { TeamDaySummary(it) }
            // iOS `AnnualLeaveLegend(showsManyAway: true)`.
            Legend(Modifier.padding(top = 8.dp), manyAway = true, tag = "leave.team.legend")
        }
    }
    item { SectionTitle(stringResource(R.string.leave_people_title)) }
    teamPeople(ui.team, ui.teamEmptyMessage, listActions, onPerson)
}

@Composable
internal fun Notice(text: String, tag: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).spokenWhenItAppears().testTag(tag))
}

/** [Notice] of "Couldn't load the rules — try again", with the page's Try again under it ([RulesUnavailableRow]). */
@Composable
internal fun NoticeWithRetry(tag: String, wordsTag: String = "$tag.rulesUnavailable") = RulesUnavailableRow(
    tag, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = PPInk.RedText,
    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), wordsTag = wordsTag,
)

/**
 * The words around a balance: whose it is. My leave (iOS `HolidayView`: "Yours awaiting", "your balance") or a Team
 * person's page (iOS `OperativeAnnualLeaveCalendarView`: `pendingCaption: "Awaiting approval"`, "the balance").
 */
internal enum class BalanceWording(val awaiting: Int, val holidaysHidden: Int) {
    Own(R.string.leave_balance_awaiting, R.string.holidays_balance_hidden),
    Person(R.string.person_leave_balance_awaiting, R.string.person_leave_balance_holidays_hidden),
}

/**
 * The balance part of a leave page (My leave, a Team person's page): the hero, or why it is not shown. Tags start with
 * [tag] (`leave.balance…`, `personLeave.balance…`). Null shows nothing.
 */
internal fun androidx.compose.foundation.lazy.LazyListScope.balanceItems(
    balance: BalanceUi?,
    wording: BalanceWording,
    tag: String,
    /** Items right under the hero, above the adjustments card (iOS `AnnualLeaveAdjustmentForm` on a Team person's page). */
    underHero: (androidx.compose.foundation.lazy.LazyListScope.() -> Unit)? = null,
) {
    when (balance) {
        is BalanceUi.Shown -> {
            item { BalanceHeroCard(balance.hero, wording, tag) }
            underHero?.invoke(this)
            // iOS: the adjustments card right under the hero (`HolidayView.myLeavePage`, `OperativeAnnualLeaveCalendarView`).
            balance.adjustments?.let { card -> item { AdjustmentsCard(card, tag) } }
        }
        BalanceUi.HolidaysMissing -> item { Notice(stringResource(wording.holidaysHidden), "$tag.balance.holidaysMissing") }
        BalanceUi.AdjustmentsFailed -> item { Notice(stringResource(R.string.holidays_adjustments_failed), "$tag.balance.adjustmentsFailed") }
        BalanceUi.LeaveNotRead -> Unit
        is BalanceUi.DetailsNotRead -> item { Notice(balance.message, "$tag.balance.detailsNotRead") }
        BalanceUi.RulesUnavailable -> item { NoticeWithRetry("$tag.balance") }
        BalanceUi.Loading -> item {
            Box(Modifier.fillMaxWidth().padding(16.dp).testTag("$tag.balance.loading"), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = LeavePalette.Leave)
            }
        }
        null -> Unit
    }
}

/** iOS `AnnualLeaveBalanceHero`: the leave year, days left (or taken), taken / awaiting / allowance, and the notes. */
@Composable
private fun BalanceHeroCard(hero: BalanceHero, wording: BalanceWording, tag: String) {
    Column(
        Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(LeavePalette.LeaveFill).padding(18.dp).testTag("$tag.balance"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            hero.yearLabel, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Black, color = Color.White,
            modifier = Modifier.clip(CircleShape).background(LeavePalette.HeroPane).padding(horizontal = 11.dp, vertical = 4.dp).testTag("$tag.balance.year"),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(hero.headline, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, color = if (hero.over) LeavePalette.RedTint else Color.White, modifier = Modifier.testTag("$tag.balance.headline"))
                Text(
                    stringResource(if (!hero.hasAllowance) R.string.leave_balance_days_taken else if (hero.over) R.string.leave_balance_day_over else R.string.leave_balance_days_left),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White,
                )
            }
            BalanceRing(hero, "$tag.balance.ring")
        }
        // iOS `HStack(spacing: 8)` (AnnualLeaveDashboardUI.swift:407, HolidayView.swift:721): tiles of their own height, centred.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BalanceTile(hero.taken, stringResource(R.string.leave_balance_taken), "$tag.balance.taken", Modifier.weight(1f))
            BalanceTile(hero.pending, stringResource(wording.awaiting), "$tag.balance.pending", Modifier.weight(1f))
            hero.allowance?.let { BalanceTile(it, stringResource(R.string.leave_balance_allowance), "$tag.balance.allowance", Modifier.weight(1f)) }
        }
        hero.carried?.let { Text(stringResource(R.string.leave_balance_carried, it), style = MaterialTheme.typography.bodySmall, color = Color.White) }
        hero.adjusted?.let { Text(stringResource(R.string.leave_balance_adjusted, it), style = MaterialTheme.typography.bodySmall, color = Color.White, modifier = Modifier.testTag("$tag.balance.adjusted")) }
        hero.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White) }
    }
}

/** iOS `AnnualLeaveBalanceHero`'s ring: 86 points, an 8-point track, the arc from the top, the days taken in the middle. */
@Composable
private fun BalanceRing(hero: BalanceHero, tag: String) {
    val spoken = if (hero.taken == "1") stringResource(R.string.leave_balance_ring_one) else stringResource(R.string.leave_balance_ring, hero.taken)
    Box(Modifier.size(86.dp).testTag(tag).clearAndSetSemantics { contentDescription = spoken }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 8.dp.toPx()
            val topLeft = Offset(stroke / 2, stroke / 2)
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(Color.White.copy(alpha = 0.28f), 0f, 360f, useCenter = false, topLeft = topLeft, size = arc, style = Stroke(stroke))
            if (hero.ring > 0f) drawArc(Color.White, -90f, 360f * hero.ring, useCenter = false, topLeft = topLeft, size = arc, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        // iOS keeps the number inside the ring at large text (`dynamicTypeSize(… .accessibility1)`).
        Text(
            hero.taken, Modifier.padding(horizontal = 14.dp), textAlign = TextAlign.Center, fontWeight = FontWeight.Black, color = Color.White, maxLines = 1,
            style = MaterialTheme.typography.bodyMedium, autoSize = WholeWordsAutoSize(MaterialTheme.typography.bodyMedium.fontSize, minScale = 0.5f, lines = 1),
        )
    }
}

/**
 * iOS `AnnualLeaveAdjustmentsCard`, read only, every word `annualLeaveAdjustmentsCard`'s (P50): the title, the note while
 * there is no paid allowance, then each adjustment's reason, caption (its day, and who made it on a Team person's page)
 * and the amount, red when the rule says `negative`. Tags `<tag>.adjustments`, `<tag>.adjustment.<id>`.
 */
@Composable
private fun AdjustmentsCard(card: AdjustmentsCardUi, tag: String) {
    Column(
        Modifier.padding(horizontal = 16.dp).padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(LeavePalette.Card)
            .border(1.dp, LeavePalette.Line, RoundedCornerShape(22.dp)).padding(16.dp).testTag("$tag.adjustments"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(card.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = LeavePalette.Ink)
        card.notCountedNote?.let { note ->
            Text(note, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.adjustments.notCounted"))
        }
        card.rows.forEach { row ->
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("$tag.adjustment.${row.id}"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(row.reason, style = MaterialTheme.typography.bodyMedium, color = LeavePalette.Ink)
                    Text(row.caption, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2)
                }
                Text(
                    row.amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                    color = PPInk.textFor(if (row.takesOff) LeavePalette.Red else LeavePalette.Approved),
                )
            }
        }
    }
}

@Composable
private fun BalanceTile(value: String, label: String, tag: String, modifier: Modifier) {
    // iOS `AnnualLeaveBalanceHero.tile` (AnnualLeaveDashboardUI.swift:444–458): the words at least 72 tall
    // (`frame(minHeight: 72)`, :454) inside padding 10 (:455), so the tile is at least 92; the caption at most two lines
    // (`lineLimit(2)`, :450) shrinking to 70 % (`minimumScaleFactor(0.7)`, :451), then "…".
    Column(modifier.clip(RoundedCornerShape(15.dp)).background(LeavePalette.HeroPane).padding(10.dp).heightIn(min = 72.dp).testTag(tag)) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = Color.White)
        val size = MaterialTheme.typography.labelMedium.fontSize
        Text(
            label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White,
            modifier = Modifier.testTag("$tag.label"), maxLines = 2, overflow = TextOverflow.Ellipsis, autoSize = WholeWordsAutoSize(size, minScale = 0.7f, lines = 2, stopAtFloor = true),
        )
    }
}

/**
 * iOS `teamHero`, every word and figure `teamLeaveHero`'s (1.152.0, P20): TEAM · leave year, who is away today with the
 * ring and "N soon", then requests waiting, people and days booked. A figure not known yet is a dash.
 */
@Composable
private fun TeamHero(hero: TeamHeroUi) {
    Column(
        Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).ppNavyBackdrop().padding(18.dp).testTag("leave.teamHero"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            hero.eyebrow,
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White,
            modifier = Modifier.clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
        )
        // iOS `HStack(alignment: .center, spacing: 16)`: the number and its words, then the ring.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                // iOS: `.largeTitle` rounded bold (HolidayView.swift:696–698).
                Text(hero.awayToday, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, modifier = Modifier.testTag("leave.awayToday"))
                Text(hero.awayTodayLabel, style = MaterialTheme.typography.bodyMedium, color = PPColor.OnGlowSecondary)
            }
            TeamRing(hero.ring, hero.soonText)
        }
        // iOS `HStack(spacing: 8)` (AnnualLeaveDashboardUI.swift:407, HolidayView.swift:721): tiles of their own height, centred.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            hero.tiles.forEach { tile -> HeroStat(tile.value, tile.label, "leave.teamHero.${tile.key}", Modifier.weight(1f)) }
        }
    }
}

/**
 * iOS `teamHero`'s ring: 86 points, an 8-point track and arc from the top, [fraction] of the team away today, the
 * rulebook's "3 soon" in the middle. The words shrink to stay whole inside it (iOS caps their size at `.accessibility1`).
 */
@Composable
private fun TeamRing(fraction: Float, text: String) {
    Box(Modifier.size(86.dp).testTag("leave.teamHero.ring"), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 8.dp.toPx()
            val topLeft = Offset(stroke / 2, stroke / 2)
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(PPColor.OnNavyFill, 0f, 360f, useCenter = false, topLeft = topLeft, size = arc, style = Stroke(stroke))
            if (fraction > 0f) {
                drawArc(
                    Brush.verticalGradient(listOf(PPColor.Glow, Color.White)), -90f, 360f * fraction,
                    useCenter = false, topLeft = topLeft, size = arc, style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text, Modifier.padding(horizontal = 13.dp).testTag("leave.teamHero.soon"), textAlign = TextAlign.Center, fontWeight = FontWeight.ExtraBold, color = Color.White,
            style = MaterialTheme.typography.labelMedium, autoSize = WholeWordsAutoSize(MaterialTheme.typography.labelMedium.fontSize, minScale = 0.5f, lines = 2),
        )
    }
}

@Composable
private fun HeroStat(value: String?, label: String, tag: String, modifier: Modifier) {
    val unknown = stringResource(R.string.leave_team_figure_unknown)
    // iOS `teamHeroTile` (HolidayView.swift:734–748): the words at least 72 high (:746) inside padding 10 (:747), so the
    // tile is at least 92; the name at most two lines (`lineLimit(2)`, :743) shrinking to 70 % (:744), then "…".
    Column(modifier.spokenTogether().clip(RoundedCornerShape(15.dp)).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, RoundedCornerShape(15.dp)).padding(10.dp).heightIn(min = 72.dp)) {
        // `.title3` rounded bold (HolidayView.swift:736–739).
        Text(
            value ?: "–", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White,
            // "18.5" stays on one line at the largest text on a small phone.
            maxLines = 1, autoSize = WholeWordsAutoSize(MaterialTheme.typography.titleLarge.fontSize, minScale = 0.7f, lines = 1),
            modifier = Modifier.testTag(tag).then(if (value == null) Modifier.semantics { contentDescription = unknown } else Modifier),
        )
        val size = MaterialTheme.typography.labelMedium.fontSize
        Text(
            label, style = MaterialTheme.typography.labelMedium, color = PPColor.OnGlowSecondary,
            modifier = Modifier.testTag("leave.teamHero.label"), maxLines = 2, overflow = TextOverflow.Ellipsis, autoSize = WholeWordsAutoSize(size, minScale = 0.7f, lines = 2, stopAtFloor = true),
        )
    }
}

@Composable
private fun TeamMonthNavigation(title: String, onMonth: (Int) -> Unit) {
    val previousLabel = stringResource(R.string.leave_previous_month)
    val nextLabel = stringResource(R.string.leave_next_month)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("‹", style = MaterialTheme.typography.headlineMedium, color = LeavePalette.Ink2,
            modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { onMonth(-1) }.padding(horizontal = 14.dp).semantics { contentDescription = previousLabel }.testTag("leave.teamMonth.previous"))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = LeavePalette.Ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).testTag("leave.teamMonth.title"))
        Text("›", style = MaterialTheme.typography.headlineMedium, color = LeavePalette.Ink2,
            modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { onMonth(1) }.padding(horizontal = 14.dp).semantics { contentDescription = nextLabel }.testTag("leave.teamMonth.next"))
    }
}

@Composable
private fun TeamCalendar(ui: LeaveUi.Ready, selectedDay: String?, onDay: (String) -> Unit) {
    val weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val cells: List<TeamDayCell?> = List(ui.teamLeadingBlanks) { null } + ui.teamDays
    Row(Modifier.fillMaxWidth()) {
        // iOS team weekday names (HolidayView.swift:907–910): no line limit, no scale.
        // `.caption2.weight(.heavy)` (11 pt, heavy = ExtraBold). iOS draws them in `AnnualLeavePalette.ink3`; small text in
        // Ink3 is under 4.5:1 in light mode (known issue #23, `check-no-faint-small-text.sh`), so they stay Ink2 here
        // (owner question in the "match the iPhone" PR after #191).
        weekdays.forEach { Text(it, Modifier.weight(1f).testTag("leave.teamWeekday"), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.sp), fontWeight = FontWeight.ExtraBold, color = LeavePalette.Ink2) }
    }
    cells.chunked(7).forEach { week ->
        // iOS `AnnualLeaveDayFace` (AnnualLeaveDashboardUI.swift:282): at least 44 tall (`frame(minHeight: 44)`), growing
        // with its text, 3 from the next one. A week's days share one height.
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            (0 until 7).forEach { i ->
                Box(Modifier.weight(1f).heightIn(min = 47.dp).fillMaxHeight().padding(1.5.dp)) { week.getOrNull(i)?.let { TeamDay(it, it.dayKey == selectedDay, onDay) } }
            }
        }
    }
}

@Composable
private fun TeamDay(cell: TeamDayCell, selected: Boolean, onDay: (String) -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    // Drawing only, as iOS `teamDayCell` (owner request 25 Nov): the rulebook says which colour a day has
    // (`leaveCalendarDayColour`); two or more off solid blue, one approved green, one pending amber.
    val (fill, ink) = when (cell.colour) {
        LeaveCalendarColour.TEAM_MANY, LeaveCalendarColour.TEAM_MANY_PENDING -> LeavePalette.ManyAway to Color.White
        LeaveCalendarColour.TEAM_ONE_PENDING -> LeavePalette.AmberTint to LeavePalette.Amber
        LeaveCalendarColour.TEAM_ONE -> LeavePalette.ApprovedFill to Color.White
        LeaveCalendarColour.BANK_HOLIDAY -> LeavePalette.VioletTint to LeavePalette.Violet
        LeaveCalendarColour.WEEKEND -> LeavePalette.Weekend to LeavePalette.Ink2
        else -> LeavePalette.Card to LeavePalette.Ink
    }
    // TalkBack reads a day as iOS `teamDayLabel` (HolidayView.swift:1040): who is off, else a weekend or bank holiday. The
    // colours and two people's initials are all it had.
    val spoken = cell.spokenDate ?: cell.title
    val dayLabel = when {
        cell.off.isNotEmpty() -> stringResource(
            R.string.leave_team_day_on_leave, spoken,
            cell.off.map { if (it.pending) stringResource(R.string.leave_team_day_pending_name, it.name) else it.name }.joinToString(", "),
        )
        cell.bankHoliday != null -> stringResource(R.string.leave_team_day_bank_holiday, spoken, cell.bankHoliday)
        cell.colour == LeaveCalendarColour.WEEKEND -> stringResource(R.string.leave_team_day_weekend, spoken)
        else -> spoken
    }
    // iOS `AnnualLeaveDayFace`: the opened day's ring, else an amber ring when any of it is still a request (inside the
    // blue on a day with two or more), else today's.
    val pending = cell.colour == LeaveCalendarColour.TEAM_ONE_PENDING || cell.colour == LeaveCalendarColour.TEAM_MANY_PENDING
    Box(
        Modifier.fillMaxSize().clip(shape).background(fill)
            .then(
                when {
                    selected -> Modifier.border(2.dp, LeavePalette.Ring, shape)
                    pending -> Modifier.border(2.dp, LeavePalette.Amber, shape)
                    cell.isToday -> Modifier.border(1.5.dp, LeavePalette.Ring, shape)
                    else -> Modifier
                },
            )
            .clickable(role = Role.Button) { onDay(cell.dayKey) }
            .semantics { contentDescription = dayLabel; this.selected = selected }
            .testTag("leave.teamDay.${cell.dayKey}"),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${cell.day}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(ink), modifier = Modifier.spokenByItsRow())
            if (cell.off.isNotEmpty()) {
                // iOS `AnnualLeaveDayFace` initials (AnnualLeaveDashboardUI.swift:273–277): one line, shrinking to 60 %, then "…".
                val size = MaterialTheme.typography.labelSmall.fontSize
                Text(
                    cell.off.take(2).joinToString(" ") { initials(it.name) }, style = MaterialTheme.typography.labelSmall, color = PPInk.textFor(ink),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = WholeWordsAutoSize(size, minScale = 0.6f, lines = 1, stopAtFloor = true),
                    modifier = Modifier.spokenByItsRow().testTag("leave.teamDay.initials"),
                )
            }
        }
        // iOS `AnnualLeaveDayFace`: a small violet dot marks a bank holiday.
        if (cell.colour == LeaveCalendarColour.BANK_HOLIDAY) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(5.dp).clip(CircleShape).background(LeavePalette.Violet).testTag("leave.teamDay.${cell.dayKey}.bankHoliday"))
        }
    }
}

/** iOS `teamDaySummary`: who is off on the tapped day. */
@Composable
private fun TeamDaySummary(cell: TeamDayCell) {
    Column(
        Modifier.padding(top = 8.dp).fillMaxWidth().border(1.dp, LeavePalette.Line, RoundedCornerShape(12.dp)).padding(12.dp).testTag("leave.teamDaySummary"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(cell.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = LeavePalette.Ink)
        if (cell.off.isEmpty()) {
            Text(stringResource(R.string.leave_team_day_none), style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2)
        }
        cell.off.forEach { off ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(off.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = LeavePalette.Ink, modifier = Modifier.weight(1f))
                Text(off.slot, style = MaterialTheme.typography.labelMedium, color = LeavePalette.Ink2, modifier = Modifier.padding(end = 8.dp))
                Text(
                    stringResource(if (off.pending) R.string.leave_legend_pending else R.string.leave_legend_approved),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink,
                    modifier = Modifier.clip(CircleShape).background(if (off.pending) LeavePalette.AmberTint else LeavePalette.ApprovedTint).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

internal fun initials(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }

// iOS `HolidayView` section headings (HolidayView.swift:756/875/1041/1406/1438): `.title3` rounded, bold.
@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = LeavePalette.Ink, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp).spokenAsHeading())
}

@Composable
internal fun EmptyCard(text: String, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = LeavePalette.Ink2,
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(LeavePalette.Card).padding(18.dp).testTag(tag),
    )
}

@Composable
internal fun MonthNavigation(title: String, onMonth: (Int) -> Unit, tag: String = "leave.month") {
    val previousLabel = stringResource(R.string.leave_previous_month)
    val nextLabel = stringResource(R.string.leave_next_month)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("‹", style = MaterialTheme.typography.headlineMedium, color = LeavePalette.Ink2,
            modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { onMonth(-1) }.padding(horizontal = 14.dp).semantics { contentDescription = previousLabel }.testTag("$tag.previous"))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = LeavePalette.Ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).testTag("$tag.title"))
        Text("›", style = MaterialTheme.typography.headlineMedium, color = LeavePalette.Ink2,
            modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { onMonth(1) }.padding(horizontal = 14.dp).semantics { contentDescription = nextLabel }.testTag("$tag.next"))
    }
}

/**
 * iOS `AnnualLeaveLegend` (`AnnualLeaveDashboardUI.swift`, `PPWrapLayout`; owner 11 Nov: wrap by whole entry, never
 * mid-word): at large text or on a small phone the entries go on to a second line instead of being squeezed off the
 * end (launch checklist 6.7).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Legend(
    modifier: Modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    /** The Team calendar's "Two or more on leave" (iOS `showsManyAway`). */
    manyAway: Boolean = false,
    tag: String = "leave.legend",
) {
    FlowRow(
        modifier.testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LegendItem(LeavePalette.ApprovedFill, stringResource(R.string.leave_legend_approved))
        // iOS `halfItem("Half day")` (AnnualLeaveDashboardUI.swift:233–246): the half day's green fading to its tint, top
        // left to bottom right; the green is the cells' own [LeavePalette.ApprovedHalfFill], so the key matches the days.
        LegendItem(Brush.linearGradient(listOf(LeavePalette.ApprovedHalfFill, LeavePalette.ApprovedTint)), stringResource(R.string.leave_legend_half_day), tag = "$tag.halfDay")
        LegendItem(LeavePalette.AmberTint, stringResource(R.string.leave_legend_pending), border = LeavePalette.Amber)
        LegendItem(LeavePalette.Violet, stringResource(R.string.leave_legend_bank_holiday))
        LegendItem(LeavePalette.Weekend, stringResource(R.string.leave_legend_weekend))
        if (manyAway) LegendItem(LeavePalette.ManyAway, stringResource(R.string.leave_legend_many))
    }
}

@Composable
private fun LegendItem(fill: Color, label: String, border: Color? = null) = LegendItem(SolidColor(fill), label, border)

@Composable
private fun LegendItem(fill: Brush, label: String, border: Color? = null, tag: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = if (tag != null) Modifier.testTag(tag) else Modifier) {
        Box(Modifier.size(13.dp).clip(RoundedCornerShape(4.dp)).background(fill).then(if (border != null) Modifier.border(1.5.dp, border, RoundedCornerShape(4.dp)) else Modifier))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink2)
    }
}

/**
 * A month of `leaveDayKind` faces (My leave, and a Team person's calendar). [onDay] makes each day a button (Book time
 * off on My leave); null keeps the calendar read only (a Team person's page).
 */
@Composable
internal fun LeaveCalendar(leadingBlanks: Int, days: List<LeaveDayCell>, tag: String = "leave", onDay: ((LeaveDayCell) -> Unit)? = null) {
    // iOS `calendarGrid` (HolidayView.swift:1631): three letters, `.caption2.weight(.semibold)` (11 pt); a word too wide for
    // its column is drawn smaller, never split. iOS's `muted` ink is under 4.5:1 at this size (known issue #23): Ink2.
    val weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val cells: List<LeaveDayCell?> = List(leadingBlanks) { null } + days
    // iOS draws the month on a card; the days keep the width they had.
    Column(Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(22.dp)).background(LeavePalette.Card).padding(horizontal = 4.dp, vertical = 12.dp).testTag("$tag.calendar")) {
        Row(Modifier.fillMaxWidth()) {
            weekdays.forEach {
                Text(
                    it, Modifier.weight(1f).testTag("$tag.weekday"), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.sp),
                    fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink2, autoSize = WholeWordsAutoSize(11.sp, minScale = 0.6f, lines = 1),
                )
            }
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                (0 until 7).forEach { i -> Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp)) { week.getOrNull(i)?.let { DayCell(it, tag, onDay) } } }
            }
        }
    }
}

@Composable
private fun DayCell(cell: LeaveDayCell, tag: String, onDay: ((LeaveDayCell) -> Unit)? = null) {
    val shape = RoundedCornerShape(10.dp)
    // Drawing only: the rulebook says which colour a day has (`leaveCalendarDayColour`: a picked day, then a bank holiday,
    // then the person's leave, then a weekend); this maps its key to the app's own fill, ink and edge.
    fun solid(colour: Color): Brush = SolidColor(colour)
    val (fill: Brush, text, border) = when (cell.colour) {
        // iOS `AnnualLeaveDayFace` `isSelected`: filled blue with a white number.
        LeaveCalendarColour.SELECTED -> Triple(solid(LeavePalette.SelectedFill), Color.White, null)
        // iOS `.bankHoliday`: violet tint, violet number and a dot.
        LeaveCalendarColour.BANK_HOLIDAY -> Triple(solid(LeavePalette.VioletTint), LeavePalette.Violet, null)
        LeaveCalendarColour.APPROVED_FULL -> Triple(solid(LeavePalette.ApprovedFill), Color.White, null)
        // iOS `AnnualLeaveDayFace` `.approvedHalf` (AnnualLeaveDashboardUI.swift:308–318): a hard diagonal split at 0.5,
        // top left to bottom right ([leaveHalfDayBrush]).
        LeaveCalendarColour.APPROVED_HALF -> Triple(leaveHalfDayBrush(LeavePalette.ApprovedHalfFill, LeavePalette.ApprovedTint), LeavePalette.Ink, null)
        // A whole or half day waiting: the amber tint, all over, with the amber edge (iOS `.pending`, HolidayView.swift:1708).
        LeaveCalendarColour.PENDING -> Triple(solid(LeavePalette.AmberTint), LeavePalette.Amber, LeavePalette.Amber)
        LeaveCalendarColour.WEEKEND -> Triple(solid(LeavePalette.Weekend), LeavePalette.Ink2, null)
        else -> Triple(solid(LeavePalette.Card), LeavePalette.Ink, null)
    }
    // TalkBack reads every day as iOS `dayAccessibilityLabel` (HolidayView.swift:1713-1733), in its order: a picked day,
    // then the day's block reason (a bank holiday by its name before a weekend, as [AnnualLeaveViewModel.tap]), then the
    // `leaveDayKind` answer. The date is the rulebook's words (`englishDayKeyText`); without them, the day key.
    val spoken = cell.spokenDate ?: cell.dayKey
    val slot = when (cell.selectedSlot) {
        HolidayTimeSlot.AM -> stringResource(R.string.leave_book_slot_am)
        HolidayTimeSlot.PM -> stringResource(R.string.leave_book_slot_pm)
        else -> stringResource(R.string.leave_book_slot_full_day)
    }
    val dayLabel = when {
        // The day opened on a person's page has no slot picked (iOS `personDayAccessibility`: "…, selected").
        cell.isSelected && cell.selectedSlot == null -> stringResource(R.string.leave_day_selected, spoken)
        cell.isSelected -> stringResource(R.string.leave_book_selected_day, spoken, slot)
        cell.bankHoliday != null -> stringResource(R.string.leave_day_bank_holiday, spoken, cell.bankHoliday)
        cell.isWeekend -> stringResource(R.string.leave_day_weekend, spoken)
        else -> when (cell.kind) {
            "approvedFull" -> stringResource(R.string.leave_day_approved_full, spoken)
            "approvedHalf" -> stringResource(R.string.leave_day_approved_half, spoken)
            "pendingFull", "pendingHalf" -> stringResource(R.string.leave_day_pending, spoken)
            else -> spoken
        }
    }
    Box(
        Modifier.fillMaxSize().clip(shape).background(fill)
            .then(if (onDay != null) Modifier.clickable(role = Role.Button) { onDay(cell) } else Modifier)
            .then(if (border != null) Modifier.border(1.5.dp, border, shape) else if (cell.isToday) Modifier.border(2.dp, LeavePalette.Ring, shape) else Modifier)
            .semantics { contentDescription = dayLabel }
            .testTag("$tag.day.${cell.dayKey}"),
        contentAlignment = Alignment.Center,
    ) {
        Text("${cell.day}", style = MaterialTheme.typography.bodyMedium, fontWeight = if (cell.isToday) FontWeight.Black else FontWeight.SemiBold, color = PPInk.textFor(text), modifier = Modifier.spokenByItsRow())
        if (cell.colour == LeaveCalendarColour.BANK_HOLIDAY) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(5.dp).clip(CircleShape).background(LeavePalette.Violet).testTag("$tag.day.${cell.dayKey}.bankHoliday"))
        }
    }
}

/**
 * iOS's half-day face: `LinearGradient(stops: [top at 0.5, bottom at 0.5], startPoint: .topLeading, endPoint:
 * .bottomTrailing)`, a hard split along the diagonal from the top left corner to the bottom right corner of the cell.
 */
internal fun leaveHalfDayBrush(top: Color, bottom: Color): Brush =
    Brush.linearGradient(0.5f to top, 0.5f to bottom, start = Offset.Zero, end = Offset.Infinite)

/**
 * iOS `teamRequestCard`: initials, name, a violet "Cancellation" tag, the dates and day count with "Also off: …"
 * (`leaveAlsoOff`, 1.144.0 P20) in a soft box, a left stripe (amber for a request, violet for a cancellation) and the
 * decision buttons ([WaitingDecisionButtons], when [decisions] is given). The trade is the person's Team row's, and
 * "Remaining after" is `leaveRemainingAfterText`'s, there once their balance is in.
 *
 * [onHub]: the same card on the Tasks hub, with the first line of iOS `HolidayApprovalTaskCard` in place of the violet tag,
 * "Operative" for somebody without a name, and the refusing button in red, as there.
 */
@Composable
internal fun WaitingCard(row: LeaveRow, tag: String, decisions: LeaveDecisionsBinding? = null, onHub: Boolean = false) {
    val cancellation = row.cancellation
    val name = row.name ?: if (onHub) stringResource(R.string.leave_approvals_someone) else ""
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(20.dp)).background(LeavePalette.Card)
            .border(1.dp, LeavePalette.Line, RoundedCornerShape(20.dp)).testTag(tag),
    ) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(if (cancellation) LeavePalette.Violet else LeavePalette.Amber))
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (onHub) ApprovalHeading(cancellation, tag)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clip(CircleShape).background(LeavePalette.LeaveTint), contentAlignment = Alignment.Center) {
                    Text(initials(name), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.ExtraBold, color = LeavePalette.LeaveText)
                }
                Spacer(Modifier.width(10.dp))
                // iOS `Text(name)` (HolidayView.swift:791): no line limit; the trade under it in `.footnote`.
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink, modifier = Modifier.testTag("$tag.name"))
                    row.trade?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.trade")) }
                }
                if (cancellation && !onHub) {
                    Text(
                        stringResource(R.string.leave_cancellation_tag),
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold, color = PPInk.VioletText,
                        modifier = Modifier.clip(CircleShape).background(LeavePalette.VioletTint).padding(horizontal = 8.dp, vertical = 4.dp).testTag("$tag.cancellation"),
                    )
                }
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(LeavePalette.Soft).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.dates, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink, modifier = Modifier.testTag("$tag.dates"))
                row.remainingAfter?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.remainingAfter")) }
                // iOS: `.footnote.weight(.semibold)`, amber.
                row.alsoOff?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(LeavePalette.Amber), modifier = Modifier.testTag("$tag.alsoOff")) }
            }
            decisions?.let { WaitingDecisionButtons(row, tag, it, redRefusal = onHub) }
        }
    }
}

/**
 * One leave record on My leave or a Team person's page (iOS `HolidayRowView`): its days, slot, status word in its colour, "Pending sync", the
 * manager's note, and what it offers. Every word is `leavePhoneLists`'; the tones are the app's own colours, and the
 * words take each tone's text variant ([PPInk.textFor]): amber, green and red words on the card were 3.10, 3.01 and
 * 4.54:1 in light mode.
 */
@Composable
internal fun LeaveListCard(
    row: LeaveListRow,
    tag: String,
    /** iOS `HolidayRowView`'s "Request cancellation" button; null shows none. */
    onRequestCancellation: (() -> Unit)? = null,
    /** iOS `HolidayRowView` with `actionTitle: "Remove"` (a self-booker, 1.133.0 P300); null shows none. */
    onRemove: (() -> Unit)? = null,
    actionEnabled: Boolean = true,
) {
    val colour = when (row.tone) {
        LeaveRowTone.AMBER -> LeavePalette.Amber
        LeaveRowTone.GREEN -> LeavePalette.Approved
        LeaveRowTone.RED -> LeavePalette.Red
        else -> LeavePalette.Ink2
    }
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(20.dp)).background(LeavePalette.Card)
            .border(1.dp, LeavePalette.Line, RoundedCornerShape(20.dp)).testTag(tag),
    ) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(colour))
        // iOS `VStack(spacing: 4)`: `.body` semibold, `.footnote`, `.caption` bold.
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = 0.sp), fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink, modifier = Modifier.testTag("$tag.title"))
            Text(row.slot, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.slot"))
            Text(row.statusText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.textFor(colour), modifier = Modifier.testTag("$tag.status"))
            // iOS `PendingSyncIndicator(leave:)`: the shared badge with the rulebook's word.
            row.pendingSync?.let { PendingSyncBadge(it, "$tag.pendingSync") }
            // iOS `HolidayRowView`: `leaveDecisionNoteText`'s "Manager note: …" under the status, caption size, secondary ink.
            row.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.note")) }
            onRequestCancellation?.let { RequestCancellationButton(actionEnabled, "$tag.requestCancellation", it) }
            onRemove?.let { RemoveOwnLeaveButton(actionEnabled, "$tag.remove", it) }
            // iOS: with no button, leave whose cancellation is waiting says who it waits for, in violet.
            row.waiting?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.VioletText, modifier = Modifier.testTag("$tag.cancellationWaiting")) }
        }
    }
}

/** iOS `HolidayView` :637–651: "Book time off", what tapping does, and the no-line-manager notice for a request. */
@Composable
private fun BookTimeOffHeader(book: BookTimeOffUi) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp).testTag("leave.book"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.leave_book_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = LeavePalette.Ink, modifier = Modifier.testTag("leave.book.title"))
        Text(
            stringResource(if (book.selfBooks) R.string.leave_book_intro_self else R.string.leave_book_intro_request),
            style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("leave.book.intro"),
        )
        if (book.noLineManagerNotice) {
            Text(
                stringResource(R.string.leave_book_no_line_manager),
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink2,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LeavePalette.Soft).padding(12.dp).testTag("leave.noLineManagerNotice"),
            )
        }
    }
}

/**
 * iOS `HolidayView.submitButton`: the picked days (`FlowDayChips`), the total and "Remaining after", the allowance warning
 * (P56), and Submit. Every figure and sentence is the rulebook's; this only lays them out.
 */
@Composable
private fun BookTimeOffSubmit(book: BookTimeOffUi, actions: BookActions) {
    Column(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp).testTag("leave.book.submitSection"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (book.chips.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                book.chips.forEach { chip -> PickChip(chip, actions) }
            }
            when (val preview = book.preview) {
                is BookPreviewUi.Shown -> {
                    val card = Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(LeavePalette.Soft).padding(12.dp).testTag("leave.book.total")
                    val total = @Composable {
                        Text(
                            stringResource(if (preview.oneDay) R.string.leave_book_total_one else R.string.leave_book_total_many, preview.total),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink,
                            modifier = Modifier.testTag("leave.book.totalDays"),
                        )
                    }
                    val remaining = preview.remainingAfter
                    if (remaining == null) Box(card) { total() }
                    // Picks of another leave year name each year ("0.5 in Jan 2026 – Dec 2026, 23 in Jan 2027 – Dec 2027", 1.201.0):
                    // that wraps beside the days picked, or goes under them where a word would be split.
                    else BesideOrUnder(8.dp, card, atEdge = true, endWraps = true) {
                        total()
                        Column(horizontalAlignment = Alignment.End) {
                            Text(stringResource(R.string.leave_book_remaining_after), style = MaterialTheme.typography.labelMedium, color = LeavePalette.Ink2, textAlign = TextAlign.End)
                            Text(
                                remaining, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End,
                                color = if (preview.over) PPInk.textFor(LeavePalette.Red) else LeavePalette.Ink,
                                modifier = Modifier.testTag("leave.book.remainingAfter"),
                            )
                        }
                    }
                    // The allowance warning only (P56); a day already taken is said by the alert after Submit, as iOS.
                    preview.warning?.let { words ->
                        Text(
                            words, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LeavePalette.RedTint).padding(12.dp)
                                .testTag("leave.book.warning"),
                        )
                    }
                }
                BookPreviewUi.Unavailable -> NoticeWithRetry("leave.book")
                BookPreviewUi.None -> Unit
            }
        }
        // Whether a day is already taken cannot be asked of leave that was not read. Without a signal the request waits and is checked
        // against the server's leave before it is sent.
        val unread = book.leaveUnread != null
        val online = LocalPhoneOnline.current
        if (unread) Text(
            stringResource(if (online) R.string.leave_book_not_read else R.string.leave_book_not_read_offline),
            style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("leave.book.notRead"),
        )
        SubmitButton(book, held = unread && online, actions.onSubmit)
    }
}

/** One `FlowDayChips` row: the day in blue, Full / AM / PM, and ×. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PickChip(chip: LeavePickChip, actions: BookActions) {
    val removeLabel = stringResource(R.string.leave_book_remove, chip.label)
    // iOS `FlowDayChips` row: the day at its own width, then the slot buttons and ×. At large text or on a small phone
    // the buttons go under the day and the day wraps only between words (SwiftUI's `Text` in an `HStack`), never mid-word.
    FlowRow(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(LeavePalette.Blue.copy(alpha = 0.12f)).padding(8.dp).testTag("leave.book.chip.${chip.dayKey}"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            chip.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.textFor(LeavePalette.Blue),
            modifier = Modifier.padding(end = 8.dp).testTag("leave.book.chip.${chip.dayKey}.label"),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.clip(RoundedCornerShape(9.dp)).background(LeavePalette.Card).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                SlotButton(chip, HolidayTimeSlot.FULL_DAY, stringResource(R.string.leave_book_slot_full), actions)
                SlotButton(chip, HolidayTimeSlot.AM, stringResource(R.string.leave_book_slot_am), actions)
                SlotButton(chip, HolidayTimeSlot.PM, stringResource(R.string.leave_book_slot_pm), actions)
            }
            Icon(
                Icons.Rounded.Close, contentDescription = removeLabel, tint = LeavePalette.Ink,
                modifier = Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button) { actions.onRemove(chip.dayKey) }.padding(6.dp)
                    .testTag("leave.book.chip.${chip.dayKey}.remove"),
            )
        }
    }
}

@Composable
private fun SlotButton(chip: LeavePickChip, slot: String, title: String, actions: BookActions) {
    val on = chip.slot == slot
    Text(
        title,
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold,
        color = if (on) Color.White else LeavePalette.Ink2,
        modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(if (on) LeavePalette.SelectedFill else Color.Transparent)
            .clickable(role = Role.RadioButton) { actions.onSlot(chip.dayKey, slot) }
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .semantics { selected = on }
            .testTag("leave.book.chip.${chip.dayKey}.${title.lowercase()}"),
    )
}

/** Submit (iOS: paper plane for a request, a tick to book; a spinner while saving; grey until a day is picked). */
@Composable
private fun SubmitButton(book: BookTimeOffUi, held: Boolean, onSubmit: () -> Unit) {
    val enabled = book.chips.isNotEmpty() && !book.saving && !held
    val savingLabel = stringResource(R.string.leave_book_saving)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (book.chips.isNotEmpty() && !held) LeavePalette.LeaveFill else LeavePalette.Ink2.copy(alpha = 0.45f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onSubmit)
            .padding(vertical = 14.dp)
            .then(if (book.saving) Modifier.semantics { contentDescription = savingLabel } else Modifier)
            .testTag("leave.paperplaneFill"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (book.saving) {
            CircularProgressIndicator(Modifier.size(20.dp).testTag("leave.book.saving"), strokeWidth = 2.dp, color = Color.White)
        } else {
            Icon(if (book.selfBooks) Icons.Rounded.CheckCircle else Icons.AutoMirrored.Rounded.Send, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(book.submitLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.testTag("leave.book.submit"))
        }
    }
}
