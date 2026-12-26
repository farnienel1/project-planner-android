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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.HolidayTimeSlot
import us.projectplanner.android.rulebook.LeaveRowStatus
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.PendingSyncBadge
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.NavyPill
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.spokenAsChosen
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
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
    val adjustDone by viewModel.done.collectAsStateWithLifecycle()
    val bookDone by viewModel.bookDone.collectAsStateWithLifecycle()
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
        adjust = AdjustActions(
            onOpen = viewModel::openAdjust,
            onCancel = viewModel::cancelAdjust,
            onAdds = viewModel::adjustAdds,
            onStep = viewModel::stepAdjust,
            onReason = viewModel::adjustReason,
            onSave = viewModel::saveAdjust,
        ),
        adjustDone = adjustDone,
        onAdjustDoneShown = viewModel::doneShown,
        adjustReason = viewModel.reason,
        book = PersonLeaveBookActions(onBook = viewModel::book, onChange = viewModel::changeSlot, onRemove = viewModel::removeLeave),
        bookDone = bookDone,
        onBookDoneShown = viewModel::bookDoneShown,
    )
    decisions?.let { LeaveDecisionDialogs(it, toast = true) }
}

/** What the adjustment form's controls call (iOS `AnnualLeaveAdjustmentForm`). */
internal data class AdjustActions(
    val onOpen: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onAdds: (Boolean) -> Unit = {},
    val onStep: (Int) -> Unit = {},
    val onReason: (String) -> Unit = {},
    val onSave: () -> Unit = {},
)

