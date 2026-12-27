package us.projectplanner.android.ui.schedulesub

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.BookingSaveOutcomeAlert
import us.projectplanner.android.ui.booking.QuarterHourWheels
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.booking.TimeTile
import us.projectplanner.android.ui.booklabour.TilesOrStack
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.components.JobHeaderBlock
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.schedule.WhenClosed
import us.projectplanner.android.ui.schedulewizard.BookingCardRadius
import us.projectplanner.android.ui.schedulewizard.QuickChips
import us.projectplanner.android.ui.schedulewizard.WizardSlot
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily
import java.util.UUID

/*
 * Schedule subcontractor (slice S8): iOS ScheduleSubcontractorView.swift, reached from a job's Scheduling page ("Book a
 * sub", or an empty day of a firm's row). The words, order and states are the iPhone's; what is shown is
 * [ScheduleSubcontractorModel]'s, every answer the rulebook's.
 */

/** What the screen's controls do (one bundle, so the content can be hosted in tests). */
data class ScheduleSubcontractorActions(
    val onBack: () -> Unit = {},
    val onSearch: (String) -> Unit = {},
    val onTrade: (String?) -> Unit = {},
    val onFirm: (String) -> Unit = {},
    val onGeneral: (Boolean) -> Unit = {},
    val onPerson: (String) -> Unit = {},
    val onMonth: (Int) -> Unit = {},
    val onDay: (String) -> Unit = {},
    val onQuick: (Int) -> Unit = {},
    val onSlot: (String, String) -> Unit = { _, _ -> },
    val onRemoveDay: (String) -> Unit = {},
    val onTimeField: (String, TimeField) -> Unit = { _, _ -> },
    val onStart: (String, Int) -> Unit = { _, _ -> },
    val onEnd: (String, Int) -> Unit = { _, _ -> },
    val onConfirm: () -> Unit = {},
)

@Composable
fun ScheduleSubcontractorScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: ScheduleSubcontractorViewModel,
    jobId: String,
    kind: String?,
    onClose: () -> Unit,
    onBooked: (List<String>) -> Unit,
    /** The page this is drawn on, to know when it has closed ([us.projectplanner.android.ui.nav.OpenPages]). */
    page: Page? = null,
) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(session, jobId, visit) { viewModel.open(session, shared, jobId, kind, visit, shared.openPages.isOpen(page)) }
    val shown by viewModel.visit.collectAsStateWithLifecycle()
    val model by viewModel.model.collectAsStateWithLifecycle()
    WhenClosed(viewModel.closed, viewModel::closeHandled) { days ->
        if (days.isNotEmpty()) onBooked(days)
        onClose()
    }
    val m = model.takeIf { shown == visit }
    if (m == null) {
        ScheduleSubcontractorContent(ScheduleSubcontractorUi.Loading, ScheduleSubcontractorActions(onBack = onClose))
        return
    }
    val ui by m.ui.collectAsStateWithLifecycle()
    val alert by m.alert.collectAsStateWithLifecycle()
    val actions = ScheduleSubcontractorActions(
        onBack = onClose,
        onSearch = m::search,
        onTrade = m::trade,
        onFirm = m::selectFirm,
        onGeneral = m::setGeneral,
        onPerson = m::togglePerson,
        onMonth = m::showMonth,
        onDay = m::toggleDay,
        onQuick = { days -> (ui as? ScheduleSubcontractorUi.Ready)?.quickOptions?.firstOrNull { it.days == days }?.let(m::quickSelect) },
        onSlot = m::selectSlot,
        onRemoveDay = m::removeDay,
        onTimeField = m::timeField,
        onStart = m::setStart,
        onEnd = m::setEnd,
        onConfirm = m::confirm,
    )
    ScheduleSubcontractorContent(ui, actions)
    SubAlertHost(alert, m::alertDone)
}

