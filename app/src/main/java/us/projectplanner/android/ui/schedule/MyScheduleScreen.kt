package us.projectplanner.android.ui.schedule

import java.io.File
import java.util.UUID
import android.content.Context
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WbSunny
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.notReadLine
import us.projectplanner.android.ui.components.spokenAsChosen
import us.projectplanner.android.ui.components.spokenFor
import us.projectplanner.android.ui.home.CalendarStub
import us.projectplanner.android.ui.booking.BookingEditNotice
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingHoursEditor
import us.projectplanner.android.ui.booking.BookingLeaveGateHost
import us.projectplanner.android.ui.booking.PendingSyncMark
import us.projectplanner.android.ui.booking.TextThenControls
import us.projectplanner.android.ui.dates.ChooseDayDialog
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.components.widestWord
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

@Composable
fun MyScheduleScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: MyScheduleViewModel,
    /** The page's `dayKey` argument (a notification's day; known issue #52): the visit opens on it. Null: today. */
    dayKey: String? = null,
    onClose: () -> Unit,
    onOpenWarnings: () -> Unit,
    /**
     * "+ Add booking" in the manager view: "Book yourself in" on these days (`YYYY-MM-DD`, sorted): the days picked with
     * "Book more than one day", else the day shown.
     */
    onAddBooking: (List<String>) -> Unit = {},
    /** The manager view's leave row: the Annual leave tab (iOS `openHoliday`). */
    onOpenLeave: () -> Unit = {},
) = MySchedulePage(viewModel, open = { visit -> viewModel.open(session, shared, visit, dayKey) }, session, onClose, onOpenWarnings, onAddBooking, onOpenLeave)

/** [MyScheduleScreen] with how a visit opens and how a file is shared (tests answer for themselves). */
@Composable
internal fun MySchedulePage(
    viewModel: MyScheduleViewModel,
    open: (visit: String) -> Unit,
    session: Session,
    onClose: () -> Unit,
    onOpenWarnings: () -> Unit,
    onAddBooking: (List<String>) -> Unit = {},
    onOpenLeave: () -> Unit = {},
    /** Opens the share sheet; false: none could be opened. */
    share: (Context, File) -> Boolean = ::shareCalendarFile,
) {
    // This visit of the page (kept across rotation and Warnings above it, new when My Schedule is opened again).
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, visit) { open(visit) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val latest by viewModel.ui.collectAsStateWithLifecycle()
    // Until this visit has started, the view model may still hold the last visit's day: never show it.
    val ui = if (shown == visit) latest else MyScheduleUi.Loading
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val daysMessage by viewModel.daysMessage.collectAsStateWithLifecycle()
    val calendar by viewModel.calendarExport.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The week's file goes to the share sheet once (a rotation does not share it again).
    ShareOnceUnlocked(calendar.share) { file ->
        viewModel.calendarShared()
        if (!share(context, file)) viewModel.calendarPageBack()
    }
    // Back from the share sheet: the button can be pressed again. Until then a quick second press opens no second sheet.
    LifecycleResumeEffect(Unit) {
        viewModel.calendarPageBack()
        onPauseOrDispose { }
    }
    Box(Modifier.fillMaxSize()) {
        // While Edit booking is open the page underneath is hidden from TalkBack (the editor also takes every touch).
        Box(if (editor != null) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
            MyScheduleContent(
                ui,
                onClose = onClose,
                onShift = viewModel::shift,
                onSelect = viewModel::tapDay,
                onPickDay = viewModel::pickDay,
                onOpenWarnings = onOpenWarnings,
                onEdit = { b -> viewModel.openEditor(b.id, labour = b.kind == MyScheduleViewModel.LABOUR) },
                onDelete = { b -> viewModel.deleteRow(b.id, labour = b.kind == MyScheduleViewModel.LABOUR) },
                notice = notice,
                onNoticeShown = viewModel::noticeShown,
                onAddBooking = onAddBooking,
                onOpenLeave = onOpenLeave,
                onToggleMultiDay = viewModel::toggleMultiDay,
                onClearDays = viewModel::clearDays,
                daysMessage = daysMessage,
                onDaysMessageDone = viewModel::daysMessageShown,
                onAddToCalendar = viewModel::addWeekToCalendar,
                calendarNotice = calendar.notice,
                onCalendarNoticeDone = viewModel::calendarNoticeShown,
                onCalendarShareAnyway = viewModel::calendarShareAnyway,
            )
        }
        // Edit booking over the page (iOS presents it as a sheet); its own back closes it first.
        editor?.let { BookingHoursEditor(it) }
        // "Check these days" after Save, when the booking's slot or times change and they clash with leave (#56).
        BookingLeaveGateHost(viewModel.leaveGate)
    }
}

