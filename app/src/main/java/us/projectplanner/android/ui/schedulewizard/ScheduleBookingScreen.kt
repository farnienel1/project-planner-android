package us.projectplanner.android.ui.schedulewizard

import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.rounded.CheckCircle
import us.projectplanner.android.ui.booking.TimelineBar
import us.projectplanner.android.ui.booking.HoursBreakdownCard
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.UUID
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.BookingLeaveConflict
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.BlockUi
import us.projectplanner.android.ui.booking.BookingConfirmationSheet
import us.projectplanner.android.ui.booking.BookingEditorActions
import us.projectplanner.android.ui.booking.BookingHoursEditorContent
import us.projectplanner.android.ui.booking.BookingSaveOutcomeAlert
import us.projectplanner.android.ui.booking.CheckDaysUi
import us.projectplanner.android.ui.booking.ConflictKind
import us.projectplanner.android.ui.booking.ConflictRowUi
import us.projectplanner.android.ui.booking.InlineConflictRows
import us.projectplanner.android.ui.booking.MultiPersonBlocks
import us.projectplanner.android.ui.booking.TextThenControls
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedPills
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

/*
 * Schedule booking (slice S5): iOS ScheduleOperativeView.swift, reached from a job's Scheduling page ("Book people").
 * The words, order and states are the iPhone's; what is shown is [ScheduleBookingModel]'s, every answer the rulebook's.
 */

/** What the screen's controls do (one bundle, so the content can be hosted in tests). */
data class ScheduleBookingActions(
    val onBack: () -> Unit = {},
    val onMonth: (Int) -> Unit = {},
    val onDay: (String) -> Unit = {},
    val onQuick: (Int) -> Unit = {},
    val onSlot: (String) -> Unit = {},
    /** Start, End (iOS: they open the Hours sheet for everyone). */
    val onHours: () -> Unit = {},
    /** A person's row: their own hours (iOS `openPersonHours`). */
    val onPersonHours: (String) -> Unit = {},
    val onAddPeople: () -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onDecide: (String, String) -> Unit = { _, _ -> },
    val onConfirm: () -> Unit = {},
)

@Composable
fun ScheduleBookingScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: ScheduleBookingViewModel,
    jobId: String,
    kind: String?,
    onClose: () -> Unit,
    onBooked: (List<String>) -> Unit,
) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, jobId, visit) { viewModel.open(session, shared, jobId, kind, visit) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val model by viewModel.model.collectAsStateWithLifecycle()
    val closed by viewModel.closed.collectAsStateWithLifecycle()
    viewModel.asking.collectAsStateWithLifecycle()
    LaunchedEffect(closed) {
        val days = closed ?: return@LaunchedEffect
        viewModel.closeHandled()
        if (days.isNotEmpty()) onBooked(days)
        onClose()
    }
    val m = model.takeIf { shown == visit }
    if (m == null) {
        ScheduleBookingContent(ScheduleBookingUi.Loading, ScheduleBookingActions(onBack = onClose))
        return
    }
    val ui by m.ui.collectAsStateWithLifecycle()
    val picker by m.picker.collectAsStateWithLifecycle()
    val alert by m.alert.collectAsStateWithLifecycle()
    val confirmed by m.confirmed.collectAsStateWithLifecycle()
    val sheet by m.sheet.collectAsStateWithLifecycle()
    val actions = ScheduleBookingActions(
        onBack = onClose,
        onMonth = m::showMonth,
        onDay = m::toggleDay,
        onQuick = { days -> (ui as? ScheduleBookingUi.Ready)?.quickOptions?.firstOrNull { it.days == days }?.let(m::quickSelect) },
        onSlot = m::selectSlot,
        onHours = { m.openHours() },
        onPersonHours = { key -> m.openHours(key) },
        onAddPeople = m::openPicker,
        onRemove = m::removePerson,
        onDecide = m::decide,
        onConfirm = m::confirm,
    )
    val p = picker
    if (p != null) {
        BackHandler { m.closePicker() }
        SelectPeopleContent(
            picker = p,
            check = (ui as? ScheduleBookingUi.Ready)?.let { checkDaysOf(it, emptyList()) },
            removeLabel = (ui as? ScheduleBookingUi.Ready)?.removeLabel.orEmpty(),
            onBack = m::closePicker,
            onSave = m::savePicker,
            onSearch = m::search,
            onFilter = m::filter,
            onToggle = m::togglePicked,
            onRemove = m::removePerson,
            onDecide = m::decide,
            onTrade = m::trade,
        )
    } else {
        Box(Modifier.fillMaxSize()) {
            ScheduleBookingContent(ui, actions)
            // The Hours sheet over the screen (iOS presents `OperativeCustomHoursSheet` as a sheet).
            sheet?.let { WizardHoursSheetHost(it) }
        }
    }
    ScheduleAlertHost(alert, onDone = m::alertDone)
    confirmed?.let { text -> BookingConfirmationSheet(text.title, text.message, onClose = m::confirmationClosed) }
}