/** The alerts over the screen (iOS "Date selection"; no rulebook answer; a save's outcome). */
@Composable
internal fun SubAlertHost(alert: SubAlert?, onDone: () -> Unit) {
    if (alert == null || LocalAppLockCovering.current) return
    // A save's outcome: the shared booking alert (as Schedule booking); its OK closes the screen when the outcome does.
    if (alert is SubAlert.Outcome) {
        BookingSaveOutcomeAlert(alert.outcome) { onDone() }
        return
    }
    val (title, message) = when (alert) {
        is SubAlert.DateSelection -> stringResource(R.string.schedule_booking_date_alert) to alert.message
        is SubAlert.NotSaved -> if (alert.message == null) stringResource(R.string.engine_failed) to null else stringResource(R.string.schedule_sub_title) to alert.message
        is SubAlert.NotKnown -> null to alert.message
        is SubAlert.Outcome -> return
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = title?.let { { Text(it) } },
        text = message?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = onDone, modifier = Modifier.testTag("scheduleSubcontractor.ok")) { Text(stringResource(R.string.ok)) } },
        modifier = Modifier.testTag("scheduleSubcontractor.alert"),
    )
}

@Composable
internal fun ScheduleSubcontractorContent(ui: ScheduleSubcontractorUi, actions: ScheduleSubcontractorActions) {
    val state: PageState<ScheduleSubcontractorUi.Ready> = when (ui) {
        is ScheduleSubcontractorUi.Ready -> PageState.Ready(ui, ui.offline)
        ScheduleSubcontractorUi.RulesUnavailable -> PageState.RulesUnavailable
        is ScheduleSubcontractorUi.Unread -> PageState.RecordUnread(ui.why)
        else -> PageState.Loading
    }
    val ready = ui as? ScheduleSubcontractorUi.Ready
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) {
            PPPage(
                title = stringResource(R.string.schedule_sub_title),
                tag = "scheduleSubcontractor",
                onBack = actions.onBack,
                header = { ready?.let { Header(it) } },
            ) {
                if (ui == ScheduleSubcontractorUi.NotFound) {
                    item { EmptyCard(stringResource(R.string.schedule_sub_not_found), "scheduleSubcontractor.notFound") }
                } else stateItems(state, "scheduleSubcontractor") { r ->
                    item { FirmsSection(r, actions) }
                    r.firmName?.let { name -> item { AttendanceSection(name, r, actions) } }
                    item { CalendarSection(r, actions) }
                    if (r.days.isNotEmpty()) item { SelectedDatesSection(r, actions) }
                }
            }
        }
        ready?.let { Footer(it, actions.onConfirm) }
    }
}

// MARK: - Header

/** iOS `PPJobHeaderBlock`: the job number, the site, the client and the address on the navy header. */
@Composable
private fun Header(r: ScheduleSubcontractorUi.Ready) {
    Column(Modifier.padding(top = 8.dp, bottom = 6.dp)) {
        JobHeaderBlock(r.jobNumber, r.siteName, r.smallWorks, "scheduleSubcontractor", r.clientName, r.address)
    }
}

// MARK: - Choose subcontractor

@Composable
private fun FirmsSection(r: ScheduleSubcontractorUi.Ready, actions: ScheduleSubcontractorActions) {
    SectionTitle(stringResource(R.string.schedule_sub_choose))
    // The words being typed live here: the list answers a moment later, and must not take a letter back.
    var typed by remember { mutableStateOf(r.search) }
    OutlinedTextField(
        value = typed,
        onValueChange = {
            typed = it
            actions.onSearch(it)
        },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        placeholder = { Text(stringResource(R.string.schedule_sub_search)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).spokenHint(stringResource(R.string.schedule_sub_search), typed).testTag("scheduleSubcontractor.searchSubContractors"),
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(stringResource(R.string.schedule_sub_all_trades), r.trade == null, "scheduleSubcontractor.trade.all") { actions.onTrade(null) }
        for (trade in r.trades) Pill(trade, r.trade == trade, "scheduleSubcontractor.trade.$trade") { actions.onTrade(trade) }
    }
    when {
        r.firmsUnread != null -> NotReadCard(r.firmsUnread, "scheduleSubcontractor")
        r.noFirms -> EmptyCard(stringResource(R.string.schedule_sub_none), "scheduleSubcontractor.none")
        r.firms.isEmpty() -> EmptyCard(stringResource(R.string.schedule_sub_no_match), "scheduleSubcontractor.noMatch")
        else -> PPCard(tag = "scheduleSubcontractor.firms", radius = 18.dp) {
            r.firms.forEachIndexed { i, firm ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 62.dp), color = PPInk.Line)
                FirmRow(firm) { actions.onFirm(firm.id) }
            }
        }
    }
}