/** The screen for one state, with no live data (tests). */
@Composable
internal fun MyScheduleContent(
    ui: MyScheduleUi,
    onClose: () -> Unit,
    onShift: (Int) -> Unit,
    onSelect: (String) -> Unit,
    onOpenWarnings: () -> Unit,
    /** A day picked in "Choose a day": the picker's UTC-midnight millis (the view model reads them, `PickedDay`). */
    onPickDay: (Long) -> Unit = {},
    onEdit: (ScheduleBookingUi) -> Unit = {},
    onDelete: (ScheduleBookingUi) -> Unit = {},
    notice: BookingEditRouting.Notice? = null,
    onNoticeShown: (Long) -> Unit = {},
    onAddBooking: (List<String>) -> Unit = {},
    /** "Book more than one day" / "Booking N days" (iOS `isMultiDaySelectionEnabled.toggle()`). */
    onToggleMultiDay: () -> Unit = {},
    /** "Clear" while it is on (iOS `selectedDates = []`). */
    onClearDays: () -> Unit = {},
    /** iOS's "Choose days" alert: `WEEKEND_WEEKDAY_MIX_MESSAGE` after a day that would mix weekdays and weekend days. */
    daysMessage: String? = null,
    onDaysMessageDone: () -> Unit = {},
    /** "Add this week to Calendar" for the week shown (its first day). */
    onAddToCalendar: (String) -> Unit = {},
    /** The "Calendar" alert (an empty week, a booking left out, or a failure) until OK. */
    calendarNotice: WeekCalendarNotice? = null,
    onCalendarNoticeDone: () -> Unit = {},
    onCalendarShareAnyway: () -> Unit = {},
    /** The manager view's leave row opens Annual leave (iOS posts `openHoliday`). */
    onOpenLeave: () -> Unit = {},
) {
    // The marker's box, kept when the phone is turned.
    var marker by rememberSaveable(stateSaver = ClashMarkerUi.Saver) { mutableStateOf(null) }
    // "Choose a day" (iOS `showingDayPicker`), kept across rotation.
    var choosingDay by rememberSaveable { mutableStateOf(false) }
    // The row trash deletes at once, as iOS (`MyScheduleView.swift:333–343`, :1926–1931, :1965–1970; owner decision
    // 14 Dec, Q22: match the iPhone). Edit booking's own trash still asks first, as iOS's (BookingHoursEditSheet.swift:1008–1021).
    val rowActions = RowActions(onEdit = onEdit, onDelete = onDelete)
    // iOS pins the operative week's calendar button under the scrolling days (`MyScheduleView.swift:3013`).
    val pinned = (ui as? MyScheduleUi.Ready)?.takeIf { it.operative }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val state: PageState<MyScheduleUi.Ready> = when (ui) {
                MyScheduleUi.Loading -> PageState.Loading
                MyScheduleUi.RulesUnavailable -> PageState.RulesUnavailable
                MyScheduleUi.Locked -> PageState.Ready(MyScheduleUi.Ready(false, "", "", "", "", emptyList(), false))
                is MyScheduleUi.Ready -> PageState.Ready(ui, ui.offline)
            }
            PPPage(
                title = stringResource(R.string.schedule_title),
                tag = "schedule",
                onBack = onClose,
                header = {
                    when {
                        ui is MyScheduleUi.Ready && ui.operative -> {
                            WeekNavigator(ui, onShift)
                            WeekStats(ui)
                        }
                        ui is MyScheduleUi.Ready -> {
                            DayNavigator(ui, onShift, onPickDay = { choosingDay = true })
                            DayStats(ui)
                            MultiDayPills(ui.multiDays, onToggleMultiDay, onClearDays)
                            // iOS shows the day strip only while "Book more than one day" is on (`MyScheduleView.swift:1811–1813`).
                            if (ui.multiDays != null) WeekStrip(ui, onSelect)
                        }
                    }
                },
            ) {
                if (ui is MyScheduleUi.Locked) {
                    item {
                        PPCard(tag = "schedule.locked") {
                            // iOS `MyScheduleView.swift:768–779`: the big lock over the words, in the middle.
                            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                IconTile(Icons.Rounded.Lock, PPFamily.System, size = 58.dp, lifted = true)
                                Text(stringResource(R.string.schedule_locked), style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    return@PPPage
                }
                stateItems(state, "schedule", readOnlyOffline = true) { ready ->
                    if (ready.operative) operativeWeek(ready) { marker = it } else managerDay(ready, rowActions, onAddBooking, onAddToCalendar, onOpenLeave) { marker = it }
                }
            }
            BookingEditNotice(notice, onNoticeShown, tag = "schedule.notice", modifier = Modifier.align(Alignment.BottomCenter))
        }
        if (pinned != null) Box(Modifier.background(PPInk.Page).navigationBarsPadding()) {
            AddToCalendarButton(pinned, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), onAddToCalendar)
        }
    }
    // Manager view only (iOS `MyScheduleDayNavigatorCard`); it closes as soon as a day is picked (`onDayPicked`).
    val pickable = (ui as? MyScheduleUi.Ready)?.takeUnless { it.operative }
    if (choosingDay && pickable != null) {
        ChooseDayDialog(selectedKey = pickable.selectedKey, onPicked = onPickDay, onDismiss = { choosingDay = false })
    }
    daysMessage?.let { message ->
        // iOS `.alert("Choose days")` with OK (`MyScheduleView.swift`, `weekendMixMessage`).
        AlertDialog(
            onDismissRequest = onDaysMessageDone,
            modifier = Modifier.testTag("schedule.daysMessage"),
            title = { Text(stringResource(R.string.schedule_choose_days)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = onDaysMessageDone, modifier = Modifier.testTag("schedule.daysMessage.ok")) { Text(stringResource(R.string.schedule_ok)) }
            },
        )
    }
    calendarNotice?.takeUnless { LocalAppLockCovering.current }?.let { notice ->
        // Some bookings may be missing and there is a file: said first, shared only on "Share".
        val shareable = (notice as? WeekCalendarNotice.MayBeMissing)?.file != null
        // iOS `.alert("Calendar")` with OK (`MyScheduleView.swift`, `calendarExportMessage`).
        AlertDialog(
            onDismissRequest = onCalendarNoticeDone,
            modifier = Modifier.testTag("schedule.calendar.notice"),
            title = { Text(stringResource(R.string.schedule_calendar_title)) },
            text = {
                Text(when (notice) {
                    is WeekCalendarNotice.Message -> notice.text
                    WeekCalendarNotice.RulesUnavailable -> stringResource(R.string.engine_failed)
                    WeekCalendarNotice.Failed -> stringResource(R.string.schedule_calendar_failed)
                    is WeekCalendarNotice.MayBeMissing -> listOf(stringResource(R.string.schedule_calendar_may_be_missing), notice.leftOutMessage).filter(String::isNotBlank).joinToString(" ")
                })
            },
            confirmButton = {
                if (shareable) {
                    TextButton(onClick = onCalendarShareAnyway, modifier = Modifier.testTag("schedule.calendar.notice.share")) { Text(stringResource(R.string.viewer_share)) }
                } else {
                    TextButton(onClick = onCalendarNoticeDone, modifier = Modifier.testTag("schedule.calendar.notice.ok")) { Text(stringResource(R.string.schedule_ok)) }
                }
            },
            dismissButton = if (!shareable) null else {
                { TextButton(onClick = onCalendarNoticeDone, modifier = Modifier.testTag("schedule.calendar.notice.cancel")) { Text(stringResource(R.string.cancel)) } }
            },
        )
    }
    marker?.let { m ->
        AlertDialog(
            onDismissRequest = { marker = null },
            modifier = Modifier.testTag("schedule.marker.sheet"),
            // iOS's tile: grey once the clash is approved, red until then (MyScheduleClashMarkerViews.swift:62–67).
            icon = { Box(Modifier.testTag("schedule.marker.icon")) { IconTile(Icons.Rounded.Warning, if (m.approved) PPFamily.System else PPFamily.Alert, size = 44.dp, lifted = true) } },
            // iOS clash marker sheet title: `.title2` rounded bold (MyScheduleClashMarkerViews.swift:68–70).
            title = { Text(m.title, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded) },
            text = { Text(m.message) },
            confirmButton = {
                m.actionLabel?.let { label ->
                    TextButton(onClick = { marker = null; onOpenWarnings() }, modifier = Modifier.testTag("schedule.marker.action")) { Text(label) }
                }
            },
            dismissButton = {
                TextButton(onClick = { marker = null }, modifier = Modifier.testTag("schedule.marker.close")) { Text(stringResource(R.string.schedule_close)) }
            },
        )
    }
}