/** The alerts over the screen, one at a time (iOS `.alert`s). */
@Composable
internal fun ScheduleAlertHost(alert: ScheduleAlert?, onDone: (Boolean) -> Unit) {
    if (alert == null || LocalAppLockCovering.current) return
    when (alert) {
        is ScheduleAlert.Outcome -> BookingSaveOutcomeAlert(alert.report.outcome) { closes -> onDone(closes) }
        else -> {
            val (title, message) = when (alert) {
                is ScheduleAlert.DateSelection -> stringResource(R.string.schedule_booking_date_alert) to alert.message
                ScheduleAlert.SelectDatesFirst -> stringResource(R.string.schedule_booking_dates_first_title) to stringResource(R.string.schedule_booking_dates_first_message)
                ScheduleAlert.HoursCausedClashes -> stringResource(R.string.schedule_booking_hours_clash_title) to stringResource(R.string.schedule_booking_hours_clash_message)
                is ScheduleAlert.ReplaceWarning -> stringResource(R.string.booking_deleted) to alert.message
                ScheduleAlert.RulesUnavailable -> stringResource(R.string.engine_failed) to null
                is ScheduleAlert.Outcome -> return
            }
            AlertDialog(
                onDismissRequest = { onDone(false) },
                title = { Text(title) },
                text = message?.let { { Text(it) } },
                confirmButton = { TextButton(onClick = { onDone(false) }, modifier = Modifier.testTag("scheduleOperative.alertOK")) { Text(stringResource(R.string.ok)) } },
                modifier = Modifier.testTag("scheduleOperative.alert"),
            )
        }
    }
}

/** The plan's rows of [ready] (all, or only [personKey]'s) as S4's inline rows take them. */
@Composable
internal fun checkDaysOf(ready: ScheduleBookingUi.Ready, rows: List<WizardConflictRow>): CheckDaysUi = CheckDaysUi(
    heading = ready.heading,
    rows = rows.map { conflictRowUi(it) },
    decisions = ready.decisions,
    canBook = ready.blocked == null,
    replaceEnabled = ready.replaceEnabled,
    replaceLabel = ready.replaceLabel,
    replaceHelp = ready.replaceHelp,
    replaceChosenText = ready.replaceChosenText,
    bookedLegend = ready.bookedLegend,
)

@Composable
internal fun conflictRowUi(row: WizardConflictRow): ConflictRowUi {
    val leave = row.leave
    val detail = if (leave != null) {
        val slot = if (leave.leaveSlot == BookingLeaveConflict.FULL_DAY) stringResource(R.string.leave_gate_full_day) else leave.leaveSlot
        stringResource(R.string.leave_gate_row_detail, leave.label, slot)
    } else {
        row.clashDetail.orEmpty()
    }
    return ConflictRowUi(
        id = row.requestId,
        kind = if (leave != null) ConflictKind.ANNUAL_LEAVE else ConflictKind.DOUBLE_BOOKING,
        personName = row.personName,
        dayLabel = row.dayLabel,
        detail = detail,
        pending = leave?.isPending == true,
        replaceOffered = row.replaceOffered,
    )
}