@Composable
private fun FirmRow(firm: SubFirmUi, onClick: () -> Unit) {
    val spoken = if (firm.selected) stringResource(R.string.schedule_sub_selected_firm, firm.name) else firm.name
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (firm.selected) PPInk.Blue.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { selected = firm.selected }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("scheduleSubcontractor.row.${firm.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Initials(firm.initials, 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = spoken }) {
            Text(firm.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.spokenByItsRow())
            Text(firm.trade, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
        Spacer(Modifier.width(8.dp))
        Chip(pluralStringResource(R.plurals.schedule_sub_ops, firm.people, firm.people), PPInk.Ink2)
        Spacer(Modifier.width(8.dp))
        Icon(
            if (firm.selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
            null,
            tint = if (firm.selected) PPInk.Blue else PPInk.Ink2,
        )
    }
}

/**
 * iOS's initials tile (`PPFamily.people` gradient, rounded 11): at a fixed size that never grows with the phone's text
 * size, on one line.
 */
@Composable
private fun Initials(text: String, size: Dp) {
    val fontSize = with(LocalDensity.current) { (size * 0.36f).toSp() }
    Box(Modifier.size(size).clip(RoundedCornerShape(11.dp)).background(PPFamily.People.gradient), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, style = LocalTextStyle.current.copy(fontSize = fontSize, lineHeight = fontSize * 1.2f), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

// MARK: - Who's attending

/**
 * iOS `attendanceSection`: the firm-wide "(General)" switch and, with it off, the firm's people to tick (none listed:
 * the switch alone). The names saved with the ticks are the rulebook's (`subcontractorBookingPeopleWriteFields`).
 */
@Composable
private fun AttendanceSection(firmName: String, r: ScheduleSubcontractorUi.Ready, actions: ScheduleSubcontractorActions) {
    SectionTitle(stringResource(R.string.schedule_sub_attending))
    PPCard(radius = BookingCardRadius, tag = "scheduleSubcontractor.attending") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = r.general, enabled = !r.saving, role = Role.Switch, onValueChange = actions.onGeneral)
                    .testTag("scheduleSubcontractor.general"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.schedule_sub_general, firmName), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Text(stringResource(R.string.schedule_sub_general_hint), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                }
                Spacer(Modifier.width(8.dp))
                PPSwitch(checked = r.general, onCheckedChange = null, enabled = !r.saving)
            }
            for (person in r.people) PersonRow(person, enabled = !r.saving) { actions.onPerson(person.id) }
        }
    }
}