// MARK: Manager view

@Composable
private fun DayNavigator(ui: MyScheduleUi.Ready, onShift: (Int) -> Unit, onPickDay: () -> Unit) {
    Row(Modifier.padding(top = 14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundArrow(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.schedule_previous_day), "schedule.previous") { onShift(-1) }
        // The caption and the day open "Choose a day" (iOS `onSelectDay: { showingDayPicker = true }`).
        Column(
            Modifier.weight(1f).padding(horizontal = 10.dp).heightIn(min = 44.dp)
                .clickable(role = Role.Button, onClick = onPickDay).testTag("schedule.pickDay"),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                stringResource(if (ui.selectedKey == ui.todayKey) R.string.schedule_today_caption else R.string.schedule_day_caption),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // iOS `MyScheduleDayNavigatorCard`: `.title2` rounded bold, one line that shrinks; to 63 % as Daily overview's.
                    ScheduleFormat.dayTitle(ui.selectedKey), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = IosLineLimitShrink(MaterialTheme.typography.headlineSmall.fontSize, minScale = 0.63f),
                    modifier = Modifier.weight(1f, fill = false).testTag("schedule.day"),
                )
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = PPColor.OnNavySecondary, modifier = Modifier.size(16.dp))
            }
        }
        RoundArrow(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.schedule_next_day), "schedule.next") { onShift(1) }
    }
}