@Composable
internal fun ScheduleBookingContent(ui: ScheduleBookingUi, actions: ScheduleBookingActions) {
    val state: PageState<ScheduleBookingUi.Ready> = when (ui) {
        is ScheduleBookingUi.Ready -> PageState.Ready(ui, ui.offline)
        ScheduleBookingUi.RulesUnavailable -> PageState.RulesUnavailable
        else -> PageState.Loading
    }
    val ready = ui as? ScheduleBookingUi.Ready
    var expanded by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var folded by rememberSaveable { mutableStateOf(ArrayList<Int>()) }
    val fold: (Int) -> Unit = { folded = ArrayList(folded + it) }
    val unfold: (Int) -> Unit = { step -> folded = ArrayList(folded.filter { it != step }) }
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) {
            PPPage(
                title = stringResource(R.string.schedule_booking_title),
                tag = "scheduleOperative",
                onBack = actions.onBack,
                header = { ready?.let { Header(it) } },
            ) {
                if (ui == ScheduleBookingUi.NotFound) {
                    item { EmptyCard(stringResource(R.string.schedule_booking_not_found), "scheduleOperative.notFound") }
                } else stateItems(state, "scheduleOperative") { r ->
                    item {
                        if (1 !in folded || r.readyToReview || r.selectedDays.isEmpty()) DatesSection(r, actions, fold)
                        else StepSummary(1, pluralStringResource(R.plurals.schedule_booking_dates_summary, r.selectedDays.size, r.selectedDays.size), rangeText(r.range), unfold)
                    }
                    item {
                        val day = r.firstDay
                        if (2 !in folded || r.readyToReview || r.selectedDays.isEmpty() || day == null) HoursSection(r, actions, fold)
                        else {
                            val dash = stringResource(R.string.schedule_booking_dash)
                            StepSummary(
                                2, stringResource(R.string.schedule_booking_hours_summary, slotName(r.slot)),
                                stringResource(R.string.schedule_booking_hours_value, day.start ?: dash, day.end ?: dash, day.label), unfold,
                            )
                        }
                    }
                    item {
                        PeopleSection(r, expanded, actions, onExpand = { key ->
                            expanded = ArrayList(if (key in expanded) expanded - key else expanded + key)
                        })
                    }
                    item { Spacer(Modifier.padding(bottom = 24.dp)) }
                }
            }
        }
        ready?.let { r ->
            if (r.unacknowledged) {
                Text(
                    stringResource(R.string.schedule_booking_acknowledge_notice),
                    color = PPInk.RedText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().background(PPInk.RedTint).padding(horizontal = 16.dp, vertical = 10.dp).testTag("scheduleOperative.acknowledgeNotice"),
                )
            }
            BottomBar(r, actions.onConfirm)
        }
    }
}

// MARK: - Header

@Composable
private fun Header(r: ScheduleBookingUi.Ready) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(r.jobNumber, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPColor.OnNavySecondary, modifier = Modifier.testTag("scheduleOperative.jobNumber"))
        // iOS `PPJobHeaderBlock`: the name in `.title3` rounded bold (PPBookingComponents.swift:662–664).
        Text(r.siteName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White)
        r.address?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary) }
        if (r.smallWorks) Text(stringResource(R.string.schedule_booking_small_works), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary)
        Spacer(Modifier.padding(top = 14.dp))
        if (r.readyToReview) {
            Text(stringResource(R.string.schedule_booking_glance), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavySecondary)
            // iOS `PPGlanceHeadline`: `.title2` rounded bold (PPBookingComponents.swift:224–234).
            Text(r.totalText ?: stringResource(R.string.schedule_booking_dash), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, modifier = Modifier.testTag("scheduleOperative.glance"))
            Text(pluralStringResource(R.plurals.schedule_booking_shifts, r.shifts, r.shifts), style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary)
            EqualOrStacked(8.dp, Modifier.padding(top = 12.dp).fillMaxWidth()) {
                Stat(r.selectedDays.size.toString(), pluralStringResource(R.plurals.schedule_booking_days_label, r.selectedDays.size), Modifier)
                Stat(r.people.size.toString(), stringResource(R.string.schedule_booking_people_label), Modifier)
                Stat(r.perDayText, stringResource(R.string.schedule_booking_per_day_label), Modifier)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("scheduleOperative.steps")) {
                val datesDone = r.selectedDays.isNotEmpty()
                Step(1, stringResource(R.string.schedule_booking_step_dates), done = datesDone, current = !datesDone)
                Step(2, stringResource(R.string.schedule_booking_step_hours), done = datesDone, current = false)
                Step(3, stringResource(R.string.schedule_booking_step_people), done = r.people.isNotEmpty(), current = datesDone && r.people.isEmpty())
            }
        }
    }
}

/**
 * Tiles side by side at equal widths (iOS's `HStack`: the glance figures, Start and End, Edit booking's slot chips), or one under another, full width, when a
 * tile's longest word would not fit its share (large text on a small phone), so no word is split. Look only.
 */