@Composable
private fun PersonRow(person: SubPersonUi, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(PPInk.Page)
            .toggleable(value = person.picked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(10.dp)
            .testTag("scheduleSubcontractor.row.${person.id}.checkmarkSquareFill"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // It wraps between names; a name wider than the row on its own is drawn smaller rather than split (look only).
            Text(
                person.name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink,
                autoSize = WholeWordsAutoSize(MaterialTheme.typography.bodyLarge.fontSize, minScale = 1f, lines = Int.MAX_VALUE),
            )
            person.trade?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            if (person.picked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
            null,
            tint = if (person.picked) PPInk.Blue else PPInk.Ink2,
        )
    }
}

// MARK: - Dates

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarSection(r: ScheduleSubcontractorUi.Ready, actions: ScheduleSubcontractorActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(stringResource(R.string.schedule_sub_dates), Modifier.weight(1f))
        Chip(stringResource(R.string.schedule_sub_selected_count, r.selectedDays.size), PPInk.Blue, Modifier.padding(end = 16.dp, top = 12.dp).testTag("scheduleSubcontractor.selectedCount"))
    }
    PPCard(radius = BookingCardRadius, tag = "scheduleSubcontractor.calendar") {
        val month = r.month
        if (month == null) {
            RulesUnavailableRow("scheduleSubcontractor.calendar", modifier = Modifier.padding(16.dp))
            return@PPCard
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { actions.onMonth(-1) }, modifier = Modifier.testTag("scheduleSubcontractor.back2")) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.schedule_booking_previous_month), tint = PPInk.Ink)
            }
            Text(month.title, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
            IconButton(onClick = { actions.onMonth(1) }, modifier = Modifier.testTag("scheduleSubcontractor.chevronRight")) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.schedule_booking_next_month), tint = PPInk.Ink)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            for (weekday in month.weekdays) {
                // As the app's day picker: one line, shrinking (to half at most) rather than splitting "MON" at large text.
                Text(
                    weekday.short,
                    Modifier.weight(1f).semantics { contentDescription = weekday.name },
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    lineHeight = 1.2.em,
                    fontWeight = FontWeight.SemiBold,
                    color = PPInk.Ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = IosLineLimitShrink(13.sp, minScale = 0.5f),
                )
            }
        }
        Column(Modifier.padding(8.dp)) {
            for (week in month.allDays) {
                Row(Modifier.fillMaxWidth()) {
                    for (day in week) {
                        Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                            if (day != null) {
                                val selected = day.key in r.selectedDays
                                val today = day.key == r.todayKey
                                val spoken = if (selected) stringResource(R.string.schedule_booking_day_selected, day.spoken) else day.spoken
                                Box(
                                    Modifier.fillMaxSize().clip(CircleShape)
                                        .background(if (selected) PPInk.BlueFill else Color.Transparent)
                                        .then(if (today && !selected) Modifier.border(1.5.dp, PPInk.Blue, CircleShape) else Modifier)
                                        .clickable(role = Role.Button) { actions.onDay(day.key) }
                                        .semantics(mergeDescendants = true) { contentDescription = spoken; this.selected = selected }
                                        .testTag("scheduleSubcontractor.day.${day.key}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    // One line in its circle, shrinking (to half at most) at large text rather than cut.
                                    // The line height follows the shrunk size (a fixed one would be taller than the cell).
                                    Text(
                                        day.number,
                                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 1.2.em),
                                        fontWeight = if (selected) FontWeight.Bold else if (today) FontWeight.SemiBold else FontWeight.Normal,
                                        // The months before and after are faded, and can be picked, as iOS.
                                        color = if (selected) Color.White else if (today) PPInk.Blue else if (month.holds(day)) PPInk.Ink else PPInk.Ink2,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        autoSize = IosLineLimitShrink(MaterialTheme.typography.bodyMedium.fontSize, minScale = 0.5f),
                                        modifier = Modifier.spokenByItsRow(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // The quick chips (iOS `quickSelectSection`): wait for the bank holidays they skip.
    FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val chipsOn = r.quickChips == QuickChips.READY
        for (option in r.quickOptions) {
            Pill(option.label, r.quickActive == option.days, "scheduleSubcontractor.quick.${option.id}", enabled = chipsOn, brand = true) { actions.onQuick(option.days) }
        }
    }
    if (r.quickChips != QuickChips.READY) {
        Text(
            stringResource(if (r.quickChips == QuickChips.LOADING) R.string.schedule_booking_quick_holidays_loading else R.string.schedule_booking_quick_holidays_missing),
            style = MaterialTheme.typography.bodySmall,
            color = PPInk.Ink2,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("scheduleSubcontractor.quickWaiting"),
        )
    }
}

@Composable
private fun SelectedDatesSection(r: ScheduleSubcontractorUi.Ready, actions: ScheduleSubcontractorActions) {
    SectionTitle(stringResource(R.string.schedule_sub_selected_dates))
    for (day in r.days) {
        PPCard(tag = "scheduleSubcontractor.date.${day.dayKey}", radius = 16.dp) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(day.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    IconButton(onClick = { actions.onRemoveDay(day.dayKey) }, modifier = Modifier.testTag("scheduleSubcontractor.date.${day.dayKey}.clear")) {
                        Icon(Icons.Rounded.Cancel, stringResource(R.string.schedule_sub_remove_day, day.label), tint = PPInk.Ink2)
                    }
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    day.slots.forEachIndexed { i, slot ->
                        SegmentedButton(
                            selected = slot == day.slot,
                            onClick = { actions.onSlot(day.dayKey, slot) },
                            shape = SegmentedButtonDefaults.itemShape(i, day.slots.size),
                            modifier = Modifier.testTag("scheduleSubcontractor.date.${day.dayKey}.slot.${slot.replace(' ', '_')}"),
                        ) {
                            // One line, shrinking (to half at most) at large text on a small phone rather than cut.
                            Text(
                                slotName(slot),
                                style = MaterialTheme.typography.labelLarge.copy(lineHeight = 1.2.em),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                autoSize = IosLineLimitShrink(MaterialTheme.typography.labelLarge.fontSize, minScale = 0.5f),
                            )
                        }
                    }
                }
                day.times?.let { DayTimes(day.dayKey, it, actions) }
            }
        }
    }
}

/**
 * A Custom day's start and finish (P220): Book labour's own tiles and quarter-hour wheel, with the rulebook's words
 * under them when the times cannot be booked. The iPhone has none here yet.
 */
@Composable
private fun DayTimes(dayKey: String, times: SubDayTimesUi, actions: ScheduleSubcontractorActions) {
    val tag = "scheduleSubcontractor.date.$dayKey"
    TilesOrStack(gap = 8.dp) {
        TimeTile(stringResource(R.string.book_labour_start), times.start ?: "–", times.openField == TimeField.START, "$tag.start", Modifier) {
            actions.onTimeField(dayKey, TimeField.START)
        }
        TimeTile(stringResource(R.string.book_labour_end), times.end ?: "–", times.openField == TimeField.END, "$tag.end", Modifier) {
            actions.onTimeField(dayKey, TimeField.END)
        }
    }
    times.openField?.let { field ->
        val start = field == TimeField.START
        QuarterHourWheels(
            title = stringResource(if (start) R.string.book_labour_start else R.string.book_labour_end),
            minutes = if (start) times.startMinutes else times.endMinutes,
            onChange = { if (start) actions.onStart(dayKey, it) else actions.onEnd(dayKey, it) },
            tagPrefix = if (start) "$dayKey.start" else "$dayKey.end",
            offersMidnight = !start && times.midnightFinish,
        )
    }
    times.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("$tag.timesError")) }
}

@Composable
private fun slotName(value: String): String = when (value) {
    WizardSlot.FULL_DAY -> stringResource(R.string.schedule_sub_full_day)
    WizardSlot.CUSTOM -> stringResource(R.string.schedule_sub_custom)
    else -> value
}

// MARK: - Footer

/** iOS `bookingFooter`: who and the slot, the day count, then Confirm booking (its title says what is missing). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Footer(r: ScheduleSubcontractorUi.Ready, onConfirm: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(PPInk.Card).navigationBarsPadding().padding(12.dp).testTag("scheduleSubcontractor.footer"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(summaryLine(r), if (r.firmName == null) PPInk.Amber else PPInk.Blue, Modifier.testTag("scheduleSubcontractor.summary"))
            Chip(pluralStringResource(R.plurals.schedule_sub_days, r.selectedDays.size, r.selectedDays.size), if (r.selectedDays.isEmpty()) PPInk.Ink2 else PPInk.Blue, Modifier.testTag("scheduleSubcontractor.dayCount"))
        }
        Button(onClick = onConfirm, enabled = r.blocked == null, modifier = Modifier.fillMaxWidth().testTag("scheduleSubcontractor.booking")) {
            if (r.saving) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                when (val b = r.blocked) {
                    null -> stringResource(R.string.schedule_sub_confirm)
                    SubBlocked.Saving -> stringResource(R.string.schedule_sub_booking)
                    SubBlocked.NoFirm -> stringResource(R.string.schedule_sub_choose_firm)
                    SubBlocked.NoDates -> stringResource(R.string.schedule_sub_choose_dates)
                    is SubBlocked.OnlineOnly -> b.message
                    is SubBlocked.Times -> b.message
                },
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun summaryLine(r: ScheduleSubcontractorUi.Ready): String {
    val who = r.firmName ?: stringResource(R.string.schedule_sub_no_firm)
    val slot = when (r.slotSummary) {
        SubSlotSummary.NONE -> return who
        SubSlotSummary.FULL_DAY -> stringResource(R.string.schedule_sub_slot_full_day)
        SubSlotSummary.CUSTOM -> stringResource(R.string.schedule_sub_slot_custom)
        SubSlotSummary.MIXED -> stringResource(R.string.schedule_sub_slot_mixed)
    }
    return stringResource(R.string.schedule_sub_summary, who, slot)
}

// MARK: - Parts

@Composable
private fun Chip(text: String, colour: Color, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(colour), modifier = modifier.clip(CircleShape).background(colour.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp))
}

/** A capsule chip (iOS trade filters and quick picks): filled when on. [brand]: the quick picks' blue words when off. */
@Composable
private fun Pill(text: String, on: Boolean, tag: String, enabled: Boolean = true, brand: Boolean = false, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = if (on) Color.White else if (brand) PPInk.BlueText else PPInk.Ink,
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (on) PPInk.BlueFill else PPInk.Card)
            .then(if (on) Modifier else Modifier.border(0.5.dp, PPInk.Line, CircleShape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { selected = on }
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .testTag(tag),
    )
}