/**
 * iOS `dayStrip` / `dayButton` (`MyScheduleView.swift:1651–1718`; owner decision 14 Dec, match the iPhone): a sideways
 * scrolling row (`ScrollView(.horizontal)`, :1652) of fixed 48 × 64 tiles (:1695) 8 apart (:1653), 10 above and below
 * (:1660). It runs edge to edge across the navy header, under its 16 gutter, with its tiles starting 16 in (iOS: the
 * `ScrollView` padded by −16 at the sides, its row by 16, :1658–1662). Each tile: the weekday
 * (caption2, semibold), the day number (title2, 22, semibold, bold when chosen, tabular digits, in the rounded design,
 * :1677–1679: Android draws it in Nunito, [PPFont.Rounded], the owner's 14 Dec stand-in for SF Rounded, known
 * issue #136) and a row of dots 6 tall
 * (leave, bookings), 4 apart (:1672–1693). The chosen day is a white tile with navy text (:1675, :1680, :1696). iOS sets no
 * line limit or minimumScaleFactor: at large text the words keep their size and the tile does not grow; what does not
 * fit is clipped by the strip, as iOS's `ScrollView` clips its content.
 */
@Composable
private fun WeekStrip(ui: MyScheduleUi.Ready, onSelect: (String) -> Unit) {
    Row(
        Modifier
            .padding(vertical = 10.dp)
            .fillMaxWidth()
            // iOS `.padding(.horizontal, -PPMetrics.screenGutter)` (:1662): 16 wider on each side than the header's content.
            .layout { measurable, constraints ->
                val gutter = StripGutter.roundToPx()
                val placeable = measurable.measure(constraints.offset(horizontal = 2 * gutter))
                layout(constraints.constrainWidth(placeable.width - 2 * gutter), placeable.height) { placeable.place(-gutter, 0) }
            }
            .clipToBounds()
            .testTag("schedule.strip")
            .horizontalScroll(rememberScrollState())
            // iOS `.padding(.horizontal, PPMetrics.screenGutter)` on the row (:1658).
            .padding(horizontal = StripGutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (day in ui.days) {
            val on = day.dayKey == ui.selectedKey
            // "Book more than one day": a picked day has a 2-wide glow outline (iOS `isMultiSelected`, :1704–1709).
            val picked = ui.multiDays?.contains(day.dayKey) == true
            val shape = RoundedCornerShape(14.dp)
            Box(
                Modifier.size(48.dp, 64.dp)
                    .background(if (on) Color.White else PPColor.OnNavyFill, shape)
                    .border(if (picked) 2.dp else 0.5.dp, if (picked) PPColor.Glow else PPColor.OnNavyStroke, shape)
                    .clickable(role = Role.Tab) { onSelect(day.dayKey) }
                    .spokenAsChosen(if (ui.multiDays != null) picked else on)
                    .testTag("schedule.strip.${day.dayKey}"),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    // As iOS's `frame(width: 48, height: 64)`: the content keeps its own height, centred on the tile.
                    Modifier.wrapContentHeight(unbounded = true),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        ScheduleFormat.weekday(day.dayKey), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                        color = if (on) PPColor.Navy.copy(alpha = 0.65f) else PPColor.OnNavySecondary, textAlign = TextAlign.Center,
                    )
                    Text(
                        ScheduleFormat.dayNumber(day.dayKey), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                        fontFamily = PPFont.Rounded, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (on) PPColor.Navy else Color.White, textAlign = TextAlign.Center,
                    )
                    Row(Modifier.height(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (day.leaveSlot != null) Dot(PPFamily.Trade.top, stringResource(R.string.schedule_annual_leave), "schedule.strip.${day.dayKey}.leave")
                        if (day.hasBookings) Dot(PPColor.Glow, stringResource(R.string.schedule_strip_booked), "schedule.strip.${day.dayKey}.booked")
                    }
                }
            }
        }
    }
}