@Composable
internal fun EqualOrStacked(spacing: Dp, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val width = constraints.maxWidth
        val count = measurables.size.coerceAtLeast(1)
        val share = (width - gap * (count - 1)) / count
        val beside = share > 0 && measurables.all { it.minIntrinsicWidth(Constraints.Infinity) <= share }
        if (beside) {
            val height = measurables.maxOf { it.maxIntrinsicHeight(share) }
            val placeables = measurables.map { it.measure(Constraints.fixed(share, height)) }
            layout(width, height) { placeables.forEachIndexed { i, p -> p.placeRelative(i * (share + gap), 0) } }
        } else {
            val placeables = measurables.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            val height = placeables.sumOf { it.height } + gap * (placeables.size - 1).coerceAtLeast(0)
            layout(width, height) {
                var y = 0
                placeables.forEach { p -> p.placeRelative(0, y); y += p.height + gap }
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPColor.OnNavyFill).padding(10.dp)) {
        // iOS `PPStatRow`: `.title2` rounded bold (PPBookingComponents.swift:264–266).
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White)
        Text(label, style = MaterialTheme.typography.labelMedium, color = PPColor.OnNavySecondary)
    }
}

@Composable
private fun Step(number: Int, title: String, done: Boolean, current: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(if (done) PPInk.Green else if (current) Color.White else PPColor.OnNavyFill),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (done) "✓" else number.toString(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = if (current && !done) PPColor.Navy else Color.White)
        }
        Spacer(Modifier.width(6.dp))
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

// MARK: - Dates

/** The two steps folded into a summary while the booking is in progress (iOS `collapsedBookingSteps`, 1 Dates, 2 Hours). */
@Composable
private fun StepSummary(step: Int, title: String, value: String, onEdit: (Int) -> Unit) {
    PPCard(Modifier.padding(top = 14.dp), tag = "scheduleOperative.step$step.summary") {
        TextThenControls(Modifier.fillMaxWidth().padding(14.dp), text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = PPInk.Green, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                    Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                }
            }
        }) {
            TextButton(onClick = { onEdit(step) }, modifier = Modifier.testTag("scheduleOperative.step$step.edit")) {
                Text(stringResource(R.string.schedule_booking_step_edit), fontWeight = FontWeight.SemiBold, color = PPInk.BlueText)
            }
        }
    }
}

/** "Done": folds a step into its summary. */
@Composable
private fun StepDone(step: Int, onDone: (Int) -> Unit) {
    val hint = stringResource(R.string.schedule_booking_step_done_hint)
    TextButton(onClick = { onDone(step) }, modifier = Modifier.semantics { onClick(label = hint, action = null) }.testTag("scheduleOperative.step$step.done")) {
        Text(stringResource(R.string.done), fontWeight = FontWeight.SemiBold, color = PPInk.BlueText)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DatesSection(r: ScheduleBookingUi.Ready, actions: ScheduleBookingActions, onDone: (Int) -> Unit) {
    TextThenControls(Modifier.fillMaxWidth(), text = { SectionTitle(stringResource(R.string.schedule_booking_dates)) }) {
        if (r.selectedDays.isNotEmpty()) {
            Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip(stringResource(R.string.schedule_booking_selected, r.selectedDays.size), PPInk.Blue, Modifier.testTag("scheduleOperative.selectedCount"))
                if (!r.readyToReview) StepDone(1, onDone)
            }
        } else {
            Spacer(Modifier)
        }
    }
    PPCard(tag = "scheduleOperative.calendar") {
        val month = r.month
        if (month == null) {
            Text(stringResource(R.string.engine_failed), modifier = Modifier.padding(16.dp), color = PPInk.Ink2)
            return@PPCard
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.onMonth(-1) }, modifier = Modifier.testTag("scheduleOperative.previousMonth")) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.schedule_booking_previous_month), tint = PPInk.Blue)
            }
            Text(month.title, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
            IconButton(onClick = { actions.onMonth(1) }, modifier = Modifier.testTag("scheduleOperative.nextMonth")) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.schedule_booking_next_month), tint = PPInk.Blue)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            for (weekday in month.weekdays) {
                Text(weekday.short, Modifier.weight(1f).semantics { contentDescription = weekday.name }, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
            }
        }
        Column(Modifier.padding(8.dp)) {
            val shown = month.allDays.flatten()
            month.allDays.forEachIndexed { row, week ->
                Row(Modifier.fillMaxWidth()) {
                    week.forEachIndexed { column, day ->
                        val at = row * week.size + column
                        fun picked(i: Int) = shown.getOrNull(i)?.key in r.selectedDays
                        Box(Modifier.weight(1f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                            if (day != null) {
                                val selected = day.key in r.selectedDays
                                val today = day.key == r.todayKey
                                val spoken = if (selected) stringResource(R.string.schedule_booking_day_selected, day.spoken) else day.spoken
                                // iOS's light band joining days picked one after the other.
                                if (selected) Row(Modifier.fillMaxSize().padding(vertical = 4.dp)) {
                                    for (joined in listOf(picked(at - 1), picked(at + 1))) {
                                        Box(Modifier.weight(1f).fillMaxHeight().background(if (joined) PPInk.BlueTint else Color.Transparent))
                                    }
                                }
                                Box(
                                    Modifier.fillMaxSize().padding(2.dp).clip(CircleShape)
                                        .background(if (selected) PPInk.Blue else Color.Transparent)
                                        .then(if (today && !selected) Modifier.border(1.5.dp, PPInk.Blue, CircleShape) else Modifier)
                                        .clickable(role = Role.Button) { actions.onDay(day.key) }
                                        .semantics(mergeDescendants = true) { contentDescription = spoken; this.selected = selected }
                                        .testTag("scheduleOperative.day.${day.key}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        day.number, style = MaterialTheme.typography.bodyMedium, fontWeight = if (selected || today) FontWeight.Bold else FontWeight.Normal,
                                        // The months before and after are faded, and can be picked, as iOS.
                                        color = if (selected) Color.White else if (month.holds(day)) PPInk.Ink else PPInk.Ink2,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = PPInk.Line)
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val chipsOn = r.quickChips == QuickChips.READY
            for (option in r.quickOptions) {
                val on = r.quickActive == option.days
                Text(
                    option.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) Color.White else PPInk.Blue,
                    modifier = Modifier.alpha(if (chipsOn) 1f else 0.4f).clip(CircleShape).background(if (on) PPInk.Blue else PPInk.BlueTint)
                        .clickable(enabled = chipsOn, role = Role.Button) { actions.onQuick(option.days) }
                        .semantics { selected = on }
                        .padding(horizontal = 12.dp, vertical = 7.dp).testTag("scheduleOperative.quick.${option.id}"),
                )
            }
        }
        if (r.quickChips != QuickChips.READY) {
            Text(
                stringResource(if (r.quickChips == QuickChips.LOADING) R.string.schedule_booking_quick_holidays_loading else R.string.schedule_booking_quick_holidays_missing),
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.Ink2,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp).testTag("scheduleOperative.quickWaiting"),
            )
        }
        r.selectedDaysText?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp).testTag("scheduleOperative.selectedDays"))
        }
    }
}