/**
 * The page for one state, with no live data (tests). A tapped day opens its panel, as iOS `dayActionPanel`: a pending day
 * the pending-day panel (Approve / Decline, [decisions]), an approved day the change panel, any other working day the
 * book panel ([PersonLeavePage.Shown.bookPanel]); a weekend or bank holiday says why it cannot be booked. The
 * adjustment form (iOS `AnnualLeaveAdjustmentForm`, shown when the rulebook lets the viewer adjust) sits under the hero.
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
    adjust: AdjustActions = AdjustActions(),
    /** An adjustment was saved: "Success" / "Annual leave adjusted for {name}." or that an earlier one was. */
    adjustDone: AdjustDone? = null,
    onAdjustDoneShown: () -> Unit = {},
    /** The reason as typed (Compose state held by the view model, never a flow). */
    adjustReason: String = "",
    book: PersonLeaveBookActions = PersonLeaveBookActions(),
    /** A book or change finished: iOS's "Success" or "Error" alert; a success closes the panel (iOS `selectedDay = nil`). */
    bookDone: BookDone? = null,
    onBookDoneShown: () -> Unit = {},
) {
    val shown = (ui as? PageState.Ready)?.value as? PersonLeavePage.Shown
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    // The slot picked in the book or change panel (iOS `bookSlot` / `changeSlot`), set when a day is opened.
    var slot by rememberSaveable { mutableStateOf(HolidayTimeSlot.FULL_DAY) }
    // The open question, or why a day cannot be booked, stays when the phone is turned.
    var confirm by rememberSaveable(stateSaver = BookConfirm.Saver) { mutableStateOf(null) }
    var blocked by rememberSaveable(stateSaver = PersonDayBlocked.Saver) { mutableStateOf(null) }
    // The record "Remove this annual leave day" asks about (iOS `bookingPendingRemoval`).
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(done) { if (done != null) selectedDay = null }
    LaunchedEffect(bookDone) { if (bookDone is BookDone.Saved || bookDone is BookDone.Removed) selectedDay = null }
    val recordsTitle = stringResource(R.string.person_leave_records_title)
    val recordsEmpty = stringResource(R.string.person_leave_records_empty)
    Box(Modifier.fillMaxSize()) {
    PPPage(
        title = shown?.name ?: stringResource(R.string.person_leave_fallback_title),
        tag = "personLeave",
        onBack = onBack,
        // iOS `headerCard` (OperativeAnnualLeaveViews.swift:1097–1110): the name and its line, then the trade when there is one.
        header = {
            shown?.let { person ->
                NavyPageTitle(person.name, "personLeave", Modifier.padding(top = 16.dp), subtitle = person.subtitle)
                person.trade?.takeIf(String::isNotEmpty)?.let { NavyPill(it, Modifier.padding(top = 12.dp).testTag("personLeave.trade"), Icons.Rounded.Construction) }
            }
        },
    ) {
        stateItems(ui, "personLeave") { page ->
            when (page) {
                PersonLeavePage.NotOnTeam -> item { EmptyCard(stringResource(R.string.person_leave_not_on_team), "personLeave.notOnTeam") }
                is PersonLeavePage.Shown -> {
                    // iOS: the balance hero first, under the header (`OperativeAnnualLeaveCalendarView` body).
                    balanceItems(page.balance, BalanceWording.Person, tag = "personLeave") {
                        page.adjust?.let { form -> item { AdjustForm(form, adjustReason, adjust) } }
                    }
                    // iOS `bookedLeaveCard`, then `pendingLeaveCard`, above the calendar.
                    leaveLines(page.booked, "personLeave.booked", dot = { LeavePalette.Approved }, remove = page.remove { removing = it })
                    leaveLines(page.pending, "personLeave.request", emptyTag = "personLeave.requests.empty", dot = { LeavePalette.Amber })
                    item { SectionTitle(stringResource(R.string.person_leave_calendar_title), rounded = false) }
                    item { Legend() }
                    item { MonthNavigation(page.monthTitle, onMonth, tag = "personLeave.month") }
                    item {
                        // A day is a button that opens its panel (iOS `dayCell` → `dayActionPanel`): a weekend or bank
                        // holiday first says why it cannot be booked; tapping the open day again closes it.
                        val onDay: ((LeaveDayCell) -> Unit)? = if (decisions != null || page.bookPanel != null) {
                            { cell: LeaveDayCell ->
                                val why = PersonDayBlocked.of(cell)
                                when {
                                    why != null -> blocked = why
                                    selectedDay == cell.dayKey -> selectedDay = null
                                    cell.dayKey in page.pendingDays -> selectedDay = if (decisions != null) cell.dayKey else null
                                    cell.dayKey in page.approvedDays -> {
                                        selectedDay = if (page.bookPanel != null) cell.dayKey else null
                                        slot = page.approvedDays[cell.dayKey]?.slot ?: HolidayTimeSlot.FULL_DAY
                                    }
                                    cell.kind == "none" -> {
                                        selectedDay = if (page.bookPanel != null) cell.dayKey else null
                                        slot = HolidayTimeSlot.FULL_DAY
                                    }
                                    else -> selectedDay = null
                                }
                            }
                        } else {
                            null
                        }
                        // iOS: the open day is filled blue (`AnnualLeaveDayFace` `isSelected`).
                        LeaveCalendar(page.leadingBlanks, page.days.map { it.copy(isSelected = it.dayKey == selectedDay) }, tag = "personLeave", onDay = onDay)
                    }
                    val day = selectedDay
                    val pendingPanel = day?.let { page.pendingDays[it] }
                    val approvedPanel = day?.let { page.approvedDays[it] }
                    val bookPanel = page.bookPanel
                    if (day != null) when {
                        pendingPanel != null -> if (decisions != null) item { PendingDayPanel(pendingPanel, decisions) }
                        bookPanel == null -> Unit
                        approvedPanel != null -> item {
                            ChangeDayPanel(
                                approvedPanel, bookPanel, slot, onSlot = { slot = it },
                                onRemove = { removing = approvedPanel.recordId },
                            ) {
                                confirm = BookConfirm.Change(approvedPanel.recordId, approvedPanel.dayText, slot)
                            }
                        }
                        page.days.any { it.dayKey == day && it.kind == "none" } -> item {
                            val dayText = AnnualLeaveViewModel.day(day)
                            BookDayPanel(dayText, bookPanel, slot, onSlot = { slot = it }) {
                                confirm = BookConfirm.Book(day, dayText, slot)
                            }
                        }
                    }
                    // iOS `futureApprovedList`, under the calendar.
                    leaveLines(page.upcoming, "personLeave.upcoming", dot = null, remove = page.remove { removing = it })
                    leaveCards(LeaveListUi(recordsTitle, recordsEmpty, page.records), "personLeave.record", emptyTag = "personLeave.records.empty")
                    if (page.canOpenReport) {
                        item {
                            PPCard(Modifier.padding(top = 12.dp)) {
                                MenuRow(
                                    title = stringResource(R.string.person_leave_report),
                                    icon = Icons.Rounded.ShowChart,
                                    tag = "personLeave.report",
                                    onClick = { onReport(page.id) },
                                    // iOS `ManageUserAccountActionButton`: a purple tint, not a family tile; 13 semibold
                                    // (ManageUserProfileChrome.swift:441).
                                    family = null,
                                    titleWeight = FontWeight.SemiBold,
                                    titleSize = 13.sp,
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
    adjustDone?.let { AdjustDoneAlert(it, onAdjustDoneShown) }
    // Kept while Android had closed the app too: it waits for the page, which has the person's name and what the answer is saved with.
    if (shown != null) confirm?.let { asked ->
        BookConfirmDialog(asked, shown.name, onCancel = { confirm = null }) {
            confirm = null
            when (asked) {
                is BookConfirm.Book -> book.onBook(asked.dayKey, asked.slot)
                is BookConfirm.Change -> book.onChange(asked.recordId, asked.slot)
            }
        }
    }
    removing?.let { recordId ->
        shown?.bookPanel?.removeCopy?.let { copy ->
            RemoveOtherLeaveDialog(copy, onKeep = { removing = null }) {
                removing = null
                book.onRemove(recordId)
            }
        }
    }
    bookDone?.let { BookDoneAlert(it, onBookDoneShown) }
    blocked?.let { why -> DayBlockedAlert(why) { blocked = null } }
}

/** "Remove" on a list's rows: which records have it, whether it can be pressed now, the online-only words, and what it does. */
private class RowRemove(val ids: Set<String>, val enabled: Boolean, val onlineOnly: String?, val onRemove: (String) -> Unit)

/** iOS's ✕ on a booked row (`canDecide(booking)`): offered while the day panel would offer it, with the same confirm. */
private fun PersonLeavePage.Shown.remove(onRemove: (String) -> Unit): RowRemove? =
    bookPanel?.takeIf { it.removeCopy != null }?.let { RowRemove(removable, it.removeEnabled, it.removeOnlineOnlyMessage, onRemove) }

/** Android's own "All annual leave" ([LeaveListCard]; no word on who a cancellation waits for), or its empty sentence. */
private fun LazyListScope.leaveCards(list: LeaveListUi, tag: String, emptyTag: String) {
    item { SectionTitle(list.title, rounded = false) }
    if (list.rows.isEmpty()) item { EmptyCard(list.empty, emptyTag) }
    else items(list.rows, key = { "$tag.${it.id}" }) { row -> LeaveListCard(row, "$tag.${row.id}") }
}

/**
 * iOS `leaveListCard` ("Booked annual leave", "Pending requests": a [dot] before each line) and `futureApprovedList`
 * (null: each line in a thin box): one card with its title, then a plain line for each record with its red ✕, or the empty
 * sentence. The card is drawn in parts, so that a long list still scrolls to any of its lines.
 */
private fun LazyListScope.leaveLines(list: LeaveListUi, tag: String, emptyTag: String = "$tag.empty", dot: (() -> Color)?, remove: RowRemove? = null) {
    item {
        LeaveLinesPart(first = true, last = list.rows.isEmpty()) {
            Text(list.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink, modifier = Modifier.spokenAsHeading())
            if (list.rows.isEmpty()) Text(list.empty, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag(emptyTag))
            // iOS `OnlineOnlyNotice` over the rows: why their ✕ is off.
            remove?.onlineOnly?.takeIf { list.rows.any { row -> row.id in remove.ids } }?.let { words ->
                Text(words, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.offline"))
            }
        }
    }
    itemsIndexed(list.rows, key = { _, row -> "$tag.${row.id}" }) { i, row ->
        LeaveLinesPart(first = false, last = i == list.rows.lastIndex) {
            LeaveLine(row, "$tag.${row.id}", dot, remove?.enabled == true, remove?.takeIf { row.id in it.ids }?.let { { it.onRemove(row.id) } })
        }
    }
}

/** One part of a list's card: its top with the title, or a line, 10 under the one before. */
@Composable
private fun LeaveLinesPart(first: Boolean, last: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val top = if (first) 20.dp else 0.dp
    val bottom = if (last) 20.dp else 0.dp
    Column(
        Modifier.padding(horizontal = 16.dp).padding(top = if (first) 12.dp else 0.dp).fillMaxWidth()
            .background(LeavePalette.Card, RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
            .padding(horizontal = 14.dp).padding(top = if (first) 14.dp else 10.dp, bottom = if (last) 14.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
    )
}

/**
 * A record as the iPhone's plain line: its dates, "Full day" / "AM" / "PM" and the ✕. The list's title says what it is, so
 * its status word shows only where the title does not say it: a cancellation that waits for a decision.
 */
@Composable
private fun LeaveLine(row: LeaveListRow, tag: String, dot: (() -> Color)?, removeEnabled: Boolean, onRemove: (() -> Unit)?) {
    val box = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().then(if (dot == null) Modifier.border(1.dp, LeavePalette.Line, box).padding(start = 12.dp, top = 12.dp, bottom = 12.dp) else Modifier).testTag(tag),
        verticalAlignment = if (dot == null) Alignment.CenterVertically else Alignment.Top,
    ) {
        dot?.let { Box(Modifier.padding(top = 5.dp, end = 10.dp).size(8.dp).background(it(), CircleShape)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (dot == null) 4.dp else 2.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleSmall, fontWeight = if (dot == null) FontWeight.SemiBold else FontWeight.Medium, color = LeavePalette.Ink, modifier = Modifier.testTag("$tag.title"))
            Text(row.slot, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.slot"))
            if (row.status == LeaveRowStatus.CANCELLING) Text(row.statusText, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.status"))
            row.pendingSync?.let { PendingSyncBadge(it, "$tag.pendingSync") }
        }
        onRemove?.let {
            IconButton(onClick = it, enabled = removeEnabled, modifier = Modifier.testTag("$tag.remove")) {
                Icon(
                    Icons.Rounded.Cancel, contentDescription = stringResource(if (dot == null) R.string.person_leave_delete_row else R.string.person_leave_remove_row),
                    tint = if (removeEnabled) LeavePalette.Red else LeavePalette.Ink3, modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/**
 * iOS `.alert("Success")` with "Annual leave adjusted for {name}." and OK, both the rulebook's
 * (`ANNUAL_LEAVE_ADJUSTMENT_COPY.successTitle`, `annualLeaveAdjustmentSuccessMessage`; no answer: "Couldn't load the
 * rules — try again"). When an earlier Save was the one saved, `annualLeaveAdjustmentSaveMessage`'s words and no title.
 */
@Composable
private fun AdjustDoneAlert(done: AdjustDone, onShown: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val words = when (done) {
        is AdjustDone.Adjusted -> done.message ?: stringResource(R.string.engine_failed)
        is AdjustDone.EarlierSaved -> done.message
    }
    val title = (done as? AdjustDone.Adjusted)?.title
    AlertDialog(
        onDismissRequest = onShown,
        title = if (title != null) {
            { Text(title) }
        } else {
            null
        },
        text = { Text(words, modifier = Modifier.testTag("personLeave.adjust.done.text")) },
        confirmButton = { TextButton(onClick = onShown, modifier = Modifier.testTag("personLeave.adjust.done.ok")) { Text(stringResource(R.string.ok)) } },
        modifier = Modifier.testTag("personLeave.adjust.done"),
    )
}

/**
 * iOS `AnnualLeaveAdjustmentForm`: closed, the "Adjust leave for this year" button (disabled offline, with
 * `OFFLINE_ONLINE_ONLY_MESSAGE` under it); open, the title, the rulebook's note, Add days / Take off days, the days with
 * − and + and the rulebook's label, the reason, "Remaining becomes …" (red below zero), the error, Cancel and Save.
 * Tags `personLeave.adjust.*` (iOS `leaveAdjustment.*`).
 */
@Composable
private fun AdjustForm(form: AdjustFormUi, reason: String, actions: AdjustActions) {
    val canSave = form.maySave == true
    // No answer for whether it may be saved, or for the form's words: the rules' failure, never a silent disabled button.
    val rulesMissing = form.availabilityMissing || form.wordsMissing
    // The rulebook's words (P281); while they are asked, nothing is drawn but the problem line.
    val copy = form.copy
    if (!form.open || copy == null) {
        Column(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            copy?.let {
                OutlinedButton(
                    onClick = actions.onOpen,
                    enabled = canSave,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("personLeave.adjust.open"),
                ) {
                    Text(it.heading, fontWeight = FontWeight.SemiBold)
                }
            }
            form.onlineOnlyMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("personLeave.adjust.offline"))
            }
            if (rulesMissing) {
                RulesUnavailableRow("personLeave.adjust", modifier = Modifier, color = PPInk.RedText, style = MaterialTheme.typography.bodySmall, wordsTag = "personLeave.adjust.rulesMissing")
            }
        }
        return
    }
    Column(
        Modifier.padding(horizontal = 16.dp).padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(LeavePalette.Card)
            .border(1.dp, LeavePalette.Line, RoundedCornerShape(22.dp)).padding(16.dp).testTag("personLeave.adjust.form"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(form.title ?: copy.heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = LeavePalette.Ink)
        Text(form.note, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("personLeave.adjust.note"))
        PPSegmentedControl(
            segments = listOf(PPSegment("personLeave.adjust.add"), PPSegment("personLeave.adjust.takeOff")),
            selectedIndex = if (form.adds) 0 else 1,
            onSelect = { actions.onAdds(it == 0) },
            modifier = Modifier.fillMaxWidth().testTag("personLeave.adjust.direction"),
        ) { index, selected ->
            Text(
                if (index == 0) copy.addDays else copy.takeOffDays,
                style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = LeavePalette.Ink,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("personLeave.adjust.days")) {
            // While the rulebook is asked, nothing: never the unsigned amount in place of its label.
            Text(
                form.label.orEmpty(),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = LeavePalette.Ink,
                modifier = Modifier.weight(1f).testTag("personLeave.adjust.label"),
            )
            OutlinedButton(
                onClick = { actions.onStep(-1) }, enabled = form.canStepDown && !form.saving,
                modifier = Modifier.testTag("personLeave.adjust.minus"),
            ) { Text(stringResource(R.string.person_leave_adjust_minus)) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = { actions.onStep(1) }, enabled = form.canStepUp && !form.saving,
                modifier = Modifier.testTag("personLeave.adjust.plus"),
            ) { Text(stringResource(R.string.person_leave_adjust_plus)) }
        }
        OutlinedTextField(
            value = reason,
            onValueChange = actions.onReason,
            placeholder = { Text(copy.reasonLabel) },
            // A sentence starts with a capital, as on the iPhone's keyboard.
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(12.dp),
            supportingText = form.noteHint?.let { { Text(it, color = LeavePalette.Ink2, modifier = Modifier.testTag("personLeave.adjust.reason.hint")) } },
            modifier = Modifier.fillMaxWidth().spokenHint(copy.reasonLabel, reason).testTag("personLeave.adjust.reason"),
        )
        if (form.previewMissing) {
            RulesUnavailableRow("personLeave.adjust.preview", modifier = Modifier, color = PPInk.RedText, style = MaterialTheme.typography.bodySmall, wordsTag = "personLeave.adjust.previewMissing")
        }
        form.remaining?.let { line ->
            Text(
                line,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (form.belowZero) FontWeight.SemiBold else FontWeight.Normal,
                color = if (form.belowZero) PPInk.RedText else LeavePalette.Ink2,
                modifier = Modifier.testTag("personLeave.adjust.remaining"),
            )
        }
        val error = when {
            form.notSaved -> copy.failed
            form.rulesUnavailable -> stringResource(R.string.engine_failed)
            else -> form.error
        }
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("personLeave.adjust.error"))
        } else if (rulesMissing) {
            RulesUnavailableRow("personLeave.adjust", modifier = Modifier, color = PPInk.RedText, style = MaterialTheme.typography.bodySmall, wordsTag = "personLeave.adjust.error")
        }
        form.told?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.spokenWhenItAppears().testTag("personLeave.adjust.told"))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = actions.onCancel, modifier = Modifier.testTag("personLeave.adjust.cancel")) {
                Text(stringResource(R.string.cancel))
            }
            Button(onClick = actions.onSave, enabled = canSave && !form.saving, modifier = Modifier.testTag("personLeave.adjust.save")) {
                Text(if (form.saving) copy.saving else copy.save)
            }
        }
    }
}

// MARK: The Annual leave report

@Composable
fun LeaveReportScreen(session: Session, shared: SessionDataViewModel, viewModel: LeaveReportViewModel, userId: String, onBack: () -> Unit) {
    LaunchedEffect(session, userId) { viewModel.open(session, shared, userId) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    LeaveReportContent(ui, onBack, onYear = viewModel::selectYear)
}

/** The report for one state, with no live data (tests). Read only: the entitlement editor is not here. */
@Composable
internal fun LeaveReportContent(ui: PageState<LeaveReportPage>, onBack: () -> Unit, onYear: (String) -> Unit) {
    val shown = (ui as? PageState.Ready)?.value as? LeaveReportPage.Shown
    PPPage(
        title = stringResource(R.string.leave_report_title),
        tag = "leaveReport",
        inlineTitle = true,
        onBack = onBack,
        header = {
            if (shown != null) {
                // iOS `PPNavyPageTitle(eyebrow:title:subtitle:)`: the page's name in capitals, the person, their email.
                NavyPageTitle(shown.name, "leaveReport", Modifier.padding(top = 12.dp), eyebrow = stringResource(R.string.leave_report_title), subtitle = shown.email)
                // iOS year pills: newest first; the chosen one white with navy text; `.subheadline` rounded bold with
                // monospaced digits (HolidayReportView.swift:172–175): Nunito's digits are all one width.
                Row(Modifier.padding(top = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    shown.years.forEach { year ->
                        val on = year == shown.selected
                        Text(
                            year.title,
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded,
                            color = if (on) PPColor.Navy else Color.White,
                            modifier = Modifier.defaultMinSize(minHeight = 34.dp).clip(CircleShape).background(if (on) Color.White else PPColor.OnNavyFill)
                                .then(if (on) Modifier else Modifier.border(0.5.dp, PPColor.OnNavyStroke, CircleShape))
                                .spokenAsChosen(on).clickable(role = Role.Tab) { onYear(year.startDayKey) }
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
                is LeaveReportPage.DetailsNotRead -> item { EmptyCard(page.message, "leaveReport.detailsNotRead") }
                is LeaveReportPage.Shown -> {
                    val yearTitle = page.selected?.title
                    item { GroupTitle(stringResource(R.string.leave_report_summary)) }
                    item {
                        PPCard(tag = "leaveReport.summary") {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconTile(Icons.Rounded.WbSunny, PPFamily.Plan, size = 38.dp)
                                Spacer(Modifier.width(13.dp))
                                Text(
                                    stringResource(R.string.leave_report_total, page.totalText, yearTitle ?: "—"),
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
                            PPCard(radius = 20.dp, tag = "leaveReport.row.${row.id}") {
                                Row(Modifier.defaultMinSize(minHeight = 54.dp).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                    IconTile(Icons.Rounded.WbSunny, PPFamily.Plan, size = 31.dp)
                                    Spacer(Modifier.width(13.dp))
                                    Column {
                                        Text(row.dates, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
                                        Text(row.daysText, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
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