/**
 * iOS `managerNavyHeader`'s multi-day row (`MyScheduleView.swift:1782–1809`): "Book more than one day" (calendar) or
 * "Booking N days" (a filled tick; N is at least 1) on the left, and "Clear" (✕) on the right while it is on; 18 above.
 */
@Composable
private fun MultiDayPills(picked: List<String>?, onToggle: () -> Unit, onClear: () -> Unit) {
    // At the largest text on a small phone the left pill would take the whole row and squeeze "Clear" to one letter:
    // it may only shrink (and wrap its own words), and "Clear" keeps the width its word needs.
    Row(
        Modifier.padding(top = 18.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OnNavyPill(
            text = if (picked == null) stringResource(R.string.schedule_book_more_days) else pluralStringResource(R.plurals.schedule_booking_days, maxOf(picked.size, 1), maxOf(picked.size, 1)),
            icon = if (picked == null) Icons.Rounded.CalendarToday else Icons.Rounded.CheckCircle,
            tag = "schedule.multiDay",
            onClick = onToggle,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (picked != null) {
            Spacer(Modifier.width(8.dp))
            OnNavyPill(stringResource(R.string.schedule_clear_days), Icons.Rounded.Close, "schedule.clearDays", onClear)
        }
    }
}

/** iOS `PPOnNavyPill`: a glass capsule with a hairline, a 14 icon and semibold white words (as Daily Overview's). */
@Composable
private fun OnNavyPill(text: String, icon: ImageVector, tag: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(CircleShape)
            .background(PPColor.OnNavyFill)
            .border(0.5.dp, PPColor.OnNavyStroke, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

/** iOS `PPMetrics.screenGutter`: the header's side padding (`PPPage`), which the week strip runs under. */
private val StripGutter = 16.dp

@Composable
private fun Dot(colour: Color, spoken: String, tag: String) =
    Box(Modifier.size(6.dp).clip(CircleShape).background(colour).semantics { contentDescription = spoken }.testTag(tag))

private fun LazyListScope.managerDay(ui: MyScheduleUi.Ready, actions: RowActions, onAddBooking: (List<String>) -> Unit, onAddToCalendar: (String) -> Unit, onOpenLeave: () -> Unit, onMarker: (ClashMarkerUi) -> Unit) {
    val day = ui.selected ?: return
    day.hours?.let { hours -> item(key = "hours-${day.dayKey}") { ScheduleHoursCard(day, hours, Modifier.padding(top = 8.dp)) } }
    if (day.leaveSlot != null) {
        item { SectionTitle(stringResource(R.string.schedule_annual_leave_section)) }
        item { LeaveRow(day, onOpenLeave) }
    }
    item { SectionTitle(stringResource(R.string.schedule_bookings_section)) }
    if (!day.hasBookings && ui.bookingsUnread != null) item { NotReadCard(ui.bookingsUnread, "schedule") }
    else if (!day.hasBookings) {
        // iOS: the grey calendar tile, then the words.
        item {
            PPCard(radius = 20.dp, tag = "schedule.empty") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconTile(Icons.Rounded.CalendarToday, PPFamily.System)
                    Spacer(Modifier.width(13.dp))
                    Text(stringResource(R.string.schedule_no_bookings_day), style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2)
                }
            }
        }
    } else {
        for (b in day.attendance) item(key = "a-${b.id}") { BookingRow(b, onMarker, actions, ui.pendingLabel) }
    }
    // iOS `dashedAddBookingButton` under the Bookings (`MyScheduleView.swift:1728–1748`, :1907–1908).
    // With "Book more than one day" on and days picked, those days; else the day shown (iOS `onBook`'s `daysToBook`).
    item(key = "addBooking") { AddBookingButton { onAddBooking(ui.multiDays?.takeIf { it.isNotEmpty() } ?: listOf(day.dayKey)) } }
    if (day.onSite.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.schedule_projects_section)) }
        for (b in day.onSite) item(key = "o-${b.id}") { BookingRow(b, onMarker, actions, ui.pendingLabel) }
    }
    // iOS's footnote under the sections (:1938–1943).
    item(key = "addBookingHint") {
        Text(
            stringResource(R.string.schedule_add_booking_hint),
            style = MaterialTheme.typography.bodySmall,
            color = PPInk.Ink2,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp).testTag("schedule.addBookingHint"),
        )
    }
    // iOS `addManagerWeekToCalendarButton`, the last thing on the page (:1961, :2205).
    item(key = "addToCalendar") { AddToCalendarButton(ui, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp), onAddToCalendar) }
}