// MARK: - Hours

@Composable
private fun HoursSection(r: ScheduleBookingUi.Ready, actions: ScheduleBookingActions, onDone: (Int) -> Unit) {
    TextThenControls(Modifier.fillMaxWidth(), text = { SectionTitle(stringResource(R.string.schedule_booking_hours)) }) {
        if (!r.readyToReview && r.firstDay != null) Box(Modifier.padding(end = 16.dp)) { StepDone(2, onDone) } else Spacer(Modifier)
    }
    PPCard(tag = "scheduleOperative.hours") {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // iOS `PPSegmentedPills` (ScheduleOperativeView.swift:1082–1092): navy capsule on a grey capsule track,
            // not the system segmented control and not Material's segmented buttons.
            PPSegmentedPills(
                segments = r.slots.map { PPSegment("scheduleOperative.slot.${it.value.replace(' ', '_')}", it.enabled) },
                titles = r.slots.map { slotName(it.value) },
                selectedIndex = r.slots.indexOfFirst { it.value == r.slot },
                onSelect = { i -> actions.onSlot(r.slots[i].value) },
                modifier = Modifier.fillMaxWidth(),
            )
            for (note in r.weekendNotes) Text(note, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText)
            // Start and End open the Hours sheet for every selected person and date (iOS `openBulkHoursSheet`).
            val dash = stringResource(R.string.schedule_booking_dash)
            val hint = stringResource(R.string.schedule_booking_tile_hint)
            EqualOrStacked(8.dp, Modifier.fillMaxWidth()) {
                Tile(stringResource(R.string.schedule_booking_start), r.firstDay?.start ?: dash, hint, "scheduleOperative.startTile", actions.onHours, Modifier)
                Tile(stringResource(R.string.schedule_booking_end), r.firstDay?.end ?: dash, hint, "scheduleOperative.endTile", actions.onHours, Modifier)
            }
            if (r.blocked == ConfirmBlocked.NO_HOURS) {
                Text(stringResource(R.string.schedule_booking_set_hours), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("scheduleOperative.setHours"))
            }
            r.timeline?.let { TimelineBar(it, onNavy = false, tag = "scheduleOperative.timeline") }
            for (breakdown in r.breakdowns) HoursBreakdownCard(breakdown)
            // A selection with a Saturday or Sunday shows how the hours add up only, as iOS.
            r.firstDay?.takeIf { r.breakdowns.isEmpty() }?.let { day ->
                // iOS `bulkHoursConfirmationText`: the hours, "9h on site" (`bookingOnSiteHours`, P211), then the break.
                val onSite = r.firstDayOnSite ?: if (r.firstDayOnSiteUnavailable) stringResource(R.string.engine_failed) else null
                val withOnSite = onSite?.let { stringResource(R.string.schedule_booking_hours_line, day.label, it) } ?: day.label
                val withBreak = day.breakText?.let { stringResource(R.string.schedule_booking_hours_line, withOnSite, it) } ?: withOnSite
                // Amber with the overtime's sum when the day has some, as iOS.
                val line = day.overtimeText?.let { stringResource(R.string.schedule_booking_hours_line, withBreak, stringResource(R.string.schedule_booking_overtime, it)) } ?: withBreak
                Text(line, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (day.overtimeText == null) PPInk.GreenText else PPInk.AmberText, modifier = Modifier.testTag("scheduleOperative.hoursLine"))
            }
        }
    }
}