/**
 * iOS "Add this week to Calendar" (`MyScheduleView.swift:2205`, :3270): full width in the brand colour, a calendar icon and
 * semibold words, 14 above and below, at the row card radius. Its words are the rulebook's; without them the page says
 * the rules could not be loaded. While the week's bookings are still being downloaded it is greyed and says so (Schedule
 * booking's "Loading bookings…"): a file made now would miss some of them.
 */
@Composable
private fun AddToCalendarButton(ui: MyScheduleUi.Ready, modifier: Modifier, onClick: (String) -> Unit) {
    val label = ui.calendarButton
    if (label == null) {
        RulesUnavailableRow("schedule.addToCalendar", modifier = modifier, style = MaterialTheme.typography.bodySmall, wordsTag = "schedule.addToCalendar.unavailable")
        return
    }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (ui.bookingsLoading) PPInk.Card else PPInk.BrandFill)
            .clickable(enabled = !ui.bookingsLoading, role = Role.Button) { onClick(ui.weekStartKey) }
            .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp).testTag("schedule.addToCalendar"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (ui.bookingsLoading) PPInk.Ink2 else Color.White
        if (ui.bookingsLoading) CircularProgressIndicator(Modifier.size(20.dp), color = ink, strokeWidth = 2.dp)
        else Icon(Icons.Rounded.EditCalendar, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            if (ui.bookingsLoading) stringResource(R.string.schedule_booking_blocked_loading) else label,
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/**
 * iOS `dashedAddBookingButton`: "+ Add booking" in the brand colour, semibold, full width, 14 above and below, on the card
 * colour with a dashed brand outline (45 %, 1.2 wide, dashes 5 and 4) at the row card radius.
 */
@Composable
private fun AddBookingButton(onClick: () -> Unit) {
    val brand = PPColor.Brand
    val radius = 20.dp
    Text(
        stringResource(R.string.schedule_add_booking),
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.SemiBold,
        color = brand,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 9.dp, bottom = 5.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(radius))
            .background(PPInk.Card)
            .drawBehind {
                val stroke = 1.2.dp.toPx()
                val inset = stroke / 2
                drawRoundRect(
                    color = brand.copy(alpha = 0.45f),
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(radius.toPx()),
                    style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()), 0f)),
                )
            }
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 14.dp)
            .testTag("schedule.addBooking"),
    )
}

/** iOS's "Annual leave" card in the manager view: a row for each leave booking of the day, each opening Annual leave. */
@Composable
private fun LeaveRow(day: ScheduleDayUi, onOpen: () -> Unit) {
    PPCard(tag = "schedule.leave.${day.dayKey}") {
        LeaveRowLine(LeaveUi(day.leaveSlot.orEmpty(), day.leavePending), "schedule.leave.${day.dayKey}.open", onOpen)
        day.moreLeave.forEachIndexed { index, leave ->
            HorizontalDivider(Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = PPInk.Line)
            LeaveRowLine(leave, "schedule.leave.${day.dayKey}.open.${index + 2}", onOpen)
        }
    }
}

@Composable
private fun LeaveRowLine(leave: LeaveUi, tag: String, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(Icons.Rounded.WbSunny, PPFamily.Trade)
        Spacer(Modifier.width(12.dp))
        Text(
            stringResource(if (leave.pending) R.string.schedule_pending_annual_leave else R.string.schedule_annual_leave),
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f),
        )
        Text(leave.slot, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3)
    }
}

// MARK: Operative week

@Composable
private fun WeekNavigator(ui: MyScheduleUi.Ready, onShift: (Int) -> Unit) {
    Row(Modifier.padding(top = 14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundArrow(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.schedule_previous_week), "schedule.previousWeek") { onShift(-7) }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(stringResource(if (ui.isThisWeek) R.string.schedule_this_week else R.string.schedule_week), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary)
            // iOS `weekNavigation`: `.title2` rounded bold, monospaced digits (MyScheduleView.swift:3027–3030).
            Text(ScheduleFormat.range(ui.weekStartKey, ui.weekEndKey), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, modifier = Modifier.testTag("schedule.weekRange"))
        }
        RoundArrow(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.schedule_next_week), "schedule.nextWeek") { onShift(7) }
    }
}

private fun LazyListScope.operativeWeek(ui: MyScheduleUi.Ready, onMarker: (ClashMarkerUi) -> Unit) {
    for (day in ui.days) {
        item(key = "day-${day.dayKey}") {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp).testTag("schedule.dayBlock.${day.dayKey}"), verticalAlignment = Alignment.CenterVertically) {
                // iOS `PPCalendarStub`, then the day with "Today" under it (:3148–3165). The title says the same day.
                Box(Modifier.clearAndSetSemantics {}) { CalendarStub(ScheduleFormat.weekday(day.dayKey), ScheduleFormat.dayNumber(day.dayKey)) }
                Spacer(Modifier.width(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(ScheduleFormat.dayTitle(day.dayKey), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                    if (day.isToday) Text(stringResource(R.string.schedule_today), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.BlueText)
                }
            }
        }
        if (day.leaveSlot != null) item(key = "leave-${day.dayKey}") {
            PPCard(radius = 20.dp, tag = "schedule.leave.${day.dayKey}") {
                OperativeLeaveLine(LeaveUi(day.leaveSlot, day.leavePending, day.leaveHalf))
                // A morning and an afternoon booked apart: one line would name half of the leave (iOS `dayRow` has one, with no half).
                day.moreLeave.forEach { leave ->
                    HorizontalDivider(Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = PPInk.Line)
                    OperativeLeaveLine(leave)
                }
            }
        }
        if (!day.hasBookings && day.leaveSlot == null) {
            item(key = "none-${day.dayKey}") {
                if (ui.bookingsUnread != null) EmptyCard(notReadLine(ui.bookingsUnread), "schedule.unread.${day.dayKey}", radius = 20.dp)
                else if (ui.noBookings != null) EmptyCard(ui.noBookings, "schedule.none.${day.dayKey}", radius = 20.dp) else RulesUnavailableRow("schedule.none.${day.dayKey}")
            }
        }
        // iOS shows the hours only on a day with bookings (:3189).
        if (day.hasBookings) day.hours?.let { hours -> item(key = "hours-${day.dayKey}") { ScheduleHoursCard(day, hours) } }
        if (day.attendance.isNotEmpty()) {
            item(key = "cap-a-${day.dayKey}") { Caption(stringResource(R.string.schedule_your_attendance)) }
            for (b in day.attendance) item(key = "a-${day.dayKey}-${b.id}") { BookingRow(b, onMarker, pendingLabel = ui.pendingLabel) }
        }
        if (day.onSite.isNotEmpty()) {
            // iOS names them only when "Your attendance" is above (:3226).
            if (day.attendance.isNotEmpty()) item(key = "cap-o-${day.dayKey}") { Caption(stringResource(R.string.schedule_on_site)) }
            for (b in day.onSite) item(key = "o-${day.dayKey}-${b.id}") { BookingRow(b, onMarker, pendingLabel = ui.pendingLabel) }
        }
    }
}

@Composable
private fun Caption(text: String) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 2.dp))

// MARK: Shared rows

/** The manager view's row actions (iOS `MyScheduleBookingStripeRow`'s `onEdit` / `onDelete`). */
internal class RowActions(val onEdit: (ScheduleBookingUi) -> Unit, val onDelete: (ScheduleBookingUi) -> Unit)

/**
 * iOS `MyScheduleBookingStripeRow`: icon by location, place, times and hours, the booking's note, clash marker, then the OT chip at the end
 * (under them when it would split a word of the place, [TextThenControls]). With [actions] (the manager view), a row the
 * rulebook lets this person edit opens Edit booking from its title or the "Edit" link, and one it lets them delete shows
 * the trash. Operative-mode rows pass none and stay read only. A row whose booking still has a
 * change in the queue shows the "Pending sync" chip ([pendingLabel], the rulebook's word) in both views, as iOS.
 */