@Composable
private fun slotName(value: String): String = when (value) {
    WizardSlot.FULL_DAY -> stringResource(R.string.schedule_booking_full_day)
    WizardSlot.CUSTOM -> stringResource(R.string.schedule_booking_custom)
    else -> value
}

@Composable
private fun Tile(label: String, value: String, hint: String, tag: String, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(PPInk.Page)
            .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick)
            .padding(10.dp)
            .testTag(tag),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2)
        // iOS `PPTimeTileLabel`: `.title2` rounded semibold (PPBookingComponents.swift:396–398).
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, fontFamily = PPFont.Rounded, color = PPInk.Ink)
    }
}

// MARK: - Operatives

@Composable
private fun PeopleSection(r: ScheduleBookingUi.Ready, expanded: List<String>, actions: ScheduleBookingActions, onExpand: (String) -> Unit) {
    if (r.planUnavailable) {
        Text(stringResource(R.string.schedule_booking_plan_unavailable), color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("scheduleOperative.planUnavailable"))
    }
    r.blocks?.takeIf { it.isNotEmpty() }?.let { blocks ->
        MultiPersonBlocks(blocks.map { blockUi(it) }, r.removeLabel, actions.onRemove, Modifier.padding(horizontal = 16.dp))
    }
    TextThenControls(Modifier.fillMaxWidth(), text = { SectionTitle(stringResource(R.string.schedule_booking_operatives)) }) {
        if (r.people.isNotEmpty()) {
            TextButton(onClick = actions.onAddPeople, modifier = Modifier.padding(end = 8.dp).testTag("scheduleOperative.addPeople")) {
                Icon(Icons.Rounded.Add, null)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.schedule_booking_add_people))
            }
        } else {
            Spacer(Modifier)
        }
    }
    if (r.people.isEmpty()) {
        PPCard(tag = "scheduleOperative.emptyPeople") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.schedule_booking_empty), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                Button(onClick = actions.onAddPeople, enabled = r.selectedDays.isNotEmpty(), modifier = Modifier.testTag("scheduleOperative.addPeopleEmpty")) {
                    Text(stringResource(R.string.schedule_booking_add_people))
                }
                if (r.selectedDays.isEmpty()) Text(stringResource(R.string.schedule_booking_dates_first_short), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        }
        return
    }
    for (person in r.people) {
        PPCard(tag = "scheduleOperative.row.${person.key}") {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // The row opens their own hours (iOS `Button { openPersonHours(op) }`).
                val editHours = stringResource(R.string.schedule_booking_person_hours_hint, person.name)
                Row(
                    Modifier
                        .clickable(role = Role.Button, onClickLabel = editHours) { actions.onPersonHours(person.key) }
                        .testTag("scheduleOperative.row.${person.key}.hours"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    InitialsAvatar(person.name, size = 38.dp)
                    Spacer(Modifier.width(12.dp))
                    // The hours and ✕ go under the words when the words' longest word would not fit beside them
                    // (large text on a small phone); a name wraps at its spaces rather than being cut.
                    TextThenControls(Modifier.weight(1f), text = { Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(person.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f, fill = false))
                            triangle(person.rows)?.let { colour ->
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.Rounded.Warning, stringResource(R.string.schedule_booking_has_clash), tint = colour, modifier = Modifier.size(16.dp).testTag("scheduleOperative.row.${person.key}.triangle"))
                            }
                        }
                        // iOS `Text("\(person.roleLabel) · \(operativeHoursSubtitle(for:))")`: the role, then the rulebook's
                        // hours line (`bookingPersonHoursText`, 1.127.0 P210); the role alone when there is none.
                        val hoursLine = person.hoursLine ?: if (person.hoursLineUnavailable) stringResource(R.string.engine_failed) else null
                        val line = hoursLine?.let { stringResource(R.string.schedule_booking_hours_line, person.role, it) } ?: person.role
                        Text(line, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("scheduleOperative.row.${person.key}.line"))
                    } }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            person.hours?.let { Text(stringResource(R.string.schedule_booking_hours_figure, it), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, softWrap = false) }
                            IconButton(onClick = { actions.onRemove(person.key) }, modifier = Modifier.testTag("scheduleOperative.row.${person.key}.close")) {
                                Icon(Icons.Rounded.Close, stringResource(R.string.schedule_booking_remove, person.name), tint = PPInk.Ink2)
                            }
                        }
                    }
                }
                if (person.rows.isNotEmpty()) {
                    val open = person.key in expanded
                    val unresolved = person.rows.any { !it.resolved }
                    TextThenControls(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onExpand(person.key) }.testTag("scheduleOperative.row.${person.key}.expand"),
                        text = {
                            Text(
                                stringResource(if (unresolved) R.string.schedule_booking_clashes_need else R.string.schedule_booking_booking_days),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (unresolved) PPInk.RedText else PPInk.Ink,
                            )
                        },
                    ) {
                        Icon(
                            if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            stringResource(if (open) R.string.schedule_booking_hide_clashes else R.string.schedule_booking_show_clashes),
                            tint = PPInk.Ink2,
                        )
                    }
                    if (open) InlineConflictRows(checkDaysOf(r, person.rows), actions.onDecide)
                }
            }
        }
    }
}

/**
 * iOS `PPInitialsAvatar(family: .plan, size:)`: the initials on the Plan gradient at a fixed `size × 0.36` semibold,
 * which never grows with the phone's text size (iOS `.font(.system(size:))`), on one line.
 */
@Composable
private fun InitialsAvatar(name: String, size: Dp) {
    val initials = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
    val fontSize = with(LocalDensity.current) { (size * 0.36f).toSp() }
    Box(Modifier.size(size).clip(CircleShape).background(PPFamily.Plan.gradient), contentAlignment = Alignment.Center) {
        // The line height is fixed too: the theme's grows with the text size and would not fit the circle.
        Text(initials, color = Color.White, style = LocalTextStyle.current.copy(fontSize = fontSize, lineHeight = fontSize * 1.2f), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

/** Red while a row is undecided, orange once every row has a decision (iOS `triangle`). */
private fun triangle(rows: List<WizardConflictRow>): Color? = when {
    rows.isEmpty() -> null
    rows.any { !it.resolved } -> PPInk.Red
    else -> PPInk.Amber
}

@Composable
internal fun blockUi(block: WizardBlock): BlockUi {
    var days = block.days.firstOrNull().orEmpty()
    for (day in block.days.drop(1)) days = stringResource(R.string.booking_save_block_days_join, days, day)
    return BlockUi(block.personKey, block.name, days, block.message)
}

@Composable
private fun Chip(text: String, colour: Color, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(colour), modifier = modifier.clip(CircleShape).background(colour.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp))
}

// MARK: - Bottom bar

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BottomBar(r: ScheduleBookingUi.Ready, onConfirm: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(PPInk.Card).navigationBarsPadding().padding(12.dp).testTag("scheduleOperative.bottomBar"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (r.selectedDays.isNotEmpty()) {
                Chip(if (r.readyToReview) rangeText(r.range) else pluralStringResource(R.plurals.schedule_booking_days_chip, r.selectedDays.size, r.selectedDays.size), PPInk.Blue)
                when {
                    // iOS `bookingTimesChipText`: "Mixed / custom" when someone has their own hours, else the shared hours.
                    r.readyToReview && r.mixed -> Chip(stringResource(R.string.schedule_booking_mixed), PPInk.Blue)
                    r.readyToReview -> Chip(r.customTimes?.let { (start, end) -> stringResource(R.string.schedule_booking_times, start, end) } ?: slotName(r.slot), PPInk.Blue)
                    r.perDay != null -> Chip(stringResource(R.string.schedule_booking_per_day_chip, r.perDay), PPInk.Blue)
                    else -> Chip(stringResource(R.string.schedule_booking_mixed), PPInk.Blue)
                }
            }
            if (r.people.isNotEmpty()) Chip(pluralStringResource(R.plurals.schedule_booking_people_chip, r.people.size, r.people.size), PPInk.Blue)
            missingChip(r)?.let { Chip(it, PPInk.Amber, Modifier.testTag("scheduleOperative.missing")) }
            if (r.mixed) Chip(stringResource(R.string.schedule_booking_some_custom), PPInk.Amber, Modifier.testTag("scheduleOperative.someCustom"))
        }
        val title = if (r.shifts > 0) pluralStringResource(R.plurals.schedule_booking_confirm_shifts, r.shifts, r.shifts) else stringResource(R.string.schedule_booking_confirm)
        Button(onClick = onConfirm, enabled = r.blocked == null, modifier = Modifier.fillMaxWidth().testTag("scheduleOperative.checkmark")) {
            if (r.saving) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                Spacer(Modifier.width(8.dp))
            }
            val hours = r.totalHours.takeIf { r.blocked == null }
            if (hours == null) {
                Text(r.blocked?.let { blockedText(it) } ?: title, textAlign = TextAlign.Center)
            } else {
                // The hours go under the words when both do not fit on one line (large text on a small phone).
                TextThenControls(Modifier.weight(1f, fill = false), text = { Text(title) }) {
                    Text(stringResource(R.string.schedule_booking_hours_figure, hours), fontWeight = FontWeight.Bold, softWrap = false, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun rangeText(range: WizardRange?): String {
    range ?: return ""
    if (range.count == 1) return range.first
    val span = stringResource(R.string.schedule_booking_range, range.first, range.last)
    return if (range.consecutive) span else stringResource(R.string.schedule_booking_dates_range, range.count, span)
}

@Composable
private fun missingChip(r: ScheduleBookingUi.Ready): String? = when {
    r.selectedDays.isEmpty() -> stringResource(R.string.schedule_booking_missing_dates)
    r.people.isEmpty() -> stringResource(R.string.schedule_booking_missing_people)
    r.saving -> null
    r.blocked != null -> stringResource(R.string.schedule_booking_missing_clashes)
    else -> null
}

@Composable
private fun blockedText(blocked: ConfirmBlocked): String = stringResource(
    when (blocked) {
        ConfirmBlocked.NO_DATES -> R.string.schedule_booking_blocked_dates
        ConfirmBlocked.NO_HOURS -> R.string.schedule_booking_blocked_hours
        ConfirmBlocked.LOADING -> R.string.schedule_booking_blocked_loading
        ConfirmBlocked.NO_PEOPLE -> R.string.schedule_booking_blocked_people
        ConfirmBlocked.BOOKING -> R.string.schedule_booking_blocked_booking
        ConfirmBlocked.PLAN_UNAVAILABLE -> R.string.schedule_booking_blocked_plan
        ConfirmBlocked.REMOVE_BOOKED -> R.string.schedule_booking_blocked_remove
        ConfirmBlocked.ACKNOWLEDGE -> R.string.schedule_booking_blocked_acknowledge
    },
)

// MARK: - Hours sheet

/** The wizard's Hours sheet over the screen, drawn by Edit booking's layout (iOS `OperativeCustomHoursSheet`). */
@Composable
internal fun WizardHoursSheetHost(sheet: WizardHoursSheet) {
    val ui by sheet.ui.collectAsStateWithLifecycle()
    BackHandler(onBack = sheet::cancel)
    BookingHoursEditorContent(
        ui,
        BookingEditorActions(
            onCancel = sheet::cancel,
            onSave = { sheet.save() },
            onToggleField = sheet::toggleField,
            onStart = sheet::setStart,
            onEnd = sheet::setEnd,
            onBreak = sheet::setBreak,
            onRate = sheet::pickRate,
            onMoreRates = sheet::openRateSheet,
            onRateSheetPick = sheet::pickInRateSheet,
            onRateSheetUse = sheet::useRateSheetPick,
            onRateSheetClose = sheet::closeRateSheet,
            onKeepBreak = sheet::keepBreak,
            onPayFullDay = sheet::payFullDay,
            onGoBack = sheet::goBack,
            onCloseRefusal = sheet::closeRefusal,
        ),
    )
}