@Composable
internal fun BookingRow(b: ScheduleBookingUi, onMarker: (ClashMarkerUi) -> Unit, actions: RowActions? = null, pendingLabel: String? = null) {
    val (icon, family) = iconFor(b.kind)
    val canEdit = actions != null && b.canEdit
    val canDelete = actions != null && b.canDelete
    val titleStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
    val subtitleStyle = MaterialTheme.typography.bodySmall
    val subtitle = if (b.start != null && b.end != null) stringResource(R.string.schedule_booking_subtitle, b.start, b.end, b.hoursLabel) else b.hoursLabel
    val place: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f)
                    .then(if (canEdit && actions != null) Modifier.clickable(role = Role.Button) { actions.onEdit(b) }.testTag("schedule.booking.${b.id}.open")
                    // Nothing to press: TalkBack still reads the place, the times and the note as one, as on a row that opens.
                    else Modifier.semantics(mergeDescendants = true) {}),
            ) {
                // The whole place, over as many lines as it needs (iOS `.fixedSize(vertical: true)`); it was cut to one.
                Text(b.title, style = titleStyle, color = PPInk.Ink, modifier = Modifier.testTag("schedule.booking.${b.id}.title"))
                Text(subtitle, style = subtitleStyle, color = PPInk.Ink2, modifier = Modifier.testTag("schedule.booking.${b.id}.subtitle"))
                b.note?.let { Text(it, style = subtitleStyle, color = PPInk.Ink2, modifier = Modifier.testTag("schedule.booking.${b.id}.note")) }
                if (b.pendingSync && pendingLabel != null) PendingSyncMark(pendingLabel, b.pendingChange, tag = "schedule.booking.${b.id}.pendingSync")
            }
            b.marker?.let { m ->
                // TalkBack reads the marker's own title, "Booking clash" or "Clash approved" (iOS `.accessibilityLabel(marker.title)`).
                Box(
                    Modifier.size(MarkerSide).clip(CircleShape).clickable(role = Role.Button) { onMarker(m) }
                        .semantics { contentDescription = m.title }.testTag("schedule.booking.${b.id}.marker"),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Warning, contentDescription = null, tint = if (m.approved) PPInk.Slate else PPInk.Red) }
            }
        }
    }
    PPCard(radius = 20.dp, tag = "schedule.booking.${b.id}") {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, family)
            Spacer(Modifier.width(12.dp))
            val overtime = b.overtime
            if (overtime == null) {
                Box(Modifier.weight(1f)) { place() }
            } else {
                val marker = if (b.marker != null) with(LocalDensity.current) { MarkerSide.roundToPx() } else 0
                TextThenControls(
                    Modifier.weight(1f),
                    widestWord = maxOf(widestWord(b.title, titleStyle), widestWord(listOfNotNull(subtitle, b.note).joinToString(" "), subtitleStyle)) + marker,
                    // The rulebook's longest words take more lines: the place keeps half the row at any text size.
                    controlsShare = 0.5f,
                    text = place,
                    controls = { OvertimeChip(overtime, b.id, Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) },
                )
            }
        }
        if (actions != null && (canEdit || canDelete)) {
            HorizontalDivider(Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = PPInk.Line)
            Row(Modifier.padding(start = 52.dp, end = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (canEdit) {
                    TextButton(onClick = { actions.onEdit(b) }, modifier = Modifier.testTag("schedule.booking.${b.id}.edit")) {
                        Text(stringResource(R.string.schedule_edit), fontWeight = FontWeight.SemiBold, color = PPInk.Blue)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (canDelete) {
                    val label = spokenFor(stringResource(R.string.booking_edit_delete_a11y), b.title)
                    IconButton(onClick = { actions.onDelete(b) }, modifier = Modifier.semantics { contentDescription = label }.testTag("schedule.booking.${b.id}.delete")) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, tint = PPInk.Ink2)
                    }
                }
            }
        }
    }
}

/**
 * One leave booking of a day in the operative week. RULEBOOK §9: a half day says which half and its hours
 * (`leaveHalfDayLabel`), as the website; iOS `dayRow` names no part of the day. A full day is "Annual Leave" alone on both.
 */
@Composable
private fun OperativeLeaveLine(leave: LeaveUi) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(Icons.Rounded.WbSunny, PPFamily.Trade)
        Spacer(Modifier.width(12.dp))
        Text(
            when {
                leave.half -> stringResource(if (leave.pending) R.string.schedule_pending_leave_label else R.string.schedule_leave_label, leave.slot)
                else -> stringResource(if (leave.pending) R.string.schedule_pending_annual_leave else R.string.schedule_annual_leave)
            },
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
        )
    }
}

/** The clash marker's side. */
private val MarkerSide = 36.dp

/** iOS `MyScheduleAmberPill`: caption2 semibold on the amber tint. The capsule is drawn behind the words and never cuts them. */
@Composable
private fun OvertimeChip(overtime: String, bookingId: String, modifier: Modifier) = Text(
    stringResource(R.string.schedule_ot_chip, overtime),
    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText,
    modifier = modifier.testTag("schedule.booking.$bookingId.ot").background(PPFamily.Trade.top.copy(alpha = 0.16f), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
)

private fun iconFor(kind: String): Pair<ImageVector, PPFamily> = when (kind) {
    "office" -> Icons.Rounded.Business to PPFamily.Plan
    "working_from_home" -> Icons.Rounded.Home to PPFamily.People
    "site_survey" -> Icons.Rounded.Place to PPFamily.Trade
    "project", "labour" -> Icons.Rounded.Construction to PPFamily.Sites
    "small_work" -> Icons.Rounded.Build to PPFamily.Sites
    else -> Icons.Rounded.Place to PPFamily.System
}

@Composable
internal fun RoundArrow(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = Color.White) }
}
